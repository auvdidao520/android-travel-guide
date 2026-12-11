import { spawnSync } from 'node:child_process';
import { mkdtemp, readdir, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import assert from 'node:assert/strict';
import test from 'node:test';

test('the staged download runs the connector and the plan_trip executor without the checkout', async (t) => {
  const root = await mkdtemp(join(tmpdir(), 'travel-package-test-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  const stage = join(root, 'release');
  const packaging = spawnSync(process.execPath, [
    fileURLToPath(new URL('./package-connector.mjs', import.meta.url)), stage,
  ], { encoding: 'utf8', cwd: root, timeout: 5_000 });
  assert.equal(packaging.status, 0, packaging.stderr);
  assert.deepEqual((await readdir(stage)).sort(), [
    'README.md', 'amap-road-lookup.mjs', 'bridge.mjs', 'contract.mjs', 'main.mjs', 'package.json',
    'plan-trip-contract.md', 'plan-trip-contract.mjs', 'plan-trip-executor.mjs', 'plan-trip-native.mjs', 'plan-trip-receipts.mjs', 'plan-trip-reply.mjs', 'plan-trip-worker.mjs',
  ]);

  const spec = { protocol_version: '0.2', type: 'REQUEST', operation: 'spec', id: 'smoke' };
  const connector = spawnSync(process.execPath, ['main.mjs'], {
    cwd: stage, encoding: 'utf8', input: JSON.stringify(spec) + '\n', timeout: 5_000,
  });
  assert.equal(connector.status, 0, connector.stderr);
  const handshake = JSON.parse(connector.stdout);
  assert.equal(handshake.request_id, 'smoke');
  assert.equal(handshake.ok, true);
  assert.equal(handshake.result.manifest.name, 'travel-planner');

  assert.equal(typeof (await import(pathToFileURL(join(stage, 'plan-trip-worker.mjs')))).withPlanTripWorker, 'function');
  const { executePlanTrip } = await import(pathToFileURL(join(stage, 'plan-trip-executor.mjs')));
  const chosen = { placeId: 'one', name: 'Fixture', longitude: 120.1, latitude: 30.2 };
  const output = await executePlanTrip({
    request: { goal: 'Test package', coordinateSystem: 'GCJ-02', selectedPlaces: [chosen] },
    proposal: { stops: [{ placeId: 'one' }], modes: [], notes: [] },
  }, { taskId: 't1', revision: 'packaging-check', roadLookup: assert.fail });
  assert.deepEqual(output.draft.stops, [{ ...chosen, lockedVisited: false }]);

  // Never reuse a previous staging directory: it could contain stale or unrelated files.
  const repeated = spawnSync(process.execPath, [
    fileURLToPath(new URL('./package-connector.mjs', import.meta.url)), stage,
  ], { encoding: 'utf8', cwd: root, timeout: 5_000 });
  assert.equal(repeated.status, 1);
});
