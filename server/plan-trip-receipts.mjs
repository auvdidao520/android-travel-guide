import { createHash } from 'node:crypto';
import { isDeepStrictEqual } from 'node:util';
import { RequestFault } from './contract.mjs';

const HEADER = /^Bearer ([A-Za-z0-9_-]{43})$/;
const MAX_RECEIPTS = 32;
const RETAIN_MS = 10 * 60_000;

export function receiptKey(authorization) {
  const secret = typeof authorization === 'string' && HEADER.exec(authorization)?.[1];
  if (!secret) return undefined;
  const bytes = Buffer.from(secret, 'base64url');
  if (bytes.length !== 32 || bytes.toString('base64url') !== secret) return undefined;
  // The capability is never stored verbatim or passed to OVSA/the model.
  return createHash('sha256').update(bytes).digest('hex');
}

export function createPlanTripReceipts({ now = () => performance.now() } = {}) {
  const records = new Map();
  function prune() {
    const time = now();
    for (const [key, row] of records) if (row.expiresAt <= time) records.delete(key);
  }

  return {
    find(key, request) {
      prune();
      const row = records.get(key);
      if (row && request && !isDeepStrictEqual(request, row.request)) {
        throw new RequestFault(409, 'trip_request_mismatch');
      }
      return row;
    },
    reserve(key, request, id) {
      // find() prunes before reservation in the same turn of the event loop.
      // Never evict a receipt early to accept additional requests.
      if (records.size >= MAX_RECEIPTS) throw new RequestFault(429, 'trip_receipts_full');
      const row = { id, request, expiresAt: Infinity, status: 202, body: { state: 'awaiting_reply' } };
      records.set(key, row);
      return row;
    },
    settle(row, status, body, delivered = status === 200) {
      // A cancelled receipt may still own the dispatch slot; its later reply
      // or deadline releases the slot but cannot change this terminal result.
      // Still record that the original reply was delivered, for idempotent retries.
      if (row.status !== 202) { row.delivered ||= delivered; return; }
      row.status = status;
      row.body = body;
      row.delivered = delivered;
      row.expiresAt = now() + RETAIN_MS;
      // After expiry the polling client must not assume the upstream task was cancelled.
    },
    delivered(id) {
      prune();
      return !!id && [...records.values()].some((row) => row.id === id && row.delivered === true);
    },
  };
}
