import { constants } from 'node:fs';
import { copyFile, mkdir } from 'node:fs/promises';
import { join } from 'node:path';

const PACKAGE_FILES = [
  'main.mjs', 'bridge.mjs', 'amap-road-lookup.mjs', 'contract.mjs', 'package.json', 'README.md',
  'plan-trip-contract.mjs', 'plan-trip-executor.mjs', 'plan-trip-reply.mjs', 'plan-trip-receipts.mjs', 'plan-trip-contract.md', 'plan-trip-worker.mjs', 'plan-trip-native.mjs',
  // Self-contained tests and the documented interop check are part of the release contract.
  'amap-road-lookup.test.mjs', 'bridge.test.mjs', 'check-ovsa-interop.mjs',
  'plan-trip-contract.test.mjs', 'plan-trip-executor.test.mjs',
];

const [destination, extra] = process.argv.slice(2);
if (!destination || extra !== undefined) {
  console.error('Usage: node server/package-connector.mjs <new output directory>');
  process.exitCode = 1;
} else {
  try {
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
