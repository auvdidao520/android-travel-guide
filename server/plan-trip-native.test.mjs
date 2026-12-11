import assert from 'node:assert/strict';
import test from 'node:test';
import { observeTripMilestones, TRIP_PROGRESS_ACTION } from './plan-trip-native.mjs';

const revision = '123e4567-e89b-42d3-a456-426614174000';

function host({ status = 'failed', turns = 2, eventOverrides = {}, taskOverrides = {} } = {}) {
  const sent = [];
  const task = {
    round: 1, origin_instance: 'travel-planner', origin_source: 'travel-planner',
    origin_seq: 7, origin_event: 'message:abc', origin_message: 'abc',
    origin_chat: 'trip:abc', status, turns, ...taskOverrides,
  };
  const event = {
    status: 'DONE', filterReason: null, source: 'travel-planner', kind: 'message.created',
    connectorInstance: 'travel-planner', eventId: 'message:abc', messageId: 'abc',
    chatId: 'trip:abc', data: { travel_plan_v1: { request: {}, revision } }, ...eventOverrides,
  };
  const observe = observeTripMilestones({
    tasks: { stopped: false, get: (id) => (id === 't1' ? task : null) },
    store: { inboundBySeq: (seq) => (seq === 7 ? event : null) },
    send: async (action, input) => { sent.push([action, input]); },
  });
  return { observe, sent };
}

test('a final native failure is forwarded bound to the original message and revision, without error details', async () => {
  const { observe, sent } = host();
  const ok = await observe('task.reported', {
    summary: 't1 failed', inboundSeq: 7,
    metadata: { task: 't1', state: 'failed', structured: false },
  });
  assert.equal(ok, true);
  assert.deepEqual(sent, [[TRIP_PROGRESS_ACTION, {
    message_id: 'abc', revision, task_id: 't1', state: 'failed',
  }]]);
});

test('a turn failure that will retry or move runtime never ends the receipt early', async () => {
  for (const status of ['queued', 'running']) {
    const { observe, sent } = host({ status });
    assert.equal(await observe('task.reported', {
      metadata: { task: 't1', state: 'failed', structured: false },
    }), false, status);
    assert.deepEqual(sent, []);
  }
  // turn_completed fires before the retry decision, so it is not a final signal.
  const { observe, sent } = host({ status: 'running' });
  assert.equal(await observe('task.turn_completed', {
    status: 'failed', metadata: { task: 't1' },
  }), false);
  assert.deepEqual(sent, []);
});

test('non-failure reports and unbound origins are not forwarded', async () => {
  for (const [state, status] of [['done', 'done'], ['blocked', 'blocked'], ['needs_user', 'waiting']]) {
    const { observe, sent } = host({ status });
    assert.equal(await observe('task.reported', {
      metadata: { task: 't1', state, structured: true },
    }), false, state);
    assert.deepEqual(sent, []);
  }
  const wrongMessage = host({ eventOverrides: { messageId: 'someone-else' } });
  assert.equal(await wrongMessage.observe('task.reported', {
    metadata: { task: 't1', state: 'failed', structured: false },
  }), false);
  assert.deepEqual(wrongMessage.sent, []);
  const laterRound = host({ taskOverrides: { round: 2 } });
  assert.equal(await laterRound.observe('task.reported', {
    metadata: { task: 't1', state: 'failed', structured: false },
  }), false);
  assert.deepEqual(laterRound.sent, []);
});

test('created and started milestones keep their existing binding checks', async () => {
  const created = host({ status: 'queued', turns: 0 });
  assert.equal(await created.observe('task.created', {
    inboundSeq: 7, metadata: { task: 't1' },
  }), true);
  assert.equal(created.sent[0][1].state, 'created');
  const started = host({ status: 'running', turns: 1 });
  assert.equal(await started.observe('task.turn_started', {
    metadata: { task: 't1', turn: 1 },
  }), true);
  assert.equal(started.sent[0][1].state, 'started');
});

test('a stopped native task is forwarded bound to the original message and revision', async () => {
  // Stopped after starting, and stopped while still queued: both end the receipt.
  for (const turns of [1, 0]) {
    const { observe, sent } = host({ status: 'stopped', turns });
    const ok = await observe('task.ended', {
      summary: 't1 stopped', metadata: { task: 't1', status: 'stopped' },
    });
    assert.equal(ok, true, 'turns=' + turns);
    assert.deepEqual(sent, [[TRIP_PROGRESS_ACTION, {
      message_id: 'abc', revision, task_id: 't1', state: 'stopped',
    }]]);
  }
});

test('only a task row that actually ended stopped is forwarded as stopped', async () => {
  // Other endings, and a stopped notice for a task that is still queued or
  // running (for example a transient retry), must never end the receipt.
  for (const [eventStatus, status] of [['done', 'done'], ['failed', 'failed'],
    ['stopped', 'running'], ['stopped', 'queued']]) {
    const { observe, sent } = host({ status });
    assert.equal(await observe('task.ended', {
      metadata: { task: 't1', status: eventStatus },
    }), false, eventStatus + '/' + status);
    assert.deepEqual(sent, []);
  }
  const wrongMessage = host({ status: 'stopped', eventOverrides: { messageId: 'someone-else' } });
  assert.equal(await wrongMessage.observe('task.ended', {
    metadata: { task: 't1', status: 'stopped' },
  }), false);
  assert.deepEqual(wrongMessage.sent, []);
  const laterRound = host({ status: 'stopped', taskOverrides: { round: 2 } });
  assert.equal(await laterRound.observe('task.ended', {
    metadata: { task: 't1', status: 'stopped' },
  }), false);
  assert.deepEqual(laterRound.sent, []);
});
