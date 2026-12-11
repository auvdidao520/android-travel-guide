// Scripted TaskManager notices and Worker reply; the HTTP endpoint is the pinned Connector.
import { createServer, request as httpRequest } from 'node:http';
import { mkdtemp, mkdir, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';
import { buildPlanTripDraft } from '../server/plan-trip-contract.mjs';

const bridgeUrl = pathToFileURL(resolve(process.argv[2]));
const { createBridge } = await import(bridgeUrl);
const { TRIP_PROGRESS_ACTION } = await import(new URL('./plan-trip-native.mjs', bridgeUrl));
const root = await mkdtemp(join(tmpdir(), 'async-draft-device-test-'));
const outbox = join(root, 'outbox');
await mkdir(outbox);
const frames = new Map(), authorizationFor = new Map(), submissions = new Map();
const frame = (operation, payload) => ({ type: 'REQUEST', protocol_version: '0.2', id: operation, operation, payload });
let dropPolls = false, droppedPolls = 0;
let bridge;
async function complete(goal, event, request, revision) {
  const stops = request.selectedPlaces.map(({ placeId }) => ({ placeId })).reverse();
  const proposalText = JSON.stringify({ stops, modes: stops.slice(1).map(() => 'walk'), notes: [] });
  const draft = buildPlanTripDraft({ request, proposalText, revision });
  const path = join(await mkdtemp(join(outbox, 'upload-')), 'map-draft.json');
  await writeFile(path, JSON.stringify({ taskId: 't1', draft }));
  const result = await bridge.handle(frame('action', {
    name: 'message.reply', input: { message_id: event.message.id, content: { type: 'file', name: 'map-draft.json', path } },
  }));
  if (!result.ok) throw new Error(result.error);
  frames.delete(goal);
}

bridge = createBridge({ artifactTempDir: root, port: 0, emit(event) {
  const { request, revision } = JSON.parse(event.content.text.split('\n').at(-1));
  const goal = request.goal;
  const release = () => complete(goal, event, request, revision);
  const publishMilestone = async (state) => {
    const result = await bridge.handle(frame('action', {
      name: TRIP_PROGRESS_ACTION,
      input: { message_id: event.message.id, revision, task_id: 't1', state },
    }));
    if (!result.ok) throw new Error(result.error);
  };
  frames.set(goal, { release, publishMilestone });
  if (!['旧请求', '旋转及重连', '回执未知'].includes(goal)) return release();
} });
if (!(await bridge.handle(frame('start'))).ok) throw new Error('cannot start real test Connector');
const port = bridge.server.address().port;
const respond = (res, status, value) => {
  res.writeHead(status, { 'content-type': 'application/json' }).end(JSON.stringify(value));
};

const proxy = createServer(async (req, res) => {
  const goal = authorizationFor.get(req.headers.authorization);
  try {
    if (req.url === '/test/health') return respond(res, 200, {});
    if (req.url === '/test/old-in-flight') return respond(res, frames.has('旧请求') ? 200 : 404, {});
    if (req.url === '/test/release-old') {
      await frames.get('旧请求')?.release();
      return res.writeHead(204).end();
    }
    if (req.url === '/test/rotated-once') {
      return respond(res, submissions.get('旋转及重连') === 1 ? 200 : 409, {});
    }
    if (req.method === 'POST' && req.url === '/test/native-created') {
      const trip = frames.get('旋转及重连');
      if (!trip) return respond(res, 409, {});
      await trip.publishMilestone('created');
      return res.writeHead(204).end();
    }
    if (req.url === '/test/begin-reconnect') {
      dropPolls = true;
      return res.writeHead(204).end();
    }
    if (req.method === 'POST' && req.url === '/test/native-started') {
      const trip = frames.get('旋转及重连');
      if (!trip || droppedPolls === 0) return respond(res, 409, {});
      await trip.publishMilestone('started');
      dropPolls = false;
      return res.writeHead(204).end();
    }
    if (req.url === '/test/finish-rotation') {
      if (!frames.has('旋转及重连') || droppedPolls === 0) return respond(res, 409, {});
      dropPolls = false;
      await frames.get('旋转及重连').release();
      return res.writeHead(204).end();
    }
    if (req.url === '/test/missing-once') {
      return respond(res, submissions.get('回执未知') === 1 ? 200 : 409, {});
    }
    if (req.url === '/api/plan-trip/status' && req.method === 'GET') {
      if (goal === '回执未知') {
        await frames.get(goal)?.release();
        return respond(res, 404, { error: 'trip_receipt_unknown' });
      }
      if (goal === '旋转及重连' && dropPolls) {
        droppedPolls++;
        req.socket.destroy();
        return;
      }
    }
    let body;
    if (req.url === '/api/plan-trip' && req.method === 'POST') {
      const chunks = [];
      for await (const chunk of req) chunks.push(chunk);
      body = Buffer.concat(chunks);
      const { goal } = JSON.parse(body);
      submissions.set(goal, (submissions.get(goal) ?? 0) + 1);
      authorizationFor.set(req.headers.authorization, goal);
    }
    const upstream = httpRequest({ host: '127.0.0.1', port, path: req.url, method: req.method, headers: req.headers }, (reply) => {
      if (!['坐标异常', '道路已返回'].includes(goal) || reply.statusCode !== 200 || req.url !== '/api/plan-trip/status') {
        res.writeHead(reply.statusCode, reply.headers);
        reply.pipe(res);
        return;
      }
      const chunks = [];
      reply.on('data', (chunk) => chunks.push(chunk));
      reply.on('end', () => {
        const output = JSON.parse(Buffer.concat(chunks));
        if (goal === '坐标异常') {
          output.draft.stops[0].longitude += 0.01;
        } else {
          // The pinned Connector cannot authenticate road evidence in a draft
          // file, so inject the ready leg at this HTTP layer, as the earlier
          // sync fixture did: trusted evidence for the first leg plus the
          // per-stop note, exercising the client's ready-leg rendering.
          const [from, to] = output.draft.stops;
          from.note = '先看湖边日落';
          Object.assign(output.draft.legs[0], {
            status: 'ready',
            geometry: [[from.longitude, from.latitude], [to.longitude, to.latitude]],
            durationSeconds: 1500,
          });
        }
        respond(res, 200, output);
      });
    });
    upstream.on('error', () => { if (!res.headersSent) respond(res, 502, {}); else res.destroy(); });
    res.on('close', () => { if (!res.writableFinished) upstream.destroy(); });
    upstream.end(body);
  } catch { if (!res.headersSent) respond(res, 400, {}); }
}).listen(9096, '127.0.0.1');

process.once('SIGTERM', async () => {
  proxy.close();
  proxy.closeAllConnections();
  await bridge.close();
  await rm(root, { recursive: true, force: true });
});
