import test from "node:test";
import assert from "node:assert/strict";
import {
  storySimilarity,
  isPolicySameStory,
  classifyQuote,
  evaluateHealthVerdict,
  evaluateWatchdogHealth,
  monitorVerdict,
  chooseImageTier,
  assessGeneratedImageQuality,
  generatedIllustrationPrompt,
  generatedImageMetadata,
  generatedIllustrationsEnabled,
} from "./policy-utils.mjs";

const NOW = 1_767_000_000_000;

test("same announcement from two sources/languages is one story", () => {
  const a = {
    title: "Anthropic valuation reaches 350 billion dollars",
    summary: "Amazon investment values Anthropic at 350 billion",
    publishedAtMs: NOW,
  };
  const b = {
    title: "אנתרופיק בשווי 350 מיליארד דולר",
    summary: "השקעת אמזון קובעת לאנתרופיק שווי של 350 מיליארד",
    publishedAtMs: NOW + 3600_000,
  };
  assert.equal(storySimilarity(a, b).sameStory, true);
  assert.equal(isPolicySameStory(a, b), true);
});

test("different stories about same company are not merged", () => {
  const a = { title: "Google launches a new AI model", summary: "Gemini model release", publishedAtMs: NOW };
  const b = { title: "Google faces a new lawsuit", summary: "Court filing about advertising", publishedAtMs: NOW + 3600_000 };
  assert.equal(storySimilarity(a, b).sameStory, false);
  assert.equal(isPolicySameStory(a, b), false);
});

test("policy dedup is time-bounded and title-only entries block only near-identical headlines", () => {
  const old = { title: "Anthropic valuation reaches 350 billion", summary: "Amazon values Anthropic at 350", publishedAtMs: NOW - 96 * 3600_000 };
  const fresh = { title: "אנתרופיק בשווי 350 מיליארד", summary: "אמזון ואנתרופיק 350", publishedAtMs: NOW };
  assert.equal(isPolicySameStory(fresh, old), false); // outside 72h
  const titleOnly = { title: "OpenAI משיקה מודל חדש למפתחים" };
  const different = { title: "OpenAI חושפת סוכן קולי חדש", summary: "סוכן קולי", publishedAtMs: NOW };
  assert.equal(isPolicySameStory(different, titleOnly), false);
  const sameHeadline = { title: "OpenAI משיקה מודל חדש למפתחים", publishedAtMs: NOW };
  assert.equal(isPolicySameStory(sameHeadline, titleOnly), true);
});

const QUOTE_SOURCE =
  'Sam Altman said: "We are building tools that help people create more than they could before." The post was published on the company blog.';

test("quote enters quotes only verbatim with speaker, source and link", () => {
  const ok = classifyQuote({
    quoteText: "We are building tools that help people create more than they could before",
    quoteSpeaker: "Sam Altman",
    sourceName: "OpenAI",
    sourceUrl: "https://openai.com/blog/example",
    sourceText: QUOTE_SOURCE,
  });
  assert.equal(ok.isQuote, true);
  assert.equal(ok.category, "quotes");
  assert.equal(ok.display.quoteSpeaker, "Sam Altman");

  // Invented / paraphrased quote: not in source -> rejected, no quotes entry.
  const invented = classifyQuote({
    quoteText: "The future belongs to everyone who dreams big enough today",
    quoteSpeaker: "Sam Altman",
    sourceName: "OpenAI",
    sourceUrl: "https://openai.com/blog/example",
    sourceText: QUOTE_SOURCE,
  });
  assert.equal(invented.isQuote, false);
  assert.ok(invented.requires.includes("quoteVerbatimInSource"));

  // Missing speaker / source / link each block entry.
  for (const bad of [
    { quoteText: "We are building tools that help people create more", sourceName: "OpenAI", sourceUrl: "https://openai.com/x", sourceText: QUOTE_SOURCE },
    { quoteText: "We are building tools that help people create more", quoteSpeaker: "Sam Altman", sourceUrl: "https://openai.com/x", sourceText: QUOTE_SOURCE },
    { quoteText: "We are building tools that help people create more", quoteSpeaker: "Sam Altman", sourceName: "OpenAI", sourceText: QUOTE_SOURCE },
    { quoteText: "We are building tools that help people create more", quoteSpeaker: "Unknown Person", sourceName: "OpenAI", sourceUrl: "https://openai.com/x", sourceText: QUOTE_SOURCE },
  ]) {
    assert.equal(classifyQuote(bad).isQuote, false);
    assert.notEqual(classifyQuote(bad).category, "quotes");
  }
});

test("repeated saved=0 with failure reason is failed, single is degraded, benign is idle", () => {
  assert.equal(
    evaluateHealthVerdict({ articlesSaved: 0, savedZeroReason: "ai_provider_error", prevConsecutiveSavedZero: 0 }).verdict,
    "degraded",
  );
  const third = evaluateHealthVerdict({ articlesSaved: 0, savedZeroReason: "ai_quota:provider_429", prevConsecutiveSavedZero: 2 });
  assert.equal(third.verdict, "failed");
  assert.equal(third.consecutiveSavedZeroCycles, 3);
  assert.match(third.reason, /repeated_saved_zero/);
  assert.equal(
    evaluateHealthVerdict({ articlesSaved: 0, savedZeroReason: "no_fresh_unique", prevConsecutiveSavedZero: 5, freshUniqueCandidates: 0 }).verdict,
    "idle",
  );
  // "Nothing fresh" while fresh candidates existed is a failure signal.
  assert.equal(
    evaluateHealthVerdict({ articlesSaved: 0, savedZeroReason: "no_fresh_unique", prevConsecutiveSavedZero: 2, freshUniqueCandidates: 4 }).verdict,
    "failed",
  );
  assert.equal(evaluateHealthVerdict({ articlesSaved: 2 }).verdict, "healthy");
  // Deliberate quota pacing wait is idle, not a failure, even repeated.
  assert.equal(
    evaluateHealthVerdict({ articlesSaved: 0, savedZeroReason: "quota_pacing_wait", prevConsecutiveSavedZero: 5, freshUniqueCandidates: 4 }).verdict,
    "idle",
  );
  assert.equal(evaluateHealthVerdict({ articlesSaved: 2 }).consecutiveSavedZeroCycles, 0);
});

test("watchdog marks green-but-saved-zero health as failed; quota failure does not dispatch", () => {
  const failed = evaluateWatchdogHealth(
    {
      lastRunAtMs: NOW - 5 * 60_000,
      status: "error",
      articlesSaved: 0,
      savedZeroReason: "ai_provider_error",
      consecutiveSavedZeroCycles: 4,
      monitorVerdict: "failed",
      monitorReason: "repeated_saved_zero:ai_provider_error",
    },
    { nowMs: NOW },
  );
  assert.equal(failed.verdict, "failed");
  assert.equal(failed.shouldTrigger, true);

  const quota = evaluateWatchdogHealth(
    {
      lastRunAtMs: NOW - 5 * 60_000,
      status: "error",
      articlesSaved: 0,
      savedZeroReason: "firestore_read_quota_exhausted",
      consecutiveSavedZeroCycles: 9,
      monitorVerdict: "failed",
      monitorReason: "repeated_saved_zero:firestore_read_quota_exhausted",
    },
    { nowMs: NOW },
  );
  assert.equal(quota.verdict, "failed");
  assert.equal(quota.shouldTrigger, false);

  const healthy = evaluateWatchdogHealth(
    { lastRunAtMs: NOW - 5 * 60_000, status: "ok", articlesSaved: 3, monitorVerdict: "healthy" },
    { nowMs: NOW },
  );
  assert.equal(healthy.verdict, "healthy");
  assert.equal(healthy.shouldTrigger, false);

  const stale = evaluateWatchdogHealth({ lastRunAtMs: NOW - 60 * 60_000, status: "ok" }, { nowMs: NOW });
  assert.equal(stale.verdict, "failed");
  assert.equal(stale.shouldTrigger, true);
});

test("external monitor: green runs with repeated saved zero fail", () => {
  assert.equal(
    monitorVerdict({
      runs: [
        { number: 3, conclusion: "success", saved: 0 },
        { number: 2, conclusion: "success", saved: 0 },
      ],
      health: { updatedAt: new Date().toISOString(), savedZeroReason: "quota" },
    }).verdict,
    "failed",
  );
});

const GOOD_SIGNALS = {
  hasText: false,
  hasLogo: false,
  identifiableFace: false,
  deformedHands: false,
  mergedObjects: false,
  plasticLook: false,
  aiGlow: false,
  excessiveSymmetry: false,
  naturalLight: true,
  editorialComposition: true,
  looksAiScore: 0.12,
  width: 1280,
  height: 720,
  mime: "image/jpeg",
};

test("image order: source > official > licensed > gated generated > labelled placeholder", () => {
  const all = {
    sourceImage: { url: "https://example.com/source.jpg", relevant: true, safe: true },
    officialImage: { url: "https://example.com/official.jpg", relevant: true, safe: true },
    licensedImage: { url: "https://example.com/licensed.jpg", relevant: true, safe: true },
    generatedImage: { url: "https://example.com/gen.jpg", qualitySignals: GOOD_SIGNALS },
  };
  assert.equal(chooseImageTier(all).tier, "source");
  assert.equal(chooseImageTier({ ...all, sourceImage: { url: "https://example.com/logo.png", relevant: false } }).tier, "official");
  assert.equal(chooseImageTier({ licensedImage: all.licensedImage, generatedImage: all.generatedImage }).tier, "licensed");
  const gen = chooseImageTier({ generatedImage: all.generatedImage });
  assert.equal(gen.tier, "generated");
  assert.equal(gen.label, "איור AI Pulse");
  assert.equal(gen.imageNeedsRepair, true);
  const none = chooseImageTier({});
  assert.equal(none.tier, "placeholder");
  assert.equal(none.label, "איור AI Pulse");
  assert.equal(none.imageNeedsRepair, true);
});

test("generated image quality gate rejects AI-look defects, allows one retry, then placeholder", () => {
  assert.equal(assessGeneratedImageQuality({ attempt: 1, signals: GOOD_SIGNALS }).accepted, true);
  for (const defect of [
    { hasText: true },
    { hasLogo: true },
    { identifiableFace: true },
    { deformedHands: true },
    { mergedObjects: true },
    { plasticLook: true },
    { aiGlow: true },
    { excessiveSymmetry: true },
    { naturalLight: false },
    { looksAiScore: 0.8 },
  ]) {
    const r = assessGeneratedImageQuality({ attempt: 1, signals: { ...GOOD_SIGNALS, ...defect } });
    assert.equal(r.accepted, false, JSON.stringify(defect));
    assert.equal(r.publishable, false);
    assert.equal(r.retryAllowed, true);
    const second = assessGeneratedImageQuality({ attempt: 2, signals: { ...GOOD_SIGNALS, ...defect } });
    assert.equal(second.retryAllowed, false);
    assert.equal(second.fallback, "labeled_placeholder");
  }
  // Unverified generated image is never published.
  assert.equal(assessGeneratedImageQuality({ attempt: 1, signals: null }).accepted, false);
  const rejected = chooseImageTier({
    generatedImage: { url: "https://example.com/gen.jpg", attempt: 2, qualitySignals: { ...GOOD_SIGNALS, hasText: true } },
  });
  assert.equal(rejected.tier, "placeholder");
  assert.equal(rejected.url, null);
});

test("generated prompt/metadata: realistic editorial, labelled, needs repair, not a photo", () => {
  const p = generatedIllustrationPrompt({ category: "models" });
  assert.match(p, /not a photograph/);
  assert.match(p, /natural soft daylight/);
  assert.match(p, /no text/i);
  assert.match(p, /no logos/i);
  assert.match(p, /no distorted hands/i);
  assert.match(p, /No plastic/);
  assert.match(p, /excessive symmetry/);
  const m = generatedImageMetadata({
    articleId: "a1",
    url: "https://example.com/i.jpg",
    quality: assessGeneratedImageQuality({ attempt: 1, signals: GOOD_SIGNALS }),
  });
  assert.equal(m.isGeneratedImage, true);
  assert.equal(m.imageLabel, "איור AI Pulse");
  assert.equal(m.imageCredit, "איור AI Pulse");
  assert.match(m.imageAlt, /איור AI Pulse/);
  assert.equal(m.imageNeedsRepair, true);
  assert.equal(m.imageQualityGate.accepted, true);
});

test("generated illustrations are off by default until flag + future token", () => {
  assert.equal(generatedIllustrationsEnabled({}), false);
  assert.equal(generatedIllustrationsEnabled({ AI_PULSE_GENERATED_ILLUSTRATIONS: "1" }), false);
  assert.equal(generatedIllustrationsEnabled({ CLOUDFLARE_WORKERS_AI_TOKEN: "x" }), false);
  assert.equal(
    generatedIllustrationsEnabled({ AI_PULSE_GENERATED_ILLUSTRATIONS: "1", CLOUDFLARE_WORKERS_AI_TOKEN: "x" }),
    true,
  );
});

test("watchdog: very stale health triggers again even with old quota reason", () => {
  const old = evaluateWatchdogHealth(
    { lastRunAtMs: NOW - 7 * 60 * 60_000, status: "error", savedZeroReason: "firestore_read_quota_exhausted" },
    { nowMs: NOW },
  );
  assert.equal(old.verdict, "failed");
  assert.equal(old.shouldTrigger, true);
  const recentQuota = evaluateWatchdogHealth(
    { lastRunAtMs: NOW - 60 * 60_000, status: "error", savedZeroReason: "firestore_read_quota_exhausted" },
    { nowMs: NOW },
  );
  assert.equal(recentQuota.shouldTrigger, false);
});
