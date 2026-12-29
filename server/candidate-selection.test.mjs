import assert from "node:assert/strict";
import { selectDiverseCandidates } from "./candidate-selection.mjs";

let passed = 0;
function check(name, fn) {
  fn();
  passed++;
  console.log(`✓ ${name}`);
}

const mk = (sourceName, minsAgo, id) => ({
  id,
  sourceName,
  publishedAtMs: Date.now() - minsAgo * 60_000,
});

check("one flooding source cannot take the whole run", () => {
  const items = [
    ...Array.from({ length: 10 }, (_, i) => mk("Google News AI", i, `g${i}`)),
    mk("OpenAI", 20, "o1"),
    mk("Geektime", 25, "h1"),
    mk("NVIDIA", 30, "n1"),
    mk("Anthropic", 35, "a1"),
  ];
  const picked = selectDiverseCandidates(items, 7, 3);
  assert.equal(picked.length, 7);
  assert.equal(picked.filter((p) => p.sourceName === "Google News AI").length, 3);
  for (const id of ["o1", "h1", "n1", "a1"]) {
    assert.ok(picked.some((p) => p.id === id), `missing ${id}`);
  }
});

check("remaining slots fill by freshness when sources are few", () => {
  const items = Array.from({ length: 6 }, (_, i) => mk("OpenAI", i, `o${i}`));
  const picked = selectDiverseCandidates(items, 4, 3);
  assert.deepEqual(picked.map((p) => p.id), ["o0", "o1", "o2", "o3"]);
});

check("ceiling is not a target: fewer candidates stay fewer", () => {
  const items = [mk("OpenAI", 1, "o1"), mk("NVIDIA", 2, "n1")];
  assert.equal(selectDiverseCandidates(items, 12, 3).length, 2);
  assert.equal(selectDiverseCandidates([], 12, 3).length, 0);
  assert.equal(selectDiverseCandidates(items, 0, 3).length, 0);
});

check("result is newest-first", () => {
  const items = [mk("A", 50, "old"), mk("B", 5, "new"), mk("C", 20, "mid")];
  assert.deepEqual(
    selectDiverseCandidates(items, 3, 3).map((p) => p.id),
    ["new", "mid", "old"],
  );
});

console.log(`candidate-selection: ${passed}/4 passed`);
