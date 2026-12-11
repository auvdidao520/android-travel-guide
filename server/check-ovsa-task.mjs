import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
import { spawn } from 'node:child_process';
import { setTimeout as delay } from 'node:timers/promises';
import { mkdtemp, mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import { createServer } from 'node:net';
import { once } from 'node:events';
import { tmpdir } from 'node:os';
import { join, relative, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { executePlanTrip } from './plan-trip-executor.mjs';
import { withPlanTripWorker } from './plan-trip-worker.mjs';
import { observeTripMilestones, TRIP_PROGRESS_ACTION, TRIP_PROGRESS_HEADER } from './plan-trip-native.mjs';

const checkout = process.argv[2];
const asynchronous = process.argv.includes('--async');
const useNativeSocket = process.argv.includes('--worker-tool');
const useWorkerTool = useNativeSocket || process.argv.includes('--worker-tool-local');
const useMilestones = asynchronous && useWorkerTool;
const roadFixture = process.argv.includes('--road-fixture');
const cancelFixture = process.argv.includes('--cancel-fixture');
const failureFixture = process.argv.includes('--failure-fixture');
const stoppedFixture = process.argv.includes('--stopped-fixture');
if (cancelFixture && (!useMilestones || roadFixture)) throw new Error('--cancel-fixture requires only the async Worker tool mode');
if (failureFixture && (!useMilestones || roadFixture || cancelFixture || stoppedFixture)) throw new Error('--failure-fixture requires only the async Worker tool mode');
if (stoppedFixture && (!useMilestones || roadFixture || cancelFixture)) throw new Error('--stopped-fixture requires only the async Worker tool mode');
if (roadFixture && !useMilestones) throw new Error('--road-fixture requires --async and a Worker tool mode');
const authorization = asynchronous ? 'Bearer ' + randomBytes(32).toString('base64url') : undefined;
if (!checkout) throw new Error('Usage: node server/check-ovsa-task.mjs /path/to/openviking');
const daemon = resolve(checkout, 'superagent/packages/daemon/src');
const load = (name) => import(pathToFileURL(join(daemon, name)));
const [
  { Store }, { normalizeEvent }, { ConnectorProcess }, { ProcessRegistry }, { MessageInbox }, { TaskManager }, { ActionService }, { startActionApi, stopActionApi },
] = await Promise.all([
  load('store.mjs'), load('event.mjs'), load('connectors/process.mjs'), load('process-utils.mjs'),
  load('inbox.mjs'), load('tasks.mjs'), load('actions/service.mjs'), load('actions/api.mjs'),
]);

const folder = await mkdtemp(join(tmpdir(), 'travel-native-task-'));
const workspace = join(folder, 'workspace');
const connector = 'travel-planner';
const router = 'travel-fixture-router';
const logger = { debug() {}, info() {}, warn() {}, error() {}, child() { return this; } };
const registry = new ProcessRegistry(logger);
const request = { goal: '规划一段周末行程', coordinateSystem: 'GCJ-02', selectedPlaces: [
  { placeId: 'lake', name: '西湖', longitude: 120.14, latitude: 30.25 },
  { placeId: 'hill', name: '宝石山', longitude: 120.15, latitude: 30.27 },
] };
const visible = new Set();
let store, tasks, inbox, processBridge, actionApi, wrapper;
const socketPath = join(folder, 'tools.sock');
async function mcp(authority, method, params) {
  // Restricted development sandboxes may prohibit Unix sockets. The CI run
  // uses the native subprocess; local direct mode covers the same tool logic.
  if (!useNativeSocket) {
    if (method === 'tools/list') return { tools: wrapper.tools({ authority }) };
    try {
      const result = await wrapper.call(params.name, params.arguments, { authority });
      return { content: [{ type: 'text', text: result.text }] };
    } catch (error) {
      return { isError: true, content: [{ type: 'text', text: error.message }] };
    }
  }
  const child = spawn(process.execPath, [join(daemon, 'actions/mcp.mjs')], {
    stdio: ['pipe', 'pipe', 'pipe'],
    env: { ...process.env, PERSONAL_AGENT_SOCKET: socketPath, PERSONAL_AGENT_AUTHORITY: authority },
    signal: AbortSignal.timeout(5_000),
  });
  const closed = once(child, 'close');
  let output = '';
  child.stdout.setEncoding('utf8');
  child.stdout.on('data', (data) => { output += data; });
  child.stderr.resume();
  child.stdin.end(JSON.stringify({ jsonrpc: '2.0', id: 1, method, params }) + '\n');
  const [code] = await closed;
  assert.equal(code, 0, 'native MCP subprocess must exit cleanly');
  const exchange = JSON.parse(output);
  assert.equal(exchange.id, 1);
  assert.equal(exchange.error, undefined);
  return exchange.result;
}
try {
  await mkdir(workspace);
  store = new Store(join(folder, 'core.sqlite'), logger);
  store.initializeCognition('codex', router);
  const probe = createServer().listen(0, '127.0.0.1');
  await once(probe, 'listening');
  const { port } = probe.address();
  await new Promise((resolveClose) => probe.close(resolveClose));
  const tempDir = join(folder, 'tmp');
  let main = fileURLToPath(new URL('./main.mjs', import.meta.url));
  if (roadFixture) {
    main = join(folder, 'route-fixture.mjs');
    // Stub only the network hop to AMap, in the Connector subprocess. The
    // adapter, real provider parser, OVSA file action and HTTP receipt run normally.
    await writeFile(main, [
      'import { runConnector } from ' + JSON.stringify(new URL('./bridge.mjs', import.meta.url).href) + ';',
      'import { createAmapRoadLookup } from ' + JSON.stringify(new URL('./amap-road-lookup.mjs', import.meta.url).href) + ';',
      'const roadLookup = createAmapRoadLookup({ apiKey: "fixture-only", fetchImpl(url) {',
      '  if (url.href !== "https://restapi.amap.com/v5/direction/walking?key=fixture-only&origin=120.140000%2C30.250000&destination=120.150000%2C30.270000&show_fields=cost%2Cpolyline") throw new Error("unexpected fixture request");',
      '  return Response.json({ status: "1", route: { origin: "120.14,30.25", destination: "120.15,30.27",',
      '    paths: [{ cost: { duration: "420" }, steps: [{ polyline: "120.14,30.25;120.145,30.26;120.15,30.27" }] }] } });',
      '} });',
      'await runConnector({ port: Number(process.argv[2]), roadLookup });',
    ].join('\n'), { flag: 'wx' });
  }
  processBridge = new ConnectorProcess({
    id: connector, type: connector, command: process.execPath, args: [main, String(port)],
  }, { projectDir: workspace, dataDir: folder, tempDir, maxEventBytes: 1_000_000, logLevel: 'error' }, registry, logger);
  const { manifest } = await processBridge.preflight();
  assert.ok(manifest.actions['message.reply'].content.includes('file'));
  let saveEvent, eventCount = 0;
  const nextEvent = new Promise((accept) => { saveEvent = accept; });
  await processBridge.startSubscription((event) => { eventCount++; saveEvent(event); }, () => {});
  const endpoint = 'http://127.0.0.1:' + port + '/api/plan-trip';
  const submit = (receipt = authorization) => fetch(endpoint, {
    method: 'POST', body: JSON.stringify(request), signal: AbortSignal.timeout(5_000),
    headers: { 'content-type': 'application/json', ...(asynchronous && { authorization: receipt, prefer: 'respond-async' }),
      ...(roadFixture && { 'x-travel-route-evidence': 'amap-v5' }) },
  });
  const poll = (auth = {}) => fetch(endpoint + '/status', { headers: auth, signal: AbortSignal.timeout(5_000) });
  const response = submit();
  const event = await Promise.race([
    nextEvent,
    asynchronous ? delay(5_000, null, { ref: false }) : response.then(() => null),
  ]);
  assert.ok(event, 'the mobile HTTP route must produce an accepted Connector event first');
  if (asynchronous) {
    assert.ok(!JSON.stringify(event).includes(authorization.slice(7)));
    const accepted = await response;
    assert.equal(accepted.status, 202);
    assert.equal(accepted.headers.get(TRIP_PROGRESS_HEADER), null);
    assert.deepEqual(await accepted.json(), { state: 'awaiting_reply' });
    const duplicate = await submit();
    assert.equal(duplicate.status, 202);
    await duplicate.json();
    const unknown = await poll();
    assert.equal(unknown.status, 404);
    assert.equal(unknown.headers.get(TRIP_PROGRESS_HEADER), null);
    await unknown.json();
  }
  const message = event.message.id;
  const chat = event.conversation.id;
  const { request: received, revision } = JSON.parse(event.content.text.split('\n').at(-1));
  // Neither a different destination nor prose can settle this pending HTTP response.
  await assert.rejects(processBridge.request('action', { name: 'message.reply', input: {
    message_id: 'wrong-message', content: { type: 'markdown', text: 'wrong destination' },
  } }), /unknown_itinerary_request/);
  await assert.rejects(processBridge.request('action', { name: 'message.reply', input: {
    message_id: message, content: { type: 'markdown', text: 'this is not a draft file' },
  } }), /invalid_map_draft_reply/);
  assert.deepEqual(received, request);
  assert.deepEqual(event.data.travel_plan_v1, { request: received, revision });
  const connectors = {
    manifests: () => [[connector, manifest]],
    owner: () => null,
    async invoke(target, action, input) {
      assert.equal(target, connector);
      assert.equal(action, 'message.reply');
      assert.equal(input.message_id, message);
      return processBridge.request('action', { name: action, input });
    },
  };
  const service = new ActionService({
    config: { workspace, tempDir, channel: connector, scheduler: 'workers' },
    store, connectors, logger, hasTurnInput: (seq) => visible.has(seq),
  });
  const turns = new Map();
  const executor = {
    start(input) {
      let finish;
      const done = new Promise((resolveTurn) => { finish = resolveTurn; });
      turns.set(input.task.id, { ...input, finish });
      return { done, stop: () => finish({ text: '', error: 'stopped' }) };
    },
  };
  inbox = new MessageInbox({ db: store.db, runtime: { snapshot: () => ({ work: { turnInProgress: true } }) } });
  let publishMilestone;
  const notices = [];
  tasks = new TaskManager({
    db: store.db, config: { workspace }, executor, inbox,
    ...(useMilestones && { slots: 1, reservedSlots: 0, recordActivity(kind, info) {
      if (kind === 'task.created' || kind === 'task.turn_started' || kind === 'task.reported' || kind === 'task.ended') {
        notices.push({ kind, id: info.metadata.task, sent: publishMilestone(kind, info) });
      }
    } }),
    lineFor: (row) => `[event=${row.event_id}] ${row.content}`,
  });
  service.attachTasks(tasks, { runtime: () => 'codex', supports: (name) => name === 'codex' });
  const call = (tool, input, authority = router) => service.call(tool, input, { authority });
  const createUnrelated = async (suffix) => {
    // Its body copies the travel prompt but its persisted data does not carry a request.
    const unrelated = store.ingest(normalizeEvent({
      ...event, id: 'message:' + suffix, data: {}, message: { ...event.message, id: suffix },
      conversation: { ...event.conversation, id: 'chat:' + suffix },
      subject: { ...event.subject, id: 'chat:' + suffix },
    })).inbound;
    visible.add(unrelated.seq);
    const task = await call('task_create', { trigger_ids: [unrelated.eventId], title: 'Unrelated test task' });
    return task.data.task_id;
  };
  let occupied;
  async function assertMilestone(expected) {
    const pending = await poll({ authorization });
    assert.equal(pending.status, 202);
    assert.equal(pending.headers.get(TRIP_PROGRESS_HEADER), expected);
    assert.deepEqual(await pending.json(), { state: 'awaiting_reply' });
  }
  const sendProgress = (name, input) => processBridge.request('action', { name, input }, 2_000);
  const milestone = (task_id, state, overrides = {}) => sendProgress(TRIP_PROGRESS_ACTION, {
    message_id: message, revision, task_id, state, ...overrides,
  });
  function sentMilestone(id, kind) {
    const notice = notices.find((row) => row.id === id && row.kind === kind);
    assert.ok(notice, 'native TaskManager must emit ' + kind);
    return notice.sent;
  }
  if (useMilestones) {
    assert.ok(Object.hasOwn(manifest.actions, TRIP_PROGRESS_ACTION));
    publishMilestone = observeTripMilestones({ tasks, store, send: sendProgress });
    occupied = await createUnrelated('occupies-slot');
    assert.equal(tasks.get(occupied).status, 'running');
    assert.equal(await sentMilestone(occupied, 'task.created'), false);
    await assertMilestone(null);
  }
  const row = store.ingest(normalizeEvent(event)).inbound;
  visible.add(row.seq);

  const dispatch = { trigger_ids: [row.eventId], title: '规划一段周末行程' };
  const result = await call('task_create', dispatch);
  const id = result.data.task_id;
  assert.match(id, /^t[0-9]+$/);
  if (useMilestones) {
    assert.equal(tasks.get(id).status, 'queued');
    assert.equal(turns.get(id), undefined, 'the queued milestone must precede starting a Worker');
    assert.equal(await sentMilestone(id, 'task.created'), true);
    await assertMilestone(id + ' created');
    assert.equal(await sentMilestone(occupied, 'task.turn_started'), false);
    await assert.rejects(call(TRIP_PROGRESS_ACTION, { message_id: message, revision, task_id: id, state: 'started' }), { code: 'unknown_tool' });
    tasks.slots = 2;
    tasks.stop(occupied);
    for (let i = 0; i < 20 && !turns.has(id); i++) await delay(10);
    assert.equal(tasks.get(id).status, 'running');
    assert.equal(await sentMilestone(id, 'task.turn_started'), true);
    await assertMilestone(id + ' started');
    const unknown = await poll({ authorization: 'Bearer ' + randomBytes(32).toString('base64url') });
    assert.equal(unknown.status, 404);
    assert.equal(unknown.headers.get(TRIP_PROGRESS_HEADER), null);
    await unknown.json();
    assert.deepEqual(await milestone(id, 'created'), { updated: false });
    await assert.rejects(milestone(id, 'started', { revision: 'older-revision' }), /unknown_trip_milestone/);
    await assert.rejects(milestone(id, 'started', { message_id: 'different-message' }), /unknown_trip_milestone/);
    await assert.rejects(milestone(occupied, 'started'), /unknown_trip_milestone/);
    await assertMilestone(id + ' started');
  }
  if (cancelFixture) {
    const cancelled = await fetch(endpoint + '/status', {
      method: 'DELETE', headers: { authorization }, signal: AbortSignal.timeout(5_000),
    });
    assert.equal(cancelled.status, 200);
    assert.deepEqual(await cancelled.json(), { state: 'cancelled' });
    assert.equal(tasks.get(id).status, 'running', 'local cancel must not stop the original native Worker');
    const second = await submit('Bearer ' + randomBytes(32).toString('base64url'));
    assert.equal(second.status, 429, 'cancel must not release a slot before the native reply');
    assert.deepEqual(await second.json(), { error: 'itinerary_busy' });
  }
  if (failureFixture) {
    // No draft and no final reply: a transient turn failure retries inside
    // TaskManager and must not end the receipt; the later permanent failure
    // ends it at once and frees the dispatch slot.
    const busy = async () => {
      const second = await submit('Bearer ' + randomBytes(32).toString('base64url'));
      assert.equal(second.status, 429);
      assert.deepEqual(await second.json(), { error: 'itinerary_busy' });
    };
    await busy();
    const firstTurn = turns.get(id);
    firstTurn.finish({ text: '', error: 'temporary fixture hiccup', transient: true });
    for (let i = 0; i < 100 && (turns.get(id) === firstTurn || tasks.get(id).status !== 'running'); i++) await delay(10);
    assert.notEqual(turns.get(id), firstTurn, 'the transient failure must start a retry turn');
    assert.equal(tasks.get(id).turns, 2);
    await assertMilestone(id + ' started');
    await busy();
    turns.get(id).finish({ text: '', error: 'permanent fixture detail must not leak' });
    let failed = await poll({ authorization });
    for (let i = 0; i < 100 && failed.status === 202; i++) {
      await failed.json();
      await delay(10);
      failed = await poll({ authorization });
    }
    assert.equal(tasks.get(id).status, 'failed');
    assert.deepEqual(
      { ...store.db.prepare('SELECT state, structured FROM task_reports WHERE task_id = ? ORDER BY id DESC LIMIT 1').get(id) },
      { state: 'failed', structured: 0 });
    assert.equal(await sentMilestone(id, 'task.reported'), true);
    assert.equal(failed.status, 502);
    assert.equal(failed.headers.get(TRIP_PROGRESS_HEADER), null);
    assert.deepEqual(await failed.json(), { error: 'plan_trip_unavailable' });
    const next = await submit('Bearer ' + randomBytes(32).toString('base64url'));
    assert.equal(next.status, 202, 'the next request must enter after the final failure');
    assert.deepEqual(await next.json(), { state: 'awaiting_reply' });
    console.log('PASS_NATIVE_FINAL_FAILURE_RECEIPT');
  } else if (stoppedFixture) {
    // The owner stops the running native task from the Vika side. Only that
    // task's receipt ends and frees the dispatch slot; stopping the unrelated
    // task earlier must not have touched this receipt.
    const busy = await submit('Bearer ' + randomBytes(32).toString('base64url'));
    assert.equal(busy.status, 429);
    assert.deepEqual(await busy.json(), { error: 'itinerary_busy' });
    assert.equal(await sentMilestone(occupied, 'task.ended'), false);
    await assertMilestone(id + ' started');
    await call('task_stop', { task_id: id, reason: 'fixture owner stop' });
    assert.equal(tasks.get(id).status, 'stopped');
    assert.equal(await sentMilestone(id, 'task.ended'), true);
    const stopped = await poll({ authorization });
    assert.equal(stopped.status, 502);
    assert.equal(stopped.headers.get(TRIP_PROGRESS_HEADER), null);
    assert.deepEqual(await stopped.json(), { error: 'plan_trip_unavailable' });
    const next = await submit('Bearer ' + randomBytes(32).toString('base64url'));
    assert.equal(next.status, 202, 'the next request must enter after the native stop');
    assert.deepEqual(await next.json(), { state: 'awaiting_reply' });
    console.log('PASS_NATIVE_STOPPED_RECEIPT');
  } else {
  const turn = turns.get(id);
  assert.equal(turn.task.id, id);
  assert.equal(turn.task.origin_chat, chat);
  assert.match(turn.prompt, /规划一段周末行程/);
  await assert.rejects(call('task_create', dispatch), { code: 'task_exists' });
  await assert.rejects(call('task_create', dispatch, turn.authority), { code: 'unknown_tool' });
  await assert.rejects(call('reply_message', { message_id: message, decision_id: row.eventId,
    markdown: 'not a worker operation' }, turn.authority), { code: 'unknown_tool' });

  const proposal = { stops: request.selectedPlaces.map(({ placeId }) => ({ placeId })), modes: ['walk'], notes: [] };
  let draft, file;
  if (useWorkerTool) {
    wrapper = withPlanTripWorker({ service, tasks, store, workspace });
    if (useNativeSocket) actionApi = await startActionApi({ socketPath, service: wrapper, logger });
    const listed = async (auth) => (await mcp(auth, 'tools/list')).tools.map(({ name }) => name);
    const plan = (auth, args = proposal) => mcp(auth, 'tools/call', { name: 'plan_trip', arguments: args });
    assert.ok((await listed(turn.authority)).includes('plan_trip'));
    const routerTools = await listed(router);
    assert.ok(routerTools.includes('task_create') && !routerTools.includes('plan_trip'));
    assert.equal((await plan(router)).isError, true);

    const other = await createUnrelated('unrelated');
    const otherTurn = turns.get(other);
    assert.ok(otherTurn);
    assert.ok(!(await listed(otherTurn.authority)).includes('plan_trip'));
    assert.equal((await plan(otherTurn.authority)).isError, true);
    tasks.stop(other);

    assert.equal((await plan(turn.authority, { ...proposal, revision, taskId: id })).isError, true);
    assert.equal((await plan(turn.authority, { ...proposal, stops: [{ placeId: 'elsewhere' }, { placeId: 'lake' }] })).isError, true);
    const planned = await plan(turn.authority);
    assert.equal(planned.isError, undefined, JSON.stringify(planned));
    file = 'tasks/' + id + '/map-draft.json';
    assert.ok(planned.content[0].text.endsWith(file));
    const published = await readFile(join(workspace, file));
    draft = JSON.parse(published.toString('utf8'));
    // A retry after a transient disconnect replays the same proposal and
    // recovers the same artifact without rewriting it; a different proposal
    // still cannot overwrite the completed artifact.
    const replayed = await plan(turn.authority);
    assert.equal(replayed.isError, undefined, JSON.stringify(replayed));
    assert.ok(replayed.content[0].text.endsWith(file));
    assert.deepEqual(await readFile(join(workspace, file)), published);
    const different = { ...proposal, stops: [...proposal.stops].reverse() };
    assert.equal((await plan(turn.authority, different)).isError, true,
      'a different proposal must not overwrite a completed artifact');
    assert.deepEqual(await readFile(join(workspace, file)), published);
  } else {
    draft = await executePlanTrip({ request: received, proposal }, { taskId: id, revision });
    const artifact = join(turn.task.workdir, 'map-draft.json');
    await writeFile(artifact, JSON.stringify(draft), { flag: 'wx' });
    file = relative(workspace, artifact).split('\\').join('/');
  }
  assert.equal(draft.taskId, id);
  assert.equal(draft.draft.revision, revision);
  assert.equal(draft.draft.legs[0].status, 'pending');
  await call('task_report', { state: 'done', summary: '地图草案已生成', artifacts: [file] }, turn.authority);
  turn.finish({ text: '' });
  for (let i = 0; i < 10 && tasks.get(id).status !== 'done'; i++) {
    await new Promise((resume) => setImmediate(resume));
  }
  assert.equal(tasks.get(id).status, 'done');
  assert.equal(tasks.workerFor(turn.authority), null);
  await assert.rejects(call('task_report', { state: 'done' }, turn.authority), { code: 'unknown_tool' });
  if (useWorkerTool) {
    const gone = await mcp(turn.authority, 'tools/list');
    assert.ok(!gone.tools.some(({ name }) => name === 'plan_trip'));
    assert.equal((await mcp(turn.authority, 'tools/call', { name: 'plan_trip', arguments: proposal })).isError, true);
  }

  // The Router invokes the real Core's file snapshot and original-message route.
  await call('reply_message', { source: connector, message_id: message, decision_id: row.eventId,
    file_path: file, task_ids: [id] });
  let reply = asynchronous ? await poll({ authorization }) : await response;
  if (roadFixture) {
    // The native reply ACK means the artifact was accepted, not that the
    // asynchronous road lookup has already populated the HTTP receipt.
    for (let i = 0; i < 60 && reply.status === 202; i++) {
      await reply.json();
      await delay(100);
      reply = await poll({ authorization });
    }
  }
  assert.equal(reply.status, cancelFixture ? 410 : 200);
  assert.equal(reply.headers.get(TRIP_PROGRESS_HEADER), null);
  const expectedDraft = draft.draft;
  if (roadFixture) {
    expectedDraft.legs[0] = { ...expectedDraft.legs[0], status: 'ready',
      geometry: [[120.14, 30.25], [120.145, 30.26], [120.15, 30.27]], durationSeconds: 420 };
  }
  assert.deepEqual(await reply.json(), cancelFixture
    ? { error: 'trip_receipt_cancelled' } : { draft: expectedDraft });
  if (cancelFixture) console.log('PASS_CANCELLED_NATIVE_RECEIPT');
  if (roadFixture) {
    // The router's reply and HTTP retries must not add a second native event.
    const replay = await submit();
    assert.equal(replay.status, 200);
    assert.deepEqual(await replay.json(), { draft: expectedDraft });
    console.log('PASS_AMAP_ROAD_EVIDENCE_FIXTURE');
  }
  if (useMilestones) await assert.rejects(milestone(id, 'started'), /unknown_trip_milestone/);
  const settled = store.db.prepare('SELECT settled_by FROM task_report_deliveries').all();
  assert.equal(settled.length, 1);
  assert.equal(settled[0].settled_by, 'reply_message');
  assert.equal(eventCount, 1);
  console.log('PASS: ' + (asynchronous ? 'asynchronous receipt' : 'blocking HTTP')
    + ' + Connector process, native task' + (useNativeSocket ? ', Worker MCP subprocess' : useWorkerTool ? ', Worker tool (direct)' : '')
    + (useMilestones ? ', authorized created/started milestones' : '') + ' and file reply (no real model, map or app).');
  }
} finally {
  tasks?.shutdown();
  inbox?.stop();
  await stopActionApi(actionApi);
  try { await processBridge?.stop(); } finally { await registry.stopAll(1_000); }
  store?.close();
  await rm(folder, { recursive: true, force: true });
}
