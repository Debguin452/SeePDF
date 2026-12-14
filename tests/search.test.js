import { test } from 'node:test';
import assert from 'node:assert/strict';
import { searchPages, nextMatch, prevMatch } from '../js/search.js';

// pageTexts: array where index 0 = page 1's extracted text, etc.
const pageTexts = [
  'The quick brown fox',
  'jumps over the Lazy dog',
  'No matches on this page',
  'Another fox sighting here',
];

test('searchPages finds matches across multiple pages, case-insensitive', () => {
  const results = searchPages(pageTexts, 'fox');
  assert.equal(results.length, 2);
  assert.equal(results[0].page, 1);
  assert.equal(results[1].page, 4);
});

test('searchPages matches regardless of case', () => {
  const results = searchPages(pageTexts, 'LAZY');
  assert.equal(results.length, 1);
  assert.equal(results[0].page, 2);
});

test('searchPages returns empty array for no matches', () => {
  assert.deepEqual(searchPages(pageTexts, 'zzzznotfound'), []);
});

test('searchPages returns empty array for empty query', () => {
  assert.deepEqual(searchPages(pageTexts, ''), []);
  assert.deepEqual(searchPages(pageTexts, '   '), []);
});

test('searchPages finds multiple matches on the same page', () => {
  const results = searchPages(['fox fox fox'], 'fox');
  assert.equal(results.length, 3);
  assert.equal(results.every((r) => r.page === 1), true);
});

test('nextMatch cycles forward and wraps to the first match', () => {
  const results = searchPages(pageTexts, 'fox');
  assert.equal(nextMatch(results, 0), 1);
  assert.equal(nextMatch(results, 1), 0); // wraps
});

test('prevMatch cycles backward and wraps to the last match', () => {
  const results = searchPages(pageTexts, 'fox');
  assert.equal(prevMatch(results, 1), 0);
  assert.equal(prevMatch(results, 0), 1); // wraps
});

test('nextMatch/prevMatch on empty results return -1', () => {
  assert.equal(nextMatch([], 0), -1);
  assert.equal(prevMatch([], 0), -1);
});
