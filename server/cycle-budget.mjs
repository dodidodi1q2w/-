// Internal time budget for one news cycle and for the 11-cycle job loop.
//
// Why: the workflow starts a cycle every 300s and the job timeout is
// 65 minutes. A cycle that runs longer than 300s does not get its wait
// back — the drift accumulates, and a slow 11th cycle (AI retries across
// two Gemini models + Groq, sequential rewrites, sequential image
// allocation with provider searches/probes, daily maintenance/audit)
// pushed runs 412/413 past 65 minutes and GitHub cancelled them mid-cycle.
// Run 414 succeeded only because that hour had fewer/slower-path
// candidates. The fix is a soft deadline inside the cycle: optional work
// (maintenance enrichment, rewrites, provider image search, extra AI
// chunks) is deferred to the next cycle instead of being killed, so
// saved articles, health and FCM still complete. Nothing is marked seen
// when deferred, so no story is lost and no extra AI quota is burned.

export const DEFAULT_CYCLE_BUDGET_MS = 255_000; // 4m15s, inside the 300s slot
export const DEFAULT_JOB_LOOP_BUDGET_MS = 57 * 60_000; // + setup < 65m timeout
export const JOB_FINAL_RESERVE_MS = 60_000; // health/summary/exit headroom
export const MIN_CYCLE_START_REMAINING_MS = 120_000;

function finitePositive(value, fallback) {
  const n = Number(value);
  return Number.isFinite(n) && n > 0 ? n : fallback;
}

/**
 * @param {object} opts
 * @param {number} opts.startMs cycle start (epoch ms)
 * @param {number} [opts.budgetMs] soft budget for this cycle
 * @param {number} [opts.deadlineMs] absolute deadline; the earlier wins
 * @param {() => number} [opts.nowFn] injectable clock for tests
 */
export function createCycleBudget({
  startMs,
  budgetMs = DEFAULT_CYCLE_BUDGET_MS,
  deadlineMs = 0,
  nowFn = Date.now,
} = {}) {
  const start = Number.isFinite(Number(startMs)) && Number(startMs) >= 0 ? Number(startMs) : nowFn();
  const budget = finitePositive(budgetMs, DEFAULT_CYCLE_BUDGET_MS);
  const absolute = finitePositive(deadlineMs, 0);
  const deadline = absolute > 0 ? Math.min(start + budget, absolute) : start + budget;
  return {
    startMs: start,
    budgetMs: Math.max(0, deadline - start),
    deadlineMs: deadline,
    elapsedMs(now = nowFn()) {
      return Math.max(0, now - start);
    },
    remainingMs(now = nowFn()) {
      return deadline - now;
    },
    exceeded(now = nowFn()) {
      return now >= deadline;
    },
    /** True when optional work needing `reserveMs` afterwards must defer. */
    shouldDefer(reserveMs = 0, now = nowFn()) {
      return deadline - now <= reserveMs;
    },
    /**
     * Timeout for one external call, capped so the call cannot eat the
     * reserve needed afterwards (save + titleIndex + FCM + health).
     * Returns 0 when there is no safe room to start the call at all.
     */
    callTimeoutMs(capMs, reserveMs = 45_000, now = nowFn()) {
      const room = deadline - now - reserveMs;
      if (room < 8_000) return 0;
      return Math.max(1_000, Math.min(finitePositive(capMs, 45_000), room));
    },
  };
}

/**
 * Plan one iteration of the workflow loop. Pure mirror of the shell
 * arithmetic in news.yml so the policy is unit-tested.
 */
export function planCycleStart({
  jobStartMs,
  nowMs,
  jobBudgetMs = DEFAULT_JOB_LOOP_BUDGET_MS,
  cycleBudgetMs = DEFAULT_CYCLE_BUDGET_MS,
  finalReserveMs = JOB_FINAL_RESERVE_MS,
  minRemainingMs = MIN_CYCLE_START_REMAINING_MS,
} = {}) {
  const jobDeadlineMs = jobStartMs + finitePositive(jobBudgetMs, DEFAULT_JOB_LOOP_BUDGET_MS);
  const remainingJobMs = jobDeadlineMs - nowMs;
  if (remainingJobMs < minRemainingMs + finalReserveMs) {
    return { start: false, remainingJobMs, jobDeadlineMs, cycleDeadlineMs: 0, hardCapMs: 0 };
  }
  const cycleDeadlineMs = Math.min(
    nowMs + finitePositive(cycleBudgetMs, DEFAULT_CYCLE_BUDGET_MS),
    jobDeadlineMs - finalReserveMs,
  );
  return {
    start: true,
    remainingJobMs,
    jobDeadlineMs,
    cycleDeadlineMs,
    // Hard kill only as a backstop for a hung await (e.g. Firestore with
    // no client timeout); the soft deadline should finish long before.
    hardCapMs: Math.max(30_000, cycleDeadlineMs - nowMs + 30_000),
  };
}

/** Wait between cycles, never past the point a new cycle could still start. */
export function planCycleWaitMs({
  cycleStartMs,
  nowMs,
  slotMs = 300_000,
  jobStartMs,
  jobBudgetMs = DEFAULT_JOB_LOOP_BUDGET_MS,
  finalReserveMs = JOB_FINAL_RESERVE_MS,
  minRemainingMs = MIN_CYCLE_START_REMAINING_MS,
} = {}) {
  const slotWait = cycleStartMs + slotMs - nowMs;
  if (slotWait <= 0) return 0;
  const latestStartMs =
    jobStartMs + finitePositive(jobBudgetMs, DEFAULT_JOB_LOOP_BUDGET_MS) -
    finalReserveMs - minRemainingMs;
  return Math.max(0, Math.min(slotWait, latestStartMs - nowMs));
}
