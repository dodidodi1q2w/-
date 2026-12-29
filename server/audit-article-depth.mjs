#!/usr/bin/env node
/**
 * Dry-run audit for existing AI Pulse articles that are thin or promise an
 * answer they never give ("asked AI what will replace phones, got an
 * interesting answer" — with no answer in the body).
 *
 * Reads a local JSON export only. It never connects to Firestore, never
 * writes article documents and never rewrites anything. Every proposed
 * repair requires admin approval first.
 *
 * Usage:
 *   node server/audit-article-depth.mjs --input articles.json --out depth-audit.json
 *   node server/audit-article-depth.mjs --input articles.json --limit 300
 *
 * Input may be an array, { articles: [...] }, or Firestore-style
 * { docs: [{ id, data }] }.
 */
import { readFile, writeFile } from "node:fs/promises";
import { assessExistingArticleDepth } from "./article-depth.mjs";

function parseArgs(argv) {
  const args = { input: "", out: "", limit: 300 };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--input") args.input = argv[++i] || "";
    else if (arg === "--out") args.out = argv[++i] || "";
    else if (arg === "--limit") args.limit = Math.max(1, Math.min(2000, Number(argv[++i]) || 300));
    else if (arg === "--help" || arg === "-h") args.help = true;
    else throw new Error(`Unknown argument: ${arg}`);
  }
  return args;
}

function normalizeInput(parsed) {
  const rows = Array.isArray(parsed)
    ? parsed
    : Array.isArray(parsed?.articles)
      ? parsed.articles
      : Array.isArray(parsed?.docs)
        ? parsed.docs
        : [];
  return rows
    .map((row) => ({
      id: String(row?.id || row?.data?.id || ""),
      data: row?.data && typeof row.data === "object" ? row.data : row,
    }))
    .filter((row) => row.id || row.data?.title || row.data?.sourceTitle);
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  if (args.help || !args.input) {
    console.log("Usage: node server/audit-article-depth.mjs --input articles.json [--out depth-audit.json] [--limit 300]");
    process.exit(args.help ? 0 : 1);
  }
  const parsed = JSON.parse(await readFile(args.input, "utf8"));
  const rows = normalizeInput(parsed).slice(0, args.limit);
  const results = rows.map(({ id, data }) => {
    const audit = assessExistingArticleDepth(data);
    return {
      id,
      title: String(data.title || ""),
      sourceTitle: String(data.sourceTitle || ""),
      sourceUrl: String(data.sourceUrl || ""),
      score: audit.score,
      suspect: audit.suspect,
      words: audit.words,
      promise: audit.promise,
      vagueTeaser: audit.vagueTeaser,
      reasons: audit.reasons,
      entities: audit.entities,
      numbers: audit.numbers,
      action: audit.action,
      requiresAdminApproval: audit.suspect,
    };
  });
  const report = {
    generatedAt: new Date().toISOString(),
    firestoreTouched: false,
    checked: results.length,
    suspect: results.filter((r) => r.suspect).length,
    keep: results.filter((r) => !r.suspect).length,
    promiseTeasers: results.filter((r) => r.promise && r.vagueTeaser).length,
    note: "Dry-run only. No article was rewritten. Fetch the exact source, rebuild the fact card and rewrite only after admin approval; if the source has no explicit answer, use a modest title and say so.",
    results: results.sort((a, b) => a.score - b.score),
  };
  const text = JSON.stringify(report, null, 2);
  if (args.out) await writeFile(args.out, text + "\n", "utf8");
  console.log(
    `Depth audit: checked ${report.checked}, suspect ${report.suspect}, keep ${report.keep}, ` +
    `promise teasers ${report.promiseTeasers}, firestoreTouched=false` +
    (args.out ? `, wrote ${args.out}` : ""),
  );
  if (!args.out) console.log(text);
}

main().catch((err) => {
  console.error(`audit-article-depth failed: ${err?.message || err}`);
  process.exit(1);
});
