// AI Pulse server policy helpers (local integration, 2026-12-31).
//
// Wired into the real pipeline:
//   - fetch-news.mjs: storySimilarity/isPolicySameStory dedup before AI and
//     before save; classifyQuote gate for the quotes section;
//     evaluateHealthVerdict written into meta/health every cycle.
//   - check-health-watchdog.mjs: evaluateWatchdogHealth over meta/health.
//   - image-utils.mjs: chooseImageTier order + generated-image quality gate.
//
// No secrets, no external service, no generated-image provider is connected
// here. A generated illustration candidate can only be *accepted* through
// assessGeneratedImageQuality; nothing in this file calls an image API.

const STOP = new Set(
  "the a an and or of to in on for with from by at as is are was were be been it its this that אל של על עם מן מה מי הוא היא הם הן לא כן גם או כי אם את זה זאת אלה אשר לאחר לפני בין תוך כדי".split(/\s+/),
);
const ENTITY_ALIASES = {
  openai: ["openai", "אופן אי איי"],
  anthropic: ["anthropic", "אנתרופיק"],
  google: ["google", "גוגל"],
  deepmind: ["deepmind", "דיפמיינד"],
  meta: ["meta", "מטא"],
  microsoft: ["microsoft", "מיקרוסופט"],
  nvidia: ["nvidia", "אנבידיה"],
  apple: ["apple", "אפל"],
  amazon: ["amazon", "אמזון"],
  xai: ["xai"],
  claude: ["claude", "קלוד"],
  gemini: ["gemini", "ג׳מיני", "גמיני"],
  chatgpt: ["chatgpt", "צאט גיפיטי"],
  gpt: ["gpt"],
  llama: ["llama", "לאמה"],
  mistral: ["mistral", "מיסטרל"],
  "hugging face": ["hugging face", "האגינג פייס"],
};
const EVENT_WORDS = [
  "launch", "release", "announce", "unveil", "raise", "funding", "valuation",
  "acquire", "partner", "lawsuit", "ban", "approve", "model", "chip", "agent",
  "השקה", "השיק", "הכריז", "גיוס", "שווי", "רכישה", "שותפות", "תביעה",
  "אישור", "מודל", "שבב", "סוכן",
];

export function normalizePolicyText(value = "") {
  return String(value ?? "")
    .normalize("NFKC")
    .toLowerCase()
    .replace(/[“”"׳']/g, "")
    .replace(/[^a-z0-9א-ת]+/g, " ")
    .replace(/\s+/g, " ")
    .trim();
}

function tokenSet(value = "") {
  return new Set(
    normalizePolicyText(value).split(" ").filter((w) => w.length > 1 && !STOP.has(w)),
  );
}

function jaccard(a, b) {
  if (!a.size || !b.size) return 0;
  let hit = 0;
  for (const x of a) if (b.has(x)) hit++;
  return hit / (a.size + b.size - hit);
}

function foundEntities(normalizedBody) {
  const padded = ` ${normalizedBody} `;
  const out = new Set();
  for (const [canonical, aliases] of Object.entries(ENTITY_ALIASES)) {
    if (aliases.some((a) => padded.includes(normalizePolicyText(a)))) out.add(canonical);
  }
  return out;
}

function foundEvents(normalizedBody) {
  const padded = ` ${normalizedBody} `;
  return new Set(EVENT_WORDS.filter((w) => padded.includes(normalizePolicyText(w))));
}

function numbersIn(text) {
  return new Set(
    (String(text).match(/\d+(?:[.,]\d+)?%?/g) || []).map((x) => x.replace(",", ".")),
  );
}

function titleOf(item = {}) {
  return item.titleHe || item.title || item.rawTitle || item.sourceTitle || "";
}
function summaryOf(item = {}) {
  return item.summaryHe || item.summary || item.rawSnippet || item.snippet || "";
}

/**
 * Same-story check. A shared company alone never merges two stories:
 * besides near-identical titles, a merge needs a shared entity plus a
 * shared distinctive number, or shared entity + shared event vocabulary
 * with substantial title overlap. This catches cross-language rewrites of
 * one announcement (e.g. "Anthropic valuation 350" / "אנתרופיק שווי 350")
 * that token dedup can miss, without swallowing a different story about
 * the same company.
 */
export function storySimilarity(a = {}, b = {}) {
  const titleA = titleOf(a);
  const titleB = titleOf(b);
  const bodyA = `${titleA} ${a.sourceTitle || ""} ${summaryOf(a)}`;
  const bodyB = `${titleB} ${b.sourceTitle || ""} ${summaryOf(b)}`;
  const titleScore = jaccard(tokenSet(titleA), tokenSet(titleB));
  const bodyScore = jaccard(tokenSet(bodyA), tokenSet(bodyB));
  const entitiesA = foundEntities(normalizePolicyText(bodyA));
  const entitiesB = foundEntities(normalizePolicyText(bodyB));
  const sharedEntities = [...entitiesA].filter((x) => entitiesB.has(x));
  const numbersB = numbersIn(bodyB);
  const sharedNumbers = [...numbersIn(bodyA)].filter(
    (x) => numbersB.has(x) && !["2025", "2026", "2027"].includes(x),
  );
  const eventsB = foundEvents(normalizePolicyText(bodyB));
  const sharedEvents = [...foundEvents(normalizePolicyText(bodyA))].filter((x) =>
    eventsB.has(x),
  );
  const distinctiveNumbers = sharedNumbers.filter(
    (x) => x.includes("%") || x.includes(".") || Number.parseFloat(x) >= 10,
  );
  const sameStory =
    titleScore >= 0.82 ||
    (sharedEntities.length >= 2 && distinctiveNumbers.length > 0) ||
    (sharedEntities.length > 0 &&
      distinctiveNumbers.length > 0 &&
      (titleScore >= 0.12 || bodyScore >= 0.12)) ||
    (sharedEntities.length > 0 &&
      sharedNumbers.length > 0 &&
      (titleScore >= 0.28 || bodyScore >= 0.22)) ||
    (sharedEntities.length > 0 && sharedEvents.length >= 2 && titleScore >= 0.42);
  return { sameStory, titleScore, bodyScore, sharedEntities, sharedNumbers, sharedEvents };
}

export const POLICY_STORY_WINDOW_MS = 72 * 60 * 60 * 1000;

/**
 * Time-bounded policy dedup. When both timestamps are known the story must
 * fall inside the 72h window; a title-only index entry (no timestamp) may
 * only block a near-identical headline, never a new story about the same
 * company. Prevention only: callers skip the NEW item, old articles are
 * never deleted by this check.
 */
export function isPolicySameStory(a = {}, b = {}, { windowMs = POLICY_STORY_WINDOW_MS } = {}) {
  const sim = storySimilarity(a, b);
  if (!sim.sameStory) return false;
  const tsA = Number(a.publishedAtMs || 0);
  const tsB = Number(b.publishedAtMs || 0);
  if (tsA > 0 && tsB > 0) return Math.abs(tsA - tsB) <= windowMs;
  return sim.titleScore >= 0.82;
}

// ---------------------------------------------------------------------------
// Quotes: an article enters the quotes section only with a verbatim quote,
// a named speaker, a source name and an https source link — and the quote
// and speaker must actually appear in the source text we fetched. A quote
// the AI paraphrased, translated or invented fails verification and the
// article simply stays in its normal category with no quote fields.
// ---------------------------------------------------------------------------

export function classifyQuote(article = {}) {
  const quote = String(article.quoteText || "").trim();
  const speaker = String(article.quoteSpeaker || article.speaker || "").trim();
  const sourceName = String(article.sourceName || "").trim();
  const sourceUrl = String(article.sourceUrl || "").trim();
  const sourceText = String(article.sourceText || "");
  const requires = [];
  if (quote.length < 12) requires.push("quoteText");
  if (speaker.length < 2) requires.push("quoteSpeaker");
  if (!sourceName) requires.push("sourceName");
  if (!/^https:\/\/\S+$/.test(sourceUrl)) requires.push("sourceUrl");
  if (!sourceText) {
    requires.push("sourceText");
  } else {
    const hay = normalizePolicyText(sourceText);
    if (quote.length >= 12 && !hay.includes(normalizePolicyText(quote))) {
      requires.push("quoteVerbatimInSource");
    }
    if (speaker.length >= 2 && !hay.includes(normalizePolicyText(speaker))) {
      requires.push("speakerInSource");
    }
    if (!/(אמר|אמרה|כתב|כתבה|צייץ|הצהיר|לדברי|said|wrote|posted|stated|according to)/i.test(sourceText)) {
      requires.push("attributionInSource");
    }
  }
  const isQuote = requires.length === 0;
  return {
    isQuote,
    category: isQuote ? "quotes" : article.category || "general",
    requires,
    display: isQuote
      ? {
          quoteText: quote.slice(0, 500),
          quoteSpeaker: speaker.slice(0, 120),
          quoteSourceName: sourceName.slice(0, 120),
          quoteSourceUrl: sourceUrl,
        }
      : null,
  };
}

// ---------------------------------------------------------------------------
// Monitor / health verdicts. A green run that repeatedly saves 0 articles
// for a failure reason is a FAILURE, not a success. A single saved=0 with
// genuinely nothing fresh/unique is idle, not failure — but hours of idle
// while feeds return candidates is also marked failed.
// ---------------------------------------------------------------------------

// quota_pacing_wait is deliberate pacing (allowance grows within the
// hour), not a failure; repeated idle still escalates via the idle
// threshold below if it ever lasts ~6h.
export const BENIGN_SAVED_ZERO_REASONS = new Set([
  "no_fresh_unique",
  "quota_pacing_wait",
]);
export const SAVED_ZERO_FAILURE_THRESHOLD = 3; // consecutive cycles
export const SAVED_ZERO_IDLE_THRESHOLD = 72; // ~6h of 5-minute cycles

export function isFailureSavedZeroReason(reason = "") {
  const r = String(reason || "").trim();
  if (!r) return true; // saved=0 with no reason is itself a failure signal
  return !BENIGN_SAVED_ZERO_REASONS.has(r);
}

export function evaluateHealthVerdict({
  articlesSaved = 0,
  savedZeroReason = "",
  status = "ok",
  prevConsecutiveSavedZero = 0,
  candidatesFetched = 0,
  freshUniqueCandidates = 0,
} = {}) {
  const saved = Number(articlesSaved) || 0;
  if (saved > 0) {
    return {
      verdict: status === "error" ? "degraded" : "healthy",
      reason: "articles_saved",
      consecutiveSavedZeroCycles: 0,
      failureReason: false,
    };
  }
  let reason = String(savedZeroReason || "").trim();
  // Contradiction guard: claiming "nothing fresh" while fresh unique
  // candidates existed means something downstream ate them.
  if (reason === "no_fresh_unique" && Number(freshUniqueCandidates) > 0) {
    reason = "fresh_candidates_not_saved";
  }
  const consecutive = (Number(prevConsecutiveSavedZero) || 0) + 1;
  const failureReason = isFailureSavedZeroReason(reason);
  if (failureReason && consecutive >= SAVED_ZERO_FAILURE_THRESHOLD) {
    return {
      verdict: "failed",
      reason: `repeated_saved_zero:${reason || "unknown"}`,
      savedZeroReason: reason,
      consecutiveSavedZeroCycles: consecutive,
      failureReason,
    };
  }
  if (!failureReason && consecutive >= SAVED_ZERO_IDLE_THRESHOLD && Number(candidatesFetched) > 0) {
    return {
      verdict: "failed",
      reason: "repeated_saved_zero_idle",
      savedZeroReason: reason,
      consecutiveSavedZeroCycles: consecutive,
      failureReason: false,
    };
  }
  return {
    verdict: failureReason ? "degraded" : "idle",
    reason: reason || "none_saved",
    savedZeroReason: reason,
    consecutiveSavedZeroCycles: consecutive,
    failureReason,
  };
}

const QUOTA_SAVED_ZERO_RE =
  /quota|budget_spent|daily_budget|firestore_read_quota/i;

/** Watchdog view over the meta/health document (single Firestore read). */
export function evaluateWatchdogHealth(
  data = null,
  { nowMs = Date.now(), staleThresholdMs = 20 * 60 * 1000 } = {},
) {
  if (!data) {
    return { verdict: "failed", reason: "health_missing", shouldTrigger: true };
  }
  const lastRunAtMs = Number(data.lastRunAtMs || 0);
  const ageMs = nowMs - lastRunAtMs;
  const savedZeroReason = String(data.savedZeroReason || "");
  const quotaBlocked = QUOTA_SAVED_ZERO_RE.test(savedZeroReason);
  if (!Number.isFinite(lastRunAtMs) || lastRunAtMs <= 0 || ageMs > staleThresholdMs) {
    // Dispatching another run cannot fix an exhausted daily quota — but a
    // quota reason recorded >6h ago is stale evidence: the free quota
    // resets daily (Pacific midnight), so health that old means the loop
    // itself is dead and a recovery dispatch is warranted again.
    const quotaReasonStale = ageMs > 6 * 60 * 60 * 1000;
    return {
      verdict: "failed",
      reason: "health_stale",
      ageMinutes: Number.isFinite(ageMs) ? Math.round(ageMs / 60000) : null,
      shouldTrigger: !quotaBlocked || quotaReasonStale,
      savedZeroReason,
    };
  }
  const consecutive = Number(data.consecutiveSavedZeroCycles || 0);
  const repeatedFailure =
    Number(data.articlesSaved || 0) === 0 &&
    consecutive >= SAVED_ZERO_FAILURE_THRESHOLD &&
    isFailureSavedZeroReason(savedZeroReason);
  if (data.monitorVerdict === "failed" || data.status === "error" || repeatedFailure) {
    return {
      verdict: "failed",
      reason: data.monitorReason || `repeated_saved_zero:${savedZeroReason || "unknown"}`,
      ageMinutes: Math.round(ageMs / 60000),
      shouldTrigger: !quotaBlocked,
      savedZeroReason,
      consecutiveSavedZeroCycles: consecutive,
    };
  }
  if (data.monitorVerdict === "degraded" || data.status === "degraded") {
    return {
      verdict: "degraded",
      reason: data.monitorReason || savedZeroReason || "degraded",
      ageMinutes: Math.round(ageMs / 60000),
      shouldTrigger: false,
      savedZeroReason,
      consecutiveSavedZeroCycles: consecutive,
    };
  }
  return {
    verdict: data.monitorVerdict === "idle" ? "idle" : "healthy",
    reason: data.monitorReason || "run_and_effect_checked",
    ageMinutes: Math.round(ageMs / 60000),
    shouldTrigger: false,
    savedZeroReason,
    consecutiveSavedZeroCycles: consecutive,
  };
}

/** External-monitor view over workflow runs (newest first). */
export function monitorVerdict({ runs = [], health = null, now = Date.now() } = {}) {
  const latest = runs[0] || null;
  if (!latest) return { verdict: "inconclusive", reason: "no_runs_read" };
  if (latest.conclusion === "failure") {
    return { verdict: "failed", reason: "latest_run_failed", run: latest.number };
  }
  const savedValues = runs
    .slice(0, 3)
    .map((r) => r.saved)
    .filter((v) => Number.isFinite(v));
  const repeatedZero = savedValues.length >= 2 && savedValues.every((v) => v === 0);
  const healthAgeMin = health?.updatedAt
    ? (now - Date.parse(health.updatedAt)) / 60000
    : null;
  if (repeatedZero) {
    return {
      verdict: "failed",
      reason: "repeated_saved_zero",
      savedValues,
      savedZeroReason: health?.savedZeroReason || latest.savedZeroReason || "unknown",
    };
  }
  if (healthAgeMin !== null && healthAgeMin > 90) {
    return { verdict: "failed", reason: "health_stale", healthAgeMin: Math.round(healthAgeMin) };
  }
  if (!savedValues.length && !health) {
    return { verdict: "inconclusive", reason: "green_run_without_saved_or_health", run: latest.number };
  }
  return {
    verdict: "healthy",
    reason: "run_and_effect_checked",
    run: latest.number,
    saved: savedValues[0] ?? health?.saved ?? null,
  };
}

// ---------------------------------------------------------------------------
// Images. Order is fixed: source photo -> official photo -> licensed photo
// -> generated illustration (only after the strict quality gate) -> clearly
// labelled AI Pulse illustration placeholder. A generated image is never
// presented as a real photograph: it always carries the «איור AI Pulse»
// label/credit/alt and imageNeedsRepair=true so a real photo can replace it.
// No image service or API key is connected in this codebase yet; a future
// provider may only feed candidates into this gate, with its key pasted by
// the owner into the provider/GitHub secret screen — never via chat.
// Do NOT wire a Gemini key for image generation: Gemini API image
// generation is not on the free tier and can require billing/charges.
// The only planned generated-illustration lane is Cloudflare Workers AI
// Free (labelled «איור AI Pulse», strict quality gate below), after a
// free-without-card provider check; otherwise source/official/licensed
// photos only.
// ---------------------------------------------------------------------------

export const GENERATED_IMAGE_LABEL = "איור AI Pulse";
// Generated illustrations are OFF by default and stay off until the owner
// later pastes a Cloudflare Workers AI token into the GitHub secret
// CLOUDFLARE_WORKERS_AI_TOKEN (deferred by his choice, 2026-12-31) and a
// provider implementation is wired. Enabling requires BOTH the explicit
// flag and the token being present; the token value is never read/logged
// here beyond presence.
export function generatedIllustrationsEnabled(env = {}) {
  return (
    String(env.AI_PULSE_GENERATED_ILLUSTRATIONS || "") === "1" &&
    Boolean(env.CLOUDFLARE_WORKERS_AI_TOKEN)
  );
}
export const GENERATED_IMAGE_MAX_ATTEMPTS = 2; // first try + one retry, then stop
export const GENERATED_IMAGE_MAX_LOOKS_AI_SCORE = 0.35;

export function generatedIllustrationPrompt(article = {}) {
  const topic = normalizePolicyText(article.category || "technology") || "technology";
  return [
    "Realistic clean editorial illustration for a newspaper, clearly an illustration and not a photograph of a real event.",
    `Abstract visual metaphor for a ${topic} news story, editorial photo-style composition, natural soft daylight, true-to-life colors, subtle film grain, restrained palette, wide composition with generous empty space.`,
    "Absolutely no text, no letters, no numbers, no logos, no brand marks, no readable screens or documents.",
    "No identifiable real people, no recognizable faces, no distorted hands or fingers, no merged or melting objects, no extra limbs.",
    "No plastic or waxy surfaces, no AI glow, no oversaturated colors, no excessive symmetry, no uncanny perfection — ordinary, believable materials and light.",
    "Do not depict a specific real event, place, person, company office, device, or news scene.",
  ].join(" ");
}

/**
 * Strict acceptance gate for a generated illustration. `signals` must come
 * from an actual inspection of the produced image (vision check / human);
 * missing signals mean unverified, and unverified generated images are
 * never published. Any hard AI-look defect rejects the attempt; one retry
 * is allowed, after that the labelled placeholder is used instead.
 */
export function assessGeneratedImageQuality({
  attempt = 1,
  maxAttempts = GENERATED_IMAGE_MAX_ATTEMPTS,
  signals = null,
} = {}) {
  const reasons = [];
  if (!signals || typeof signals !== "object") {
    reasons.push("quality_unverified");
  } else {
    if (signals.hasText) reasons.push("visible_text");
    if (signals.hasLogo) reasons.push("logo_or_brand");
    if (signals.identifiableFace) reasons.push("identifiable_face");
    if (signals.deformedHands) reasons.push("deformed_hands");
    if (signals.mergedObjects) reasons.push("merged_objects");
    if (signals.plasticLook) reasons.push("plastic_look");
    if (signals.aiGlow) reasons.push("ai_glow");
    if (signals.excessiveSymmetry) reasons.push("excessive_symmetry");
    if (signals.naturalLight !== true) reasons.push("unnatural_light");
    if (signals.editorialComposition !== true) reasons.push("weak_composition");
    const score = Number(signals.looksAiScore);
    if (!Number.isFinite(score)) reasons.push("looks_ai_score_missing");
    else if (score > GENERATED_IMAGE_MAX_LOOKS_AI_SCORE) reasons.push("looks_ai");
    const width = Number(signals.width || 0);
    const height = Number(signals.height || 0);
    if (width > 0 && height > 0 && (width < 800 || height < 450)) {
      reasons.push("too_small");
    }
    if (signals.mime && !/^image\/(jpeg|png|webp)$/.test(String(signals.mime))) {
      reasons.push("unsupported_mime");
    }
  }
  const accepted = reasons.length === 0;
  return {
    accepted,
    publishable: accepted,
    reasons,
    attempt,
    maxAttempts,
    retryAllowed: !accepted && attempt < maxAttempts,
    fallback: accepted ? null : "labeled_placeholder",
  };
}

export function generatedImageMetadata({ articleId = "", model = "", url = "", quality = null } = {}) {
  return {
    articleId,
    url,
    imageKind: "generated_illustration",
    imageOrigin: "generated_illustration",
    isGeneratedImage: true,
    imageLabel: GENERATED_IMAGE_LABEL,
    imageCredit: GENERATED_IMAGE_LABEL,
    imageAlt: `${GENERATED_IMAGE_LABEL} בנושא הכתבה`,
    imageModel: model,
    imageNeedsRepair: true,
    imageQualityGate: quality
      ? {
          version: 1,
          accepted: Boolean(quality.accepted),
          attempts: Number(quality.attempt || 1),
          reasons: Array.isArray(quality.reasons) ? quality.reasons.slice(0, 12) : [],
        }
      : { version: 1, accepted: false, attempts: 0, reasons: ["quality_unverified"] },
  };
}

/**
 * Fixed image tier order. Each candidate is {url, relevant, safe, credit,
 * kind?, qualitySignals?, attempt?}. A generated candidate is chosen only
 * when the quality gate accepts it; otherwise the labelled placeholder.
 */
export function chooseImageTier({
  sourceImage = null,
  officialImage = null,
  licensedImage = null,
  generatedImage = null,
} = {}) {
  const tiers = [
    ["source", sourceImage],
    ["official", officialImage],
    ["licensed", licensedImage],
  ];
  for (const [tier, candidate] of tiers) {
    if (candidate?.url && candidate.relevant !== false && candidate.safe !== false) {
      return {
        tier,
        kind: candidate.kind || "photo",
        url: candidate.url,
        credit: candidate.credit || "",
        label: "",
        generated: false,
        imageNeedsRepair: false,
      };
    }
  }
  if (generatedImage?.url) {
    const quality = assessGeneratedImageQuality({
      attempt: generatedImage.attempt || 1,
      signals: generatedImage.qualitySignals || null,
    });
    if (quality.accepted) {
      return {
        tier: "generated",
        kind: "generated_illustration",
        url: generatedImage.url,
        credit: GENERATED_IMAGE_LABEL,
        label: GENERATED_IMAGE_LABEL,
        generated: true,
        imageNeedsRepair: true,
        quality,
      };
    }
    return {
      tier: "placeholder",
      kind: "illustration",
      url: null,
      credit: GENERATED_IMAGE_LABEL,
      label: GENERATED_IMAGE_LABEL,
      generated: false,
      imageNeedsRepair: true,
      quality,
    };
  }
  return {
    tier: "placeholder",
    kind: "illustration",
    url: null,
    credit: GENERATED_IMAGE_LABEL,
    label: GENERATED_IMAGE_LABEL,
    generated: false,
    imageNeedsRepair: true,
    quality: null,
  };
}
