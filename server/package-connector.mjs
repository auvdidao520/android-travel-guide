import { constants } from 'node:fs';
import { copyFile, lstat, mkdir } from 'node:fs/promises';
import { join } from 'node:path';

const PACKAGE_FILES = [
  'main.mjs', 'bridge.mjs', 'amap-road-lookup.mjs', 'contract.mjs', 'package.json', 'README.md',
  'plan-trip-contract.mjs', 'plan-trip-executor.mjs', 'plan-trip-reply.mjs', 'plan-trip-receipts.mjs', 'plan-trip-contract.md', 'plan-trip-worker.mjs', 'plan-trip-native.mjs',
  // Self-contained tests and the documented checks are part of the release
  // contract: every server test except the packaging test itself ships, so
  // the download's self-test cannot silently run a subset.
  'amap-road-lookup.test.mjs', 'bridge.test.mjs', 'bridge-output.test.mjs',
  'check-ovsa-interop.mjs', 'check-ovsa-task.mjs',
  'plan-trip-contract.test.mjs', 'plan-trip-executor.test.mjs',
  'plan-trip-native.test.mjs',
  'plan-trip-receipts.test.mjs', 'plan-trip-reply.test.mjs',
  'plan-trip-stop.test.mjs', 'plan-trip-worker.test.mjs', 'route-direction-fixtures.json',
];

const [destination, extra] = process.argv.slice(2);
if (!destination || extra !== undefined) {
  console.error('Usage: node server/package-connector.mjs <new output directory>');
  process.exitCode = 1;
} else {
  try {
    // copyFile follows source symlinks, so the name list alone would let a
    // listed name linked to deployment settings package the target instead.
    for (const file of PACKAGE_FILES) {
      const source = await lstat(new URL(file, import.meta.url));
      if (source.isSymbolicLink() || !source.isFile()) {
        throw Object.assign(new Error('unsafe package source'), { code: 'unsafe_package_source' });
      }
    }
    // A new directory prevents old files or local deployment settings entering the archive.
    await mkdir(destination, { mode: 0o700 });
    for (const file of PACKAGE_FILES) {
      await copyFile(new URL(file, import.meta.url), join(destination, file), constants.COPYFILE_EXCL);
    }
  } catch (error) {
    console.error(`Cannot stage travel connector: ${error.code ?? 'unknown_error'}`);
    process.exitCode = 1;
  }
}
