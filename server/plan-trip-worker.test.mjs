import assert from 'node:assert/strict';
import { mkdtemp, mkdir, readFile, rm, symlink } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { withPlanTripWorker } from './plan-trip-worker.mjs';

const revision = '123e4567-e89b-42d3-a456-426614174000';
const request = {
  goal: '走到西湖', coordinateSystem: 'GCJ-02',
  selectedPlaces: [{ placeId: 'lake', name: '西湖', longitude: 120.14, latitude: 30.25 }],
};
const proposal = { stops: [{ placeId: 'lake' }], modes: [], notes: [] };
const native = [{ name: 'task_report' }];

function wrapper({ workspace, workdir, get, inboundBySeq }) {
  const task = {
    id: 't1', status: 'running', round: 1, workdir,
    origin_instance: 'travel-planner', origin_source: 'travel-planner',
    origin_seq: 1, origin_event: 'e1', origin_message: 'm1', origin_chat: 'c1',
  };
  return withPlanTripWorker({
    workspace,
    service: { tools: () => native, checkRouterTool: () => true, call: async () => ({}) },
    tasks: { stopped: false, workerFor: () => 't1', get: get ?? (() => task) },
    store: {
      inboundBySeq: inboundBySeq ?? (() => ({
        status: 'DONE', source: 'travel-planner', kind: 'message.created',
        connectorInstance: 'travel-planner', eventId: 'e1', messageId: 'm1', chatId: 'c1',
        data: { travel_plan_v1: { request, revision } },
      })),
    },
  });
}

async function linkedWorkspace(t) {
  const root = await mkdtemp(join(tmpdir(), 'trip-worker-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  const real = join(root, 'real-workspace');
  await mkdir(join(real, 'tasks', 't1'), { recursive: true });
  const link = join(root, 'linked-workspace');
  try { await symlink(real, link, process.platform === 'win32' ? 'junction' : 'dir'); }
  catch (error) {
    if (error.code === 'EPERM' && process.platform === 'win32') return null;
    throw error;
  }
  return { root, real, link };
}

test('a workspace reached through a symlink still publishes the draft artifact', async (t) => {
  const dirs = await linkedWorkspace(t);
  if (!dirs) return t.skip('directory links disabled');
  // The host hands the same linked path to TaskManager and this adapter:
  // workdir carries the link, the adapter root is the physical directory.
  const worker = wrapper({ workspace: dirs.link, workdir: join(dirs.link, 'tasks', 't1') });
  assert.deepEqual(worker.tools({ authority: {} }).map(({ name }) => name),
    ['task_report', 'plan_trip']);
  const result = await worker.call('plan_trip', proposal, { authority: {} });
  assert.equal(result.data.artifact, 'tasks/t1/map-draft.json');
  const draft = JSON.parse(await readFile(join(dirs.real, 'tasks', 't1', 'map-draft.json'), 'utf8'));
  assert.equal(draft.taskId, 't1');
  assert.equal(draft.draft.revision, revision);
});

test('a task directory redirected elsewhere is still refused', async (t) => {
  const dirs = await linkedWorkspace(t);
  if (!dirs) return t.skip('directory links disabled');
  const elsewhere = join(dirs.root, 'elsewhere');
  await mkdir(elsewhere);
  await rm(join(dirs.real, 'tasks', 't1'), { recursive: true });
  await symlink(elsewhere, join(dirs.real, 'tasks', 't1'),
    process.platform === 'win32' ? 'junction' : 'dir');
  const worker = wrapper({ workspace: dirs.real, workdir: join(dirs.real, 'tasks', 't1') });
  await assert.rejects(worker.call('plan_trip', proposal, { authority: {} }),
    { message: 'draft_artifact_unavailable' });
});

test('a failing binding lookup hides plan_trip but keeps the native tools', async (t) => {
  const dirs = await linkedWorkspace(t);
  if (!dirs) return t.skip('directory links disabled');
  const workdir = join(dirs.real, 'tasks', 't1');
  for (const broken of [
    { get: () => { throw new Error('db unavailable'); } },
    { inboundBySeq: () => { throw new Error('corrupt event row'); } },
  ]) {
    const worker = wrapper({ workspace: dirs.real, workdir, ...broken });
    assert.deepEqual(worker.tools({ authority: {} }), native);
    await assert.rejects(worker.call('plan_trip', proposal, { authority: {} }),
      { message: 'plan_trip_not_available_for_this_worker' });
  }
});
