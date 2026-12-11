// The chart page rendered to pixels. Port of core/chart/ChartRaster.kt over RGBA pixels (a canvas's
// ImageData): ink colour, the bar over or under a number, and empty space for a correction.

export const Rule = Object.freeze({ NONE: "NONE", UNDER: "UNDER", OVER: "OVER", BOTH: "BOTH" });

const WHITE = 0xffffff;
const lum = (c) => (0.299 * ((c >> 16) & 0xff) + 0.587 * ((c >> 8) & 0xff) + 0.114 * (c & 0xff)) / 255;
export const isInk = (c) => lum(c) < 0.6;
export const isDark = (c) => lum(c) < 0.45;

export class ChartRaster {
  /** [rgba]: row-major, page top at row 0, [scale] pixels per PDF point. */
  constructor(widthPx, heightPx, scale, pageHeight, rgba) {
    Object.assign(this, { widthPx, heightPx, scale, pageHeight, rgba });
  }

  /** Colour (0xRRGGBB) at a point in PDF user space; white off the page. Transparent counts as white. */
  pixel(x, y) {
    const px = Math.trunc(x * this.scale);
    const py = Math.trunc((this.pageHeight - y) * this.scale);
    if (px < 0 || px >= this.widthPx || py < 0 || py >= this.heightPx || Number.isNaN(px) || Number.isNaN(py)) return WHITE;
    const i = (py * this.widthPx + px) * 4, d = this.rgba;
    const a = d[i + 3] / 255;
    const ch = (v) => Math.round(v * a + 255 * (1 - a));
    return (ch(d[i]) << 16) | (ch(d[i + 1]) << 8) | ch(d[i + 2]);
  }

  at(b, along, up) { return this.pixel(b.x + b.dirX * along - b.dirY * up, b.y + b.dirY * along + b.dirX * up); }

  inkFraction(b, step = 0.35) {
    let ink = 0, n = 0;
    for (let a = 0; a <= b.length; a += step) {
      for (let u = -b.descent; u <= b.ascent; u += step) { if (isInk(this.at(b, a, u))) ink++; n++; }
    }
    return n === 0 ? 0 : ink / n;
  }

  isBlackInk(b) {
    let r = 0, g = 0, bl = 0, n = 0;
    const step = 1 / this.scale;
    for (let a = 0; a <= b.length; a += step) {
      for (let u = 0; u <= b.ascent; u += step) {
        const c = this.at(b, a, u);
        if (isInk(c)) { r += (c >> 16) & 0xff; g += (c >> 8) & 0xff; bl += c & 0xff; n++; }
      }
    }
    if (n === 0) return true;
    const rr = Math.trunc(r / n), gg = Math.trunc(g / n), bb = Math.trunc(bl / n);
    return Math.max(rr, gg, bb) - Math.min(rr, gg, bb) < 45;
  }

  rule(b) {
    const size = b.ascent / 0.72;
    const under = this.barIn(b, -0.42 * size, -0.04 * size, size, -1);
    const over = this.barIn(b, b.ascent + 0.05 * size, b.ascent + 0.45 * size, size, 1);
    return under && over ? Rule.BOTH : under ? Rule.UNDER : over ? Rule.OVER : Rule.NONE;
  }

  barIn(b, upFrom, upTo, size, away) {
    const step = 1 / this.scale;
    const reach = 0.45 * size;
    for (let u = upFrom; u <= upTo; u += step) {
      let dark = 0, n = 0;
      for (let a = 0.08 * b.length; a <= 0.92 * b.length; a += step) {
        if (isDark(this.at(b, a, u)) || isDark(this.at(b, a, u + step))) dark++;
        n++;
      }
      if (n > 0 && dark >= 0.85 * n) {
        const runsOn = (isDark(this.at(b, -reach, u)) || isDark(this.at(b, -reach, u + step))) &&
          (isDark(this.at(b, b.length + reach, u)) || isDark(this.at(b, b.length + reach, u + step)));
        const solid = isDark(this.at(b, b.length / 2, u + away * 0.3 * size));
        if (!runsOn && !solid) return true;
      }
    }
    return false;
  }

  clusters(b, from, cols, step, uFrom, uTo, gap) {
    const inked = new Array(cols);
    for (let i = 0; i < cols; i++) {
      const a = from + i * step;
      let hit = false;
      for (let u = uFrom; u <= uTo; u += step) if (isInk(this.at(b, a, u))) { hit = true; break; }
      inked[i] = hit;
    }
    const out = [];
    let i = 0;
    while (i < cols) {
      if (!inked[i]) { i++; continue; }
      const s0 = i; let last = i, j = i;
      while (j < cols && j - last <= gap) { if (inked[j]) last = j; j++; }
      out.push([from + s0 * step, from + (last + 1) * step]);
      i = last + 1;
    }
    return out;
  }

  inkSpan(b, size) {
    const step = 1 / this.scale;
    const from = -0.8 * size;
    const cols = Math.trunc((b.length + 1.6 * size) / step);
    const gap = Math.max(1, Math.trunc((0.17 * size) / step));
    const clusters = this.clusters(b, from, cols, step, 0.08 * size, 0.68 * size, gap);
    const mine = clusters.map((_, i) => i).filter((i) => Math.min(clusters[i][1], b.length) - Math.max(clusters[i][0], 0) > 0.15 * size);
    if (!mine.length) return null;
    let first = mine[0];
    while (first > 0 && clusters[first][0] - clusters[first - 1][1] < 0.35 * size && clusters[first - 1][1] - clusters[first - 1][0] < 0.4 * size) first--;
    const lo = clusters[first][0], hi = clusters[mine[mine.length - 1]][1];
    const width = hi - lo;
    return width >= 0.6 * b.length && width <= 2.2 * b.length ? [lo - 0.08 * size, Math.min(hi + 0.04 * size, b.length + 0.35 * size)] : null;
  }

  snapWord(run, start, end, size, wordIndex, wordCount) {
    const step = 1 / this.scale;
    const limit = run.length * 1.3 + 2 * size;
    const cols = Math.trunc((limit + size) / step);
    const gap = Math.max(2, Math.trunc((0.2 * size) / step));
    const clusters = this.clusters(run, -size, cols, step, 0.05 * size, 0.7 * size, gap);
    if (!clusters.length) return null;
    const width = end - start;
    const plausible = (c) => c[1] - c[0] >= 0.6 * width && c[1] - c[0] <= 1.6 * width;
    const onLine = clusters.filter((c) => c[0] < run.length * 1.15);
    if (onLine.length === wordCount && plausible(onLine[wordIndex])) return onLine[wordIndex];
    let lineEnd = run.length;
    if (onLine.length) lineEnd = onLine.reduce((best, c) => (Math.abs(c[1] - run.length) < Math.abs(best[1] - run.length) ? c : best))[1];
    const ratio = run.length > 0 ? Math.min(1.15, Math.max(0.85, lineEnd / run.length)) : 1;
    const expected = ((start + end) / 2) * ratio;
    let pick = 0;
    for (let i = 1; i < clusters.length; i++) {
      if (Math.abs((clusters[i][0] + clusters[i][1]) / 2 - expected) < Math.abs((clusters[pick][0] + clusters[pick][1]) / 2 - expected)) pick = i;
    }
    let lo = pick, hi = pick;
    const span = () => [clusters[lo][0], clusters[hi][1]];
    const miss = (p) => Math.abs(p[1] - p[0] - width * ratio);
    for (;;) {
      const left = lo > 0 && clusters[lo][0] - clusters[lo - 1][1] < 0.4 * size ? [clusters[lo - 1][0], clusters[hi][1]] : null;
      const right = hi < clusters.length - 1 && clusters[hi + 1][0] - clusters[hi][1] < 0.4 * size ? [clusters[lo][0], clusters[hi + 1][1]] : null;
      const cur = miss(span());
      if (left && miss(left) < cur && (!right || miss(left) <= miss(right))) lo--;
      else if (right && miss(right) < cur) hi++;
      else break;
    }
    const best = span();
    return plausible(best) && Math.abs((best[0] + best[1]) / 2 - expected) < width ? best : null;
  }
}
