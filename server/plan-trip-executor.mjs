import { fields, RequestFault, shortText, validPlaceId } from './contract.mjs';
import { buildPlanTripDraft } from './plan-trip-contract.mjs';

const DEFAULT_ROAD_TIMEOUT_MS = 4_000;
const MAX_ROAD_TIMEOUT_MS = 10_000;
const ENDPOINT_FIELDS = ['placeId', 'longitude', 'latitude'];
const RESULT_FIELDS = [
  'taskId', 'revision', 'coordinateSystem', 'from', 'to', 'mode', 'durationSeconds',
];

function endpoint({ placeId, longitude, latitude }) {
  return Object.freeze({ placeId, longitude, latitude });
}

function sameEndpoint(actual, expected) {
  return fields(actual, ENDPOINT_FIELDS) && ENDPOINT_FIELDS.every((key) => actual[key] === expected[key]);
}

async function queryRoad(identity, lookup, timeoutMs) {
  const { taskId, ...leg } = identity;
  const unavailable = { ...leg, status: 'unavailable' };
  const controller = new AbortController();
  let timer;
  const deadline = new Promise((resolve) => {
    timer = setTimeout(() => {
      resolve(null);
      controller.abort();
    }, timeoutMs);
  });
  try {
    const result = await Promise.race([
      deadline,
      Promise.resolve().then(() => lookup(identity, { signal: controller.signal })),
    ]);
    const shape = result && Object.hasOwn(result, 'geometryParts') ? 'geometryParts' : 'geometry';
    if (!fields(result, [...RESULT_FIELDS, shape]) || result.taskId !== taskId || result.revision !== leg.revision
        || result.coordinateSystem !== leg.coordinateSystem || result.mode !== leg.mode
        || !sameEndpoint(result.from, leg.from) || !sameEndpoint(result.to, leg.to)) return unavailable;
    return { ...leg, status: 'ready', [shape]: result[shape], durationSeconds: result.durationSeconds };
  } catch {
    // Adapter exceptions may contain credentials. No error text crosses the draft boundary.
    return unavailable;
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Run a single plan_trip tool call; no transport, model invocation, or persistence.
 * trustedContext is supplied by the future Worker host, not by a tool-call argument.
 */
export async function executePlanTrip(input, trustedContext) {
  if (!fields(input, ['request', 'proposal']) || !input.proposal || typeof input.proposal !== 'object'
      || Array.isArray(input.proposal)) {
    throw new RequestFault(400, 'invalid_plan_trip_tool_input');
  }
  const { taskId, revision, roadLookup, timeoutMs = DEFAULT_ROAD_TIMEOUT_MS,
    onTrustedRoadResults } = trustedContext ?? {};
  if (!validPlaceId(taskId) || !shortText(revision, 128) || (roadLookup !== undefined && typeof roadLookup !== 'function')
      || (onTrustedRoadResults !== undefined && typeof onTrustedRoadResults !== 'function')
      || !Number.isSafeInteger(timeoutMs) || timeoutMs < 1 || timeoutMs > MAX_ROAD_TIMEOUT_MS) {
    throw new TypeError('invalid plan_trip tool context');
  }

  let request, proposalText;
  try {
    request = structuredClone(input.request);
    proposalText = JSON.stringify(structuredClone(input.proposal));
  } catch {
    throw new RequestFault(400, 'invalid_plan_trip_tool_input');
  }

  // Validate the whole input before launching any lookup, then keep the same snapshot during awaits.
  const initial = buildPlanTripDraft({ request, proposalText, revision });
  if (roadLookup === undefined || !initial.legs.length) return { taskId, draft: initial };
  // The builder enforces 1–3 stops, so there are at most two outstanding lookups.
  // Report each settled leg as it lands: a caller with an overall deadline
  // can keep a finished leg instead of discarding it with a stalled sibling.
  const settled = [];
  const trustedRoadResults = await Promise.all(initial.legs.map(({ mode }, i) => queryRoad(Object.freeze({
    taskId, revision, coordinateSystem: initial.coordinateSystem, mode,
    from: endpoint(initial.stops[i]), to: endpoint(initial.stops[i + 1]),
  }), roadLookup, timeoutMs).then((result) => {
    settled[i] = result;
    try { onTrustedRoadResults?.(settled.filter(Boolean)); } catch { /* Progress never breaks a lookup. */ }
    return result;
  })));
  return { taskId, draft: buildPlanTripDraft({ request, proposalText, revision, trustedRoadResults }) };
}
