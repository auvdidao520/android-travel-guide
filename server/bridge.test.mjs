import assert from 'node:assert/strict';
import test from 'node:test';
import { setTimeout as sleep } from 'node:timers/promises';
import { PassThrough } from 'node:stream';
import { createInterface } from 'node:readline';
import { mkdtemp, mkdir, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { request as httpRequest } from 'node:http';
import { createBridge, runConnector } from './bridge.mjs';
import { buildPlanTripDraft } from './plan-trip-contract.mjs';
import { validateReply } from './contract.mjs';

const places = [
  { id: 'west-lake', name: '西湖' },
  { id: 'lingyin', name: '灵隐寺' },
  { id: 'longjing', name: '龙井村' }
];
const fixture = {
  stops: [
    { placeId: 'lingyin', arrival: '09:00', departure: '10:30' },
    { placeId: 'longjing', arrival: '11:00', departure: '13:30' },
    { placeId: 'west-lake', arrival: '14:30', departure: '16:00' }
  ],
  legs: [
    { fromPlaceId: 'lingyin', toPlaceId: 'longjing', mode: 'publicTransit', minutes: 25 },
    { fromPlaceId: 'longjing', toPlaceId: 'west-lake', mode: 'taxi', minutes: 30 }
  ],
  tips: ['出发前查景点开放时间']
};
const req = (operation, payload = {}) => ({ protocol_version: '0.2', type: 'REQUEST', id: operation, operation, payload });
const start = async (t, opts = {}) => {
  const events = [];
  const bridge = createBridge({ emit: (event) => events.push(event), port: 0, timeoutMs: 1000, ...opts });
  t.after(() => bridge.close());
  assert.equal((await bridge.handle(req('start'))).ok, true);
  const url = 'http://127.0.0.1:' + bridge.server.address().port;
  const itinerary = (body = { places }, signal) => fetch(url + '/api/itinerary', {
    method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body), signal
  });
  const event = async () => {
    for (let i = 0; i < 200 && !events.length; i++) await sleep(5);
    return events.shift();
  };
  return { url, itinerary, event, bridge };
};
const answer = (id, text) => req('action', {
  name: 'message.reply', input: { message_id: id, content: { type: 'markdown', text } }
});
const checkError = async (response, status, error) => {
  assert.equal(response.status, status);
  assert.deepEqual(await response.json(), { error });
};

async function disconnectAfterDispatch({ bridge, itinerary, event }) {
  const closed = new Promise((resolve) => {
    bridge.server.once('request', (_, response) => response.once('close', resolve));
  });
  const controller = new AbortController();
  const aborted = assert.rejects(itinerary({ places }, controller.signal), { name: 'AbortError' });
  const sent = await event();
  assert.ok(sent?.message.id, 'request reached the connector before the client disconnected');
  controller.abort();
  await Promise.all([aborted, closed]);
  return sent.message.id;
}

test('OVSA-facing stdin/stdout negotiates v0.2 without forwarding secrets', async () => {
  const input = new PassThrough(), output = new PassThrough();
  const flow = runConnector({ input, output, port: 0 });
  const lines = createInterface({ input: output })[Symbol.asyncIterator]();
  const send = async (verb) => {
    input.write(JSON.stringify(req(verb)) + '\n');
    return JSON.parse((await lines.next()).value);
  };
  const spec = await send('spec');
  assert.equal(spec.type, 'RESULT');
  assert.equal(spec.request_id, 'spec');
  assert.equal(spec.result.manifest.name, 'travel-planner');
  assert.equal(spec.result.manifest.actions['message.reply'].interim, false);
  assert.deepEqual(spec.result.manifest.actions['message.reply'].content, ['markdown']);
  assert.deepEqual((await send('check')).result.owner, {
    id: 'coursework-local', target: { chat_id: 'coursework-local' }
  });
  assert.equal((await send('start')).ok, true);
  assert.equal((await send('pause')).ok, true);
  assert.equal((await send('stop')).ok, true);
  await flow;
  output.end();
  await lines.return();
});

test('three places become an OVSA message.created; only matching message.reply resolves HTTP', async (t) => {
  const { itinerary, event, bridge } = await start(t);
  const response = itinerary();
  const sent = await event();
  assert.equal(sent.type, 'EVENT');
  assert.equal(sent.protocol_version, '0.2');
  assert.equal(sent.connector, 'travel-planner');
  assert.equal(sent.instance, sent.connector);
  assert.equal(sent.kind, 'message.created');
  assert.equal(sent.conversation.type, 'p2p');
  assert.equal(sent.subject.id, sent.conversation.id);
  assert.equal(sent.id, 'message:' + sent.message.id);
  assert.ok(sent.content.text.includes(JSON.stringify({ places })));
  assert.deepEqual(sent.reply_route, { action: 'message.reply', input: { message_id: sent.message.id } });
  const unrelated = await bridge.handle(answer('different-id', JSON.stringify(fixture)));
  assert.equal(unrelated.error, 'unknown_itinerary_request');
  await checkError(await itinerary(), 429, 'itinerary_busy');
  const observed = await bridge.handle(answer(sent.message.id, JSON.stringify(fixture)));
  assert.deepEqual(observed.result, { message_id: 'reply:' + sent.message.id });
  const ok = await response;
  assert.equal(ok.status, 200);
  assert.deepEqual(await ok.json(), fixture);
  assert.deepEqual(await bridge.handle(answer(sent.message.id, JSON.stringify(fixture))), observed);
});

test('reject malformed inputs before OVSA dispatch', async (t) => {
  const { url, itinerary } = await start(t, { emit: () => assert.fail('should not dispatch') });
  await checkError(await itinerary({ places: places.slice(0, 2) }), 400, 'invalid_places');
  await checkError(await itinerary({ places: [places[0], places[0], places[2]] }), 400, 'invalid_places');
  await checkError(await itinerary({ places, config: 'unrelated' }), 400, 'invalid_places');
  await checkError(await fetch(url + '/api/itinerary', {
    method: 'POST', headers: { 'content-type': 'application/json' }, body: '{'
  }), 400, 'invalid_json');
  await checkError(await fetch(url + '/api/itinerary', {
    method: 'POST', headers: { 'content-type': 'text/plain' }, body: 'not json'
  }), 415, 'expected_json');
  await checkError(await fetch(url + '/api/itinerary', {
    method: 'POST', headers: { 'content-type': 'application/json' }, body: ' '.repeat(8193)
  }), 413, 'body_too_large');
  await checkError(await fetch(url + '/api/itinerary', {
    method: 'POST', headers: { 'content-type': 'application/json', origin: 'https://example.com' },
    body: JSON.stringify({ places })
  }), 403, 'local_clients_only');
});

test('report upstream refusal or unstructured replies instead of returning fabricated results', async (t) => {
  const { itinerary, event, bridge } = await start(t);
  for (const [reply, code] of [
    ['Sorry, no trip available', 'invalid_ovsa_reply'],
    ['TRIP_PLAN_UNAVAILABLE', 'ovsa_plan_unavailable'],
    [JSON.stringify({ ...fixture, unsupported: true }), 'invalid_ovsa_reply'],
    [JSON.stringify({ ...fixture, tips: [] }), 'invalid_ovsa_reply']
  ]) {
    const result = itinerary();
    const sent = await event();
    await bridge.handle(answer(sent.message.id, reply));
    await checkError(await result, 502, code);
  }
});

test('reject a wrong POI, an out-of-sequence leg, invalid time and trips leaving too little time', () => {
  const wrong = structuredClone(fixture);
  wrong.stops[2].placeId = 'elsewhere';
  assert.throws(() => validateReply(JSON.stringify(wrong), places), /invalid_ovsa_reply/);
  wrong.stops = structuredClone(fixture.stops);
  wrong.legs.reverse();
  assert.throws(() => validateReply(JSON.stringify(wrong), places), /invalid_ovsa_reply/);
  wrong.legs = structuredClone(fixture.legs);
  wrong.stops[0].arrival = '24:00';
  assert.throws(() => validateReply(JSON.stringify(wrong), places), /invalid_ovsa_reply/);
  wrong.stops = structuredClone(fixture.stops);
  wrong.legs[0].minutes = 31;
  assert.throws(() => validateReply(JSON.stringify(wrong), places), /invalid_ovsa_reply/);
});

test('timeout; late reply is refused and pause does not accept new trips', async (t) => {
  const { itinerary, event, bridge } = await start(t, { timeoutMs: 30 });
  const result = itinerary();
  const sent = await event();
  await checkError(await result, 504, 'ovsa_timeout');
  assert.equal((await bridge.handle(answer(sent.message.id, JSON.stringify(fixture)))).error, 'unknown_itinerary_request');
  assert.equal((await bridge.handle(req('pause'))).ok, true);
  await checkError(await itinerary(), 503, 'connector_not_accepting');
});

test('HTTP disconnect keeps the OVSA slot occupied until the matching reply', async (t) => {
  const harness = await start(t);
  const { itinerary, event, bridge } = harness;
  const abandoned = await disconnectAfterDispatch(harness);
  await checkError(await itinerary(), 429, 'itinerary_busy');
  assert.equal((await bridge.handle(answer('other-id', JSON.stringify(fixture)))).error, 'unknown_itinerary_request');
  await checkError(await itinerary(), 429, 'itinerary_busy');
  assert.equal((await bridge.handle(answer(abandoned, JSON.stringify(fixture)))).ok, true);
  const next = itinerary();
  const sent = await event();
  assert.notEqual(sent.message.id, abandoned);
  // A repeated delivery for the abandoned request cannot settle the new one.
  assert.equal((await bridge.handle(answer(abandoned, JSON.stringify(fixture)))).ok, true);
  assert.equal((await bridge.handle(answer(sent.message.id, JSON.stringify(fixture)))).ok, true);
  assert.deepEqual(await (await next).json(), fixture);
});

test('abandoned request releases its slot when the original timeout expires', async (t) => {
  const timeoutMs = 500;
  const harness = await start(t, { timeoutMs });
  const { itinerary, event, bridge } = harness;
  const abandoned = await disconnectAfterDispatch(harness);
  await checkError(await itinerary(), 429, 'itinerary_busy');
  await sleep(timeoutMs);
  const next = itinerary();
  const sent = await event();
  assert.notEqual(sent.message.id, abandoned);
  assert.equal((await bridge.handle(answer(abandoned, JSON.stringify(fixture)))).error, 'unknown_itinerary_request');
  await bridge.handle(answer(sent.message.id, JSON.stringify(fixture)));
  assert.deepEqual(await (await next).json(), fixture);
});

test('pipe write failure is explicit', async (t) => {
  const { itinerary } = await start(t, { emit: () => { throw new Error('test: broken pipe'); } });
  await checkError(await itinerary(), 502, 'connector_pipe_failed');
});

test('optional preferences are validated and forwarded alongside the original POI ids', async (t) => {
  const { itinerary, event, bridge } = await start(t);
  for (const preferences of [' ', 'look\nnow', 'x'.repeat(121), null, 42, {}]) {
    await checkError(await itinerary({ places, preferences }), 400, 'invalid_preferences');
  }
  const preferences = '下午出发，少走路';
  const result = itinerary({ places, preferences });
  const sent = await event();
  assert.ok(sent.content.text.includes(JSON.stringify({ places, preferences })));
  await bridge.handle(answer(sent.message.id, JSON.stringify(fixture)));
  assert.deepEqual(await (await result).json(), fixture);
});

test('concurrent duplicate draft replies share one delivery instead of failing the retry', async (t) => {
  const folder = await mkdtemp(join(tmpdir(), 'trip-draft-race-'));
  t.after(() => rm(folder, { recursive: true, force: true }));
  const { url, event, bridge } = await start(t, { artifactTempDir: folder });
  const request = {
    goal: '走到西湖', coordinateSystem: 'GCJ-02',
    selectedPlaces: [{ placeId: 'lake', name: '西湖', longitude: 120.14, latitude: 30.25 }],
  };
  const response = fetch(url + '/api/plan-trip', {
    method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(request),
  });
  const sent = await event();
  const { request: incoming, revision } = JSON.parse(sent.content.text.split('\n').at(-1));
  const draft = buildPlanTripDraft({
    request: incoming, revision,
    proposalText: JSON.stringify({ stops: [{ placeId: 'lake' }], modes: [], notes: [] }),
  });
  const outbox = join(folder, 'outbox');
  await mkdir(outbox, { recursive: true });
  const path = join(await mkdtemp(join(outbox, 'upload-')), 'map-draft.json');
  await writeFile(path, JSON.stringify({ taskId: 't1', draft }));
  // A failed validation first must not poison the slot for the real reply.
  const invalid = await bridge.handle(req('action', {
    name: 'message.reply',
    input: { message_id: sent.message.id, content: { type: 'markdown', text: 'not a draft' } },
  }));
  assert.equal(invalid.ok, false);
  assert.equal(invalid.error, 'invalid_map_draft_reply');
  const reply = () => bridge.handle(req('action', {
    name: 'message.reply',
    input: { message_id: sent.message.id, content: { type: 'file', name: 'map-draft.json', path } },
  }));
  // Core retrying while the first reply still reads the snapshot must not
  // turn a successful delivery into unknown_itinerary_request.
  const [first, second] = await Promise.all([reply(), reply()]);
  assert.equal(first.ok, true, first.error);
  assert.equal(second.ok, true, second.error);
  assert.deepEqual(first.result, second.result);
  const delivered = await response;
  assert.equal(delivered.status, 200);
  assert.deepEqual(await delivered.json(), { draft });
});

test('accept a case-insensitive localhost Host header', async (t) => {
  const { bridge } = await start(t);
  const port = bridge.server.address().port;
  const status = await new Promise((resolve, reject) => {
    const req = httpRequest(
      { host: '127.0.0.1', port, path: '/health', headers: { host: `LOCALHOST:${port}` } },
      (res) => { res.resume(); res.on('end', () => resolve(res.statusCode)); }
    );
    req.on('error', reject);
    req.end();
  });
  assert.equal(status, 200);
});

test('oversized protocol line settles the pending request with 502 instead of hanging', async (t) => {
  const { itinerary, event, bridge } = await start(t);
  const result = itinerary();
  const sent = await event();
  const huge = JSON.stringify(answer(sent.message.id, 'x'.repeat(64_001)));
  assert.ok(huge.length > 64_000);
  const res = bridge.handleOversizedLine(huge);
  assert.equal(res.type, 'RESULT');
  assert.equal(res.ok, false);
  assert.equal(res.error, 'request_too_large');
  await checkError(await result, 502, 'ovsa_reply_too_large');
  // The slot is free again: a fresh trip is accepted and can be answered.
  const retry = itinerary();
  const resent = await event();
  await bridge.handle(answer(resent.message.id, JSON.stringify(fixture)));
  assert.equal((await retry).status, 200);
});

test('oversized replies from the previous trip and unrelated operations do not finish the current trip', async (t) => {
  const { itinerary, event, bridge } = await start(t);
  const first = itinerary();
  const previous = await event();
  await bridge.handle(answer(previous.message.id, JSON.stringify(fixture)));
  assert.equal((await first).status, 200);

  const result = itinerary();
  const current = await event();
  const large = 'x'.repeat(64_001);
  for (const operation of [answer(previous.message.id, large), req('pause', { note: large })]) {
    assert.deepEqual(bridge.handleOversizedLine(JSON.stringify(operation)), {
      protocol_version: '0.2', type: 'RESULT', request_id: operation.id, ok: false, error: 'request_too_large'
    });
    await checkError(await itinerary(), 429, 'itinerary_busy');
  }
  await bridge.handle(answer(current.message.id, JSON.stringify(fixture)));
  const response = await result;
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), fixture);
});

test('unparseable or over-budget diagnostics cannot settle an itinerary', async (t) => {
  const { itinerary, event, bridge } = await start(t);
  const result = itinerary();
  const current = await event();
  const broken = JSON.stringify(answer(current.message.id, 'x'.repeat(64_001))).slice(0, -1);
  const overBudget = JSON.stringify(answer(current.message.id, 'x'.repeat(128 * 1024)));
  for (const line of [broken, overBudget]) {
    assert.equal(bridge.handleOversizedLine(line), undefined);
    await checkError(await itinerary(), 429, 'itinerary_busy');
  }
  await bridge.handle(answer(current.message.id, JSON.stringify(fixture)));
  assert.equal((await result).status, 200);
});

test('oversized stdin line gets an error RESULT, not silence', async () => {
  const input = new PassThrough(), output = new PassThrough();
  const flow = runConnector({ input, output, port: 0 });
  const lines = createInterface({ input: output })[Symbol.asyncIterator]();
  const huge = JSON.stringify({ ...req('action'), payload: { blob: 'x'.repeat(64_001) } });
  input.write(huge + '\n');
  const res = JSON.parse((await lines.next()).value);
  assert.equal(res.type, 'RESULT');
  assert.equal(res.request_id, 'action');
  assert.equal(res.ok, false);
  assert.equal(res.error, 'request_too_large');
  input.write(JSON.stringify(req('stop')) + '\n');
  assert.equal(JSON.parse((await lines.next()).value).ok, true);
  await flow;
  output.end();
  await lines.return();
});
