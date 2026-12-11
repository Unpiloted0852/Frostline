// A chart page's text, glyph by glyph, and the runs of text the reader works on. Port of
// core/chart/ChartText.kt; glyphs are taken from pdf.js's operator list the way the app takes them
// from PDFBox: baseline origin, direction and size from the text rendering matrix, and the advance
// as PDFBox's TextPosition.getWidthDirAdj() measures it.

/** One glyph in PDF user space (origin bottom-left, y up). */
export class Glyph {
  constructor(text, x, y, dirX, dirY, size, advance) {
    Object.assign(this, { text, x, y, dirX, dirY, size, advance });
  }
}

/** A rectangle that may be rotated: from baseline origin (x, y), length along (dirX, dirY). */
export class OrientedBox {
  constructor(x, y, dirX, dirY, length, ascent, descent) {
    Object.assign(this, { x, y, dirX, dirY, length, ascent, descent });
  }

  copy(changes) {
    const b = new OrientedBox(this.x, this.y, this.dirX, this.dirY, this.length, this.ascent, this.descent);
    return Object.assign(b, changes);
  }

  /** Corners counter-clockwise from bottom-left in the text's own frame. */
  corners() {
    const nx = -this.dirY, ny = this.dirX;
    const p = (along, up) => [this.x + this.dirX * along + nx * up, this.y + this.dirY * along + ny * up];
    return [p(0, -this.descent), p(this.length, -this.descent), p(this.length, this.ascent), p(0, this.ascent)];
  }

  bounds() {
    const c = this.corners();
    return [Math.min(...c.map((p) => p[0])), Math.min(...c.map((p) => p[1])), Math.max(...c.map((p) => p[0])), Math.max(...c.map((p) => p[1]))];
  }

  intersects(o) {
    const a = this.corners(), b = o.corners();
    for (const [ax, ay] of [[this.dirX, this.dirY], [-this.dirY, this.dirX], [o.dirX, o.dirY], [-o.dirY, o.dirX]]) {
      const pa = a.map((p) => p[0] * ax + p[1] * ay);
      const pb = b.map((p) => p[0] * ax + p[1] * ay);
      if (Math.max(...pa) < Math.min(...pb) || Math.max(...pb) < Math.min(...pa)) return false;
    }
    return true;
  }
}

/** Glyphs that read as one line. glyphOf maps each character of text to its glyph, -1 for an added space. */
export class TextRun {
  constructor(glyphs, text, glyphOf) {
    this.glyphs = glyphs;
    this.text = text;
    this.glyphOf = glyphOf;
    this.size = Math.max(...glyphs.map((g) => g.size));
  }
  get first() { return this.glyphs[0]; }
  get dirX() { return this.glyphs[0].dirX; }
  get dirY() { return this.glyphs[0].dirY; }
  get isHorizontal() { return Math.abs(this.dirY) < 0.05 && this.dirX > 0; }

  /** Box covering characters [start, end) of text. */
  box(start = 0, end = this.text.length) {
    const idx = [];
    for (let i = start; i < end; i++) if (this.glyphOf[i] >= 0) idx.push(this.glyphOf[i]);
    const a = this.glyphs[idx[0]], b = this.glyphs[idx[idx.length - 1]];
    const length = (b.x - a.x) * a.dirX + (b.y - a.y) * a.dirY + b.advance;
    const s = Math.max(...idx.map((i) => this.glyphs[i].size));
    return new OrientedBox(a.x, a.y, a.dirX, a.dirY, length, s * 0.72, s * 0.05);
  }

  toString() { return this.text; }
}

const isBlank = (s) => s.trim() === "";

/** Groups glyphs, in drawing order, into runs of text on one baseline. */
export function buildRuns(page) {
  const runs = [];
  let glyphs = [], text = "", map = [];
  const flush = () => {
    if (glyphs.length && !isBlank(text)) runs.push(new TextRun(glyphs, text, map));
    glyphs = []; text = ""; map = [];
  };
  for (const g of page.glyphs) {
    if (g.text === "") continue;
    const p = glyphs[glyphs.length - 1];
    if (p) {
      // In single precision, as the app's Kotlin does, so that ties fall the same way.
      const sameDir = F(F(p.dirX * g.dirX) + F(p.dirY * g.dirY)) > F(0.995);
      const s = Math.max(p.size, g.size);
      const sameSize = Math.abs(F(p.size - g.size)) <= F(F(0.2) * s);
      const ex = F(g.x - F(p.x + F(p.dirX * p.advance)));
      const ey = F(g.y - F(p.y + F(p.dirY * p.advance)));
      const along = F(F(ex * p.dirX) + F(ey * p.dirY));
      const perp = F(F(-ex * p.dirY) + F(ey * p.dirX));
      if (!sameDir || !sameSize || Math.abs(perp) > F(F(0.3) * s) || along < F(F(-0.35) * s) || along > F(F(1.0) * s)) {
        flush();
      } else if (along > F(F(0.2) * s) && !isBlank(g.text) && !text.endsWith(" ")) {
        text += " "; map.push(-1);
      }
    }
    const index = glyphs.length;
    glyphs.push(g);
    for (const ch of g.text) { text += ch; for (let k = 0; k < ch.length; k++) map.push(index); }
  }
  flush();
  return runs;
}

// ---- Glyphs from pdf.js ------------------------------------------------------------------------

const mul = (m, n) => [
  m[0] * n[0] + m[1] * n[2], m[0] * n[1] + m[1] * n[3],
  m[2] * n[0] + m[3] * n[2], m[2] * n[1] + m[3] * n[3],
  m[4] * n[0] + m[5] * n[2] + n[4], m[4] * n[1] + m[5] * n[3] + n[5],
];

const F = Math.fround;
/** The linear parts of two matrices multiplied in single precision, as PDFBox's Matrix does. */
const fmul = (m, n) => [
  F(F(m[0] * n[0]) + F(m[1] * n[2])), F(F(m[0] * n[1]) + F(m[1] * n[3])),
  F(F(m[2] * n[0]) + F(m[3] * n[2])), F(F(m[2] * n[1]) + F(m[3] * n[3])),
];

/**
 * PDFBox TextPosition.getDir(): the text direction rounded to 0, 90, 180 or 270. PDFBox 2.0 reads
 * its "a" from scaleY and its "d" from scaleX, so the two are swapped here to match it.
 */
function dirOf(m) {
  const [d, b, c, a] = m;
  if (a > 0 && Math.abs(b) < d && Math.abs(c) < a && d > 0) return 0;
  if (a < 0 && Math.abs(b) < Math.abs(d) && Math.abs(c) < Math.abs(a) && d < 0) return 180;
  if (Math.abs(a) < Math.abs(c) && b > 0 && c < 0 && Math.abs(d) < b) return 90;
  if (Math.abs(a) < c && b < 0 && c > 0 && Math.abs(d) < Math.abs(b)) return 270;
  return 0;
}

/**
 * Reads page 1's glyphs. [pdfPage] is a pdf.js PDFPageProxy, [OPS] pdf.js's operator codes and
 * [AnnotationMode] its annotation modes (page content only, as PDFBox's text stripper reads it).
 */
export async function readPage(pdfPage, OPS, AnnotationMode) {
  const ops = await pdfPage.getOperatorList({ annotationMode: AnnotationMode.DISABLE });
  const [x0, y0, x1, y1] = pdfPage.view;
  const glyphs = [];
  const fonts = new Map();
  const font = (name) => {
    if (!fonts.has(name)) {
      let f = null;
      try { f = pdfPage.commonObjs.get(name); } catch { try { f = pdfPage.objs.get(name); } catch { f = null; } }
      fonts.set(name, f);
    }
    return fonts.get(name);
  };

  let st = {
    ctm: [1, 0, 0, 1, -x0, -y0], font: null, fontSize: 0, fontDirection: 1, charSpacing: 0, wordSpacing: 0,
    hScale: 1, leading: 0, rise: 0, tm: [1, 0, 0, 1, 0, 0], x: 0, y: 0, lineX: 0, lineY: 0,
  };
  const stack = [];
  const moveText = (x, y) => { st.lineX += x; st.lineY += y; st.x = st.lineX; st.y = st.lineY; };

  for (let i = 0; i < ops.fnArray.length; i++) {
    const fn = ops.fnArray[i], args = ops.argsArray[i];
    switch (fn) {
      case OPS.save: stack.push({ ...st, tm: st.tm.slice(), ctm: st.ctm.slice() }); break;
      case OPS.restore: if (stack.length) st = stack.pop(); break;
      case OPS.transform: st.ctm = mul(args, st.ctm); break;
      case OPS.paintFormXObjectBegin:
        stack.push({ ...st, tm: st.tm.slice(), ctm: st.ctm.slice() });
        if (Array.isArray(args[0]) && args[0].length === 6) st.ctm = mul(args[0], st.ctm);
        break;
      case OPS.paintFormXObjectEnd: if (stack.length) st = stack.pop(); break;
      case OPS.beginText: st.tm = [1, 0, 0, 1, 0, 0]; st.x = st.y = st.lineX = st.lineY = 0; break;
      case OPS.setFont: {
        st.font = font(args[0]);
        let size = args[1];
        st.fontDirection = size < 0 ? -1 : 1;
        st.fontSize = Math.abs(size);
        break;
      }
      case OPS.setTextMatrix: {
        const m = Array.isArray(args[0]) ? args[0] : args;
        st.tm = m.slice(0, 6); st.x = st.y = st.lineX = st.lineY = 0;
        break;
      }
      case OPS.moveText: moveText(args[0], args[1]); break;
      case OPS.setLeadingMoveText: st.leading = -args[1]; moveText(args[0], args[1]); break;
      case OPS.nextLine: moveText(0, st.leading); break;
      case OPS.setLeading: st.leading = args[0]; break;
      case OPS.setCharSpacing: st.charSpacing = args[0]; break;
      case OPS.setWordSpacing: st.wordSpacing = args[0]; break;
      case OPS.setHScale: st.hScale = args[0] / 100; break;
      case OPS.setTextRise: st.rise = args[0]; break;
      case OPS.nextLineShowText: moveText(0, st.leading); showText(args[0]); break;
      case OPS.nextLineSetSpacingShowText: st.wordSpacing = args[0]; st.charSpacing = args[1]; moveText(0, st.leading); showText(args[2]); break;
      case OPS.showText: case OPS.showSpacedText: showText(args[0]); break;
    }
  }

  function showText(list) {
    if (!Array.isArray(list)) return;
    const f = st.font;
    const fm = f?.fontMatrix || [0.001, 0, 0, 0.001, 0, 0];
    const vertical = !!f?.vertical;
    const fs = st.fontSize;
    const th = st.hScale * st.fontDirection;
    for (const g of list) {
      if (typeof g === "number") {
        // TJ spacing: thousandths of text space units, against the writing direction.
        if (vertical) st.y -= (g * fs) / 1000; else st.x -= ((g * fs) / 1000) * th;
        continue;
      }
      if (!g) continue;
      const tmNow = mul([1, 0, 0, 1, st.x, st.y], st.tm);
      const trm = mul(mul([fs * st.hScale, 0, 0, fs, 0, st.rise], tmNow), st.ctm);
      const spacing = (g.isSpace ? st.wordSpacing : 0) + st.charSpacing;
      let tx = 0, ty = 0;
      if (vertical) {
        const vy = g.vmetric ? g.vmetric[0] : g.width; // vertical advance in glyph units
        ty = -(vy * fs * Math.abs(fm[3] || fm[0])) + spacing;
      } else {
        tx = g.width * fs * fm[0] * st.hScale; // PDFBox's next position leaves out char/word spacing
      }
      const next = mul([1, 0, 0, 1, tx, ty], mul(tmNow, st.ctm));
      // Direction and size as PDFBox works them out, in single precision, so that sizes on the
      // edge of a test in buildRuns (a degree sign 1.25 times its digits) fall the same way.
      const lin = fmul(fmul([F(F(fs) * F(st.hScale)), 0, 0, F(fs)], st.tm.slice(0, 4).map(F)), st.ctm.slice(0, 4).map(F));
      const a = lin[0], b = lin[1];
      const len = F(Math.hypot(a, b));
      if (len > 0) {
        const dir = dirOf(trm);
        const width = dir === 90 || dir === 270 ? Math.abs(next[5] - trm[5]) : Math.abs(next[4] - trm[4]);
        glyphs.push(new Glyph(g.unicode ?? "", F(trm[4]), F(trm[5]), F(a / len), F(b / len), len, F(width)));
      }
      // Advance as pdf.js and the PDF spec do: width plus char and word spacing, scaled.
      if (vertical) st.y += ty;
      else st.x += (g.width * fs * fm[0] + spacing * st.fontDirection) * st.hScale;
    }
  }

  return { width: x1 - x0, height: y1 - y0, glyphs };
}
