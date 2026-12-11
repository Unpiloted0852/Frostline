// Builds the FAA data the Frostline web page reads, for the cycle in effect and (when the FAA has
// posted it) the next one:
//
//   <out>/data/cycles.json                  cycles available, newest last
//   <out>/data/<cycle>/airports.json        d-TPP airports with their approach charts (IAP)
//   <out>/data/<cycle>/cifp/<IDENT>.txt     one airport's CIFP lines (airport, runways, approaches, MSAs)
//
// The FAA's CIFP and d-TPP are public domain. Charts themselves are not copied: the page links to
// them on aeronav.faa.gov. Needs Node 20+ and `unzip`. Usage: node tools/build-data.mjs <out>

import { mkdirSync, writeFileSync, createWriteStream, rmSync } from "node:fs";
import { spawn } from "node:child_process";
import { createInterface } from "node:readline";
import { join } from "node:path";
import { tmpdir } from "node:os";
import { Readable } from "node:stream";
import { pipeline } from "node:stream/promises";
import { Cycle, isAirportLine, airportIdent } from "../web/js/cifp.js";

const out = process.argv[2] || "site";
const UA = "Frostline-web-data/1.0 (+https://github.com/Unpiloted0852/Frostline)";

async function download(url, file) {
  const r = await fetch(url, { headers: { "User-Agent": UA } });
  if (!r.ok) throw Object.assign(new Error(`HTTP ${r.status} for ${url}`), { status: r.status });
  await pipeline(Readable.fromWeb(r.body), createWriteStream(file));
}

async function text(url) {
  const r = await fetch(url, { headers: { "User-Agent": UA } });
  if (!r.ok) throw Object.assign(new Error(`HTTP ${r.status} for ${url}`), { status: r.status });
  return r.text();
}

const decode = (s) => s.replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&amp;/g, "&");
const attr = (tag, name) => {
  const m = tag.match(new RegExp(`\\b${name}="([^"]*)"`));
  return m ? decode(m[1]) : "";
};

/** The d-TPP metafile: airports with at least one IAP chart. */
function parseMetafile(xml) {
  const airports = [];
  let state = "", city = "";
  const re = /<state_code\b[^>]*>|<city_name\b[^>]*>|<airport_name\b[^>]*>([\s\S]*?)<\/airport_name>/g;
  for (let m; (m = re.exec(xml)); ) {
    const tag = m[0];
    if (tag.startsWith("<state_code")) { state = attr(tag, "ID"); continue; }
    if (tag.startsWith("<city_name")) { city = attr(tag, "ID"); continue; }
    const open = tag.slice(0, tag.indexOf(">") + 1);
    const charts = [];
    for (const rec of m[1].matchAll(/<record>([\s\S]*?)<\/record>/g)) {
      const field = (n) => decode((rec[1].match(new RegExp(`<${n}>([\\s\\S]*?)</${n}>`)) || [, ""])[1].trim());
      if (field("chart_code") === "IAP" && field("pdf_name")) charts.push([field("chart_name"), field("pdf_name")]);
    }
    if (!charts.length) continue;
    airports.push([attr(open, "apt_ident"), attr(open, "icao_ident"), attr(open, "ID"), city, state, attr(open, "military") === "M" ? 1 : 0, charts]);
  }
  return airports;
}

/** Splits the CIFP's airport section into one file per airport. Returns how many airports. */
async function splitCifp(zipFile, dir) {
  mkdirSync(dir, { recursive: true });
  const unzip = spawn("unzip", ["-p", zipFile, "FAACIFP*"], { stdio: ["ignore", "pipe", "inherit"] });
  const lines = createInterface({ input: unzip.stdout, crlfDelay: Infinity });
  const files = new Map();
  for await (const line of lines) {
    if (!isAirportLine(line) || !"AGFS".includes(line[12])) continue;
    const id = airportIdent(line);
    if (!/^[A-Z0-9]{2,4}$/.test(id)) continue;
    if (!files.has(id)) files.set(id, []);
    files.get(id).push(line.trimEnd());
  }
  const code = await new Promise((res) => unzip.on("close", res));
  if (code !== 0) throw new Error(`unzip exited ${code}`);
  for (const [id, l] of files) writeFileSync(join(dir, `${id}.txt`), l.join("\n") + "\n", "latin1");
  return files.size;
}

async function build(cycle) {
  const dir = join(out, "data", cycle.ident);
  const xml = await text(cycle.metafileUrl);
  const airports = parseMetafile(xml);
  if (airports.length < 1000) throw new Error(`Only ${airports.length} airports in the d-TPP metafile`);
  const zip = join(tmpdir(), `CIFP_${cycle.cifpDate}.zip`);
  await download(cycle.cifpUrl, zip);
  const n = await splitCifp(zip, join(dir, "cifp"));
  rmSync(zip, { force: true });
  if (n < 1000) throw new Error(`Only ${n} airports in the CIFP`);
  writeFileSync(join(dir, "airports.json"), JSON.stringify(airports));
  console.log(`Cycle ${cycle.ident}: ${airports.length} airports with approach charts, ${n} airports in the CIFP`);
  return { ident: cycle.ident, effective: cycle.effectiveDate, expires: cycle.expiresDate };
}

const now = Cycle.on(new Date());
const built = [await build(now)];
try {
  built.push(await build(now.next()));
} catch (e) {
  // The FAA posts the next cycle some weeks ahead; until then only the current one is built.
  console.log(`Next cycle ${now.next().ident} not available yet: ${e.message}`);
}
mkdirSync(join(out, "data"), { recursive: true });
writeFileSync(join(out, "data", "cycles.json"), JSON.stringify({ built: new Date().toISOString(), cycles: built }));
