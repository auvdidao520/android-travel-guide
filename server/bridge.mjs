import { createServer } from 'node:http';
import { randomUUID } from 'node:crypto';
import { createInterface } from 'node:readline';
import { itineraryPrompt, RequestFault, validateItineraryRequest, validateReply } from './contract.mjs';

const name = 'travel-planner';
const version = '0.2';
const owner = 'coursework-local';
const manifest = {
  protocol_version: version, name, version: '0.1.0', capabilities: ['events', 'actions'],
  actions: { 'message.reply': { content: ['markdown'], interim: false } },
  queries: [],
  auth_schema: { type: 'object', additionalProperties: false },
  config_schema: { type: 'object', additionalProperties: false }
};

const maxBody = 8 * 1024;
function respond(res, status, body) {
  if (res.writableEnded || res.destroyed) return;
  res.writeHead(status, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' });
  res.end(JSON.stringify(body));
}

async function bodyJson(req) {
  if (req.headers['content-type']?.split(';')[0]?.trim().toLowerCase() !== 'application/json') {
    throw new RequestFault(415, 'expected_json');
  }
  if (Number(req.headers['content-length']) > maxBody) throw new RequestFault(413, 'body_too_large');
  // Iteration with destroyOnReturn:false allows the server to return a 413 even for chunked bodies.
  let size = 0;
  const chunks = [];
  for await (const chunk of req.iterator({ destroyOnReturn: false })) {
    size += chunk.length;
    if (size > maxBody) throw new RequestFault(413, 'body_too_large');
    chunks.push(chunk);
  }
  try { return JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(Buffer.concat(chunks))); }
  catch { throw new RequestFault(400, 'invalid_json'); }
}

export function createBridge({ emit, port = 8789, timeoutMs = 45_000 }) {
  let accepting = false;
  let pending;
  let lastDeliveredId;
  const server = createServer({ requestTimeout: 15_000, headersTimeout: 10_000 }, async (req, res) => {
    try {
      const host = req.headers.host ?? '';
      if (!/^(127\.0\.0\.1|localhost|10\.0\.2\.2)(?::\d{1,5})?$/i.test(host) || req.headers.origin) {
        throw new RequestFault(403, 'local_clients_only');
      }
      if (req.method === 'GET' && req.url === '/health') {
        return respond(res, accepting ? 200 : 503, { connectorStarted: accepting, modelVerified: false });
      }
      if (req.url !== '/api/itinerary') throw new RequestFault(404, 'not_found');
      if (req.method !== 'POST') throw new RequestFault(405, 'method_not_allowed');
      req.setTimeout(8_000, () => req.destroy());
      const itinerary = validateItineraryRequest(await bodyJson(req));
      req.setTimeout(0);
      if (res.destroyed) return;
      if (!accepting) throw new RequestFault(503, 'connector_not_accepting');
      // Reserve one slot per instance, up to the existing reply deadline.
      if (pending) throw new RequestFault(429, 'itinerary_busy');

      const id = randomUUID();
      const conversationId = 'trip:' + id;
      const timer = setTimeout(() => settle(504, { error: 'ovsa_timeout' }), timeoutMs);
      pending = { id, res, timer, places: itinerary.places };
      res.once('close', () => {
        // A client disconnect is not an upstream cancellation. Drop the
        // closed response, not the slot for the already dispatched request.
        if (pending?.id === id) pending.res = undefined;
      });

      try {
        await emit({
          protocol_version: version, type: 'EVENT', id: 'message:' + id, connector: name, instance: name,
          kind: 'message.created', occurred_at: Date.now(),
          subject: { type: 'conversation', id: conversationId },
          actor: { type: 'user', id: owner },
          content: { text: itineraryPrompt(itinerary) },
          conversation: { id: conversationId, type: 'p2p' },
          message: { id, type: 'text' },
          reply_route: { action: 'message.reply', input: { message_id: id } }
        });
      } catch {
        if (pending?.id === id) settle(502, { error: 'connector_pipe_failed' });
      }
    } catch (error) {
      if (error.status === 413 || error.status === 415) {
        // No unbounded uploads on failed JSON requests: tell the client this socket won't be reused.
        res.setHeader('connection', 'close');
      }
      if (error.status === 405) res.setHeader('allow', 'POST');
      respond(res, error.status ?? 500, { error: error.code ?? 'internal_error' });
    }
  });

  function settle(status, result) {
    if (!pending) return;
    const { res, timer } = pending;
    pending = undefined;
    clearTimeout(timer);
    if (res) respond(res, status, result);
  }

  async function handle(req) {
    if (req === null || typeof req !== 'object' || req.protocol_version !== version
      || req.type !== 'REQUEST' || typeof req.id !== 'string' || !req.id || req.id.length > 200) return;
    let result;
    try {
      switch (req.operation) {
        case 'spec':
          result = { manifest };
          break;
        case 'check':
          result = { owner: { id: owner, target: { chat_id: owner } } };
          break;
        case 'start':
          if (!server.listening) {
            await new Promise((resolve, reject) => {
              server.once('error', reject);
              server.listen(port, '127.0.0.1', () => {
                server.removeListener('error', reject);
                resolve();
              });
            });
          }
          accepting = true;
          result = {};
          break;
        case 'pause':
          accepting = false;
          result = {};
          break;
        case 'stop':
          await close();
          result = {};
          break;
        case 'action': {
          if (req.payload?.name !== 'message.reply') throw new Error('unsupported_action');
          const input = req.payload.input;
          const id = input?.message_id;
          if (id && id === lastDeliveredId) return resultEnvelope(req.id, { message_id: 'reply:' + id });
          if (!pending || id !== pending.id) throw new Error('unknown_itinerary_request');
          let plan;
          try {
            plan = validateReply(input.content?.type === 'markdown' ? input.content.text : null, pending.places);
          } catch (error) {
            settle(error.status ?? 502, { error: error.code ?? 'invalid_ovsa_reply' });
            // The delivery was consumed even though its plan did not pass HTTP validation.
            lastDeliveredId = id;
            result = { message_id: 'reply:' + id };
            break;
          }
          lastDeliveredId = id;
          settle(200, plan);
          result = { message_id: 'reply:' + id };
          break;
        }
        default:
          throw new Error('unsupported_operation');
      }
    } catch (error) {
      const code = req.operation === 'start' ? 'connector_bind_failed' : error.message;
      return { protocol_version: version, type: 'RESULT', request_id: req.id, ok: false, error: code };
    }
    return resultEnvelope(req.id, result);
  }

  async function close(status = 503, error = 'connector_stopped') {
    accepting = false;
    settle(status, { error });
    if (server.listening) {
      await new Promise((resolve) => {
        server.close(resolve);
        server.closeAllConnections();
      });
    }
  }

  // An over-limit protocol line is almost certainly the awaited reply; never drop it
  // silently or the HTTP request hangs until timeout with no RESULT ever sent.
  function handleOversizedLine(line) {
    settle(502, { error: 'ovsa_reply_too_large' });
    const id = /"id"\s*:\s*"([^"\\]{1,200})"/.exec(line.slice(0, 4096))?.[1];
    if (!id) return undefined;
    return { protocol_version: version, type: 'RESULT', request_id: id, ok: false, error: 'request_too_large' };
  }

  return { server, handle, close, handleOversizedLine };
}

function resultEnvelope(id, result) {
  return { protocol_version: version, type: 'RESULT', request_id: id, ok: true, result };
}

export async function runConnector({ input = process.stdin, output = process.stdout, port = 8789 } = {}) {
  const lines = createInterface({ input, crlfDelay: Infinity });
  let outputFailure;
  const outputClosed = (error) => {
    outputFailure ??= error;
    lines.close();
  };
  // Writable emits 'error' even when its write callback is notified.
  output.on('error', outputClosed);
  const emit = (message) => new Promise((resolve, reject) => {
    if (outputFailure) return reject(outputFailure);
    output.write(JSON.stringify(message) + '\n', (error) => {
      if (!error) return resolve();
      reject(error); // Let the pending HTTP request receive connector_pipe_failed.
      outputClosed(error);
    });
  });
  const bridge = createBridge({ emit, port });
  try {
    for await (const line of lines) {
      if (line.length > 64_000) {
        const res = bridge.handleOversizedLine(line);
        if (res) await emit(res);
        continue;
      }
      let req;
      try { req = JSON.parse(line); } catch { continue; }
      const res = await bridge.handle(req);
      if (res) await emit(res);
      if (req?.operation === 'stop' && res?.ok) break;
    }
    if (outputFailure) throw outputFailure;
  } finally {
    lines.close();
    input.pause();
    // A dispatched trip waiting on its reply gets the same pipe failure
    // as one that could not be dispatched at all, not a generic stop.
    try { await (outputFailure ? bridge.close(502, 'connector_pipe_failed') : bridge.close()); }
    finally { output.off('error', outputClosed); }
  }
}
