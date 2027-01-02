import test from "node:test";
import assert from "node:assert/strict";
import { computeTrends } from "./trends.mjs";
import { buildStoryFingerprint } from "./dedup-utils.mjs";

const nowMs = Date.parse("2027-01-01T12:00:00Z");
const fp = (id, title, ageH = 2) =>
  buildStoryFingerprint({ id, title, publishedAtMs: nowMs - ageH * 3600000 });

test("trends: only >=3 distinct stories in 24h, hebrew label, signature", () => {
  const out = computeTrends(
    [
      fp("1", "OpenAI launches GPT model"),
      fp("2", "ChatGPT gets a new feature from OpenAI"),
      fp("3", "OpenAI announces Sora update"),
      fp("3", "OpenAI announces Sora update"), // same story, counted once
      fp("4", "Claude update from Anthropic"),
      fp("5", "Anthropic releases Claude tool"),
      fp("6", "OpenAI old story", 30), // outside window
    ],
    { nowMs },
  );
  // OpenAI entity and the launch topic both have 3 distinct stories;
  // Anthropic (2) stays below the evidence threshold.
  assert.deepEqual(out.trends.map((t) => t.key), ["ent_openai", "top_launch"]);
  assert.equal(out.trends[0].articleCount, 3);
  assert.ok(out.trends[0].labelHe.includes("OpenAI"));
  assert.equal(out.signature, "ent_openai:3|top_launch:3");
});

test("trends: no evidence -> empty, no invented hot topics", () => {
  const out = computeTrends([fp("1", "NVIDIA chip news")], { nowMs });
  assert.deepEqual(out.trends, []);
  assert.equal(out.signature, "");
});
