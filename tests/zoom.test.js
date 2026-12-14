import { test } from 'node:test';
import assert from 'node:assert/strict';
import { clampScale, computeLayout, anchorAt, scrollFor } from '../js/zoom.js';

const sizes = [{ width: 600, height: 800 }, { width: 800, height: 600 }, { width: 600, height: 800 }];

test('clampScale limits the range', () => {
  assert.equal(clampScale(0.1), 0.25);
  assert.equal(clampScale(20), 8);
});

test('the point under the fingers stays put at any zoom', () => {
  const before = computeLayout(sizes, 0.5, 400);
  const anchor = anchorAt(before, 200, before.boxes[1].y + 100);
  for (const scale of [0.3, 1, 3.7]) {
    const after = computeLayout(sizes, scale, 400);
    const scroll = scrollFor(after, anchor, 120, 300);
    const moved = anchorAt(after, scroll.left + 120, scroll.top + 300);
    assert.equal(moved.i, anchor.i);
    assert.ok(Math.abs(moved.fx - anchor.fx) < 1e-9);
    assert.ok(Math.abs(moved.fy - anchor.fy) < 1e-9);
  }
});
