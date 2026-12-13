// AMap Web Service v5. Keep this in the Connector, outside model tool arguments.
const MODES = new Map([['walk', 'walking'], ['taxi', 'driving']]);
const MAX_PROVIDER_BYTES = 512 * 1024;
const MAX_POINTS = 20_000;
// A provider polyline starts/ends at the road nearest each endpoint, so
// some snap offset is normal. Beyond this the line plainly never reaches
// the selected endpoint (#562) and must not claim the full duration.
const MAX_ENDPOINT_OFFSET_M = 1_000;
// Near-ties can be normal snap offsets. Only contradict the provider when
// BOTH endpoints are materially closer to the opposite stop (#844).
const REVERSE_ENDPOINT_ADVANTAGE_M = 25;
const NUMBER = /^-?\d{1,3}(?:\.\d{1,8})?$/;

function point(text) {
  const a = text.split(',');
  if (a.length !== 2 || !a.every((value) => NUMBER.test(value))) return null;
  const [lon, lat] = a.map(Number);
  return Math.abs(lon) <= 180 && Math.abs(lat) <= 90 ? [lon, lat] : null;
}

function same(a, b) {
  return a && b && a[0] === b[0] && a[1] === b[1];
}

function metresBetween([lon1, lat1], [lon2, lat2]) {
  const rad = Math.PI / 180;
  const lat = (lat2 - lat1) * rad;
  const lon = (lon2 - lon1) * rad;
  const h = Math.sin(lat / 2) ** 2
    + Math.cos(lat1 * rad) * Math.cos(lat2 * rad) * Math.sin(lon / 2) ** 2;
  return 2 * 6_371_000 * Math.asin(Math.min(1, Math.sqrt(h)));
}

/** The drawn line must cover the requested endpoints in the requested direction. */
function reachesEndpoints(line, from, to) {
  const parts = line.geometryParts ?? [line.geometry];
  const first = parts[0][0], last = parts.at(-1).at(-1);
  const origin = [from.longitude, from.latitude], destination = [to.longitude, to.latitude];
  const forwardStart = metresBetween(first, origin), forwardEnd = metresBetween(last, destination);
  if (forwardStart > MAX_ENDPOINT_OFFSET_M || forwardEnd > MAX_ENDPOINT_OFFSET_M) return false;
  const reverseStart = metresBetween(first, destination), reverseEnd = metresBetween(last, origin);
  return !(reverseStart + REVERSE_ENDPOINT_ADVANTAGE_M <= forwardStart
    && reverseEnd + REVERSE_ENDPOINT_ADVANTAGE_M <= forwardEnd);
}

function geometry(steps, allowMultipart) {
  if (!Array.isArray(steps) || !steps.length) return null;
  const parts = [];
  let points = [], count = 0;
  for (const step of steps) {
    if (typeof step?.polyline !== 'string') return null;
    const raw = step.polyline.split(';');
    if (raw.length < 2) return null;
    // A gap is not a road. Do not draw a synthetic segment between provider steps.
    if (points.length && !same(points.at(-1), point(raw[0]))) {
      if (!allowMultipart) return null;
      // A one-point segment is a degenerate provider step, not a part that
      // may be dropped while the rest still claims the full duration.
      if (points.length === 1) return null;
      parts.push(points);
      points = [];
    }
    for (const chunk of raw) {
      const next = point(chunk);
      if (!next) return null;
      if (!same(points.at(-1), next)) {
        points.push(next);
        if (++count > MAX_POINTS) return null;
      }
    }
  }
  if (points.length === 1) return null;
  if (points.length >= 2) parts.push(points);
  return !parts.length ? null : parts.length === 1 ? { geometry: parts[0] } : { geometryParts: parts };
}

async function limitedJson(response) {
  if (!response.body) return null;
  const reader = response.body.getReader();
  let ended = false, size = 0;
  const chunks = [];
  try {
    if (!response.ok || Number(response.headers.get('content-length')) > MAX_PROVIDER_BYTES) return null;
    for (;;) {
      const { done, value } = await reader.read();
      if (done) { ended = true; break; }
      size += value.byteLength;
      if (size > MAX_PROVIDER_BYTES) return null;
      chunks.push(value);
    }
    return JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(Buffer.concat(chunks, size)));
  } finally {
    if (!ended) void reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}

const coordinates = ({ longitude, latitude }) => longitude.toFixed(6) + ',' + latitude.toFixed(6);

/** Returns no adapter when deployment has not supplied a Web Service key. */
export function createAmapRoadLookup({ apiKey, fetchImpl = globalThis.fetch } = {}) {
  if (typeof apiKey !== 'string' || !apiKey.trim()) return undefined;
  const lookup = async (binding, { signal, allowMultipart = false, fits } = {}) => {
    const mode = MODES.get(binding.mode);
    if (!mode || binding.coordinateSystem !== 'GCJ-02' || signal?.aborted) return null;
    const origin = coordinates(binding.from), destination = coordinates(binding.to);
    const url = new URL('https://restapi.amap.com/v5/direction/' + mode);
    url.search = new URLSearchParams({
      key: apiKey.trim(), origin, destination, show_fields: 'cost,polyline',
    });
    try {
      const result = await limitedJson(await fetchImpl(url, { redirect: 'error', signal }));
      const route = result?.route;
      if (result?.status !== '1' || !Array.isArray(route?.paths)
          || typeof route.origin !== 'string' || !same(point(route.origin), point(origin))
          || typeof route.destination !== 'string' || !same(point(route.destination), point(destination))) return null;
      // One response may carry several candidates for the same leg
      // (#355): an undrawable first candidate must not discard a usable
      // later one. Each candidate is judged whole -- its own geometry
      // with its own duration, never spliced across candidates.
      for (const path of route.paths) {
        // AMap driving marks paths that still include a restriction with "1".
        // Do not present those roads as ready; an omitted flag keeps legacy behavior.
        if (mode === 'driving' && path?.restriction === '1') continue;
        const duration = path?.cost?.duration;
        const line = geometry(path?.steps, allowMultipart);
        if (!line || typeof duration !== 'string' || !/^\d{1,10}$/.test(duration)
            || Number(duration) <= 0) continue;
        // Endpoint fields in the response are not geometry: a short
        // polyline near one end is not this leg's road (#562). Judge
        // each candidate whole and fall through to a complete one in
        // the same response; never splice or draw a synthetic link.
        if (!reachesEndpoints(line, binding.from, binding.to)) continue;
        // Binding comes from the current validated task/request, never from response fields.
        const candidate = { ...binding, ...line, durationSeconds: Number(duration) };
        // A candidate the caller's wire budget cannot carry whole (#546)
        // must not discard a later candidate from this same response
        // that fits; never truncate geometry to make it fit.
        if (fits !== undefined) {
          let accepted = false;
          try { accepted = fits(candidate) === true; } catch { accepted = false; }
          if (!accepted) continue;
        }
        return candidate;
      }
      return null;
    } catch {
      // Provider errors and URLs may contain the key. No raw details go to the client.
      return null;
    }
  };
  // Static capabilities let the bridge skip work without calling the adapter.
  lookup.supportedModes = Object.freeze([...MODES.keys()]);
  return lookup;
}
