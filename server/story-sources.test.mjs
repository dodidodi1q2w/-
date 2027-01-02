import test from "node:test";
import assert from "node:assert/strict";
import {
  additionalSourceEntry,
  attachAdditionalSource,
  mergeAdditionalSources,
  planDbSourceMerges,
} from "./story-sources.mjs";

const item = (over = {}) => ({
  sourceName: "TechCrunch",
  rawTitle: "OpenAI launches a new model",
  sourceUrl: "https://techcrunch.com/2027/01/01/openai-model/?utm_source=rss",
  publishedAtMs: 1000,
  ...over,
});

test("entry: https only, tracking stripped, google wrapper rejected", () => {
  assert.equal(additionalSourceEntry(item()).sourceUrl, "https://techcrunch.com/2027/01/01/openai-model");
  assert.equal(additionalSourceEntry(item({ sourceUrl: "http://x.example/a" })), null);
  assert.equal(additionalSourceEntry(item({ sourceUrl: "https://news.google.com/rss/articles/ABC" })), null);
  assert.equal(additionalSourceEntry(item({ sourceName: " " })), null);
});

test("merge: dedupes by url and outlet, excludes self, caps, newest first", () => {
  const merged = mergeAdditionalSources(
    [item()],
    [
      item({ publishedAtMs: 2000 }),
      item({ sourceName: "The Verge", sourceUrl: "https://www.theverge.com/a", publishedAtMs: 3000 }),
      item({ sourceName: "Self", sourceUrl: "https://openai.com/news/model" }),
    ],
    { selfUrl: "https://openai.com/news/model" },
  );
  assert.deepEqual(merged.map((e) => e.sourceName), ["The Verge", "TechCrunch"]);
});

test("attach: cluster member lands on kept candidate once", () => {
  const kept = { sourceUrl: "https://openai.com/news/model" };
  assert.equal(attachAdditionalSource(kept, item()), true);
  assert.equal(attachAdditionalSource(kept, item()), false);
  assert.equal(kept.additionalSources.length, 1);
});

test("db merge plan: fresh direct only, one per article, capped", () => {
  const nowMs = 10_000_000;
  const fresh = { ...item(), publishedAtMs: nowMs - 60_000 };
  const plan = planDbSourceMerges(
    [
      { articleId: "a1", item: fresh },
      { articleId: "a1", item: { ...fresh, sourceName: "Wired", sourceUrl: "https://wired.com/a" } },
      { articleId: "a2", item: { ...fresh, publishedAtMs: nowMs - 60 * 60_000 } },
      { articleId: "a3", item: { ...fresh, isAggregatorFeed: true } },
      { articleId: "a4", item: { ...fresh, sourceName: "Wired", sourceUrl: "https://wired.com/b" } },
    ],
    { nowMs },
  );
  assert.deepEqual(plan.map((p) => p.articleId), ["a1", "a4"]);
});
