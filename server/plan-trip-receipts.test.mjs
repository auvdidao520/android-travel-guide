import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
import { mkdtemp, mkdir, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import test from 'node:test';
import { createBridge } from './bridge.mjs';
import { buildPlanTripDraft } from './plan-trip-contract.mjs';
import { createPlanTripReceipts, receiptKey } from './plan-trip-receipts.mjs';
import { TRIP_PROGRESS_ACTION, TRIP_PROGRESS_HEADER } from './plan-trip-native.mjs';

const key = () => 'Bearer ' + randomBytes(32).toString('base64url');
const request = {
  goal: '走到西湖', coordinateSystem: 'GCJ-02',
  selectedPlaces: [{ placeId: 'lake', name: '西湖', longitude: 120.14, latitude: 30.25 }],
};
const envelope = (operation, payload) => ({ type: 'REQUEST', protocol_version: '0.2', id: operation, operation, payload });
const waiting = { state: 'awaiting_reply' };

async function scenario(t, options = {}) {
  const folder = await mkdtemp(join(tmpdir(), 'trip-receipt-'));
  const events = [];
  const bridge = createBridge({
    port: 0, artifactTempDir: folder, asyncTimeoutMs: 2_000, timeoutMs: 50,
    emit: (event) => events.push(event),
    ...options,
  });
  t.after(async () => { await bridge.close(); await rm(folder, { recursive: true, force: true }); });
  assert.equal((await bridge.handle(envelope('start'))).ok, true);
  const url = 'http://127.0.0.1:' + bridge.server.address().port;
  return {
    events, bridge,
    start: (authorization, body = request, signal) => fetch(url + '/api/plan-trip', {
      method: 'POST', body: JSON.stringify(body), signal,
      headers: { 'content-type': 'application/json', prefer: 'respond-async', ...(authorization && { authorization }) },
    }),
    status: (authorization) => fetch(url + '/api/plan-trip/status', {
      headers: authorization ? { authorization } : {},
    }),
    async prepare(event) {
      const { request: incoming, revision } = event.data.travel_plan_v1;
      const proposalText = JSON.stringify({ stops: [{ placeId: 'lake' }], modes: [], notes: [] });
      const draft = buildPlanTripDraft({ request: incoming, revision, proposalText });
      const outbox = join(folder, 'outbox');
      await mkdir(outbox, { recursive: true });
      const path = join(await mkdtemp(join(outbox, 'upload-')), 'map-draft.json');
      await writeFile(path, JSON.stringify({ taskId: 't1', draft }));
      const payload = {
        name: 'message.reply',
        input: { message_id: event.message.id, content: { type: 'file', name: 'map-draft.json', path } },
      };
      return { payload, draft };
    },
    async complete(event) {
      const { payload, draft } = await this.prepare(event);
      const received = await bridge.handle(envelope('action', payload));
      return { received, draft };
    },
  };
}

async function expect(response, status, body) {
  const res = await response;
  assert.equal(res.status, status);
  assert.equal(res.headers.get('cache-control'), 'no-store');
  assert.equal(res.headers.get('retry-after'), status === 202 ? '2' : null);
  assert.deepEqual(await res.json(), body);
}

test('one counted dispatch, same request retries while busy, private polls, and a validated terminal draft', async (t) => {
  const s = await scenario(t);
  const authorization = key(), other = key();
  await Promise.all([s.start(authorization), s.start(authorization)].map((reply) => expect(reply, 202, waiting)));
  assert.equal(s.events.length, 1);
  assert.ok(!JSON.stringify(s.events[0]).includes(authorization.slice(7)));
  await expect(s.status(authorization), 202, waiting);
  await expect(s.status(other), 404, { error: 'trip_receipt_unknown' });
  await expect(s.status(), 404, { error: 'trip_receipt_unknown' });
  await expect(s.start(other), 429, { error: 'itinerary_busy' });
  await expect(s.start(authorization, { ...request, goal: '换一个请求' }), 409, { error: 'trip_request_mismatch' });
  // Blocking requests would already have hit the configured 50 ms deadline.
  await sleep(80);
  await expect(s.status(authorization), 202, waiting);
  const { received, draft } = await s.complete(s.events[0]);
  assert.equal(received.ok, true, received.error);
  await expect(s.status(authorization), 200, { draft });
  await expect(s.start(authorization), 200, { draft });
  assert.equal(s.events.length, 1);
  // Native replies remain idempotent after a newer task completes.
  await expect(s.start(other), 202, waiting);
  const newer = await s.complete(s.events[1]);
  assert.equal(newer.received.ok, true, newer.received.error);
  const repeated = await s.complete(s.events[0]);
  assert.equal(repeated.received.ok, true, repeated.received.error);
  await expect(s.status(other), 200, { draft: newer.draft });
});

test('native milestones are monotonic and visible only on the pending matching receipt', async (t) => {
  const s = await scenario(t);
  const authorization = key(), other = key();
  const first = await s.start(authorization);
  assert.equal(first.headers.get(TRIP_PROGRESS_HEADER), null);
  await expect(first, 202, waiting);
  const [event] = s.events;
  const mark = (overrides = {}) => s.bridge.handle(envelope('action', {
    name: TRIP_PROGRESS_ACTION,
    input: { message_id: event.message.id, revision: event.data.travel_plan_v1.revision,
      task_id: 't1', state: 'started', ...overrides },
  }));
  // Reordered internal delivery can arrive after the Worker started.
  assert.deepEqual((await mark()).result, { updated: true });
  assert.deepEqual((await mark()).result, { updated: false });
  assert.deepEqual((await mark({ state: 'created' })).result, { updated: false });
  assert.equal((await mark({ state: 'completed' })).ok, false);
  assert.equal((await mark({ task_id: 't2' })).ok, false);
  const valid = await s.status(authorization);
  assert.equal(valid.headers.get(TRIP_PROGRESS_HEADER), 't1 started');
  await expect(valid, 202, waiting);
  const pendingHttpReplay = await s.start(authorization);
  assert.equal(pendingHttpReplay.headers.get(TRIP_PROGRESS_HEADER), null);
  await expect(pendingHttpReplay, 202, waiting);
  for (const invalid of [undefined, other]) {
    const response = await s.status(invalid);
    assert.equal(response.headers.get(TRIP_PROGRESS_HEADER), null);
    await expect(response, 404, { error: 'trip_receipt_unknown' });
  }

  const { received, draft } = await s.complete(event);
  assert.equal(received.ok, true);
  const terminal = await s.status(authorization);
  assert.equal(terminal.headers.get(TRIP_PROGRESS_HEADER), null);
  await expect(terminal, 200, { draft });
  await expect(s.start(other), 202, waiting);
  assert.equal((await mark()).ok, false);
  const newer = await s.status(other);
  assert.equal(newer.headers.get(TRIP_PROGRESS_HEADER), null);
  await expect(newer, 202, waiting);
});

test('losing the first HTTP receipt after dispatch does not create a second event', async (t) => {
  const controller = new AbortController(), events = [];
  const s = await scenario(t, {
    emit(event) { events.push(event); controller.abort(); },
  });
  const authorization = key();
  await assert.rejects(s.start(authorization, request, controller.signal), { name: 'AbortError' });
  await expect(s.status(authorization), 202, waiting);
  await expect(s.start(authorization), 202, waiting);
  assert.equal(events.length, 1);
  const { received, draft } = await s.complete(events[0]);
  assert.equal(received.ok, true, received.error);
  await expect(s.status(authorization), 200, { draft });
});

test('the receipt survives blocked transport writes and returns only a terminal pipe error', async (t) => {
  let breakPipe;
  const s = await scenario(t, { emit: () => new Promise((_, reject) => { breakPipe = reject; }) });
  const authorization = key();
  await expect(s.start(authorization), 202, waiting);
  assert.equal(typeof breakPipe, 'function');
  breakPipe(new Error('never disclose internals'));
  await expect(s.status(authorization), 502, { error: 'connector_pipe_failed' });
  await expect(s.start(authorization), 502, { error: 'connector_pipe_failed' });
});

test('expiry releases the slot, not the upstream task; a late file never changes either receipt', async (t) => {
  const s = await scenario(t, { asyncTimeoutMs: 250 });
  const original = key(), newKey = key();
  await expect(s.start(original), 202, waiting);
  await sleep(290);
  await expect(s.status(original), 504, { error: 'ovsa_timeout' });
  await expect(s.start(original), 504, { error: 'ovsa_timeout' });
  await expect(s.start(newKey), 202, waiting);
  const late = await s.complete(s.events[0]);
  assert.equal(late.received.error, 'unknown_itinerary_request');
  await expect(s.status(original), 504, { error: 'ovsa_timeout' });
  await expect(s.status(newKey), 202, waiting);
  assert.equal((await s.complete(s.events[1])).received.ok, true);
});

test('malformed receipts and missing transport do not dispatch; pause still permits readback', async (t) => {
  const invalid = await scenario(t, { emit: () => assert.fail('must not send') });
  await expect(invalid.start(), 400, { error: 'invalid_trip_receipt' });
  await expect(invalid.start('Bearer ' + 'A'.repeat(42) + 'B'), 400, { error: 'invalid_trip_receipt' });
  const off = await scenario(t, { artifactTempDir: undefined, emit: () => assert.fail('must not send') });
  await expect(off.start(key()), 503, { error: 'map_draft_transport_unavailable' });
  const s = await scenario(t);
  const authorization = key();
  await expect(s.start(authorization), 202, waiting);
  await s.bridge.handle(envelope('pause'));
  const { received, draft } = await s.complete(s.events[0]);
  assert.equal(received.ok, true, received.error);
  await expect(s.status(authorization), 200, { draft });
  await expect(s.start(key()), 503, { error: 'connector_not_accepting' });
});

test('bounded retention never evicts a current result and never stores raw capabilities', () => {
  let time = 0;
  const store = createPlanTripReceipts({ now: () => time });
  const cap = key(), hash = receiptKey(cap);
  assert.match(hash, /^[a-f0-9]{64}$/);
  const row = store.reserve(hash, request, 'message-one');
  assert.ok(!JSON.stringify(row).includes(cap.slice(7)));
  store.settle(row, 200, { draft: 'sample' });
  for (let i = 0; i < 31; i++) {
    const later = store.reserve(receiptKey(key()), request, 'other-' + i);
    store.settle(later, 504, { error: 'ovsa_timeout' });
  }
  assert.throws(() => store.reserve(receiptKey(key()), request, 'full'), { code: 'trip_receipts_full' });
  time = 599_999;
  assert.equal(store.find(hash).status, 200);
  assert.equal(store.delivered('message-one'), true);
  time++;
  assert.equal(store.find(hash), undefined);
  assert.equal(store.delivered('message-one'), false);
  assert.equal(store.reserve(receiptKey(key()), request, 'fresh').status, 202);
});

test('concurrent duplicate native replies share one delivery and settle the receipt once', async (t) => {
  const s = await scenario(t);
  const authorization = key();
  await expect(s.start(authorization), 202, waiting);
  const { payload, draft } = await s.prepare(s.events[0]);
  // Core retrying while the first reply still reads the snapshot must not
  // fail with unknown_itinerary_request after the receipt settled as 200.
  const [first, second] = await Promise.all([
    s.bridge.handle(envelope('action', payload)),
    s.bridge.handle(envelope('action', payload)),
  ]);
  assert.equal(first.ok, true, first.error);
  assert.equal(second.ok, true, second.error);
  assert.deepEqual(first.result, second.result);
  await expect(s.status(authorization), 200, { draft });
});
