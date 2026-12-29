// Diverse candidate selection for the news fetcher.
//
// Why: pure newest-first selection let one aggregator/source flood the
// shortlist with near-identical cluster items, so after dedup/completeness/
// image gates dropped a few, the run published far fewer than the ceiling
// and the lead story barely changed. Selecting with a per-source cap in the
// first pass (then filling any remaining slots by freshness) keeps the feed
// varied without ever padding with old/duplicate/unrelated items: every
// candidate here already passed relevance + freshness + same-story dedup.

/**
 * @param {Array} candidates newest-first, already deduped/relevant/fresh
 * @param {number} max maximum to select (a ceiling, never a target)
 * @param {number} perSourceCap first-pass cap per sourceName
 * @returns {Array} selected candidates, newest-first within each pass
 */
export function selectDiverseCandidates(candidates, max, perSourceCap = 3) {
  const list = Array.isArray(candidates) ? candidates : [];
  const cap = Math.max(0, Math.floor(Number(max) || 0));
  if (cap === 0 || list.length === 0) return [];
  const sourceCap = Math.max(1, Math.floor(Number(perSourceCap) || 1));

  const selected = [];
  const selectedSet = new Set();
  const perSource = new Map();

  // First pass: freshness order, but no single source may flood the run.
  for (const item of list) {
    if (selected.length >= cap) break;
    const source = String(item?.sourceName || "unknown");
    const used = perSource.get(source) || 0;
    if (used >= sourceCap) continue;
    perSource.set(source, used + 1);
    selected.push(item);
    selectedSet.add(item);
  }
  // Second pass: fill remaining slots by freshness regardless of source,
  // so a genuinely big story day from one outlet is not artificially cut.
  if (selected.length < cap) {
    for (const item of list) {
      if (selected.length >= cap) break;
      if (selectedSet.has(item)) continue;
      selected.push(item);
      selectedSet.add(item);
    }
  }
  // Restore strict newest-first order for downstream processing/push.
  return selected.sort(
    (a, b) => Number(b?.publishedAtMs || 0) - Number(a?.publishedAtMs || 0),
  );
}
