import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const manifestPath = path.join(__dirname, '..', 'manifest.webmanifest');

function loadManifest() {
  return JSON.parse(readFileSync(manifestPath, 'utf8'));
}

test('manifest is valid JSON', () => {
  assert.doesNotThrow(() => loadManifest());
});

test('manifest has required installability fields', () => {
  const m = loadManifest();
  assert.equal(typeof m.name, 'string');
  assert.equal(typeof m.short_name, 'string');
  assert.equal(m.display, 'standalone');
  assert.equal(typeof m.start_url, 'string');
  assert.equal(typeof m.scope, 'string');
});

test('manifest theme and background colors are solid (no gradients possible in a hex value)', () => {
  const m = loadManifest();
  assert.match(m.theme_color, /^#[0-9a-fA-F]{6}$/);
  assert.match(m.background_color, /^#[0-9a-fA-F]{6}$/);
});

test('manifest theme color is the yellow accent', () => {
  const m = loadManifest();
  assert.equal(m.theme_color.toLowerCase(), '#facc15');
});

test('manifest declares at least a 192 and 512 icon', () => {
  const m = loadManifest();
  const sizes = m.icons.map((i) => i.sizes);
  assert.ok(sizes.includes('192x192'));
  assert.ok(sizes.includes('512x512'));
});

test('manifest declares a share_target for PDFs', () => {
  const m = loadManifest();
  assert.ok(m.share_target);
  assert.equal(m.share_target.action, '/share-target.html');
  const fileEntry = m.share_target.params.files[0];
  assert.ok(fileEntry.accept.includes('application/pdf'));
});

test('manifest prefers portrait orientation', () => {
  const m = loadManifest();
  assert.equal(m.orientation, 'portrait-primary');
});
