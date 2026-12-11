// Where each corrected value goes on the chart: red text on a white patch beside the altitude, in its
// direction, or in the nearest clear space with a leader line. Port of core/plan/Annotator.kt.

import { OrientedBox } from "./text.js";
import { Rule } from "./raster.js";
import { AltitudeKind } from "./reader.js";
import { ChartRole } from "./planner.js";

export const DIGIT_EM = 0.556;
const MIN_FONT = 6.5;
const CLEAR = 0.02;
const NEAR_INK = 0.12;

/** Label: { text, box, fontSize, altitude, leader: [x1,y1,x2,y2] | null, replaces, horizontalScale } */
export function layout(plan, runs, page, raster, recognised = false) {
  const runBoxes = runs.map((r) => r.box());
  const labels = [];
  const corrected = plan.altitudes.filter((a) => a.corrected);

  for (const a of corrected.filter(inPlace)) {
    const text = String(a.correctedFt);
    const found = a.found.box;
    const size = found.ascent / 0.72;
    let orig = null;
    if (raster && recognised) {
      const s = raster.inkSpan(found, size);
      if (s) orig = found.copy({ x: found.x + found.dirX * s[0], y: found.y + found.dirY * s[0], length: s[1] - s[0] });
    }
    if (!orig) orig = found.copy({ length: found.length - 0.06 * size });
    const natural = text.length * DIGIT_EM * size;
    labels.push({ text, box: orig, fontSize: size, altitude: a, leader: null, replaces: true, horizontalScale: Math.min(1, orig.length / natural) });
  }

  for (const a of corrected.filter((x) => !inPlace(x))) {
    const text = String(a.correctedFt);
    const orig = a.found.box;
    const size = Math.max(orig.ascent / 0.72, MIN_FONT);
    const textBoxes = runBoxes.flatMap((b) => (contains(b, orig) ? around(b, orig) : [b]));
    const length = text.length * DIGIT_EM * size;
    const box = (x, y, ux, uy) => new OrientedBox(x, y, ux, uy, length, 0.74 * size, 0.06 * size);
    const hits = (b) => {
      const bd = b.bounds();
      if (bd[0] < 1 || bd[1] < 1 || bd[2] > page.width - 1 || bd[3] > page.height - 1) return 100;
      const p = padded(b);
      return labels.filter((l) => p.intersects(l.box) || (l.leader != null && crosses(p, l.leader))).length +
        (p.intersects(orig) ? 1 : 0) + textBoxes.filter((t) => p.intersects(t)).length;
    };
    const ink = (b) => (raster ? raster.inkFraction(padded(b)) : 0);

    const ux = orig.dirX, uy = orig.dirY, nx = -uy, ny = ux;
    const gapBelow = 0.45 * size;
    const gapAbove = a.found.rule === Rule.OVER || a.found.rule === Rule.BOTH ? 0.45 * size : 0.25 * size;
    const gapSide = 0.4 * size;
    const beside = (along, up) => box(orig.x + ux * along + nx * up, orig.y + uy * along + ny * up, ux, uy);
    const below = -(orig.descent + gapBelow + 0.74 * size);
    const above = orig.ascent + gapAbove + 0.06 * size;
    const near = [beside(0, below), beside(0, above), beside(orig.length + gapSide, 0), beside(-(length + gapSide), 0),
      beside(orig.length - length, below), beside(orig.length - length, above)];
    let bestNear = near[0], bestScore = Infinity;
    for (const b of near) { const s = hits(b) * 10 + ink(b); if (s < bestScore) { bestScore = s; bestNear = b; } }
    if (hits(bestNear) === 0 && ink(bestNear) <= NEAR_INK) {
      labels.push({ text, box: bestNear, fontSize: size, altitude: a, leader: null, replaces: false, horizontalScale: 1 });
      continue;
    }
    const cx = orig.x + ux * orig.length / 2 + nx * orig.ascent / 2;
    const cy = orig.y + uy * orig.length / 2 + ny * orig.ascent / 2;
    let chosen = null;
    search: for (let ring = 1; ring <= 12; ring++) {
      const d = size * (1.0 + ring * 0.8);
      for (let k = 0; k < 24; k++) {
        const t = (k * 15.0) * Math.PI / 180.0;
        const b = box(cx + d * Math.cos(t) - length / 2, cy + d * Math.sin(t) - 0.37 * size, 1, 0);
        if (hits(b) === 0 && ink(b) <= CLEAR) {
          const l = leader(b, orig);
          if (!textBoxes.some((tb) => crosses(tb, l))) { chosen = b; break search; }
        }
      }
    }
    labels.push(chosen
      ? { text, box: chosen, fontSize: size, altitude: a, leader: leader(chosen, orig), replaces: false, horizontalScale: 1 }
      : { text, box: bestNear, fontSize: size, altitude: a, leader: null, replaces: false, horizontalScale: 1 });
  }
  return labels;
}

function inPlace(a) {
  return a.role === ChartRole.MINIMUM || a.found.inTable || a.found.kind === AltitudeKind.NOTE || a.found.kind === AltitudeKind.EMERGENCY_SAFE;
}

function leader(label, target) {
  const mids = (b) => { const c = b.corners(); return c.map((p, i) => { const q = c[(i + 1) % 4]; return [(p[0] + q[0]) / 2, (p[1] + q[1]) / 2]; }); };
  let bestD = Infinity, out = [0, 0, 0, 0];
  for (const p of mids(label)) for (const q of mids(target)) {
    const d = Math.hypot(p[0] - q[0], p[1] - q[1]);
    if (d < bestD) { bestD = d; out = [p[0], p[1], q[0], q[1]]; }
  }
  return out;
}

function crosses(b, l) {
  const bb = b.bounds();
  for (let i = 1; i <= 19; i++) {
    const x = l[0] + (l[2] - l[0]) * i / 20, y = l[1] + (l[3] - l[1]) * i / 20;
    if (x >= bb[0] && x <= bb[2] && y >= bb[1] && y <= bb[3]) return true;
  }
  return false;
}

const padded = (b) => b.copy({ x: b.x - b.dirX * 0.6, y: b.y - b.dirY * 0.6, length: b.length + 1.2, ascent: b.ascent + 0.6, descent: b.descent + 0.6 });

function around(run, token) {
  const start = (token.x - run.x) * run.dirX + (token.y - run.y) * run.dirY;
  const end = start + token.length;
  const out = [];
  if (start > 0.5) out.push(run.copy({ length: start - 0.3 }));
  if (run.length - end > 0.5) out.push(run.copy({ x: run.x + run.dirX * (end + 0.3), y: run.y + run.dirY * (end + 0.3), length: run.length - end - 0.3 }));
  return out;
}

function contains(run, token) {
  const t = token.corners()[0], r = run.bounds();
  return t[0] >= r[0] - 0.5 && t[0] <= r[2] + 0.5 && t[1] >= r[1] - 0.5 && t[1] <= r[3] + 0.5;
}

/**
 * Draws [labels] on a 2D canvas context set up for the page at [scale] px per point (origin top-left).
 * Same look as the app: white patch, red Helvetica-Bold digits, thin red leader.
 */
export function drawLabels(ctx, labels, pageHeight, scale) {
  const RED = "rgb(214,13,13)"; // 0.84, 0.05, 0.05 as in the app
  ctx.save();
  ctx.scale(scale, scale);
  ctx.strokeStyle = RED; ctx.lineWidth = 0.5;
  for (const l of labels) if (l.leader) {
    ctx.beginPath(); ctx.moveTo(l.leader[0], pageHeight - l.leader[1]); ctx.lineTo(l.leader[2], pageHeight - l.leader[3]); ctx.stroke();
  }
  for (const l of labels) {
    const b = l.box;
    ctx.save();
    // PDF space (y up) to canvas space (y down), then the label's own frame.
    ctx.transform(b.dirX, -b.dirY, -b.dirY, -b.dirX, b.x, pageHeight - b.y);
    ctx.scale(1, -1);
    const pad = l.replaces ? 0.25 : 0.6;
    ctx.fillStyle = "#fff";
    // Over an original, nothing past its last digit: a "/24" or "-2" may start right there.
    ctx.fillRect(-pad, -(b.ascent + pad), b.length + (l.replaces ? pad : 2 * pad), b.ascent + b.descent + 2 * pad);
    ctx.scale(l.horizontalScale, 1);
    ctx.fillStyle = RED;
    ctx.font = `bold ${l.fontSize}px Helvetica, Arial, "Liberation Sans", sans-serif`;
    ctx.textBaseline = "alphabetic";
    ctx.fillText(l.text, 0, 0);
    ctx.restore();
  }
  ctx.restore();
}
