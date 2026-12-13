import { spawnSync } from 'node:child_process';
import { copyFile, mkdtemp, mkdir, readdir, rm, symlink, writeFile } from 'node:fs/promises';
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
  const staged = (await readdir(stage)).sort();
  assert.deepEqual(staged, [
    'README.md', 'amap-road-lookup.mjs', 'amap-road-lookup.test.mjs', 'bridge-output.test.mjs',
    'bridge.mjs', 'bridge.test.mjs', 'check-ovsa-interop.mjs', 'check-ovsa-task.mjs',
    'contract.mjs', 'main.mjs', 'package.json',
    'plan-trip-contract.md', 'plan-trip-contract.mjs', 'plan-trip-contract.test.mjs',
    'plan-trip-executor.mjs', 'plan-trip-executor.test.mjs', 'plan-trip-native.mjs',
    'plan-trip-native.test.mjs',
    'plan-trip-receipts.mjs', 'plan-trip-receipts.test.mjs', 'plan-trip-reply.mjs',
    'plan-trip-reply.test.mjs', 'plan-trip-stop.test.mjs', 'plan-trip-worker.mjs',
    'plan-trip-worker.test.mjs', 'route-direction-fixtures.json',
  ]);
  // #545: the explicit package whitelist must not silently drift
  // behind the source tree. Every server regression test ships in
  // the download unless it is excluded here with a stated reason,
  // so adding a *.test.mjs without packaging it fails this test
  // instead of letting the download's self-test pass on a subset.
  const excluded = new Map([
    ['package-connector.test.mjs',
      'the packaging test itself; it stages from a checkout'],
  ]);
  const sourceTests = (await readdir(fileURLToPath(new URL('.', import.meta.url))))
    .filter((name) => name.endsWith('.test.mjs')).sort();
  assert.ok(sourceTests.length > 0, 'no source server tests found');
  for (const name of sourceTests) {
    if (excluded.has(name)) {
      assert.ok(excluded.get(name), name + ' exclusion needs a reason');
      assert.ok(!staged.includes(name), name + ' is excluded but staged');
    } else {
      assert.ok(staged.includes(name),
        name + ' is a server regression test missing from the download package');
    }
  }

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

  // README commands have to work from the downloaded directory, not only this checkout.
  const env = { ...process.env };
  delete env.NODE_TEST_CONTEXT; // Run a fresh test runner inside the downloaded directory.
  const selfTest = spawnSync(process.execPath, ['--test', '--test-reporter=tap'], {
    cwd: stage, env, encoding: 'utf8', timeout: 20_000,
  });
  assert.equal(selfTest.status, 0, selfTest.stdout + selfTest.stderr);
  assert.match(selfTest.stdout, /^# tests [1-9]\d*$/m, 'download reported success with no tests');
  for (const script of ['check-ovsa-interop.mjs', 'check-ovsa-task.mjs']) {
    const check = spawnSync(process.execPath, ['--check', script], {
      cwd: stage, encoding: 'utf8', timeout: 5_000,
    });
    assert.equal(check.status, 0, script + ': ' + check.stderr);
  }

  // Never reuse a previous staging directory: it could contain stale or unrelated files.
  const repeated = spawnSync(process.execPath, [
    fileURLToPath(new URL('./package-connector.mjs', import.meta.url)), stage,
  ], { encoding: 'utf8', cwd: root, timeout: 5_000 });
  assert.equal(repeated.status, 1);
});

test('a packaged name that is a symlink to a file outside the list fails packaging', async (t) => {
  const root = await mkdtemp(join(tmpdir(), 'travel-package-link-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  // Rebuild the packager's own directory so a listed name can be a link
  // without touching the checkout.
  const source = join(root, 'server');
  await mkdir(source);
  await copyFile(fileURLToPath(new URL('./package-connector.mjs', import.meta.url)),
    join(source, 'package-connector.mjs'));
  for (const file of [
    'main.mjs', 'bridge.mjs', 'contract.mjs', 'package.json',
    'plan-trip-contract.mjs', 'plan-trip-executor.mjs', 'plan-trip-contract.md',
  ]) await writeFile(join(source, file), 'fixture\n');
  const outside = join(root, 'deployment-secret.txt');
  await writeFile(outside, 'must never be packaged\n');
  try { await symlink(outside, join(source, 'README.md')); }
  catch (error) {
    if (error.code === 'EPERM' && process.platform === 'win32') return t.skip('file links disabled');
    throw error;
  }
  const stage = join(root, 'release');
  const packaging = spawnSync(process.execPath, [join(source, 'package-connector.mjs'), stage],
    { encoding: 'utf8', cwd: root, timeout: 5_000 });
  assert.equal(packaging.status, 1, packaging.stdout + packaging.stderr);
  await assert.rejects(readdir(stage), { code: 'ENOENT' });
});
