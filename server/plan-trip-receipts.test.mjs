import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
import { mkdtemp, mkdir, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import test from 'node:test';
import { createAmapRoadLookup } from './amap-road-lookup.mjs';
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
    events, bridge, url,
    start: (authorization, body = request, signal, road, prefer = 'respond-async') => fetch(url + '/api/plan-trip', {
      method: 'POST', body: JSON.stringify(body), signal,
      headers: { 'content-type': 'application/json', prefer, ...(authorization && { authorization }),
        ...(road && { 'x-travel-route-evidence': road }) },
    }),
    status: (authorization, method = 'GET') => fetch(url + '/api/plan-trip/status', {
      method, headers: authorization ? { authorization } : {},
    }),
    mark(event, id = 't1') {
      return bridge.handle(envelope('action', { name: TRIP_PROGRESS_ACTION, input: {
        message_id: event.message.id, revision: event.data.travel_plan_v1.revision, task_id: id, state: 'started',
      } }));
    },
    async prepare(event, {
      proposal = { stops: [{ placeId: 'lake' }], modes: [], notes: [] },
      taskId = 't1', mutate,
    } = {}) {
      const { request: incoming, revision } = event.data.travel_plan_v1;
      const proposalText = JSON.stringify(proposal);
      const draft = buildPlanTripDraft({ request: incoming, revision, proposalText });
      const outbox = join(folder, 'outbox');
      await mkdir(outbox, { recursive: true });
      const path = join(await mkdtemp(join(outbox, 'upload-')), 'map-draft.json');
      mutate?.(draft);
      await writeFile(path, JSON.stringify({ taskId, draft }));
      const payload = {
        name: 'message.reply',
        input: { message_id: event.message.id, content: { type: 'file', name: 'map-draft.json', path } },
      };
      return { payload, draft };
    },
    async complete(event, options) {
      const { payload, draft } = await this.prepare(event, options);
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

test('one receipt accepts the same visited membership in either enumeration (#827)', async (t) => {
  const s = await scenario(t, { asyncTimeoutMs: 30_000 });
  const authorization = key();
  const [lake, hill, park] = [
    request.selectedPlaces[0],
    { placeId: 'hill', name: '宝石山', longitude: 120.15, latitude: 30.27 },
    { placeId: 'park', name: '西溪', longitude: 120.05, latitude: 30.31 },
  ];
  const original = { ...request, selectedPlaces: [park], existingDraft: { stops: [lake, hill, park] },
    lockedVisited: ['hill', 'lake'] };
  const reordered = { ...original, lockedVisited: ['lake', 'hill'] };
  const actualChanges = [
    { ...original, lockedVisited: ['hill'] },
    { ...original, lockedVisited: ['hill', 'lake', 'park'] },
    { ...original, lockedVisited: ['hill', 'park'] },
    { ...original, goal: '先去西溪' },
    { ...original, constraints: '只步行' },
    { ...original, existingDraft: { stops: [hill, lake, park] } },
    { ...original, selectedPlaces: [{ ...park, name: '西溪入口' }] },
  ];
  async function retryWhile(expectedStatus, expectedBody) {
    await expect(s.start(authorization, original), expectedStatus, expectedBody);
    for (const changed of actualChanges)
      await expect(s.start(authorization, changed), 409, { error: 'trip_request_mismatch' });
    await expect(s.start(authorization, original, undefined, 'amap-v5'), 409,
      { error: 'trip_request_mismatch' });
    await expect(s.start(authorization, { ...original, lockedVisited: ['hill', 'hill'] }), 400,
      { error: 'invalid_plan_trip_places' });
    const reply = await s.start(authorization, reordered);
    return [reply.status, await reply.json()];
  }
  await expect(s.start(authorization, original), 202, waiting);
  const pending = await retryWhile(202, waiting);
  const [event] = s.events;
  assert.deepEqual(event.data.travel_plan_v1.request, original);
  const { received, draft } = await s.complete(event, {
    proposal: { stops: [{ placeId: 'lake' }, { placeId: 'hill' }, { placeId: 'park' }],
      modes: ['walk', 'walk'], notes: [] },
  });
  assert.equal(received.ok, true, received.error);
  assert.deepEqual(draft.stops.map(({ placeId, lockedVisited }) => [placeId, lockedVisited]),
    [['lake', true], ['hill', true], ['park', false]]);
  await expect(s.status(authorization), 200, { draft });
  const completed = await retryWhile(200, { draft });
  assert.equal(s.events.length, 1, 'all retries reuse the original dispatch');
  assert.deepEqual([pending, completed], [[202, waiting], [200, { draft }]]);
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

const roadRequest = { ...request, selectedPlaces: [
  ...request.selectedPlaces,
  { placeId: 'hill', name: '宝石山', longitude: 120.15, latitude: 30.27 },
  { placeId: 'park', name: '西溪', longitude: 120.05, latitude: 30.31 },
] };
const proposedRoute = {
  stops: roadRequest.selectedPlaces.map(({ placeId }) => ({ placeId })),
  modes: ['walk', 'publicTransit'], notes: ['先走北面'],
};
const optIn = 'amap-v5';
const success = (binding) => ({
  ...binding, geometry: [[120.14, 30.25], [120.145, 30.26], [120.15, 30.27]],
  durationSeconds: 420,
});

async function finished(s, authorization) {
  for (let i = 0; i < 100; i++) {
    const response = await s.status(authorization);
    if (response.status !== 202) return response;
    await response.json();
    await sleep(5);
  }
  assert.fail('the accepted artifact did not settle the receipt');
}

test('opt-in binds road evidence to the native task and revision; old clients and other receipts see no road', async (t) => {
  const calls = [];
  const s = await scenario(t, { roadLookup(binding) {
    calls.push(binding);
    return binding.mode === 'walk' ? success(binding) : null;
  } });
  const original = key(), unknown = key();
  await expect(s.start(original, roadRequest, undefined, 'unknown-version'), 400, { error: 'invalid_trip_route_evidence' });
  await expect(s.start(original, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  await expect(s.start(original, roadRequest), 409, { error: 'trip_request_mismatch' });
  assert.equal((await s.mark(event)).ok, true);
  const options = { proposal: proposedRoute };
  const forged = await s.complete(event, { ...options, taskId: 't2' });
  assert.equal(forged.received.error, 'invalid_map_draft_reply');
  const forgedRoad = await s.complete(event, { ...options, mutate(draft) {
    Object.assign(draft.legs[0], { status: 'ready', geometry: success({}).geometry, durationSeconds: 99 });
  } });
  assert.equal(forgedRoad.received.error, 'invalid_map_draft_reply');
  assert.equal(calls.length, 0);
  const done = await s.complete(event, options);
  assert.equal(done.received.ok, true);
  const { draft } = done;
  const expected = { draft: { ...draft, legs: [
    { ...draft.legs[0], status: 'ready', geometry: success({}).geometry, durationSeconds: 420 },
    { ...draft.legs[1], status: 'unavailable' },
  ] } };
  await expect(finished(s, original), 200, expected);
  await expect(s.start(original, roadRequest, undefined, optIn), 200, expected);
  await expect(s.status(unknown), 404, { error: 'trip_receipt_unknown' });
  assert.equal((await s.complete(event, options)).received.ok, true);
  assert.equal(calls.length, 2);
  for (const [i, call] of calls.entries()) {
    const publicEndpoint = ({ placeId, longitude, latitude }) => ({ placeId, longitude, latitude });
    assert.deepEqual(call, {
      taskId: 't1', revision: event.data.travel_plan_v1.revision, coordinateSystem: 'GCJ-02',
      from: publicEndpoint(roadRequest.selectedPlaces[i]), to: publicEndpoint(roadRequest.selectedPlaces[i + 1]),
      mode: proposedRoute.modes[i],
    });
  }

  await expect(s.start(unknown, roadRequest), 202, waiting);
  const later = s.events[1];
  await s.mark(later, 't2');
  const legacy = await s.complete(later, { ...options, taskId: 't2' });
  await expect(s.status(unknown), 200, { draft: legacy.draft });
  assert.equal(calls.length, 2);
});

test('opt-in without a provider preserves the validated stop-only result', async (t) => {
  const s = await scenario(t);
  const authorization = key();
  await expect(s.start(authorization, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  await s.mark(event);
  const done = await s.complete(event, { proposal: proposedRoute });
  assert.equal(done.received.ok, true);
  await expect(s.status(authorization), 200, { draft: done.draft });
});

test('a draft arriving before the trusted started notice still gets its road lookup (#362)', async (t) => {
  const calls = [];
  const s = await scenario(t, { roadLookup(binding) {
    calls.push(binding);
    return binding.mode === 'walk' ? success(binding) : null;
  } });
  const authorization = key();
  await expect(s.start(authorization, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  // Draft first: no trusted notice yet, so no road call may run and
  // the receipt must stay pending instead of settling with legs
  // that promise a query nobody will execute.
  const done = await s.complete(event, { proposal: proposedRoute });
  assert.equal(done.received.ok, true);
  assert.equal(calls.length, 0);
  await expect(s.status(authorization), 202, waiting);
  // A duplicate delivery while waiting stays idempotent.
  assert.equal((await s.complete(event, { proposal: proposedRoute })).received.ok, true);
  // The matching trusted started notice resumes the same receipt.
  assert.equal((await s.mark(event)).ok, true);
  const { draft } = done;
  await expect(finished(s, authorization), 200, { draft: { ...draft, legs: [
    { ...draft.legs[0], status: 'ready', geometry: success({}).geometry, durationSeconds: 420 },
    { ...draft.legs[1], status: 'unavailable' },
  ] } });
  assert.equal(calls.length, 2);
  assert.ok(calls.every((call) => call.taskId === 't1'));
});

test('a created notice before the draft does not authorize roads; the later started does (#362)', async (t) => {
  const calls = [];
  const s = await scenario(t, { roadLookup(binding) {
    calls.push(binding);
    return success(binding);
  } });
  const authorization = key();
  await expect(s.start(authorization, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  const created = await s.bridge.handle(envelope('action', {
    name: TRIP_PROGRESS_ACTION,
    input: { message_id: event.message.id, revision: event.data.travel_plan_v1.revision,
      task_id: 't1', state: 'created' },
  }));
  assert.equal(created.ok, true);
  const done = await s.complete(event, { proposal: proposedRoute });
  assert.equal(done.received.ok, true);
  assert.equal(calls.length, 0);
  await expect(s.status(authorization), 202, waiting);
  assert.equal((await s.mark(event)).ok, true);
  const settled = await finished(s, authorization);
  assert.equal(settled.status, 200);
  const body = await settled.json();
  assert.ok(body.draft.legs.every((leg) => leg.status === 'ready'));
  assert.equal(calls.length, 2);
});

test('no trusted started notice by the deadline degrades legs to unavailable, never pending (#362)', async (t) => {
  let calls = 0;
  const s = await scenario(t, { asyncTimeoutMs: 300, roadLookup() { calls++; return null; } });
  const authorization = key();
  await expect(s.start(authorization, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  const done = await s.complete(event, { proposal: proposedRoute });
  assert.equal(done.received.ok, true);
  await expect(s.status(authorization), 202, waiting);
  await sleep(360);
  const degraded = { draft: { ...done.draft,
    legs: done.draft.legs.map((leg) => ({ ...leg, status: 'unavailable' })) } };
  await expect(s.status(authorization), 200, degraded);
  assert.equal(calls, 0);
  // A started notice after the deadline cannot revive the receipt.
  assert.equal((await s.mark(event)).ok, false);
  await expect(s.status(authorization), 200, degraded);
});

test('a validated single-stop draft with no legs settles without the started notice (#464)', async (t) => {
  let calls = 0;
  const s = await scenario(t, { roadLookup() { calls++; return null; } });
  const authorization = key(), other = key();
  // Road evidence opted in and a provider configured, but the draft
  // has one stop and no leg to query: waiting for the trusted
  // started notice would hold the receipt and block the next order.
  await expect(s.start(authorization, request, undefined, optIn), 202, waiting);
  const [event] = s.events;
  const done = await s.complete(event);
  assert.equal(done.received.ok, true, done.received.error);
  assert.equal(done.draft.legs.length, 0);
  await expect(s.status(authorization), 200, { draft: done.draft });
  assert.equal(calls, 0);
  // The dispatch slot is free for the next normal request.
  await expect(s.start(other), 202, waiting);
});

const transitOnly = { ...proposedRoute, modes: ['publicTransit', 'publicTransit'] };
const noRoads = (draft) => ({ draft: { ...draft,
  legs: draft.legs.map((leg) => ({ ...leg, status: 'unavailable' })) } });

test('AMap settles transit-only drafts without started but waits for mixed routes (#786)', async (t) => {
  let calls = 0;
  const roadLookup = createAmapRoadLookup({ apiKey: 'fixture', fetchImpl() {
    calls++;
    return Response.json({ status: '0' });
  } });
  const s = await scenario(t, { roadLookup });
  const first = key(), next = key();
  await expect(s.start(first, roadRequest, undefined, optIn), 202, waiting);
  const done = await s.complete(s.events[0], { proposal: transitOnly });
  assert.equal(done.received.ok, true, done.received.error);
  await expect(s.status(first), 200, noRoads(done.draft));
  assert.equal(calls, 0);

  // The next dispatch can start now, but walking still needs a trusted notice.
  await expect(s.start(next, roadRequest, undefined, optIn), 202, waiting);
  const mixed = await s.complete(s.events[1], { proposal: proposedRoute });
  assert.equal(mixed.received.ok, true, mixed.received.error);
  await expect(s.status(next), 202, waiting);
  assert.equal(calls, 0);
  assert.equal((await s.mark(s.events[1])).ok, true);
  await expect(finished(s, next), 200, noRoads(mixed.draft));
  assert.equal(calls, 1);
});

test('an adapter without declared modes can still look up transit after started (#786)', async (t) => {
  const calls = [];
  const s = await scenario(t, { roadLookup({ mode }) { calls.push(mode); return null; } });
  const authorization = key();
  await expect(s.start(authorization, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  const done = await s.complete(event, { proposal: transitOnly });
  assert.equal(done.received.ok, true, done.received.error);
  await expect(s.status(authorization), 202, waiting);
  assert.deepEqual(calls, []);
  assert.equal((await s.mark(event)).ok, true);
  await expect(finished(s, authorization), 200, noRoads(done.draft));
  assert.deepEqual(calls, transitOnly.modes);
});

test('a started notice for a different task than the artifact degrades without road calls (#362)', async (t) => {
  let calls = 0;
  const s = await scenario(t, { roadLookup() { calls++; return null; } });
  const authorization = key();
  await expect(s.start(authorization, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  const done = await s.complete(event, { proposal: proposedRoute });
  assert.equal(done.received.ok, true);
  await expect(s.status(authorization), 202, waiting);
  assert.equal((await s.mark(event, 't2')).ok, true);
  const degraded = { draft: { ...done.draft,
    legs: done.draft.legs.map((leg) => ({ ...leg, status: 'unavailable' })) } };
  await expect(finished(s, authorization), 200, degraded);
  assert.equal(calls, 0);
});

test('a created notice for a different task than the artifact degrades and frees the slot (#829)', async (t) => {
  let calls = 0;
  const s = await scenario(t, { roadLookup() { calls++; return null; } });
  const authorization = key(), next = key();
  await expect(s.start(authorization, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  const done = await s.complete(event, { proposal: proposedRoute });
  assert.equal(done.received.ok, true);
  await expect(s.status(authorization), 202, waiting);
  // Only the created state arrives, but it already binds this receipt
  // to t2: the artifact (t1) can never be authorized by a later
  // started notice, so waiting out the deadline just blocks the slot.
  const created = await s.bridge.handle(envelope('action', {
    name: TRIP_PROGRESS_ACTION,
    input: { message_id: event.message.id, revision: event.data.travel_plan_v1.revision,
      task_id: 't2', state: 'created' },
  }));
  assert.equal(created.ok, true);
  const degraded = { draft: { ...done.draft,
    legs: done.draft.legs.map((leg) => ({ ...leg, status: 'unavailable' })) } };
  await expect(finished(s, authorization), 200, degraded);
  assert.equal(calls, 0);
  // The dispatch slot is free for the next order at once.
  await expect(s.start(next, roadRequest, undefined, optIn), 202, waiting);
});

test('cancelling while a draft waits for its started notice frees the slot, no roads run (#362)', async (t) => {
  let calls = 0;
  const s = await scenario(t, { roadLookup() { calls++; return null; } });
  const authorization = key();
  await expect(s.start(authorization, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  assert.equal((await s.complete(event, { proposal: proposedRoute })).received.ok, true);
  await expect(s.status(authorization), 202, waiting);
  await expect(s.status(authorization, 'DELETE'), 200, { state: 'cancelled' });
  await expect(s.status(authorization), 410, { error: 'trip_receipt_cancelled' });
  assert.equal((await s.mark(event)).ok, false);
  assert.equal(calls, 0);
  await expect(s.start(key(), roadRequest, undefined, optIn), 202, waiting);
});

test('oversized geometry is omitted per leg, without stripping the other road or the stops', async (t) => {
  const s = await scenario(t, { roadLookup(binding) {
    const route = success(binding);
    return binding.mode === 'walk'
      ? { ...route, geometry: Array.from({ length: 2_000 }, (_, i) => [120.14 + i / 1e6, 30.25]) }
      : route;
  } });
  const authorization = key();
  await expect(s.start(authorization, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  await s.mark(event);
  const { received, draft } = await s.complete(event, {
    proposal: { ...proposedRoute, modes: ['walk', 'taxi'] },
  });
  assert.equal(received.ok, true);
  await expect(finished(s, authorization), 200, { draft: { ...draft, legs: [
    { ...draft.legs[0], status: 'unavailable' },
    { ...draft.legs[1], status: 'ready', geometry: success({}).geometry, durationSeconds: 420 },
  ] } });
});

test('the deadline during road lookup aborts provider requests and an old result cannot settle a newer receipt', async (t) => {
  let notify;
  const started = new Promise((resolve) => { notify = resolve; });
  const s = await scenario(t, { asyncTimeoutMs: 500, roadLookup(binding, { signal }) {
    if (binding.mode !== 'walk') return null;
    return new Promise((resume) => notify({ resume, binding, signal }));
  } });
  const original = key(), latest = key();
  await expect(s.start(original, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  await s.mark(event);
  const opts = { proposal: proposedRoute };
  const completing = s.complete(event, opts);
  const { resume, binding, signal } = await started;
  const duplicate = await s.complete(event, opts);
  assert.equal(duplicate.received.ok, true);
  const { received, draft } = await completing;
  assert.equal(received.ok, true, received.error);
  await sleep(530);
  assert.equal(signal.aborted, true);
  // The draft was confirmed before the deadline, so expiry degrades its
  // legs instead of reporting a model timeout and dropping the stops.
  const degraded = { draft: { ...draft, legs: draft.legs.map((leg) => ({ ...leg, status: 'unavailable' })) } };
  await expect(s.status(original), 200, degraded);
  await expect(s.start(latest, roadRequest, undefined, optIn), 202, waiting);
  resume(success(binding));
  await sleep(15);
  await expect(s.status(latest), 202, waiting);
});

test('a draft confirmed before the deadline survives road lookup crossing it, legs degraded', async (t) => {
  let notify;
  const started = new Promise((resolve) => { notify = resolve; });
  const s = await scenario(t, { asyncTimeoutMs: 400, roadLookup(binding, { signal }) {
    if (binding.mode !== 'walk') return null;
    return new Promise((resume) => notify({ resume, binding, signal }));
  } });
  const original = key(), latest = key();
  await expect(s.start(original, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  assert.equal((await s.mark(event)).ok, true);
  const completing = s.complete(event, { proposal: proposedRoute });
  const { resume, binding, signal } = await started;
  const { received, draft } = await completing;
  assert.equal(received.ok, true, received.error);
  // The validated draft is confirmed; only the optional road lookup is
  // still running when the overall deadline passes.
  await sleep(450);
  assert.equal(signal.aborted, true);
  const degraded = { draft: { ...draft, legs: draft.legs.map((leg) => ({ ...leg, status: 'unavailable' })) } };
  assert.equal(degraded.draft.stops.length, 3);
  await expect(s.status(original), 200, degraded);
  await expect(s.start(original, roadRequest, undefined, optIn), 200, degraded);
  // The slot is free and a late road result cannot rewrite the degraded draft.
  await expect(s.start(latest, roadRequest, undefined, optIn), 202, waiting);
  resume(success(binding));
  await sleep(15);
  await expect(s.status(original), 200, degraded);
  await expect(s.status(latest), 202, waiting);
  assert.equal((await s.complete(event, { proposal: proposedRoute })).received.ok, true);
});

test('deadline during road lookup keeps the finished leg and degrades only the unfinished one', async (t) => {
  let notify;
  const taxiStarted = new Promise((resolve) => { notify = resolve; });
  const s = await scenario(t, { asyncTimeoutMs: 800, roadLookup(binding, { signal }) {
    if (binding.mode === 'walk') return success(binding);
    return new Promise((resume) => notify({ resume, binding, signal }));
  } });
  const authorization = key();
  await expect(s.start(authorization, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  assert.equal((await s.mark(event)).ok, true);
  const { received, draft } = await s.complete(event, {
    proposal: { ...proposedRoute, modes: ['walk', 'taxi'] },
  });
  assert.equal(received.ok, true, received.error);
  const taxi = await taxiStarted;
  // The walk leg has already returned; only the taxi lookup is outstanding,
  // so the receipt is still pending until the overall deadline.
  await sleep(30);
  await expect(s.status(authorization), 202, waiting);
  let terminal;
  for (let i = 0; i < 200 && !terminal; i++) {
    const response = await s.status(authorization);
    if (response.status !== 202) terminal = response;
    else { await response.json(); await sleep(5); }
  }
  assert.ok(terminal, 'the receipt did not settle at the overall deadline');
  assert.equal(taxi.signal.aborted, true);
  const expected = { draft: { ...draft, legs: [
    { ...draft.legs[0], status: 'ready', geometry: success({}).geometry, durationSeconds: 420 },
    { ...draft.legs[1], status: 'unavailable' },
  ] } };
  assert.equal(expected.draft.stops.length, 3);
  await expect(terminal, 200, expected);
  // A late taxi result cannot rewrite the settled receipt.
  taxi.resume(success(taxi.binding));
  await sleep(15);
  await expect(s.status(authorization), 200, expected);
});

test('deadline during road lookup does not keep a finished leg that exceeds the wire budget', async (t) => {
  let notify;
  const taxiStarted = new Promise((resolve) => { notify = resolve; });
  const s = await scenario(t, { asyncTimeoutMs: 800, roadLookup(binding, { signal }) {
    if (binding.mode === 'walk') {
      return { ...success(binding),
        geometry: Array.from({ length: 2_000 }, (_, i) => [120.14 + i / 1e6, 30.25]) };
    }
    return new Promise((resume) => notify({ resume, binding, signal }));
  } });
  const authorization = key();
  await expect(s.start(authorization, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  assert.equal((await s.mark(event)).ok, true);
  const { received, draft } = await s.complete(event, {
    proposal: { ...proposedRoute, modes: ['walk', 'taxi'] },
  });
  assert.equal(received.ok, true, received.error);
  const taxi = await taxiStarted;
  await sleep(30);
  await expect(s.status(authorization), 202, waiting);
  let terminal;
  for (let i = 0; i < 200 && !terminal; i++) {
    const response = await s.status(authorization);
    if (response.status !== 202) terminal = response;
    else { await response.json(); await sleep(5); }
  }
  assert.ok(terminal, 'the receipt did not settle at the overall deadline');
  assert.equal(taxi.signal.aborted, true);
  await expect(terminal, 200, { draft: { ...draft,
    legs: draft.legs.map((leg) => ({ ...leg, status: 'unavailable' })) } });
  taxi.resume(success(taxi.binding));
});

test('multipart road negotiation stays bound to the original receipt, without changing legacy output', async (t) => {
  const parts=[[[120.14,30.25],[120.142,30.252]],[[120.143,30.253],[120.15,30.27]]];
  const seen=[];
  const s=await scenario(t,{roadLookup(binding,{allowMultipart}){
    seen.push(allowMultipart);
    return binding.mode==='walk'?{...binding,geometryParts:parts,durationSeconds:420}:null;
  }});
  const newVersion='amap-v5-parts';
  for(const [version,ready] of [[optIn,false],[newVersion,true]]){
    const authorization=key();
    await expect(s.start(authorization,roadRequest,undefined,version),202,waiting);
    const event=s.events.at(-1);
    await expect(s.start(authorization,roadRequest,undefined,ready?optIn:newVersion),409,{error:'trip_request_mismatch'});
    assert.equal((await s.mark(event)).ok,true);
    const done=await s.complete(event,{proposal:proposedRoute});
    assert.equal(done.received.ok,true);
    await expect(finished(s,authorization),200,{draft:{...done.draft,legs:[
      ready?{...done.draft.legs[0],status:'ready',geometryParts:parts,durationSeconds:420}:{...done.draft.legs[0],status:'unavailable'},
      {...done.draft.legs[1],status:'unavailable'},
    ]}});
  }
  assert.deepEqual(seen,[false,false,true,true]);
});


test('explicit native trip refusal ends only its original receipt immediately', async (t) => {
  const s = await scenario(t);
  const original = key(), another = key();
  await expect(s.start(original), 202, waiting);
  const [event] = s.events;
  const reply = (message_id, text) => s.bridge.handle(envelope('action', {
    name: 'message.reply', input: { message_id, content: { type: 'markdown', text } },
  }));
  assert.equal((await reply('another-message', 'TRIP_PLAN_UNAVAILABLE')).ok, false);
  assert.equal((await reply(event.message.id, 'Still planning')).ok, false);
  await expect(s.status(original), 202, waiting);
  const refusal = await reply(event.message.id, 'TRIP_PLAN_UNAVAILABLE');
  assert.equal(refusal.ok, true, refusal.error);
  await expect(s.status(original), 502, { error: 'plan_trip_unavailable' });
  await expect(s.start(another), 202, waiting);
  const second = await s.complete(s.events[1]);
  await expect(s.status(another), 200, { draft: second.draft });
  assert.deepEqual(await reply(event.message.id, 'TRIP_PLAN_UNAVAILABLE'), refusal);
  await expect(s.status(original), 502, { error: 'plan_trip_unavailable' });
  await expect(s.status(another), 200, { draft: second.draft });
});

const abandoned = { error: 'trip_receipt_cancelled' };
const cancelled = { state: 'cancelled' };

test('only the original receipt can cancel; releasing it waits for the valid native reply', async (t) => {
  const s = await scenario(t, { roadLookup: assert.fail });
  const original = key(), stranger = key();
  await expect(s.start(original, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  assert.equal((await s.mark(event)).ok, true);
  await expect(s.status(undefined, 'DELETE'), 404, { error: 'trip_receipt_unknown' });
  await expect(s.status(stranger, 'DELETE'), 404, { error: 'trip_receipt_unknown' });
  await expect(s.status(original, 'DELETE'), 200, cancelled);
  await expect(s.status(original, 'DELETE'), 200, cancelled);
  const status = await s.status(original);
  assert.equal(status.headers.get(TRIP_PROGRESS_HEADER), null);
  await expect(status, 410, abandoned);
  await expect(s.start(original, roadRequest, undefined, optIn), 410, abandoned);
  await expect(s.start(stranger), 429, { error: 'itinerary_busy' });
  assert.equal(s.events.length, 1);

  const forged = await s.complete(event, { proposal: proposedRoute, mutate(draft) { draft.revision = 'stale'; } });
  assert.equal(forged.received.error, 'invalid_map_draft_reply');
  await expect(s.start(stranger), 429, { error: 'itinerary_busy' });

  assert.equal((await s.complete(event, { proposal: proposedRoute })).received.ok, true);
  await expect(s.status(original), 410, abandoned);
  await expect(s.start(stranger), 202, waiting);
  assert.equal((await s.complete(event, { proposal: proposedRoute })).received.ok, true);
  await expect(s.status(stranger), 202, waiting);
  const later = await s.complete(s.events[1]);
  await expect(s.status(stranger), 200, { draft: later.draft });
  await expect(s.status(stranger, 'DELETE'), 409, { error: 'trip_receipt_already_finished' });
  await expect(s.status(stranger), 200, { draft: later.draft });
  await expect(s.status(original), 410, abandoned);
});

test('cancelling after artifact acceptance aborts only the downstream road lookup', async (t) => {
  let entered, walkCalls = 0;
  const started = new Promise((resolve) => { entered = resolve; });
  const s = await scenario(t, { roadLookup(binding, { signal }) {
    if (binding.mode !== 'walk') return null;
    walkCalls++;
    return new Promise((complete) => entered({ binding, signal, complete }));
  } });
  const original = key(), latest = key();
  await expect(s.start(original, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  assert.equal((await s.mark(event)).ok, true);
  const { payload } = await s.prepare(event, { proposal: proposedRoute });
  const action = s.bridge.handle(envelope('action', payload));
  const road = await started;
  const accepted = await action;
  assert.equal(accepted.ok, true, accepted.error);
  await expect(s.status(original), 202, waiting);
  await expect(s.status(original, 'DELETE'), 200, cancelled);
  assert.equal(road.signal.aborted, true);
  // Redelivering the already-accepted file stays a success confirmation,
  // before and after the next receipt completes and replaces the
  // temporary last-delivered ID; it must not restart the road lookup.
  const redeliver = async (id) => {
    const reply = await s.bridge.handle({ ...envelope('action', payload), id });
    assert.equal(reply.request_id, id);
    assert.deepEqual({ ok: reply.ok, result: reply.result }, { ok: true, result: accepted.result });
  };
  await redeliver('retry-before-next');
  await expect(s.start(latest), 202, waiting);
  await redeliver('retry-while-next-pending');
  road.complete(success(road.binding));
  await new Promise((resume) => setImmediate(resume));
  await expect(s.status(original), 410, abandoned);
  await expect(s.status(latest), 202, waiting);
  const newer = await s.complete(s.events[1]);
  assert.equal(newer.received.ok, true, newer.received.error);
  await redeliver('retry-after-next');
  await expect(s.status(original), 410, abandoned);
  await expect(s.status(latest), 200, { draft: newer.draft });
  assert.equal(walkCalls, 1);
});

test('the original deadline still frees a cancelled slot without converting cancellation into timeout', async (t) => {
  const s = await scenario(t, { asyncTimeoutMs: 250 });
  const original = key(), latest = key();
  await expect(s.start(original), 202, waiting);
  await expect(s.status(original, 'DELETE'), 200, cancelled);
  await expect(s.start(latest), 429, { error: 'itinerary_busy' });
  await sleep(290);
  await expect(s.status(original), 410, abandoned);
  await expect(s.status(original, 'DELETE'), 200, cancelled);
  await expect(s.start(latest), 202, waiting);
  const ghost = await s.complete(s.events[0]);
  assert.equal(ghost.received.error, 'unknown_itinerary_request');
  await expect(s.status(latest), 202, waiting);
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

test('trusted native final failure ends only its receipt and releases the dispatch slot', async (t) => {
  const s = await scenario(t);
  const original = key(), another = key();
  await expect(s.start(original), 202, waiting);
  const [event] = s.events;
  assert.equal((await s.mark(event)).ok, true);
  const fail = (overrides = {}) => s.bridge.handle(envelope('action', {
    name: TRIP_PROGRESS_ACTION,
    input: { message_id: event.message.id, revision: event.data.travel_plan_v1.revision,
      task_id: 't1', state: 'failed', ...overrides },
  }));
  // A notice for another message, revision or task must not end this receipt.
  for (const overrides of [{ message_id: 'another-message' }, { revision: 'older-revision' }, { task_id: 't2' }]) {
    assert.equal((await fail(overrides)).ok, false);
  }
  await expect(s.status(original), 202, waiting);
  await expect(s.start(another), 429, { error: 'itinerary_busy' });

  assert.deepEqual((await fail()).result, { failed: true });
  const terminal = await s.status(original);
  assert.equal(terminal.headers.get(TRIP_PROGRESS_HEADER), null);
  await expect(terminal, 502, { error: 'plan_trip_failed' });
  await expect(s.start(original), 502, { error: 'plan_trip_failed' });

  // The slot is free at once; the next receipt is unaffected by late notices
  // or a late refusal for the failed task.
  await expect(s.start(another), 202, waiting);
  assert.equal((await fail()).ok, false);
  const lateRefusal = await s.bridge.handle(envelope('action', {
    name: 'message.reply',
    input: { message_id: event.message.id, content: { type: 'markdown', text: 'TRIP_PLAN_UNAVAILABLE' } },
  }));
  assert.equal(lateRefusal.ok, true, lateRefusal.error);
  await expect(s.status(another), 202, waiting);
  const second = await s.complete(s.events[1], { taskId: 't2' });
  assert.equal(second.received.ok, true, second.received.error);
  await expect(s.status(another), 200, { draft: second.draft });
  await expect(s.status(original), 502, { error: 'plan_trip_failed' });
});

test('native final failure drains a cancelled receipt without reviving it', async (t) => {
  const s = await scenario(t);
  const original = key(), another = key();
  await expect(s.start(original), 202, waiting);
  const [event] = s.events;
  assert.equal((await s.mark(event)).ok, true);
  await expect(s.status(original, 'DELETE'), 200, cancelled);
  await expect(s.start(another), 429, { error: 'itinerary_busy' });
  const failed = await s.bridge.handle(envelope('action', {
    name: TRIP_PROGRESS_ACTION,
    input: { message_id: event.message.id, revision: event.data.travel_plan_v1.revision,
      task_id: 't1', state: 'failed' },
  }));
  assert.deepEqual(failed.result, { failed: true });
  await expect(s.status(original), 410, abandoned);
  await expect(s.start(another), 202, waiting);
});

test('native final failure also ends a blocking draft request instead of its deadline', async (t) => {
  const s = await scenario(t);
  const response = fetch(s.url + '/api/plan-trip', {
    method: 'POST', body: JSON.stringify(request),
    headers: { 'content-type': 'application/json' },
  });
  for (let i = 0; i < 100 && s.events.length === 0; i++) await sleep(5);
  assert.equal(s.events.length, 1);
  const [event] = s.events;
  const failed = await s.bridge.handle(envelope('action', {
    name: TRIP_PROGRESS_ACTION,
    input: { message_id: event.message.id, revision: event.data.travel_plan_v1.revision,
      task_id: 't1', state: 'failed' },
  }));
  assert.deepEqual(failed.result, { failed: true });
  await expect(response, 502, { error: 'plan_trip_failed' });
});

const stopNotice = (s, event, overrides = {}) => s.bridge.handle(envelope('action', {
  name: TRIP_PROGRESS_ACTION,
  input: { message_id: event.message.id, revision: event.data.travel_plan_v1.revision,
    task_id: 't1', state: 'stopped', ...overrides },
}));

test('trusted native task stop ends only its started receipt and releases the dispatch slot', async (t) => {
  const s = await scenario(t);
  const original = key(), another = key();
  await expect(s.start(original), 202, waiting);
  const [event] = s.events;
  assert.equal((await s.mark(event)).ok, true);
  // A stop notice for another message, revision or task must not end this receipt.
  for (const overrides of [{ message_id: 'another-message' }, { revision: 'older-revision' }, { task_id: 't2' }]) {
    assert.equal((await stopNotice(s, event, overrides)).ok, false);
  }
  const pending = await s.status(original);
  assert.equal(pending.headers.get(TRIP_PROGRESS_HEADER), 't1 started');
  await expect(pending, 202, waiting);
  await expect(s.start(another), 429, { error: 'itinerary_busy' });

  assert.deepEqual((await stopNotice(s, event)).result, { stopped: true });
  const terminal = await s.status(original);
  assert.equal(terminal.headers.get(TRIP_PROGRESS_HEADER), null);
  await expect(terminal, 502, { error: 'plan_trip_stopped' });
  await expect(s.start(original), 502, { error: 'plan_trip_stopped' });

  // The slot is free at once, without waiting for the receipt deadline, and a
  // late duplicate stop notice cannot end the next receipt.
  await expect(s.start(another), 202, waiting);
  assert.equal((await stopNotice(s, event)).ok, false);
  await expect(s.status(another), 202, waiting);
  const second = await s.complete(s.events[1], { taskId: 't2' });
  assert.equal(second.received.ok, true, second.received.error);
  await expect(s.status(another), 200, { draft: second.draft });
  await expect(s.status(original), 502, { error: 'plan_trip_stopped' });
});

test('native task stop also ends a receipt whose task never started', async (t) => {
  for (const created of [true, false]) {
    const s = await scenario(t);
    const original = key(), another = key();
    await expect(s.start(original), 202, waiting);
    const [event] = s.events;
    if (created) {
      const marked = await s.bridge.handle(envelope('action', { name: TRIP_PROGRESS_ACTION, input: {
        message_id: event.message.id, revision: event.data.travel_plan_v1.revision,
        task_id: 't1', state: 'created',
      } }));
      assert.deepEqual(marked.result, { updated: true });
    }
    assert.deepEqual((await stopNotice(s, event)).result, { stopped: true });
    await expect(s.status(original), 502, { error: 'plan_trip_stopped' });
    await expect(s.start(another), 202, waiting);
  }
});

test('native task stop drains a phone-cancelled receipt without reviving it', async (t) => {
  const s = await scenario(t);
  const original = key(), another = key();
  await expect(s.start(original), 202, waiting);
  const [event] = s.events;
  assert.equal((await s.mark(event)).ok, true);
  // Cancelling on the phone only stops waiting; the slot stays occupied
  // until the native task itself ends.
  await expect(s.status(original, 'DELETE'), 200, cancelled);
  await expect(s.start(another), 429, { error: 'itinerary_busy' });
  assert.deepEqual((await stopNotice(s, event)).result, { stopped: true });
  await expect(s.status(original), 410, abandoned);
  await expect(s.start(another), 202, waiting);
});

test('a late native task stop never overwrites a delivered or accepted draft', async (t) => {
  const s = await scenario(t);
  const original = key(), another = key();
  await expect(s.start(original), 202, waiting);
  const [event] = s.events;
  assert.equal((await s.mark(event)).ok, true);
  const { received, draft } = await s.complete(event);
  assert.equal(received.ok, true, received.error);
  await expect(s.status(original), 200, { draft });
  assert.equal((await stopNotice(s, event)).ok, false);
  await expect(s.status(original), 200, { draft });
  await expect(s.start(another), 202, waiting);
  assert.equal((await stopNotice(s, event)).ok, false);
  await expect(s.status(another), 202, waiting);
  await expect(s.status(original), 200, { draft });
});

test('native task stop does not preempt an accepted draft still enriching roads', async (t) => {
  let entered;
  const started = new Promise((resolve) => { entered = resolve; });
  const s = await scenario(t, { roadLookup(binding, { signal }) {
    if (binding.mode !== 'walk') return null;
    return new Promise((complete) => entered({ binding, signal, complete }));
  } });
  const original = key();
  await expect(s.start(original, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  assert.equal((await s.mark(event)).ok, true);
  const { payload } = await s.prepare(event, { proposal: proposedRoute });
  const action = s.bridge.handle(envelope('action', payload));
  const road = await started;
  assert.equal((await action).ok, true);
  // The validated draft already arrived; it wins over the late stop notice.
  assert.deepEqual((await stopNotice(s, event)).result, { updated: false });
  await expect(s.status(original), 202, waiting);
  road.complete(success(road.binding));
  const done = await finished(s, original);
  assert.equal(done.status, 200);
  assert.ok((await done.json()).draft);
});

test('Prefer list carrying respond-async alongside other preferences is still async (#212)', async (t) => {
  // RFC 7240: Prefer is a list and preference names are case-insensitive.
  // An unimplemented companion preference (wait=10) is ignored, not a
  // reason to reject the supported road-evidence protocol.
  for (const prefer of ['respond-async, wait=10', 'wait=10, respond-async', 'Respond-Async']) {
    const s = await scenario(t);
    const authorization = key();
    await expect(s.start(authorization, roadRequest, undefined, 'amap-v5-parts', prefer), 202, waiting);
    assert.equal(s.events.length, 1, prefer);
    await expect(s.status(authorization), 202, waiting);
  }
  // Without the async token the road header is still rejected, and a
  // merely similar token does not count as respond-async.
  for (const prefer of ['wait=10', 'respond-asyncx']) {
    const s = await scenario(t);
    const authorization = key();
    await expect(s.start(authorization, roadRequest, undefined, 'amap-v5-parts', prefer),
      400, { error: 'invalid_trip_route_evidence' });
    assert.equal(s.events.length, 0, prefer);
    await expect(s.status(authorization), 404, { error: 'trip_receipt_unknown' });
  }
});

test('quoted Prefer extension values are not list separators (#363)', async (t) => {
  // RFC 7240 §2: a preference value may be a quoted-string, so commas
  // (and escaped quotes) inside it do not split the preference list.
  // respond-async only counts as a standalone preference name.
  const sync = await scenario(t, { timeoutMs: 2_000 });
  const pending = sync.start(undefined, request, undefined, undefined,
    'client-note="alpha,respond-async,beta"');
  for (let i = 0; i < 200 && !sync.events.length; i++) await sleep(5);
  assert.equal(sync.events.length, 1, 'quoted respond-async still dispatches synchronously');
  const { received, draft } = await sync.complete(sync.events[0]);
  assert.equal(received.ok, true, received.error);
  await expect(pending, 200, { draft });

  for (const prefer of [
    'client-note="a\\",respond-async", respond-async',
    'respond-async; note="x,y", wait=10',
  ]) {
    const s = await scenario(t);
    const authorization = key();
    await expect(s.start(authorization, request, undefined, undefined, prefer), 202, waiting);
    assert.equal(s.events.length, 1, prefer);
    await expect(s.status(authorization), 202, waiting);
  }
});

test('an oversized duplicate reply cannot fail a validated draft awaiting roads (#547)', async (t) => {
  let releaseRoad;
  const roadGate = new Promise((resolve) => { releaseRoad = resolve; });
  const s = await scenario(t, { roadLookup(binding) {
    return roadGate.then(() => binding.mode === 'walk' ? success(binding) : null);
  } });
  const authorization = key();
  await expect(s.start(authorization, roadRequest, undefined, optIn), 202, waiting);
  const [event] = s.events;
  assert.equal((await s.mark(event)).ok, true);
  const done = await s.complete(event, { proposal: proposedRoute });
  assert.equal(done.received.ok, true);
  // The draft is validated and road lookup is in flight. A late
  // duplicate reply for the same message, rejected by the transport
  // as oversized, must be refused without failing the receipt.
  const huge = JSON.stringify(envelope('action', {
    name: 'message.reply',
    input: { message_id: event.message.id,
      content: { type: 'markdown', text: 'x'.repeat(64_001) } },
  }));
  const rejected = s.bridge.handleOversizedLine(huge);
  assert.equal(rejected.ok, false);
  assert.equal(rejected.error, 'request_too_large');
  await expect(s.status(authorization), 202, waiting);
  releaseRoad();
  const { draft } = done;
  await expect(finished(s, authorization), 200, { draft: { ...draft, legs: [
    { ...draft.legs[0], status: 'ready', geometry: success({}).geometry, durationSeconds: 420 },
    { ...draft.legs[1], status: 'unavailable' },
  ] } });
});
