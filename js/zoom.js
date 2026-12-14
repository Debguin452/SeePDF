export const MIN_SCALE = 0.25;
export const MAX_SCALE = 8;
export const PAD = 8;
export const GAP = 10;
export const TOP = 60;
export const BOTTOM = 76;

export const clampScale = (s, min = MIN_SCALE, max = MAX_SCALE) => Math.min(max, Math.max(min, s));

export function computeLayout(sizes, scale, viewWidth) {
  const widest = sizes.reduce((m, s) => Math.max(m, s.width), 0) * scale;
  const width = Math.max(viewWidth, widest + PAD * 2);
  let y = TOP;
  const boxes = sizes.map((s) => {
    const w = s.width * scale;
    const h = s.height * scale;
    const box = { x: (width - w) / 2, y, w, h };
    y += h + GAP;
    return box;
  });
  return { width, height: y - GAP + BOTTOM, boxes };
}

export function pageAt(boxes, y) {
  let lo = 0;
  let hi = boxes.length - 1;
  while (lo < hi) {
    const mid = (lo + hi + 1) >> 1;
    if (boxes[mid].y <= y) lo = mid;
    else hi = mid - 1;
  }
  return lo;
}

export function anchorAt({ boxes }, x, y) {
  const i = pageAt(boxes, y);
  const b = boxes[i];
  return { i, fx: (x - b.x) / b.w, fy: (y - b.y) / b.h };
}

export function scrollFor({ boxes }, { i, fx, fy }, viewX, viewY) {
  const b = boxes[i];
  return { left: b.x + fx * b.w - viewX, top: b.y + fy * b.h - viewY };
}
