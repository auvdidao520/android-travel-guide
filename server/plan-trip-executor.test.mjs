import assert from 'node:assert/strict';
import test from 'node:test';

import { executePlanTrip } from './plan-trip-executor.mjs';

const a = { placeId: 'a', name: '测试甲', longitude: 120.1, latitude: 30.2 };
const b = { placeId: 'b', name: '测试乙', longitude: 120.2, latitude: 30.3 };
const c = { placeId: 'c', name: '测试丙', longitude: 120.3, latitude: 30.4 };
const input = () => ({
  request: { goal: '测试行程', coordinateSystem: 'GCJ-02', selectedPlaces: [a, b, c] },
  proposal: { stops: [{ placeId: 'a' }, { placeId: 'c' }, { placeId: 'b' }], modes: ['walk', 'taxi'], notes: [] },
});
const context = (roadLookup, extra = {}) => ({ taskId: 't42', revision: 'worker-test-revision', roadLookup,
  timeoutMs: 1_000, ...extra });
const fixture = (identity, durationSeconds = 120) => ({
  ...identity, durationSeconds,
  geometry: [[identity.from.longitude, identity.from.latitude], [120.21, 30.31],
    [identity.to.longitude, identity.to.latitude]],
});

test('Worker tool returns one correlated map draft after all adjacent road lookups', async () => {
  const calls = [];
  const result = await executePlanTrip(input(), context((identity, { signal }) => {
    calls.push([identity, signal]);
    return fixture(identity);
  }));
  assert.equal(result.taskId, 't42');
  assert.equal(result.draft.revision, 'worker-test-revision');
  assert.deepEqual(result.draft.stops.map(({ placeId }) => placeId), ['a', 'c', 'b']);
  assert.deepEqual(result.draft.legs.map(({ status, durationSeconds }) => [status, durationSeconds]),
    [['ready', 120], ['ready', 120]]);
  assert.ok(calls.every(([identity, signal]) => identity.taskId === result.taskId
    && identity.revision === result.draft.revision && identity.coordinateSystem === 'GCJ-02'
    && signal instanceof AbortSignal && !signal.aborted));
  assert.deepEqual(calls.map(([{ from, to, mode }]) => [from.placeId, to.placeId, mode]),
    [['a', 'c', 'walk'], ['c', 'b', 'taxi']]);
});

test('a reported failure stays local to its leg; a separate successful leg survives', async () => {
  const { draft } = await executePlanTrip(input(), context((identity) => {
    if (identity.mode === 'walk') throw new Error('private fixture diagnostic');
    return fixture(identity, 220);
  }));
  assert.deepEqual(draft.legs[0], { fromPlaceId: 'a', toPlaceId: 'c', mode: 'walk', status: 'unavailable' });
  assert.equal(draft.legs[1].durationSeconds, 220);
  assert.equal(draft.stops.length, 3);
  assert.ok(!JSON.stringify(draft).includes('private fixture diagnostic'));
});

test('provider no route and malformed geometry return independent unavailable legs', async () => {
  const { draft } = await executePlanTrip(input(), context((identity) => identity.mode === 'walk'
    ? null : { ...fixture(identity), geometry: [[120, 30]] }));
  assert.deepEqual(draft.legs, [
    { fromPlaceId: 'a', toPlaceId: 'c', mode: 'walk', status: 'unavailable' },
    { fromPlaceId: 'c', toPlaceId: 'b', mode: 'taxi', status: 'unavailable' },
  ]);
});

test('a stalled lookup is bounded, sees abort, and cannot replace the draft when it eventually resolves', async () => {
  let stalledSignal, completeLate;
  const { draft } = await executePlanTrip(input(), context((identity, { signal }) => {
    if (identity.mode === 'taxi') return fixture(identity);
    stalledSignal = signal;
    return new Promise((resolve) => { completeLate = () => resolve(fixture(identity)); });
  }, { timeoutMs: 25 }));
  assert.equal(stalledSignal.aborted, true);
  assert.equal(draft.legs[0].status, 'unavailable');
  assert.equal(draft.legs[1].status, 'ready');
  completeLate();
  await Promise.resolve();
  assert.equal(draft.legs[0].status, 'unavailable');
});

test('wrong task, revision, endpoint, or mode cannot reuse a trusted provider reply', async () => {
  for (const mismatch of [
    { taskId: 't41' }, { revision: 'previous' }, { coordinateSystem: 'WGS-84' }, { mode: 'publicTransit' },
    { from: { placeId: 'a', longitude: 120.55, latitude: 30.2 } },
  ]) {
    const { draft } = await executePlanTrip(input(), context((identity) => ({
      ...fixture(identity), ...(identity.mode === 'walk' ? mismatch : {}),
    })));
    assert.equal(draft.legs[0].status, 'unavailable');
    assert.equal(draft.legs[1].status, 'ready');
  }
});

test('untrusted identity and provider options, invalid model proposal, and extra stops make zero lookups', async () => {
  let queries = 0;
  const ctx = context(() => { queries += 1; });
  const candidate = input();
  for (const invalid of [
    { ...candidate, taskId: 't9000' }, { ...candidate, revision: 'other' }, { ...candidate, roadLookup: () => ({}) },
    { ...candidate, request: { ...candidate.request, provider: 'untrusted' } },
    { ...candidate, request: { ...candidate.request, selectedPlaces: [a, b, c, { ...a, placeId: 'd' }] } },
    { ...candidate, proposal: { ...candidate.proposal, taskId: 't9', revision: 'other' } },
  ]) await assert.rejects(executePlanTrip(invalid, ctx));
  await assert.rejects(executePlanTrip(candidate, { ...ctx, timeoutMs: 10_001 }), TypeError);
  assert.equal(queries, 0);
});

test('single stop needs no road calls, and visits still obey the contract', async () => {
  const request = { ...input().request, selectedPlaces: [], existingDraft: { stops: [b] }, lockedVisited: ['b'] };
  const proposal = { stops: [{ placeId: 'b' }], modes: [], notes: [] };
  const { draft } = await executePlanTrip({ request, proposal }, context(() => assert.fail('unexpected lookup')));
  assert.deepEqual(draft.legs, []);
  assert.equal(draft.stops[0].lockedVisited, true);
});

test('a caller changing its input while road lookups run cannot change the validated draft', async () => {
  const req = input();
  req.request.selectedPlaces = req.request.selectedPlaces.map((value) => ({ ...value }));
  const pending = executePlanTrip(req, context((identity) => fixture(identity)));
  req.request.selectedPlaces[0].longitude = 10;
  req.proposal.stops[0].placeId = 'unknown';
  const { draft } = await pending;
  assert.equal(draft.stops[0].longitude, 120.1);
  assert.equal(draft.stops[0].placeId, 'a');
});

test('without an authorized provider, roads are pending, not failed or fabricated', async () => {
  const { draft } = await executePlanTrip(input(), context(undefined));
  assert.deepEqual(draft.legs.map(leg => leg.status), ['pending', 'pending']);
  assert.ok(draft.legs.every(leg => !('geometry' in leg) && !('durationSeconds' in leg)));
  await assert.rejects(executePlanTrip(input(), context(null)), /invalid plan_trip tool context/);
});
test('trusted multipart evidence stays separated, and conflicting or invalid shapes fail', async () => {
  const parts=[[[120.14,30.25],[120.15,30.26]],[[120.16,30.27],[120.17,30.28]]];
  for (const invalid of [null,'both','short','coordinate']) {
    const {draft}=await executePlanTrip(input(),context((binding)=>{
      const {geometry,...valid}=fixture(binding);
      const result={...valid,geometryParts:parts};
      if(invalid==='both') result.geometry=geometry;
      if(invalid==='short') result.geometryParts=[parts[0]];
      if(invalid==='coordinate') result.geometryParts=[parts[0],[[120.16,95],[120.17,30.28]]];
      return result;
    }));
    assert.equal(draft.legs[0].status,invalid?'unavailable':'ready');
    assert.deepEqual(draft.legs[0].geometryParts,invalid?undefined:parts);
    assert.equal(draft.legs[0].geometry,undefined);
  }
});
