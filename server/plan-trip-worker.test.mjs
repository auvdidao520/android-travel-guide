import assert from 'node:assert/strict';
import { mkdtemp, mkdir, readFile, rename, rm, stat, symlink, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { withPlanTripWorker } from './plan-trip-worker.mjs';

const revision = '123e4567-e89b-42d3-a456-426614174000';
const request = {
  goal: '走到西湖', coordinateSystem: 'GCJ-02',
  selectedPlaces: [{ placeId: 'lake', name: '西湖', longitude: 120.14, latitude: 30.25 }],
};
const proposal = { stops: [{ placeId: 'lake' }], modes: [], notes: [] };
const native = [{ name: 'task_report' }];

function wrapper({ workspace, workdir, get, inboundBySeq, workerFor, request: req = request, revision: rev = revision }) {
  const task = {
    id: 't1', status: 'running', round: 1, workdir,
    origin_instance: 'travel-planner', origin_source: 'travel-planner',
    origin_seq: 1, origin_event: 'e1', origin_message: 'm1', origin_chat: 'c1',
  };
  return withPlanTripWorker({
    workspace,
    service: { tools: () => native, checkRouterTool: () => true, call: async () => ({}) },
    tasks: { stopped: false, workerFor: workerFor ?? (() => 't1'), get: get ?? (() => task) },
    store: {
      inboundBySeq: inboundBySeq ?? (() => ({
        status: 'DONE', source: 'travel-planner', kind: 'message.created',
        connectorInstance: 'travel-planner', eventId: 'e1', messageId: 'm1', chatId: 'c1',
        data: { travel_plan_v1: { request: req, revision: rev } },
      })),
    },
  });
}

async function linkedWorkspace(t) {
  const root = await mkdtemp(join(tmpdir(), 'trip-worker-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  const real = join(root, 'real-workspace');
  await mkdir(join(real, 'tasks', 't1'), { recursive: true });
  const link = join(root, 'linked-workspace');
  try { await symlink(real, link, process.platform === 'win32' ? 'junction' : 'dir'); }
  catch (error) {
    if (error.code === 'EPERM' && process.platform === 'win32') return null;
    throw error;
  }
  return { root, real, link };
}

test('a workspace reached through a symlink still publishes the draft artifact', async (t) => {
  const dirs = await linkedWorkspace(t);
  if (!dirs) return t.skip('directory links disabled');
  // The host hands the same linked path to TaskManager and this adapter:
  // workdir carries the link, the adapter root is the physical directory.
  const worker = wrapper({ workspace: dirs.link, workdir: join(dirs.link, 'tasks', 't1') });
  assert.deepEqual(worker.tools({ authority: {} }).map(({ name }) => name),
    ['task_report', 'plan_trip']);
  const result = await worker.call('plan_trip', proposal, { authority: {} });
  assert.equal(result.data.artifact, 'tasks/t1/map-draft.json');
  const draft = JSON.parse(await readFile(join(dirs.real, 'tasks', 't1', 'map-draft.json'), 'utf8'));
  assert.equal(draft.taskId, 't1');
  assert.equal(draft.draft.revision, revision);
});

test('plan_trip note lengths follow the published Unicode code point limits (#813)', async (t) => {
  const root = await mkdtemp(join(tmpdir(), 'trip-worker-notes-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  for (const [label, value, accepted] of [
    ['Han', '字'.repeat(180), true],
    ['mixed', '字'.repeat(179) + '🌏', true],
    ['astral', '🌏'.repeat(180), true],
    ['combining', 'e\u0301'.repeat(90), true],
    ['Han over limit', '字'.repeat(181), false],
    ['astral over limit', '🌏'.repeat(181), false],
    ['combining over limit', 'e\u0301'.repeat(91), false],
    ['blank', '　', false],
    ['control', '甲\n乙', false],
  ]) {
    const workspace = await mkdtemp(join(root, 'workspace-'));
    const workdir = join(workspace, 'tasks', 't1');
    await mkdir(workdir, { recursive: true });
    const worker = wrapper({ workspace, workdir });
    const caller = { authority: {} };
    const { properties } = worker.tools(caller).find(({ name }) => name === 'plan_trip').inputSchema;
    assert.equal(properties.stops.items.properties.note.maxLength, 180);
    assert.equal(properties.notes.items.maxLength, 180);
    const input = { ...proposal, stops: [{ placeId: 'lake', note: value }], notes: [value] };
    if (accepted) {
      const result = await worker.call('plan_trip', input, caller);
      const draft = JSON.parse(await readFile(join(workspace, result.data.artifact), 'utf8')).draft;
      assert.equal(draft.stops[0].note, value, label);
      assert.deepEqual(draft.notes, [value], label);
    } else {
      // Check each field separately so one cannot mask a missing check on the other.
      for (const invalid of [{ ...input, notes: [] }, { ...input, stops: proposal.stops }]) {
        await assert.rejects(worker.call('plan_trip', invalid, caller),
          { message: 'invalid_plan_trip_proposal' }, label);
      }
    }
  }
});

test('a task directory redirected elsewhere is still refused', async (t) => {
  const dirs = await linkedWorkspace(t);
  if (!dirs) return t.skip('directory links disabled');
  const elsewhere = join(dirs.root, 'elsewhere');
  await mkdir(elsewhere);
  await rm(join(dirs.real, 'tasks', 't1'), { recursive: true });
  await symlink(elsewhere, join(dirs.real, 'tasks', 't1'),
    process.platform === 'win32' ? 'junction' : 'dir');
  const worker = wrapper({ workspace: dirs.real, workdir: join(dirs.real, 'tasks', 't1') });
  await assert.rejects(worker.call('plan_trip', proposal, { authority: {} }),
    { message: 'draft_artifact_unavailable' });
});

test('a failing binding lookup hides plan_trip but keeps the native tools', async (t) => {
  const dirs = await linkedWorkspace(t);
  if (!dirs) return t.skip('directory links disabled');
  const workdir = join(dirs.real, 'tasks', 't1');
  for (const broken of [
    { get: () => { throw new Error('db unavailable'); } },
    { inboundBySeq: () => { throw new Error('corrupt event row'); } },
  ]) {
    const worker = wrapper({ workspace: dirs.real, workdir, ...broken });
    assert.deepEqual(worker.tools({ authority: {} }), native);
    await assert.rejects(worker.call('plan_trip', proposal, { authority: {} }),
      { message: 'plan_trip_not_available_for_this_worker' });
  }
});

const twoPlaces = {
  ...request,
  selectedPlaces: [...request.selectedPlaces,
    { placeId: 'temple', name: '灵隐寺', longitude: 120.10, latitude: 30.24 }],
};

test('a retry of the same task and revision recovers the already generated draft', async (t) => {
  const dirs = await linkedWorkspace(t);
  if (!dirs) return t.skip('directory links disabled');
  const workdir = join(dirs.real, 'tasks', 't1');
  const first = await wrapper({ workspace: dirs.real, workdir })
    .call('plan_trip', proposal, { authority: {} });
  const path = join(workdir, 'map-draft.json');
  const before = await stat(path);
  const bytes = await readFile(path);
  // A fresh wrapper models the new Worker execution after a transient
  // disconnect before task_report: same task/revision, same proposal.
  const retry = await wrapper({ workspace: dirs.real, workdir })
    .call('plan_trip', proposal, { authority: {} });
  assert.equal(retry.data.artifact, first.data.artifact);
  const after = await stat(path);
  assert.equal(after.ino, before.ino);
  assert.equal(after.mtimeMs, before.mtimeMs);
  assert.deepEqual(await readFile(path), bytes);
});

test('a retry with a different proposal still cannot overwrite the draft', async (t) => {
  const dirs = await linkedWorkspace(t);
  if (!dirs) return t.skip('directory links disabled');
  const workdir = join(dirs.real, 'tasks', 't1');
  const worker = () => wrapper({ workspace: dirs.real, workdir, request: twoPlaces });
  await worker().call('plan_trip',
    { stops: [{ placeId: 'lake' }, { placeId: 'temple' }], modes: ['walk'], notes: [] },
    { authority: {} });
  const path = join(workdir, 'map-draft.json');
  const bytes = await readFile(path);
  await assert.rejects(
    worker().call('plan_trip',
      { stops: [{ placeId: 'temple' }, { placeId: 'lake' }], modes: ['walk'], notes: [] },
      { authority: {} }),
    { message: 'plan_trip_artifact_already_exists' });
  assert.deepEqual(await readFile(path), bytes);
});

test('a draft from an older revision is not recovered by a newer revision', async (t) => {
  const dirs = await linkedWorkspace(t);
  if (!dirs) return t.skip('directory links disabled');
  const workdir = join(dirs.real, 'tasks', 't1');
  await wrapper({ workspace: dirs.real, workdir }).call('plan_trip', proposal, { authority: {} });
  const path = join(workdir, 'map-draft.json');
  const bytes = await readFile(path);
  await assert.rejects(
    wrapper({ workspace: dirs.real, workdir, revision: '223e4567-e89b-42d3-a456-426614174000' })
      .call('plan_trip', proposal, { authority: {} }),
    { message: 'plan_trip_artifact_already_exists' });
  assert.deepEqual(await readFile(path), bytes);
});

test('a tampered existing draft is refused and left untouched', async (t) => {
  const dirs = await linkedWorkspace(t);
  if (!dirs) return t.skip('directory links disabled');
  const workdir = join(dirs.real, 'tasks', 't1');
  const path = join(workdir, 'map-draft.json');
  const tampered = JSON.stringify({ taskId: 't999', draft: { revision } });
  await writeFile(path, tampered);
  await assert.rejects(
    wrapper({ workspace: dirs.real, workdir }).call('plan_trip', proposal, { authority: {} }),
    { message: 'plan_trip_artifact_already_exists' });
  assert.equal(await readFile(path, 'utf8'), tampered);
});

test('a symlinked existing draft is refused even with identical contents', async (t) => {
  const dirs = await linkedWorkspace(t);
  if (!dirs) return t.skip('directory links disabled');
  const workdir = join(dirs.real, 'tasks', 't1');
  await wrapper({ workspace: dirs.real, workdir }).call('plan_trip', proposal, { authority: {} });
  const path = join(workdir, 'map-draft.json');
  const outside = join(dirs.root, 'outside-draft.json');
  await rename(path, outside);
  try { await symlink(outside, path, 'file'); }
  catch (error) {
    if (error.code === 'EPERM' && process.platform === 'win32') return t.skip('file links disabled');
    throw error;
  }
  const bytes = await readFile(outside);
  await assert.rejects(
    wrapper({ workspace: dirs.real, workdir }).call('plan_trip', proposal, { authority: {} }),
    { message: 'plan_trip_artifact_already_exists' });
  assert.deepEqual(await readFile(outside), bytes);
});

test('a stale worker identity cannot recover the draft', async (t) => {
  const dirs = await linkedWorkspace(t);
  if (!dirs) return t.skip('directory links disabled');
  const workdir = join(dirs.real, 'tasks', 't1');
  await wrapper({ workspace: dirs.real, workdir }).call('plan_trip', proposal, { authority: {} });
  const bytes = await readFile(join(workdir, 'map-draft.json'));
  // The old execution's identity no longer resolves to a running task.
  await assert.rejects(
    wrapper({ workspace: dirs.real, workdir, workerFor: () => 't2', get: () => null })
      .call('plan_trip', proposal, { authority: {} }),
    { message: 'plan_trip_not_available_for_this_worker' });
  assert.deepEqual(await readFile(join(workdir, 'map-draft.json')), bytes);
});
