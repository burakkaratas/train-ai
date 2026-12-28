// JS bütçesi (ADR-0100): her uygulamanın ilk yükte indirdiği JavaScript, gzip ile. Neyin ilk yük olduğunu derlenen index.html
// söyler (script ve modulepreload); sonradan yüklenen parça (dynamic import) sayılmaz.
//   pnpm run build && pnpm run budget
// Bütçe aşıldıysa önce neyin büyüdüğüne bakılır; sınır ancak bilerek ve gerekçesiyle artırılır.
import { appendFileSync, readFileSync } from "node:fs";
import { gzipSync } from "node:zlib";

const KB = 1000;
/** kB, gzip. Bugünkü boyut + ~%5. */
const BUDGETS = { customer: 165, provider: 161 };

const rows = Object.entries(BUDGETS).map(([app, budget]) => {
  const dist = new URL(`apps/${app}/dist/`, import.meta.url);
  const html = readFileSync(new URL("index.html", dist), "utf8");
  const base = app === "customer" ? "/" : `/${app}/`;
  const files = [...html.matchAll(/(?:src|href)="([^"]+\.js)"/g)].map((match) => match[1].slice(base.length));
  if (files.length === 0) {
    throw new Error(`${app}: index.html hiç JavaScript yüklemiyor; ölçülen şey yanlış`);
  }
  const size = files.reduce((sum, file) => sum + gzipSync(readFileSync(new URL(file, dist))).length, 0) / KB;
  return { app, size, budget, over: size > budget };
});

const table = [
  "| Uygulama | İlk yük JS (gzip) | Bütçe |",
  "|---|---|---|",
  ...rows.map(({ app, size, budget, over }) => `| ${app} | ${size.toFixed(1)} kB${over ? " ❌" : ""} | ${budget} kB |`),
].join("\n");
console.log(table);
if (process.env.GITHUB_STEP_SUMMARY) {
  appendFileSync(process.env.GITHUB_STEP_SUMMARY, `### JS bütçesi\n\n${table}\n`);
}
for (const { app, size, budget } of rows.filter((row) => row.over)) {
  console.error(`::error::${app}: ilk yük JS ${size.toFixed(1)} kB, bütçe ${budget} kB (gzip)`);
  process.exitCode = 1;
}
