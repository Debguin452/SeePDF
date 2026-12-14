import { test } from 'node:test';
import assert from 'node:assert/strict';
import { validatePdfFile, FileValidationError } from '../js/fileValidation.js';

function buf(str) {
  return new TextEncoder().encode(str).buffer;
}

test('validatePdfFile accepts a well-formed PDF header', () => {
  const result = validatePdfFile({ name: 'doc.pdf', size: 2048 }, buf('%PDF-1.4\nrest...'));
  assert.equal(result.valid, true);
});

test('validatePdfFile rejects a non-PDF file by content, regardless of extension', () => {
  const result = validatePdfFile({ name: 'fake.pdf', size: 100 }, buf('not actually a pdf'));
  assert.equal(result.valid, false);
  assert.equal(result.reason, 'not-a-pdf');
});

test('validatePdfFile rejects an empty file', () => {
  const result = validatePdfFile({ name: 'empty.pdf', size: 0 }, new ArrayBuffer(0));
  assert.equal(result.valid, false);
  assert.equal(result.reason, 'empty');
});

test('validatePdfFile rejects a file over the configured size ceiling', () => {
  const result = validatePdfFile(
    { name: 'huge.pdf', size: 600 * 1024 * 1024 },
    buf('%PDF-1.4'),
    { maxBytes: 500 * 1024 * 1024 }
  );
  assert.equal(result.valid, false);
  assert.equal(result.reason, 'too-large');
});

test('validatePdfFile accepts large-but-under-ceiling PDFs (no artificial small cap)', () => {
  const result = validatePdfFile(
    { name: 'big.pdf', size: 200 * 1024 * 1024 },
    buf('%PDF-1.7'),
    { maxBytes: 500 * 1024 * 1024 }
  );
  assert.equal(result.valid, true);
});

test('FileValidationError carries a human-readable message per reason', () => {
  const err = new FileValidationError('not-a-pdf');
  assert.match(err.message, /not a valid pdf/i);
  const err2 = new FileValidationError('empty');
  assert.match(err2.message, /empty/i);
  const err3 = new FileValidationError('too-large');
  assert.match(err3.message, /large/i);
});
