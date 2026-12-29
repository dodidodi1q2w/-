#!/usr/bin/env node
/**
 * Dry-run audit for existing AI Pulse article images.
 *
 * Reads a local JSON export only. It never connects to Firestore, never
 * writes article documents, and never replaces an image. With
 * --fetch-source it reads each suspect article's exact source page to look
 * for a more relevant candidate; the output still requires admin approval.
 *
 * Usage:
 *   node server/audit-article-images.mjs --input articles.json --out image-audit.json
 *   node server/audit-article-images.mjs --input articles.json --fetch-source --limit 100
 *
 * Input may be an array, { articles: [...] }, or Firestore-style
 * { docs: [{ id, data }] }. Each article may include imageCandidates[].
 */
import { readFile, writeFile } from "node:fs/promises";
import {
  assessExistingArticleImage,
  extractRankedImageCandidatesFromHtml,
  planExistingImageRepairs,
} from "./image-utils.mjs";

function parseArgs(argv) {
  const args = { input: "", out: "", fetchSource: false, limit: 300 };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--input") args.input = argv[++i] || "";
    else if (arg === "--out") args.out = argv[++i] || "";
    else if (arg === "--fetch-source") args.fetchSource = true;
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
  return rows.map((row) => ({
    id: String(row?.id || row?.data?.id || ""),
    data: row?.data && typeof row.data === "object" ? row.data : row,
  })).filter((row) => row.id || row.data?.title || row.data?.sourceTitle);
}

async function fetchExactSourceCandidates(data) {
  const sourceUrl = String(data?.sourceUrl || "");
  if (!sourceUrl.startsWith("https://")) return [];
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 7000);
  try {
    const res = await fetch(sourceUrl, {
      redirect: "follow",
      signal: controller.signal,
      headers: {
        "User-Agent": "Mozilla/5.0 (compatible; AI-Pulse-ImageAudit/1.0)",
        Accept: "text/html,application/xhtml+xml",
      },
    });
    if (!res.ok || !(res.headers.get("content-type") || "").includes("text/html")) return [];
    const html = (await res.text()).slice(0, 350000);
    return extractRankedImageCandidatesFromHtml(html, res.url || sourceUrl, {
      title: data.sourceTitle || data.title || "",
      translatedTitle: data.title || "",
      summary: data.summary || "",
      category: data.category || "ai",
      sourceName: data.sourceName || "",
      sourceUrl,
    });
  } catch {
    return [];
  } finally {
    clearTimeout(timer);
  }
}

export async function buildImageAuditReport(articles, { fetchSource = false, limit = 300 } = {}) {
  const bounded = articles.slice(0, limit);
  const candidateMap = {};
  for (const item of bounded) {
    const data = item.data || {};
    const assessment = assessExistingArticleImage(data);
    if (!assessment.needsRepair && !assessment.suspect) continue;
    candidateMap[item.id] = Array.isArray(data.imageCandidates) ? data.imageCandidates : [];
    if (fetchSource) {
      const exactSourceCandidates = await fetchExactSourceCandidates(data);
      candidateMap[item.id] = [...candidateMap[item.id], ...exactSourceCandidates];
    }
  }
  const rows = planExistingImageRepairs(bounded, candidateMap);
  return {
    generatedAt: new Date().toISOString(),
    dryRun: true,
    firestoreTouched: false,
    checked: bounded.length,
    suspectOrNeedsRepair: rows.length,
    replaceAfterAdminApproval: rows.filter((r) => r.action === "replace_after_admin_approval").length,
    keepAndMarkNeedsRepair: rows.filter((r) => r.action === "keep_and_mark_needs_repair_no_safe_replacement").length,
    rows,
  };
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  if (args.help || !args.input) {
    console.log("Usage: node server/audit-article-images.mjs --input articles.json [--out image-audit.json] [--fetch-source] [--limit 300]");
    process.exit(args.help ? 0 : 2);
  }
  const parsed = JSON.parse(await readFile(args.input, "utf8"));
  const articles = normalizeInput(parsed);
  const report = await buildImageAuditReport(articles, args);
  const json = `${JSON.stringify(report, null, 2)}\n`;
  if (args.out) {
    await writeFile(args.out, json, "utf8");
    console.log(
      `Dry-run image audit: checked ${report.checked}, suspect/needs-repair ${report.suspectOrNeedsRepair}, ` +
      `replace-after-admin-approval ${report.replaceAfterAdminApproval}, keep-and-mark ${report.keepAndMarkNeedsRepair}. ` +
      `Wrote ${args.out}. Firestore was not touched.`
    );
  } else {
    process.stdout.write(json);
  }
}

if (import.meta.url === `file://${process.argv[1]}`) {
  main().catch((err) => {
    console.error(`Image audit failed: ${err?.message || err}`);
    process.exit(1);
  });
}
