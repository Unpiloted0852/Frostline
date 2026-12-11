// Compares the web port's chart reading with the app's own, written by core's WebReference test:
//   ./gradlew :core:test --tests '*WebReference*' -Dweb.reference=ref.json -Dweb.glyphs=glyphs
//   node web/test/parity.mjs ref.json glyphs
// Prints only the differences.
import { readFileSync, existsSync } from "node:fs";
import { run } from "./samples.mjs";
import { ChartRole } from "../js/chart/planner.js";
import { layout } from "../js/chart/annotator.js";
import { buildRuns, Glyph } from "../js/chart/text.js";

const [refFile, glyphDir] = process.argv.slice(2);
const roleName = (label) => Object.keys(ChartRole).find((k) => ChartRole[k] === label);
const near = (a, b, tol) => Math.abs(a - b) <= tol;
let diffs = 0;
const say = (...m) => { diffs++; console.log(...m); };

function match(refList, webList, same, show) {
  const left = [...webList];
  const missing = [];
  for (const r of refList) {
    const i = left.findIndex((w) => same(r, w));
    if (i >= 0) left.splice(i, 1); else missing.push(r);
  }
  for (const r of missing) say("   app only:", show(r));
  for (const w of left) say("   web only:", show(w));
}

const glyphsChecked = new Set();
for (const line of readFileSync(refFile, "utf8").split("\n").filter(Boolean)) {
  const ref = JSON.parse(line);
  const r = await run(ref.file, ref.tempC);
  const head = `${ref.file} at ${ref.tempC}°C`;
  const before = diffs;
  const runs = buildRuns(r.page).length;
  if (ref.glyphs !== r.page.glyphs.length || ref.runs !== runs) say(`${head}: glyphs app ${ref.glyphs} web ${r.page.glyphs.length}, runs app ${ref.runs} web ${runs}`);
  if (ref.snowflake !== r.reading.snowflakeTempC) say(`${head}: snowflake app ${ref.snowflake} web ${r.reading.snowflakeTempC}`);
  if (ref.remote !== (r.reading.remoteAltimeter?.ident ?? null)) say(`${head}: remote app ${ref.remote} web ${r.reading.remoteAltimeter?.ident}`);
  if (ref.scope !== r.plan.decision.scope) say(`${head}: scope app ${ref.scope} web ${r.plan.decision.scope}`);
  const web = r.plan.altitudes.map((p) => ({
    feet: p.found.feet, kind: p.found.kind, rule: p.found.rule, x: p.found.box.x, y: p.found.box.y, len: p.found.box.length,
    line: p.found.minimumsLine ?? null, role: roleName(p.role), base: p.baseFt, corrected: p.correctedFt ?? null, atc: p.adviseAtc,
  }));
  if (diffs > before) console.log(head);
  const b2 = diffs;
  match(ref.altitudes, web,
    (a, b) => a.feet === b.feet && a.kind === b.kind && a.rule === b.rule && a.role === b.role && a.base === b.base && a.corrected === b.corrected && a.atc === b.atc && a.line === b.line && near(a.x, b.x, 0.6) && near(a.y, b.y, 0.6) && near(a.len, b.len, 0.8),
    (a) => `${a.feet} ${a.kind} ${a.rule} ${a.role} base ${a.base} -> ${a.corrected} atc ${a.atc} line ${a.line} at ${a.x.toFixed(1)},${a.y.toFixed(1)} len ${a.len.toFixed(1)}`);
  const labels = layout(r.plan, r.reading.runs, r.page, r.raster).map((l) => ({ text: l.text, x: l.box.x, y: l.box.y, replaces: l.replaces, leader: l.leader != null }));
  match(ref.labels, labels,
    (a, b) => a.text === b.text && a.replaces === b.replaces && a.leader === b.leader && near(a.x, b.x, 1.0) && near(a.y, b.y, 1.0),
    (a) => `label ${a.text}${a.replaces ? " in place" : a.leader ? " with leader" : ""} at ${a.x.toFixed(1)},${a.y.toFixed(1)}`);
  if (diffs > b2 && b2 === before) console.log("^", head);

  if (glyphDir && !glyphsChecked.has(ref.file) && existsSync(`${glyphDir}/${ref.file}.tsv`)) {
    glyphsChecked.add(ref.file);
    const app = readFileSync(`${glyphDir}/${ref.file}.tsv`, "utf8").split("\n").filter(Boolean).map((l) => l.split("\t"));
    const g = r.page.glyphs;
    let off = 0, first = null;
    for (let i = 0; i < Math.min(app.length, g.length); i++) {
      const [t, x, y, , , size, adv] = app[i];
      const w = g[i];
      if (t !== w.text || !near(+x, w.x, 0.05) || !near(+y, w.y, 0.05) || !near(+size, w.size, 0.05) || !near(+adv, w.advance, 0.05)) {
        off++;
        if (!first) first = `#${i} app ${JSON.stringify(t)} ${x},${y} size ${size} adv ${adv} / web ${JSON.stringify(w.text)} ${w.x.toFixed(2)},${w.y.toFixed(2)} size ${w.size.toFixed(2)} adv ${w.advance.toFixed(2)}`;
      }
    }
    if (off || app.length !== g.length) say(`${ref.file}: ${off} glyphs differ (app ${app.length}, web ${g.length}); first: ${first}`);
    // Runs built from the app's own glyphs, to tell a glyph difference from a grouping one.
    const appGlyphs = app.map(([t, x, y, dx, dy, size, adv]) => new Glyph(t, +x, +y, +dx, +dy, +size, +adv));
    const fromApp = buildRuns({ glyphs: appGlyphs }).map(String), fromWeb = buildRuns(r.page).map(String);
    if (fromApp.length !== ref.runs) say(`${ref.file}: runs from the app's glyphs ${fromApp.length}, app ${ref.runs}`);
    const k = fromApp.findIndex((t, i) => t !== fromWeb[i]);
    if (k >= 0) {
      say(`${ref.file}: run #${k} app-glyphs ${JSON.stringify(fromApp.slice(k, k + 3))} / web ${JSON.stringify(fromWeb.slice(k, k + 3))}`);
      for (const t of [fromApp[k], fromWeb[k]]) {
        const i = appGlyphs.findIndex((g, j) => g.text === t?.[0] && appGlyphs.slice(j, j + 3).map((h) => h.text).join("") === t.slice(0, 3));
        if (i >= 0) for (let j = Math.max(0, i - 2); j < i + 6 && j < g.length; j++) console.log(`     #${j} app ${app[j].join(" ")} | web ${g[j].text} ${g[j].x.toFixed(3)} ${g[j].y.toFixed(3)} ${g[j].dirX.toFixed(4)} ${g[j].dirY.toFixed(4)} ${g[j].size.toFixed(3)} ${g[j].advance.toFixed(3)}`);
      }
    }
  }
}
console.log(diffs ? `${diffs} differences` : "The web port matches the app on every sample chart.");
