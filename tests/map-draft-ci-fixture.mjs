// Test-only loopback server. Never deploy this or present it as a model/road integration.
import { createServer } from 'node:http';
import { randomUUID } from 'node:crypto';
import { buildPlanTripDraft } from '../server/plan-trip-contract.mjs';
let releaseOld;

createServer(async (req, res) => {
  if (req.method === 'GET' && req.url === '/test/old-in-flight') {
    return res.writeHead(releaseOld ? 200 : 404).end();
  }
  if (req.method === 'POST' && req.url === '/test/release-old') {
    releaseOld?.();
    return res.writeHead(204).end();
  }
  if (req.method !== 'POST' || req.url !== '/api/plan-trip') {
    res.writeHead(404).end();
    return;
  }
  try {
    let raw = '';
    for await (const chunk of req) {
      raw += chunk;
      if (raw.length > 8_192) return res.writeHead(413).end();
    }
    const request = JSON.parse(raw);
    const stops = request.selectedPlaces.map(({ placeId }) => ({ placeId })).reverse();
    const proposalText = JSON.stringify({ stops, modes: stops.slice(1).map(() => 'walk'), notes: [] });
    const draft = buildPlanTripDraft({ request, proposalText, revision: randomUUID() });
    if (request.goal === '旧请求') {
      await new Promise((done) => {
        const limit = setTimeout(done, 12000);
        releaseOld = () => { clearTimeout(limit); done(); };
      });
      releaseOld = undefined;
    }
    if (request.goal === '坐标异常') draft.stops[0].longitude += 0.01;
    res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' }).end(JSON.stringify({ draft }));
  } catch {
    res.writeHead(400).end();
  }
}).listen(9096, '127.0.0.1');
