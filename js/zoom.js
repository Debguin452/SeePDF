// Pure zoom math. Kept separate from app.js so the clamping and
// preview-factor logic (the thing that makes pinch/double-tap feel
// instant instead of laggy) is unit-tested without a browser.

export const MIN_SCALE = 0.3;
export const MAX_SCALE = 4;

export function clampScale(scale, min = MIN_SCALE, max = MAX_SCALE) {
  return Math.min(max, Math.max(min, scale));
}

export function nextScale(current, delta, min = MIN_SCALE, max = MAX_SCALE) {
  return clampScale(current + delta, min, max);
}

export function pinchScale(gestureStartScale, factor, min = MIN_SCALE, max = MAX_SCALE) {
  return clampScale(gestureStartScale * factor, min, max);
}

/**
 * While the user is actively pinching/stepping zoom, we don't want to
 * re-render every PDF page on every frame (that's the actual canvas
 * work and it's what was making zoom feel laggy). Instead we scale the
 * already-rendered pages container with a cheap CSS transform for
 * instant feedback, then re-render once at rest. This is the ratio
 * that CSS transform should use: target scale vs. the scale pages are
 * actually rendered at right now.
 */
export function previewTransformFactor(targetScale, committedScale) {
  if (!committedScale) return 1;
  return targetScale / committedScale;
}
