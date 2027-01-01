import assert from "node:assert/strict";
import { planBackfillBatch } from "./candidate-backfill.mjs";

let passed = 0;
function check(name, fn) {
  fn();
  passed++;
  console.log(`✓ ${name}`);
}

const pool = ["a", "b", "c", "d", "e", "f"];

// Run 420 shape: cap 2 of 6, both rejected -> try c,d, then e,f.
check("rejected first batch backfills from the same pool (run 420)", () => {
  let plan = planBackfillBatch({ pool, cursor: 0, savedCount: 0, saveTarget: 2, attemptedCount: 0, maxAttempts: 6 });
  assert.deepEqual(plan.batch, ["a", "b"]);
  plan = planBackfillBatch({ pool, cursor: plan.nextCursor, savedCount: 0, saveTarget: 2, attemptedCount: 2, maxAttempts: 6 });
  assert.deepEqual(plan.batch, ["c", "d"]);
  assert.equal(plan.reason, "backfill_after_rejection");
  plan = planBackfillBatch({ pool, cursor: plan.nextCursor, savedCount: 1, saveTarget: 2, attemptedCount: 4, maxAttempts: 6 });
  assert.deepEqual(plan.batch, ["e"]);
});

check("stops when the save target is met", () => {
  const plan = planBackfillBatch({ pool, cursor: 2, savedCount: 2, saveTarget: 2, attemptedCount: 2, maxAttempts: 6 });
  assert.equal(plan.done, true);
  assert.equal(plan.reason, "save_target_met");
  assert.deepEqual(plan.batch, []);
});

check("hard attempt ceiling prevents quota burn / loops", () => {
  const plan = planBackfillBatch({ pool, cursor: 4, savedCount: 0, saveTarget: 2, attemptedCount: 6, maxAttempts: 6 });
  assert.equal(plan.done, true);
  assert.equal(plan.reason, "attempt_ceiling");
  const partial = planBackfillBatch({ pool, cursor: 0, savedCount: 0, saveTarget: 6, attemptedCount: 5, maxAttempts: 6 });
  assert.deepEqual(partial.batch, ["a"]);
});

check("pool exhaustion and zero target end cleanly", () => {
  assert.equal(
    planBackfillBatch({ pool, cursor: 6, savedCount: 0, saveTarget: 2, attemptedCount: 6, maxAttempts: 12 }).reason,
    "pool_exhausted",
  );
  assert.equal(
    planBackfillBatch({ pool, cursor: 0, savedCount: 0, saveTarget: 0, attemptedCount: 0, maxAttempts: 6 }).done,
    true,
  );
  assert.deepEqual(planBackfillBatch({}).batch, []);
});

check("no candidate is attempted twice across batches", () => {
  const seen = [];
  let cursor = 0;
  let attempted = 0;
  for (let i = 0; i < 10; i++) {
    const plan = planBackfillBatch({ pool, cursor, savedCount: 0, saveTarget: 2, attemptedCount: attempted, maxAttempts: 6 });
    if (plan.done) break;
    seen.push(...plan.batch);
    attempted += plan.batch.length;
    cursor = plan.nextCursor;
  }
  assert.deepEqual(seen, pool);
  assert.equal(new Set(seen).size, seen.length);
});

console.log(`candidate-backfill: ${passed}/5 passed`);
