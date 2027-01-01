import test from "node:test";
import assert from "node:assert/strict";
import {
  createCycleBudget,
  planCycleStart,
  planCycleWaitMs,
  DEFAULT_CYCLE_BUDGET_MS,
} from "./cycle-budget.mjs";

test("cycle budget: soft deadline inside the 300s slot", () => {
  const b = createCycleBudget({ startMs: 1_000_000 });
  assert.equal(b.budgetMs, DEFAULT_CYCLE_BUDGET_MS);
  assert.ok(b.budgetMs < 300_000);
  assert.equal(b.remainingMs(1_000_000), DEFAULT_CYCLE_BUDGET_MS);
  assert.equal(b.exceeded(1_000_000 + DEFAULT_CYCLE_BUDGET_MS), true);
  assert.equal(b.shouldDefer(45_000, 1_000_000 + 220_000), true);
  assert.equal(b.shouldDefer(45_000, 1_000_000 + 60_000), false);
});

test("cycle budget: absolute job deadline wins over per-cycle budget", () => {
  const b = createCycleBudget({ startMs: 0, budgetMs: 255_000, deadlineMs: 120_000 });
  assert.equal(b.deadlineMs, 120_000);
  assert.equal(b.budgetMs, 120_000);
});

test("call timeout is capped by remaining room minus reserve", () => {
  const b = createCycleBudget({ startMs: 0, budgetMs: 255_000 });
  // Plenty of room: full cap.
  assert.equal(b.callTimeoutMs(45_000, 45_000, 0), 45_000);
  // 100s left, 45s reserve: at most 55s, capped at 45s.
  assert.equal(b.callTimeoutMs(45_000, 45_000, 155_000), 45_000);
  // 60s left, 45s reserve: only 15s for the call.
  assert.equal(b.callTimeoutMs(45_000, 45_000, 195_000), 15_000);
  // Under 8s of room: do not start the call at all.
  assert.equal(b.callTimeoutMs(45_000, 45_000, 210_000), 0);
});

test("11 on-slot cycles fit the job budget with reserve", () => {
  const jobStartMs = 0;
  let nowMs = 0;
  for (let cycle = 1; cycle <= 11; cycle++) {
    const plan = planCycleStart({ jobStartMs, nowMs });
    assert.equal(plan.start, true, `cycle ${cycle} should start`);
    assert.ok(plan.cycleDeadlineMs <= plan.jobDeadlineMs - 60_000);
    // Cycle uses its whole soft budget, then waits to the 300s slot.
    const cycleStartMs = nowMs;
    nowMs = plan.cycleDeadlineMs;
    if (cycle < 11) {
      nowMs += planCycleWaitMs({ cycleStartMs, nowMs, jobStartMs });
      assert.equal(nowMs, cycleStartMs + 300_000);
    }
  }
  // 10 slots + last soft budget = 54m15s of loop, inside 57m budget.
  assert.equal(nowMs, 10 * 300_000 + DEFAULT_CYCLE_BUDGET_MS);
  assert.ok(nowMs < 57 * 60_000);
});

test("slow cycles cannot drift past the job deadline (412/413 shape)", () => {
  const jobStartMs = 0;
  let nowMs = 0;
  let started = 0;
  for (let cycle = 1; cycle <= 11; cycle++) {
    const plan = planCycleStart({ jobStartMs, nowMs });
    if (!plan.start) break;
    started++;
    // Worst case: every cycle overruns its soft budget by the 30s hard
    // grace (hung await killed by the workflow backstop).
    nowMs = plan.cycleDeadlineMs + 30_000;
    nowMs += planCycleWaitMs({ cycleStartMs: nowMs - 285_000, nowMs, jobStartMs });
    assert.ok(nowMs <= 57 * 60_000, `after cycle ${cycle}: ${nowMs}`);
  }
  assert.ok(started >= 10, `expected most cycles to run, got ${started}`);
});

test("a late cycle is skipped cleanly instead of being cancelled mid-save", () => {
  const plan = planCycleStart({ jobStartMs: 0, nowMs: 56 * 60_000 });
  assert.equal(plan.start, false);
});

test("wait never sleeps past the last safe cycle start", () => {
  const wait = planCycleWaitMs({
    cycleStartMs: 53 * 60_000,
    nowMs: 53 * 60_000 + 10_000,
    jobStartMs: 0,
  });
  // Latest start = 57m - 60s reserve - 120s minimum = 54m.
  assert.equal(53 * 60_000 + 10_000 + wait, 54 * 60_000);
});
