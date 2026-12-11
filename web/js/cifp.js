// FAA coded procedures (CIFP, ARINC 424-18) and the 28-day chart cycle. Ported from Frostline's
// Kotlin core (cifp/Cifp.kt, cifp/Cycle.kt, cifp/ProcedureMatcher.kt). Columns are ARINC's, from 1.

const DAY = 86400000;
const EPOCH = Date.UTC(2026, 0, 22); // cycle 2601

const pad2 = (n) => String(n).padStart(2, "0");
const isoDay = (ms) => new Date(ms).toISOString().slice(0, 10);

/** The 28-day cycle that starts on [effectiveMs] (UTC midnight). */
export class Cycle {
  constructor(effectiveMs) {
    this.effective = effectiveMs;
  }
  get expires() {
    return this.effective + 28 * DAY;
  }
  get effectiveDate() {
    return isoDay(this.effective);
  }
  get expiresDate() {
    return isoDay(this.expires);
  }
  /** "2612": the d-TPP folder name. */
  get ident() {
    const year = new Date(this.effective).getUTCFullYear();
    let first = this.effective;
    while (new Date(first - 28 * DAY).getUTCFullYear() === year) first -= 28 * DAY;
    const n = Math.round((this.effective - first) / (28 * DAY)) + 1;
    return pad2(year % 100) + pad2(n);
  }
  /** "261126": the date in the CIFP file name. */
  get cifpDate() {
    const d = new Date(this.effective);
    return pad2(d.getUTCFullYear() % 100) + pad2(d.getUTCMonth() + 1) + pad2(d.getUTCDate());
  }
  get tppBase() {
    return `https://aeronav.faa.gov/d-tpp/${this.ident}/`;
  }
  get metafileUrl() {
    return `${this.tppBase}xml_data/d-tpp_Metafile.xml`;
  }
  get cifpUrl() {
    return `https://aeronav.faa.gov/Upload_313-d/cifp/CIFP_${this.cifpDate}.zip`;
  }
  chartUrl(pdf) {
    return this.tppBase + pdf;
  }
  next() {
    return new Cycle(this.effective + 28 * DAY);
  }
  /** The cycle in effect on a date (a day's precision; charts change at 0901Z). */
  static on(date = new Date()) {
    const day = Date.UTC(date.getUTCFullYear(), date.getUTCMonth(), date.getUTCDate());
    const n = Math.floor((day - EPOCH) / (28 * DAY));
    return new Cycle(EPOCH + 28 * DAY * n);
  }
}

export const Segment = {
  INITIAL: "Initial approach",
  PROCEDURE_TURN: "Procedure turn",
  INTERMEDIATE: "Intermediate",
  FINAL_APPROACH_FIX: "Final approach fix",
  FINAL: "Inside the FAF",
  MISSED: "Missed approach",
};

function col(line, from, to = from) {
  return line.padEnd(to).substring(from - 1, to);
}

export function parseAltitude(s) {
  const t = s.trim();
  if (!t) return null;
  if (t.startsWith("FL")) {
    const n = parseInt(t.slice(2), 10);
    return Number.isNaN(n) ? null : n * 100;
  }
  return /^-?\d+$/.test(t) ? parseInt(t, 10) : null;
}

const isPrimary = (c) => c === "0" || c === "1";

function parseLat(s) {
  const v = +s.substring(1, 3) + +s.substring(3, 5) / 60 + +s.substring(5, 9) / 100 / 3600;
  return s[0] === "S" ? -v : v;
}

function parseLon(s) {
  const v = +s.substring(1, 4) + +s.substring(4, 6) / 60 + +s.substring(6, 10) / 100 / 3600;
  return s[0] === "W" ? -v : v;
}

/** Lines of the CIFP that belong to one airport (section P). */
export const isAirportLine = (line) => line.length >= 13 && line[0] === "S" && line[4] === "P" && line[5] === " ";
export const airportIdent = (line) => line.substring(6, 10).trim();

function makeLeg(l) {
  const description = col(l, 40, 43);
  const pathTerminator = col(l, 48, 49);
  const leg = {
    routeType: col(l, 20),
    transition: col(l, 21, 25).trim(),
    sequence: parseInt(col(l, 27, 29), 10) || 0,
    fix: col(l, 30, 34).trim(),
    description,
    pathTerminator,
    altitudeDescriptor: col(l, 83),
    altitude1: parseAltitude(col(l, 85, 89)),
    altitude2: parseAltitude(col(l, 90, 94)),
  };
  leg.isFaf = description[3] === "F";
  leg.isMissedApproachPoint = description[3] === "M";
  leg.startsMissedApproach = description[2] === "M";
  leg.isProcedureTurn = pathTerminator === "PI" || pathTerminator === "HF";
  const d = leg.altitudeDescriptor;
  // The minimum a chart shows: B and C put the floor in altitude 2; '-' and 'Y' are ceilings.
  leg.chartedMinimum = d === "-" || d === "Y" ? null : d === "B" || d === "C" ? leg.altitude2 : leg.altitude1;
  leg.chartedMaximum = d === "-" || d === "Y" || d === "B" ? leg.altitude1 : null;
  return leg;
}

function parseMsa(l) {
  const sectors = [];
  for (let i = 0; i < 7; i++) {
    const start = 43 + i * 11;
    const s = col(l, start, start + 10);
    if (!s.trim()) continue;
    const from = parseInt(s.substring(0, 3), 10);
    const to = parseInt(s.substring(3, 6), 10);
    const alt = parseInt(s.substring(6, 9), 10);
    if ([from, to, alt].some(Number.isNaN)) continue;
    sectors.push({ fromBearing: from, toBearing: to, altitudeFt: alt * 100, radiusNm: parseInt(s.substring(9, 11), 10) || 25 });
  }
  if (!sectors.length) return null;
  return { center: col(l, 14, 18).trim(), sectors };
}

/** Parses one airport's CIFP lines: { icao, name, lat, lon, elevationFt, runways, approaches, msas }. */
export function parseAirport(lines) {
  const header = lines.find((l) => col(l, 13) === "A");
  if (!header) return null;
  const runways = lines
    .filter((l) => col(l, 13) === "G" && isPrimary(col(l, 39)))
    .map((l) => ({ id: col(l, 14, 18).trim(), thresholdElevationFt: parseAltitude(col(l, 67, 71)) }))
    .filter((r) => r.thresholdElevationFt != null);
  const byId = new Map();
  for (const l of lines) {
    if (col(l, 13) !== "F" || !isPrimary(col(l, 39))) continue;
    const id = col(l, 14, 19).trim();
    if (!byId.has(id)) byId.set(id, []);
    byId.get(id).push(makeLeg(l));
  }
  const approaches = [...byId].map(([id, legs]) => makeApproach(id, legs));
  const msas = lines.filter((l) => col(l, 13) === "S" && isPrimary(col(l, 39))).map(parseMsa).filter(Boolean);
  return {
    icao: col(header, 7, 10).trim(),
    name: col(header, 94, 123).trim(),
    lat: parseLat(col(header, 33, 41)),
    lon: parseLon(col(header, 42, 51)),
    elevationFt: parseInt(col(header, 57, 61), 10),
    runways,
    approaches,
    msas,
  };
}

/** "I03" -> ["03", null]; "R28RY" -> ["28R", "Y"]; "VOR-A" -> [null, "A"]. */
export function parseApproachId(id) {
  const dash = id.indexOf("-");
  if (dash >= 0) {
    const v = id.substring(dash + 1).match(/[A-Z]/);
    return [null, v ? v[0] : null];
  }
  const m = id.trim().match(/^.(\d{2}[LRC]?)([A-Z])?/);
  if (!m) return [null, null];
  return [m[1], m[2] || null];
}

function makeApproach(id, legs) {
  const finalLeg = legs.find((l) => l.routeType !== "A" && l.routeType !== "Z");
  const [runway, variant] = parseApproachId(id);
  return {
    id,
    legs,
    finalRouteType: finalLeg ? finalLeg.routeType : id[0],
    runway,
    variant,
    altitudes: () => codedAltitudes(id, legs),
  };
}

/** Every coded altitude with the segment it belongs to. */
function codedAltitudes(id, legs) {
  const out = [];
  const groups = new Map();
  for (const leg of legs) {
    const key = leg.routeType + "\u0000" + leg.transition;
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key).push(leg);
  }
  const toCoded = (leg, segment, transition) => {
    const min = leg.chartedMinimum;
    const max = leg.chartedMaximum;
    if (min == null && max == null) return;
    out.push({ feet: min ?? max, isMaximum: min == null, segment, fix: leg.fix, transition, approachId: id });
  };
  for (const [key, routeLegs] of groups) {
    const [route, transition] = key.split("\u0000");
    if (route === "A") {
      for (const leg of routeLegs) toCoded(leg, leg.isProcedureTurn ? Segment.PROCEDURE_TURN : Segment.INITIAL, transition);
      continue;
    }
    let phase = Segment.INTERMEDIATE;
    for (const leg of [...routeLegs].sort((a, b) => a.sequence - b.sequence)) {
      if (leg.startsMissedApproach) phase = Segment.MISSED;
      let segment;
      if (phase === Segment.MISSED) segment = Segment.MISSED;
      else if (leg.isFaf) segment = Segment.FINAL_APPROACH_FIX;
      else if (leg.isMissedApproachPoint) segment = null; // threshold crossing height, not charted
      else if (leg.isProcedureTurn) segment = Segment.PROCEDURE_TURN;
      else segment = phase;
      if (leg.isFaf) phase = Segment.FINAL;
      if (segment) toCoded(leg, segment, transition);
    }
  }
  return out;
}

// --- Chart title -> coded approaches ---------------------------------------------------------------

const KEYWORD_TYPES = [
  [/\bLOC\s+BC\b/, ["B"]],
  [/\bILS\b/, ["I"]],
  [/\bLDA\b/, ["X"]],
  [/\bSDF\b/, ["U"]],
  [/\bGLS\b/, ["J"]],
  [/\bLOC(?!\s+BC)\b/, ["L"]],
  [/RNAV\s*\(RNP\)/, ["H"]],
  [/RNAV\s*\(GPS\)|\bRNAV\b/, ["R"]],
  [/^GPS\b|\bOR\s+GPS\b/, ["P", "R"]],
  [/\bVOR\/DME\b/, ["D", "S", "V"]],
  [/\bVOR(?!\/)\b/, ["V", "S", "D"]],
  [/\bTACAN\b/, ["T"]],
  [/\bNDB\/DME\b/, ["Q"]],
  [/\bNDB(?!\/)\b/, ["N", "Q"]],
];

export function normalizeRunway(r) {
  const digits = r.match(/^\d*/)[0];
  return digits.padStart(2, "0") + r.slice(digits.length);
}

/** The coded approaches behind a d-TPP chart title, e.g. "ILS OR LOC RWY 03" -> I03 and L03. */
export function matchApproaches(chartTitle, approaches) {
  const title = chartTitle.toUpperCase().replace(/\s+/g, " ").trim();
  if (title.startsWith("HI-") || /\bCOPTER\b/.test(title)) return [];
  const types = new Set(KEYWORD_TYPES.filter(([re]) => re.test(title)).flatMap(([, t]) => t));
  if (!types.size) return [];
  const rwy = title.match(/\bRWY\s+(\d{1,2}[LRC]?)\b/);
  const runway = rwy ? normalizeRunway(rwy[1]) : null;
  const v = title.match(/\s([W-Z])\s+(?:OR\s|RWY)/);
  const variant = v ? v[1] : null;
  const c = runway == null ? title.match(/-([A-Z])$/) : null;
  const circling = c ? c[1] : null;
  return approaches.filter((a) => {
    if (!types.has(a.finalRouteType)) return false;
    if (runway != null) return a.runway === runway && a.variant === variant;
    if (circling != null) return a.runway == null && a.variant === circling;
    return false;
  });
}
