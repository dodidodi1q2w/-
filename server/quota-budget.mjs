/**
 * Free-tier quota pacing for the AI Pulse news server.
 *
 * Why this exists (diagnosed 2026-12-30): articles were saved only
 * ~08:00-14:00 UTC every day and then stopped, while News Fetcher runs
 * kept succeeding. 08:00 UTC is midnight Pacific in winter - the daily
 * reset for Gemini free-tier requests-per-day and Firestore Spark quotas.
 * The old code could spend 6-12 Gemini calls per 5-minute cycle (12 items
 * in chunks of 2, plus a rewrite pass), i.e. hundreds of calls by early
 * afternoon Israel time, exhausting a ~500 requests/day free model quota
 * (exact limits vary per project; Google does not guarantee them).
 *
 * This module is pure logic (unit-tested): Pacific-day math, cumulative
 * pacing so quota survives into the evening, and 429 classification so a
 * daily-quota 429 is never retried in a loop.
 */

const PACIFIC_TZ = "America/Los_Angeles";

function pacificParts(nowMs) {
  const fmt = new Intl.DateTimeFormat("en-CA", {
    timeZone: PACIFIC_TZ,
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hour12: false,
  });
  const parts = Object.fromEntries(
    fmt.formatToParts(new Date(nowMs)).map((p) => [p.type, p.value]),
  );
  return {
    year: parts.year,
    month: parts.month,
    day: parts.day,
    hour: Number(parts.hour) % 24,
    minute: Number(parts.minute),
    second: Number(parts.second),
  };
}

/** "2026-12-29" in Pacific time - the quota day key. */
export function pacificDayKey(nowMs = Date.now()) {
  const p = pacificParts(nowMs);
  return `${p.year}-${p.month}-${p.day}`;
}

/** Milliseconds elapsed since Pacific midnight (approx. on DST days). */
export function msSincePacificMidnight(nowMs = Date.now()) {
  const p = pacificParts(nowMs);
  return ((p.hour * 60 + p.minute) * 60 + p.second) * 1000;
}

/** Approx. timestamp of next Pacific midnight (quota reset). */
export function nextPacificMidnightMs(nowMs = Date.now()) {
  return nowMs + (24 * 60 * 60 * 1000 - msSincePacificMidnight(nowMs));
}

/** 0..1 fraction of the Pacific quota day already elapsed. */
export function pacificDayElapsedFraction(nowMs = Date.now()) {
  return Math.min(1, Math.max(0, msSincePacificMidnight(nowMs) / (24 * 60 * 60 * 1000)));
}

/**
 * Cumulative Gemini-call allowance by this point in the Pacific day.
 * A morning burst allowance keeps the feed lively after reset, then the
 * allowance grows linearly so the evening still has quota left.
 */
export function allowedGeminiCallsByNow(nowMs, { dailyBudget = 420, burst = 40 } = {}) {
  return Math.floor(burst + dailyBudget * pacificDayElapsedFraction(nowMs));
}

/**
 * Decide how many items this cycle may send to AI.
 * - Both providers daily-exhausted (or Groq budget spent): 0.
 * - Gemini daily-exhausted but Groq available: top items only (Groq free
 *   tokens/day is tiny next to our prompt size, so it is an emergency
 *   lane for major stories, not a full replacement).
 * - Pacing allowance exceeded: major stories only, small cap.
 * - Otherwise: the normal per-cycle cap.
 */
export function cycleItemCap({
  nowMs = Date.now(),
  baseCap = 6,
  geminiCallsToday = 0,
  dailyBudget = 420,
  burst = 40,
  geminiExhausted = false,
  groqAvailable = false,
  groqCallsToday = 0,
  groqDailyBudget = 18,
} = {}) {
  const groqUsable = groqAvailable && groqCallsToday < groqDailyBudget;
  if (geminiExhausted) {
    return groqUsable
      ? { cap: 2, mode: "groq_emergency", reason: "gemini_daily_quota" }
      : { cap: 0, mode: "exhausted", reason: "ai_daily_quota_exhausted" };
  }
  const allowed = allowedGeminiCallsByNow(nowMs, { dailyBudget, burst });
  if (geminiCallsToday >= dailyBudget) {
    return groqUsable
      ? { cap: 2, mode: "groq_emergency", reason: "gemini_budget_spent" }
      : { cap: 0, mode: "exhausted", reason: "ai_daily_budget_spent" };
  }
  if (geminiCallsToday >= allowed) {
    return { cap: 2, mode: "paced_major_only", reason: "quota_pacing", allowed };
  }
  return { cap: baseCap, mode: "normal", reason: null, allowed };
}

/**
 * Classify a provider 429 body. Google quota errors name the metric,
 * e.g. ".../generate_content_free_tier_requests" with quotaId containing
 * "PerDay" for the daily cap vs "PerMinute" for RPM/TPM.
 * Returns "daily" | "minute" | "unknown".
 */
export function classify429(bodyText = "") {
  const text = String(bodyText || "");
  if (/PerDay|per day|daily|RPD|tokens per day|TPD/i.test(text)) return "daily";
  if (/PerMinute|per minute|RPM|TPM/i.test(text)) return "minute";
  return "unknown";
}

/** Parse Google RetryInfo retryDelay ("57s") or Groq retry-after seconds. */
export function parseRetryDelayMs(bodyText = "", headers = null) {
  const headerVal =
    headers && typeof headers.get === "function"
      ? headers.get("retry-after")
      : headers?.["retry-after"];
  const headerSecs = Number(headerVal);
  if (Number.isFinite(headerSecs) && headerSecs > 0) return headerSecs * 1000;
  const match = String(bodyText || "").match(/"retryDelay"\s*:\s*"([\d.]+)s"/);
  if (match) return Math.round(Number(match[1]) * 1000);
  return 0;
}
