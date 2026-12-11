// Where the page gets FAA chart PDFs. The FAA's server doesn't let web pages read them, so they come
// through a small relay (relay/worker.js in this repository, on a free Cloudflare account).
// Set this to the relay's address, such as "https://frostline-charts.example.workers.dev".
// Left empty, the page asks for the chart as a file instead.
export const CHART_RELAY = "https://frostline-charts.frostline-web.workers.dev";
