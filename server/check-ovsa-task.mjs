import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
import { setTimeout as delay } from 'node:timers/promises';
import { mkdtemp, mkdir, rm, writeFile } from 'node:fs/promises';
import { createServer } from 'node:net';
import { once } from 'node:events';
import { tmpdir } from 'node:os';
import { join, relative, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { executePlanTrip } from './plan-trip-executor.mjs';

const checkout = process.argv[2];
const asynchronous = process.argv.includes('--async');
const authorization = asynchronous ? 'Bearer ' + randomBytes(32).toString('base64url') : undefined;
if (!checkout) throw new Error('Usage: node server/check-ovsa-task.mjs /path/to/openviking');
const daemon = resolve(checkout, 'superagent/packages/daemon/src');
const load = (name) => import(pathToFileURL(join(daemon, name)));
const [
  { Store }, { normalizeEvent }, { ConnectorProcess }, { ProcessRegistry }, { MessageInbox }, { TaskManager }, { ActionService },
] = await Promise.all([
  load('store.mjs'), load('event.mjs'), load('connectors/process.mjs'), load('process-utils.mjs'),
  load('inbox.mjs'), load('tasks.mjs'), load('actions/service.mjs'),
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
let store, tasks, inbox, processBridge;
try {
  await mkdir(workspace);
  store = new Store(join(folder, 'core.sqlite'), logger);
  store.initializeCognition('codex', router);
  const probe = createServer().listen(0, '127.0.0.1');
  await once(probe, 'listening');
  const { port } = probe.address();
  await new Promise((resolveClose) => probe.close(resolveClose));
  const tempDir = join(folder, 'tmp');
  const main = fileURLToPath(new URL('./main.mjs', import.meta.url));
  processBridge = new ConnectorProcess({
    id: connector, type: connector, command: process.execPath, args: [main, String(port)],
  }, { projectDir: workspace, dataDir: folder, tempDir, maxEventBytes: 1_000_000, logLevel: 'error' }, registry, logger);
  const { manifest } = await processBridge.preflight();
  assert.ok(manifest.actions['message.reply'].content.includes('file'));
  let saveEvent, eventCount = 0;
  const nextEvent = new Promise((accept) => { saveEvent = accept; });
  await processBridge.startSubscription((event) => { eventCount++; saveEvent(event); }, () => {});
  const endpoint = 'http://127.0.0.1:' + port + '/api/plan-trip';
  const submit = () => fetch(endpoint, {
    method: 'POST', body: JSON.stringify(request), signal: AbortSignal.timeout(5_000),
    headers: { 'content-type': 'application/json', ...(asynchronous && { authorization, prefer: 'respond-async' }) },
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
    assert.deepEqual(await accepted.json(), { state: 'awaiting_reply' });
    const duplicate = await submit();
    assert.equal(duplicate.status, 202);
    await duplicate.json();
    const unknown = await poll();
    assert.equal(unknown.status, 404);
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
  let turn;
  const executor = {
    start(input) {
      let finish;
      const done = new Promise((resolveTurn) => { finish = resolveTurn; });
      turn = { ...input, finish };
      return { done, stop: () => finish({ text: '', error: 'stopped' }) };
    },
  };
  inbox = new MessageInbox({ db: store.db, runtime: { snapshot: () => ({ work: { turnInProgress: true } }) } });
  tasks = new TaskManager({
    db: store.db, config: { workspace }, executor, inbox,
    lineFor: (row) => `[event=${row.event_id}] ${row.content}`,
  });
  service.attachTasks(tasks, { runtime: () => 'codex', supports: (name) => name === 'codex' });
  const call = (tool, input, authority = router) => service.call(tool, input, { authority });
  const row = store.ingest(normalizeEvent(event)).inbound;
  visible.add(row.seq);

  const dispatch = { trigger_ids: [row.eventId], title: '规划一段周末行程' };
  const result = await call('task_create', dispatch);
  const id = result.data.task_id;
  assert.match(id, /^t[0-9]+$/);
  assert.equal(turn.task.id, id);
  assert.equal(turn.task.origin_chat, chat);
  assert.match(turn.prompt, /规划一段周末行程/);
  await assert.rejects(call('task_create', dispatch), { code: 'task_exists' });
  await assert.rejects(call('task_create', dispatch, turn.authority), { code: 'unknown_tool' });
  await assert.rejects(call('reply_message', { message_id: message, decision_id: row.eventId,
    markdown: 'not a worker operation' }, turn.authority), { code: 'unknown_tool' });

  const draft = await executePlanTrip({
    request: received,
    proposal: { stops: request.selectedPlaces.map(({ placeId }) => ({ placeId })), modes: ['walk'], notes: [] },
  }, {
    taskId: id, revision,
    // Fixture: there is no real routing provider or model on this HTTP round trip.
    roadLookup: () => null,
  });
  assert.equal(draft.draft.legs[0].status, 'unavailable');

  const artifact = join(turn.task.workdir, 'map-draft.json');
  await writeFile(artifact, JSON.stringify(draft), { flag: 'wx' });
  const file = relative(workspace, artifact).split('\\').join('/');
  await call('task_report', { state: 'done', summary: '地图草案已生成', artifacts: [file] }, turn.authority);
  turn.finish({ text: '' });
  for (let i = 0; i < 10 && tasks.get(id).status !== 'done'; i++) {
    await new Promise((resume) => setImmediate(resume));
  }
  assert.equal(tasks.get(id).status, 'done');
  assert.equal(tasks.workerFor(turn.authority), null);
  await assert.rejects(call('task_report', { state: 'done' }, turn.authority), { code: 'unknown_tool' });

  // The Router invokes the real Core's file snapshot and original-message route.
  await call('reply_message', { source: connector, message_id: message, decision_id: row.eventId,
    file_path: file, task_ids: [id] });
  const reply = asynchronous ? await poll({ authorization }) : await response;
  assert.equal(reply.status, 200);
  assert.deepEqual(await reply.json(), { draft: draft.draft });
  const settled = store.db.prepare('SELECT settled_by FROM task_report_deliveries').all();
  assert.equal(settled.length, 1);
  assert.equal(settled[0].settled_by, 'reply_message');
  assert.equal(eventCount, 1);
  console.log('PASS: ' + (asynchronous ? 'asynchronous receipt' : 'blocking HTTP')
    + ' + Connector process, native task and file reply (no real model, map or app).');
} finally {
  tasks?.shutdown();
  inbox?.stop();
  try { await processBridge?.stop(); } finally { await registry.stopAll(1_000); }
  store?.close();
  await rm(folder, { recursive: true, force: true });
}
