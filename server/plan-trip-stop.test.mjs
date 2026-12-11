import assert from 'node:assert/strict';
import { fork } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { once } from 'node:events';
import { mkdtemp, mkdir, rm, writeFile } from 'node:fs/promises';
import { createServer } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createInterface } from 'node:readline';
import test from 'node:test';
import { buildPlanTripDraft } from './plan-trip-contract.mjs';

test('a real stdin stop frame aborts an active provider lookup without waiting for its reply', { timeout: 10_000 }, async (t) => {
  const folder = await mkdtemp(join(tmpdir(), 'travel-stop-'));
  t.after(() => rm(folder, { recursive: true, force: true }));
  const server = createServer().listen(0, '127.0.0.1');
  await once(server, 'listening');
  const { port } = server.address();
  await new Promise((resolve) => server.close(resolve));

  // Start the exact stdin/stdout loop used by main. The provider blocks until
  // its signal is aborted and has no timers or live credentials.
  const runner = join(folder, 'fixture.mjs');
  await writeFile(runner, [
    'import { runConnector } from ' + JSON.stringify(new URL('./bridge.mjs', import.meta.url).href) + ';',
    'await runConnector({ port: ' + port + ', roadLookup(binding, { signal }) {',
    '  return new Promise((done) => {',
    '    signal.addEventListener("abort", () => { process.send("road-aborted");',
    '      done({ ...binding, geometry: [[120, 30], [121, 31]], durationSeconds: 600 });',
    '    }, { once: true });',
    '    process.send("road-started");',
    '  });',
    '} });',
  ].join('\n'));
  const child = fork(runner, [], {
    silent: true, execArgv: [],
    env: { ...process.env, PERSONAL_AGENT_CONNECTOR_CONFIG: JSON.stringify({ tempDir: folder }) },
  });
  const closed = once(child, 'close');
  t.after(async () => { if (child.exitCode === null) child.kill(); await closed; });
  let stderr = '';
  child.stderr.setEncoding('utf8');
  child.stderr.on('data', (x) => { stderr += x; });

  const wire = createInterface({ input: child.stdout });
  const frames = [];
  wire.on('line', (line) => frames.push(JSON.parse(line)));
  const messages = [];
  child.on('message', (message) => messages.push(message));
  function until(emitter, event, found, fail) {
    return new Promise((resolve, reject) => {
      let timer;
      const done = (error, value) => {
        clearTimeout(timer);
        emitter.off(event, check);
        child.off('exit', exit);
        if (error) reject(error); else resolve(value);
      };
      const check = () => { const value = found(); if (value) done(null, value); };
      const exit = () => done(new Error(fail + ' (subprocess exited: ' + stderr + ')'));
      emitter.on(event, check);
      child.on('exit', exit);
      timer = setTimeout(() => done(new Error(fail)), 2_000);
      check();
    });
  }
  const whenReply = (id, hint = 'no Connector reply for ' + id) =>
    until(wire, 'line', () => frames.find((x) => x.request_id === id), hint);
  const whenProvider = (message) => until(child, 'message', () => messages.includes(message), message + ' not observed');
  const send = (id, operation, payload) => child.stdin.write(JSON.stringify({
    id, type: 'REQUEST', protocol_version: '0.2', operation, payload,
  }) + '\n');

  const ready = whenReply('start');
  send('start', 'start');
  assert.ok((await ready).ok);
  const request = { goal: 'fixture only', coordinateSystem: 'GCJ-02', selectedPlaces: [
    { placeId: 'a', name: 'A', longitude: 120, latitude: 30 },
    { placeId: 'b', name: 'B', longitude: 121, latitude: 31 },
  ] };
  const authorization = 'Bearer ' + randomBytes(32).toString('base64url');
  const url = 'http://127.0.0.1:' + port;
  const accepted = await fetch(url + '/api/plan-trip', {
    method: 'POST', body: JSON.stringify(request), signal: AbortSignal.timeout(2_000),
    headers: { authorization, 'content-type': 'application/json', prefer: 'respond-async',
      'x-travel-route-evidence': 'amap-v5' },
  });
  assert.equal(accepted.status, 202);
  await accepted.json();
  const event = await until(wire, 'line', () => frames.find((x) => x.type === 'EVENT'), 'no request event emitted');
  const { revision } = event.data.travel_plan_v1;
  const marked = whenReply('milestone');
  send('milestone', 'action', { name: 'travel.task_progress', input: {
    message_id: event.message.id, revision, task_id: 't1', state: 'started',
  } });
  assert.ok((await marked).ok);
  const dirname = join(folder, 'outbox', 'upload-fixtur');
  await mkdir(dirname, { recursive: true });
  const path = join(dirname, 'map-draft.json');
  const draft = buildPlanTripDraft({ request, revision, proposalText: JSON.stringify({
    stops: [{ placeId: 'a' }, { placeId: 'b' }], modes: ['walk'], notes: [],
  }) });
  await writeFile(path, JSON.stringify({ taskId: 't1', draft }));
  send('artifact', 'action', { name: 'message.reply', input: {
    message_id: event.message.id, content: { type: 'file', name: 'map-draft.json', path },
  } });
  await whenProvider('road-started');
  const waiting = await fetch(url + '/api/plan-trip/status', { headers: { authorization }, signal: AbortSignal.timeout(2_000) });
  assert.equal(waiting.status, 202);
  await waiting.json();

  send('stop', 'stop');
  const [stop] = await Promise.all([
    whenReply('stop', 'stop was blocked by the provider'),
    whenProvider('road-aborted'),
  ]);
  assert.ok(stop.ok);
  assert.equal((await whenReply('artifact')).ok, true);
  assert.deepEqual((await closed).slice(0, 2), [0, null], stderr);
});
