// Cold temperature altitude corrections: a line-for-line port of Frostline's Kotlin engine
// (core/src/main/kotlin/dev/frostline/core/engine). Keep the two in step.

export const Method = {
  FIH_TABLE: "FIH_TABLE",
  ICAO_FORMULA: "ICAO_FORMULA",
  CENOR: "CENOR",
};

export const METHOD_LABEL = {
  FIH_TABLE: "FIH table",
  ICAO_FORMULA: "ICAO formula",
  CENOR: "CENOR",
};

export function ft(value) {
  const s = Math.abs(value).toLocaleString("en-US");
  return value < 0 ? "−" + s : s;
}

export function temp(c) {
  return c < 0 ? `−${-c}°C` : `${c}°C`;
}

const f1 = (v) => v.toFixed(1);
const f2 = (v) => v.toFixed(2);
const tempD = (c) => (c < 0 ? `−${f1(-c)}°C` : `${f1(c)}°C`);

export function roundUpTo(feet, step) {
  return Math.ceil(feet / step - 1e-9) * step;
}

/** AFMAN 11-202V3 para 4.52.1: corrections are rounded up to the nearest 10 ft. */
export function roundUpTo10(feet) {
  return Math.ceil(feet / 10 - 1e-9) * 10;
}

// --- DoD FIH temperature correction chart ----------------------------------------------------

export const FihTable = {
  heights: [200, 300, 400, 500, 600, 700, 800, 900, 1000, 1300, 1500, 1800, 2000, 2300, 3000, 4000, 5000],
  temperatures: [0, -5, -10, -15, -20, -25, -30, -35, -40, -45, -50],
  rows: [
    [20, 20, 30, 30, 40, 40, 50, 50, 60, 80, 90, 100, 120, 130, 170, 230, 280],
    [20, 30, 30, 40, 50, 60, 60, 70, 80, 100, 120, 140, 160, 180, 230, 310, 390],
    [20, 30, 40, 50, 60, 70, 80, 90, 100, 130, 150, 180, 200, 230, 290, 390, 490],
    [30, 40, 50, 60, 70, 90, 100, 110, 120, 160, 180, 220, 240, 270, 360, 480, 600],
    [30, 50, 60, 70, 90, 100, 120, 130, 140, 190, 210, 260, 280, 330, 420, 570, 710],
    [40, 50, 70, 90, 100, 120, 130, 150, 170, 220, 250, 300, 330, 380, 490, 660, 830],
    [40, 60, 80, 100, 120, 140, 150, 170, 190, 250, 280, 340, 380, 430, 570, 760, 950],
    [50, 70, 90, 110, 130, 150, 170, 190, 220, 280, 320, 390, 430, 490, 640, 860, 1080],
    [50, 80, 100, 120, 150, 170, 190, 220, 240, 310, 360, 430, 480, 550, 720, 970, 1210],
    [60, 80, 110, 140, 160, 190, 220, 240, 270, 350, 400, 480, 540, 620, 800, 1080, 1350],
    [60, 90, 120, 150, 180, 210, 240, 270, 300, 390, 450, 530, 590, 680, 890, 1190, 1500],
  ],
  WARMEST: 0,
  COLDEST: -50,

  value(row, column) {
    const r = this.temperatures.indexOf(row);
    const c = this.heights.indexOf(column);
    if (r < 0 || c < 0) throw new Error(`No chart cell at ${row}°C / ${column} ft`);
    return this.rows[r][c];
  },

  rowFor(tempC) {
    if (tempC < this.COLDEST || tempC > this.WARMEST) throw new Error("The chart covers 0°C to −50°C");
    return this.temperatures.find((t) => t <= tempC);
  },

  /** { row, parts: [{portion, column, value}], correction } */
  lookup(tempC, heightAboveSource) {
    const row = this.rowFor(tempC);
    const parts = [];
    let remaining = heightAboveSource;
    const top = this.heights[this.heights.length - 1];
    const roundedUp = (portion) => {
      const column = this.heights.find((h) => h >= portion);
      return { portion, column, value: this.value(row, column) };
    };
    while (remaining > top) {
      parts.push({ portion: top, column: top, value: this.value(row, top) });
      remaining -= top;
    }
    if (remaining > 0) {
      if (remaining <= 3000) {
        parts.push(roundedUp(remaining));
      } else {
        const lower = [...this.heights].reverse().find((h) => h <= remaining);
        parts.push({ portion: lower, column: lower, value: this.value(row, lower) });
        const rest = remaining - lower;
        if (rest > 0) parts.push(roundedUp(rest));
      }
    }
    return { row, parts, correction: parts.reduce((s, p) => s + p.value, 0) };
  },
};

// --- ICAO Doc 8168 / ESDU 77022 ------------------------------------------------------------------

export const IcaoFormula = {
  LAPSE_RATE: -0.0065,
  SEA_LEVEL_TEMP_K: 288.15,
  SEA_LEVEL_TEMP_C: 15.0,
  METRES_PER_FOOT: 0.3048,

  isaTempC(elevationFt) {
    return this.SEA_LEVEL_TEMP_C + this.LAPSE_RATE * elevationFt * this.METRES_PER_FOOT;
  },

  /** { isaTempC, isaDeviation, exactFeet } */
  correction(tempC, sourceElevationFt, heightAboveSourceFt) {
    const isa = this.isaTempC(sourceElevationFt);
    const deviation = tempC - isa;
    if (deviation >= 0 || heightAboveSourceFt <= 0) return { isaTempC: isa, isaDeviation: deviation, exactFeet: 0 };
    const L = this.LAPSE_RATE;
    const sourceIsaK = this.SEA_LEVEL_TEMP_K + L * sourceElevationFt * this.METRES_PER_FOOT;
    const h = heightAboveSourceFt * this.METRES_PER_FOOT;
    const indicationError = (p) => (-deviation / L) * Math.log(1 + (L * p) / sourceIsaK);
    let pressureHeight = h;
    for (let i = 0; i < 100; i++) {
      const next = h + indicationError(pressureHeight);
      const done = Math.abs(next - pressureHeight) < 1e-7;
      pressureHeight = next;
      if (done) break;
    }
    return { isaTempC: isa, isaDeviation: deviation, exactFeet: (pressureHeight - h) / this.METRES_PER_FOOT };
  },
};

// --- CENOR FLIP Altitude Correction Chart --------------------------------------------------------

export const CenorTable = {
  WARMEST: 0,
  COLDEST: -50,
  LAPSE_RATE_PER_FT: 0.0019812,
  temps: [0, -10, -20, -30, -40, -50],
  heights: [200, 300, 400, 500, 600, 700, 800, 900, 1000, 1500, 2000, 2500, 3000, 3500, 4000, 4500, 5000, 5500, 6000, 6500, 7000, 7500, 8000],
  values: [
    [20, 20, 30, 30, 40, 40, 50, 50, 60, 90, 120, 140, 170, 200, 230, 260, 280, 310, 340, 370, 400, 430, 460],
    [20, 30, 40, 50, 60, 70, 80, 90, 100, 150, 200, 240, 290, 340, 390, 440, 490, 540, 590, 640, 690, 740, 790],
    [30, 50, 60, 70, 90, 100, 120, 130, 140, 210, 280, 350, 420, 500, 570, 640, 710, 780, 850, 930, 1000, 1070, 1150],
    [40, 60, 80, 100, 120, 130, 150, 170, 190, 280, 380, 470, 570, 660, 760, 850, 950, 1050, 1140, 1240, 1340, 1440, 1540],
    [50, 80, 100, 120, 150, 170, 190, 220, 240, 360, 480, 600, 720, 840, 970, 1090, 1210, 1330, 1460, 1580, 1710, 1830, 1960],
    [60, 90, 120, 150, 180, 210, 240, 270, 300, 450, 590, 740, 890, 1040, 1190, 1340, 1500, 1650, 1800, 1960, 2110, 2270, 2420],
  ],

  cell(row, col) {
    return this.values[row][col];
  },

  exact(tempC, aerodromeElevationFt, heightFt) {
    if (heightFt <= 0) return 0;
    return (heightFt * (15 - tempC)) / (273 + tempC - 0.5 * this.LAPSE_RATE_PER_FT * (heightFt + aerodromeElevationFt));
  },

  /** { correction, steps, offChart } */
  lookup(tempC, aerodromeElevationFt, heightFt) {
    const heights = this.heights;
    if (tempC < this.COLDEST || heightFt > heights[heights.length - 1]) {
      const e = this.exact(tempC, aerodromeElevationFt, heightFt);
      const why = tempC < this.COLDEST ? `${temp(tempC)} is colder than the chart` : `${ft(heightFt)} ft is higher than the chart`;
      return {
        correction: e,
        offChart: true,
        steps: [
          `${why}: Doc 8168 formula, H × (15 − t) ÷ (273 + t − 0.5 × 0.0019812 × (H + AD elev))`,
          `${ft(heightFt)} × ${15 - tempC} ÷ (${273 + tempC} − ${f2(0.5 * this.LAPSE_RATE_PER_FT * (heightFt + aerodromeElevationFt))}) = ${f1(e)} ft`,
        ],
      };
    }
    const [c0, c1, fc] = bracket(heights, heightFt);
    const lo = c0 < 0 ? 0 : heights[c0];
    const rowValue = (r) => {
      const a = c0 < 0 ? 0 : this.values[r][c0];
      const b = this.values[r][c1];
      return a + (b - a) * fc;
    };
    const colText = () => (fc === 0 ? `the ${ft(heights[c1])} ft column` : `between the ${ft(lo)} and ${ft(heights[c1])} ft columns`);
    const rowText = (r) => {
      const a = c0 < 0 ? 0 : this.values[r][c0];
      const b = this.values[r][c1];
      return fc === 0 ? ft(b) : `${ft(a)} + ${ft(heightFt - lo)}/${ft(heights[c1] - lo)} × ${ft(b - a)} = ${f1(a + (b - a) * fc)}`;
    };
    const [r0, r1, fr] = bracketDescending(this.temps, tempC);
    const steps = [`${ft(heightFt)} ft is ${colText()}`];
    if (fr === 0) {
      steps.push(`${temp(this.temps[r1])} row: ${rowText(r1)} ft`);
      return { correction: rowValue(r1), steps, offChart: false };
    }
    const a = rowValue(r0);
    const b = rowValue(r1);
    steps.push(`${temp(this.temps[r0])} row: ${rowText(r0)} ft`);
    steps.push(`${temp(this.temps[r1])} row: ${rowText(r1)} ft`);
    const v = a + (b - a) * fr;
    steps.push(`${temp(tempC)} is between the rows: ${f1(a)} + ${f1(fr * 10)}/10 × ${f1(b - a)} = ${f1(v)} ft`);
    return { correction: v, steps, offChart: false };
  },
};

function bracket(xs, x) {
  const i = xs.findIndex((v) => v >= x);
  if (xs[i] === x) return [i, i, 0];
  const lo = i === 0 ? 0 : xs[i - 1];
  return [i - 1, i, (x - lo) / (xs[i] - lo)];
}

function bracketDescending(ts, t) {
  const i = ts.findIndex((v) => v <= t);
  if (ts[i] === t) return [i, i, 0];
  return [i - 1, i, (ts[i - 1] - t) / (ts[i - 1] - ts[i])];
}

// --- Calculator ----------------------------------------------------------------------------------

/**
 * input: { tempC, sourceElevationFt, publishedFt, method, isMinimum }
 * returns: { input, heightAboveSourceFt, correctionFt, steps, problem, flownFt, correctedFt }
 */
export function calculate(input) {
  const height = input.publishedFt - input.sourceElevationFt;
  const heightStep = `Height above the altimeter source: ${ft(input.publishedFt)} − ${ft(input.sourceElevationFt)} = ${ft(height)} ft`;
  if (height <= 0) return result(input, height, 0, [heightStep, "At or below the altimeter source: nothing to correct."]);
  switch (input.method) {
    case Method.FIH_TABLE: return table(input, height, heightStep);
    case Method.ICAO_FORMULA: return formula(input, height, heightStep);
    case Method.CENOR: return cenor(input, height, heightStep);
    default: throw new Error("Unknown method " + input.method);
  }
}

function result(input, height, correction, steps, problem = null, flownFt = null) {
  return {
    input,
    heightAboveSourceFt: height,
    correctionFt: correction,
    steps,
    problem,
    flownFt,
    correctedFt: flownFt ?? input.publishedFt + correction,
  };
}

function table(input, height, heightStep) {
  const t = input.tempC;
  if (t > FihTable.WARMEST) {
    return result(input, height, 0, [heightStep, "The FIH chart starts at 0°C; warmer than that needs no correction."]);
  }
  if (t < FihTable.COLDEST) {
    return result(input, height, 0, [heightStep], `The FIH chart stops at −50°C. Use the ICAO formula for ${temp(t)}.`);
  }
  const lookup = FihTable.lookup(t, height);
  const steps = [heightStep];
  steps.push(lookup.row === t ? `Row ${temp(t)}` : `${temp(t)} is between rows: use the colder row, ${temp(lookup.row)}`);
  steps.push(describe(lookup));
  steps.push(`${ft(input.publishedFt)} + ${ft(lookup.correction)} = ${ft(input.publishedFt + lookup.correction)} ft`);
  return result(input, height, lookup.correction, steps);
}

function describe(lookup) {
  const parts = lookup.parts;
  const part = (p) => (p.portion === p.column ? `${ft(p.value)} (${ft(p.column)} ft column)` : `${ft(p.value)} (${ft(p.portion)} ft rounds up to the ${ft(p.column)} ft column)`);
  if (parts.length === 1) return `Correction: ${part(parts[0])}`;
  const total = parts.reduce((s, p) => s + p.portion, 0);
  const split = parts.map((p) => ft(p.portion)).join(" + ");
  return `${ft(total)} ft = ${split} → ` + parts.map(part).join(" + ") + ` = ${ft(lookup.correction)} ft`;
}

function formula(input, height, heightStep) {
  const r = IcaoFormula.correction(input.tempC, input.sourceElevationFt, height);
  const steps = [heightStep];
  steps.push(`ISA at ${ft(input.sourceElevationFt)} ft is ${tempD(r.isaTempC)}; ${temp(input.tempC)} is ` +
    (r.isaDeviation < 0 ? `${f1(-r.isaDeviation)}°C colder` : "not colder than ISA"));
  if (r.exactFeet <= 0) {
    steps.push("Not colder than ISA: no correction.");
    return result(input, height, 0, steps);
  }
  const rounded = roundUpTo10(r.exactFeet);
  steps.push(`Exact correction ${f1(r.exactFeet)} ft, rounded up to the next 10 ft: ${ft(rounded)} ft`);
  steps.push(`${ft(input.publishedFt)} + ${ft(rounded)} = ${ft(input.publishedFt + rounded)} ft`);
  return result(input, height, rounded, steps);
}

function cenor(input, height, heightStep) {
  const t = input.tempC;
  const steps = [heightStep];
  if (t > CenorTable.WARMEST) {
    steps.push(`${temp(t)} is warmer than 0°C: CENOR requires no correction.`);
    return result(input, height, 0, steps);
  }
  const lookup = CenorTable.lookup(t, input.sourceElevationFt, height);
  steps.push(...lookup.steps);
  const correction = roundUpTo(lookup.correction, 20);
  steps.push(`Rounded up to the next 20 ft: ${ft(correction)} ft`);
  const sum = input.publishedFt + correction;
  if (input.isMinimum) {
    steps.push(`${ft(input.publishedFt)} + ${ft(correction)} = ${ft(sum)} ft (a DA/MDA is not rounded further)`);
    return result(input, height, correction, steps);
  }
  const flown = roundUpTo(sum, 100);
  steps.push(flown === sum
    ? `${ft(input.publishedFt)} + ${ft(correction)} = ${ft(sum)} ft`
    : `${ft(input.publishedFt)} + ${ft(correction)} = ${ft(sum)} ft, flown as ${ft(flown)} ft (next 100 ft up; a DA/MDA would stay ${ft(sum)})`);
  return result(input, height, correction, steps, null, flown);
}
