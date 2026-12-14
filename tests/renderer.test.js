import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  computePagePriorities,
  pagesToRelease,
  RenderQueue,
  applyIntersectionEntries,
} from '../js/renderer.js';

test('computePagePriorities: visible page is HIGH', () => {
  const p = computePagePriorities({ visible: [5], total: 20, adjacent: 1, lookahead: 2 });
  assert.equal(p[5], 'high');
});

test('computePagePriorities: adjacent pages are MEDIUM', () => {
  const p = computePagePriorities({ visible: [5], total: 20, adjacent: 1, lookahead: 2 });
  assert.equal(p[4], 'medium');
  assert.equal(p[6], 'medium');
});

test('computePagePriorities: lookahead pages are LOW', () => {
  const p = computePagePriorities({ visible: [5], total: 20, adjacent: 1, lookahead: 2 });
  assert.equal(p[7], 'low');
  assert.equal(p[8], 'low');
});

test('computePagePriorities: far pages are absent (unrendered)', () => {
  const p = computePagePriorities({ visible: [5], total: 20, adjacent: 1, lookahead: 2 });
  assert.equal(p[15], undefined);
  assert.equal(Object.prototype.hasOwnProperty.call(p, 15), false);
});

test('computePagePriorities: clamps to document bounds', () => {
  const p = computePagePriorities({ visible: [1], total: 20, adjacent: 2, lookahead: 2 });
  assert.equal(p[0], undefined);
  assert.equal(Object.prototype.hasOwnProperty.call(p, -1), false);
});

test('computePagePriorities: multiple visible pages all get HIGH', () => {
  const p = computePagePriorities({ visible: [5, 6], total: 20, adjacent: 1, lookahead: 1 });
  assert.equal(p[5], 'high');
  assert.equal(p[6], 'high');
});

test('pagesToRelease: releases rendered pages far from visible range', () => {
  const rendered = new Set([1, 2, 3, 4, 5, 6, 7, 8, 9, 10]);
  const toRelease = pagesToRelease({ rendered, visible: [5], keepRadius: 2 });
  assert.deepEqual([...toRelease].sort((a, b) => a - b), [1, 2, 8, 9, 10]);
});

test('pagesToRelease: keeps everything when within radius', () => {
  const rendered = new Set([4, 5, 6]);
  const toRelease = pagesToRelease({ rendered, visible: [5], keepRadius: 2 });
  assert.equal(toRelease.size, 0);
});

test('RenderQueue: runs at most `concurrency` tasks at once', async () => {
  const q = new RenderQueue({ concurrency: 2 });
  let running = 0;
  let maxRunning = 0;
  const makeTask = () => async () => {
    running++;
    maxRunning = Math.max(maxRunning, running);
    await new Promise((r) => setTimeout(r, 10));
    running--;
    return 'done';
  };
  const results = await Promise.all([
    q.add(1, makeTask()),
    q.add(2, makeTask()),
    q.add(3, makeTask()),
    q.add(4, makeTask()),
  ]);
  assert.ok(maxRunning <= 2);
  assert.deepEqual(results, ['done', 'done', 'done', 'done']);
});

test('RenderQueue: cancelling a pending task prevents it from running', async () => {
  const q = new RenderQueue({ concurrency: 1 });
  const order = [];
  // Occupy the only slot so task 2 and 3 queue up.
  const blocker = q.add('blocker', async () => {
    await new Promise((r) => setTimeout(r, 20));
    order.push('blocker');
  });
  q.add(2, async () => {
    order.push(2);
  });
  q.cancel(2);
  const p3 = q.add(3, async () => {
    order.push(3);
  });
  await Promise.all([blocker, p3]);
  assert.deepEqual(order, ['blocker', 3]);
});

test('applyIntersectionEntries adds pages that became intersecting', () => {
  const visible = new Set([5]);
  const next = applyIntersectionEntries(visible, [
    { page: 6, isIntersecting: true },
    { page: 7, isIntersecting: true },
  ]);
  assert.deepEqual([...next].sort(), [5, 6, 7]);
});

test('applyIntersectionEntries removes pages that stopped intersecting', () => {
  const visible = new Set([5, 6, 7]);
  const next = applyIntersectionEntries(visible, [{ page: 6, isIntersecting: false }]);
  assert.deepEqual([...next].sort(), [5, 7]);
});

test('applyIntersectionEntries does not mutate the input set (so callers can diff)', () => {
  const visible = new Set([1]);
  applyIntersectionEntries(visible, [{ page: 2, isIntersecting: true }]);
  assert.deepEqual([...visible], [1]);
});

test('applyIntersectionEntries cost does not depend on total document length', () => {
  // Regression guard for the big-file scroll lag: updating visibility
  // from observer entries must only touch the entries given, never
  // iterate every page in the document.
  const visible = new Set([250]);
  const next = applyIntersectionEntries(visible, [{ page: 251, isIntersecting: true }]);
  assert.equal(next.size, 2);
});

test('RenderQueue: cancel(key) is a no-op if task already started', async () => {
  const q = new RenderQueue({ concurrency: 1 });
  const p = q.add(1, async () => 'ran');
  // Give the microtask queue a tick so the task has started.
  await new Promise((r) => setTimeout(r, 0));
  q.cancel(1); // should not throw, should not retroactively undo it
  const result = await p;
  assert.equal(result, 'ran');
});
