import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

const [server, classpath] = process.argv.slice(2);
const { createBridge } = await import(pathToFileURL(join(server, 'bridge.mjs')));
const prefs = process.env.CHECK_OVSA_PREFERENCES === '1';
let events = [];
const req = (operation, payload = {}) => ({ protocol_version: '0.2', type: 'REQUEST', id: operation, operation, payload });
const fixture = {
  stops: [
    { placeId: 'B0_Al-08', arrival: '09:00', departure: '10:00' },
    { placeId: 'B0-AZS:8', arrival: '10:30', departure: '11:00' },
    { placeId: 'poi:longjing.village', arrival: '11:30', departure: '12:30' }
  ],
  legs: [
    { fromPlaceId: 'B0_Al-08', toPlaceId: 'B0-AZS:8', mode: 'publicTransit', minutes: 25 },
    { fromPlaceId: 'B0-AZS:8', toPlaceId: 'poi:longjing.village', mode: 'walk', minutes: 25 }
  ],
  tips: ['现场确认景点开放时间']
};
const bridge = createBridge({ port: 0, timeoutMs: 6_000, emit: async (event) => {
  events.push(event);
  const response = await bridge.handle(req('action', {
    name: 'message.reply', input: { message_id: event.message.id, content: { type: 'markdown', text: JSON.stringify(fixture) } }
  }));
  assert.equal(response.ok, true);
}});
try {
  assert.equal((await bridge.handle(req('start'))).ok, true);
  const url = 'http://127.0.0.1:' + bridge.server.address().port + '/api/itinerary';
  const child = spawn('java', ['-cp', classpath, 'com.example.travelguide.itinerary.ContractCheck', url,
    ...(prefs ? ['prefer'] : [])], { stdio: 'inherit' });
  const [exit] = await once(child, 'exit');
  assert.equal(exit, 0);
  assert.equal(events.length, 1);
  const prompt = events[0].content.text;
  assert.ok(prompt.includes('"id":"B0-AZS:8"'));
  assert.equal(prompt.includes('"preferences":"下午出发，少走路"'), prefs);
} finally {
  await bridge.close();
}
