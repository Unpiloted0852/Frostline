// Frostline chart relay: a Cloudflare Worker that fetches FAA d-TPP chart PDFs for the Frostline web
// page. The FAA's chart server doesn't let web pages read its files (it sends no CORS header), so
// the page asks this Worker instead. It only fetches chart PDFs from aeronav.faa.gov, and only for
// the Frostline page, so it can't be used as an open proxy.
//
// Set up (free Cloudflare account): Workers & Pages > Create application > the Hello World
// template > Deploy. Then Edit code, replace everything with this file, and Deploy again. The
// Worker's address (https://NAME.SUBDOMAIN.workers.dev) goes in web/js/config.js as CHART_RELAY.
// Or, signed in with `npx wrangler login`, run `npx wrangler deploy` in this folder (wrangler.toml).

const ALLOWED_ORIGINS = ["https://unpiloted0852.github.io"];
const CHART = /^\/d-tpp\/(\d{4})\/([0-9A-Z]{1,20}\.PDF)$/;

export default {
  async fetch(request) {
    const origin = request.headers.get("Origin") || "";
    const allowed = ALLOWED_ORIGINS.includes(origin) ? origin : ALLOWED_ORIGINS[0];
    const cors = { "Access-Control-Allow-Origin": allowed, "Vary": "Origin" };
    if (request.method === "OPTIONS") {
      return new Response(null, { headers: { ...cors, "Access-Control-Allow-Methods": "GET", "Access-Control-Max-Age": "86400" } });
    }
    if (request.method !== "GET") return new Response("Method not allowed", { status: 405, headers: cors });
    const url = new URL(request.url);
    const m = CHART.exec(url.pathname);
    if (!m) return new Response("Not a chart", { status: 404, headers: cors });
    const upstream = await fetch(`https://aeronav.faa.gov/d-tpp/${m[1]}/${m[2]}`, {
      cf: { cacheTtl: 86400, cacheEverything: true },
    });
    if (!upstream.ok) return new Response(`FAA server: ${upstream.status}`, { status: upstream.status, headers: cors });
    const type = upstream.headers.get("Content-Type") || "";
    if (!type.includes("pdf") && !type.includes("octet-stream")) return new Response("Not a PDF", { status: 502, headers: cors });
    return new Response(upstream.body, {
      headers: { ...cors, "Content-Type": "application/pdf", "Cache-Control": "public, max-age=86400" },
    });
  },
};
