// Puts an approach together: the coded altitudes, the minimums the pilot enters from the chart,
// what Table 4.4 (or CENOR) requires, and the corrected value for each. Follows Frostline's
// Planner (core/.../plan/Planner.kt); the web version has no chart reading, so the altitudes
// come from the FAA coded data and from what the pilot types in.

import { calculate, ft, Method } from "./engine.js";
import { Segment } from "./cifp.js";
import { decide, decideCenor, Scope } from "./rules.js";

export const Role = {
  MINIMUM: "Minimums",
  INSIDE_FAF: "Inside the FAF",
  FINAL_APPROACH_FIX: "Final approach fix",
  INTERMEDIATE: "Intermediate",
  PROCEDURE_TURN: "Procedure turn",
  INITIAL: "Initial approach",
  MISSED: "Missed approach",
  MSA: "Minimum safe altitude",
  EMERGENCY_SAFE: "Emergency safe altitude",
  UNKNOWN: "Not in coded data",
};

// When one value is coded in several segments, the most demanding one decides.
const BY_SEGMENT = [
  [Segment.FINAL, Role.INSIDE_FAF],
  [Segment.FINAL_APPROACH_FIX, Role.FINAL_APPROACH_FIX],
  [Segment.INTERMEDIATE, Role.INTERMEDIATE],
  [Segment.PROCEDURE_TURN, Role.PROCEDURE_TURN],
  [Segment.INITIAL, Role.INITIAL],
  [Segment.MISSED, Role.MISSED],
];

/** The MSAs a chart most likely shows: those centred on a fix of the approach, else all of them. */
export function relevantMsas(approaches, msas) {
  const fixes = new Set(approaches.flatMap((a) => a.legs.map((l) => l.fix)));
  const centred = msas.filter((m) => fixes.has(m.center));
  return centred.length ? centred : msas;
}

/** Whether a procedure turn or intermediate altitude is 3000 ft or more above the source. */
export function highIntermediateFact(coded, hasCoded, sourceElev) {
  if (!hasCoded) return { value: null, source: "no coded data for this chart" };
  const high = coded
    .filter((c) => (c.segment === Segment.INTERMEDIATE || c.segment === Segment.PROCEDURE_TURN) && !c.isMaximum)
    .sort((a, b) => b.feet - a.feet)[0];
  if (!high) return { value: false, source: "CIFP: no procedure turn or intermediate altitude" };
  return {
    value: high.feet - sourceElev >= 3000,
    source: `CIFP: ${high.segment.toLowerCase()} ${ft(high.feet)} at ${high.fix} is ${ft(high.feet - sourceElev)} ft above the source`,
  };
}

/**
 * input: {
 *   tempC, method, sourceElevationFt, cenor (bool),
 *   approaches, msas, mountainous: {value, source},
 *   mountainousOverride, highIntermediateOverride, snowflakeTempC,
 *   minimums: [{ label, feet }], extra: [{ label, feet, emergencySafe }]
 * }
 */
export function plan(input) {
  const coded = input.approaches.flatMap((a) => a.altitudes());
  const hasCoded = input.approaches.length > 0;
  const sourceElev = input.sourceElevationFt;

  const facts = {
    mountainous: input.mountainousOverride != null ? { value: input.mountainousOverride, source: "set by you" } : input.mountainous,
    highIntermediate: input.highIntermediateOverride != null
      ? { value: input.highIntermediateOverride, source: "set by you" }
      : highIntermediateFact(coded, hasCoded, sourceElev),
    snowflakeTempC: input.snowflakeTempC,
  };
  const decision = input.cenor ? decideCenor(input.tempC) : decide(input.tempC, facts);

  const items = [];
  for (const m of input.minimums) items.push({ feet: m.feet, label: m.label, role: Role.MINIMUM, where: [], isMaximum: false });

  const byValue = new Map();
  for (const c of coded) {
    if (!byValue.has(c.feet)) byValue.set(c.feet, []);
    byValue.get(c.feet).push(c);
  }
  for (const [feet, list] of [...byValue].sort((a, b) => b[0] - a[0])) {
    const segments = new Set(list.map((c) => c.segment));
    const role = (BY_SEGMENT.find(([s]) => segments.has(s)) || [null, Role.UNKNOWN])[1];
    const where = [...new Set(list.map((c) => (c.transition && c.transition !== c.fix && c.segment !== Segment.MISSED ? `${c.fix} (${c.transition})` : c.fix)).filter(Boolean))];
    items.push({ feet, label: null, role, where, isMaximum: list.every((c) => c.isMaximum) });
  }

  for (const m of relevantMsas(input.approaches, input.msas)) {
    for (const s of m.sectors) {
      if (items.some((i) => i.role === Role.MSA && i.feet === s.altitudeFt)) continue;
      items.push({ feet: s.altitudeFt, label: null, role: Role.MSA, where: [`MSA ${m.center}, ${String(s.fromBearing).padStart(3, "0")}°–${String(s.toBearing).padStart(3, "0")}°`], isMaximum: false });
    }
  }

  for (const e of input.extra) {
    const matches = byValue.get(e.feet);
    let role = Role.UNKNOWN;
    if (e.emergencySafe) role = Role.EMERGENCY_SAFE;
    else if (matches) {
      const segs = new Set(matches.map((c) => c.segment));
      role = (BY_SEGMENT.find(([s]) => segs.has(s)) || [null, Role.UNKNOWN])[1];
    }
    items.push({ feet: e.feet, label: e.label, role, where: [], isMaximum: false });
  }

  const altitudes = items.map((item) => planned(item, decision.scope, input));
  const warnings = [];
  if (!hasCoded && !input.cenor) warnings.push("This chart has no FAA coded data (CIFP). Enter the altitudes from the chart below.");
  return { facts, decision, altitudes, hasCoded, warnings };
}

function planned(item, scope, input) {
  const height = item.feet - input.sourceElevationFt;
  const skip = (why) => ({ ...item, calculation: null, why, adviseAtc: false, corrected: false });
  if (item.isMaximum && item.role !== Role.MINIMUM) {
    return skip("An \"at or below\" ceiling: not corrected. Coordinate with ATC if you must fly it.");
  }
  if (scope === Scope.NONE) return skip("No correction required at this temperature.");
  if (scope === Scope.INSIDE_FAF_OR_BELOW_1000) {
    const inside = item.role === Role.MINIMUM || item.role === Role.INSIDE_FAF;
    if (!inside && height >= 1000 && item.role !== Role.UNKNOWN) {
      return skip(`${item.role}, ${ft(height)} ft above the source: not required at this temperature.`);
    }
  }
  const method = input.cenor ? Method.CENOR : input.method;
  const calc = calculate({ tempC: input.tempC, sourceElevationFt: input.sourceElevationFt, publishedFt: item.feet, method, isMinimum: item.role === Role.MINIMUM });
  let why;
  if (input.cenor) why = "CENOR: all altitudes are corrected.";
  else if (scope === Scope.ALL) why = "All altitudes are corrected.";
  else if (item.role === Role.MINIMUM || item.role === Role.INSIDE_FAF) why = "Inside the FAF.";
  else if (height < 1000) why = "Less than 1000 ft above the altimeter source.";
  else why = "Segment not known from coded data, so corrected to be safe.";
  // AFMAN 4.51.5: tell ATC about corrections outside the final segment. CENOR: whenever applied.
  const adviseAtc = calc.correctionFt > 0 && item.role !== Role.MINIMUM && (input.cenor || item.role !== Role.INSIDE_FAF);
  return { ...item, calculation: calc, why, adviseAtc, corrected: calc.correctionFt > 0 && !calc.problem };
}
