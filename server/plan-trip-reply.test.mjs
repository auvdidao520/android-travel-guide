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
