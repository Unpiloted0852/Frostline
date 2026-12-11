// Reads an FAA/DoD approach chart's text and finds the altitudes on it. Port of
// core/chart/ChartReader.kt (FAA charts; the CENOR branches are kept for parity).

import { buildRuns } from "./text.js";
import { Rule } from "./raster.js";

export const AltitudeKind = Object.freeze({
  DECISION_ALTITUDE: "DECISION_ALTITUDE",
  MINIMUM_DESCENT_ALTITUDE: "MINIMUM_DESCENT_ALTITUDE",
  CHARTED: "CHARTED",
  NOTE: "NOTE",
  EMERGENCY_SAFE: "EMERGENCY_SAFE",
});
export const KIND_LABEL = {
  DECISION_ALTITUDE: "DA", MINIMUM_DESCENT_ALTITUDE: "MDA", CHARTED: "Charted altitude", NOTE: "Note", EMERGENCY_SAFE: "Emergency safe altitude",
};
export const KIND_ORDER = Object.keys(AltitudeKind);

export class ChartAltitude {
  constructor(feet, kind, box, context, minimumsLine = null, rule = Rule.NONE, inTable = false) {
    Object.assign(this, { feet, kind, box, context, minimumsLine, rule, inTable });
  }
  copy(changes) {
    return Object.assign(new ChartAltitude(this.feet, this.kind, this.box, this.context, this.minimumsLine, this.rule, this.inTable), changes);
  }
  get isCeiling() { return this.rule === Rule.OVER; }
}

const LINE_KEYS = ["VNAV", "LPV", "GLS", "RNP", "ILS", "LNAV", "LOC", "CIRCLING"];

export class RemoteAltimeterNote {
  constructor(ident, sentence, adjustments) { Object.assign(this, { ident, sentence, adjustments }); }
  static lineKey(label) {
    if (label == null) return null;
    const t = label.toUpperCase();
    return LINE_KEYS.find((k) => t.includes(k)) ?? null;
  }
  adjust(value, isDecision, minimumsLine) {
    const key = RemoteAltimeterNote.lineKey(minimumsLine);
    const a = this.adjustments.find((x) => x.decision === isDecision && x.line != null && x.line === key) ??
      this.adjustments.find((x) => x.decision === isDecision && x.line == null);
    if (!a) return null;
    return a.toFt ?? value + (a.byFt ?? 0);
  }
}

const minimumRegex = /^\s*[•∙·*#]?\s*(\d{3,5})\s*[-–‐−/]\s*(?:\d|[½¼¾⅛⅜⅝⅞]|NA|$)/d;
const noteRegex = /\b(?:to|at|maintain)\s+(\d{1,2},\d{3}|\d{3,5})(?:\b|(?=ft\b))(?![.,]\d)/gid;
const safeAltRegex = /SAFE\s+ALT(?:ITUDE)?\s+\d+\s*NM\s+(\d{1,2},?\d{3})/id;
const notAnAltitudeBefore = /(?:\bDA|\bMDA|\bDH|\bRVR|visibility|max(?:imum)?(?:\s+holding)?\s+alt(?:itude)?|\bcrs|\bheading|\bradial)\s*(?:to|at)?\s*$/i;
const notAnAltitudeAfter = /^\s*(?:feet|ft\b|°|nm\b|dme\b|knots|kts|fpm|%|sm\b|mile)/i;
const snowflakeRegex = /^\s*[-−–](\d{1,2})\s*°\s*C\s*$/;
const tableLabelRegex = /knots|fpm|ft\/nm|v\/v|min:sec|gnd\s*speed|kts|climb\s+rate/i;
const minimumsLabelRegex = /^\s*(S-|CIRCLING|LPV|LNAV|VNAV|RNP|GLS|PAR|ASR|C\s|ILS|LOC|VOR|NDB|TACAN|RNAV|SRA)/i;
const minimumTailRegex = /^\s*[-–‐−]\s*(?:\d|$)/;
const altitudeRowLabel = /^\s*ALT(?:ITUDE)?\b(?!\s*SETTING)/i;
const numbersRegex = /\d{1,2},\d{3}|\d{3,5}/g;
const CENOR_MIN_ALTITUDE_SIZE = 5.2;
const OBSTACLE_MARKS = new Set(["A", "Ä", "Â", "À", "Á", "Å", "Λ", "ʌ", "Ʌ", "∧", "^", "K", "⋀", "▲"]);
const visibilityEnd = /(?:^|[\s-])\d[.,]\d{1,2}(?:\/\d{2,4})?\s*$/;
const decisionAltitudeLine = /ILS|LPV|VNAV|GLS|RNP|PAR|\bDA\b/i;
const passingRegex = /\bpassing\s+(\d{1,2},\d{3}|\d{3,5})\s*ft\b/gid;
const climbToFeet = /\bclimb(?:ing)?\b[^.]{0,40}\bto\s*$/i;
const airspaceName = /^\s*[A-Z]{2}[ -]?[RDPTA][ -]?\d{1,4}[A-Z]?\s*$/;
const lowerLimit = /^\s*(?:GND|SFC|MSL|FL\s*\d{2,3})\s*$/i;
const wholeNumber = /^\s*[*]?(\d{1,2},\d{3}|\d{3,5})\s*$/d;
const routeWithWord = /^\s*(\d{1,2},\d{3}|\d{3,5})\s+(?:NoPT\b|to\s)/d;
const leadingNumber = /^\s*(\d{1,2},\d{3}|\d{3,5})\b(?![.,]\d)/d;
const ftAfter = /^\s*ft\b/i;
const toAtEnd = /\b(?:to|at|maintain)\s*$/i;
const passingEnd = /\bpassing\s*$/i;

const int = (s) => parseInt(s.replace(/,/g, ""), 10);
const between = (v, lo, hi) => v >= lo && v <= hi;
const g1 = (m) => ({ value: m[1], first: m.indices[1][0], end: m.indices[1][1] });

/**
 * Reads [page] ({width, height, glyphs}). [context]: {sourceElevationFt, cenor, elevations (Set),
 * codedAltitudes (Set)}. [raster]: a ChartRaster, or null.
 */
export function readChart(page, context, raster = null) {
  const cx = { cenor: false, elevations: new Set(), codedAltitudes: new Set(), ...context };
  const runs = buildRuns(page);
  const headerCut = headerCutoff(page, runs);
  const tableRows = runs.filter((r) => tableLabelRegex.test(r.text));
  const found = [];
  const noteSpans = new Map();
  const needsBar = new Set();
  const floor = Math.max(360, cx.sourceElevationFt);

  const addNote = (alt, run, g) => { found.push(alt); noteSpans.set(alt, [run, g.first, g.end]); };

  for (let i = 0; i < runs.length; i++) {
    const run = runs[i];
    const text = run.text;
    const trimmed = text.trim();
    const inHeader = run.first.y > headerCut;

    // 1. Minimums table.
    const mm = minimumRegex.exec(text);
    if (mm) {
      const g = g1(mm);
      const v = parseInt(g.value, 10);
      if (v > cx.sourceElevationFt && !inHeader) {
        const line = minimumsLineFor(run, runs);
        const kind = line != null && decisionAltitudeLine.test(line) ? AltitudeKind.DECISION_ALTITUDE : AltitudeKind.MINIMUM_DESCENT_ALTITUDE;
        found.push(new ChartAltitude(v, kind, run.box(g.first, g.end), trimmed, line));
      }
      continue;
    }

    // 1b. CENOR's DME/altitude table row.
    if (!inHeader && altitudeRow(run, runs)) {
      for (const m of text.matchAll(numbersRegex)) {
        const v = int(m[0]);
        if (v <= cx.sourceElevationFt) continue;
        found.push(new ChartAltitude(v, AltitudeKind.CHARTED, run.box(m.index, m.index + m[0].length), trimmed, null, Rule.NONE, true));
      }
      continue;
    }

    // 2. A number on its own.
    const wm = wholeNumber.exec(text);
    if (wm) {
      const g = g1(wm);
      const v = int(g.value);
      if (!inHeader && v > cx.sourceElevationFt && minimumTailAfter(run, runs)) {
        const line = minimumsLineFor(run, runs);
        const kind = line != null && decisionAltitudeLine.test(line) ? AltitudeKind.DECISION_ALTITUDE : AltitudeKind.MINIMUM_DESCENT_ALTITUDE;
        found.push(new ChartAltitude(v, kind, run.box(g.first, g.end), trimmed, line));
        continue;
      }
      if (cx.cenor && (run.size < CENOR_MIN_ALTITUDE_SIZE || airspaceLimit(run, runs) || obstacleMarked(run, runs) || followsVisibility(run, runs))) continue;
      const barred = cx.cenor && !inHeader && v % 10 === 0 && v > Math.max(360, cx.sourceElevationFt) && !cx.elevations.has(v) && !acceptStandalone(v, run, cx);
      if (barred && !tableRows.some((t) => onSameRow(t, run)) && !isRunwaySize(run, runs)) {
        const alt = new ChartAltitude(v, AltitudeKind.CHARTED, run.box(g.first, g.end), trimmed);
        found.push(alt); needsBar.add(alt);
        continue;
      }
      if (!inHeader && acceptStandalone(v, run, cx) && !tableRows.some((t) => onSameRow(t, run)) && !isRunwaySize(run, runs)) {
        found.push(new ChartAltitude(v, AltitudeKind.CHARTED, run.box(g.first, g.end), trimmed));
      }
      continue;
    }

    // 2b. "6000 to MUSTY", "2900 NoPT".
    const rw = routeWithWord.exec(text);
    if (rw) {
      const g = g1(rw);
      const v = int(g.value);
      if (!inHeader && acceptStandalone(v, run, cx)) found.push(new ChartAltitude(v, AltitudeKind.CHARTED, run.box(g.first, g.end), trimmed));
    }

    // 3. Notes.
    const sa = safeAltRegex.exec(text);
    if (sa) {
      const g = g1(sa);
      addNote(new ChartAltitude(int(g.value), AltitudeKind.EMERGENCY_SAFE, run.box(g.first, g.end), trimmed), run, g);
    }
    const before = previousLineText(runs, i);
    for (const m of text.matchAll(noteRegex)) {
      const g = g1(m);
      const v = int(g.value);
      if (v <= floor || cx.elevations.has(v)) continue;
      const prefix = text.substring(0, m.index);
      if (notAnAltitudeBefore.test(prefix)) continue;
      const after = text.substring(g.end);
      const head = text.substring(0, g.first);
      const climbFeet = cx.cenor && ftAfter.test(after) && (climbToFeet.test(head) || climbToFeet.test(`${before ?? ""} ${head}`));
      if (!climbFeet && notAnAltitudeAfter.test(after)) continue;
      addNote(new ChartAltitude(v, AltitudeKind.NOTE, run.box(g.first, g.end), trimmed), run, g);
    }
    if (cx.cenor) for (const m of text.matchAll(passingRegex)) {
      const g = g1(m);
      const v = int(g.value);
      if (v <= floor || cx.elevations.has(v)) continue;
      addNote(new ChartAltitude(v, AltitudeKind.NOTE, run.box(g.first, g.end), trimmed), run, g);
    }
    const ln = leadingNumber.exec(text);
    if (ln) {
      const g = g1(ln);
      const v = int(g.value);
      const after = text.substring(g.end);
      if (cx.cenor && before != null && passingEnd.test(before) && ftAfter.test(after) && v > floor) {
        addNote(new ChartAltitude(v, AltitudeKind.NOTE, run.box(g.first, g.end), `${before} ${trimmed}`), run, g);
      } else if (before != null && toAtEnd.test(before) && !notAnAltitudeBefore.test(before) && v > floor &&
        (!notAnAltitudeAfter.test(after) || (cx.cenor && climbToFeet.test(before) && ftAfter.test(after)))) {
        addNote(new ChartAltitude(v, AltitudeKind.NOTE, run.box(g.first, g.end), `${before} ${trimmed}`), run, g);
      }
    }
  }

  let checked;
  if (raster == null) checked = found.filter((a) => !needsBar.has(a));
  else {
    checked = [];
    for (const a of found) {
      if (a.kind === AltitudeKind.DECISION_ALTITUDE || a.kind === AltitudeKind.MINIMUM_DESCENT_ALTITUDE) { checked.push(a); continue; }
      if (!raster.isBlackInk(a.box)) continue; // terrain contour labels are brown
      if (a.inTable) { checked.push(a); continue; }
      if (a.kind === AltitudeKind.CHARTED) {
        const r = raster.rule(a.box);
        if (needsBar.has(a) && r === Rule.NONE) continue;
        checked.push(a.copy({ rule: r }));
        continue;
      }
      const span = noteSpans.get(a);
      checked.push(span ? snapped(a, span[0], span[1], span[2], raster) : a);
    }
  }
  let snowflake = null;
  for (const r of runs) { const m = snowflakeRegex.exec(r.text); if (m) { snowflake = -parseInt(m[1], 10); break; } }
  const reading = { altitudes: checked, snowflakeTempC: snowflake, remoteAltimeter: remoteAltimeter(runs), runs, msaFt: new Set(), transitionAltitudeFt: null };
  if (!cx.cenor) return reading;
  const msaLabels = runs.filter((r) => r.isHorizontal && /\bMSA\b.*\d+\s*NM/i.test(r.text));
  reading.msaFt = new Set(checked.filter((a) => a.kind === AltitudeKind.CHARTED && msaLabels.some((l) => {
    const dy = l.first.y - a.box.y;
    const c = l.first.x + l.box().length / 2;
    return between(dy, 0, 12 * l.size) && Math.abs(a.box.x + a.box.length / 2 - c) < 10 * l.size;
  })).map((a) => a.feet));
  for (const r of runs) { const m = /\bTA\s*(\d{4,5})\b/.exec(r.text); if (m) { reading.transitionAltitudeFt = parseInt(m[1], 10); break; } }
  return reading;
}

function snapped(a, run, first, end, raster) {
  const line = run.box();
  const start = (a.box.x - line.x) * line.dirX + (a.box.y - line.y) * line.dirY;
  const words = [...run.text.matchAll(/\S+/g)];
  const index = words.findIndex((w) => first >= w.index && first < w.index + w[0].length);
  if (index < 0) return a;
  const s = raster.snapWord(line, start, start + a.box.length, run.size, index, words.length);
  if (!s) return a;
  return a.copy({ box: a.box.copy({ x: line.x + line.dirX * s[0], y: line.y + line.dirY * s[0], length: s[1] - s[0] }) });
}

function acceptStandalone(v, run, c) {
  if (v <= Math.max(360, c.sourceElevationFt)) return false;
  if (c.elevations.has(v)) return false;
  if (c.codedAltitudes.has(v)) return true;
  if (v % 100 === 0) return true;
  return v % 20 === 0 && run.size >= 6.8;
}

function isRunwaySize(run, runs) {
  const last = run.glyphs[run.glyphs.length - 1];
  const endX = last.x + last.dirX * last.advance;
  const endY = last.y + last.dirY * last.advance;
  return runs.some((o) => {
    if (o === run) return false;
    const t = o.text.trim();
    if (!/^(?:(?:[xX×]\s*)?\d{2,3}|[xX×])$/.test(t)) return false;
    if (Math.abs(o.dirX - run.dirX) > 0.05 || Math.abs(o.dirY - run.dirY) > 0.05) return false;
    const dx = o.first.x - endX, dy = o.first.y - endY;
    const along = dx * run.dirX + dy * run.dirY;
    const across = -dx * run.dirY + dy * run.dirX;
    return between(along, 0, 4 * run.size) && Math.abs(across) < 0.5 * run.size;
  });
}

function headerCutoff(page, runs) {
  let missed = null;
  for (const r of runs) {
    if (r.isHorizontal && /MISSED\s+APPROACH|MISSED\s+APCH:/i.test(r.text) && (!missed || r.first.y > missed.first.y)) missed = r;
  }
  const top = missed ? missed.first.y + missed.size : page.height * 0.88;
  return Math.max(top, page.height * 0.8);
}

function airspaceLimit(run, runs) {
  if (!run.isHorizontal) return false;
  const c = run.first.x + run.box().length / 2;
  return runs.some((o) => {
    if (o === run || !o.isHorizontal) return false;
    const dx = Math.abs(o.first.x + o.box().length / 2 - c);
    const dy = o.first.y - run.first.y;
    return dx < 2.5 * run.size && ((between(dy, -2.2 * run.size, -0.6 * run.size) && lowerLimit.test(o.text)) ||
      (between(dy, 0.6 * run.size, 2.2 * run.size) && airspaceName.test(o.text)));
  });
}

function obstacleMarked(run, runs) {
  if (!run.isHorizontal) return false;
  return runs.some((o) => {
    if (o === run || !o.isHorizontal || o.text.trim().length !== 1 || !OBSTACLE_MARKS.has(o.text.trim())) return false;
    const l = o.glyphs[o.glyphs.length - 1];
    const end = l.x + l.advance;
    return Math.abs(o.first.y - run.first.y) < 0.4 * run.size && between(run.first.x - end, -0.3 * run.size, 1.0 * run.size);
  });
}

function followsVisibility(run, runs) {
  if (!run.isHorizontal) return false;
  return runs.some((o) => {
    if (o === run || !o.isHorizontal || !visibilityEnd.test(o.text)) return false;
    const l = o.glyphs[o.glyphs.length - 1];
    const end = l.x + l.advance;
    return Math.abs(o.first.y - run.first.y) < 0.4 * run.size && between(run.first.x - end, -0.3 * run.size, 1.2 * run.size);
  });
}

function minimumTailAfter(run, runs) {
  if (!run.isHorizontal) return false;
  const l = run.glyphs[run.glyphs.length - 1];
  const end = l.x + l.advance;
  return runs.some((o) => o !== run && o.isHorizontal && between(o.first.y - run.first.y, -0.4 * run.size, 0.75 * run.size) &&
    between(o.first.x - end, -0.5 * run.size, 2.5 * run.size) && minimumTailRegex.test(o.text));
}

function altitudeRow(run, runs) {
  if (!run.isHorizontal || !/\d{1,2},\d{3}|\d{3,5}/.test(run.text)) return false;
  if (/^\s*ALT(?:ITUDE)?[\s|:]+[\s\d,]+$/i.test(run.text)) return true;
  if (!/^[\s\d,]+[oOlI|]?\s*$/.test(run.text)) return false;
  return runs.some((l) => l !== run && l.isHorizontal && altitudeRowLabel.test(l.text) && l.first.x < run.first.x &&
    run.first.x - l.first.x < 40 * run.size && Math.abs(l.first.y - run.first.y) < 0.6 * run.size);
}

const onSameRow = (label, run) => label.isHorizontal && run.isHorizontal && Math.abs(label.first.y - run.first.y) < 0.6 * run.size;

function minimumsLineFor(run, runs) {
  let best = null, bestScore = Infinity;
  for (const r of runs) {
    if (!(r.isHorizontal && r !== run && r.first.x < run.first.x && Math.abs(r.first.y - run.first.y) < 1.5 * run.size && minimumsLabelRegex.test(r.text))) continue;
    const score = Math.abs(r.first.y - run.first.y) * 10 + (run.first.x - r.first.x);
    if (score < bestScore) { best = r; bestScore = score; }
  }
  return best ? best.text.trim() : null;
}

function previousLineText(runs, i) {
  const run = runs[i];
  if (!run.isHorizontal) return null;
  let prev = null;
  for (let k = Math.max(0, i - 4); k < i; k++) {
    const r = runs[k];
    if (r.isHorizontal && between(r.first.y - run.first.y, 0.5 * run.size, 2.0 * run.size) && Math.abs(r.first.x - run.first.x) < 3 * run.size) prev = r;
  }
  return prev ? prev.text.trim() : null;
}

function remoteAltimeter(runs) {
  const paras = paragraphs(runs);
  let use = null;
  for (const para of paras) {
    for (const m of para.matchAll(/\buse\s+([A-Z0-9]{3,4})\s+altimeter setting(?!\s+not)(.*?)(?:\.\s|\.$|$)/gi)) {
      if (/increase/i.test(m[2])) { use = m; break; }
    }
    if (use) break;
  }
  if (!use) for (const para of paras) { const m = /\buse\s+([A-Z0-9]{3,4})\s+altimeter setting(?!\s+not)/i.exec(para); if (m) { use = m; break; } }
  if (!use) return null;
  const sentence = use[0].trim().replace(/\.$/, "").trim();
  const adjustments = [];
  for (const m of sentence.matchAll(/increase\s+(all\s+)?((?:LPV|LNAV\/\s?VNAV|S-ILS|ILS|GLS|RNP)\s+)?DAs?\s+(to\s+)?(\d+)\s*(?:feet|ft)/gi)) {
    const v = parseInt(m[4], 10);
    adjustments.push({ decision: true, line: RemoteAltimeterNote.lineKey(m[2]?.trim() ? m[2] : null), toFt: m[3] ? v : null, byFt: m[3] ? null : v });
  }
  for (const m of sentence.matchAll(/(?:increase|and)\s+(all\s+)?((?:LNAV|S-LOC|LOC|CIRCLING|Circling)\s+)?MDAs?\s+(to\s+)?(\d+)\s*(?:feet|ft)/gi)) {
    const v = parseInt(m[4], 10);
    adjustments.push({ decision: false, line: RemoteAltimeterNote.lineKey(m[2]?.trim() ? m[2] : null), toFt: m[3] ? v : null, byFt: m[3] ? null : v });
  }
  return new RemoteAltimeterNote(use[1].toUpperCase(), sentence, adjustments);
}

function paragraphs(runs) {
  const lines = runs.filter((r) => r.isHorizontal).map((r, k) => [r, k]).sort((a, b) => b[0].first.y - a[0].first.y || a[1] - b[1]).map((p) => p[0]);
  const used = new Array(lines.length).fill(false);
  const out = [];
  for (let i = 0; i < lines.length; i++) {
    if (used[i]) continue;
    used[i] = true;
    let para = lines[i].text.trim();
    let last = lines[i];
    const startX = last.first.x;
    for (;;) {
      let pick = -1, score = Infinity;
      for (let k = 0; k < lines.length; k++) {
        if (used[k]) continue;
        const r = lines[k];
        const dy = last.first.y - r.first.y;
        if (!(r.text.trim().length > 2 && between(dy, 0.4 * last.size, 1.9 * last.size) && Math.abs(r.first.x - startX) < 4 * last.size)) continue;
        const s = last.first.y - r.first.y + Math.abs(r.first.x - startX) * 0.2;
        if (s < score) { score = s; pick = k; }
      }
      if (pick < 0) break;
      used[pick] = true;
      para += " " + lines[pick].text.trim();
      last = lines[pick];
    }
    out.push(para.replace(/\s+/g, " "));
  }
  return out;
}
