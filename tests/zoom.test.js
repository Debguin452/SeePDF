import { test } from 'node:test';
import assert from 'node:assert/strict';
import { clampScale, nextScale, pinchScale, previewTransformFactor } from '../js/zoom.js';

test('clampScale keeps scale within [min, max]', () => {
  assert.equal(clampScale(0.1), 0.3);
  assert.equal(clampScale(10), 4);
  assert.equal(clampScale(1.5), 1.5);
});

test('clampScale respects custom bounds', () => {
  assert.equal(clampScale(0.1, 0.5, 2), 0.5);
  assert.equal(clampScale(3, 0.5, 2), 2);
});

test('nextScale adds a delta and clamps', () => {
  assert.equal(nextScale(1, 0.25), 1.25);
  assert.equal(nextScale(0.3, -0.5), 0.3); // clamped at min
  assert.equal(nextScale(4, 0.5), 4); // clamped at max
});

test('pinchScale multiplies the gesture-start scale by the pinch factor and clamps', () => {
  assert.equal(pinchScale(1, 2), 2);
  assert.equal(pinchScale(1, 10), 4); // clamped
  assert.equal(pinchScale(1, 0.01), 0.3); // clamped
});

test('previewTransformFactor is the ratio of target to last-committed (rendered) scale', () => {
  assert.equal(previewTransformFactor(1.5, 1), 1.5);
  assert.equal(previewTransformFactor(1, 2), 0.5);
});

test('previewTransformFactor returns 1 when nothing has been committed yet', () => {
  assert.equal(previewTransformFactor(1.5, 0), 1);
  assert.equal(previewTransformFactor(1.5, null), 1);
  assert.equal(previewTransformFactor(1.5, undefined), 1);
});
