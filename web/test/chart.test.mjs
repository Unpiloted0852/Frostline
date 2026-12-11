// The app's chart reading checks (core/src/test/.../ChartReadingTest.kt), run on the web port.
// Needs pdfjs-dist and @napi-rs/canvas: npm install --no-save pdfjs-dist@4.10.38 @napi-rs/canvas@0.1.65
import { test } from "node:test";
import assert from "node:assert/strict";
import { run } from "./samples.mjs";
import { planChart, ChartRole as Role } from "../js/chart/planner.js";
import { Method } from "../js/engine.js";
import { Scope } from "../js/rules.js";

test("sample charts read as the app reads them", async () => {
  const fails = [];
  const ok = (c, m) => { if (!c) fails.push(m); };
  const feet = (r, k) => r.plan.altitudes.filter((p) => p.found.kind === k).map((p) => p.found.feet);
  {
    const r = await run("00914TY3.PDF", -20); const a = r.plan.altitudes;
    ok(!r.plan.hasCodedData, "KNID no coded"); ok(r.plan.decision.scope === Scope.ALL, "KNID scope ALL");
    ok(!a.some((p) => p.found.feet === 6000 || p.found.feet === 4000), "KNID no contours");
    ok(a.find((p) => p.found.feet === 3260)?.correctedFt === 3400, "KNID 3260->3400");
    const c = a.find((p) => p.found.feet === 12500); ok(c?.found.rule === "OVER" && c.calculation == null, "KNID 12500 ceiling");
    ok(a.some((p) => p.found.feet === 9500 && p.found.rule === "UNDER" && p.corrected), "KNID 9500 under");
    ok(JSON.stringify(feet(r, "EMERGENCY_SAFE")) === "[16700]", "KNID ESA " + feet(r, "EMERGENCY_SAFE"));
    ok([3600, 9500, 4100].every((v) => feet(r, "NOTE").includes(v)), "KNID notes " + feet(r, "NOTE"));
    ok(JSON.stringify([...new Set(feet(r, "MINIMUM_DESCENT_ALTITUDE"))].sort()) === "[2780,3080,3700]", "KNID MDAs " + feet(r, "MINIMUM_DESCENT_ALTITUDE"));
    ok(!a.some((p) => [10000, 2284, 2287, 1245, 1494, 26330, 996].includes(p.found.feet)), "KNID excluded");
  }
  {
    const r = await run("05216IL3.PDF", -20);
    ok(r.approaches.map((x) => x.id).join() === "I03,L03", "KATW3 approaches");
    ok(r.plan.decision.scope === Scope.INSIDE_FAF_OR_BELOW_1000, "KATW3 scope");
    const da = r.plan.altitudes.find((p) => p.found.kind === "DECISION_ALTITUDE"); ok(da.found.feet === 1088 && da.correctedFt === 1118, "KATW3 DA");
    ok(r.plan.altitudes.filter((p) => p.found.feet === 2900).every((p) => !p.corrected && p.role === Role.FINAL_APPROACH_FIX), "KATW3 2900");
    ok(r.plan.altitudes.filter((p) => p.role === Role.MINIMUM).every((p) => p.corrected), "KATW3 mins corrected");
  }
  {
    const r = await run("05619RB.PDF", -20);
    ok(!r.reading.altitudes.some((a) => a.feet === 6400), "PAPG no 6400"); ok(r.reading.altitudes.some((a) => a.feet === 5600), "PAPG 5600");
  }
  {
    const r = await run("05216IL30.PDF", -20); const m = r.plan.altitudes.filter((p) => p.role === Role.MINIMUM);
    const da = m.filter((p) => p.found.kind === "DECISION_ALTITUDE"); ok(da.length === 1 && da[0].found.feet === 1075 && da[0].correctedFt === 1105, "KATW30 DA");
    ok(m.filter((p) => p.found.feet === 1260 && p.found.minimumsLine === "S-LOC 30").length === 2, "KATW30 two 1260");
    ok(m.every((p) => p.corrected), "KATW30 all corrected");
  }
  {
    const r = await run("05216R3.PDF", -20); const n = r.reading.remoteAltimeter;
    ok(n?.ident === "GRB", "R3 GRB"); ok(n?.adjust(1138, true, "LPV") === 1219, "R3 LPV"); ok(n?.adjust(1232, true, "LNAV/ VNAV DA") === 1313, "R3 VNAV"); ok(n?.adjust(1400, false, "LNAV MDA") === 1500, "R3 LNAV");
    const p = planChart(r.reading, r.approaches, r.airport.msas, { tempC: -20, method: Method.FIH_TABLE, source: { name: "KGRB", elevationFt: 695, isRemote: true }, applyRemoteNote: true, mountainous: { value: false, source: "test" } });
    const lpv = p.altitudes.find((x) => x.found.feet === 1138); ok(lpv?.baseFt === 1219 && lpv.correctedFt === 1309, "R3 GRB corrected");
  }
  {
    const r = await run("05187IL35L.PDF", -20); const n = r.reading.remoteAltimeter;
    ok(n?.ident === "CKN" && n.adjust(1045, true, "S-ILS 35L") === 1107 && n.adjust(1200, false, "S-LOC 35L") === 1280, "KGFK CKN");
  }
  {
    const w = await run("05889RF.PDF", -20); ok(w.reading.snowflakeTempC === -21, "KASE snowflake");
    const c = await run("05889RF.PDF", -21); ok(c.plan.decision.scope === Scope.ALL && c.plan.decision.reasons[0].includes("snowflake"), "KASE cold");
    ok(w.plan.facts.highIntermediate.value === true, "KASE high intermediate");
  }
  {
    const r = await run("00048VD28R.PDF", -20);
    ok(r.plan.altitudes.filter((p) => p.found.feet === 6000 && p.found.kind === "CHARTED").every((p) => p.corrected), "KBIL 6000");
    ok(r.plan.altitudes.find((p) => p.found.feet === 4260)?.role === Role.INSIDE_FAF, "KBIL 4260");
  }
  { const r = await run("00048HIZLZ10L.PDF", -20); ok(r.reading.altitudes.length === 0, "outlined empty"); }
  assert.deepEqual(fails, []);
});
