// Additional sources for the same story, recorded server-side.
//
// Before this, a duplicate candidate from another outlet was dropped in
// clustering and lost: the website could only derive "additional sources"
// from articles that were already in Firestore, so outlets the server had
// prevented as duplicates never appeared. Now the kept candidate carries
// the cluster members and they are saved on the article as
// `additionalSources` (same field name the website already renders).
// A fresh outlet joining an already-published story is merged into that
// article doc, bounded so re-fetched feed items cannot burn quota.

import { normalizeUrl } from "./dedup-utils.mjs";

export const ADDITIONAL_SOURCES_MAX = 8;
// Only a just-published duplicate counts as "joining" an existing article;
// older feed items reappear every cycle and must not trigger reads/writes.
export const DB_SOURCE_MERGE_FRESH_MS = 15 * 60 * 1000;
export const DB_SOURCE_MERGE_MAX_PER_CYCLE = 3;

function cleanText(value, max) {
  return String(value || "").replace(/\s+/g, " ").trim().slice(0, max);
}

/** One additional-source entry from a candidate, or null if unusable. */
export function additionalSourceEntry(item) {
  if (!item) return null;
  const sourceUrl = normalizeUrl(item.sourceUrl || "");
  if (!sourceUrl) return null; // https only, tracking params stripped
  // A Google News wrapper is not a source a reader can open as the outlet.
  try {
    if (new URL(sourceUrl).hostname.endsWith("news.google.com")) return null;
  } catch {
    return null;
  }
  const sourceName = cleanText(item.sourceName, 80);
  if (!sourceName) return null;
  return {
    sourceName,
    sourceTitle: cleanText(item.rawTitle || item.sourceTitle || item.title, 180),
    sourceUrl,
    publishedAtMs: Number(item.publishedAtMs || 0) || 0,
  };
}

/**
 * Merge entries into an existing additionalSources list: deduped by
 * normalized URL and by outlet name, self URL excluded, newest first,
 * capped. Returns a new array; inputs are not mutated.
 */
export function mergeAdditionalSources(existing, entries, { selfUrl = "", max = ADDITIONAL_SOURCES_MAX } = {}) {
  const selfKey = normalizeUrl(selfUrl || "") || "";
  const byUrl = new Map();
  const seenNames = new Set();
  const push = (entry) => {
    const clean = additionalSourceEntry(entry);
    if (!clean) return;
    if (selfKey && clean.sourceUrl === selfKey) return;
    if (byUrl.has(clean.sourceUrl)) return;
    const nameKey = clean.sourceName.toLowerCase();
    if (seenNames.has(nameKey)) return;
    byUrl.set(clean.sourceUrl, clean);
    seenNames.add(nameKey);
  };
  for (const entry of Array.isArray(existing) ? existing : []) push(entry);
  for (const entry of Array.isArray(entries) ? entries : []) push(entry);
  return [...byUrl.values()]
    .sort((a, b) => b.publishedAtMs - a.publishedAtMs)
    .slice(0, Math.max(0, max));
}

/** Attach a duplicate candidate to the kept candidate's cluster. */
export function attachAdditionalSource(keptItem, dupItem) {
  if (!keptItem || !dupItem || keptItem === dupItem) return false;
  const entry = additionalSourceEntry(dupItem);
  if (!entry) return false;
  const before = Array.isArray(keptItem.additionalSources) ? keptItem.additionalSources.length : 0;
  keptItem.additionalSources = mergeAdditionalSources(keptItem.additionalSources, [entry], {
    selfUrl: keptItem.sourceUrl,
  });
  return keptItem.additionalSources.length > before;
}

/**
 * Plan bounded merges of fresh duplicate outlets into already-published
 * articles. `matches` is [{ articleId, item }] where item is the duplicate
 * candidate. Direct outlets only (aggregator wrappers add no source),
 * fresh window only, one merge per article per cycle, hard cap.
 */
export function planDbSourceMerges(matches, { nowMs = Date.now(), max = DB_SOURCE_MERGE_MAX_PER_CYCLE } = {}) {
  const planned = [];
  const seenArticles = new Set();
  for (const match of Array.isArray(matches) ? matches : []) {
    if (planned.length >= max) break;
    const articleId = String(match?.articleId || "").trim();
    const item = match?.item;
    if (!articleId || !item || seenArticles.has(articleId)) continue;
    if (item.isAggregatorFeed) continue;
    const publishedAtMs = Number(item.publishedAtMs || 0);
    if (!publishedAtMs || nowMs - publishedAtMs > DB_SOURCE_MERGE_FRESH_MS) continue;
    const entry = additionalSourceEntry(item);
    if (!entry) continue;
    seenArticles.add(articleId);
    planned.push({ articleId, entry });
  }
  return planned;
}
