import { createServer } from 'node:http';
import { randomUUID } from 'node:crypto';
import { createInterface } from 'node:readline';
import { isAbsolute } from 'node:path';
import { itineraryPrompt, RequestFault, validateItineraryRequest, validateReply } from './contract.mjs';
import { validatePlanTripRequest } from './plan-trip-contract.mjs';
import { enrichDraftReply, PLAN_TRIP_DECLINE, readDraftReply, taskPrompt } from './plan-trip-reply.mjs';
import { createAmapRoadLookup } from './amap-road-lookup.mjs';
import { createPlanTripReceipts, receiptKey } from './plan-trip-receipts.mjs';
import { TRIP_PROGRESS_ACTION, TRIP_PROGRESS_HEADER, recordTripFailure, recordTripMilestone, recordTripStopped } from './plan-trip-native.mjs';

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
const ROAD_HEADER = 'x-travel-route-evidence';
const ROAD_VERSION = 'amap-v5';
const ROAD_PARTS_VERSION = 'amap-v5-parts';
const CANCELLED = { error: 'trip_receipt_cancelled' };
const maxProtocolLine = 64_000;
// Recover a trustworthy request ID from modestly oversized envelopes only.
const maxDiagnosticLine = 128 * 1024;

function isConnectorRequest(req) {
  return req !== null && typeof req === 'object' && req.protocol_version === version
    && req.type === 'REQUEST' && typeof req.id === 'string' && req.id.length > 0 && req.id.length <= 200;
}

function respond(res, status, body, nativeMilestone) {
  if (res.writableEnded || res.destroyed) return;
  res.writeHead(status, {
    'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store',
    ...(status === 202 && { 'retry-after': '2' }),
    ...(status === 202 && nativeMilestone && { [TRIP_PROGRESS_HEADER]: nativeMilestone.id + ' ' + nativeMilestone.state }),
  });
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

// RFC 7240: Prefer is a comma-separated list of preferences whose
// values may be quoted-strings, so commas and escaped quotes inside
// a quoted value are not list separators (#363). Only a standalone
// preference named respond-async (names are case-insensitive, #212)
// asks for async; parameters after ';' and unknown extensions are
// ignored.
function prefersAsync(value) {
  if (typeof value !== 'string') return false;
  const preferences = [];
  let current = '';
  let quoted = false;
  for (let i = 0; i < value.length; i++) {
    const char = value[i];
    if (quoted && char === '\\' && i + 1 < value.length) {
      current += char + value[++i];
    } else if (char === '"') {
      quoted = !quoted;
      current += char;
    } else if (char === ',' && !quoted) {
      preferences.push(current);
      current = '';
    } else {
      current += char;
    }
  }
  preferences.push(current);
  return preferences.some((preference) =>
    preference.trim().split(/[;=]/, 1)[0].trim().toLowerCase() === 'respond-async');
}

export function createBridge({
  emit, port = 8789, timeoutMs = 45_000, asyncTimeoutMs = 300_000, artifactTempDir, receiptClock, roadLookup,
}) {
  const draftsEnabled = typeof artifactTempDir === 'string' && isAbsolute(artifactTempDir);
  const spec = draftsEnabled
    ? { ...manifest, actions: {
      'message.reply': { content: ['markdown', 'file'], interim: false },
      [TRIP_PROGRESS_ACTION]: {},
    } }
    : manifest;
  const receipts = createPlanTripReceipts({ now: receiptClock });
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
      if (req.url === '/api/plan-trip/status') {
        if (req.method !== 'GET' && req.method !== 'DELETE') {
          res.setHeader('allow', 'GET, DELETE');
          return respond(res, 405, { error: 'method_not_allowed' });
        }
        const key = receiptKey(req.headers.authorization);
        const row = key && draftsEnabled && receipts.find(key);
        if (!row) throw new RequestFault(404, 'trip_receipt_unknown');
        if (req.method === 'DELETE') {
          if (row.status !== 410) {
            if (row.status !== 202 || pending?.receipt !== row) {
              throw new RequestFault(409, 'trip_receipt_already_finished');
            }
            if (pending.enriching) {
              // A validated artifact already arrived; only our road lookup remains.
              // Record the delivery on the receipt, not just in lastDeliveredId,
              // so redelivery still confirms after a newer receipt completes.
              lastDeliveredId = pending.id;
              settle(410, CANCELLED, true);
            } else {
              // Do not free the shared dispatch slot yet: OVSA may still be
              // running the original task. Its real reply or deadline frees it.
              receipts.settle(row, 410, CANCELLED);
            }
          }
          return respond(res, 200, { state: 'cancelled' });
        }
        return respond(res, row.status, row.body, row.nativeMilestone);
      }
      const draftRequest = req.url === '/api/plan-trip';
      if (!draftRequest && req.url !== '/api/itinerary') throw new RequestFault(404, 'not_found');
      if (req.method !== 'POST') throw new RequestFault(405, 'method_not_allowed');
      if (draftRequest && !draftsEnabled) throw new RequestFault(503, 'map_draft_transport_unavailable');
      const asyncDraft = draftRequest && prefersAsync(req.headers.prefer);
      const key = asyncDraft ? receiptKey(req.headers.authorization) : undefined;
      if (asyncDraft && !key) throw new RequestFault(400, 'invalid_trip_receipt');
      const roadHeader = draftRequest && req.headers[ROAD_HEADER];
      if (roadHeader && (!asyncDraft || ![ROAD_VERSION, ROAD_PARTS_VERSION].includes(roadHeader))) {
        throw new RequestFault(400, 'invalid_trip_route_evidence');
      }
      const roadEvidence = roadHeader || null;
      req.setTimeout(8_000, () => req.destroy());
      const body = await bodyJson(req);
      const draftParams = draftRequest ? validatePlanTripRequest(body) : undefined;
      const itinerary = draftRequest ? body : validateItineraryRequest(body);
      req.setTimeout(0);
      if (res.destroyed) return;
      // The same receipt cannot change representation. Compare the validated
      // visited set in saved-draft order, without rewriting the dispatched request.
      const receiptInput = key && {
        itinerary: Object.hasOwn(itinerary, 'lockedVisited')
          ? { ...itinerary, lockedVisited: draftParams.locked.map(({ placeId }) => placeId) }
          : itinerary,
        roadEvidence,
      };
      const known = key && receipts.find(key, receiptInput);
      if (known) return respond(res, known.status, known.body);
      if (!accepting) throw new RequestFault(503, 'connector_not_accepting');
      // Legacy and asynchronous callers share the same single dispatch slot.
      if (pending) throw new RequestFault(429, 'itinerary_busy');

      const id = randomUUID();
      const conversationId = 'trip:' + id;
      const revision = draftRequest ? randomUUID() : undefined;
      const receipt = key ? receipts.reserve(key, receiptInput, id) : undefined;
      const timer = setTimeout(expire, receipt ? asyncTimeoutMs : timeoutMs);
      const slot = pending = { id, res: receipt ? undefined : res, timer, receipt, revision,
        roadAbort: roadEvidence && roadLookup ? new AbortController() : null,
          allowMultipart: roadEvidence === ROAD_PARTS_VERSION,
        ...(draftRequest ? { request: itinerary } : { places: itinerary.places }) };
      if (!receipt) {
        res.once('close', () => {
          // A disconnect is not a cancellation of an already dispatched request.
          if (pending === slot) slot.res = undefined;
        });
      }

      async function dispatch() {
        try {
          await emit({
            protocol_version: version, type: 'EVENT', id: 'message:' + id, connector: name, instance: name,
            kind: 'message.created', occurred_at: Date.now(),
            subject: { type: 'conversation', id: conversationId },
            actor: { type: 'user', id: owner },
            content: { text: draftRequest ? taskPrompt(itinerary, revision) : itineraryPrompt(itinerary) },
            ...(draftRequest && { data: { travel_plan_v1: { request: itinerary, revision } } }),
            conversation: { id: conversationId, type: 'p2p' },
            message: { id, type: 'text' },
            reply_route: { action: 'message.reply', input: { message_id: id } }
          });
        } catch {
          if (pending === slot) settle(502, { error: 'connector_pipe_failed' });
        }
      }
      const dispatched = dispatch();
      if (receipt) return respond(res, receipt.status, receipt.body);
      await dispatched;
    } catch (error) {
      if (error.status === 413 || error.status === 415) {
        // No unbounded uploads on failed JSON requests: tell the client this socket won't be reused.
        res.setHeader('connection', 'close');
      }
      if (error.status === 405) res.setHeader('allow', 'POST');
      respond(res, error.status ?? 500, { error: error.code ?? 'internal_error' });
    }
  });

  function settle(status, result, delivered = status === 200) {
    if (!pending) return;
    const { res, timer, receipt, roadAbort } = pending;
    pending = undefined;
    clearTimeout(timer);
    roadAbort?.abort();
    if (receipt) receipts.settle(receipt, status, result, delivered);
    if (res) respond(res, status, result);
  }

  // Keep legs that already settled ready (validated and size-capped by the
  // enriching snapshot); degrade only unfinished legs, stripping any road
  // evidence from them rather than fabricating or half-keeping a route.
  function degradedDraft(draft) {
    return { ...draft, legs: draft.legs.map((leg) => leg.status === 'ready' ? leg
      : { fromPlaceId: leg.fromPlaceId, toPlaceId: leg.toPlaceId, mode: leg.mode, status: 'unavailable' }) };
  }

  function expire() {
    if (!pending) return;
    if (pending.enriching && pending.acceptedDraft) {
      // A compliant draft was already confirmed before the deadline; only
      // the optional road lookup is unfinished. Deliver the confirmed
      // stops and any leg that already finished, degrade the rest to
      // unavailable (never fabricate road evidence), and let settle()
      // abort the provider calls. Without a confirmed draft the original
      // timeout still applies.
      const { acceptedDraft } = pending;
      lastDeliveredId = pending.id;
      settle(200, { draft: degradedDraft(acceptedDraft) });
      return;
    }
    settle(504, { error: 'ovsa_timeout' });
  }

  async function finishRoadDraft(slot, parsed, taskId) {
    let { draft } = parsed;
    let progressed = false;
    try {
      draft = await enrichDraftReply(parsed, {
        request: slot.request, revision: slot.revision, taskId, roadLookup,
        signal: slot.roadAbort.signal, allowMultipart: slot.allowMultipart,
        // Track the latest settled-leg snapshot on the slot so expire()
        // can deliver finished legs at the overall deadline instead of
        // discarding them with a stalled sibling lookup.
        onProgress(snapshot) {
          if (pending !== slot) return;
          progressed = true;
          slot.acceptedDraft = snapshot;
        },
      });
    } catch {
      // The artifact was already validated; preserve its stops if enriching
      // fails, plus any leg that had already settled ready.
      if (progressed) draft = degradedDraft(slot.acceptedDraft);
    }
    if (pending !== slot) return; // The receipt ended while the provider ran.
    lastDeliveredId = slot.id;
    settle(200, { draft });
  }

  // A validated draft can beat the trusted started notice (#362):
  // the notice is best-effort, so ordering is not guaranteed. The
  // draft waits on the slot (enriching, acceptedDraft set, so the
  // deadline and phone-cancel paths already degrade it) and only a
  // matching started notice may authorize the road lookup. A notice
  // naming a different task than the artifact can never authorize
  // it, so degrade at once instead of waiting out the deadline --
  // that holds for a created notice too (#829): it already binds
  // this receipt to the other task, and recordTripMilestone rejects
  // any later notice naming a different one, so no matching started
  // can ever follow. Only a matching created notice keeps waiting.
  function resumeRoadDraft(slot) {
    if (!slot?.awaitingRoad || pending !== slot) return;
    const native = slot.receipt?.nativeMilestone;
    if (!native) return;
    const parsed = slot.awaitingRoad;
    if (native.id !== parsed.taskId) {
      slot.awaitingRoad = undefined;
      lastDeliveredId = slot.id;
      settle(200, { draft: degradedDraft(slot.acceptedDraft) });
      return;
    }
    if (native.state !== 'started') return;
    slot.awaitingRoad = undefined;
    void finishRoadDraft(slot, parsed, native.id);
  }

  async function handle(req) {
    if (!isConnectorRequest(req)) return;
    let result;
    try {
      switch (req.operation) {
        case 'spec':
          result = { manifest: spec };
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
          if (draftsEnabled && req.payload?.name === TRIP_PROGRESS_ACTION) {
            if (req.payload.input?.state === 'failed' || req.payload.input?.state === 'stopped') {
              result = req.payload.input.state === 'failed'
                ? recordTripFailure(pending, req.payload.input)
                : recordTripStopped(pending, req.payload.input);
              if (pending.awaitingRoad) {
                // The task ended before any trusted started notice
                // could authorize roads for the validated draft:
                // deliver its stops with legs explicitly unavailable
                // instead of holding the receipt to the deadline.
                const slot = pending;
                slot.awaitingRoad = undefined;
                lastDeliveredId = slot.id;
                settle(200, { draft: degradedDraft(slot.acceptedDraft) });
                result = { updated: false };
              } else if (pending.enriching) {
                // A validated draft already arrived; it wins over a late
                // terminal notice and settles through the road lookup.
                result = { updated: false };
              } else {
                // The native task ended failed or was stopped by its owner,
                // with no draft or final reply: end only this receipt and
                // free the dispatch slot now. Keep the two apart in the
                // error code (and from an explicit plan_trip_unavailable
                // refusal) so the phone can say "此行程已停止" for an owner
                // stop instead of blaming the reply. A phone-cancelled
                // receipt keeps its 410; settle() preserves it while
                // draining the slot.
                lastDeliveredId = pending.id;
                settle(502, { error: req.payload.input.state === 'stopped'
                  ? 'plan_trip_stopped' : 'plan_trip_failed' }, true);
              }
            } else {
              result = recordTripMilestone(pending, req.payload.input);
              resumeRoadDraft(pending);
            }
            break;
          }
          if (req.payload?.name !== 'message.reply') throw new Error('unsupported_action');
          const input = req.payload.input;
          const id = input?.message_id;
          if (id && (id === lastDeliveredId || receipts.delivered(id) || (id === pending?.id && pending.enriching))) {
            return resultEnvelope(req.id, { message_id: 'reply:' + id });
          }
          if (!pending || id !== pending.id) throw new Error('unknown_itinerary_request');
          const slot = pending;
          if (slot.revision) {
            if (input.content?.type === 'markdown' && typeof input.content.text === 'string'
                && input.content.text.trim() === PLAN_TRIP_DECLINE) {
              lastDeliveredId = id;
              settle(502, { error: 'plan_trip_unavailable' }, true);
              result = { message_id: 'reply:' + id };
              break;
            }
            // A concurrent duplicate (Core retry while the snapshot is still
            // being read) shares this delivery instead of re-reading the
            // file and then failing on the already-settled slot/receipt.
            const delivery = slot.delivery ??= (async () => {
              const parsed = await readDraftReply(input.content, {
                request: slot.request, revision: slot.revision, tempDir: artifactTempDir,
              });
              if (pending !== slot) {
                if (id === lastDeliveredId || receipts.delivered(id)) return;
                throw new Error('unknown_itinerary_request');
              }
              // A concurrent retry may have validated its snapshot first.
              if (slot.enriching) return;
              // The artifact's taskId is not authority. Only the native host's
              // milestone for this receipt can bind provider calls to a task.
              const native = slot.receipt?.nativeMilestone;
              if (slot.roadAbort && native && native.id !== parsed.taskId) throw new Error('invalid_map_draft_reply');
              if (slot.receipt?.status === 410) {
                // Valid original reply drains the occupied slot without publishing.
                lastDeliveredId = id;
                settle(410, CANCELLED, true);
              } else if (slot.roadAbort && parsed.draft.legs.every(({ mode }) =>
                roadLookup.supportedModes?.includes(mode) === false)) {
                // No legs (#464) or none supported by this adapter (#786).
                // Nothing to authorize. Unknown capabilities still wait
                // for a trusted started notice before any provider call.
                lastDeliveredId = id;
                settle(200, { draft: degradedDraft(parsed.draft) });
              } else if (slot.roadAbort && native?.state === 'started') {
                // Only opt-in asynchronous receipts take this path. Accept the
                // validated artifact now; road lookup must not hold the stdin loop.
                slot.enriching = true;
                // Keep the validated draft on the slot: if the overall
                // deadline passes during the optional road lookup, expire()
                // delivers these stops with degraded legs instead of 504.
                slot.acceptedDraft = parsed.draft;
                void finishRoadDraft(slot, parsed, native.id);
              } else if (slot.roadAbort) {
                // The draft beat the trusted started notice (#362).
                // Settling now would publish 'pending' legs no query
                // will ever run, and the late notice could not revive
                // the receipt. Hold the validated draft on the slot
                // within the existing deadline: resumeRoadDraft runs
                // the lookup when the matching notice lands, and
                // expire() degrades the legs to unavailable if it
                // never does. The artifact's taskId alone is not
                // authority, so no provider call starts here.
                slot.enriching = true;
                slot.acceptedDraft = parsed.draft;
                slot.awaitingRoad = parsed;
              } else {
                lastDeliveredId = id;
                settle(200, { draft: parsed.draft });
              }
            })();
            try {
              await delivery;
            } catch (error) {
              // A failed validation must not block a corrected retry.
              if (slot.delivery === delivery) slot.delivery = undefined;
              if (id !== lastDeliveredId && !receipts.delivered(id)) throw error;
            }
            result = { message_id: 'reply:' + id };
            break;
          }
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

  function handleOversizedLine(line) {
    if (line.length > maxDiagnosticLine) return;
    let req;
    try { req = JSON.parse(line); } catch { return; }
    if (!isConnectorRequest(req)) return;
    // Reject the envelope without dispatching it. Only the live trip's own
    // reply may fail its HTTP request; late replies and control frames may not.
    // A validated draft already accepted for this trip (#547) wins over a
    // bad duplicate: refuse the duplicate, keep the stops and finished
    // legs, and let the road lookup settle or degrade on its own deadline.
    if (pending && req.operation === 'action' && req.payload?.name === 'message.reply'
      && req.payload.input?.message_id === pending.id
      && !pending.enriching && !pending.acceptedDraft) {
      settle(502, { error: 'ovsa_reply_too_large' });
    }
    return { protocol_version: version, type: 'RESULT', request_id: req.id, ok: false, error: 'request_too_large' };
  }

  return { server, handle, close, handleOversizedLine };
}

function resultEnvelope(id, result) {
  return { protocol_version: version, type: 'RESULT', request_id: id, ok: true, result };
}

export async function runConnector({
  input = process.stdin, output = process.stdout, port = 8789,
  roadLookup = createAmapRoadLookup({ apiKey: process.env.TRAVEL_AMAP_WEB_KEY }),
} = {}) {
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
  let artifactTempDir;
  try { artifactTempDir = JSON.parse(process.env.PERSONAL_AGENT_CONNECTOR_CONFIG ?? '{}')?.tempDir; }
  catch { /* Standalone mode keeps the legacy endpoint. */ }
  const bridge = createBridge({ emit, port, artifactTempDir, roadLookup });
  try {
    for await (const line of lines) {
      if (line.length > maxProtocolLine) {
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
