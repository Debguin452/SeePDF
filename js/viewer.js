import { computeLayout, anchorAt, scrollFor, pageAt, clampScale, MIN_SCALE, PAD, TOP } from './zoom.js';

const MAX_PIXELS = 4e6;

export class PdfView {
  constructor(scroll, pages, { onPage, onTap }) {
    Object.assign(this, { scroll, pages, onPage, onTap, doc: null, mode: 'fit-width', scale: 1 });
    this.sizer = document.createElement('div');
    this.sizer.className = 'pdf-sizer';
    scroll.append(this.sizer);
    this.sizer.append(pages);
    this.done = new Map();
    this.busy = new Map();
    scroll.addEventListener('scroll', () => this.schedule(), { passive: true });
    new ResizeObserver(() => this.resize()).observe(scroll);
    this.bindGestures();
  }

  async load(doc, startPage) {
    this.destroy();
    this.doc = doc;
    const first = (await doc.getPage(1)).getViewport({ scale: 1 });
    if (this.doc !== doc) return;
    this.sizes = Array(doc.numPages).fill({ width: first.width, height: first.height, unit: 1 });
    this.shells = this.sizes.map(() => Object.assign(document.createElement('div'), { className: 'pdf-page' }));
    this.pages.replaceChildren(...this.shells);
    this.viewWidth = this.scroll.clientWidth;
    this.scale = this.fitScale();
    this.layout();
    this.goTo(startPage);
    this.loadSizes(doc);
  }

  async loadSizes(doc) {
    const sizes = [...this.sizes];
    let changed = false;
    for (let i = 1; i < doc.numPages; i++) {
      const page = await doc.getPage(i + 1).catch(() => null);
      if (this.doc !== doc) return;
      if (!page) continue;
      const view = page.getViewport({ scale: 1 });
      const unit = sizes[0].width / view.width;
      const height = view.height * unit;
      changed ||= unit !== 1 || height !== sizes[i].height;
      sizes[i] = { width: sizes[0].width, height, unit };
    }
    if (!changed) return;
    const wasFit = this.isFit();
    this.sizes = sizes;
    this.setScale(wasFit ? this.fitScale() : this.scale);
  }

  destroy() {
    for (const { task } of this.busy.values()) task?.cancel();
    this.busy.clear();
    this.done.clear();
    this.pages.replaceChildren();
    this.sizer.style.cssText = '';
    this.gesture = null;
    this.pages.style.transform = '';
    this.doc = null;
  }

  fitScale() {
    if (this.mode === 'actual') return 96 / 72;
    const { width } = this.sizes[0];
    const fit = (Math.min(this.scroll.clientWidth, 1000) - PAD * 2) / width;
    if (this.mode !== 'fit-page') return fit;
    return Math.min(fit, (this.scroll.clientHeight - TOP * 2) / this.sizes[0].height);
  }

  isFit() {
    return Math.abs(this.scale - this.fitScale()) < 0.001;
  }

  clamp(scale) {
    return clampScale(scale, Math.min(MIN_SCALE, this.fitScale()));
  }

  layout() {
    this.box = computeLayout(this.sizes, this.scale, this.scroll.clientWidth);
    this.sizer.style.width = `${this.box.width}px`;
    this.sizer.style.height = `${this.box.height}px`;
    this.box.boxes.forEach((b, i) => {
      this.shells[i].style.cssText = `left:${b.x}px;top:${b.y}px;width:${b.w}px;height:${b.h}px`;
    });
    this.schedule();
  }

  setScale(scale, x = this.scroll.clientWidth / 2, y = this.scroll.clientHeight / 2, anchor) {
    if (!this.doc || !this.box) return;
    anchor ??= anchorAt(this.box, this.scroll.scrollLeft + x, this.scroll.scrollTop + y);
    this.scale = this.clamp(scale);
    this.layout();
    this.scroll.scrollTo(scrollFor(this.box, anchor, x, y));
  }

  zoomBy(factor) {
    this.setScale(this.scale * factor);
  }

  setMode(mode) {
    this.mode = mode;
    if (this.doc) this.setScale(this.fitScale());
  }

  resize() {
    const width = this.scroll.clientWidth;
    if (!this.doc || !this.box || !width || width === this.viewWidth) return;
    const current = this.scale;
    this.scale = this.scale * (this.viewWidth - PAD * 2) / (width - PAD * 2);
    const wasFit = this.viewWidth <= 1000 && this.isFit();
    this.scale = current;
    this.viewWidth = width;
    this.setScale(wasFit ? this.fitScale() : current);
  }

  goTo(page, behavior = 'auto') {
    const b = this.box?.boxes[page - 1];
    if (b) this.scroll.scrollTo({ top: b.y - TOP, behavior });
    this.schedule();
  }

  schedule() {
    this.frame ||= requestAnimationFrame(() => {
      this.frame = 0;
      if (this.doc && this.box && !this.gesture) this.update();
    });
  }

  update() {
    const { scrollTop: top, scrollLeft: left, clientHeight: h, clientWidth: w } = this.scroll;
    const { boxes } = this.box;
    const first = pageAt(boxes, top);
    const last = pageAt(boxes, top + h);
    this.onPage(pageAt(boxes, top + h / 3) + 1);

    const dpr = window.devicePixelRatio || 1;
    const order = [];
    for (let i = first; i <= last; i++) order.push(i);
    if (last + 1 < boxes.length) order.push(last + 1);
    if (first > 0) order.push(first - 1);

    const jobs = new Map();
    for (const i of order) {
      const b = boxes[i];
      const ratio = Math.min(dpr, Math.sqrt(MAX_PIXELS / (b.w * b.h)));
      jobs.set(`${i}b`, { i, ratio, key: `${this.scale}`, x: 0, y: 0, w: b.w, h: b.h });
      if (ratio >= dpr || i < first || i > last) continue;
      const x = Math.max(0, left - b.x);
      const y = Math.max(0, top - b.y);
      const rw = Math.min(b.w, left + w - b.x) - x;
      const rh = Math.min(b.h, top + h - b.y) - y;
      if (rw > 0 && rh > 0) {
        jobs.set(`${i}d`, { i, ratio: dpr, key: [this.scale, x, y, rw, rh].join(), x, y, w: rw, h: rh });
      }
    }

    for (const [id, entry] of this.busy) {
      if (jobs.get(id)?.key !== entry.key) {
        entry.task?.cancel();
        this.busy.delete(id);
      }
    }
    for (const [id, { canvas }] of this.done) {
      if (!jobs.has(id)) {
        canvas.width = 0;
        canvas.remove();
        this.done.delete(id);
      }
    }
    for (const [id, job] of jobs) {
      if (this.busy.size >= 2) break;
      if (!this.busy.has(id) && this.done.get(id)?.key !== job.key) this.render(id, job);
    }
  }

  async render(id, { i, ratio, key, x, y, w, h }) {
    const entry = { key, task: null };
    this.busy.set(id, entry);
    const scale = this.scale * this.sizes[i].unit;
    const box = this.box.boxes[i];
    try {
      const page = await this.doc.getPage(i + 1);
      if (this.busy.get(id) !== entry) return;
      const canvas = document.createElement('canvas');
      canvas.width = Math.ceil(w * ratio);
      canvas.height = Math.ceil(h * ratio);
      canvas.style.cssText = `left:${(x / box.w) * 100}%;top:${(y / box.h) * 100}%;width:${(w / box.w) * 100}%;height:${(h / box.h) * 100}%;z-index:${id.endsWith('d') ? 1 : 0}`;
      entry.task = page.render({
        canvasContext: canvas.getContext('2d', { alpha: false }),
        viewport: page.getViewport({ scale: scale * ratio }),
        transform: [1, 0, 0, 1, -x * ratio, -y * ratio],
      });
      await entry.task.promise;
      if (this.busy.get(id) !== entry) return;
      this.done.get(id)?.canvas.remove();
      this.done.set(id, { key, canvas });
      this.shells[i].append(canvas);
    } catch (err) {
      if (err?.name !== 'RenderingCancelledException') {
        console.error(err);
        this.done.set(id, { key, canvas: document.createElement('canvas') });
      }
    } finally {
      if (this.busy.get(id) === entry) this.busy.delete(id);
      this.schedule();
    }
  }

  begin(point) {
    if (!this.doc || !this.box) return;
    const x = this.scroll.scrollLeft + point.x;
    const y = this.scroll.scrollTop + point.y;
    this.gesture = { x, y, point, k: 1, anchor: anchorAt(this.box, x, y) };
  }

  move(k, point) {
    const g = this.gesture;
    if (!g) return;
    g.k = this.clamp(this.scale * k) / this.scale;
    g.point = point;
    const tx = point.x + this.scroll.scrollLeft - g.x * g.k;
    const ty = point.y + this.scroll.scrollTop - g.y * g.k;
    this.pages.style.transform = `translate(${tx}px, ${ty}px) scale(${g.k})`;
  }

  end() {
    const g = this.gesture;
    if (!g) return;
    this.gesture = null;
    this.pages.style.transform = '';
    this.setScale(this.scale * g.k, g.point.x, g.point.y, g.anchor);
  }

  bindGestures() {
    const el = this.scroll;
    const local = (x, y) => {
      const r = el.getBoundingClientRect();
      return { x: x - r.left, y: y - r.top };
    };
    const pinch = ([a, b]) => ({
      d: Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY),
      p: local((a.clientX + b.clientX) / 2, (a.clientY + b.clientY) / 2),
    });
    let start = 0;
    let wheelTimer = 0;
    let lastTap = null;
    let tapTimer = 0;
    let touch = false;

    el.addEventListener('touchstart', (e) => {
      if (e.touches.length !== 2) return;
      e.preventDefault();
      const { d, p } = pinch(e.touches);
      start = d;
      this.begin(p);
    }, { passive: false });
    el.addEventListener('touchmove', (e) => {
      if (e.touches.length !== 2 || !start) return;
      e.preventDefault();
      const { d, p } = pinch(e.touches);
      this.move(d / start, p);
    }, { passive: false });
    const finish = (e) => {
      if (!start || e.touches.length >= 2) return;
      start = 0;
      this.end();
    };
    el.addEventListener('touchend', finish);
    el.addEventListener('touchcancel', finish);

    el.addEventListener('wheel', (e) => {
      if (!e.ctrlKey && !e.metaKey) return;
      e.preventDefault();
      const point = local(e.clientX, e.clientY);
      if (!this.gesture) this.begin(point);
      if (!this.gesture) return;
      const delta = Math.max(-50, Math.min(50, e.deltaY * (e.deltaMode ? 16 : 1)));
      this.move(this.gesture.k * Math.exp(-delta / 200), point);
      clearTimeout(wheelTimer);
      wheelTimer = setTimeout(() => this.end(), 120);
    }, { passive: false });

    el.addEventListener('pointerdown', (e) => (touch = e.pointerType !== 'mouse'));
    el.addEventListener('click', (e) => {
      if (!touch) return;
      const p = local(e.clientX, e.clientY);
      clearTimeout(tapTimer);
      if (lastTap && e.timeStamp - lastTap.t < 300 && Math.hypot(p.x - lastTap.x, p.y - lastTap.y) < 40) {
        lastTap = null;
        this.setScale(this.isFit() ? this.scale * 2.5 : this.fitScale(), p.x, p.y);
        return;
      }
      lastTap = { ...p, t: e.timeStamp };
      tapTimer = setTimeout(() => this.onTap(), 300);
    });
  }
}
