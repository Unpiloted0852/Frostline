// Screenshots of the page at phone and computer widths, for checking the look in CI:
//   node test/shots.mjs http://localhost:8080 <chart pdf> <out dir>
// Waits for each view to finish (the chart read and drawn) rather than for a fixed time.
// Prints each picture as JPEG base64 between "SHOT-BEGIN name" and "SHOT-END", and the page's errors.
import puppeteer from "puppeteer-core";
import { mkdirSync, writeFileSync } from "node:fs";

const [base, pdf, out = "shots"] = process.argv.slice(2);
mkdirSync(out, { recursive: true });
const browser = await puppeteer.launch({ executablePath: "/usr/bin/google-chrome", args: ["--no-sandbox"] });
const sizes = { phone: { width: 390, height: 844, deviceScaleFactor: 2, isMobile: true, hasTouch: true }, computer: { width: 1440, height: 900 } };
const routes = { calc: "#/calc", airports: "#/approaches", airport: "#/apt/ASE", chart: `#/apt/ASE/${pdf}` };

const runs = [...Object.keys(sizes).flatMap((size) => Object.keys(routes).map((name) => [size, name, false])), ["phone", "chart", true]];
for (const [size0, name, dark] of runs) {
  const viewport = sizes[size0], route = routes[name], size = dark ? `${size0}-dark` : size0;
  {
    const page = await browser.newPage();
    const errors = [];
    page.on("pageerror", (e) => errors.push(String(e)));
    page.on("console", (m) => m.type() === "error" && errors.push(m.text()));
    await page.setViewport(viewport);
    if (dark) await page.emulateMediaFeatures([{ name: "prefers-color-scheme", value: "dark" }]);
    await page.goto(`${base}/${route}`, { waitUntil: "networkidle0" });
    if (name === "chart") {
      await page.waitForSelector(".chart-frame canvas", { timeout: 60000 }).catch(() => errors.push("the chart was not drawn within 60 s"));
    }
    await new Promise((r) => setTimeout(r, 800));
    const shots = [[`${size}-${name}`, page]];
    for (const [shot] of shots) {
      const file = `${out}/${shot}.jpg`;
      const buf = await page.screenshot({ path: file, fullPage: true, type: "jpeg", quality: 60 });
      const wide = await page.evaluate(() => document.documentElement.scrollWidth > innerWidth + 1);
      console.log(`== ${shot}: ${errors.length ? errors.join(" | ") : "no errors"}${wide ? " | PAGE SCROLLS SIDEWAYS" : ""}`);
      console.log(`SHOT-BEGIN ${shot}\n${Buffer.from(buf).toString("base64")}\nSHOT-END`);
    }
    if (name === "chart") {
      // The full-screen chart viewer.
      const frame = await page.$(".chart-frame");
      if (frame) {
        await frame.click();
        await new Promise((r) => setTimeout(r, 600));
        const buf = await page.screenshot({ type: "jpeg", quality: 60 });
        writeFileSync(`${out}/${size}-viewer.jpg`, buf);
        console.log(`SHOT-BEGIN ${size}-viewer\n${Buffer.from(buf).toString("base64")}\nSHOT-END`);
      }
    }
    await page.close();
  }
}
await browser.close();
