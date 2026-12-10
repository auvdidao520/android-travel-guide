import assert from 'node:assert/strict';
import { mkdtemp, mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, relative, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';
import { executePlanTrip } from './plan-trip-executor.mjs';

const checkout = process.argv[2];
if (!checkout) throw new Error('Usage: node server/check-ovsa-task.mjs /path/to/openviking');
const daemon = resolve(checkout, 'superagent/packages/daemon/src');
const load = (name) => import(pathToFileURL(join(daemon, name)));
const [
  { Store }, { normalizeEvent }, { eventMessage }, { MessageInbox }, { TaskManager }, { ActionService },
] = await Promise.all([
  load('store.mjs'), load('event.mjs'), load('connectors/protocol.mjs'),
  load('inbox.mjs'), load('tasks.mjs'), load('actions/service.mjs'),
]);

const folder = await mkdtemp(join(tmpdir(), 'travel-native-task-'));
const workspace = join(folder, 'workspace');
const connector = 'travel-planner';
const router = 'travel-fixture-router';
const chat = 'trip:original-session';
const message = 'mobile-fixture';
const logger = { debug() {}, info() {}, warn() {}, error() {} };
const delivered = [];
const visible = new Set();
let store, tasks, inbox;
try {
  await mkdir(workspace);
  store = new Store(join(folder, 'core.sqlite'), logger);
  store.initializeCognition('codex', router);
  // These endpoints are transport and model fixtures, not a live app or LLM.
  const connectors = {
    manifests: () => [[connector, { name: connector, actions: { 'message.reply': { content: ['file'] } } }]],
    owner: () => null,
    async invoke(target, action, input) {
      assert.equal(target, connector);
      assert.equal(action, 'message.reply');
      assert.equal(input.message_id, message);
      assert.equal(input.content.type, 'file');
      assert.equal(input.content.name, 'map-draft.json');
      delivered.push(JSON.parse(await readFile(input.content.path, 'utf8')));
      return { message_id: 'fixture-receipt' };
    },
  };
  const service = new ActionService({
    config: { workspace, tempDir: join(folder, 'tmp'), channel: connector, scheduler: 'workers' },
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
  const row = store.ingest(normalizeEvent(eventMessage(connector, {
    id: `message:${message}`, kind: 'message.created', occurred_at: Date.now(),
    subject: { type: 'conversation', id: chat }, conversation: { id: chat, type: 'p2p' },
    actor: { type: 'user', id: 'fixture-user' }, content: { text: '规划一段周末行程' },
    message: { id: message, type: 'text' },
    reply_route: { action: 'message.reply', input: { message_id: message } },
  }))).inbound;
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

  const points = [
    { placeId: 'lake', name: '西湖', longitude: 120.14, latitude: 30.25 },
    { placeId: 'hill', name: '宝石山', longitude: 120.15, latitude: 30.27 },
  ];
  const draft = await executePlanTrip({
    request: { goal: '规划一段周末行程', coordinateSystem: 'GCJ-02', selectedPlaces: points },
    proposal: { stops: points.map(({ placeId }) => ({ placeId })), modes: ['walk'], notes: [] },
  }, {
    taskId: id, revision: 'native-task-fixture-1',
    // Fixture: do not treat these points or this duration as a routing provider.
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
  assert.deepEqual(delivered, [draft]);
  const settled = store.db.prepare('SELECT settled_by FROM task_report_deliveries').all();
  assert.equal(settled.length, 1);
  assert.equal(settled[0].settled_by, 'reply_message');
  console.log('PASS: native task dispatch, one live task, worker report, original-session file reply (no real model, map or app).');
} finally {
  tasks?.shutdown();
  inbox?.stop();
  store?.close();
  await rm(folder, { recursive: true, force: true });
}
