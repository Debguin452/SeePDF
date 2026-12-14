import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  clampPage,
  nextPage,
  prevPage,
  goToPage,
  isValidPageNumber,
} from '../js/navigation.js';

test('clampPage keeps page within [1, total]', () => {
  assert.equal(clampPage(0, 10), 1);
  assert.equal(clampPage(-5, 10), 1);
  assert.equal(clampPage(11, 10), 10);
  assert.equal(clampPage(5, 10), 5);
});

test('clampPage handles total of 1', () => {
  assert.equal(clampPage(5, 1), 1);
  assert.equal(clampPage(1, 1), 1);
});

test('nextPage advances by one, stops at last page', () => {
  assert.equal(nextPage(1, 10), 2);
  assert.equal(nextPage(10, 10), 10);
});

test('prevPage goes back by one, stops at first page', () => {
  assert.equal(prevPage(5, 10), 4);
  assert.equal(prevPage(1, 10), 1);
});

test('goToPage jumps to a valid page', () => {
  assert.equal(goToPage(3, 50), 3);
});

test('goToPage rejects invalid page numbers by clamping', () => {
  assert.equal(goToPage(999, 50), 50);
  assert.equal(goToPage(-3, 50), 1);
  assert.equal(goToPage(NaN, 50), 1);
});

test('isValidPageNumber validates range and type', () => {
  assert.equal(isValidPageNumber(1, 10), true);
  assert.equal(isValidPageNumber(10, 10), true);
  assert.equal(isValidPageNumber(0, 10), false);
  assert.equal(isValidPageNumber(11, 10), false);
  assert.equal(isValidPageNumber(1.5, 10), false);
  assert.equal(isValidPageNumber('3', 10), false);
  assert.equal(isValidPageNumber(NaN, 10), false);
});
