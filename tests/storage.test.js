import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  buildRecentEntry,
  trimRecentList,
  RecentFilesStore,
  isValidPdfSignature,
} from '../js/storage.js';

test('buildRecentEntry builds a lightweight metadata record, not file contents', () => {
  const entry = buildRecentEntry({ name: 'invoice.pdf', size: 123456, lastPage: 3, totalPages: 10 });
  assert.equal(entry.name, 'invoice.pdf');
  assert.equal(entry.size, 123456);
  assert.equal(entry.lastPage, 3);
  assert.equal(entry.totalPages, 10);
  assert.equal(typeof entry.openedAt, 'number');
  assert.equal('data' in entry, false); // never store file bytes
  assert.equal('content' in entry, false);
});

test('trimRecentList keeps only the most recent N entries, newest first', () => {
  const list = [
    { name: 'a', openedAt: 1 },
    { name: 'b', openedAt: 3 },
    { name: 'c', openedAt: 2 },
  ];
  const trimmed = trimRecentList(list, 2);
  assert.deepEqual(trimmed.map((e) => e.name), ['b', 'c']);
});

test('trimRecentList is a no-op when under the limit', () => {
  const list = [{ name: 'a', openedAt: 1 }];
  assert.deepEqual(trimRecentList(list, 10), list);
});

test('isValidPdfSignature accepts the %PDF- magic header', () => {
  const bytes = new TextEncoder().encode('%PDF-1.7\n...rest of file');
  assert.equal(isValidPdfSignature(bytes.buffer), true);
});

test('isValidPdfSignature rejects non-PDF and empty files', () => {
  assert.equal(isValidPdfSignature(new TextEncoder().encode('not a pdf').buffer), false);
  assert.equal(isValidPdfSignature(new ArrayBuffer(0)), false);
  assert.equal(isValidPdfSignature(new TextEncoder().encode('%PD').buffer), false);
});

// RecentFilesStore wraps a storage backend (IndexedDB in the browser).
// We inject an in-memory fake here so the logic is testable in Node
// without a browser / fake-indexeddb dependency.
function makeFakeBackend() {
  let data = [];
  return {
    async getAll() {
      return data;
    },
    async putAll(next) {
      data = next;
    },
  };
}

test('RecentFilesStore.add inserts newest-first and persists via backend', async () => {
  const backend = makeFakeBackend();
  const store = new RecentFilesStore(backend, { limit: 5 });
  await store.add({ name: 'one.pdf', size: 10, lastPage: 1, totalPages: 1 });
  await store.add({ name: 'two.pdf', size: 20, lastPage: 1, totalPages: 1 });
  const all = await store.list();
  assert.equal(all.length, 2);
  assert.equal(all[0].name, 'two.pdf');
});

test('RecentFilesStore respects the configured limit', async () => {
  const backend = makeFakeBackend();
  const store = new RecentFilesStore(backend, { limit: 2 });
  await store.add({ name: 'one.pdf', size: 1, lastPage: 1, totalPages: 1 });
  await store.add({ name: 'two.pdf', size: 1, lastPage: 1, totalPages: 1 });
  await store.add({ name: 'three.pdf', size: 1, lastPage: 1, totalPages: 1 });
  const all = await store.list();
  assert.equal(all.length, 2);
  assert.deepEqual(all.map((e) => e.name), ['three.pdf', 'two.pdf']);
});

test('RecentFilesStore.updatePosition updates lastPage for a matching entry by name', async () => {
  const backend = makeFakeBackend();
  const store = new RecentFilesStore(backend, { limit: 5 });
  await store.add({ name: 'doc.pdf', size: 1, lastPage: 1, totalPages: 20 });
  await store.updatePosition('doc.pdf', 7);
  const all = await store.list();
  assert.equal(all[0].lastPage, 7);
});
