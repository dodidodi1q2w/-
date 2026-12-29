import test from "node:test";
import assert from "node:assert/strict";
import {
  articleRichnessScore,
  buildStoryFingerprint,
  decodeGoogleNewsUrlFast,
  docIdForUrl,
  isRelevantCandidate,
  isSameStory,
  normalizeImageKey,
  normalizeUrl,
} from "./dedup-utils.mjs";

test("normalizeUrl strips tracking params, AMP/mobile hosts & paths, and trailing slashes", () => {
  const a = normalizeUrl("https://m.techcrunch.com/2026/05/01/openai-gpt5/amp/?utm_source=x&fbclid=123&gclid=456");
  const b = normalizeUrl("https://www.techcrunch.com/2026/05/01/openai-gpt5?ref=hn&srsltid=999");
  assert.equal(a, "https://techcrunch.com/2026/05/01/openai-gpt5");
  assert.equal(a, b);
  assert.equal(docIdForUrl(a), docIdForUrl(b));
});

test("decodeGoogleNewsUrlFast decodes embedded HTTPS publisher URL from Google News article token", () => {
  const target = "https://www.theverge.com/2026/05/01/anthropic-claude-4";
  const protoMock = Buffer.concat([
    Buffer.from([0x08, 0x13, 0x22, target.length]),
    Buffer.from(target, "utf8"),
    Buffer.from([0xd2, 0x01, 0x00]),
  ]);
  const token = protoMock.toString("base64").replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  const gnewsUrl = `https://news.google.com/rss/articles/${token}?oc=5`;
  const decoded = decodeGoogleNewsUrlFast(gnewsUrl);
  assert.equal(decoded, target);
  assert.equal(normalizeUrl(gnewsUrl), normalizeUrl(target));
});

test("isSameStory detects cross-source, paraphrased, and bilingual duplicates of same story", () => {
  const now = 1_765_000_000_000;
  const verge = buildStoryFingerprint({
    title: "אופן אי איי משיקה את מודל GPT-5 למפתחים",
    sourceTitle: "OpenAI unveils GPT-5 for developers",
    summary: "OpenAI announces its flagship GPT-5 release with faster reasoning",
    sourceUrl: "https://theverge.com/openai-gpt-5",
    imageUrl: "https://cdn.example.com/photos/gpt5-launch.jpg?w=1200",
    publishedAtMs: now,
  });

  const techcrunchParaphrase = buildStoryFingerprint({
    title: "מודל GPT-5 החדש של OpenAI הוכרז רשמית היום",
    sourceTitle: "Why OpenAI's new GPT-5 launch changes enterprise coding",
    summary: "OpenAI officially released GPT-5 today",
    sourceUrl: "https://techcrunch.com/2026/05/01/gpt5-enterprise",
    imageUrl: "https://cdn.techcrunch.com/other.jpg",
    publishedAtMs: now + 30 * 60 * 1000,
  });

  const sameImageDifferentHost = buildStoryFingerprint({
    title: "סיקור נפרד עם אותה תמונה",
    sourceUrl: "https://wired.com/story/totally-different-slug",
    imageUrl: "https://cdn.example.com/photos/gpt5-launch.jpg?w=600&q=75",
    publishedAtMs: now + 60_000,
  });

  assert.equal(isSameStory(verge, techcrunchParaphrase), true);
  assert.equal(isSameStory(verge, sameImageDifferentHost), true);
});

test("isSameStory keeps genuinely different stories apart even from the same company", () => {
  const now = 1_765_000_000_000;
  const geminiRobotics = buildStoryFingerprint({
    title: "גוגל חושפת רובוטים מבוססי Gemini לעבודה במחסנים",
    sourceTitle: "Google DeepMind unveils Gemini Robotics model for warehouse hardware",
    summary: "Physical robotics control models arrive in partner factories",
    sourceUrl: "https://blog.google/technology/ai/gemini-robotics",
    publishedAtMs: now,
  });
  const googleSecurityPatch = buildStoryFingerprint({
    title: "גוגל מתקנת חולשת אבטחה קריטית בדפדפן כרום",
    sourceTitle: "Google patches critical Chrome zero-day security vulnerability",
    summary: "Emergency browser security update rolls out to desktop users",
    sourceUrl: "https://bleepingcomputer.com/chrome-patch",
    publishedAtMs: now + 2 * 60 * 60 * 1000,
  });

  assert.equal(isSameStory(geminiRobotics, googleSecurityPatch), false);
});

test("normalizeImageKey tracks legacy fallback URLs for registry while isSameStory keeps unrelated stories apart", () => {
  const legacyUrl = "https://images.unsplash.com/photo-1677442136019-21780ecad995?auto=format&fit=crop&w=1200&q=80";
  assert.ok(normalizeImageKey(legacyUrl).includes("photo-1677442136019-21780ecad995"));
  const a = buildStoryFingerprint({
    title: "חברת שבבים משיקה מעבד חדש",
    sourceUrl: "https://example.com/chip-a",
    imageUrl: legacyUrl,
    publishedAtMs: 1_765_000_000_000,
  });
  const b = buildStoryFingerprint({
    title: "עדכון אבטחה בדפדפן נפוץ",
    sourceUrl: "https://other.example/browser-b",
    imageUrl: legacyUrl,
    publishedAtMs: 1_765_000_010_000,
  });
  assert.equal(isSameStory(a, b), false);
  assert.equal(
    normalizeImageKey("https://media.wired.com/photos/abc/16:9/w_1200,q_80/hero.jpg"),
    normalizeImageKey("https://www.media.wired.com/photos/abc/16:9/w_1200,q_80/hero.jpg?w=400")
  );
});

test("isRelevantCandidate filters out spam/promos/jobs to avoid padding quota", () => {
  assert.equal(isRelevantCandidate({ title: "We are hiring senior AI engineers in London", snippet: "Careers page" }), false);
  assert.equal(isRelevantCandidate({ title: "Black Friday deal: 50% promo code on laptop", snippet: "Shopping discount" }), false);
  assert.equal(isRelevantCandidate({ title: "Anthropic launches Claude 4 with deeper coding reasoning", snippet: "Available today via API" }), true);
});

test("articleRichnessScore prefers real publisher image + full body + video when keeping best duplicate", () => {
  const weak = {
    imageUrl: "https://images.unsplash.com/photo-1677442136019-21780ecad995?auto=format&fit=crop&w=1200&q=80",
    bodyMarkdown: "תקציר קצר",
    summary: "קצר",
    importance: 5,
  };
  const rich = {
    imageUrl: "https://cdn.openai.com/gpt5-cover.jpg",
    bodyMarkdown: "פ".repeat(420),
    summary: "סקירה מקיפה ומלאה על ההכרזה החדשה והשפעתה על השוק.",
    videoId: "dQw4w9WgXcQ",
    importance: 9,
  };
  assert.ok(articleRichnessScore(rich) > articleRichnessScore(weak));
});

test("title-only index entry does not block a genuinely new story from same company", () => {
  const now = 1_765_000_000_000;
  // Old kept title from meta/titleIndex: no timestamp, no summary.
  const oldTitleOnly = buildStoryFingerprint({
    title: "OpenAI משיקה מודל GPT-5 למפתחים",
  });
  const freshDifferentStory = buildStoryFingerprint({
    title: "OpenAI חושפת סוכן קולי בזמן אמת לשיחות טלפון",
    sourceTitle: "OpenAI launches a new voice agent for developers",
    summary: "OpenAI released a realtime voice agent API for developers today",
    sourceUrl: "https://techcrunch.com/openai-voice-agent",
    publishedAtMs: now,
  });
  assert.equal(isSameStory(freshDifferentStory, oldTitleOnly, { matchImage: false }), false);
});

test("title-only index entry still blocks the same headline reappearing", () => {
  const now = 1_765_000_000_000;
  const oldTitleOnly = buildStoryFingerprint({
    title: "OpenAI משיקה את GPT-5 למפתחים",
  });
  const sameHeadlineAgain = buildStoryFingerprint({
    title: "OpenAI משיקה את GPT-5 למפתחים",
    sourceUrl: "https://example.com/gpt5-again",
    publishedAtMs: now,
  });
  assert.equal(isSameStory(sameHeadlineAgain, oldTitleOnly, { matchImage: false }), true);
});

test("two different fresh stories from same company are not merged", () => {
  const now = 1_765_000_000_000;
  const pricing = buildStoryFingerprint({
    title: "OpenAI מורידה את מחיר ה־API למפתחים",
    sourceTitle: "OpenAI cuts API prices for developers",
    summary: "OpenAI announced lower API pricing tiers effective Monday",
    sourceUrl: "https://example.com/openai-pricing",
    publishedAtMs: now,
  });
  const outage = buildStoryFingerprint({
    title: "תקלה ב־ChatGPT השביתה משתמשים ברחבי העולם",
    sourceTitle: "ChatGPT outage hits users worldwide",
    summary: "OpenAI said ChatGPT was down for several hours before recovering",
    sourceUrl: "https://example.com/chatgpt-outage",
    publishedAtMs: now + 3600_000,
  });
  assert.equal(isSameStory(pricing, outage, { matchImage: false }), false);
});
