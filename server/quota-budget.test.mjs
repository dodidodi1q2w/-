import { test } from "node:test";
import assert from "node:assert/strict";
import {
  pacificDayKey,
  pacificDayElapsedFraction,
  nextPacificMidnightMs,
  allowedGeminiCallsByNow,
  cycleItemCap,
  classify429,
  parseRetryDelayMs,
} from "./quota-budget.mjs";

// 2026-12-29 13:30 UTC = 05:30 Pacific (winter, UTC-8) = 15:30 Israel.
// This is when the last article of the day was saved in production.
const LAST_SAVE_MS = Date.UTC(2026, 11, 29, 13, 30);
// 2026-12-29 08:00 UTC = Pacific midnight = quota reset = 10:00 Israel.
const RESET_MS = Date.UTC(2026, 11, 29, 8, 0);

test("pacific day key and reset math", () => {
  assert.equal(pacificDayKey(RESET_MS), "2026-12-29");
  assert.equal(pacificDayKey(RESET_MS - 60_000), "2026-12-28");
  assert.ok(Math.abs(nextPacificMidnightMs(RESET_MS) - (RESET_MS + 24 * 3600_000)) < 60_000);
  const frac = pacificDayElapsedFraction(LAST_SAVE_MS);
  assert.ok(frac > 0.2 && frac < 0.26, `fraction ${frac}`);
});

test("pacing allowance grows across the day and reserves evening quota", () => {
  const morning = allowedGeminiCallsByNow(RESET_MS + 3600_000); // 11:00 Israel
  const afternoon = allowedGeminiCallsByNow(LAST_SAVE_MS); // 15:30 Israel
  const evening = allowedGeminiCallsByNow(Date.UTC(2026, 11, 29, 18, 0)); // 20:00 Israel
  assert.ok(morning < afternoon && afternoon < evening);
  // By 15:30 Israel only ~90 of the 320 news budget may be spent, so the
  // old burn rate (hundreds of calls by then) is paced down instead of
  // exhausting the whole day; evening still has most of the budget left.
  assert.ok(afternoon >= 70 && afternoon <= 110, `afternoon ${afternoon}`);
  assert.ok(evening >= 130 && evening <= 180, `evening ${evening}`);
  // Burst is inside the budget: allowance never exceeds the daily budget.
  assert.ok(allowedGeminiCallsByNow(RESET_MS + 24 * 3600_000) <= 320);
});

test("cycle cap: normal, paced, groq emergency, exhausted", () => {
  assert.equal(cycleItemCap({ nowMs: LAST_SAVE_MS, geminiCallsToday: 10 }).cap, 6);
  // Over allowance: WAIT (cap 0), not the old fixed cap 2 that burned
  // ~24 calls/hour against a ~13/hour allowance and never caught up.
  const paced = cycleItemCap({ nowMs: LAST_SAVE_MS, geminiCallsToday: 300 });
  assert.equal(paced.cap, 0);
  assert.equal(paced.mode, "paced_wait");
  assert.equal(paced.reason, "quota_pacing_wait");
  assert.ok(paced.retryAfterMs > 0);
  // Near allowance: cap is sized by remaining CALLS, not a fixed item cap.
  const allowed = allowedGeminiCallsByNow(LAST_SAVE_MS);
  const nearCap = cycleItemCap({
    nowMs: LAST_SAVE_MS,
    geminiCallsToday: allowed - 2,
  });
  assert.equal(nearCap.cap, 2);
  assert.equal(nearCap.mode, "paced");
  const emergency = cycleItemCap({
    nowMs: LAST_SAVE_MS,
    geminiExhausted: true,
    groqAvailable: true,
    groqCallsToday: 3,
  });
  assert.equal(emergency.cap, 2);
  assert.equal(emergency.mode, "groq_emergency");
  const dead = cycleItemCap({
    nowMs: LAST_SAVE_MS,
    geminiExhausted: true,
    groqAvailable: true,
    groqCallsToday: 12,
  });
  assert.equal(dead.cap, 0);
  assert.equal(dead.mode, "exhausted");
  const budgetSpent = cycleItemCap({
    nowMs: LAST_SAVE_MS,
    geminiCallsToday: 320,
    groqAvailable: false,
  });
  assert.equal(budgetSpent.cap, 0);
});

test("429 classification: daily vs minute", () => {
  assert.equal(
    classify429('{"error":{"details":[{"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier"}]}}'),
    "daily",
  );
  assert.equal(classify429("quotaId: GenerateRequestsPerMinutePerProjectPerModel"), "minute");
  assert.equal(classify429("rate limit exceeded"), "unknown");
  assert.equal(parseRetryDelayMs('{"retryDelay": "57s"}'), 57_000);
  assert.equal(parseRetryDelayMs("", { "retry-after": "12" }), 12_000);
});

test("simulated day: pacing never exhausts budget before evening", () => {
  // 5-minute cycles all Pacific day, worst case: every cycle has fresh
  // candidates and spends cap calls (1 charged call per item).
  let calls = 0;
  let items = 0;
  let eveningCalls = null;
  for (let min = 0; min < 24 * 60; min += 5) {
    const nowMs = RESET_MS + min * 60_000;
    if (min === 12 * 60) eveningCalls = calls; // 20:00 Israel
    const { cap } = cycleItemCap({ nowMs, geminiCallsToday: calls });
    calls += cap;
    items += cap;
    assert.ok(calls <= 320, `calls ${calls} at minute ${min}`);
  }
  assert.ok(items >= 200, `items ${items}`);
  // At 20:00 Israel at most ~half the budget is spent: evening publishes.
  assert.ok(eveningCalls <= 180, `eveningCalls ${eveningCalls}`);
});
