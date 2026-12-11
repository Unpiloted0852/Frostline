// The sample FAA charts in core test resources, read the way core/src/test/.../ChartSamples.kt reads them.
// Needs pdfjs-dist and @napi-rs/canvas (npm install --no-save pdfjs-dist@4.10.38 @napi-rs/canvas@0.1.65).
const { getDocument, OPS, AnnotationMode } = await import("pdfjs-dist/legacy/build/pdf.mjs");
const { createCanvas } = await import("@napi-rs/canvas");
import { readFileSync } from "node:fs";
const W = new URL("../js", import.meta.url).pathname;
const { readPage } = await import(`${W}/chart/text.js`);
const { ChartRaster } = await import(`${W}/chart/raster.js`);
const { readChart } = await import(`${W}/chart/reader.js`);
const { planChart } = await import(`${W}/chart/planner.js`);
const cifp = await import(`${W}/cifp.js`);
const { mountainousAreaAt } = await import(`${W}/rules.js`);
const { Method } = await import(`${W}/engine.js`);
const R = new URL("../../core/src/test/resources", import.meta.url).pathname;
const SAMPLES = {
  "05216IL3.PDF": ["KATW", "ILS OR LOC RWY 03"], "05216R3.PDF": ["KATW", "RNAV (GPS) RWY 03"], "05216IL30.PDF": ["KATW", "ILS OR LOC RWY 30"],
  "05187IL35L.PDF": ["KGFK", "ILS OR LOC RWY 35L"], "05187V17R.PDF": ["KGFK", "VOR RWY 17R"], "00048HIZLZ10L.PDF": ["KBIL", "HI-ILS Z OR LOC Z RWY 10L"],
  "00048IYLY10L.PDF": ["KBIL", "ILS Y OR LOC Y RWY 10L"], "00048VD28R.PDF": ["KBIL", "VOR/DME RWY 28R"], "00914TY3.PDF": ["KNID", "TACAN Y RWY 03"],
  "05889LDE.PDF": ["KASE", "LOC/DME-E"], "05889RF.PDF": ["KASE", "RNAV (GPS)-F"], "05619RB.PDF": ["PAPG", "RNAV (GPS)-B"],
};
const lines = readFileSync(`${R}/cifp/sample.txt`, "utf8").split("\n").filter(cifp.isAirportLine);
const groups = new Map();
for (const l of lines) { const k = cifp.airportIdent(l); if (!groups.has(k)) groups.set(k, []); groups.get(k).push(l); }
const airports = new Map([...groups.values()].map(cifp.parseAirport).filter(Boolean).map((a) => [a.icao, a]));

export const FILES = Object.keys(SAMPLES);
export async function run(file, tempC, opts = {}) {
  const [icao, title] = SAMPLES[file];
  const airport = airports.get(icao);
  const approaches = cifp.matchApproaches(title, airport.approaches);
  const data = new Uint8Array(readFileSync(`${R}/charts/${file}`));
  const doc = await getDocument({ data, standardFontDataUrl: new URL("../vendor/pdfjs/standard_fonts/", import.meta.url).pathname, disableFontFace: true, verbosity: 0 }).promise;
  const pdfPage = await doc.getPage(1);
  const page = await readPage(pdfPage, OPS, AnnotationMode);
  const scale = 4;
  const vp = pdfPage.getViewport({ scale });
  const canvas = createCanvas(Math.floor(vp.width), Math.floor(vp.height));
  const ctx = canvas.getContext("2d");
  ctx.fillStyle = "#fff"; ctx.fillRect(0, 0, canvas.width, canvas.height);
  await pdfPage.render({ canvasContext: ctx, viewport: vp, annotationMode: AnnotationMode.DISABLE }).promise;
  const img = ctx.getImageData(0, 0, canvas.width, canvas.height);
  const raster = new ChartRaster(canvas.width, canvas.height, scale, page.height, img.data);
  const srcElev = opts.sourceElevation ?? airport.elevationFt;
  const context = {
    sourceElevationFt: srcElev,
    elevations: new Set([...airport.runways.map((r) => r.thresholdElevationFt), airport.elevationFt]),
    codedAltitudes: new Set([...approaches.flatMap((a) => a.altitudes()).map((c) => c.feet), ...airport.msas.flatMap((m) => m.sectors.map((s) => s.altitudeFt))]),
  };
  const reading = readChart(page, context, raster);
  const area = mountainousAreaAt(airport.lat, airport.lon);
  const plan = planChart(reading, approaches, airport.msas, {
    tempC, method: opts.method ?? Method.FIH_TABLE, source: { name: icao, elevationFt: srcElev, isRemote: false },
    applyRemoteNote: !!opts.applyRemoteNote, mountainous: { value: area != null, source: area ?? "outside" },
  });
  return { airport, approaches, page, reading, plan, raster };
}
