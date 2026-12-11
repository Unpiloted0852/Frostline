// The chart side of Frostline's Planner (core/.../plan/Planner.kt): what the chart says, what the
// CIFP codes, what Table 4.4 requires, and the corrected value for each altitude read off the chart.

import { calculate, ft, Method } from "../engine.js";
import { Segment } from "../cifp.js";
import { decide, decideCenor, Scope } from "../rules.js";
import { highIntermediateFact } from "../plan.js";
import { AltitudeKind } from "./reader.js";

export const ChartRole = Object.freeze({
  MINIMUM: "Minimums",
  INSIDE_FAF: "Inside the FAF",
  FINAL_APPROACH_FIX: "Final approach fix",
  INTERMEDIATE: "Intermediate",
  PROCEDURE_TURN: "Procedure turn",
  INITIAL: "Initial approach",
  MISSED: "Missed approach",
  MSA: "Minimum safe altitude",
  EMERGENCY_SAFE: "Emergency safe altitude",
  NOTE: "Note",
  CHARTED: "Chart altitude",
  UNKNOWN: "Not in coded data",
});
const R = ChartRole;

const BY_SEGMENT = [
  [Segment.FINAL, R.INSIDE_FAF],
  [Segment.FINAL_APPROACH_FIX, R.FINAL_APPROACH_FIX],
  [Segment.INTERMEDIATE, R.INTERMEDIATE],
  [Segment.PROCEDURE_TURN, R.PROCEDURE_TURN],
  [Segment.INITIAL, R.INITIAL],
  [Segment.MISSED, R.MISSED],
];

/**
 * input: { tempC, method, source: {name, elevationFt, isRemote}, applyRemoteNote, mountainous: {value, source},
 *   mountainousOverride, highIntermediateOverride, cenor }
 */
export function planChart(reading, approaches, msas, input) {
  const coded = approaches.flatMap((a) => a.altitudes());
  const hasCoded = approaches.length > 0;
  const sourceElev = input.source.elevationFt;
  const facts = {
    mountainous: input.mountainousOverride != null ? { value: input.mountainousOverride, source: "set by you" } : input.mountainous,
    highIntermediate: input.highIntermediateOverride != null
      ? { value: input.highIntermediateOverride, source: "set by you" }
      : highIntermediateFact(coded, hasCoded, sourceElev),
    snowflakeTempC: reading.snowflakeTempC,
  };
  const cenor = !!input.cenor;
  const decision = cenor ? decideCenor(input.tempC) : decide(input.tempC, facts);

  const msaValues = new Set([...matchingMsas(reading, msas).flatMap((m) => m.sectors.map((s) => s.altitudeFt)), ...reading.msaFt]);
  const warnings = [];
  if (!hasCoded && !cenor) warnings.push("This chart has no FAA coded data (CIFP), so every altitude was read from the chart itself. Check the list against the chart.");

  const note = reading.remoteAltimeter;
  const seen = new Set();
  const altitudes = [];
  for (const a of reading.altitudes) {
    const key = `${a.feet}|${Math.trunc(a.box.x)}|${Math.trunc(a.box.y)}`;
    if (seen.has(key)) continue;
    seen.add(key);
    let role = roleOf(a, coded, msaValues);
    if (cenor && role === R.UNKNOWN) role = R.CHARTED;
    let base = a.feet;
    if (input.applyRemoteNote && note) {
      if (a.kind === AltitudeKind.DECISION_ALTITUDE) base = note.adjust(a.feet, true, a.minimumsLine) ?? a.feet;
      else if (a.kind === AltitudeKind.MINIMUM_DESCENT_ALTITUDE) base = note.adjust(a.feet, false, a.minimumsLine) ?? a.feet;
    }
    const ta = reading.transitionAltitudeFt;
    if (cenor && ta != null && base > ta && role !== R.MSA && role !== R.EMERGENCY_SAFE && role !== R.MINIMUM) {
      altitudes.push(made(a, role, base, null, `Above the transition altitude (TA ${ft(ta)}): CENOR corrects altitudes below the transition level.`, false));
    } else altitudes.push(plannedAltitude(a, role, base, coded, decision.scope, input));
  }
  return { input, facts, decision, altitudes, hasCodedData: hasCoded, warnings };
}

function made(found, role, baseFt, calculation, why, adviseAtc) {
  const corrected = calculation != null && calculation.correctionFt > 0;
  return { found, role, baseFt, calculation, why, adviseAtc, corrected, correctedFt: calculation ? calculation.correctedFt : null };
}

function plannedAltitude(a, role, base, coded, scope, input) {
  const codedHere = coded.filter((c) => c.feet === a.feet);
  const isMaximum = role !== R.MINIMUM && (codedHere.length ? codedHere.every((c) => c.isMaximum) : a.isCeiling);
  const height = base - input.source.elevationFt;
  const skip = (why) => made(a, role, base, null, why, false);
  if (isMaximum) return skip("An \"at or below\" ceiling: not corrected. Coordinate with ATC if you must fly it.");
  if (scope === Scope.NONE) return skip("No correction required at this temperature.");
  if (scope === Scope.INSIDE_FAF_OR_BELOW_1000) {
    const inside = role === R.MINIMUM || role === R.INSIDE_FAF;
    if (!inside && height >= 1000 && role !== R.UNKNOWN && role !== R.NOTE) {
      return skip(`${role}, ${ft(height)} ft above the source: not required at this temperature.`);
    }
  }
  const cenor = !!input.cenor;
  const method = cenor ? Method.CENOR : input.method;
  const calc = calculate({ tempC: input.tempC, sourceElevationFt: input.source.elevationFt, publishedFt: base, method, isMinimum: role === R.MINIMUM });
  let why;
  if (cenor) why = "CENOR: all altitudes are corrected.";
  else if (scope === Scope.ALL) why = "All altitudes are corrected.";
  else if (role === R.MINIMUM || role === R.INSIDE_FAF) why = "Inside the FAF.";
  else if (height < 1000) why = "Less than 1000 ft above the altimeter source.";
  else why = "Segment not known from coded data, so corrected to be safe.";
  const advise = calc.correctionFt > 0 && role !== R.MINIMUM && (cenor || role !== R.INSIDE_FAF);
  return made(a, role, base, calc, why, advise);
}

function roleOf(a, coded, msaValues) {
  if (a.kind === AltitudeKind.DECISION_ALTITUDE || a.kind === AltitudeKind.MINIMUM_DESCENT_ALTITUDE) return R.MINIMUM;
  if (a.kind === AltitudeKind.EMERGENCY_SAFE) return R.EMERGENCY_SAFE;
  const matches = new Set(coded.filter((c) => c.feet === a.feet).map((c) => c.segment));
  if (a.kind === AltitudeKind.NOTE) return matches.has(Segment.MISSED) ? R.MISSED : R.NOTE;
  const hit = BY_SEGMENT.find(([s]) => matches.has(s));
  if (hit) return hit[1];
  if (msaValues.has(a.feet)) return R.MSA;
  return R.UNKNOWN;
}

function matchingMsas(reading, msas) {
  const values = new Set(reading.altitudes.filter((a) => a.kind === AltitudeKind.CHARTED).map((a) => a.feet));
  return msas.filter((m) => m.sectors.every((s) => values.has(s.altitudeFt)));
}
