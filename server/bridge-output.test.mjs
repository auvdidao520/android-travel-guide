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

test('output breaking after dispatch settles the waiting trip as connector_pipe_failed',
  { timeout: 10_000 }, async () => {
    const { PassThrough, Writable } = await import('node:stream');
    const { runConnector } = await import('./bridge.mjs');
    const reservation = createServer();
    const listening = once(reservation, 'listening');
    reservation.listen(0, '127.0.0.1');
    await listening;
    const { port } = reservation.address();
    await new Promise((resolve) => reservation.close(resolve));

    const input = new PassThrough();
    let emitted = '';
    const output = new Writable({ write(chunk, _enc, cb) { emitted += chunk; cb(); } });
    const flow = runConnector({ input, output, port });
    const waitLine = async (count) => {
      for (let i = 0; i < 200; i++) {
        const lines = emitted.split('\n').filter(Boolean);
        if (lines.length >= count) return JSON.parse(lines[count - 1]);
        await new Promise((resolve) => setTimeout(resolve, 10));
      }
      throw new Error('connector emitted nothing');
    };
    input.write(JSON.stringify({ protocol_version: '0.2', type: 'REQUEST', id: 'start', operation: 'start' }) + '\n');
    assert.equal((await waitLine(1)).ok, true);

    const responsePromise = fetch('http://127.0.0.1:' + port + '/api/itinerary', {
      method: 'POST', headers: { 'content-type': 'application/json' }, signal: AbortSignal.timeout(4_000),
      body: JSON.stringify({ places: [
        { id: 'a', name: 'West Lake' }, { id: 'b', name: 'Lingyin Temple' }, { id: 'c', name: 'Longjing Village' },
      ] }),
    });
    // Wait until the trip is dispatched and pending on its reply.
    assert.equal((await waitLine(2)).type, 'EVENT');
    const flowRejection = assert.rejects(flow, { code: 'EPIPE' });
    output.destroy(Object.assign(new Error('write EPIPE'), { code: 'EPIPE' }));

    const response = await responsePromise;
    assert.equal(response.status, 502);
    assert.deepEqual(await response.json(), { error: 'connector_pipe_failed' });
    await flowRejection;
    input.end();
  });
