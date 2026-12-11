import { linkSync, mkdtempSync, realpathSync, rmSync, writeFileSync } from 'node:fs';
import { join, relative, sep } from 'node:path';
import { fields } from './contract.mjs';
import { executePlanTrip } from './plan-trip-executor.mjs';
import { MAP_DRAFT_FILENAME, MAX_DRAFT_ARTIFACT_BYTES } from './plan-trip-reply.mjs';

const tool = {
  name: 'plan_trip',
  description: 'Build an editable map draft for this task’s original travel request. '
    + 'Reorder the original selected place IDs, include a mode between consecutive stops, '
    + 'then include the returned artifact in task_report. Do not supply identity, coordinates or paths.',
  inputSchema: {
    type: 'object', additionalProperties: false, required: ['stops', 'modes', 'notes'],
    properties: {
      stops: { type: 'array', minItems: 1, maxItems: 3, items: {
        type: 'object', additionalProperties: false, required: ['placeId'],
        properties: {
          placeId: { type: 'string', maxLength: 96 },
          note: { type: 'string', maxLength: 180 },
        },
      } },
      modes: { type: 'array', maxItems: 2, items: { type: 'string', enum: ['walk', 'publicTransit', 'taxi'] } },
      notes: { type: 'array', maxItems: 5, items: { type: 'string', maxLength: 180 } },
    },
  },
};

// A preview artifact only; the Connector cannot yet attest provider geometry in a file.
const noRoadLookup = () => null;
const taskIdPattern = /^t[0-9]{1,6}$/;
const revisionPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

function publish({ workspace, task, output }) {
  const directory = join(workspace, 'tasks', task.id);
  const bytes = Buffer.from(JSON.stringify(output));
  // Compare physical paths: the host may hand both sides a workspace path
  // containing a symlink, while `workspace` here is already realpath'd.
  // The directory check still refuses tasks/<id> redirected elsewhere.
  let workdir;
  try { workdir = realpathSync(task.workdir); }
  catch { throw new Error('draft_artifact_unavailable'); }
  if (workdir !== directory || realpathSync(directory) !== directory
      || bytes.length > MAX_DRAFT_ARTIFACT_BYTES) throw new Error('draft_artifact_unavailable');
  // Write privately, then atomically publish. Do not replace a previous result.
  const temporary = mkdtempSync(join(directory, '.travel-plan-'));
  const from = join(temporary, MAP_DRAFT_FILENAME);
  const to = join(directory, MAP_DRAFT_FILENAME);
  try {
    writeFileSync(from, bytes, { flag: 'wx', mode: 0o600 });
    linkSync(from, to);
  } finally {
    rmSync(temporary, { recursive: true, force: true });
  }
  return relative(workspace, to).split(sep).join('/');
}

/**
 * Opt-in in-process wrapper for the native OVSA Action API. It uses its
 * existing MCP transport, token authority, task ledger and inbound event store.
 * External Connector registration alone does not install this wrapper.
 */
export function withPlanTripWorker({ service, tasks, store, workspace, instance = 'travel-planner' }) {
  const root = realpathSync(workspace);
  const running = new Set();

  function binding(authority) {
    // Fail closed for plan_trip only: a corrupt event row or a transient
    // store failure must not take the native tool list down with it, and
    // raw store errors never reach the model.
    try {
      if (tasks.stopped) return null;
      const id = tasks.workerFor(authority);
      if (!taskIdPattern.test(id ?? '')) return null;
      const task = tasks.get(id);
      if (task?.status !== 'running' || task.round !== 1 || task.origin_instance !== instance
          || task.origin_source !== 'travel-planner') return null;
      const event = store.inboundBySeq(task.origin_seq);
      if (event?.status !== 'DONE' || event.filterReason || event.source !== 'travel-planner'
          || event.kind !== 'message.created' || event.connectorInstance !== instance
          || event.eventId !== task.origin_event || event.messageId !== task.origin_message
          || event.chatId !== task.origin_chat) return null;
      const data = event.data?.travel_plan_v1;
      return fields(data, ['request', 'revision']) && typeof data.revision === 'string' && revisionPattern.test(data.revision)
        ? { task, request: data.request, revision: data.revision } : null;
    } catch {
      return null;
    }
  }

  return {
    tools(caller) {
      const nativeTools = service.tools(caller);
      return binding(caller?.authority) ? [...nativeTools, tool] : nativeTools;
    },
    checkRouterTool: (...args) => service.checkRouterTool(...args),
    async call(name, input, caller) {
      if (name !== tool.name) return service.call(name, input, caller);
      const current = binding(caller?.authority);
      if (!current) throw new Error('plan_trip_not_available_for_this_worker');
      const { task, request, revision } = current;
      if (running.has(task.id)) throw new Error('plan_trip_already_running');
      running.add(task.id);
      try {
        const output = await executePlanTrip({ request, proposal: input }, {
          taskId: task.id, revision, roadLookup: noRoadLookup,
        });
        const live = binding(caller?.authority);
        if (live?.task.id !== task.id || live.revision !== revision) {
          throw new Error('plan_trip_worker_no_longer_active');
        }
        let artifact;
        try { artifact = publish({ workspace: root, task, output }); }
        catch (error) {
          throw new Error(error.code === 'EEXIST' ? 'plan_trip_artifact_already_exists' : 'draft_artifact_unavailable');
        }
        return {
          text: 'Map draft ready. Report this artifact with task_report: ' + artifact,
          data: { artifact },
        };
      } finally {
        running.delete(task.id);
      }
    },
  };
}
