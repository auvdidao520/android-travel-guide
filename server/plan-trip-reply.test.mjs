import assert from 'node:assert/strict';
import { mkdtemp, mkdir, rm, symlink, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { buildPlanTripDraft } from './plan-trip-contract.mjs';
import { MAP_DRAFT_FILENAME, readDraftReply } from './plan-trip-reply.mjs';

const request = {
  goal: '短途步行', coordinateSystem: 'GCJ-02',
  selectedPlaces: [
    { placeId: 'one', name: '甲', longitude: 120, latitude: 30 },
    { placeId: 'two', name: '乙', longitude: 121, latitude: 31 },
  ],
};
const revision = 'current-revision';
const rejection = { message: 'invalid_map_draft_reply' };

async function setup(t) {
  const tempDir = await mkdtemp(join(tmpdir(), 'travel-draft-reply-'));
  t.after(() => rm(tempDir, { recursive: true, force: true }));
  const queue = join(tempDir, 'outbox');
  await mkdir(queue);
  const slot = await mkdtemp(join(queue, 'upload-'));
  const content = { type: 'file', name: MAP_DRAFT_FILENAME, path: join(slot, MAP_DRAFT_FILENAME) };
  const draft = buildPlanTripDraft({
    request, revision, proposalText: '{"stops":[{"placeId":"one"},{"placeId":"two"}],"modes":["walk"],"notes":[]}',
  });
  const data = { taskId: 't1', draft };
  const save = (value = data) => writeFile(content.path, JSON.stringify(value));
  const read = (file = content) => readDraftReply(file, { request, revision, tempDir });
  return { tempDir, queue, content, data, save, read };
}

test('validated native snapshot exposes only the canonical proposal and draft internally', async (t) => {
  const { data, read, save } = await setup(t);
  await save();
  assert.deepEqual(await read(), { draft: data.draft, taskId: 't1',
    proposal: { stops: [{ placeId: 'one' }, { placeId: 'two' }], modes: ['walk'], notes: [] },
  });
  data.draft.legs[0].status = 'unavailable';
  await save();
  assert.deepEqual(await read(), { draft: data.draft, taskId: 't1',
    proposal: { stops: [{ placeId: 'one' }, { placeId: 'two' }], modes: ['walk'], notes: [] },
  });
});

test('reject stale drafts, altered locations and claimed provider results', async (t) => {
  const { data, read, save } = await setup(t);
  const mutations = [
    (d) => { d.revision = 'previous-revision'; },
    (d) => { d.stops[0].longitude += .1; },
    (d) => { d.stops[0].lockedVisited = true; },
    (d) => { d.legs[0].fromPlaceId = 'two'; },
    (d) => Object.assign(d.legs[0], { status: 'ready', geometry: [[120,30],[121,31]], durationSeconds: 60 }),
  ];
  for (const mutate of mutations) {
    const candidate = structuredClone(data);
    mutate(candidate.draft);
    await save(candidate);
    await assert.rejects(read(), rejection);
  }
});

test('refuse wrong file names, arbitrary paths, oversize files and non-UTF-8 snapshots', async (t) => {
  const { content, tempDir, read, data } = await setup(t);
  const outside = join(tempDir, MAP_DRAFT_FILENAME);
  await writeFile(outside, JSON.stringify(data));
  await assert.rejects(read({ ...content, path: outside }), rejection);
  await assert.rejects(read({ ...content, name: 'other.json' }), rejection);
  await assert.rejects(read({ type: 'markdown', text: JSON.stringify(data) }), rejection);
  await writeFile(content.path, Buffer.alloc(17_000, 32));
  await assert.rejects(read(), rejection);
  await writeFile(content.path, Buffer.from([0xc0, 0xaf]));
  await assert.rejects(read(), rejection);
});

test('refuse redirected snapshot directories', async (t) => {
  const { queue, content, read, save } = await setup(t);
  await save();
  const link = join(queue, 'upload-redrct');
  try { await symlink(join(content.path, '..'), link, process.platform === 'win32' ? 'junction' : 'dir'); }
  catch (error) {
    if (error.code === 'EPERM' && process.platform === 'win32') return t.skip('directory links disabled');
    throw error;
  }
  await assert.rejects(read({ ...content, path: join(link, MAP_DRAFT_FILENAME) }), rejection);
});

test('an oversized first road candidate falls back to a fitting candidate in the same response (#546)', async () => {
  const { enrichDraftReply } = await import('./plan-trip-reply.mjs');
  const { createAmapRoadLookup } = await import('./amap-road-lookup.mjs');
  const nearRequest = {
    goal: '短途步行', coordinateSystem: 'GCJ-02',
    selectedPlaces: [
      { placeId: 'one', name: '甲', longitude: 120.14, latitude: 30.25 },
      { placeId: 'two', name: '乙', longitude: 120.15, latitude: 30.27 },
    ],
  };
  const longPoints = Array.from({ length: 1001 }, (_, i) =>
    (120.14 + i * 0.00001).toFixed(6) + ',' + (30.25 + i * 0.00002).toFixed(6)).join(';');
  const longCandidate = { cost: { duration: '600' }, steps: [{ polyline: longPoints }] };
  const shortCandidate = { cost: { duration: '700' }, steps: [
    { polyline: '120.14,30.25;120.145,30.26;120.15,30.27' },
  ] };
  const parsed = { proposal: { stops: [{ placeId: 'one' }, { placeId: 'two' }],
    modes: ['walk'], notes: [] } };
  for (const [paths, expected] of [
    [[longCandidate, shortCandidate], { status: 'ready', durationSeconds: 700 }],
    [[longCandidate], { status: 'unavailable' }],
  ]) {
    let calls = 0;
    const roadLookup = createAmapRoadLookup({ apiKey: 'fixture-only', fetchImpl: () => {
      calls++;
      return Response.json({ status: '1', route: {
        origin: '120.140000,30.250000', destination: '120.150000,30.270000', paths,
      } });
    } });
    const draft = await enrichDraftReply(parsed, { request: nearRequest, revision,
      taskId: 't1', roadLookup, signal: new AbortController().signal });
    assert.equal(calls, 1, 'no second provider request');
    assert.ok(Buffer.byteLength(JSON.stringify({ draft })) <= 16_384);
    assert.equal(draft.legs[0].status, expected.status);
    if (expected.status === 'ready') {
      // Geometry and duration come from the same (second) candidate.
      assert.equal(draft.legs[0].durationSeconds, 700);
      assert.deepEqual(draft.legs[0].geometry,
        [[120.14, 30.25], [120.145, 30.26], [120.15, 30.27]]);
    }
  }
});

test('driving restrictions are respected when enriching the draft (#858)', async () => {
  const { enrichDraftReply } = await import('./plan-trip-reply.mjs');
  const { createAmapRoadLookup } = await import('./amap-road-lookup.mjs');
  const roadRequest = { ...request, selectedPlaces: [
    { ...request.selectedPlaces[0], longitude: 120.14, latitude: 30.25 },
    { ...request.selectedPlaces[1], longitude: 120.15, latitude: 30.27 },
  ] };
  const makePath = (duration, middle) => ({ cost: { duration }, steps: [
    { polyline: `120.14,30.25;${middle};120.15,30.27` },
  ] });
  const flagged = { ...makePath('450', '120.143,30.261'), restriction: '1' };
  const clear = { ...makePath('570', '120.145,30.26'), restriction: '0' };
  const legacy = makePath('500', '120.144,30.265');
  for (const [label, mode, paths, expected] of [
    ['take the unrestricted alternative', 'taxi', [flagged, clear],
      { durationSeconds: 570, geometry: [[120.14, 30.25], [120.145, 30.26], [120.15, 30.27]] }],
    ['retain the unrestricted first candidate', 'taxi', [clear, flagged],
      { durationSeconds: 570, geometry: [[120.14, 30.25], [120.145, 30.26], [120.15, 30.27]] }],
    ['no known usable alternative', 'taxi', [flagged], null],
    ['retain a legacy path without a flag', 'taxi', [flagged, legacy],
      { durationSeconds: 500, geometry: [[120.14, 30.25], [120.144, 30.265], [120.15, 30.27]] }],
    ['walking does not interpret the driving field', 'walk', [flagged],
      { durationSeconds: 450, geometry: [[120.14, 30.25], [120.143, 30.261], [120.15, 30.27]] }],
  ]) {
    const parsed = { proposal: { stops: [{ placeId: 'one' }, { placeId: 'two' }], modes: [mode], notes: [] } };
    const pathsRequested = [];
    const roadLookup = createAmapRoadLookup({ apiKey: 'fixture-only', fetchImpl: (url) => {
      pathsRequested.push(url.pathname);
      return Response.json({ status: '1', route: {
        origin: '120.140000,30.250000', destination: '120.150000,30.270000', paths,
      } });
    } });
    const draft = await enrichDraftReply(parsed, { request: roadRequest, revision, taskId: 't1', roadLookup,
      signal: new AbortController().signal });
    assert.deepEqual(pathsRequested, ['/v5/direction/' + (mode === 'taxi' ? 'driving' : 'walking')], label);
    assert.deepEqual(draft.stops.map(({ placeId }) => placeId), ['one', 'two'], label);
    assert.deepEqual(draft.legs[0], { fromPlaceId: 'one', toPlaceId: 'two', mode,
      ...(expected ? { status: 'ready', ...expected } : { status: 'unavailable' }),
    }, label);
  }
});
