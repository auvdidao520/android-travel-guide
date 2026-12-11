import { fields } from './contract.mjs';

export const TRIP_PROGRESS_ACTION = 'travel.task_progress';
export const TRIP_PROGRESS_HEADER = 'x-travel-native-task';
const tripSource = 'travel-planner';
const taskIdPattern = /^t[0-9]{1,6}$/;
const revisionPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

export function nativeTravelId(id) {
  return typeof id === 'string' && taskIdPattern.test(id);
}

// Only the native TaskManager row and persisted Connector envelope can bind the trip.
export function nativeTravelOrigin(task, store, instance) {
  if (task?.round !== 1 || task.origin_instance !== instance || task.origin_source !== tripSource) return null;
  const event = store.inboundBySeq(task.origin_seq);
  if (event?.status !== 'DONE' || event.filterReason || event.source !== tripSource
      || event.kind !== 'message.created' || event.connectorInstance !== instance
      || event.eventId !== task.origin_event || event.messageId !== task.origin_message
      || event.chatId !== task.origin_chat) return null;
  const data = event.data?.travel_plan_v1;
  return fields(data, ['request', 'revision']) && typeof data.revision === 'string' && revisionPattern.test(data.revision)
    ? { request: data.request, revision: data.revision, messageId: event.messageId } : null;
}

/**
 * In-process observer for the native TaskManager recordActivity hook. Install
 * only in the trusted host and use its Connector transport to send the notice.
 * Never expose this callback as a model tool or HTTP operation.
 *
 * Final failure is observed on task.reported with state 'failed', verified
 * against the task row already being 'failed'. task.turn_completed fires
 * before TaskManager decides on a transient retry or a runtime move, so it
 * must never end a receipt; a failed report is only relayed once the task
 * has actually ended as failed, with no draft or final reply on its way.
 * An owner stop is observed on task.ended with status 'stopped', likewise
 * verified against the task row already being 'stopped', whether or not a
 * turn ever started. Other endings and stops of other tasks relay nothing.
 * The notice carries no Worker error detail or stop reason.
 */
export function observeTripMilestones({ tasks, store, send, instance = tripSource }) {
  return async (kind, info) => {
    const state = kind === 'task.created' ? 'created'
      : kind === 'task.turn_started' ? 'started'
      : kind === 'task.reported' && info?.metadata?.state === 'failed' ? 'failed'
      : kind === 'task.ended' && info?.metadata?.status === 'stopped' ? 'stopped' : null;
    const id = info?.metadata?.task;
    if (!state || !nativeTravelId(id)) return false;
    try {
      if (tasks.stopped) return false;
      const task = tasks.get(id);
      if (!task || (state === 'created'
        ? task.status !== 'queued' || task.origin_seq !== info.inboundSeq
        : state === 'started'
          ? task.status !== 'running' || task.turns !== info.metadata.turn
          : task.status !== state)) return false;
      const origin = nativeTravelOrigin(task, store, instance);
      if (!origin) return false;
      await send(TRIP_PROGRESS_ACTION, { message_id: origin.messageId, revision: origin.revision, task_id: id, state });
      return true;
    } catch {
      // An unavailable progress notice must not affect the actual task or draft.
      return false;
    }
  };
}

function boundTripNotice(slot, input) {
  if (!fields(input, ['message_id', 'revision', 'task_id', 'state']) || !slot?.revision
      || input.message_id !== slot.id || input.revision !== slot.revision || !nativeTravelId(input.task_id)) {
    throw new Error('unknown_trip_milestone');
  }
  const previous = slot.receipt?.nativeMilestone;
  if (previous && previous.id !== input.task_id) throw new Error('unknown_trip_milestone');
}

/** Store only the highest observed milestone on the same native task/receipt. */
export function recordTripMilestone(slot, input) {
  if (!slot?.receipt || !['created', 'started'].includes(input?.state)) {
    throw new Error('unknown_trip_milestone');
  }
  boundTripNotice(slot, input);
  const previous = slot.receipt.nativeMilestone;
  if (previous?.state === 'started' || previous?.state === input.state) return { updated: false };
  slot.receipt.nativeMilestone = { id: input.task_id, state: input.state };
  return { updated: true };
}

/**
 * Validate a trusted host's terminal notice (final failure or owner stop)
 * for the pending draft slot. The caller settles only this slot; nothing
 * here reads Worker error detail or the stop reason.
 */
function recordTripTerminal(slot, input, state) {
  if (input?.state !== state) throw new Error('unknown_trip_milestone');
  boundTripNotice(slot, input);
  return { [state]: true };
}

export function recordTripFailure(slot, input) {
  return recordTripTerminal(slot, input, 'failed');
}

export function recordTripStopped(slot, input) {
  return recordTripTerminal(slot, input, 'stopped');
}
