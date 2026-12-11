// Opens an FAA chart PDF and works it for a set of inputs: the web version of the app's ChartWork.
// Used by the page (with the vendored pdf.js and <canvas>) and by the tests (pdfjs-dist in node).

import { readPage, buildRuns } from "./text.js";
import { ChartRaster, Rule } from "./raster.js";
import { readChart, AltitudeKind } from "./reader.js";
import { planChart } from "./planner.js";
import { layout, drawLabels } from "./annotator.js";
import { mountainousAreaAt } from "../rules.js";

/** Pixels per point: the reader's raster doubles as the chart on screen, as in the app. */
export const RASTER_SCALE = 4;

/**
 * [pdfjs]: the pdf.js module. [data]: the PDF's bytes. [makeCanvas](w, h): a canvas.
 * [airport]/[approaches]: the CIFP airport and the approaches the chart's title matches, or null/[].
 */
export async function openChart(pdfjs, data, { makeCanvas, airport, approaches, standardFontDataUrl }) {
  const doc = await pdfjs.getDocument({ data, standardFontDataUrl, isEvalSupported: false, verbosity: 0 }).promise;
  try {
    const pdfPage = await doc.getPage(1);
    const page = await readPage(pdfPage, pdfjs.OPS, pdfjs.AnnotationMode);
    const vp = pdfPage.getViewport({ scale: RASTER_SCALE });
    const canvas = makeCanvas(Math.floor(vp.width), Math.floor(vp.height));
    const ctx = canvas.getContext("2d", { willReadFrequently: true });
    ctx.fillStyle = "#fff";
    ctx.fillRect(0, 0, canvas.width, canvas.height);
    await pdfPage.render({ canvasContext: ctx, viewport: vp, annotationMode: pdfjs.AnnotationMode.DISABLE }).promise;
    const pixels = ctx.getImageData(0, 0, canvas.width, canvas.height).data;
    const raster = new ChartRaster(canvas.width, canvas.height, RASTER_SCALE, page.height, pixels);
    // Outlined charts still carry the FAA's cycle date stamp as text (about 60 glyphs); a real text
    // layer has thousands. The app reads those with text recognition; the web version can't yet.
    const outlined = page.glyphs.filter((g) => g.text.trim()).length < 300;
    const printed = printedElevation(page);
    let fieldElevationFt = null, fieldElevationSource = "not found";
    if (airport) { fieldElevationFt = airport.elevationFt; fieldElevationSource = "CIFP airport elevation"; }
    else if (printed != null) { fieldElevationFt = printed; fieldElevationSource = `"ELEV ${printed}" on the chart`; }
    let mountainous;
    if (airport) {
      const area = mountainousAreaAt(airport.lat, airport.lon);
      mountainous = area ? { value: true, source: area } : { value: false, source: "outside the 14 CFR 95 mountainous areas" };
    } else mountainous = { value: null, source: "airport position not in the CIFP" };
    return { page, raster, original: canvas, outlined, airport, approaches: approaches || [], fieldElevationFt, fieldElevationSource, mountainous, makeCanvas };
  } finally {
    doc.destroy();
  }
}

/** input: { tempC, method, source: {name, elevationFt, isRemote}, applyRemoteNote, mountainousOverride, highIntermediateOverride } */
export function evaluate(open, input) {
  const a = open.airport;
  const elevations = new Set([...(a ? a.runways.map((r) => r.thresholdElevationFt) : []), input.source.elevationFt]);
  if (open.fieldElevationFt != null) elevations.add(open.fieldElevationFt);
  const context = {
    sourceElevationFt: input.source.elevationFt,
    cenor: false,
    elevations,
    codedAltitudes: new Set([...open.approaches.flatMap((x) => x.altitudes()).map((c) => c.feet), ...(a ? a.msas.flatMap((m) => m.sectors.map((s) => s.altitudeFt)) : [])]),
  };
  const reading = readChart(open.page, context, open.raster);
  const plan = planChart(reading, open.approaches, a ? a.msas : [], { ...input, mountainous: open.mountainous, cenor: false });
  const extra = [];
  const minimums = reading.altitudes.filter((x) => x.kind === AltitudeKind.DECISION_ALTITUDE || x.kind === AltitudeKind.MINIMUM_DESCENT_ALTITUDE).length;
  if (open.outlined) extra.push("This chart's lettering is drawn as outlines, which the web version of Frostline can't read yet. Nothing on the chart has been corrected: use the list from the coded data below, or the Android app.");
  else if (!reading.altitudes.length) extra.push("Frostline could not read any altitudes on this chart. Nothing has been corrected: work it by hand or with the calculator.");
  else if (minimums === 0) extra.push("Frostline could not find the DA/MDA in this chart's minimums. Correct them by hand or with the calculator.");
  plan.warnings = [...extra, ...plan.warnings];
  const labels = layout(plan, reading.runs, open.page, open.raster);
  return { input, reading, plan, labels };
}

/** The chart with the corrections drawn on it, on a new canvas. */
export function annotated(open, result) {
  const c = open.makeCanvas(open.original.width, open.original.height);
  const ctx = c.getContext("2d");
  ctx.drawImage(open.original, 0, 0);
  drawLabels(ctx, result.labels, open.page.height, RASTER_SCALE);
  return c;
}

function printedElevation(page) {
  for (const r of buildRuns(page)) {
    const m = /\bELEV\s+(\d{1,5})\b/.exec(r.text);
    if (m) return parseInt(m[1], 10);
  }
  return null;
}

export { Rule };
