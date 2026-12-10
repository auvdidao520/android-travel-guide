import { runConnector } from './bridge.mjs';

const port = Number(process.argv[2] ?? 8789);
if (!Number.isInteger(port) || port < 1024 || port > 65535) {
  console.error('Expected a loopback port between 1024 and 65535');
  process.exitCode = 1;
} else {
  try { await runConnector({ port }); }
  catch { console.error('OVSA connector pipe closed'); process.exitCode = 1; }
}
