// Candidate backfill for quota-paced cycles (run 420).
//
// Failure shape: quota pacing capped a cycle at 2 items out of a fresh
// pool of 6, both drafts were rejected by the completeness gate, and the
// other 4 candidates were never tried — the same 2 returned every cycle
// and the monitor failed the run after repeated saved=0 cycles.
//
// Fix: the quota cap is the number of articles we aim to SAVE this cycle,
// not the number we may attempt. Rejected candidates are replaced from
// the same already-deduped pool, in order, until the save target is met,
// the pool is exhausted, or a hard attempt ceiling is hit. The ceiling
// is the unpaced per-cycle maximum, so backfill can never spend more AI
// calls than a normal unpaced cycle would have.

/**
 * Decide the next batch to attempt.
 * @param {object} opts
 * @param {Array} opts.pool ordered candidates (priority order when paced)
 * @param {number} opts.cursor index of the next untried candidate
 * @param {number} opts.savedCount articles saved so far this cycle
 * @param {number} opts.saveTarget quota-paced save ceiling for the cycle
 * @param {number} opts.attemptedCount candidates already sent to AI/gates
 * @param {number} opts.maxAttempts hard ceiling on attempted candidates
 * @returns {{batch: Array, nextCursor: number, done: boolean, reason: string}}
 */
export function planBackfillBatch({
  pool = [],
  cursor = 0,
  savedCount = 0,
  saveTarget = 0,
  attemptedCount = 0,
  maxAttempts = 0,
} = {}) {
  const list = Array.isArray(pool) ? pool : [];
  const start = Math.max(0, Math.floor(Number(cursor) || 0));
  const saved = Math.max(0, Math.floor(Number(savedCount) || 0));
  const target = Math.max(0, Math.floor(Number(saveTarget) || 0));
  const attempted = Math.max(0, Math.floor(Number(attemptedCount) || 0));
  const ceiling = Math.max(0, Math.floor(Number(maxAttempts) || 0));

  if (target === 0 || saved >= target) {
    return { batch: [], nextCursor: start, done: true, reason: "save_target_met" };
  }
  if (start >= list.length) {
    return { batch: [], nextCursor: start, done: true, reason: "pool_exhausted" };
  }
  if (attempted >= ceiling) {
    return { batch: [], nextCursor: start, done: true, reason: "attempt_ceiling" };
  }
  const size = Math.min(target - saved, list.length - start, ceiling - attempted);
  return {
    batch: list.slice(start, start + size),
    nextCursor: start + size,
    done: false,
    reason: attempted === 0 ? "initial_batch" : "backfill_after_rejection",
  };
}
