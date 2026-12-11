import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { createServer } from 'node:net';
import { createInterface } from 'node:readline';
import test from 'node:test';
import { fileURLToPath } from 'node:url';

test('a closed connector output returns a structured HTTP failure, not a socket reset',
  { timeout: 10_000 }, async (t) => {
    const reservation = createServer();
    const listening = once(reservation, 'listening');
    reservation.listen(0, '127.0.0.1');
    await listening;
    const { port } = reservation.address();
    await new Promise((resolve) => reservation.close(resolve));

    const child = spawn(process.execPath, [
      fileURLToPath(new URL('./main.mjs', import.meta.url)), String(port),
    ], { stdio: ['pipe', 'pipe', 'pipe'], windowsHide: true });
    const stopped = once(child, 'close');
    const lines = createInterface({ input: child.stdout });
    t.after(() => { child.stdin.end(); lines.close(); if (child.exitCode === null) child.kill(); });
    let diagnostics = '';
    child.stderr.setEncoding('utf8').on('data', (chunk) => { diagnostics += chunk; });

    const ready = once(lines, 'line');
    child.stdin.write(JSON.stringify({ protocol_version: '0.2', type: 'REQUEST', id: 'start', operation: 'start' }) + '\n');
    assert.equal(JSON.parse((await ready)[0]).ok, true);
    const readerClosed = once(child.stdout, 'close');
    lines.close();
    child.stdout.destroy();
    await readerClosed;

    const response = await fetch('http://127.0.0.1:' + port + '/api/itinerary', {
      method: 'POST', headers: { 'content-type': 'application/json' }, signal: AbortSignal.timeout(4_000),
      body: JSON.stringify({ places: [
        { id: 'a', name: 'West Lake' }, { id: 'b', name: 'Lingyin Temple' }, { id: 'c', name: 'Longjing Village' },
      ] }),
    });
    assert.equal(response.status, 502);
    assert.deepEqual(await response.json(), { error: 'connector_pipe_failed' });
    assert.deepEqual(await stopped, [1, null]);
    assert.match(diagnostics, /OVSA connector pipe closed/);
    assert.doesNotMatch(diagnostics, /Unhandled 'error' event/);
  });
