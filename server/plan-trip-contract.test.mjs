import assert from 'node:assert/strict';
import test from 'node:test';

import { buildPlanTripDraft, validatePlanTripRequest } from './plan-trip-contract.mjs';

const crs = 'GCJ-02';
const places = [
  { placeId: 'A', name: '地点甲', longitude: 120.12, latitude: 30.25 },
  { placeId: 'B', name: '地点乙', longitude: 120.17, latitude: 30.26 },
  { placeId: 'C', name: '地点丙', longitude: 120.20, latitude: 30.27 },
];
const [a, b, c] = places;
const makeRequest = (overrides = {}) => ({ goal: '半日出行', coordinateSystem: crs, selectedPlaces: places, ...overrides });
const proposal = (ids, modes = ['walk', 'taxi'], notes = ['带伞']) => ({
  stops: ids.map((id) => typeof id === 'string' ? { placeId: id } : id), modes, notes,
});
const build = ({
  request = makeRequest(), revision = 'rev-2', reply = proposal(['A', 'B', 'C']), ...adapter
} = {}) => buildPlanTripDraft({ request, revision,
  proposalText: typeof reply === 'string' ? reply : JSON.stringify(reply), ...adapter });
const fault = (fn, status, code) => assert.throws(fn, { status, code });

function endpoint({ placeId, longitude, latitude }) {
  return { placeId, longitude, latitude };
}

function evidence(from = a, to = b, mode = 'walk') {
  return {
    revision: 'rev-2', coordinateSystem: crs, from: endpoint(from), to: endpoint(to), mode, status: 'ready',
    geometry: [[from.longitude, from.latitude], [to.longitude, to.latitude]], durationSeconds: 540,
  };
}

test('replanning preserves an existing visited note at the Unicode boundary (#813)', () => {
  const note = '字'.repeat(179) + '🌏';
  const request = makeRequest({ existingDraft: { stops: [{ ...a, note }] }, lockedVisited: ['A'] });
  const draft = build({ request });
  assert.deepEqual(draft.stops[0], { ...a, note, lockedVisited: true });
  assert.throws(() => validatePlanTripRequest({
    ...request, existingDraft: { stops: [{ ...a, note: note + '字' }] },
  }), { status: 400, code: 'invalid_plan_trip_places' });
});

test('one proposal yields an editable map DTO with selected coordinates and no synthetic roads', () => {
  const result = build({ reply: proposal(['C', { placeId: 'A', note: '先到入口' }, 'B']) });
  assert.equal(result.status, 'draft');
  assert.equal(result.revision, 'rev-2');
  assert.equal(result.coordinateSystem, crs);
  assert.deepEqual(result.stops, [
    { ...c, lockedVisited: false }, { ...a, note: '先到入口', lockedVisited: false }, { ...b, lockedVisited: false },
  ]);
  assert.deepEqual(result.legs, [
    { fromPlaceId: 'C', toPlaceId: 'A', mode: 'walk', status: 'pending' },
    { fromPlaceId: 'A', toPlaceId: 'B', mode: 'taxi', status: 'pending' },
  ]);
  assert.deepEqual(result.notes, ['带伞']);
});

test('single real stop works without invented transport', () => {
  const dto = build({ request: makeRequest({ selectedPlaces: [c] }), reply: proposal(['C'], [], []) });
  assert.equal(dto.stops.length, 1);
  assert.deepEqual(dto.legs, []);
});

test('locks restore the saved name, coordinates, and note rather than a current conflicting selection', () => {
  const historical = { ...b, name: '旧地点乙', note: '已到访时的备注', longitude: 121.18 };
  const request = makeRequest({
    constraints: '少走路', existingDraft: { stops: [a, historical, c] }, lockedVisited: ['C', 'B'],
    selectedPlaces: [a, b],
  });
  const normalized = validatePlanTripRequest(request);
  assert.deepEqual(normalized.locked, [historical, c]);
  assert.equal(normalized.constraints, '少走路');
  const dto = build({ request, reply: proposal(['B', 'C', 'A']) });
  assert.deepEqual(dto.stops[0], { ...historical, lockedVisited: true });
  assert.deepEqual(dto.stops[1], { ...c, lockedVisited: true });
  fault(() => build({ request, reply: proposal(['C', 'B', 'A']) }), 502, 'invalid_plan_trip_proposal');
  fault(() => build({ request, reply: proposal([{ placeId: 'B', note: '改写旧备注' }, 'C', 'A']) }),
    502, 'invalid_plan_trip_proposal');
});

test('unselected old stops are not allowed back in unless locked', () => {
  const request = makeRequest({
    selectedPlaces: [a], existingDraft: { stops: [a, b, c] }, lockedVisited: ['B'],
  });
  assert.deepEqual(build({ request, reply: proposal(['B', 'A'], ['walk']) }).stops.map((stop) => stop.placeId), ['B', 'A']);
  fault(() => build({ request, reply: proposal(['C', 'B'], ['walk']) }), 502, 'invalid_plan_trip_proposal');
  const completed = makeRequest({ selectedPlaces: [], existingDraft: { stops: [b] }, lockedVisited: ['B'] });
  assert.equal(build({ request: completed, reply: proposal(['B'], []) }).stops[0].lockedVisited, true);
});

test('request forbids forged road evidence and rejects missing, duplicated or invalid places', () => {
  for (const body of [
    makeRequest({ selectedPlaces: [] }),
    makeRequest({ selectedPlaces: Array(1) }),
    makeRequest({ selectedPlaces: [a, a] }),
    makeRequest({ selectedPlaces: [{ ...a, latitude: 90.1 }] }),
    makeRequest({ selectedPlaces: [{ ...a, longitude: '120' }] }),
    makeRequest({ selectedPlaces: [{ ...a, name: ' ' }] }),
    makeRequest({ selectedPlaces: [{ ...a, placeId: '../bad/poi' }] }),
    makeRequest({ existingDraft: null }),
    makeRequest({ lockedVisited: ['A', 'A'], existingDraft: { stops: [a] } }),
  ]) fault(() => validatePlanTripRequest(body), 400, 'invalid_plan_trip_places');
  fault(() => validatePlanTripRequest(makeRequest({ lockedVisited: ['B'], existingDraft: { stops: [a] } })),
    400, 'invalid_locked_stops');
  fault(() => validatePlanTripRequest(makeRequest({ trustedRoadResults: [evidence()] })),
    400, 'invalid_plan_trip_request');
  fault(() => validatePlanTripRequest(makeRequest({ revision: 'rev-2', taskId: 't12' })),
    400, 'invalid_plan_trip_request');
  fault(() => validatePlanTripRequest(makeRequest({ coordinateSystem: 'WGS-84' })),
    400, 'invalid_plan_trip_request');
});

test('proposal accepts only chosen IDs and bounded text, with no mutation directives', () => {
  for (const bad of [
    proposal(['A', 'A', 'B']), proposal(['A', 'B', 'D']), proposal(['A', 'B']),
    proposal([{ placeId: 'A', longitude: 1, latitude: 2 }, 'B', 'C']),
    proposal(['A', 'B', 'C'], ['walk', { mode: 'taxi', minutes: 10 }]),
    { ...proposal(['A', 'B', 'C']), route: [[1, 2], [3, 4]] },
    { ...proposal(['A', 'B', 'C']), save: true, sendTask: true },
    proposal([{ placeId: 'A', note: 'x'.repeat(181) }, 'B', 'C']),
    proposal(['A', 'B', 'C'], ['walk', 'taxi'], ['bad\nline']),
    '```json\n{}\n```', '{oops',
  ]) fault(() => build({ reply: bad }), 502, 'invalid_plan_trip_proposal');
  fault(() => build({ reply: 'TRIP_PLAN_UNAVAILABLE' }), 502, 'plan_trip_unavailable');
});

test('trusted result can fill one leg while keeping other leg unavailable without ETA or geometry', () => {
  const result = evidence();
  const rejected = evidence(b, c, 'taxi');
  rejected.status = 'unavailable';
  delete rejected.durationSeconds;
  delete rejected.geometry;
  const dto = build({ trustedRoadResults: [result, rejected] });
  assert.deepEqual(dto.legs, [
    { fromPlaceId: 'A', toPlaceId: 'B', mode: 'walk', status: 'ready',
      geometry: result.geometry, durationSeconds: 540 },
    { fromPlaceId: 'B', toPlaceId: 'C', mode: 'taxi', status: 'unavailable' },
  ]);
  result.geometry[0][0] += 1;
  assert.equal(dto.legs[0].geometry[0][0], a.longitude);
});

test('late, reversed, differing mode/coordinates or coordinate system never attach road data', () => {
  const mismatched = [
    { ...evidence(), revision: 'rev-1' },
    { ...evidence(), mode: 'publicTransit' },
    { ...evidence(), coordinateSystem: 'WGS-84' },
    evidence(b, a),
    { ...evidence(), to: { ...endpoint(b), longitude: b.longitude + 0.1 } },
  ];
  assert.ok(build({ trustedRoadResults: mismatched }).legs.every((leg) => leg.status === 'pending'));
  const edited = build({ revision: 'rev-3', reply: proposal(['B', 'A', 'C']),
    trustedRoadResults: [evidence(), { ...evidence(b, a), revision: 'rev-3' }] });
  assert.deepEqual(edited.legs.map((leg) => leg.status), ['ready', 'pending']);
});

test('invalid or duplicate matching results cannot masquerade as usable travel data', () => {
  for (const trustedRoadResults of [
    [{ ...evidence(), durationSeconds: -1 }],
    [{ ...evidence(), geometry: [[120, 30], [30, 120]] }],
    [{ ...evidence(), geometry: [[120, 30], ['120', 30]] }],
    [{ ...evidence(), geometry: [[120, 30], , [121, 30]] }],
    [{ ...evidence(), geometry: [[120, 30]] }],
    [evidence(), evidence()],
  ]) {
    assert.deepEqual(build({ trustedRoadResults }).legs[0],
      { fromPlaceId: 'A', toPlaceId: 'B', mode: 'walk', status: 'unavailable' });
  }
});

test('no mutation or nonlocal side effects are needed to build the draft', () => {
  const request = makeRequest({ selectedPlaces: Object.freeze(places.map((place) => Object.freeze({ ...place }))) });
  const before = JSON.stringify(request);
  const dto = build({ request: Object.freeze(request) });
  dto.stops[0].name = 'other';
  assert.equal(JSON.stringify(request), before);
});

test('replanning must not put a new stop before or among already-visited stops', () => {
  const request = makeRequest({
    selectedPlaces: [b], existingDraft: { stops: [a, b, c] }, lockedVisited: ['C', 'A'],
  });
  fault(() => build({ request, reply: proposal(['B', 'A', 'C']) }), 502, 'invalid_plan_trip_proposal');
  fault(() => build({ request, reply: proposal(['A', 'B', 'C']) }), 502, 'invalid_plan_trip_proposal');
  const draft = build({ request, reply: proposal(['A', 'C', 'B']) });
  assert.deepEqual(draft.stops.map((stop) => [stop.placeId, stop.lockedVisited]),
    [['A', true], ['C', true], ['B', false]]);
});

test('pasted lines are accepted as planning text, but not as stop metadata', () => {
  const goal = '下午出发\r\n少走路';
  const constraints = '带老人\n每站留出休息时间';
  assert.deepEqual(validatePlanTripRequest(makeRequest({ goal, constraints })), {
    goal, constraints, places, locked: [],
  });
  fault(() => validatePlanTripRequest(makeRequest({ goal: '\r\n\t' })), 400, 'invalid_plan_trip_request');
  fault(() => validatePlanTripRequest(makeRequest({ goal: 'a\0b' })), 400, 'invalid_plan_trip_request');
  fault(() => validatePlanTripRequest(makeRequest({ constraints: 'a\u001bb' })), 400, 'invalid_plan_trip_request');
  fault(() => validatePlanTripRequest(makeRequest({ goal: 'a\n'.repeat(121) })), 400, 'invalid_plan_trip_request');
  fault(() => validatePlanTripRequest(makeRequest({ selectedPlaces: [{ ...a, name: 'A\nB' }] })),
    400, 'invalid_plan_trip_places');
});

test('original request and Worker JSON round-trip agree for zero coordinates', () => {
  const request = makeRequest({ selectedPlaces: [{ ...a, longitude: -0, latitude: -0 }] });
  const reply = proposal(['A'], [], []);
  const expected = build({ request, reply });
  const workerDraft = build({ request: JSON.parse(JSON.stringify(request)), reply });
  const artifact = JSON.parse(JSON.stringify(workerDraft));
  assert.deepEqual(artifact, expected);
  assert.equal(expected.stops[0].longitude, 0);
  assert.equal(expected.stops[0].latitude, 0);
});
