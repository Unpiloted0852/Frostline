// The Kotlin engine tests (core/src/test/.../EngineTest.kt, CenorTest.kt), run against the web port.
// node --test web/test

import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { calculate, FihTable, IcaoFormula, CenorTable, roundUpTo10, Method } from "../js/engine.js";
import { Cycle, parseAirport, matchApproaches, Segment } from "../js/cifp.js";
import { mountainousAreaAt, decide, Scope } from "../js/rules.js";
import { plan, Role } from "../js/plan.js";

const near = (a, b, tol, msg) => assert.ok(Math.abs(a - b) <= tol, `${msg ?? ""} ${a} vs ${b}`);

test("FIH chart grows with height and cold", () => {
  for (const t of FihTable.temperatures) {
    const row = FihTable.heights.map((h) => FihTable.value(t, h));
    assert.deepEqual([...row].sort((a, b) => a - b), row);
  }
  for (const h of FihTable.heights) {
    const c = FihTable.temperatures.map((t) => FihTable.value(t, h));
    assert.deepEqual([...c].sort((a, b) => a - b), c);
  }
});

test("colder row between rows", () => {
  assert.equal(FihTable.rowFor(-20), -20);
  assert.equal(FihTable.rowFor(-21), -25);
  assert.equal(FihTable.rowFor(-24), -25);
  assert.equal(FihTable.rowFor(-1), -5);
});

test("AFMAN KNID worked example", () => {
  const corrected = (p) => p + FihTable.lookup(-20, p - 2241).correction;
  assert.equal(corrected(6500), 7120);
  assert.deepEqual(FihTable.lookup(-20, 4259).parts.map((p) => p.portion), [4000, 259]);
  assert.equal(corrected(3700), 3910);
  assert.equal(corrected(2720), 2790);
  assert.equal(corrected(10200), 11330);
  assert.equal(corrected(8000), 8830);
  assert.equal(corrected(16500), 18540);
});

test("FIH Grand Forks and chart edges", () => {
  assert.equal(FihTable.lookup(-25, 389).correction, 70);
  assert.equal(FihTable.lookup(-25, 569).correction, 100);
  assert.equal(FihTable.lookup(-20, 1).correction, 30);
  assert.equal(FihTable.lookup(-20, 5000).correction, 710);
  assert.equal(FihTable.lookup(-20, 5001).correction, 740);
  assert.equal(FihTable.lookup(-20, 3000).correction, 420);
  assert.equal(FihTable.lookup(-20, 3001).correction, 450);
  assert.equal(FihTable.lookup(-20, 0).correction, 0);
});

test("ICAO formula matches the chart and EUROCONTROL", () => {
  const exact = (t, e, h) => IcaoFormula.correction(t, e, h).exactFeet;
  near(exact(-50, 0, 5000), 1500, 1);
  near(exact(-20, 0, 3000), 420, 1);
  for (const t of FihTable.temperatures) for (const h of FihTable.heights) {
    const d = FihTable.value(t, h) - exact(t, 0, h);
    assert.ok(d >= -3 && d <= 10.5, `${t} ${h}`);
  }
  for (const [t, h, p] of [[0, 500, 24], [0, 3000, 144], [0, 7000, 341], [-12, 7000, 687], [-6, 4000, 288]]) {
    const d = exact(t, 1000, h) - p;
    assert.ok(d >= -0.5 && d <= 5, `${t} ${h}`);
  }
  assert.equal(exact(15, 0, 3000), 0);
  assert.equal(exact(0, 8000, 3000), 0);
  near(exact(-20, 2241, 4259), 524, 1);
});

test("calculator", () => {
  const c = calculate({ tempC: -20, sourceElevationFt: 2241, publishedFt: 6500, method: Method.FIH_TABLE });
  assert.equal(c.heightAboveSourceFt, 4259);
  assert.equal(c.correctionFt, 620);
  assert.equal(c.correctedFt, 7120);
  assert.ok(c.steps.some((s) => s.includes("4,000 + 259") && s.includes("570") && s.includes("50")), c.steps.join("\n"));
  const f = calculate({ tempC: -20, sourceElevationFt: 2241, publishedFt: 6500, method: Method.ICAO_FORMULA });
  assert.equal(f.correctionFt, 530);
  assert.equal(f.correctedFt, 7030);
  assert.ok(calculate({ tempC: -51, sourceElevationFt: 0, publishedFt: 3000, method: Method.FIH_TABLE }).problem);
  assert.equal(calculate({ tempC: 5, sourceElevationFt: 0, publishedFt: 3000, method: Method.FIH_TABLE }).correctionFt, 0);
  assert.ok(calculate({ tempC: -51, sourceElevationFt: 0, publishedFt: 3000, method: Method.ICAO_FORMULA }).correctionFt > 0);
  assert.equal(calculate({ tempC: -30, sourceElevationFt: 5000, publishedFt: 4800, method: Method.FIH_TABLE }).correctionFt, 0);
  assert.equal(roundUpTo10(523.97), 530);
  assert.equal(roundUpTo10(520), 520);
  assert.equal(roundUpTo10(0.2), 10);
});

test("CENOR table and Bardufoss worked example", () => {
  CenorTable.temps.forEach((t, r) => CenorTable.heights.forEach((h, c) => near(CenorTable.lookup(t, 0, h).correction, CenorTable.cell(r, c), 1e-9)));
  near(CenorTable.lookup(-35, 0, 4750).correction, 1025, 1e-9);
  assert.ok(CenorTable.lookup(-51, 0, 1000).offChart);
  assert.ok(CenorTable.lookup(-20, 0, 8100).offChart);
  for (const [p, corr, flown] of [[6000, 1100, 7100], [4900, 880, 5800], [4000, 720, 4800], [3100, 540, 3700], [1900, 320, 2300]]) {
    const c = calculate({ tempC: -30, sourceElevationFt: 252, publishedFt: p, method: Method.CENOR });
    assert.equal(c.correctionFt, corr, `${p}`);
    assert.equal(c.correctedFt, flown, `${p}`);
  }
  const mda = calculate({ tempC: -30, sourceElevationFt: 252, publishedFt: 1420, method: Method.CENOR, isMinimum: true });
  assert.equal(mda.correctionFt, 240);
  assert.equal(mda.correctedFt, 1660);
  assert.equal(calculate({ tempC: 1, sourceElevationFt: 252, publishedFt: 4000, method: Method.CENOR }).correctionFt, 0);
  assert.ok(calculate({ tempC: 0, sourceElevationFt: 252, publishedFt: 4000, method: Method.CENOR }).correctionFt > 0);
});

test("cycle idents and urls", () => {
  const c = Cycle.on(new Date(Date.UTC(2026, 11, 7)));
  assert.equal(c.ident, "2612");
  assert.equal(c.cifpDate, "261126");
  assert.equal(c.cifpUrl, "https://aeronav.faa.gov/Upload_313-d/cifp/CIFP_261126.zip");
  assert.equal(c.next().ident, "2613");
  assert.equal(c.next().next().ident, "2701");
  assert.equal(Cycle.on(new Date(Date.UTC(2026, 0, 22))).ident, "2601");
  assert.equal(Cycle.on(new Date(Date.UTC(2026, 0, 21))).ident, "2513");
});

const sample = readFileSync(new URL("../../core/src/test/resources/cifp/sample.txt", import.meta.url), "latin1").split("\n").filter(Boolean);
const airport = (id) => parseAirport(sample.filter((l) => l.substring(6, 10).trim() === id));

test("CIFP: Aspen is mountainous, coded approaches match chart titles", () => {
  const ase = airport("KASE");
  assert.equal(ase.icao, "KASE");
  assert.ok(ase.elevationFt > 7000);
  assert.equal(mountainousAreaAt(ase.lat, ase.lon), "Western United States (14 CFR 95.15)");
  assert.ok(ase.approaches.length > 0);
  const atw = airport("KATW");
  assert.equal(mountainousAreaAt(atw.lat, atw.lon), null);
  const pa = airport("PAPG");
  assert.ok(pa && mountainousAreaAt(pa.lat, pa.lon)?.startsWith("Alaska"));
});

test("CIFP plan for every sample approach holds together", () => {
  for (const id of ["KASE", "KATW", "KBIL", "KCKN", "KGFK", "KGRB", "KNID", "PAPG"]) {
    const a = airport(id);
    for (const ap of a.approaches) {
      const alts = ap.altitudes();
      assert.ok(alts.every((x) => Number.isInteger(x.feet) && Object.values(Segment).includes(x.segment)), `${id} ${ap.id}`);
      const p = plan({
        tempC: -20, method: Method.FIH_TABLE, sourceElevationFt: a.elevationFt, cenor: false,
        approaches: [ap], msas: a.msas, mountainous: { value: mountainousAreaAt(a.lat, a.lon) != null, source: "test" },
        snowflakeTempC: null, minimums: [{ label: "DA", feet: a.elevationFt + 250 }], extra: [],
      });
      assert.ok(p.altitudes.length > 0);
      assert.equal(p.altitudes[0].role, Role.MINIMUM);
      assert.ok(p.altitudes[0].corrected);
    }
  }
});

test("chart titles find their coded approaches", () => {
  const gfk = airport("KGFK");
  assert.deepEqual(matchApproaches("RNAV (GPS) RWY 35L", gfk.approaches).map((a) => a.id), ["R35L"]);
  assert.deepEqual(matchApproaches("ILS OR LOC RWY 35L", gfk.approaches), []);
  assert.deepEqual(matchApproaches("RNAV (GPS)-F", airport("KASE").approaches).map((a) => a.id), ["RNV-F"]);
  assert.deepEqual(matchApproaches("HI-TACAN RWY 32", gfk.approaches), []);
});

test("Table 4.4: typical approach at -20", () => {
  const d = decide(-20, { mountainous: { value: false, source: "" }, highIntermediate: { value: false, source: "" }, snowflakeTempC: null });
  assert.equal(d.scope, Scope.INSIDE_FAF_OR_BELOW_1000);
  assert.equal(decide(-30, { mountainous: { value: false }, highIntermediate: { value: false } }).scope, Scope.ALL);
  assert.equal(decide(1, { mountainous: { value: true }, highIntermediate: { value: true } }).scope, Scope.NONE);
  assert.equal(decide(-5, { mountainous: { value: false }, highIntermediate: { value: false }, snowflakeTempC: -3 }).scope, Scope.ALL);
});
