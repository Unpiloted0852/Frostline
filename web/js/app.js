// Frostline on the web: the calculator and FAA approaches, for any phone with a browser.

import { calculate, ft, temp, Method, METHOD_LABEL } from "./engine.js";
import { Cycle, parseAirport, matchApproaches } from "./cifp.js";
import { mountainousAreaAt, Scope } from "./rules.js";
import { plan, Role } from "./plan.js";
import { CHART_RELAY } from "./config.js";
import { AltitudeKind, KIND_LABEL, KIND_ORDER } from "./chart/reader.js";
import { ChartRole } from "./chart/planner.js";

const MIN_TEMP = -60;
const MAX_TEMP = 15;

// --- Small helpers ---------------------------------------------------------------------------------

/** h("div.card", {onclick}, child, "text", …): builds DOM without ever parsing strings as HTML. */
function h(spec, props, ...children) {
  const [tag, ...classes] = spec.split(".");
  const el = document.createElement(tag || "div");
  if (classes.length) el.className = classes.join(" ");
  if (props && (typeof props !== "object" || props instanceof Node || Array.isArray(props))) {
    children.unshift(props);
    props = null;
  }
  for (const [k, v] of Object.entries(props || {})) {
    if (v == null || v === false) continue;
    if (k.startsWith("on")) el.addEventListener(k.slice(2), v);
    else if (k === "dataset") Object.assign(el.dataset, v);
    else if (k in el && k !== "list") el[k] = v;
    else el.setAttribute(k, v === true ? "" : v);
  }
  for (const c of children.flat(Infinity)) {
    if (c == null || c === false) continue;
    el.append(c instanceof Node ? c : document.createTextNode(String(c)));
  }
  return el;
}

const store = {
  get(key, fallback) {
    try {
      const v = localStorage.getItem("frostline." + key);
      return v == null ? fallback : JSON.parse(v);
    } catch {
      return fallback;
    }
  },
  set(key, value) {
    try { localStorage.setItem("frostline." + key, JSON.stringify(value)); } catch { /* private mode */ }
  },
};

const intOrNull = (s) => (/^\s*-?\d+\s*$/.test(String(s ?? "")) ? parseInt(s, 10) : null);
const view = () => document.getElementById("view");
/** replaceChildren that skips the null and false that conditional children leave. */
const put = (el, ...kids) => el.replaceChildren(...kids.flat(Infinity).filter((x) => x != null && x !== false && x !== ""));

function numberField(label, value, onInput, { suffix = "ft", placeholder = "", hint = null, allowNegative = true } = {}) {
  const input = h("input", {
    type: "text", inputMode: allowNegative ? "text" : "numeric", value: value ?? "", placeholder, "aria-label": label,
    autocomplete: "off", enterKeyHint: "done",
    oninput: (e) => {
      const v = e.target.value.replace(allowNegative ? /[^\d-−]/g : /\D/g, "").replace("−", "-").slice(0, 6);
      if (v !== e.target.value) e.target.value = v;
      onInput(v);
    },
  });
  return h("label.field", h("span", label), h("div.suffix", { dataset: { suffix } }, input), hint && h("div.small.muted", { style: "margin-top:4px" }, hint));
}

function segmented(options, selected, onChange) {
  return h("div.seg", { role: "group" }, options.map(([value, label]) =>
    h("button" + (value === selected ? ".on" : ""), { type: "button", "aria-pressed": String(value === selected), onclick: () => onChange(value) }, label)));
}

function temperatureControl(tempC, onChange, action = null) {
  const big = h("div.big", temp(tempC));
  const slider = h("input", { type: "range", min: MIN_TEMP, max: MAX_TEMP, step: 1, value: tempC, "aria-label": "Reported temperature" });
  const set = (t) => {
    t = Math.max(MIN_TEMP, Math.min(MAX_TEMP, t));
    big.textContent = temp(t);
    big.classList.toggle("cold", t <= 0);
    slider.value = t;
    onChange(t);
  };
  big.classList.toggle("cold", tempC <= 0);
  slider.addEventListener("input", (e) => set(parseInt(e.target.value, 10)));
  const el = h("div",
    h("div.temp",
      h("div.value", h("div.temp-label", "Reported temperature", action), big),
      h("button.icon", { type: "button", "aria-label": "Colder", onclick: () => set(state.tempC - 1) }, "−"),
      h("button.icon", { type: "button", "aria-label": "Warmer", onclick: () => set(state.tempC + 1) }, "+")),
    slider);
  el.set = set;
  return el;
}

function steps(list, open = false) {
  return h("details", { open },
    h("summary", "Show the work"),
    h("div.steps", list.map((s) => (s === "" ? h("div", { style: "height:6px" }) : h("div", s)))));
}

// --- Shared state ------------------------------------------------------------------------------------

const state = {
  tempC: store.get("tempC", -10),
  method: store.get("method", Method.FIH_TABLE),
};

/** Recomputes the results of the page on show, without rebuilding its fields (keeps the keyboard up). */
let refresh = () => {};

function setTemp(t) {
  state.tempC = t;
  store.set("tempC", t);
  refresh();
}

// --- Calculator --------------------------------------------------------------------------------------

function calculatorView() {
  const altitudes = store.get("calcAltitudes", [{ ft: "", min: false }]);
  const method = state.method;
  let sourceFt = intOrNull(store.get("calcSource", ""));

  const describe = {
    FIH_TABLE: "DoD FIH chart, read the way AFMAN 11-202V3 does it: colder row, next column up, 5,000 ft blocks first.",
    ICAO_FORMULA: "ICAO Doc 8168 / ESDU 77022 formula, solved exactly, rounded up to 10 ft.",
    CENOR: "CENOR FLIP Altitude Correction Chart, interpolated as in its worked example. Correction up to the next 20 ft; altitude to fly up to the next 100 ft (a DA/MDA is not rounded further).",
  }[method];

  const save = () => store.set("calcAltitudes", altitudes);
  const updates = [];
  const rows = h("div", { style: "display:flex;flex-direction:column;gap:12px" });
  const noSource = h("p.muted", { style: "margin:0 4px" }, "Enter the altimeter source elevation to see corrections.");

  function rowFor(i) {
    const a = altitudes[i];
    const result = h("div.result");
    const work = h("div");
    const update = () => {
      const wasOpen = work.querySelector("details")?.open;
      result.replaceChildren();
      work.replaceChildren();
      const p = intOrNull(a.ft);
      if (sourceFt == null || p == null) return;
      const c = calculate({ tempC: state.tempC, sourceElevationFt: sourceFt, publishedFt: p, method, isMinimum: method === Method.CENOR && a.min });
      if (c.problem) {
        result.append(h("div.small.red", c.problem));
        return;
      }
      const sub = c.correctionFt <= 0 ? "no correction"
        : c.flownFt != null && c.flownFt !== p + c.correctionFt ? `+${ft(c.correctionFt)} ft, up to 100` : `+${ft(c.correctionFt)} ft`;
      result.append(h("div.num" + (c.correctionFt > 0 ? ".red" : ""), ft(c.correctedFt)), h("div.sub", sub));
      const otherMethod = method === Method.FIH_TABLE ? Method.ICAO_FORMULA : Method.FIH_TABLE;
      const other = calculate({ tempC: state.tempC, sourceElevationFt: sourceFt, publishedFt: p, method: otherMethod });
      const lines = [...c.steps];
      if (!other.problem) lines.push("", `${METHOD_LABEL[otherMethod]} for comparison: +${ft(other.correctionFt)} → ${ft(other.correctedFt)} ft`);
      work.append(steps(lines, wasOpen));
    };
    updates.push(update);
    const input = h("input", { type: "text", inputMode: "numeric", value: a.ft, placeholder: "MSL", "aria-label": `Published altitude ${i + 1}`,
      oninput: (e) => { e.target.value = e.target.value.replace(/\D/g, "").slice(0, 5); a.ft = e.target.value; save(); update(); } });
    const card = h("div.card",
      h("div.alt",
        h("div.suffix", { dataset: { suffix: "ft" } }, input),
        result,
        altitudes.length > 1 ? h("button.text", { type: "button", "aria-label": "Remove", onclick: () => { altitudes.splice(i, 1); save(); render(); } }, "✕") : h("span")),
      method === Method.CENOR && h("label.small.muted", { style: "display:flex;gap:6px;align-items:center;margin-top:8px" },
        h("input", { type: "checkbox", checked: a.min, onchange: (e) => { a.min = e.target.checked; save(); update(); } }), "DA or MDA (not rounded to 100 ft)"),
      work);
    update();
    return card;
  }
  altitudes.forEach((_, i) => rows.append(rowFor(i)));
  refresh = () => {
    updates.forEach((u) => u());
    noSource.hidden = sourceFt != null;
  };
  noSource.hidden = sourceFt != null;

  return [
    h("div.card",
      temperatureControl(state.tempC, setTemp),
      numberField("Altimeter source elevation", store.get("calcSource", ""), (v) => { store.set("calcSource", v); sourceFt = intOrNull(v); refresh(); },
        { hint: "Usually the airport elevation; a remote source's elevation if you set its altimeter" }),
      segmented([[Method.FIH_TABLE, "FIH table"], [Method.ICAO_FORMULA, "ICAO"], [Method.CENOR, "CENOR"]], method, (m) => { state.method = m; store.set("method", m); render(); }),
      h("p.small.muted", { style: "margin:8px 0 0" }, describe)),
    h("div.section", "Published altitudes"),
    rows,
    h("div", h("button.text", { type: "button", onclick: () => { altitudes.push({ ft: "", min: false }); save(); render(); } }, "+ Add an altitude")),
    noSource,
    disclaimer(),
  ];
}

function disclaimer() {
  return h("footer.note", "Always check the result against the chart. You are responsible for the altitudes you fly.");
}

// --- FAA data ------------------------------------------------------------------------------------------

const data = {
  cycle: null, // { ident, effective, expires, outOfDate }
  airports: null,
  error: null,
  loading: null,
  cifp: new Map(),
};

async function loadData() {
  if (data.loading) return data.loading;
  data.loading = (async () => {
    try {
      const r = await fetch("data/cycles.json", { cache: "no-cache" });
      if (!r.ok) throw new Error(`HTTP ${r.status}`);
      const { cycles } = await r.json();
      const today = new Date().toISOString().slice(0, 10);
      const inEffect = cycles.filter((c) => c.effective <= today).sort((a, b) => a.effective.localeCompare(b.effective)).pop();
      const pick = inEffect || cycles[0];
      if (!pick) throw new Error("No cycles");
      data.cycle = { ...pick, outOfDate: pick.expires <= today };
      const a = await fetch(`data/${pick.ident}/airports.json`);
      if (!a.ok) throw new Error(`HTTP ${a.status}`);
      data.airports = (await a.json()).map(([faaId, icao, name, city, st, mil, charts]) => ({
        faaId, icao, name, city, state: st, military: !!mil, ident: icao || faaId,
        charts: charts.map(([title, pdf]) => ({ title, pdf })),
      }));
      const label = document.getElementById("cycle");
      label.textContent = `FAA cycle ${pick.ident}`;
      label.classList.toggle("red", data.cycle.outOfDate);
    } catch (e) {
      data.error = "The FAA approach data couldn't be loaded" + (navigator.onLine ? "." : ": you're offline.");
      data.loading = null;
    }
    render();
  })();
  return data.loading;
}

/** One airport's CIFP, by ICAO ident, FAA ident or the usual K/P prefixes. */
async function cifpAirport(...idents) {
  const tries = [...new Set(idents.filter(Boolean).flatMap((i) => [i, `K${i}`, `P${i}`]).filter((i) => /^[A-Z0-9]{2,4}$/.test(i)))];
  for (const id of tries) {
    const key = `${data.cycle.ident}/${id}`;
    if (data.cifp.has(key)) {
      const v = data.cifp.get(key);
      if (v) return v;
      continue;
    }
    try {
      const r = await fetch(`data/${data.cycle.ident}/cifp/${id}.txt`);
      if (!r.ok) { data.cifp.set(key, null); continue; }
      const airport = parseAirport((await r.text()).split("\n").filter(Boolean));
      data.cifp.set(key, airport);
      if (airport) return airport;
    } catch {
      return null;
    }
  }
  return null;
}

function findAirport(ident) {
  const id = ident.toUpperCase();
  return data.airports?.find((a) => a.icao === id || a.faaId === id) || null;
}

function search(query) {
  const q = query.trim().toUpperCase();
  if (!q) return [];
  const exact = [], starts = [], contains = [];
  for (const a of data.airports) {
    if (a.icao === q || a.faaId === q) exact.push(a);
    else if (a.icao.startsWith(q) || a.faaId.startsWith(q)) starts.push(a);
    else if (q.length >= 3 && (a.name.includes(q) || a.city.includes(q))) contains.push(a);
    if (exact.length + starts.length + contains.length > 200) break;
  }
  return [...exact, ...starts, ...contains].slice(0, 30);
}

function airportRow(a) {
  return h("a", { href: `#/apt/${encodeURIComponent(a.ident)}` },
    h("div",
      h("div", h("strong", a.ident), "  ", titleCase(a.name), a.military ? h("span.badge", { style: "margin-left:6px" }, "Military") : null),
      h("div.small.muted", `${titleCase(a.city)}, ${a.state} · ${a.charts.length} approach${a.charts.length === 1 ? "" : "es"}`)),
    h("span.chev", "›"));
}

const titleCase = (s) => s.toLowerCase().replace(/\b([a-z])/g, (m) => m.toUpperCase()).replace(/\b(Afb|Ab|Faa|Us|Usaf|Nas|Aaf|Jrb|Ang)\b/gi, (m) => m.toUpperCase());

function dataGate() {
  if (data.error) return h("div.card.warn", data.error, " ", h("button.quiet", { type: "button", onclick: () => { data.error = null; loadData(); render(); } }, "Try again"));
  if (!data.airports) { loadData(); return h("div.card.muted", "Loading the FAA approach list…"); }
  return null;
}

function cycleNote() {
  const c = data.cycle;
  if (c.outOfDate) return h("div.card.warn", `These charts are from cycle ${c.ident}, which ended on ${c.expires}. The page hasn't been updated yet: use current charts.`);
  return null;
}

let lastQuery = "";

function approachesView() {
  const gate = dataGate();
  if (gate) return [gate];
  const recent = store.get("recentAirports", []).map(findAirport).filter(Boolean);
  const results = h("div.list");
  const show = (q) => {
    lastQuery = q;
    results.replaceChildren(...(q.trim() ? search(q).map(airportRow) : []));
    if (q.trim() && !results.childElementCount) results.append(h("p.muted", "No airport with FAA approach charts matches that."));
  };
  const input = h("input", { type: "search", placeholder: "Airport: KATW, Appleton, Aspen…", value: lastQuery, autocapitalize: "characters",
    autocomplete: "off", spellcheck: false, "aria-label": "Find an airport", oninput: (e) => show(e.target.value) });
  show(lastQuery);
  return [
    cycleNote(),
    h("div.card",
      h("h2", "FAA approaches"),
      h("p.small.muted", { style: "margin:0 0 10px" },
        `Cycle ${data.cycle.ident}, ${data.cycle.effective} to ${data.cycle.expires}. Pick an airport and an approach: Frostline lists the coded altitudes, applies AFMAN 11-202V3 Table 4.4 and corrects what it requires.`),
      input, results),
    recent.length && h("div.section", "Recent"),
    recent.length && h("div.card", h("div.list", recent.map(airportRow))),
    disclaimer(),
  ];
}

function airportView(ident) {
  const gate = dataGate();
  if (gate) return [gate];
  const a = findAirport(ident);
  if (!a) return [h("div.card", `No FAA approach charts for ${ident} in cycle ${data.cycle.ident}. `, h("a", { href: "#/approaches" }, "Search again"))];
  const recent = [a.ident, ...store.get("recentAirports", []).filter((x) => x !== a.ident)].slice(0, 8);
  store.set("recentAirports", recent);
  return [
    cycleNote(),
    h("div", h("a", { href: "#/approaches" }, "‹ Airports")),
    h("div.card",
      h("h2", `${a.ident} · ${titleCase(a.name)}`),
      h("div.small.muted", `${titleCase(a.city)}, ${a.state}${a.faaId && a.faaId !== a.ident ? ` · FAA ${a.faaId}` : ""}`),
      h("div.list", { style: "margin-top:8px" }, a.charts.map((c) =>
        h("a", { href: `#/apt/${encodeURIComponent(a.ident)}/${encodeURIComponent(c.pdf)}` }, h("span", c.title), h("span.chev", "›"))))),
  ];
}

// --- One approach -------------------------------------------------------------------------------------

/** Per-chart entries the pilot makes, kept so coming back to the chart finds them again. */
function chartState(key) {
  const all = store.get("charts", {});
  const s = all[key] || { source: "field", remote: "", other: "", minimums: [{ label: "DA", ft: "" }], extra: [], snowflake: "", mountainous: null, high: null };
  return {
    s,
    save() {
      const now = store.get("charts", {});
      now[key] = s;
      const keys = Object.keys(now);
      if (keys.length > 40) delete now[keys[0]];
      store.set("charts", now);
    },
  };
}

const metar = { station: null, text: "" };

/** The latest observation from the National Weather Service API (US stations, no key): { text, tempC }. */
async function fetchMetar(icao) {
  metar.station = icao;
  try {
    const r = await fetch(`https://api.weather.gov/stations/${encodeURIComponent(icao)}/observations/latest`, { headers: { Accept: "application/geo+json" } });
    if (!r.ok) throw new Error(`HTTP ${r.status}`);
    const p = (await r.json()).properties || {};
    const raw = p.rawMessage || "";
    // The temperature group as reported ("14/07", "M05/M08"): what ATIS gives, in whole degrees.
    const group = raw.match(/\s(M?\d{2})\/(M?\d{2})?(\s|$)/);
    let t = group ? (group[1].startsWith("M") ? -1 : 1) * parseInt(group[1].replace("M", ""), 10) : null;
    if (t == null && p.temperature?.value != null) t = Math.round(p.temperature.value);
    if (t == null) throw new Error("no temperature");
    const time = (raw.match(/\b\d{2}(\d{4})Z\b/) || [])[1];
    const ageMin = p.timestamp ? Math.round((Date.now() - Date.parse(p.timestamp)) / 60000) : null;
    metar.text = `METAR ${icao}${time ? ` ${time}Z` : ""}: ${temp(t)}${ageMin != null && ageMin > 90 ? `, ${Math.round(ageMin / 60)} h old` : ""}`;
    return { text: metar.text, tempC: t };
  } catch {
    metar.text = `Couldn't get a METAR for ${icao}. Enter the temperature yourself.`;
    return { text: metar.text, tempC: null };
  }
}

async function approachView(ident, pdf, renderedBy) {
  const gate = dataGate();
  if (gate) return [gate];
  const a = findAirport(ident);
  const chart = a?.charts.find((c) => c.pdf === pdf);
  if (!a || !chart) return [h("div.card", "That approach isn't in this cycle. ", h("a", { href: `#/apt/${encodeURIComponent(ident)}` }, "Back to the airport"))];

  const airport = await cifpAirport(a.icao, a.faaId);
  if (renderedBy !== renderId) return []; // the user moved on while this loaded
  const approaches = airport ? matchApproaches(chart.title, airport.approaches) : [];
  const key = `${data.cycle.ident}/${pdf}`;
  const opened = charts.get(key);
  if (opened?.open && !opened.open.outlined) return chartScreen(a, chart, airport, approaches, opened.open);
  if (!opened && CHART_RELAY) openFromRelay(key, a, chart, airport, approaches);
  return codedView(a, chart, airport, approaches, charts.get(key));
}

/** The approach from the FAA coded data alone, with the pilot's own minimums: when the chart can't be read. */
function codedView(a, chart, airport, approaches, opened) {
  const pdf = chart.pdf;
  const { s, save } = chartState(`${data.cycle.ident}/${pdf}`);
  const chartUrl = new Cycle(Date.parse(data.cycle.effective + "T00:00:00Z")).chartUrl(pdf);

  const mountainArea = airport ? mountainousAreaAt(airport.lat, airport.lon) : null;
  const mountainous = airport
    ? (mountainArea ? { value: true, source: mountainArea } : { value: false, source: "outside the 14 CFR 95 mountainous areas" })
    : { value: null, source: "airport position not in the CIFP" };

  // Typing only recomputes the results below, so the keyboard stays up; buttons rebuild the page.
  const changed = () => { save(); refresh(); };
  const rebuilt = () => { save(); render(); };
  const digits = (e) => { e.target.value = e.target.value.replace(/\D/g, "").slice(0, 5); return e.target.value; };

  const minimumsCard = h("div.card",
    h("h2", "Minimums from the chart"),
    h("p.small.muted", { style: "margin:0" }, "DA and MDA aren't in the coded data: enter the ones you'll use."),
    s.minimums.map((m, i) => h("div.pair.three",
      h("select", { "aria-label": `Minimum ${i + 1} kind`, onchange: (e) => { m.label = e.target.value; changed(); } },
        ["DA", "MDA"].map((k) => h("option", { value: k, selected: m.label === k }, k))),
      h("div.suffix", { dataset: { suffix: "ft" } }, h("input", { type: "text", inputMode: "numeric", value: m.ft, placeholder: "MSL", "aria-label": `Minimum ${i + 1}`,
        oninput: (e) => { m.ft = digits(e); changed(); } })),
      h("button.text", { type: "button", "aria-label": "Remove", onclick: () => { s.minimums.splice(i, 1); rebuilt(); } }, "✕"))),
    h("button.text", { type: "button", onclick: () => { s.minimums.push({ label: "MDA", ft: "" }); rebuilt(); } }, "+ Add a DA or MDA"),
    h("h2", { style: "margin-top:12px" }, "Other altitudes"),
    h("p.small.muted", { style: "margin:0" }, "Anything on the chart that isn't in the list, such as an emergency safe altitude or one in a note."),
    s.extra.map((m, i) => h("div.pair.three",
      h("label.small", { style: "display:flex;gap:6px;align-items:center" }, h("input", { type: "checkbox", checked: m.esa, onchange: (e) => { m.esa = e.target.checked; changed(); } }), "ESA"),
      h("div.suffix", { dataset: { suffix: "ft" } }, h("input", { type: "text", inputMode: "numeric", value: m.ft, placeholder: "MSL", "aria-label": `Other altitude ${i + 1}`,
        oninput: (e) => { m.ft = digits(e); changed(); } })),
      h("button.text", { type: "button", "aria-label": "Remove", onclick: () => { s.extra.splice(i, 1); rebuilt(); } }, "✕"))),
    h("button.text", { type: "button", onclick: () => { s.extra.push({ ft: "", esa: false }); rebuilt(); } }, "+ Add an altitude"),
    numberField("Snowflake temperature (cold temperature airport), if the chart shows one", s.snowflake, (v) => { s.snowflake = v; changed(); }, { suffix: "°C" }));

  const metarStation = a.icao || airport?.icao || null;
  const metarLine = h("div.small.muted", metar.station === metarStation ? metar.text : "");
  const tempControl = temperatureControl(state.tempC, setTemp, metarStation && h("button.quiet", { type: "button", style: "padding:4px 10px;font-size:13px",
    onclick: async () => {
      metarLine.textContent = "Getting the METAR…";
      const r = await fetchMetar(metarStation);
      metarLine.textContent = r.text;
      if (r.tempC != null) tempControl.set(r.tempC);
    } }, "METAR"));
  const sourceNote = h("div.small.muted", { style: "margin-top:6px" });

  const conditions = h("div.card",
    tempControl,
    metarLine,
    segmented([[Method.FIH_TABLE, "FIH table"], [Method.ICAO_FORMULA, "ICAO formula"]], state.method === Method.CENOR ? Method.FIH_TABLE : state.method,
      (m) => { state.method = m; store.set("method", m); render(); }),
    h("label.field", h("span", "Altimeter source"),
      segmented([["field", "This airport"], ["remote", "Remote"], ["other", "Other"]], s.source, (v) => { s.source = v; rebuilt(); })),
    s.source === "remote" && h("label.field", h("span", "Remote altimeter source (airport ident)"),
      h("input", { type: "text", value: s.remote, autocapitalize: "characters", placeholder: "e.g. KCKN", "aria-label": "Remote altimeter source",
        oninput: (e) => { e.target.value = e.target.value.toUpperCase().replace(/[^A-Z0-9]/g, "").slice(0, 4); s.remote = e.target.value; changed(); } })),
    s.source === "other" && numberField("Altimeter source elevation", s.other, (v) => { s.other = v; changed(); }),
    sourceNote);

  const results = h("div", { style: "display:flex;flex-direction:column;gap:12px" });
  let refreshId = 0;

  async function sourceElevation() {
    if (s.source === "field") {
      if (airport) return [airport.elevationFt, `${airport.icao} field elevation, ${ft(airport.elevationFt)} ft (CIFP)`];
      return [null, "This airport isn't in the FAA coded data: choose Other and enter the elevation."];
    }
    if (s.source === "remote") {
      const id = s.remote.trim();
      if (id.length < 3) return [null, ""];
      const ra = await cifpAirport(findAirport(id)?.icao, id);
      if (ra) return [ra.elevationFt, `${ra.icao} field elevation, ${ft(ra.elevationFt)} ft (CIFP). Enter the DA/MDA raised as the chart's remote altimeter note says (AFMAN 11-202V3 4.52.2).`];
      return [null, `${id} isn't in the FAA coded data: choose Other and enter its elevation.`];
    }
    return [intOrNull(s.other), ""];
  }

  refresh = async () => {
    const id = ++refreshId;
    const [source, note] = await sourceElevation();
    if (id !== refreshId) return;
    sourceNote.textContent = note;
    const openSteps = new Set([...results.querySelectorAll("details[open]")].map((d) => d.dataset.key));
    if (source == null) {
      results.replaceChildren(h("p.muted", { style: "margin:0 4px" }, "Choose the altimeter source to see corrections."));
      return;
    }
    const p = plan({
      tempC: state.tempC,
      method: state.method === Method.CENOR ? Method.FIH_TABLE : state.method,
      sourceElevationFt: source,
      cenor: false,
      approaches,
      msas: airport?.msas || [],
      mountainous,
      mountainousOverride: s.mountainous,
      highIntermediateOverride: s.high,
      snowflakeTempC: intOrNull(s.snowflake),
      minimums: s.minimums.filter((m) => intOrNull(m.ft) != null).map((m) => ({ label: m.label, feet: intOrNull(m.ft) })),
      extra: s.extra.filter((m) => intOrNull(m.ft) != null).map((m) => ({ label: m.esa ? "ESA" : "Chart", feet: intOrNull(m.ft), emergencySafe: m.esa })),
    });

    const factRow = (text, fact, override, set) => h("div.fact",
      h("div", h("div", text), h("div.small.muted", override == null ? `${fact.value == null ? "Not known" : fact.value ? "Yes" : "No"}: ${fact.source}` : "Set by you")),
      h("select", { "aria-label": text, onchange: (e) => { set(e.target.value === "auto" ? null : e.target.value === "yes"); changed(); } },
        h("option", { value: "auto", selected: override == null }, "Frostline"),
        h("option", { value: "yes", selected: override === true }, "Yes"),
        h("option", { value: "no", selected: override === false }, "No")));

    const corrected = p.altitudes.filter((x) => x.corrected).length;
    const atc = p.altitudes.filter((x) => x.adviseAtc);
    results.replaceChildren(...[
      h("div.card.facts",
        h("h2", "AFMAN 11-202V3 Table 4.4"),
        factRow("In a designated mountainous area", mountainous, s.mountainous, (v) => { s.mountainous = v; }),
        factRow("Procedure turn or intermediate altitude 3,000 ft or more above the source", p.facts.highIntermediate, s.high, (v) => { s.high = v; }),
        p.facts.snowflakeTempC != null && h("div.small", `Cold temperature airport: snowflake ${temp(p.facts.snowflakeTempC)}`),
        h("ul.reasons", p.decision.reasons.map((r) => h("li", r)))),
      p.warnings.map((w) => h("div.card.warn", w)),
      h("div.section", `Altitudes · ${corrected} corrected`),
      p.altitudes.map((x, i) => {
        const c = x.calculation;
        const right = c && !c.problem
          ? h("div.cor" + (c.correctionFt > 0 ? ".red" : ""), ft(c.correctedFt))
          : c?.problem ? h("div.small.red", c.problem) : h("div.cor.muted", "—");
        const key = `${x.role}/${x.feet}/${i}`;
        const work = c && steps(c.steps, openSteps.has(key));
        if (work) work.dataset.key = key;
        return h("div.card",
          h("div.planned",
            h("div", h("div.pub", ft(x.feet), x.label && x.role === Role.MINIMUM ? h("span.badge", { style: "margin-left:8px;vertical-align:middle" }, x.label) : null),
              h("div.meta", x.role, x.where.length ? ` · ${x.where.slice(0, 4).join(", ")}${x.where.length > 4 ? "…" : ""}` : "")),
            h("div", right, c && c.correctionFt > 0 && h("div.meta", { style: "text-align:right" }, `+${ft(c.correctionFt)} ft`))),
          h("div.small", { style: "margin-top:6px" }, x.why, x.adviseAtc ? " " : "", x.adviseAtc && h("span.badge.atc", "Tell ATC")),
          work);
      }),
      atc.length > 0 && h("div.card", h("strong", "Tell ATC: "), "corrections outside the final segment (AFMAN 11-202V3 4.51.5): ",
        atc.map((x) => `${ft(x.feet)} → ${ft(x.calculation.correctedFt)}`).join(", "), "."),
    ].flat(Infinity).filter((x) => x != null && x !== false));
  };
  refresh();

  return [
    cycleNote(),
    h("div", h("a", { href: `#/apt/${encodeURIComponent(a.ident)}` }, `‹ ${a.ident}`)),
    h("div.card",
      h("h2", chart.title),
      h("div.small.muted", `${a.ident} · ${titleCase(a.name)} · cycle ${data.cycle.ident}`),
      chartOpener(a, chart, airport, approaches, opened, chartUrl),
      !airport && h("p.small.warn", { style: "padding:8px;border-radius:8px" }, "This airport isn't in the FAA coded data (CIFP). Enter the altitudes from the chart."),
      airport && !approaches.length && h("p.small.warn", { style: "padding:8px;border-radius:8px" }, "This chart has no FAA coded procedure (military and copter charts often don't). Enter its altitudes from the chart below.")),
    conditions,
    results,
    minimumsCard,
    h("footer.note", "The list comes from the FAA's coded data (CIFP) for this approach and all its transitions, so the chart may show fewer. Check each one against the chart and add any the chart shows that aren't here. You are responsible for the altitudes you fly."),
  ];
}

// --- The chart, read and corrected as in the app --------------------------------------------------------

/** Opened charts by cycle/pdf: { loading } | { open } | { error }. Kept for the visit. */
const charts = new Map();
let pdfjsModule = null;

async function pdfjs() {
  if (!pdfjsModule) {
    pdfjsModule = await import("../vendor/pdfjs/pdf.min.mjs");
    pdfjsModule.GlobalWorkerOptions.workerSrc = new URL("../vendor/pdfjs/pdf.worker.min.mjs", import.meta.url).href;
  }
  return pdfjsModule;
}

const makeCanvas = (w, h) => Object.assign(document.createElement("canvas"), { width: w, height: h });

async function openChartBytes(key, bytes, chart, airport, approaches) {
  charts.set(key, { loading: "Reading the chart…" });
  render();
  try {
    const [lib, work] = await Promise.all([pdfjs(), import("./chart/work.js")]);
    const open = await work.openChart(lib, bytes, {
      makeCanvas, airport, approaches,
      standardFontDataUrl: new URL("../vendor/pdfjs/standard_fonts/", import.meta.url).href,
    });
    charts.set(key, { open, work });
  } catch (e) {
    charts.set(key, { error: `Couldn't read the chart: ${e.message || e}` });
  }
  render();
}

/** The chart PDF through the relay, kept in the browser's cache for offline use. */
async function openFromRelay(key, a, chart, airport, approaches) {
  charts.set(key, { loading: "Getting the chart…" });
  const url = `${CHART_RELAY.replace(/\/+$/, "")}/d-tpp/${data.cycle.ident}/${encodeURIComponent(chart.pdf)}`;
  try {
    let r = null;
    const cache = "caches" in self ? await caches.open("frostline-charts") : null;
    if (cache) r = await cache.match(url);
    if (!r) {
      r = await fetch(url);
      if (!r.ok) throw new Error(`HTTP ${r.status}`);
      if (cache) await cache.put(url, r.clone());
    }
    await openChartBytes(key, new Uint8Array(await r.arrayBuffer()), chart, airport, approaches);
  } catch (e) {
    charts.set(key, { error: navigator.onLine ? "Couldn't get the chart from the FAA. Open it below and pick the file, or try again." : "You're offline and this chart hasn't been opened before." });
    render();
  }
}

/** The card part that gets the chart: progress, an error, or a way to open the PDF as a file. */
function chartOpener(a, chart, airport, approaches, opened, chartUrl) {
  const key = `${data.cycle.ident}/${chart.pdf}`;
  const pick = h("input", { type: "file", accept: "application/pdf,.pdf", style: "display:none",
    onchange: async (e) => {
      const f = e.target.files?.[0];
      if (f) openChartBytes(key, new Uint8Array(await f.arrayBuffer()), chart, airport, approaches);
    } });
  return h("div",
    opened?.loading && h("p.small.muted", { style: "margin:10px 0 0" }, opened.loading),
    opened?.error && h("p.small.warn", { style: "padding:8px;border-radius:8px;margin:10px 0 0" }, opened.error),
    opened?.open?.outlined && h("p.small.warn", { style: "padding:8px;border-radius:8px;margin:10px 0 0" },
      "This chart's lettering is drawn as outlines, which the web version can't read yet. The list below comes from the FAA coded data."),
    !opened?.loading && !opened?.open && h("p.small.muted", { style: "margin:10px 0 0" },
      CHART_RELAY ? "" : "To see the corrections drawn on the chart: open the FAA chart, save the PDF to your phone, then pick it here."),
    h("div.chart-link", { style: "display:flex;gap:8px;flex-wrap:wrap" },
      h("a.button.quiet", { href: chartUrl, target: "_blank", rel: "noopener" }, "Open the FAA chart (PDF)"),
      !opened?.loading && !opened?.open && h("button.quiet", { type: "button", onclick: () => pick.click() }, "Pick the chart file"),
      CHART_RELAY && opened?.error && h("button.quiet", { type: "button", onclick: () => { charts.delete(key); render(); } }, "Try again")),
    pick);
}

const SCOPE_TITLE = {
  [Scope.ALL]: ["Correct all altitudes", "all"],
  [Scope.INSIDE_FAF_OR_BELOW_1000]: ["Correct inside the FAF and below 1,000 ft", "faf"],
  [Scope.NONE]: ["No correction required", "none"],
};

/** What a chart's altitude is, for the list: the role first, then the line of minimums or kind. */
function chartScreen(a, chart, airport, approaches, open) {
  const key = `${data.cycle.ident}/${chart.pdf}`;
  const { work } = charts.get(key);
  const all = store.get("chartScreen", {});
  const s = all[key] || { choice: open.fieldElevationFt != null ? "field" : "other", other: "", mountainous: null, high: null, original: false, facts: false };
  const save = () => { const now = store.get("chartScreen", {}); now[key] = s; const k = Object.keys(now); if (k.length > 40) delete now[k[0]]; store.set("chartScreen", now); };
  const rebuilt = () => { save(); render(); };

  const station = a.icao || null;
  const metarLine = h("div.small.muted", metar.station === station ? metar.text : "");
  const tempControl = temperatureControl(state.tempC, setTemp, station && h("button.link", { type: "button",
    onclick: async (e) => {
      e.target.textContent = "· …";
      const r = await fetchMetar(station);
      e.target.textContent = "· METAR";
      metarLine.textContent = r.text;
      if (r.tempC != null) tempControl.set(r.tempC);
    } }, "· METAR"));

  // The remote altimeter source the chart's note names, and its elevation from the CIFP.
  const remoteLabel = h("span");
  let remote = null;
  const chips = h("div.chips");
  const sourceBits = h("div");
  const chip = (on, label, onclick, disabled = false) => h("button.chip" + (on ? ".on" : ""), { type: "button", disabled, "aria-pressed": String(on), onclick }, label);

  const conditions = h("div.card",
    tempControl, metarLine,
    segmented([[Method.FIH_TABLE, "FIH table"], [Method.ICAO_FORMULA, "ICAO formula"]], state.method === Method.CENOR ? Method.FIH_TABLE : state.method,
      (m) => { state.method = m; store.set("method", m); render(); }),
    h("div.small.muted", { style: "margin:12px 0 4px;font-weight:600" }, "Altimeter setting from"),
    chips, sourceBits);

  const decision = h("div");
  const warnings = h("div", { style: "display:flex;flex-direction:column;gap:12px" });
  const picture = h("div.chart-frame", { role: "button", "aria-label": "Show the chart full screen" });
  const list = h("div", { style: "display:flex;flex-direction:column;gap:10px" });
  let shown = null; // the canvas on screen
  let annotatedCanvas = null;

  const toggle = segmented([["corrected", "Corrected"], ["original", "Original"]], s.original ? "original" : "corrected", (v) => {
    s.original = v === "original"; save();
    toggle.querySelectorAll("button").forEach((b, i) => { const on = (i === 1) === s.original; b.classList.toggle("on", on); b.setAttribute("aria-pressed", String(on)); });
    showPicture();
  });
  const shareButton = h("button.round", { type: "button", "aria-label": "Share the corrected chart", onclick: (e) => { e.stopPropagation(); shareChart(); } }, "⇪");
  const fullButton = h("button.round", { type: "button", "aria-label": "Full screen", onclick: (e) => { e.stopPropagation(); fullScreen(); } }, "⤢");
  picture.addEventListener("click", () => fullScreen());

  function showPicture() {
    const c = s.original || !annotatedCanvas ? open.original : annotatedCanvas;
    if (shown === c) return;
    shown = c;
    c.className = "chart";
    picture.replaceChildren(c);
  }

  function fullScreen() {
    const src = shown;
    const img = h("img", { alt: "Approach chart", src: src.toDataURL("image/png") });
    let zoom = 1;
    const box = h("div.viewer-scroll", img);
    // Zoom 1 shows the whole chart: its width fits the screen, or its height on a wide screen.
    const fit = () => Math.min(1, (box.clientHeight / src.height) * src.width / Math.max(1, box.clientWidth));
    const setZoom = (z) => { zoom = Math.max(1, Math.min(8, z)); img.style.width = `${zoom * fit() * 100}%`; };
    const close = () => { overlay.remove(); document.body.style.overflow = ""; };
    const overlay = h("div.viewer",
      box,
      h("div.viewer-bar",
        h("button.round", { type: "button", "aria-label": "Zoom out", onclick: () => setZoom(zoom / 1.5) }, "−"),
        h("button.round", { type: "button", "aria-label": "Zoom in", onclick: () => setZoom(zoom * 1.5) }, "+"),
        h("button.round", { type: "button", "aria-label": "Close", onclick: close }, "✕")));
    // Pinch to zoom, keeping the point between the fingers in place.
    const touches = new Map();
    let start = null;
    box.addEventListener("pointerdown", (e) => { touches.set(e.pointerId, e); });
    box.addEventListener("pointermove", (e) => {
      if (!touches.has(e.pointerId)) return;
      touches.set(e.pointerId, e);
      if (touches.size !== 2) return;
      const [p, q] = [...touches.values()];
      const d = Math.hypot(p.clientX - q.clientX, p.clientY - q.clientY);
      const mx = (p.clientX + q.clientX) / 2, my = (p.clientY + q.clientY) / 2;
      if (!start) { start = { d, zoom, x: (box.scrollLeft + mx) / zoom, y: (box.scrollTop + my) / zoom }; return; }
      setZoom(start.zoom * d / start.d);
      box.scrollLeft = start.x * zoom - mx;
      box.scrollTop = start.y * zoom - my;
    });
    const end = (e) => { touches.delete(e.pointerId); if (touches.size < 2) start = null; };
    box.addEventListener("pointerup", end);
    box.addEventListener("pointercancel", end);
    document.body.style.overflow = "hidden";
    document.body.append(overlay);
    setZoom(1);
  }

  async function shareChart() {
    const c = annotatedCanvas || open.original;
    const blob = await new Promise((res) => c.toBlob(res, "image/png"));
    const name = `${a.ident} ${chart.title} ${temp(state.tempC)}.png`.replace(/[\\/:*?"<>|]/g, "-");
    const file = new File([blob], name, { type: "image/png" });
    if (navigator.canShare?.({ files: [file] })) {
      try { await navigator.share({ files: [file], title: `${a.ident} ${chart.title}` }); } catch { /* cancelled */ }
      return;
    }
    const link = h("a", { href: URL.createObjectURL(blob), download: name });
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 10000);
  }

  function factRow(title, fact, override, set) {
    const found = fact.value == null ? "Unknown" : fact.value ? "Yes" : "No";
    return h("div.fact-row",
      h("div", { style: "font-weight:550" }, title),
      h("div.small", override == null ? `${found}: ${fact.source}` : `Set by you (Frostline found: ${found.toLowerCase()})`),
      h("div.chips", { style: "margin-top:6px" },
        chip(override == null, "As found", () => { set(null); rebuilt(); }),
        chip(override === true, "Yes", () => { set(true); rebuilt(); }),
        chip(override === false, "No", () => { set(false); rebuilt(); })));
  }

  function altitudeCard(x, places) {
    const c = x.calculation;
    const stepsList = c ? [...(x.baseFt !== x.found.feet ? [`Remote altimeter note: ${ft(x.found.feet)} → ${ft(x.baseFt)} ft`] : []), ...c.steps] : null;
    const head = h("div.alt-head",
      h("div", { style: "min-width:0;flex:1" },
        h("div.alt-tags", h("span.badge", x.role),
          x.found.kind !== AltitudeKind.CHARTED && h("span.small.muted", x.found.minimumsLine ?? KIND_LABEL[x.found.kind]),
          places > 1 && h("span.small.muted", `${places} places on the chart`)),
        h("div.alt-context", x.found.context)),
      h("div", { style: "text-align:right" },
        x.corrected
          ? [h("div.alt-value.red", ft(x.correctedFt)),
            h("div.small.muted", `${ft(x.found.feet)}${x.baseFt !== x.found.feet ? ` → ${ft(x.baseFt)}` : ""} + ${ft(c.correctionFt)}`)]
          : h("div.alt-value.muted", ft(x.found.feet))));
    return h("div.card.alt-card",
      head,
      h("div.small.muted", { style: "margin-top:4px" }, x.why),
      x.adviseAtc && h("div", { style: "margin-top:6px" }, h("span.badge.atc", "Advise ATC")),
      stepsList && steps(stepsList));
  }

  let timer = null;
  let evalId = 0;
  refresh = () => {
    clearTimeout(timer);
    timer = setTimeout(evaluateNow, 180); // let the slider settle
  };

  async function evaluateNow() {
    const id = ++evalId;
    const note = open.reading?.remoteAltimeter ?? null;
    if (note && remote?.ident !== note.ident) {
      const ra = await cifpAirport(findAirport(note.ident)?.icao, note.ident);
      remote = ra ? { ident: note.ident, icao: ra.icao, elevationFt: ra.elevationFt } : { ident: note.ident, icao: null, elevationFt: null };
    }
    if (id !== evalId) return;
    // The chips and what goes with them.
    put(chips,
      open.fieldElevationFt != null && chip(s.choice === "field", `${a.ident} · ${ft(open.fieldElevationFt)} ft`, () => { s.choice = "field"; rebuilt(); }),
      note && chip(s.choice === "remote", remote?.elevationFt != null ? `${remote.icao} · ${ft(remote.elevationFt)} ft (remote)` : `${note.ident} (remote)`,
        () => { s.choice = "remote"; rebuilt(); }, remote?.elevationFt == null),
      chip(s.choice === "other", "Other", () => { s.choice = "other"; rebuilt(); }));
    if (!sourceBits.childElementCount || sourceBits.dataset.choice !== s.choice) {
      sourceBits.dataset.choice = s.choice;
      put(sourceBits,
        s.choice === "other" && numberField("Altimeter source elevation", s.other, (v) => { s.other = v; save(); refresh(); }),
        s.choice === "remote" && note && h("div.small.muted", { style: "margin-top:4px" },
          `The chart's remote altimeter note is applied to the DA/MDA first, then the result is corrected from ${remote?.icao ?? note.ident}'s elevation (AFMAN 11-202V3 4.52.2).`),
        open.fieldElevationFt == null && h("div.small.red", { style: "margin-top:4px" },
          "This airport isn't in the FAA coded data and its elevation isn't printed where Frostline could read it: enter it above."));
    }
    let source = null;
    if (s.choice === "field" && open.fieldElevationFt != null) source = { name: a.ident, elevationFt: open.fieldElevationFt, isRemote: false };
    else if (s.choice === "remote" && remote?.elevationFt != null) source = { name: remote.icao, elevationFt: remote.elevationFt, isRemote: true };
    else if (s.choice === "other" && intOrNull(s.other) != null) source = { name: "Other source", elevationFt: intOrNull(s.other), isRemote: true };
    if (!source) {
      decision.replaceChildren(h("p.muted", { style: "margin:0 4px" }, "Choose the altimeter source to see corrections."));
      warnings.replaceChildren(); list.replaceChildren();
      if (!shown) showPicture();
      return;
    }
    const input = { tempC: state.tempC, method: state.method === Method.CENOR ? Method.FIH_TABLE : state.method, source,
      applyRemoteNote: s.choice === "remote", mountainousOverride: s.mountainous, highIntermediateOverride: s.high };
    let result;
    try {
      result = work.evaluate(open, input);
    } catch (e) {
      decision.replaceChildren(h("div.card.warn", `Couldn't work the chart: ${e.message || e}`));
      return;
    }
    if (id !== evalId) return;
    const firstRead = !open.reading;
    open.reading = result.reading;
    if (firstRead && result.reading.remoteAltimeter) refresh(); // add the remote source's chip
    const p = result.plan;

    const [title, tone] = SCOPE_TITLE[p.decision.scope];
    const openSteps = new Set([...list.querySelectorAll("details[open]")].map((d) => d.dataset.key));
    decision.replaceChildren(h("div.card.decision." + tone,
      h("div", { style: "font-size:17px;font-weight:650" }, title),
      h("div.small", { style: "opacity:.8" }, "AFMAN 11-202V3 Table 4.4"),
      p.decision.reasons.map((r) => h("div", { style: "margin-top:2px" }, r)),
      h("button.text", { type: "button", onclick: () => { s.facts = !s.facts; rebuilt(); } }, s.facts ? "Hide the facts" : "The facts behind this"),
      s.facts && h("div.decision-facts",
        factRow("Designated mountainous area (14 CFR 95)", p.facts.mountainous, s.mountainous, (v) => { s.mountainous = v; }),
        factRow("Procedure turn or intermediate altitude 3,000 ft or more above the source", p.facts.highIntermediate, s.high, (v) => { s.high = v; }),
        p.facts.snowflakeTempC != null && h("div", `Cold temperature airport: snowflake ${temp(p.facts.snowflakeTempC)}`))));
    warnings.replaceChildren(...p.warnings.map((w) => h("div.card.warn", w)));

    const old = annotatedCanvas;
    annotatedCanvas = work.annotated(open, result);
    shown = null;
    showPicture();
    if (old) { old.width = 0; old.height = 0; } // let Safari free it now

    // The same altitude printed in the plan view and the profile is one line here.
    const roles = Object.values(ChartRole);
    const order = (x, y) => roles.indexOf(x.role) - roles.indexOf(y.role) || KIND_ORDER.indexOf(x.found.kind) - KIND_ORDER.indexOf(y.found.kind) ||
      (x.role === ChartRole.MINIMUM ? x.found.feet - y.found.feet : y.found.feet - x.found.feet);
    const grouped = (items) => {
      const groups = new Map();
      for (const x of [...items].sort(order)) {
        const k = JSON.stringify([x.found.feet, x.baseFt, x.role, x.found.kind, x.found.minimumsLine, x.correctedFt, x.why]);
        if (!groups.has(k)) groups.set(k, []);
        groups.get(k).push(x);
      }
      return [...groups.values()];
    };
    const corrected = grouped(p.altitudes.filter((x) => x.corrected));
    const rest = grouped(p.altitudes.filter((x) => !x.corrected));
    const card = (g, i) => { const el = altitudeCard(g[0], g.length); const d = el.querySelector("details"); if (d) { d.dataset.key = `${g[0].found.feet}/${g[0].role}/${i}`; d.open = openSteps.has(d.dataset.key); } return el; };
    list.replaceChildren(...[
      h("div.section", `Corrected · ${corrected.length}`),
      !corrected.length && p.altitudes.length && h("p.muted", { style: "margin:0 4px" }, `Nothing on this chart needs correcting at ${temp(state.tempC)}.`),
      corrected.map((g, i) => card(g, i)),
      rest.length && h("div.section", `Not corrected · ${rest.length}`),
      rest.map((g, i) => card(g, i + corrected.length)),
    ].flat(Infinity).filter((x) => x != null && x !== false && x !== 0));
  }
  refresh();
  showPicture();

  // One column on a phone, in the app's order; on a wide screen the chart stays beside the rest.
  return h("div.chart-screen",
    h("div.cs-head",
      cycleNote(),
      h("div", h("a", { href: `#/apt/${encodeURIComponent(a.ident)}` }, `‹ ${a.ident}`)),
      h("div.card",
        h("h2", { style: "margin:0" }, chart.title),
        h("div.small.muted", `${a.ident} · ${titleCase(a.name)} · cycle ${data.cycle.ident}`)),
      conditions,
      decision,
      warnings),
    h("div.cs-chart",
      h("div.chart-bar", toggle, shareButton, fullButton),
      picture),
    h("div.cs-list",
      list,
      h("footer.note", "Frostline reads the altitudes from the chart and checks them against the FAA's coded procedure. Compare the list with the chart before you fly it.")));
}

// --- Routing ---------------------------------------------------------------------------------------------

let renderId = 0;

async function render() {
  const id = ++renderId;
  const route = (location.hash || "#/calc").slice(2).split("/").map(decodeURIComponent);
  document.getElementById("tab-calc").classList.toggle("on", route[0] === "calc" || !route[0]);
  document.getElementById("tab-apr").classList.toggle("on", route[0] === "approaches" || route[0] === "apt");
  refresh = () => {};
  let content;
  if (route[0] === "approaches") content = approachesView();
  else if (route[0] === "apt" && route[2]) content = await approachView(route[1], route[2], id);
  else if (route[0] === "apt") content = airportView(route[1]);
  else content = calculatorView();
  if (id !== renderId) return; // a newer render started while this one waited
  const keepScroll = render.lastRoute === location.hash;
  const y = window.scrollY;
  view().replaceChildren(...[content].flat(Infinity).filter((x) => x != null && x !== false && x !== 0));
  if (keepScroll) window.scrollTo(0, y);
  else window.scrollTo(0, 0);
  render.lastRoute = location.hash;
}

window.addEventListener("hashchange", () => {
  if (location.hash.startsWith("#/apt") || location.hash === "#/approaches") loadData();
  render();
});

if (location.hash.startsWith("#/apt") || location.hash === "#/approaches") loadData();
render();

if ("serviceWorker" in navigator && location.protocol === "https:") {
  navigator.serviceWorker.register("sw.js").catch(() => {});
}
