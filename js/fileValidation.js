import { isValidPdfSignature } from './storage.js';

export class FileValidationError extends Error {
  constructor(reason) {
    const messages = {
      empty: 'The selected file is empty.',
      'not-a-pdf': 'That file is not a valid PDF.',
      'too-large': 'This PDF is too large to open.',
    };
    super(messages[reason] || 'Could not open this file.');
    this.reason = reason;
  }
}

/**
 * @param {{name:string, size:number}} fileMeta
 * @param {ArrayBuffer} arrayBuffer - first bytes are enough; caller may
 *   pass the whole buffer or just a small slice.
 * @param {{maxBytes?: number}} [opts]
 */
export function validatePdfFile(fileMeta, arrayBuffer, opts = {}) {
  const maxBytes = opts.maxBytes ?? 500 * 1024 * 1024; // 500MB default ceiling
  if (!fileMeta || !fileMeta.size || fileMeta.size === 0) {
    return { valid: false, reason: 'empty' };
  }
  if (fileMeta.size > maxBytes) {
    return { valid: false, reason: 'too-large' };
  }
  if (!isValidPdfSignature(arrayBuffer)) {
    return { valid: false, reason: 'not-a-pdf' };
  }
  return { valid: true };
}
