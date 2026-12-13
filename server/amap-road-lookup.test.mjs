import assert from 'node:assert/strict';
import test from 'node:test';
import { once } from 'node:events';
import { readFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import { createAmapRoadLookup } from './amap-road-lookup.mjs';

const trip = {
  taskId: 't71', revision: 'origin-revision', mode: 'walk', coordinateSystem: 'GCJ-02',
  from: { placeId: 'a', longitude: 120.14, latitude: 30.25 },
  to: { placeId: 'b', longitude: 120.15, latitude: 30.27 },
};
const line = [[120.14, 30.25], [120.143, 30.261], [120.15, 30.27]];
function response() {
  return {
    status: '1', taskId: 'untrusted', revision: 'ignored',
    route: { origin: '120.140000,30.250000', destination: '120.150000,30.270000', paths: [
      { cost: { duration: '420' }, steps: [
        { polyline: '120.14,30.25;120.143,30.261' },
        { polyline: '120.143,30.261;120.15,30.27' },
      ] },
    ] },
  };
}

test('only supported modes use the fixed AMap web-service URLs and exact endpoints', async () => {
  assert.equal(createAmapRoadLookup({ apiKey: '  ', fetchImpl: assert.fail }), undefined);
  const abort = new AbortController();
  const urls = [];
  const lookup = createAmapRoadLookup({
    apiKey: 'fixture-only', fetchImpl(url, opts) {
      assert.equal(url.origin, 'https://restapi.amap.com');
      assert.deepEqual(Object.fromEntries(url.searchParams), {
        key: 'fixture-only', origin: '120.140000,30.250000', destination: '120.150000,30.270000',
        show_fields: 'cost,polyline',
      });
      assert.equal(opts.signal, abort.signal);
      assert.equal(opts.redirect, 'error');
      urls.push(url.pathname);
      return Response.json(response());
    },
  });
  for (const mode of ['walk', 'taxi']) {
    const binding = { ...trip, mode };
    assert.deepEqual(await lookup(binding, { signal: abort.signal }), {
      ...binding, durationSeconds: 420, geometry: line,
    });
  }
  assert.equal(await lookup({ ...trip, mode: 'publicTransit' }, { signal: abort.signal }), null);
  abort.abort();
  assert.equal(await lookup(trip, { signal: abort.signal }), null);
  assert.deepEqual(urls, ['/v5/direction/walking', '/v5/direction/driving']);
});

test('reject a provider error, missing route, wrong endpoint, misplaced points and invalid duration', async () => {
  for (const mutate of [
    (x) => { x.status = '0'; },
    (x) => { x.route.paths = []; },
    (x) => { x.route.origin = x.route.destination; },
    (x) => { x.route.paths[0].cost.duration = '-3'; },
    (x) => { x.route.paths[0].steps[0].polyline = '120.14,30.25;120.13,36'; },
    (x) => { x.route.paths[0].steps[0].polyline = '120.14,30.25;120.14,93'; },
    (x) => { delete x.route.paths[0].steps[0].polyline; },
  ]) {
    const x = response();
    mutate(x);
    const lookup = createAmapRoadLookup({ apiKey: 'fixture-only', fetchImpl: () => Response.json(x) });
    assert.equal(await lookup(trip, {}), null);
  }
});

test('stop reading oversized and HTTP-error bodies; hide credential-bearing exceptions', async () => {
  for (const status of [200, 503]) {
    let cancelled = 0;
    const lookup = createAmapRoadLookup({ apiKey: 'fixture-only', fetchImpl: () => new Response(
      new ReadableStream({
        start(c) { c.enqueue(new Uint8Array(400_000)); c.enqueue(new Uint8Array(200_000)); },
        cancel() { cancelled++; },
      }), { status },
    ) });
    assert.equal(await lookup(trip, {}), null);
    assert.equal(cancelled, 1);
  }
  const lookup = createAmapRoadLookup({
    apiKey: 'fixture-only', fetchImpl: () => { throw new Error('key=fixture-only'); },
  });
  assert.equal(await lookup(trip, {}), null);
});

test('preserve separated provider lines only for clients accepting multipart roads', async () => {
  const x = response();
  x.route.paths[0].steps[1].polyline = '120.145,30.262;120.15,30.27';
  const lookup = createAmapRoadLookup({apiKey:'fixture-only',fetchImpl:()=>Response.json(x)});
  assert.equal(await lookup(trip,{}), null);
  assert.deepEqual(await lookup(trip,{allowMultipart:true}), {
    ...trip, durationSeconds:420,
    geometryParts:[[[120.14,30.25],[120.143,30.261]],[[120.145,30.262],[120.15,30.27]]],
  });
  x.route.paths[0].steps[1].polyline = '120.14,93;120.15,30.27';
  assert.equal(await lookup(trip,{allowMultipart:true}),null);
});

test('a degenerate separated segment fails the whole road instead of being dropped', async () => {
  // A trailing C;C step dedupes to one point; dropping it would label the
  // remaining A;B part ready with the full-route duration.
  for (const steps of [
    ['120.14,30.25;120.143,30.261', '120.145,30.262;120.145,30.262'],
    ['120.14,30.25;120.143,30.261', '120.145,30.262;120.145,30.262', '120.146,30.263;120.15,30.27'],
    ['120.14,30.25;120.14,30.25', '120.145,30.262;120.15,30.27'],
  ]) {
    const x = response();
    x.route.paths[0].steps = steps.map((polyline) => ({ polyline }));
    const lookup = createAmapRoadLookup({ apiKey: 'fixture-only', fetchImpl: () => Response.json(x) });
    assert.equal(await lookup(trip, { allowMultipart: true }), null, steps.join(' | '));
  }
  // Continuous zero-length steps stay harmless: no segment is closed.
  const x = response();
  x.route.paths[0].steps = [
    { polyline: '120.14,30.25;120.143,30.261' },
    { polyline: '120.143,30.261;120.143,30.261' },
    { polyline: '120.143,30.261;120.15,30.27' },
  ];
  const lookup = createAmapRoadLookup({ apiKey: 'fixture-only', fetchImpl: () => Response.json(x) });
  assert.deepEqual(await lookup(trip, { allowMultipart: true }),
    { ...trip, durationSeconds: 420, geometry: line });
});

test('a later usable candidate in the same response is used when the first cannot be drawn (#355)', async () => {
  const usable = { cost: { duration: '600' }, steps: [
    { polyline: '120.14,30.25;120.146,30.262' },
    { polyline: '120.146,30.262;120.15,30.27' },
  ] };
  const usableLine = [[120.14, 30.25], [120.146, 30.262], [120.15, 30.27]];
  for (const first of [
    { cost: { duration: '420' }, steps: [] },
    { cost: { duration: '420' } },
    { cost: { duration: '0' }, steps: usable.steps },
    { cost: {}, steps: usable.steps },
    null,
  ]) {
    const x = response();
    x.route.paths = [first, usable];
    const lookup = createAmapRoadLookup({ apiKey: 'fixture-only', fetchImpl: () => Response.json(x) });
    // The second candidate's own geometry and duration travel together;
    // nothing is spliced from the unusable first candidate.
    assert.deepEqual(await lookup(trip, {}),
      { ...trip, durationSeconds: 600, geometry: usableLine });
  }
  // No usable candidate at all still reports no road.
  const x = response();
  x.route.paths = [{ cost: { duration: '420' }, steps: [] }, { cost: { duration: '0' }, steps: usable.steps }];
  const lookup = createAmapRoadLookup({ apiKey: 'fixture-only', fetchImpl: () => Response.json(x) });
  assert.equal(await lookup(trip, {}), null);
});

test('a candidate whose polyline never reaches the destination is not a complete road (#562)', async () => {
  const complete = { cost: { duration: '700' }, steps: [
    { polyline: '120.14,30.25;120.145,30.26;120.15,30.27' },
  ] };
  // First candidate hugs the origin and stops kilometres short of the
  // destination, while the response fields claim the right endpoints.
  const short = { cost: { duration: '4600' }, steps: [
    { polyline: '120.14,30.25;120.141,30.251' },
  ] };
  const farStart = { cost: { duration: '4600' }, steps: [
    { polyline: '120.149,30.269;120.15,30.27' },
  ] };
  for (const [paths, expected] of [
    [[short, complete], { durationSeconds: 700, geometry: [[120.14, 30.25], [120.145, 30.26], [120.15, 30.27]] }],
    [[farStart, complete], { durationSeconds: 700, geometry: [[120.14, 30.25], [120.145, 30.26], [120.15, 30.27]] }],
    [[short], null],
    [[farStart], null],
  ]) {
    const x = response();
    x.route.paths = paths;
    const lookup = createAmapRoadLookup({ apiKey: 'fixture-only', fetchImpl: () => Response.json(x) });
    const result = await lookup(trip, {});
    if (expected === null) assert.equal(result, null);
    else assert.deepEqual(result, { ...trip, ...expected });
  }
  // A reasonable road-snap offset at both ends is still the same road.
  const snapped = response();
  snapped.route.paths = [{ cost: { duration: '420' }, steps: [
    { polyline: '120.141,30.251;120.145,30.26;120.149,30.269' },
  ] }];
  const lookup = createAmapRoadLookup({ apiKey: 'fixture-only', fetchImpl: () => Response.json(snapped) });
  assert.deepEqual(await lookup(trip, {}), { ...trip, durationSeconds: 420,
    geometry: [[120.141, 30.251], [120.145, 30.26], [120.149, 30.269]] });
});

test('directed endpoints, the Android shared route fixture (#844)', async (t) => {
  const fixtures = JSON.parse(await readFile(new URL('./route-direction-fixtures.json', import.meta.url), 'utf8'));
  let fixture;
  let requests = 0;
  const stub = createServer((request, reply) => {
    requests++;
    const url = new URL(request.url, 'http://127.0.0.1');
    const payload = { status: '1', route: {
      origin: url.searchParams.get('origin'),
      destination: url.searchParams.get('destination'),
      paths: fixture.candidates.map(({ seconds, lines }) => ({
        cost: { duration: String(seconds) },
        steps: lines.map((line) => ({ polyline: line.map((p) => p.join(',')).join(';') })),
      })),
    } };
    reply.writeHead(200, { 'content-type': 'application/json' }).end(JSON.stringify(payload));
  });
  stub.listen(0, '127.0.0.1');
  await once(stub, 'listening');
  t.after(() => { stub.closeAllConnections(); stub.close(); });
  const lookup = createAmapRoadLookup({
    apiKey: 'fixture-only', fetchImpl(url, options) {
      assert.equal(url.origin, 'https://restapi.amap.com');
      return fetch(`http://127.0.0.1:${stub.address().port}${url.pathname}${url.search}`, options);
    },
  });
  for (const entry of fixtures) {
    await t.test(entry.name, async () => {
      fixture = entry;
      const stop = ([longitude, latitude], placeId) => ({ placeId, longitude, latitude });
      const binding = { ...trip, from: stop(entry.origin, 'a'), to: stop(entry.destination, 'b') };
      const before = requests;
      const result = await lookup(binding, { allowMultipart: !!entry.multipart });
      assert.equal(requests, before + 1, 'one provider request per leg');
      if (entry.selected === null) assert.equal(result, null);
      else {
        const { seconds, lines } = entry.candidates[entry.selected];
        assert.equal(result.durationSeconds, seconds);
        assert.deepEqual(result.geometryParts ?? [result.geometry], lines);
      }
    });
  }
});
