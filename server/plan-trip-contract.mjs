import { fields, RequestFault, shortText, validPlaceId, validTravelMode } from './contract.mjs';

const CRS = 'GCJ-02';
const MAX_STOPS = 3;
const MAX_NOTE_CODE_POINTS = 180;
const MAX_GEOMETRY_POINTS = 20_000;
const STOP_FIELDS = ['placeId', 'name', 'longitude', 'latitude'];
const ROAD_IDENTITY = ['revision', 'coordinateSystem', 'from', 'to', 'mode', 'status'];

function coordinates(lon, lat) {
  return Number.isFinite(lon) && lon >= -180 && lon <= 180
    && Number.isFinite(lat) && lat >= -90 && lat <= 90;
}

function planNote(value) {
  // JSON Schema maxLength counts Unicode code points, not UTF-16 units.
  // A code point occupies at most two units; keep the existing text checks.
  return shortText(value, MAX_NOTE_CODE_POINTS * 2) && [...value].length <= MAX_NOTE_CODE_POINTS;
}

function snapshot(value, allowNote = false) {
  const exact = fields(value, STOP_FIELDS);
  if (!(exact || (allowNote && fields(value, [...STOP_FIELDS, 'note'])))
      || !validPlaceId(value.placeId) || !shortText(value.name, 120)
      || !coordinates(value.longitude, value.latitude)
      || (!exact && !planNote(value.note))) return null;
  return {
    placeId: value.placeId, name: value.name,
    // JSON serializes -0 as 0. Keep both sides of the native reply check canonical.
    longitude: value.longitude === 0 ? 0 : value.longitude,
    latitude: value.latitude === 0 ? 0 : value.latitude,
    ...(exact ? {} : { note: value.note }),
  };
}

function snapshots(values, min, allowNote) {
  if (!Array.isArray(values) || values.length < min || values.length > MAX_STOPS) return null;
  const copies = Array.from(values, (value) => snapshot(value, allowNote));
  return copies.every(Boolean) && new Set(copies.map(({ placeId }) => placeId)).size === copies.length
    ? copies : null;
}

function planningText(value) {
  // Pasted planning text may contain ordinary line breaks and indentation.
  return typeof value === 'string' && shortText(value.replace(/[\t\r\n]/g, ' '), 240);
}

/** The caller supplies already-selected real POI snapshots; this does not resolve or geocode them. */
export function validatePlanTripRequest(body) {
  const required = ['goal', 'coordinateSystem', 'selectedPlaces'];
  const optional = ['constraints', 'existingDraft', 'lockedVisited'];
  if (!body || !fields(body, [...required, ...optional.filter((key) => Object.hasOwn(body, key))])
      || body.coordinateSystem !== CRS || !planningText(body.goal)
      || (Object.hasOwn(body, 'constraints') && !planningText(body.constraints))) {
    throw new RequestFault(400, 'invalid_plan_trip_request');
  }
  const selected = snapshots(body.selectedPlaces, 0, false);
  const old = !Object.hasOwn(body, 'existingDraft') ? []
    : fields(body.existingDraft, ['stops']) && snapshots(body.existingDraft.stops, 1, true);
  const lockedIds = Object.hasOwn(body, 'lockedVisited') ? body.lockedVisited : [];
  if (!selected || !old || !Array.isArray(lockedIds) || lockedIds.length > MAX_STOPS
      || !lockedIds.every(validPlaceId) || new Set(lockedIds).size !== lockedIds.length) {
    throw new RequestFault(400, 'invalid_plan_trip_places');
  }
  const selectedById = new Map(selected.map((stop) => [stop.placeId, stop]));
  // Historical membership uses the saved draft order, not the order in the mark list.
  const lockedSet = new Set(lockedIds);
  const locked = old.filter(({ placeId }) => lockedSet.has(placeId));
  if (locked.length !== lockedIds.length) throw new RequestFault(400, 'invalid_locked_stops');
  for (const stop of locked) selectedById.set(stop.placeId, stop);
  if (selectedById.size < 1 || selectedById.size > MAX_STOPS) {
    throw new RequestFault(400, 'invalid_plan_trip_places');
  }
  return { goal: body.goal, constraints: body.constraints, places: [...selectedById.values()], locked };
}

function stopsAndModes(text, { places, locked }) {
  const fail = () => { throw new RequestFault(502, 'invalid_plan_trip_proposal'); };
  if (typeof text !== 'string' || text.length > 6_000) fail();
  if (text.trim() === 'TRIP_PLAN_UNAVAILABLE') throw new RequestFault(502, 'plan_trip_unavailable');
  let proposal;
  try { proposal = JSON.parse(text); } catch { fail(); }
  if (!fields(proposal, ['stops', 'modes', 'notes'])
      || !Array.isArray(proposal.stops) || proposal.stops.length !== places.length
      || !Array.isArray(proposal.modes) || proposal.modes.length !== places.length - 1
      || !proposal.modes.every(validTravelMode)
      || !Array.isArray(proposal.notes) || proposal.notes.length > 5
      || !proposal.notes.every(planNote)) fail();
  const unused = new Map(places.map((stop) => [stop.placeId, stop]));
  const stops = proposal.stops.map((row, index) => {
    const withNote = fields(row, ['placeId', 'note']);
    if (!(fields(row, ['placeId']) || (withNote && planNote(row.note)))) fail();
    const stop = unused.get(row.placeId);
    if (!stop) fail();
    unused.delete(row.placeId);
    // Completed stops are the immutable prefix; only upcoming stops may be reordered.
    if (index < locked.length) {
      if (locked[index].placeId !== stop.placeId || (withNote && stop.note !== row.note)) fail();
      return { ...stop, lockedVisited: true };
    }
    return { ...stop, ...(withNote ? { note: row.note } : {}), lockedVisited: false };
  });
  return { stops, modes: proposal.modes, notes: proposal.notes };
}

function sameEndpoint(value, stop) {
  return fields(value, ['placeId', 'longitude', 'latitude'])
    && value.placeId === stop.placeId && value.longitude === stop.longitude && value.latitude === stop.latitude;
}

function mapSegment(from, to, mode, revision, evidence) {
  const common = { fromPlaceId: from.placeId, toPlaceId: to.placeId, mode };
  const matches = evidence.filter((row) => row?.revision === revision && row.coordinateSystem === CRS
    && row.mode === mode && sameEndpoint(row.from, from) && sameEndpoint(row.to, to));
  if (!matches.length) return { ...common, status: 'pending' };
  const [result] = matches;
  const multipart = Object.hasOwn(result, 'geometryParts');
  const shape = multipart ? 'geometryParts' : 'geometry';
  if (matches.length !== 1 || result.status !== 'ready'
      || !fields(result, [...ROAD_IDENTITY, shape, 'durationSeconds'])
      || !Number.isSafeInteger(result.durationSeconds) || result.durationSeconds <= 0) {
    return { ...common, status: 'unavailable' };
  }
  const parts = multipart ? result.geometryParts : [result.geometry];
  if (!Array.isArray(parts) || parts.length < (multipart ? 2 : 1)
      || parts.length > MAX_GEOMETRY_POINTS / 2) return { ...common, status: 'unavailable' };
  let total = 0;
  for (const line of parts) {
    if (!Array.isArray(line) || line.length < 2 || (total += line.length) > MAX_GEOMETRY_POINTS
        || !Array.from(line).every((point) => Array.isArray(point) && point.length === 2
          && coordinates(point[0], point[1]))) return { ...common, status: 'unavailable' };
  }
  const copy = parts.map(line => line.map(point => [...point]));
  return { ...common, status: 'ready', [shape]: multipart ? copy : copy[0],
    durationSeconds: result.durationSeconds };
}

/**
 * Build a map-ready draft without persistence. revision must be caller-generated and fresh for each edit.
 * trustedRoadResults is a private adapter channel, never sourced from the user request or model reply.
 */
export function buildPlanTripDraft({ request, proposalText, revision, trustedRoadResults = [] }) {
  if (!shortText(revision, 128) || !Array.isArray(trustedRoadResults) || trustedRoadResults.length > 32) {
    throw new TypeError('invalid plan_trip adapter context');
  }
  const { stops, modes, notes } = stopsAndModes(proposalText, validatePlanTripRequest(request));
  const legs = modes.map((mode, index) => mapSegment(stops[index], stops[index + 1], mode, revision, trustedRoadResults));
  return { status: 'draft', revision, coordinateSystem: CRS, stops, legs, notes };
}
