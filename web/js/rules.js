// Which altitudes get corrected: AFMAN 11-202V3 Table 4.4, CENOR's rule, and the 14 CFR 95 Subpart B
// designated mountainous areas. Ported from Frostline's Kotlin core (rules/Policy.kt, rules/MountainousAreas.kt).

import { temp } from "./engine.js";

export const Scope = { NONE: "NONE", INSIDE_FAF_OR_BELOW_1000: "INSIDE_FAF_OR_BELOW_1000", ALL: "ALL" };

/** facts: { mountainous: {value, source}, highIntermediate: {value, source}, snowflakeTempC } */
export function decide(tempC, facts) {
  const t = temp(tempC);
  const snow = facts.snowflakeTempC;
  if (snow != null && tempC <= snow) {
    return { scope: Scope.ALL, reasons: [`${t} is at or below the chart's snowflake temperature (${temp(snow)}): correct all altitudes.`] };
  }
  if (tempC > 0) return { scope: Scope.NONE, reasons: [`${t} is warmer than 0°C: Table 4.4 requires no correction.`] };
  if (tempC <= -30) return { scope: Scope.ALL, reasons: [`${t} is at or below −30°C: correct all altitudes.`] };
  const reasons = [];
  if (facts.mountainous.value === true) reasons.push(`The approach is in a designated mountainous area (${facts.mountainous.source}).`);
  if (facts.highIntermediate.value === true) reasons.push(`A procedure turn or intermediate altitude is 3000 ft or more above the altimeter source (${facts.highIntermediate.source}).`);
  if (reasons.length) return { scope: Scope.ALL, reasons: [...reasons, "Correct all altitudes."] };
  const unknown = [];
  if (facts.mountainous.value == null) unknown.push("whether the approach is in a mountainous area");
  if (facts.highIntermediate.value == null) unknown.push("the procedure turn and intermediate altitudes");
  if (unknown.length) {
    return { scope: Scope.ALL, reasons: [
      `Frostline could not confirm ${unknown.join(" or ")}, so it corrects all altitudes, which always meets Table 4.4. Set it yourself to narrow this down.`] };
  }
  return { scope: Scope.INSIDE_FAF_OR_BELOW_1000, reasons: [
    `${t} on a typical approach: correct altitudes inside the FAF, and any altitude below 1000 ft above the altimeter source.`] };
}

/** CENOR: at 0°C or colder, every procedure altitude below the transition level, the MSA and the ESA. */
export function decideCenor(tempC) {
  const t = temp(tempC);
  if (tempC > 0) return { scope: Scope.NONE, reasons: [`${t} is warmer than 0°C: CENOR requires no correction.`] };
  return { scope: Scope.ALL, reasons: [
    `${t} is 0°C or colder: correct every procedure altitude below the transition level, the MSA and the emergency safe altitude.`,
    "Tell ATC the correction is applied, and the amount or the new altitude.",
  ] };
}

// Points are [lat, lon] in degrees, west negative, from the CFR's degrees and minutes. Where the CFR
// follows a border or shoreline the outline runs out over Canada, Mexico or the sea instead.
const EASTERN = {"outline": [[47.166667, -67.916667], [49.0, -67.916667], [49.0, -74.25], [45.0, -74.25], [44.333333, -75.5], [43.083333, -75.5], [42.95, -77.5], [42.866667, -78.7], [42.433333, -79.216667], [42.083333, -80.0], [40.833333, -80.0], [40.433333, -79.9], [38.416667, -81.766667], [36.0, -86.0], [33.616667, -86.75], [32.5, -86.416667], [33.366667, -85.0], [36.583333, -79.333333], [40.183333, -76.4], [41.4, -74.5], [41.716667, -72.666667], [42.216667, -72.733333], [43.2, -71.5], [43.75, -70.5], [45.0, -69.5]], "exceptions": [[[45.0, -73.433333], [44.533333, -73.066667], [42.85, -73.683333], [41.633333, -73.766667], [41.266667, -73.833333], [41.283333, -74.0], [41.416667, -73.966667], [41.433333, -74.016667], [41.616667, -73.966667], [42.683333, -73.916667], [43.033333, -76.25], [43.283333, -75.35], [42.983333, -74.716667], [42.866667, -73.883333], [44.5, -73.3], [45.0, -73.65]]]};
const WESTERN = {"outline": [[49.0, -108.0], [46.75, -104.0], [44.1, -103.25], [43.0, -103.25], [41.866667, -103.65], [35.183333, -103.65], [33.283333, -104.45], [32.283333, -104.233333], [29.8, -102.0], [25.0, -102.0], [25.0, -130.0], [50.0, -130.0], [50.0, -108.0]], "exceptions": [[[35.416667, -119.15], [35.483333, -118.966667], [36.816667, -119.616667], [38.5, -121.4], [39.5, -121.533333], [40.133333, -122.133333], [40.1, -122.333333], [39.083333, -122.2], [38.016667, -121.85], [37.616667, -121.2], [37.0, -120.966667], [36.233333, -120.183333]], [[49.0, -122.35], [48.566667, -122.35], [48.133333, -122.0], [47.2, -122.0], [46.983333, -122.216667], [46.866667, -122.266667], [46.833333, -122.666667], [46.583333, -122.8], [46.583333, -123.283333], [47.25, -123.283333], [47.683333, -122.9], [48.05, -122.8], [48.283333, -123.25], [49.0, -123.25]]]};
const ALASKA_EXCEPTIONS = [[[64.9, -147.0], [64.833333, -151.366667], [63.833333, -152.833333], [63.5, -152.5], [63.5, -151.5], [64.083333, -150.5], [64.333333, -149.0], [64.116667, -146.5], [63.883333, -146.0], [63.883333, -145.0], [64.15, -145.266667], [64.2, -146.0], [64.416667, -146.616667]], [[61.833333, -151.2], [61.4, -150.466667], [61.133333, -151.783333], [59.816667, -152.666667], [59.416667, -153.166667], [59.0, -153.166667], [59.55, -151.466667], [60.516667, -150.716667], [61.216667, -149.65], [61.616667, -149.25], [61.733333, -149.8], [62.383333, -149.9], [62.383333, -150.233333]], [[58.816667, -159.5], [59.666667, -157.0], [59.666667, -155.5], [59.833333, -154.833333], [59.583333, -154.666667], [58.95, -156.083333], [58.0, -156.333333], [57.0, -158.333333], [56.716667, -158.65], [56.45, -160.0]], [[63.466667, -161.5], [62.666667, -163.05], [62.083333, -162.633333], [61.85, -160.716667], [62.916667, -160.5], [63.0, -158.0], [61.75, -159.5], [61.566667, -159.25], [61.116667, -160.333333], [60.416667, -160.666667], [59.6, -161.816667], [59.6, -167.5], [63.466667, -167.5]], [[69.5, -170.0], [69.5, -156.0], [69.166667, -153.0], [69.166667, -149.0], [69.833333, -146.0], [69.833333, -145.0], [69.583333, -141.0], [73.0, -141.0], [73.0, -170.0]], [[67.333333, -144.0], [66.0, -143.0], [66.083333, -149.0], [66.75, -148.0], [67.0, -147.0]], [[56.5, -170.833333], [56.5, -169.25], [57.333333, -169.25], [57.333333, -170.833333]]];
const PUERTO_RICO = [[18.366667, -66.966667], [18.316667, -66.1], [18.333333, -65.833333], [18.333333, -65.7], [18.05, -65.866667], [18.033333, -65.85], [17.983333, -65.916667], [18.083333, -66.95], [18.183333, -67.116667]];

function contains(poly, lat, lon) {
  let inside = false;
  for (let i = 0, j = poly.length - 1; i < poly.length; j = i++) {
    const [alat, alon] = poly[i];
    const [blat, blon] = poly[j];
    if ((alat > lat) !== (blat > lat)) {
      const x = alon + ((lat - alat) / (blat - alat)) * (blon - alon);
      if (lon < x) inside = !inside;
    }
  }
  return inside;
}

/** Which designated mountainous area contains this point, or null if none. */
export function mountainousAreaAt(lat, lon) {
  if (lat > 51.0 && (lon < -129.5 || lon > 170.0)) {
    return ALASKA_EXCEPTIONS.some((p) => contains(p, lat, lon)) ? null : "Alaska (14 CFR 95.17)";
  }
  if (lat >= 18.5 && lat <= 22.5 && lon >= -160.0 && lon <= -154.5) return "Hawaii (14 CFR 95.19)";
  if (contains(PUERTO_RICO, lat, lon)) return "Puerto Rico (14 CFR 95.21)";
  for (const [name, a] of [["Eastern United States (14 CFR 95.13)", EASTERN], ["Western United States (14 CFR 95.15)", WESTERN]]) {
    if (contains(a.outline, lat, lon) && !a.exceptions.some((p) => contains(p, lat, lon))) return name;
  }
  return null;
}
