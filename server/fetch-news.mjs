import crypto from "node:crypto";
import { initializeApp, cert } from "firebase-admin/app";
import { getFirestore, FieldValue } from "firebase-admin/firestore";
import { getMessaging } from "firebase-admin/messaging";
import Parser from "rss-parser";
import {
  FRESH_CANDIDATE_MAX_AGE_MS,
  articleRichnessScore,
  buildStoryFingerprint,
  docIdForUrl,
  isRelevantCandidate,
  isSameStory,
  normalizeImageKey,
  normalizeTitle,
  normalizeUrl,
  titleSimilarity,
} from "./dedup-utils.mjs";
import {
  allocateArticleImages,
  createImageRegistry,
  extractRankedImageCandidatesFromHtml,
  extractRssImageCandidates,
  extractSameSiteRelatedLinks,
  imageIdentityForKey,
  isBlockedImageCandidate,
  isLegacyGenericImage,
  normalizeImageUrlKey,
  probeImageMetadata,
  rankImageCandidatesForArticle,
  remediateExistingArticlesImages,
  unwrapProxyOrRedirectUrl,
} from "./image-utils.mjs";
import {
  assessCompleteness,
  buildFactCard,
  extractArticleTextFromHtml,
  mergeSourceTexts,
} from "./article-depth.mjs";
import { selectDiverseCandidates } from "./candidate-selection.mjs";
import { planBackfillBatch } from "./candidate-backfill.mjs";
import {
  classifyQuote,
  evaluateHealthVerdict,
  generatedIllustrationsEnabled,
  isPolicySameStory,
} from "./policy-utils.mjs";
import { createCycleBudget, DEFAULT_CYCLE_BUDGET_MS } from "./cycle-budget.mjs";
import {
  pacificDayKey,
  nextPacificMidnightMs,
  cycleItemCap,
  classify429,
  parseRetryDelayMs,
} from "./quota-budget.mjs";
import {
  parseJsonWithControlCharFallback,
  settleWorkers,
} from "./json-utils.mjs";
import { extractAdditionalSourceImageCandidates, rejectionReason } from "./source-image-extractor.mjs";
import {
  attachAdditionalSource,
  mergeAdditionalSources,
  planDbSourceMerges,
} from "./story-sources.mjs";
import { computeTrends } from "./trends.mjs";
import { resolveGoogleNewsUrl } from "./google-news-resolver.mjs";

// ---------------------------------------------------------------------------
// Configuration (ALL secrets come strictly from GitHub Actions Secrets / env)
// ---------------------------------------------------------------------------
const GEMINI_API_KEY = process.env.GEMINI_API_KEY || "";
const GROQ_API_KEY = (process.env.GROQ_API_KEY || "").trim();
function numEnv(name, fallback, { min = 0, max = Number.MAX_SAFE_INTEGER } = {}) {
  const raw = process.env[name];
  if (raw == null || String(raw).trim() === "") return fallback;
  const value = Number(raw);
  // A typo'd env var must not become NaN timeouts/caps that silently
  // abort every AI call or truncate the cycle to saved=0.
  if (!Number.isFinite(value)) return fallback;
  return Math.min(max, Math.max(min, value));
}
const GROQ_MODEL = (process.env.GROQ_MODEL || "openai/gpt-oss-120b").trim();
const GROQ_TIMEOUT_MS = numEnv("GROQ_TIMEOUT_MS", 45000, { min: 1000, max: 120000 });
const FIREBASE_SERVICE_ACCOUNT = process.env.FIREBASE_SERVICE_ACCOUNT || "";
const DATABASE_ID =
  process.env.FIREBASE_DATABASE_ID ||
  "ai-studio-android-aipulse-270afc62-1d29-4fbc-8d37-08b336efbfcc";
const DEFAULT_DAILY_PUSH_LIMIT = numEnv("DAILY_PUSH_LIMIT", 300, { min: 0, max: 10000 });
// Ceiling per 5-minute cycle, never a target: only genuinely fresh, unique,
// relevant stories are published. 6 (was 12): at 12 items in chunks of 2 plus
// rewrites, a cycle could spend 6-12 Gemini calls; over 264 cycles/day that
// exhausted the free daily request quota by early afternoon Israel time and
// the feed went silent until the Pacific-midnight reset (diagnosed
// 2026-12-30). 6/cycle is still a 72/hour ceiling, far above the genuinely
// fresh flow, and quota pacing below spreads the budget into the evening.
const MAX_NEW_PER_RUN = Math.floor(numEnv("MAX_NEW_PER_RUN", 6, { min: 1, max: 12 }));
// Self-imposed daily AI budgets (Pacific quota day). Gemini free tier is
// roughly 500 requests/day on flash-lite (varies per project, not
// guaranteed). News gets 320: the admin-AI workflow and Cloudflare admin
// chat share the same project quota but are NOT counted here, and on
// 2027-01-02 the counter hit 507 and the feed died for the day. 320 news
// + ~80 admin/reserve stays safely under the free cap. Pacing in
// quota-budget.mjs spreads the 320 across the whole Pacific day.
// Groq free tokens/day (~100K) fits only ~15-20 of our prompts, so Groq
// (12/day) is an emergency lane for major stories only.
const AI_DAILY_GEMINI_BUDGET = numEnv("AI_DAILY_GEMINI_BUDGET", 320, { min: 0, max: 100000 });
const AI_DAILY_GROQ_BUDGET = numEnv("AI_DAILY_GROQ_BUDGET", 12, { min: 0, max: 10000 });
// One rewrite chunk per cycle max: rewrites were a large share of burn.
const REWRITE_MAX_CHUNKS_PER_CYCLE = 1;
const FEED_TIMEOUT_MS = numEnv("FEED_TIMEOUT_MS", 10000, { min: 1000, max: 60000 });
const GEMINI_TIMEOUT_MS = numEnv("GEMINI_TIMEOUT_MS", 45000, { min: 1000, max: 120000 });
const MAX_ARTICLE_AGE_MS = 7 * 24 * 60 * 60 * 1000;
const MAX_FUTURE_SKEW_MS = 15 * 60 * 1000;
const IMAGE_CHECK_TIMEOUT_MS = numEnv("IMAGE_CHECK_TIMEOUT_MS", 5000, { min: 500, max: 30000 });
// Soft per-cycle deadline (see cycle-budget.mjs): optional work defers to
// the next cycle instead of drifting the 11-cycle job into GitHub's
// 65-minute cancellation (runs 412/413). The workflow passes an absolute
// NEWS_CYCLE_DEADLINE_MS so late cycles get a shorter budget.
const CYCLE_BUDGET_MS = numEnv("NEWS_CYCLE_BUDGET_MS", DEFAULT_CYCLE_BUDGET_MS, { min: 60000, max: 290000 });
let activeCycleBudget = null;
const cycleRemainingMs = () =>
  activeCycleBudget ? activeCycleBudget.remainingMs() : Number.POSITIVE_INFINITY;
const deferOptional = (label, reserveMs) => {
  if (activeCycleBudget?.shouldDefer(reserveMs)) {
    console.warn(
      `Cycle budget: deferring ${label} to next cycle ` +
        `(remaining=${Math.max(0, Math.round(cycleRemainingMs() / 1000))}s, reserve=${Math.round(reserveMs / 1000)}s).`,
    );
    return true;
  }
  return false;
};
const MAINTENANCE_INTERVAL_MS = 24 * 60 * 60 * 1000; // Daily (Spark read quota exhausted 2026-12-30)
const MAINTENANCE_BATCH_LIMIT = 30;
const MAINTENANCE_IMAGE_CHECKS_MAX = 12;
const MAINTENANCE_VIDEO_BACKFILL_MAX = 8;
const IMAGE_AUDIT_SCAN_LIMIT = 60;
const IMAGE_AUDIT_MAX_REPLACEMENTS_PER_RUN = 8;
const IMAGE_AUDIT_MAX_PROBES_PER_RUN = 16;
const TITLE_INDEX_MAX_TITLES = 500;
const TITLE_INDEX_MAX_IDS = 1000;
const TITLE_INDEX_MAX_FINGERPRINTS = 150;
const DEDUP_INDEX_VERSION = 2;
const MAX_RECENT_ERRORS = 10;
const YOUTUBE_VIDEO_ID_RE = /^[A-Za-z0-9_-]{11}$/;
const OFFICIAL_YOUTUBE_CHANNELS = [
  { name: "OpenAI", channelId: "UCXZCJLdBC09xxGZ6gcdrc6A", keywords: ["openai", "chatgpt", "gpt", "sora", "whisper", "o1", "o3", "o4"] },
  { name: "Google DeepMind", channelId: "UCP7jMXSY2xbc3KCAE0MHQ-A", keywords: ["deepmind", "gemini", "veo", "alphafold", "genie", "gemma"] },
  { name: "Anthropic", channelId: "UCrDwWp7EBBv4NwvScIpBDOA", keywords: ["anthropic", "claude"] },
  { name: "NVIDIA", channelId: "UCHuiy8bXnmK5nisYHUd1J5g", keywords: ["nvidia", "cuda", "blackwell", "rubin", "tensorrt", "nim", "geforce"] },
  { name: "Hugging Face", channelId: "UCHlNU7kIZhRgSbhHvFoy72w", keywords: ["hugging face", "huggingface", "transformers", "diffusers"] },
  { name: "Microsoft", channelId: "UCFtEEv80fQVKkD4h1PF-Xqw", keywords: ["microsoft", "copilot", "azure"] },
  { name: "Google", channelId: "UCK8sQmJBp8GCxrOtXWBpyEA", keywords: ["google", "gemini", "android"] },
  { name: "Google for Developers", channelId: "UC_x5XG1OV2P6uZZ5FSM9Ttw", keywords: ["google", "gemini", "android", "ai studio"] },
  { name: "Apple", channelId: "UCE_M8A5yxnLfW0KghEeajjw", keywords: ["apple", "apple intelligence", "siri", "iphone", "mac"] },
  { name: "Meta", channelId: "UC04FyDIvYXNecpbG8gyOw4A", keywords: ["meta", "llama"] },
];
const GEMINI_MODELS = [
  process.env.GEMINI_MODEL || "gemini-3.5-flash-lite",
  "gemini-3.8-flash",
];

// ---------------------------------------------------------------------------
// AI quota state: persisted in meta/aiQuota so a daily-quota 429 stops every
// following cycle from re-burning attempts until the Pacific-midnight reset,
// and so call counts pace the budget across the whole day. One read + at
// most one write per cycle. No key rotation: one Gemini key, one Groq key,
// provider fallback only.
// ---------------------------------------------------------------------------
const aiState = {
  loaded: false,
  dirty: false,
  pacificDayKey: "",
  geminiCallsToday: 0,
  groqCallsToday: 0,
  geminiCallsThisCycle: 0,
  groqCallsThisCycle: 0,
  // model -> ms timestamp until which it is daily-quota exhausted
  geminiExhaustedUntilByModel: {},
  groqExhaustedUntilMs: 0,
  // in-memory minute-rate cooldowns (not persisted)
  cooldownUntilByProvider: {},
  lastQuotaReason: "",
};

function isFirestoreQuotaError(err) {
  return err?.code === 8 || err?.code === "resource-exhausted" ||
    /RESOURCE_EXHAUSTED|Quota limit exceeded/i.test(String(err?.message || err || ""));
}
let firestoreQuotaExhausted = false;

async function loadAiQuotaState(db) {
  aiState.pacificDayKey = pacificDayKey();
  try {
    const snap = await db.collection("meta").doc("aiQuota").get();
    if (snap.exists) {
      const d = snap.data() || {};
      if (d.pacificDayKey === aiState.pacificDayKey) {
        aiState.geminiCallsToday = Number(d.geminiCallsToday || 0);
        aiState.groqCallsToday = Number(d.groqCallsToday || 0);
        aiState.geminiExhaustedUntilByModel =
          d.geminiExhaustedUntilByModel && typeof d.geminiExhaustedUntilByModel === "object"
            ? d.geminiExhaustedUntilByModel
            : {};
        aiState.groqExhaustedUntilMs = Number(d.groqExhaustedUntilMs || 0);
      }
    }
  } catch (err) {
    if (isFirestoreQuotaError(err)) firestoreQuotaExhausted = true;
    console.warn(`⚠ Could not read meta/aiQuota: ${sanitizeErrorMessage(err)}`);
  }
  aiState.loaded = true;
}

async function saveAiQuotaState(db) {
  if (!aiState.loaded || !aiState.dirty) return;
  try {
    await db.collection("meta").doc("aiQuota").set(
      {
        pacificDayKey: aiState.pacificDayKey,
        geminiCallsToday: aiState.geminiCallsToday,
        groqCallsToday: aiState.groqCallsToday,
        geminiExhaustedUntilByModel: aiState.geminiExhaustedUntilByModel,
        groqExhaustedUntilMs: aiState.groqExhaustedUntilMs,
        lastQuotaReason: aiState.lastQuotaReason || "",
        updatedAtMs: Date.now(),
      },
      { merge: true },
    );
    aiState.dirty = false;
  } catch (err) {
    console.warn(`⚠ Could not write meta/aiQuota: ${sanitizeErrorMessage(err)}`);
  }
}

function geminiModelExhausted(model, nowMs = Date.now()) {
  return Number(aiState.geminiExhaustedUntilByModel[model] || 0) > nowMs;
}
function allGeminiExhausted(nowMs = Date.now()) {
  return GEMINI_MODELS.every((m) => geminiModelExhausted(m, nowMs));
}
function groqExhausted(nowMs = Date.now()) {
  return aiState.groqExhaustedUntilMs > nowMs;
}
const FEEDS = [
  { name: "The Verge", url: "https://www.theverge.com/rss/index.xml", defaultCategory: "ai" },
  { name: "TechCrunch", url: "https://techcrunch.com/feed/", defaultCategory: "tools" },
  { name: "Ars Technica", url: "https://feeds.arstechnica.com/arstechnica/technology-lab", defaultCategory: "hardware" },
  { name: "Wired", url: "https://www.wired.com/feed/rss", defaultCategory: "ai" },
  { name: "OpenAI", url: "https://openai.com/news/rss.xml", defaultCategory: "models" },
  { name: "Google AI", url: "https://blog.google/technology/ai/rss/", defaultCategory: "models" },
  { name: "Google DeepMind", url: "https://deepmind.google/blog/rss.xml", defaultCategory: "models" },
  { name: "Hugging Face", url: "https://huggingface.co/blog/feed.xml", defaultCategory: "tools" },
  { name: "Hacker News", url: "https://hnrss.org/frontpage", defaultCategory: "hardware" },
  { name: "MIT Technology Review", url: "https://www.technologyreview.com/feed/", defaultCategory: "ai" },
  { name: "The Decoder", url: "https://the-decoder.com/feed/", defaultCategory: "ai" },
  { name: "NVIDIA", url: "https://blogs.nvidia.com/feed/", defaultCategory: "hardware" },
  { name: "Apple Machine Learning", url: "https://machinelearning.apple.com/rss.xml", defaultCategory: "models" },
  { name: "Amazon Science", url: "https://www.amazon.science/index.rss", defaultCategory: "ai" },
  { name: "IEEE Spectrum", url: "https://spectrum.ieee.org/rss/fulltext", defaultCategory: "hardware" },
  { name: "Globes Tech", url: "https://www.globes.co.il/webservice/rss/rssfeeder.asmx/FeederNode?iID=594", defaultCategory: "ai" },
  { name: "Geektime", url: "https://www.geektime.co.il/feed/", defaultCategory: "ai" },
  { name: "Ynet Tech", url: "https://www.ynet.co.il/Integration/StoryRss544.xml", defaultCategory: "ai" },
  { name: "Google News AI", url: "https://news.google.com/rss/search?q=artificial%20intelligence%20when%3A12h&hl=en-US&gl=US&ceid=US%3Aen", defaultCategory: "ai" },
  { name: "Google News Hebrew AI", url: "https://news.google.com/rss/search?q=%D7%91%D7%99%D7%A0%D7%94%20%D7%9E%D7%9C%D7%90%D7%9B%D7%95%D7%AA%D7%99%D7%AA%20when%3A12h&hl=he&gl=IL&ceid=IL%3Ahe", defaultCategory: "ai" },
  { name: "Google News Models", url: "https://news.google.com/rss/search?q=ChatGPT%20OR%20Gemini%20OR%20Claude%20OR%20Anthropic%20when%3A12h&hl=en-US&gl=US&ceid=US%3Aen", defaultCategory: "models" },
  { name: "Microsoft AI", url: "https://www.microsoft.com/en-us/ai/blog/feed/", defaultCategory: "models" },
  { name: "AWS Machine Learning", url: "https://aws.amazon.com/blogs/machine-learning/feed/", defaultCategory: "tools" },
  { name: "arXiv CS.AI", url: "https://export.arxiv.org/rss/cs.AI", defaultCategory: "models" },
  { name: "arXiv CS.CL", url: "https://export.arxiv.org/rss/cs.CL", defaultCategory: "models" },
  { name: "Show HN AI", url: "https://hnrss.org/show?q=AI+OR+LLM+OR+Claude+OR+Gemini", defaultCategory: "tools" },
  { name: "Product Hunt", url: "https://www.producthunt.com/feed", defaultCategory: "tools" },
  { name: "MarkTechPost", url: "https://www.marktechpost.com/feed/", defaultCategory: "ai" },
  { name: "Google News Benchmarks", url: "https://news.google.com/rss/search?q=Anthropic%20OR%20DeepMind%20OR%20OpenAI%20release%20OR%20benchmark%20when%3A12h&hl=en-US&gl=US&ceid=US%3Aen", defaultCategory: "models" },
  { name: "Mistral AI", url: "https://mistral.ai/news/rss", defaultCategory: "models" },
  { name: "Google News Labs", url: "https://news.google.com/rss/search?q=site%3Aanthropic.com%20OR%20site%3Aai.meta.com%20OR%20site%3Ax.ai%20when%3A12h&hl=en-US&gl=US&ceid=US%3Aen", defaultCategory: "models" },
  // Direct publisher feeds (2027-01-02): Google News wrappers do not embed
  // the publisher URL, so deep og:image extraction cannot reach the article.
  // Direct feeds give source images and are preferred in story clustering.
  { name: "VentureBeat AI", url: "https://venturebeat.com/category/ai/feed/", defaultCategory: "ai" },
  { name: "Engadget", url: "https://www.engadget.com/rss.xml", defaultCategory: "ai" },
  { name: "9to5Google", url: "https://9to5google.com/feed/", defaultCategory: "ai" },
  { name: "Android Authority", url: "https://www.androidauthority.com/feed/", defaultCategory: "ai" },
  { name: "ZDNet", url: "https://www.zdnet.com/news/rss.xml", defaultCategory: "ai" },
  { name: "The Register", url: "https://www.theregister.com/headlines.atom", defaultCategory: "hardware" },
  { name: "InfoQ", url: "https://feed.infoq.com/", defaultCategory: "tools" },
  { name: "Tom's Hardware", url: "https://www.tomshardware.com/feeds/all", defaultCategory: "hardware" },
  { name: "Axios", url: "https://api.axios.com/feed/", defaultCategory: "ai" },
  { name: "TGspot", url: "https://www.tgspot.co.il/feed/", defaultCategory: "ai" },
];

const ALLOWED_CATEGORIES = new Set([
  "ai",
  "models",
  "tools",
  "hardware",
  "security",
  "wonder",
  // Only reachable through the verified-quote gate in the save loop
  // (verbatim quote + named speaker + source name + https link, all
  // present in the fetched source text). Never assigned by AI alone.
  "quotes",
]);

// Feeds published by the company/organization itself: their article images
// are the "official" tier (after exact source-article photo, before
// licensed stock). Aggregator items never count as official.
const OFFICIAL_FEED_NAMES = new Set([
  "OpenAI",
  "Google AI",
  "Google DeepMind",
  "Hugging Face",
  "NVIDIA",
  "Apple Machine Learning",
  "Amazon Science",
  "Microsoft AI",
  "AWS Machine Learning",
  "Mistral AI",
]);

if (!GEMINI_API_KEY) {
  console.error("ERROR: GEMINI_API_KEY is missing. Add it to GitHub Secrets.");
  process.exit(1);
}
let app;
if (FIREBASE_SERVICE_ACCOUNT) {
  let serviceAccountObj;
  try {
    serviceAccountObj = JSON.parse(FIREBASE_SERVICE_ACCOUNT);
  } catch (err) {
    console.error("ERROR: FIREBASE_SERVICE_ACCOUNT is not valid JSON:", err.message);
    process.exit(1);
  }
  app = initializeApp({ credential: cert(serviceAccountObj) });
} else {
  app = initializeApp({ projectId: "gen-lang-client-0655823956" });
}
const db = getFirestore(app, DATABASE_ID);
const messaging = getMessaging(app);

const parser = new Parser({
  timeout: 8000,
  headers: { "User-Agent": "AI-Pulse-News-Fetcher/1.0 (+GitHub Actions)" },
  customFields: {
    item: [
      ["media:content", "mediaContent"],
      ["media:thumbnail", "mediaThumbnail"],
      ["content:encoded", "contentEncoded"],
      ["source", "sourceName"],
    ],
  },
});

// ---------------------------------------------------------------------------
// Helpers (URL normalization & dedup utilities imported from ./dedup-utils.mjs)
// ---------------------------------------------------------------------------
// Read a response body with a hard byte cap. `(await res.text()).slice(N)`
// downloads the WHOLE body first, so one huge/slow publisher page or feed
// could OOM or stall the cycle despite the slice.
async function readTextCapped(res, maxBytes) {
  if (!res.body || typeof res.body.getReader !== "function") {
    return (await res.text()).slice(0, maxBytes);
  }
  const reader = res.body.getReader();
  const chunks = [];
  let total = 0;
  try {
    while (total < maxBytes) {
      const { done, value } = await reader.read();
      if (done) break;
      if (!value) continue;
      const room = maxBytes - total;
      chunks.push(value.length > room ? value.subarray(0, room) : value);
      total += Math.min(value.length, room);
    }
  } finally {
    try { await reader.cancel(); } catch { /* already closed */ }
  }
  return new TextDecoder("utf-8", { fatal: false }).decode(
    Buffer.concat(chunks.map((c) => Buffer.from(c))),
  );
}

async function resolveGoogleNewsRedirectIfNeeded(candidateUrl, health = null) {
  const result = await resolveGoogleNewsUrl(candidateUrl, {
    readText: (res) => readTextCapped(res, 512 * 1024),
  });
  if (health) {
    if (result.resolved) health.googleNewsResolved = (health.googleNewsResolved || 0) + 1;
    else if (result.reason !== "not_google_news") {
      health.googleNewsUnresolved = (health.googleNewsUnresolved || 0) + 1;
      health.googleNewsUnresolvedReason = result.reason;
    }
  }
  const resolved = normalizeUrl(result.url || "");
  return resolved || candidateUrl;
}

function cleanXmlPayload(rawText) {
  if (!rawText || typeof rawText !== "string") {
    throw new Error("Empty RSS response");
  }
  // Strip UTF-8 BOM and any leading whitespace/junk before the first XML tag
  const withoutBom = rawText.replace(/^\uFEFF+/, "").trimStart();
  const firstTagIdx = withoutBom.indexOf("<");
  if (firstTagIdx === -1) {
    throw new Error("Response does not contain XML markup");
  }
  const xml = withoutBom.slice(firstTagIdx);
  const head = xml.slice(0, 400).toLowerCase();
  if (head.startsWith("<!doctype html") || head.startsWith("<html")) {
    throw new Error("Received HTML page instead of RSS/Atom XML");
  }
  return xml;
}

async function fetchAndParseFeed(feed) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), FEED_TIMEOUT_MS);
  try {
    const res = await fetch(feed.url, {
      method: "GET",
      redirect: "follow",
      signal: controller.signal,
      headers: {
        "User-Agent":
          "Mozilla/5.0 (compatible; AI-Pulse-News-Fetcher/1.0; +https://github.com/actions)",
        Accept:
          "application/rss+xml, application/atom+xml, application/xml, text/xml;q=0.9, */*;q=0.8",
        "Accept-Language": "he,en;q=0.9",
      },
    });
    if (!res.ok) {
      throw new Error(`HTTP ${res.status}`);
    }
    const rawText = await readTextCapped(res, 2 * 1024 * 1024);
    const xml = cleanXmlPayload(rawText);
    return await parser.parseString(xml);
  } finally {
    clearTimeout(timer);
  }
}

function extractSourceAndTitle(item, feedName) {
  const rawTitleOriginal = stripHtml(item.title || "");
  let sourceName = "";
  if (item.sourceName) {
    if (typeof item.sourceName === "string") {
      sourceName = item.sourceName;
    } else if (typeof item.sourceName === "object") {
      sourceName = item.sourceName._ || item.sourceName.title || "";
    }
  }
  sourceName = stripHtml(sourceName || feedName).slice(0, 80) || feedName;

  // Google News appends " - Real Publisher" at the end of item titles
  let cleanedTitle = rawTitleOriginal;
  if (feedName.startsWith("Google News") && sourceName && cleanedTitle.endsWith(` - ${sourceName}`)) {
    cleanedTitle = cleanedTitle.slice(0, -(` - ${sourceName}`).length).trim();
  }
  return { rawTitle: cleanedTitle, sourceName };
}

function stripHtml(text = "") {
  return String(text)
    .replace(/<[^>]+>/g, " ")
    .replace(/&nbsp;/gi, " ")
    .replace(/&amp;/gi, "&")
    .replace(/&lt;/gi, "<")
    .replace(/&gt;/gi, ">")
    .replace(/&quot;/gi, '"')
    .replace(/&#39;/gi, "'")
    .replace(/\s+/g, " ")
    .trim();
}

function extractRssImage(item) {
  const candidates = extractRssImageCandidates(item);
  return candidates[0]?.url || "";
}

function normalizeHttpsImage(raw) {
  const unwrapped = unwrapProxyOrRedirectUrl(raw);
  if (!unwrapped || isBlockedImageCandidate(unwrapped)) return "";
  return unwrapped;
}

function extractYouTubeVideoIdFromString(raw) {
  if (!raw || typeof raw !== "string") return "";
  const patterns = [
    /(?:youtube(?:-nocookie)?\.com\/(?:embed|shorts|live|v)\/|youtu\.be\/)([A-Za-z0-9_-]{11})/i,
    /[?&]v=([A-Za-z0-9_-]{11})/i,
  ];
  for (const re of patterns) {
    const m = raw.match(re);
    if (m?.[1] && YOUTUBE_VIDEO_ID_RE.test(m[1])) return m[1];
  }
  return "";
}

function extractRssYouTubeVideo(item) {
  let durationSec = 0;
  const mediaCandidates = [];
  if (Array.isArray(item.mediaContent)) {
    for (const mc of item.mediaContent) {
      if (mc?.$?.url) mediaCandidates.push(mc.$.url);
      const dur = Number(mc?.$?.duration || 0);
      if (Number.isFinite(dur) && dur > 0 && dur < 36000) durationSec = Math.round(dur);
    }
  }
  const html = `${item.link || ""} ${mediaCandidates.join(" ")} ${item.contentEncoded || ""} ${item.content || ""}`;
  const videoId = extractYouTubeVideoIdFromString(html);
  return { videoId, durationSec };
}


function mergeDeepImageCandidates(html, baseUrl, context) {
  const ranked = extractRankedImageCandidatesFromHtml(html, baseUrl, context);
  const deep = extractAdditionalSourceImageCandidates(html, baseUrl)
    .filter((c) => !rejectionReason(c));
  const seen = new Set(ranked.map((c) => String(c.url || "").split("#")[0]));
  const extra = deep.filter((c) => !seen.has(String(c.url).split("#")[0]));
  if (!extra.length) return ranked;
  const extraRanked = context ? rankImageCandidatesForArticle(extra, context) : extra;
  return [...ranked, ...extraRanked].sort((a,b)=>
    Number(b.relevanceAccepted||false)-Number(a.relevanceAccepted||false) ||
    Number(b.relevanceScore||b.baseScore||0)-Number(a.relevanceScore||a.baseScore||0));
}

async function fetchImageCandidatesFromPage(pageUrl, timeoutMs = 6000, context = null) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const res = await fetch(pageUrl, {
      method: "GET",
      redirect: "follow",
      signal: controller.signal,
      headers: {
        "User-Agent": "Mozilla/5.0 (compatible; AI-Pulse-Reader/1.4)",
        Accept: "text/html,application/xhtml+xml",
      },
    });
    if (!res.ok) return [];
    const ct = res.headers.get("content-type") || "";
    if (!ct.includes("text/html")) return [];
    const html = (await readTextCapped(res, 1024 * 1024)).slice(0, 350000);
    return mergeDeepImageCandidates(html, res.url || pageUrl, context);
  } catch {
    return [];
  } finally {
    clearTimeout(timer);
  }
}


function decodeHtmlEntities(text) {
  return String(text || "")
    .replace(/&#x([0-9a-f]+);/gi, (_, h) => String.fromCodePoint(parseInt(h, 16)))
    .replace(/&#(\d+);/g, (_, d) => String.fromCodePoint(parseInt(d, 10)))
    .replace(/&nbsp;/gi, " ")
    .replace(/&quot;/gi, '"')
    .replace(/&apos;/gi, "'")
    .replace(/&lt;/gi, "<")
    .replace(/&gt;/gi, ">")
    .replace(/&amp;/gi, "&");
}

/**
 * Article text extraction, fact cards and the completeness/promise gate live
 * in ./article-depth.mjs (unit-tested). The old local extractor dropped
 * short fact-bearing lines, stopped at the first </article>, and a short
 * page teaser replaced richer RSS full text — all reasons articles came out
 * thin and a headline could promise an answer the body never gave.
 */
function countWords(text) {
  return String(text || "").trim().split(/\s+/).filter(Boolean).length;
}

function assessArticleQuality(ai, item) {
  const completeness = assessCompleteness(ai, item, item?.factCard || null);
  return {
    ...completeness,
    tooShort: completeness.reasons.some((r) => r.includes("גוף קצר מדי")),
    needsRewrite: completeness.needsRewrite,
  };
}

async function fetchArticlePageMetadata(articleUrl, context = null) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 7500);
  try {
    const res = await fetch(articleUrl, {
      method: "GET",
      redirect: "follow",
      signal: controller.signal,
      headers: {
        "User-Agent": "Mozilla/5.0 (compatible; AI-Pulse-Reader/1.4)",
        Accept: "text/html,application/xhtml+xml",
      },
    });
    const finalUrl = normalizeUrl(res.url || "") || "";
    if (!res.ok) return { imageUrl: "", imageCandidates: [], sameSiteLinks: [], youtubeVideoId: "", finalUrl, articleText: "" };
    const contentType = res.headers.get("content-type") || "";
    if (!contentType.includes("text/html")) {
      return { imageUrl: "", imageCandidates: [], sameSiteLinks: [], youtubeVideoId: "", finalUrl, articleText: "" };
    }

    // Read bounded chunk to stay fast & light while capturing JSON-LD and body <img>/srcset
    const html = (await readTextCapped(res, 1024 * 1024)).slice(0, 350000);
    const effectiveBase = finalUrl || articleUrl;
    const imageCandidates = mergeDeepImageCandidates(html, effectiveBase, context);
    const sameSiteLinks = []; // Other-article images are never used for this story.
    const imageUrl = imageCandidates.find((c) => c.relevanceAccepted)?.url || "";

    // Look ONLY for official embedded/linked YouTube video in the publisher's page
    const videoMetaPatterns = [
      /<meta[^>]+property=["']og:video(?::url|:secure_url)?["'][^>]+content=["']([^"']+)["']/i,
      /<iframe[^>]+src=["']([^"']*youtube(?:-nocookie)?\.com\/embed\/[^"']+)["']/i,
      /https?:\/\/(?:www\.)?(?:youtube(?:-nocookie)?\.com\/(?:embed\/|watch\?v=|shorts\/)|youtu\.be\/)[A-Za-z0-9_-]{11}/i,
    ];
    let youtubeVideoId = "";
    for (const vRegex of videoMetaPatterns) {
      const vMatch = html.match(vRegex);
      if (vMatch) {
        const vid = extractYouTubeVideoIdFromString(vMatch[1] || vMatch[0]);
        if (vid) {
          youtubeVideoId = vid;
          break;
        }
      }
    }
    const articleText = extractArticleTextFromHtml(html);
    return { imageUrl, imageCandidates, sameSiteLinks, youtubeVideoId, finalUrl, articleText };
  } catch {
    return { imageUrl: "", imageCandidates: [], sameSiteLinks: [], youtubeVideoId: "", finalUrl: "", articleText: "" };
  } finally {
    clearTimeout(timer);
  }
}

async function verifyYouTubeVideoOembed(videoId, durationHintSec = 0) {
  if (!videoId || !YOUTUBE_VIDEO_ID_RE.test(videoId)) return null;
  const watchUrl = `https://www.youtube.com/watch?v=${videoId}`;
  const oembedUrl = `https://www.youtube.com/oembed?url=${encodeURIComponent(watchUrl)}&format=json`;
  const data = await fetchJsonWithTimeout(oembedUrl, 4000);
  if (!data || !data.title) return null;
  const title = stripHtml(String(data.title || "")).slice(0, 180);
  const channel = stripHtml(String(data.author_name || "")).slice(0, 100);
  if (!title || /\bsubscribe\b/i.test(title)) return null;
  const thumb = normalizeHttpsImage(data.thumbnail_url) || `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`;
  return {
    videoId,
    videoTitle: title,
    videoChannel: channel || "YouTube",
    videoThumbnailUrl: thumb,
    videoDurationSec: Number.isFinite(durationHintSec) && durationHintSec > 0 ? Math.round(durationHintSec) : 0,
  };
}

function parseYouTubeAtomEntries(xmlText, fallbackChannelName) {
  const entries = [];
  const channelTitleMatch = xmlText.match(/<author>\s*<name>([^<]+)<\/name>/i);
  const channelName = stripHtml(channelTitleMatch?.[1] || fallbackChannelName);
  const entryMatches = xmlText.matchAll(/<entry>([\s\S]*?)<\/entry>/gi);
  for (const m of entryMatches) {
    const block = m[1];
    const videoId = block.match(/<yt:videoId>([A-Za-z0-9_-]{11})<\/yt:videoId>/)?.[1] || "";
    if (!YOUTUBE_VIDEO_ID_RE.test(videoId)) continue;
    const title = stripHtml(block.match(/<title>([^<]+)<\/title>/)?.[1] || "");
    const pubStr = block.match(/<published>([^<]+)<\/published>/)?.[1] || "";
    const publishedMs = pubStr ? new Date(pubStr).getTime() : 0;
    const thumb = block.match(/<media:thumbnail[^>]+url=["']([^"']+)["']/)?.[1] || "";
    if (title) {
      entries.push({
        videoId,
        title,
        channelName,
        publishedMs: Number.isFinite(publishedMs) ? publishedMs : 0,
        thumbnailUrl: normalizeHttpsImage(thumb) || `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`,
      });
    }
  }
  return entries;
}

async function fetchOfficialYouTubeCatalog() {
  const catalog = [];
  await Promise.all(
    OFFICIAL_YOUTUBE_CHANNELS.map(async (ch) => {
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), 4500);
      try {
        const res = await fetch(`https://www.youtube.com/feeds/videos.xml?channel_id=${ch.channelId}`, {
          method: "GET",
          signal: controller.signal,
          headers: { "User-Agent": "AI-Pulse-News-Fetcher/1.0" },
        });
        if (!res.ok) return;
        const xml = await readTextCapped(res, 512 * 1024);
        const entries = parseYouTubeAtomEntries(xml, ch.name);
        for (const e of entries.slice(0, 10)) {
          catalog.push({ ...e, channelKeywords: ch.keywords });
        }
      } catch {
        // Skip silently if a feed is slow or unreachable
      } finally {
        clearTimeout(timer);
      }
    })
  );
  return catalog;
}

const GENERIC_VIDEO_STOPWORDS = new Set([
  "the", "and", "for", "with", "from", "that", "this", "into", "over", "how", "why", "what",
  "new", "model", "models", "introducing", "announcing", "announce", "release", "released",
  "update", "official", "video", "demo", "live", "keynote", "news", "using", "build", "more",
  "openai", "google", "deepmind", "anthropic", "nvidia", "microsoft", "apple", "meta", "hugging", "face",
]);

function findMatchingOfficialYouTubeVideo({ rawTitle = "", sourceName = "", publishedAtMs = 0 }, catalog) {
  if (!Array.isArray(catalog) || catalog.length === 0) return null;
  const hay = `${sourceName} ${rawTitle}`.toLowerCase();
  const articleTokens = normalizeTitle(rawTitle)
    .split(" ")
    .filter((w) => w.length >= 3 && !GENERIC_VIDEO_STOPWORDS.has(w));
  if (articleTokens.length === 0) return null;

  let best = null;
  let bestScore = 0;
  for (const vid of catalog) {
    if (publishedAtMs > 0 && vid.publishedMs > 0) {
      const diffMs = Math.abs(publishedAtMs - vid.publishedMs);
      if (diffMs > 10 * 24 * 60 * 60 * 1000) continue;
    }
    const brandMatched = vid.channelKeywords.some((kw) => hay.includes(kw));
    if (!brandMatched) continue;

    const vidTokens = new Set(
      normalizeTitle(vid.title)
        .split(" ")
        .filter((w) => w.length >= 3 && !GENERIC_VIDEO_STOPWORDS.has(w))
    );
    let overlap = 0;
    for (const t of articleTokens) {
      if (vidTokens.has(t)) overlap++;
    }
    const sim = titleSimilarity(rawTitle, vid.title);
    if (overlap >= 2 || sim >= 0.36) {
      const score = overlap * 10 + sim * 10;
      if (score > bestScore) {
        bestScore = score;
        best = vid;
      }
    }
  }
  return best;
}

// Repeating static fallback pool removed intentionally — all fallbacks go through
// the global permanent Firestore image registry + Wikimedia Commons / Openverse APIs.

function hasHebrew(text) {
  return /[\u0590-\u05FF]/.test(String(text || ""));
}

function sanitizeErrorMessage(err) {
  const raw = typeof err === "string" ? err : err?.message || String(err || "Unknown error");
  // Never leak keys, tokens, or URL query strings containing credentials
  return raw
    .replace(/key=[^&\s"']+/gi, "key=[REDACTED]")
    .replace(/Bearer\s+[A-Za-z0-9._\-]+/gi, "Bearer [REDACTED]")
    .replace(/AIza[0-9A-Za-z_\-]{10,}/g, "[REDACTED]")
    .replace(/gsk_[0-9A-Za-z_\-]{10,}/g, "[REDACTED]")
    .slice(0, 200);
}

async function verifyImageUrlReachable(rawUrl) {
  const probe = await probeImageMetadata(rawUrl, { timeoutMs: IMAGE_CHECK_TIMEOUT_MS });
  return Boolean(probe?.ok);
}

function sanitizeReaderAddressing(raw = "") {
  let s = String(raw || "");
  if (!s) return "";
  const replacements = [
    [/(?<![\u0590-\u05FF])למה זה שווה לדודי(?![\u0590-\u05FF])/g, "למה זה חשוב"],
    [/(?<![\u0590-\u05FF])למה זה חשוב לדודי(?![\u0590-\u05FF])/g, "למה זה חשוב"],
    [/(?<![\u0590-\u05FF])למה זה משנה לדודי(?![\u0590-\u05FF])/g, "למה זה משנה"],
    [/(?<![\u0590-\u05FF])למה זה רלוונטי לדודי(?![\u0590-\u05FF])/g, "למה זה חשוב"],
    [/(?<![\u0590-\u05FF])למה זה מעניין את דודי(?![\u0590-\u05FF])/g, "למה זה מעניין"],
    [/(?<![\u0590-\u05FF])מה זה אומר לדודי(?![\u0590-\u05FF])/g, "מה זה אומר למשתמשים"],
    [/(?<![\u0590-\u05FF])מה זה אומר עבור דודי(?![\u0590-\u05FF])/g, "מה זה אומר למשתמשים"],
    [/(?<![\u0590-\u05FF])מה זה נותן לדודי(?![\u0590-\u05FF])/g, "מה זה נותן למשתמשים"],
    [/(?<![\u0590-\u05FF])מה דודי צריך לדעת(?![\u0590-\u05FF])/g, "מה חשוב לדעת"],
    [/(?<![\u0590-\u05FF])בשבילך[, ]+דודי(?![\u0590-\u05FF])/g, "לקוראים"],
    [/(?<![\u0590-\u05FF])עבורך[, ]+דודי(?![\u0590-\u05FF])/g, "לקוראים"],
    [/(?<![\u0590-\u05FF])(?:שלום|היי)[, ]+דודי(?![\u0590-\u05FF])/g, ""],
    [/(?<![\u0590-\u05FF])עבור דודי(?![\u0590-\u05FF])/g, "עבור המשתמשים"],
    [/(?<![\u0590-\u05FF])בשביל דודי(?![\u0590-\u05FF])/g, "עבור המשתמשים"],
    [/(?<![\u0590-\u05FF])את דודי(?![\u0590-\u05FF])/g, "את המשתמשים"],
    [/(?<![\u0590-\u05FF])של דודי(?![\u0590-\u05FF])/g, "של המשתמשים"],
    [/(?<![\u0590-\u05FF])לדודי(?![\u0590-\u05FF])/g, "למשתמשים"],
    [/(?<![\u0590-\u05FF])בדודי(?![\u0590-\u05FF])/g, "במשתמשים"],
    [/(?<![\u0590-\u05FF])מדודי(?![\u0590-\u05FF])/g, "מהמשתמשים"],
    [/(?<![\u0590-\u05FF])ודודי(?![\u0590-\u05FF])/g, "ומשתמשים"],
    [/(?<![\u0590-\u05FF])דודי(?![\u0590-\u05FF])/g, "המשתמשים"],
    [/(?<![A-Za-z])for Dudi(?![A-Za-z])/gi, "for readers"],
    [/(?<![A-Za-z])Dudi(?![A-Za-z])/gi, "readers"],
  ];
  for (const [pattern, target] of replacements) {
    s = s.replace(pattern, target);
  }
  return s.replace(/[ \t]{2,}/g, " ").replace(/ +\n/g, "\n").trim();
}

function sanitizeArticleTextFields(data) {
  const patch = {};
  for (const key of ["title", "summary", "bodyMarkdown", "opinionSummary"]) {
    if (typeof data[key] === "string" && data[key]) {
      const cleaned = sanitizeReaderAddressing(data[key]);
      if (cleaned !== data[key]) {
        patch[key] = cleaned;
      }
    }
  }
  if (Array.isArray(data.terms)) {
    let termsChanged = false;
    const cleanedTerms = data.terms.map((t) => {
      if (!t || typeof t !== "object") return t;
      const nt = sanitizeReaderAddressing(String(t.term || ""));
      const ns = sanitizeReaderAddressing(String(t.simple || ""));
      if (nt !== String(t.term || "") || ns !== String(t.simple || "")) {
        termsChanged = true;
      }
      return { term: nt, simple: ns };
    });
    if (termsChanged) patch.terms = cleanedTerms;
  }
  return patch;
}

function validateArticleData(docData, nowMs = Date.now()) {
  if (!docData || typeof docData !== "object") return { ok: false, reason: "empty_doc" };
  const title = String(docData.title || "").trim();
  const summary = String(docData.summary || "").trim();
  const body = String(docData.bodyMarkdown || "").trim();
  const sourceUrl = normalizeUrl(docData.sourceUrl);
  const sourceName = String(docData.sourceName || "").trim();
  const category = String(docData.category || "").trim();
  const publishedAtMs = Number(docData.publishedAtMs || 0);
  const imageUrl = normalizeHttpsImage(docData.imageUrl);
  const isIllustration =
    docData.imageKind === "illustration" || docData.imageOrigin === "illustration" ||
    docData.imageKind === "generated_illustration" || docData.imageOrigin === "generated_illustration";

  if (title.length < 6 || title.length > 180 || !hasHebrew(title)) {
    return { ok: false, reason: "invalid_hebrew_title" };
  }
  if (summary.length < 10 || summary.length > 300 || !hasHebrew(summary)) {
    return { ok: false, reason: "invalid_hebrew_summary" };
  }
  if (body.length < 20 || body.length > 12000) {
    return { ok: false, reason: "invalid_body_length" };
  }
  if (!ALLOWED_CATEGORIES.has(category)) {
    return { ok: false, reason: "invalid_category" };
  }
  if (category === "quotes") {
    // Defence in depth behind classifyQuote: no quote fields, no quotes.
    const quoteOk =
      String(docData.quoteText || "").trim().length >= 12 &&
      String(docData.quoteSpeaker || "").trim().length >= 2 &&
      String(docData.quoteSourceName || "").trim().length >= 1 &&
      /^https:\/\/\S+$/.test(String(docData.quoteSourceUrl || "").trim());
    if (!quoteOk) return { ok: false, reason: "invalid_quote_fields" };
  }
  if (!sourceUrl || !sourceUrl.startsWith("https://")) {
    return { ok: false, reason: "invalid_source_url" };
  }
  if (!sourceName) {
    return { ok: false, reason: "missing_source_name" };
  }
  if (
    !Number.isFinite(publishedAtMs) ||
    publishedAtMs < nowMs - MAX_ARTICLE_AGE_MS ||
    publishedAtMs > nowMs + 24 * 60 * 60 * 1000
  ) {
    return { ok: false, reason: "invalid_published_date" };
  }
  if (!imageUrl && !(isIllustration && docData.imageIdentity)) {
    return { ok: false, reason: "invalid_image_url" };
  }
  if (!isIllustration && Number(docData.imageRelevanceScore || 0) < 42) {
    return { ok: false, reason: "image_relevance_too_low" };
  }
  if (docData.completenessScore != null && Number(docData.completenessScore) < 55) {
    return { ok: false, reason: "article_completeness_too_low" };
  }
  if (docData.promiseAnswered === false) {
    return { ok: false, reason: "headline_promise_unanswered" };
  }
  return { ok: true, reason: null };
}

function serializeFingerprintForIndex(item) {
  const fp = buildStoryFingerprint(item);
  // `item` may already be a fingerprint (recentFingerprints re-serialized
  // every run): fall back to its carried fields so title/summary/url/image
  // are not erased from meta/titleIndex over successive cycles.
  return {
    id: String(item.id || fp.id || "").slice(0, 48),
    title: sanitizeReaderAddressing(String(item.title || item.rawTitle || fp.title || "")).slice(0, 180),
    sourceTitle: String(item.sourceTitle || item.rawTitle || fp.sourceTitle || "").slice(0, 180),
    summary: sanitizeReaderAddressing(String(item.summary || item.rawSnippet || fp.summary || "")).slice(0, 180),
    sourceUrl: (fp.urlKey || item.urlKey || "").slice(0, 260),
    imageKey: (fp.imageKey || item.imageKey || "").slice(0, 200),
    storyKey: (fp.storyKey || item.storyKey || "").slice(0, 120),
    publishedAtMs: Number(item.publishedAtMs || fp.publishedAtMs || 0),
  };
}

async function cleanupDuplicatesAndImages(db) {
  const indexRef = db.collection("meta").doc("titleIndex");
  const indexSnap = await indexRef.get();
  if (indexSnap.exists && Number(indexSnap.data().dedupVersion || 0) >= DEDUP_INDEX_VERSION) {
    const d = indexSnap.data();
    console.log(`Cleanup: dedupVersion=${DEDUP_INDEX_VERSION} already synced, using meta/titleIndex (1 read).`);
    return {
      keptTitles: (d.titles || []).slice(0, TITLE_INDEX_MAX_TITLES),
      knownIds: new Set((d.ids || []).slice(0, TITLE_INDEX_MAX_IDS)),
      knownImageKeys: new Set((d.imageKeys || []).filter(Boolean)),
      recentFingerprints: (Array.isArray(d.recentFingerprints) ? d.recentFingerprints : [])
        .slice(0, TITLE_INDEX_MAX_FINGERPRINTS)
        .map((x) => buildStoryFingerprint(x)),
      personalRefCleanupDone: Boolean(d.personalRefCleanupDone),
      indexRef,
      deleted: 0,
      backfilled: 0,
    };
  }

  const snap = await db.collection("articles").orderBy("publishedAtMs", "desc").limit(300).get();
  const docs = snap.docs.map((d) => ({ id: d.id, ref: d.ref, data: d.data() || {} }));
  const sorted = [...docs].sort(
    (a, b) =>
      articleRichnessScore(b.data) - articleRichnessScore(a.data) ||
      (b.data.publishedAtMs || 0) - (a.data.publishedAtMs || 0)
  );
  const kept = [];
  const keptFps = [];
  const dupes = [];
  for (const doc of sorted) {
    const fp = buildStoryFingerprint({ id: doc.id, ...doc.data });
    if (keptFps.some((kfp) => isSameStory(fp, kfp))) {
      dupes.push(doc);
    } else {
      kept.push(doc);
      keptFps.push(fp);
    }
  }

  let backfilled = 0;
  let batch = db.batch();
  let opsInBatch = 0;
  const flushBatchIfNeeded = async () => {
    if (opsInBatch >= 400) {
      await batch.commit();
      batch = db.batch();
      opsInBatch = 0;
    }
  };

  for (const d of dupes) {
    batch.delete(d.ref);
    opsInBatch++;
    await flushBatchIfNeeded();
  }
  for (let i = 0; i < kept.length; i++) {
    const k = kept[i];
    const fp = keptFps[i];
    const patch = sanitizeArticleTextFields(k.data);
    // Missing/legacy/duplicate images are remediated by the global permanent registry + CC fallback pass.
    if (!k.data.storyKey && fp.storyKey) {
      patch.storyKey = fp.storyKey;
    }
    if (Object.keys(patch).length > 0) {
      batch.update(k.ref, patch);
      opsInBatch++;
      await flushBatchIfNeeded();
    }
  }
  if (opsInBatch > 0) await batch.commit();

  const orderedKept = [...kept].sort((a, b) => (b.data.publishedAtMs || 0) - (a.data.publishedAtMs || 0));
  const titles = orderedKept.map((k) => sanitizeReaderAddressing(k.data.title)).filter(Boolean).slice(0, TITLE_INDEX_MAX_TITLES);
  const ids = orderedKept.map((k) => k.id).slice(0, TITLE_INDEX_MAX_IDS);
  const imageKeys = [...new Set(orderedKept.map((k) => normalizeImageKey(k.data.imageUrl)).filter(Boolean))].slice(0, TITLE_INDEX_MAX_TITLES);
  const recentFingerprints = orderedKept
    .slice(0, TITLE_INDEX_MAX_FINGERPRINTS)
    .map((k) => serializeFingerprintForIndex({ id: k.id, ...k.data }));

  await indexRef.set(
    {
      cleanupDone: true,
      dedupVersion: DEDUP_INDEX_VERSION,
      personalRefCleanupDone: true,
      titles,
      ids,
      imageKeys,
      recentFingerprints,
      updatedAtMs: Date.now(),
    },
    { merge: true }
  );
  console.log(
    `Cleanup (dedupVersion=${DEDUP_INDEX_VERSION}): deleted ${dupes.length} duplicate articles, backfilled images for ${backfilled} articles, kept ${kept.length}, wrote meta/titleIndex.`
  );
  return {
    keptTitles: titles,
    knownIds: new Set(ids),
    knownImageKeys: new Set(imageKeys),
    recentFingerprints: recentFingerprints.map((x) => buildStoryFingerprint(x)),
    personalRefCleanupDone: true,
    indexRef,
    deleted: dupes.length,
    backfilled,
  };
}

/**
 * One-time low-quota self-heal for existing historical articles so no published
 * article still contains personal addressing to Dudi, without touching facts.
 */
async function cleanupPersonalReferencesOnce(db, cleanup) {
  if (cleanup.personalRefCleanupDone) return 0;
  let repaired = 0;
  try {
    const snap = await db.collection("articles").orderBy("publishedAtMs", "desc").limit(300).get();
    let batch = db.batch();
    let inBatch = 0;
    for (const d of snap.docs) {
      const data = d.data() || {};
      const patch = sanitizeArticleTextFields(data);
      if (Object.keys(patch).length > 0) {
        batch.update(d.ref, patch);
        repaired++;
        inBatch++;
        if (inBatch >= 400) {
          await batch.commit();
          batch = db.batch();
          inBatch = 0;
        }
      }
    }
    if (inBatch > 0) await batch.commit();
    await cleanup.indexRef.set({ personalRefCleanupDone: true, updatedAtMs: Date.now() }, { merge: true });
    cleanup.personalRefCleanupDone = true;
    console.log(`Self-heal personal addressing sweep: repaired ${repaired} existing articles.`);
  } catch (err) {
    console.warn(`⚠ Personal addressing sweep warning: ${sanitizeErrorMessage(err)}`);
  }
  return repaired;
}

/**
 * Low-quota periodic self-healing maintenance (runs at most once every 6 hours,
 * scanning only the latest 60 articles). Never deletes unique stories.
 */
async function runPeriodicMaintenance(db, cleanup, statsRef, nowMs, youtubeCatalog = []) {
  let imagesBackfilled = 0;
  let fieldsRepaired = 0;
  let duplicatesDeleted = 0;
  const errors = [];

  try {
    const snap = await db
      .collection("articles")
      .orderBy("publishedAtMs", "desc")
      .limit(MAINTENANCE_BATCH_LIMIT)
      .get();

    const docs = snap.docs.map((d) => ({ id: d.id, ref: d.ref, data: d.data() || {} }));
    const sorted = [...docs].sort(
      (a, b) =>
        articleRichnessScore(b.data) - articleRichnessScore(a.data) ||
        (b.data.publishedAtMs || 0) - (a.data.publishedAtMs || 0)
    );

    const kept = [];
    const keptFps = [];
    const dupes = [];
    for (const doc of sorted) {
      const fp = buildStoryFingerprint({ id: doc.id, ...doc.data });
      if (keptFps.some((kfp) => isSameStory(fp, kfp))) {
        dupes.push(doc);
      } else {
        kept.push(doc);
        keptFps.push(fp);
      }
    }

    const batch = db.batch();
    let writeCount = 0;

    for (const d of dupes) {
      batch.delete(d.ref);
      duplicatesDeleted++;
      writeCount++;
    }

    let remoteChecks = 0;
    let videoBackfills = 0;
    const seenImageKeysInHeal = new Set();
    for (const k of kept) {
      const data = k.data;
      const patch = sanitizeArticleTextFields(data);
      const validCat = ALLOWED_CATEGORIES.has(data.category) ? data.category : "ai";
      if (data.category !== validCat) patch.category = validCat;

      if (!data.sourceName || typeof data.sourceName !== "string" || !data.sourceName.trim()) {
        try {
          patch.sourceName = new URL(data.sourceUrl).hostname.replace(/^www\./, "");
        } catch {
          patch.sourceName = "AI Pulse";
        }
      }

      const imp = Number(data.importance);
      if (!Number.isFinite(imp) || imp < 1 || imp > 10) {
        patch.importance = Math.max(1, Math.min(10, Math.round(imp || 5)));
      }
      const rt = Number(data.readTimeMinutes);
      if (!Number.isFinite(rt) || rt < 1 || rt > 10) {
        patch.readTimeMinutes = Math.max(1, Math.min(10, Math.round(rt || 2)));
      }

      const pubMs = Number(data.publishedAtMs || 0);
      if (pubMs > 0 && (!data.publishedDateLabel || !data.publishedTimeLabel)) {
        const { dateLabel, timeLabel } = getIsraelDateParts(new Date(pubMs));
        if (!data.publishedDateLabel) patch.publishedDateLabel = dateLabel;
        if (!data.publishedTimeLabel) patch.publishedTimeLabel = timeLabel;
      }

      if (!data.summary && typeof data.bodyMarkdown === "string" && data.bodyMarkdown.trim()) {
        patch.summary = sanitizeReaderAddressing(data.bodyMarkdown.trim().slice(0, 190));
      }
      if (!data.bodyMarkdown && typeof data.summary === "string" && data.summary.trim()) {
        patch.bodyMarkdown = sanitizeReaderAddressing(data.summary.trim());
      }

      // Image deduplication, legacy-fallback replacement, and registered backup URLs are
      // handled exclusively by runImageRegistryAndAudit() (never repeating static stock URLs).

      // Safely backfill official YouTube video on recent articles if missing
      const existingVid = String(data.videoId || "");
      if (existingVid && !YOUTUBE_VIDEO_ID_RE.test(existingVid)) {
        patch.videoId = "";
        patch.videoTitle = "";
        patch.videoChannel = "";
        patch.videoThumbnailUrl = "";
        patch.videoDurationSec = 0;
      } else if (!existingVid && youtubeCatalog.length > 0 && videoBackfills < MAINTENANCE_VIDEO_BACKFILL_MAX) {
        const match = findMatchingOfficialYouTubeVideo(
          {
            rawTitle: data.title || "",
            sourceName: data.sourceName || "",
            publishedAtMs: pubMs,
          },
          youtubeCatalog
        );
        if (match) {
          videoBackfills++;
          const verified = await verifyYouTubeVideoOembed(match.videoId);
          if (verified) {
            patch.videoId = verified.videoId;
            patch.videoTitle = verified.videoTitle;
            patch.videoChannel = verified.videoChannel;
            patch.videoThumbnailUrl = verified.videoThumbnailUrl;
            patch.videoDurationSec = verified.videoDurationSec;
          }
        }
      }

      if (Object.keys(patch).length > 0) {
        const nonImageKeys = Object.keys(patch).filter(
          (key) => key !== "imageUrl" && key !== "imageCredit"
        );
        if (nonImageKeys.length > 0) fieldsRepaired++;
        batch.update(k.ref, patch);
        writeCount++;
      }
    }

    if (writeCount > 0) {
      await batch.commit();
    }

    // Ensure meta/titleIndex remains strictly bounded
    const trimmedTitles = [...new Set([...kept.map((k) => sanitizeReaderAddressing(k.data.title)).filter(Boolean), ...cleanup.keptTitles])]
      .slice(0, TITLE_INDEX_MAX_TITLES);
    const trimmedIds = [...new Set([...kept.map((k) => k.id).filter(Boolean), ...cleanup.knownIds])]
      .slice(0, TITLE_INDEX_MAX_IDS);
    const trimmedImageKeys = [
      ...new Set([
        ...kept.map((k) => normalizeImageKey(k.data.imageUrl)).filter(Boolean),
        ...(cleanup.knownImageKeys || []),
      ]),
    ].slice(0, TITLE_INDEX_MAX_TITLES);
    const mergedFps = [];
    for (const candidate of [
      ...kept.map((k) => serializeFingerprintForIndex({ id: k.id, ...k.data })),
      ...(cleanup.recentFingerprints || []).map((fp) => serializeFingerprintForIndex(fp)),
    ]) {
      if (!mergedFps.some((m) => m.id === candidate.id || (m.sourceUrl && m.sourceUrl === candidate.sourceUrl))) {
        mergedFps.push(candidate);
      }
      if (mergedFps.length >= TITLE_INDEX_MAX_FINGERPRINTS) break;
    }
    await cleanup.indexRef.set(
      {
        cleanupDone: true,
        dedupVersion: DEDUP_INDEX_VERSION,
        personalRefCleanupDone: true,
        titles: trimmedTitles,
        ids: trimmedIds,
        imageKeys: trimmedImageKeys,
        recentFingerprints: mergedFps,
        updatedAtMs: nowMs,
      },
      { merge: true }
    );
    cleanup.keptTitles = trimmedTitles;
    cleanup.knownIds = new Set(trimmedIds);
    cleanup.knownImageKeys = new Set(trimmedImageKeys);
    cleanup.recentFingerprints = mergedFps.map((x) => buildStoryFingerprint(x));

    // Inspect/repair daily notification counter doc
    const statsSnap = await statsRef.get();
    if (statsSnap.exists) {
      const rawCount = Number(statsSnap.data()?.sentCount);
      if (!Number.isFinite(rawCount) || rawCount < 0) {
        await statsRef.set({ sentCount: 0, updatedAt: FieldValue.serverTimestamp() }, { merge: true });
        fieldsRepaired++;
      }
    }

    // Gradually enrich thin/incomplete articles from their own source page:
    // legacy short bodies, low completeness scores, unanswered headline
    // promises and bodyNeedsRepair flags. Title may change only to a modest
    // title when the promised answer is not in the source. Comments, saves,
    // images and identity are untouched. Max 2 per cycle to bound AI quota.
    let enriched = 0;
    // Never spend the Groq emergency lane (or retry an exhausted Gemini)
    // on enriching old articles; fresh news has priority for quota.
    const shortDocs = (allGeminiExhausted() || aiState.geminiCallsToday >= AI_DAILY_GEMINI_BUDGET ? [] : kept)
      .filter((k) => {
        const d = k.data;
        const thin =
          (Number(d.bodyVersion || 0) < 3 && countWords(String(d.bodyMarkdown || "")) < 320) ||
          d.bodyNeedsRepair === true ||
          d.promiseAnswered === false ||
          (Number(d.completenessScore || 100) < 70 && Number(d.completenessScore || 0) > 0);
        return (
          thin &&
          String(d.sourceUrl || "").startsWith("https://") &&
          nowMs - Number(d.bodyEnrichmentAttemptMs || 0) > 7 * 24 * 60 * 60 * 1000
        );
      })
      .sort((a, b) => Number(b.data.publishedAtMs || 0) - Number(a.data.publishedAtMs || 0))
      .slice(0, 2);
    for (const doc of shortDocs) {
      if (deferOptional("maintenance enrichment", 180_000)) break;
      try {
        const meta = await fetchArticlePageMetadata(doc.data.sourceUrl, {
          title: doc.data.sourceTitle || doc.data.title || "",
          translatedTitle: doc.data.title || "",
          summary: doc.data.summary || "",
          category: doc.data.category || "ai",
          sourceName: doc.data.sourceName || "",
          sourceUrl: doc.data.sourceUrl || "",
        });
        const articleText = mergeSourceTexts(meta.articleText, doc.data.summary || "");
        if (articleText.length < 700) {
          await doc.ref.update({ bodyEnrichmentAttemptMs: nowMs });
          continue;
        }
        const item = {
          sourceName: doc.data.sourceName || "AI Pulse",
          defaultCategory: doc.data.category || "ai",
          rawTitle: doc.data.sourceTitle || doc.data.title || "",
          rawSnippet: doc.data.summary || "",
          rawContentText: "",
          articleText,
          sourceUrl: doc.data.sourceUrl,
          consensus: null,
        };
        item.factCard = buildFactCard(item);
        const out = await callGeminiBatch([item], { allowGroq: false });
        const improved = await improveArticleQuality([item], out.results, { allowGroq: false });
        const ai = improved.find((entry) => entry.index === 0);
        const newBody = sanitizeReaderAddressing(String(ai?.bodyMarkdown || "").trim()).slice(0, 12000);
        const oldWords = countWords(String(doc.data.bodyMarkdown || ""));
        const newWords = countWords(newBody.replace(/[#>*_-]/g, " "));
        const completeness = ai ? assessCompleteness(ai, item, item.factCard) : null;
        if (!ai || !completeness.publishable || newWords < Math.max(200, oldWords + 40)) {
          await doc.ref.update({
            bodyEnrichmentAttemptMs: nowMs,
            bodyNeedsRepair: true,
            completenessScore: completeness?.score ?? Number(doc.data.completenessScore || 0),
            completenessReason: (completeness?.reasons || ["enrichment_failed"]).join("; ").slice(0, 300),
            promiseAnswered: completeness?.promiseAnswered ?? doc.data.promiseAnswered ?? true,
            sourceTextLength: completeness?.sourceTextLength ?? articleText.length,
            factsCount: completeness?.factsCount ?? 0,
          });
          continue;
        }
        const terms = Array.isArray(ai.terms)
          ? ai.terms
              .filter((t) => t?.term && t?.simple)
              .slice(0, 5)
              .map((t) => ({
                term: sanitizeReaderAddressing(String(t.term).trim()).slice(0, 80),
                simple: sanitizeReaderAddressing(String(t.simple).trim()).slice(0, 400),
              }))
          : doc.data.terms || [];
        await doc.ref.update({
          title: sanitizeReaderAddressing(String(ai.title || doc.data.title || "").trim()).slice(0, 180),
          summary: sanitizeReaderAddressing(String(ai.summary || doc.data.summary || "").trim()).slice(0, 300),
          bodyMarkdown: newBody,
          terms,
          readTimeMinutes: Math.max(1, Math.min(8, Math.ceil(newWords / 180))),
          bodyVersion: 3,
          bodyWordCount: newWords,
          completenessScore: completeness.score,
          completenessReason: completeness.reasons.join("; ").slice(0, 300),
          promiseAnswered: completeness.promiseAnswered,
          sourceTextLength: completeness.sourceTextLength,
          factsCount: completeness.factsCount,
          bodyNeedsRepair: completeness.score < 75,
          bodyEnrichedAtMs: nowMs,
        });
        enriched++;
        console.log(`✓ Enriched short article ${doc.id}: ${oldWords} -> ${newWords} words.`);
      } catch (err) {
        errors.push(`enrich(${doc.id}): ${sanitizeErrorMessage(err)}`);
        console.warn(`⚠ Article enrichment failed for ${doc.id}: ${sanitizeErrorMessage(err)}`);
      }
    }

    console.log(
      `Maintenance: scanned ${docs.length}, deleted ${duplicatesDeleted} dupes, backfilled ${imagesBackfilled} images, repaired ${fieldsRepaired} docs, enriched ${enriched} short articles.`
    );
  } catch (err) {
    errors.push(`maintenance: ${sanitizeErrorMessage(err)}`);
    console.warn(`⚠ Maintenance error: ${sanitizeErrorMessage(err)}`);
  }

  return { imagesBackfilled, fieldsRepaired, duplicatesDeleted, errors };
}

/**
 * Seeds the permanent sharded Firestore image registry (`meta/imageRegistry/identities/{hash}`)
 * and runs bounded image remediation over the latest 300 articles (plus gradual continuation
 * cursor for older articles) without touching title/summary/bodyMarkdown/comments.
 */
async function runImageRegistryAndAudit(db, registry, health, { forceAudit = false } = {}) {
  // Audit only on maintenance cycles (every 6h). Returning before the root
  // read saves a Firestore read on every 5-minute cycle; the seed/audit
  // state is re-checked on the next maintenance cycle.
  if (!forceAudit) return;
  const rootRef = db.collection("meta").doc("imageRegistry");
  let rootData = {};
  try {
    const snap = await rootRef.get();
    if (snap.exists) rootData = snap.data() || {};
  } catch {
    // non-fatal
  }

  const needsSeed = !rootData.seeded;
  const seedRetryDue =
    Date.now() - Number(rootData.lastSeedAttemptMs || 0) >= 60 * 60 * 1000;
  // A 300-article audit scan every 5-minute cycle burns Firestore Spark read
  // quota (300 reads x 288 cycles/day) and can exhaust it, failing every
  // cycle. Audit at most once per maintenance interval (6h); "remaining"
  // work simply continues on the next maintenance cycle.
  const shouldAudit =
    forceAudit ||
    (needsSeed && seedRetryDue) ||
    Date.now() - Number(rootData.lastAuditAtMs || 0) >= MAINTENANCE_INTERVAL_MS;

  if (!shouldAudit) {
    return;
  }

  try {
    const snap = await db
      .collection("articles")
      .orderBy("publishedAtMs", "desc")
      .limit(IMAGE_AUDIT_SCAN_LIMIT)
      .get();
    let docs = snap.docs.map((d) => ({ id: d.id, ref: d.ref, data: d.data() || {} }));

    // Optional bounded continuation past the latest 300 articles when older cursor exists
    const cursorMs = Number(rootData.olderCursorMs || 0);
    if (cursorMs > 0) {
      try {
        const olderSnap = await db
          .collection("articles")
          .orderBy("publishedAtMs", "desc")
          .startAfter(cursorMs)
          .limit(IMAGE_AUDIT_MAX_REPLACEMENTS_PER_RUN)
          .get();
        const olderDocs = olderSnap.docs.map((d) => ({ id: d.id, ref: d.ref, data: d.data() || {} }));
        if (olderDocs.length > 0) {
          docs = [...docs, ...olderDocs];
          const nextCursor = Number(olderDocs[olderDocs.length - 1].data?.publishedAtMs || 0);
          rootData.olderCursorMs = nextCursor > 0 ? nextCursor : 0;
        } else {
          rootData.olderCursorMs = 0;
        }
      } catch {
        rootData.olderCursorMs = 0;
      }
    } else if (snap.docs.length >= IMAGE_AUDIT_SCAN_LIMIT) {
      rootData.olderCursorMs = Number(snap.docs[snap.docs.length - 1].data()?.publishedAtMs || 0);
    }

    if (needsSeed) {
      await rootRef.set({ lastSeedAttemptMs: Date.now() }, { merge: true }).catch(() => {});
      const seedRes = await registry.seedFromArticles(docs);
      console.log(`Image registry seeded: ${seedRes.seeded} new identities (${seedRes.alreadyKnown} already known).`);
    }

    const { stats } = await remediateExistingArticlesImages({
      articles: docs,
      registry,
      maxReplacements: IMAGE_AUDIT_MAX_REPLACEMENTS_PER_RUN,
      maxProbes: IMAGE_AUDIT_MAX_PROBES_PER_RUN,
      timeoutMs: IMAGE_CHECK_TIMEOUT_MS,
      extractCandidatesForArticleFn: async (data) => {
        if (!data?.sourceUrl || !String(data.sourceUrl).startsWith("https://")) return [];
        return await fetchImageCandidatesFromPage(data.sourceUrl, 6000, {
          title: data.sourceTitle || data.title || "",
          translatedTitle: data.title || "",
          summary: data.summary || "",
          category: data.category || "ai",
          sourceName: data.sourceName || "",
          sourceUrl: data.sourceUrl || "",
        });
      },
      applyPatchFn: async (item, patch) => {
        if (item?.ref && patch && Object.keys(patch).length > 0) {
          await item.ref.update(patch);
        }
      },
    });

    health.imageAuditChecked = stats.imageAuditChecked;
    health.imageAuditDuplicates = stats.imageAuditDuplicates;
    health.imageAuditReplacedSource = stats.imageAuditReplacedSource;
    health.imageAuditReplacedFallback = stats.imageAuditReplacedFallback;
    health.imageAuditReplacedIllustration = stats.imageAuditReplacedIllustration || 0;
    health.imageAuditSuspectRelevance = stats.imageAuditSuspectRelevance || 0;
    health.imageAuditMarkedNeedsRepair = stats.imageAuditMarkedNeedsRepair || 0;
    health.imageAuditRemaining = stats.imageAuditRemaining;
    health.imagesBackfilled += stats.imageAuditReplacedSource + stats.imageAuditReplacedFallback + (stats.imageAuditReplacedIllustration || 0);

    await rootRef.set(
      {
        seeded: true,
        lastAuditAtMs: Date.now(),
        lastAuditChecked: stats.imageAuditChecked,
        lastAuditDuplicates: stats.imageAuditDuplicates,
        lastAuditReplacedSource: stats.imageAuditReplacedSource,
        lastAuditReplacedFallback: stats.imageAuditReplacedFallback,
        lastAuditReplacedIllustration: stats.imageAuditReplacedIllustration || 0,
        lastAuditSuspectRelevance: stats.imageAuditSuspectRelevance || 0,
        lastAuditMarkedNeedsRepair: stats.imageAuditMarkedNeedsRepair || 0,
        lastAuditRemaining: stats.imageAuditRemaining,
        olderCursorMs: Number(rootData.olderCursorMs || 0),
        updatedAtMs: Date.now(),
      },
      { merge: true }
    );

    console.log(
      `Image audit: checked ${stats.imageAuditChecked}, dupes ${stats.imageAuditDuplicates}, ` +
        `replacedSource ${stats.imageAuditReplacedSource}, replacedFallback ${stats.imageAuditReplacedFallback}, ` +
        `replacedIllustration ${stats.imageAuditReplacedIllustration || 0}, suspectRelevance ${stats.imageAuditSuspectRelevance || 0}, ` +
        `markedNeedsRepair ${stats.imageAuditMarkedNeedsRepair || 0}, ` +
        `backfilledMeta ${stats.imageAuditBackfilledMeta}, remaining ${stats.imageAuditRemaining}.`
    );
  } catch (err) {
    console.warn(`⚠ Image registry/audit warning: ${sanitizeErrorMessage(err)}`);
  }
}
function getIsraelDateParts(date = new Date()) {
  const fmt = new Intl.DateTimeFormat("en-GB", {
    timeZone: "Asia/Jerusalem",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    weekday: "short",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  });
  const parts = Object.fromEntries(fmt.formatToParts(date).map((p) => [p.type, p.value]));
  const rawHour = Number(parts.hour) % 24;
  const hh = String(rawHour).padStart(2, "0");
  return {
    dateKey: `${parts.year}-${parts.month}-${parts.day}`,
    weekday: parts.weekday, // Mon, Tue, Wed, Thu, Fri, Sat, Sun
    hour: rawHour,
    minute: Number(parts.minute),
    timeLabel: `${hh}:${parts.minute}`,
    dateLabel: `${parts.day}/${parts.month}/${parts.year}`,
  };
}

function isQuietOrShabbatIsrael(now = new Date()) {
  const { weekday, hour, minute } = getIsraelDateParts(now);
  const mins = hour * 60 + minute;
  // Shabbat quiet window ONLY: Friday 16:00 -> Saturday 20:30 (Israel time). No night quiet hours.
  if (weekday === "Fri" && mins >= 16 * 60) return "shabbat";
  if (weekday === "Sat" && mins < 20 * 60 + 30) return "shabbat";
  return null;
}

function extractJsonArray(text) {
  const trimmed = text
    .replace(/^```json\s*/i, "")
    .replace(/^```\s*/i, "")
    .replace(/```\s*$/i, "")
    .trim();
  const start = trimmed.indexOf("[");
  const end = trimmed.lastIndexOf("]");
  if (start === -1 || end === -1 || end <= start) {
    throw new Error("Gemini response did not contain a JSON array");
  }
  return parseJsonWithControlCharFallback(trimmed.slice(start, end + 1));
}

function classifyArticleFlagsHeuristic({ title = "", summary = "", category = "ai" }) {
  const hay = `${title} ${summary}`.toLowerCase();
  const isNewModel =
    category === "models" ||
    /\b(gpt-?[0-9]|claude\s?[0-9]|gemini\s?[0-9]|llama\s?[0-9]|mistral|deepseek|qwen|sora|veo|grok-?[0-9]|o[134]-?mini|new model|model release|מודל חדש|גרסה חדשה)\b/i.test(
      hay
    );
  const isNewTool =
    category === "tools" ||
    /\b(launch|released tool|sdk|cli|ide|copilot|agentic|workflow|plugin|api release|כלי חדש|אפליקציה חדשה|פלטפורמה חדשה|סוכן)\b/i.test(
      hay
    );
  const isResearch =
    /\b(arxiv|paper|research|benchmark|study|university|deepmind|מחקר|מאמר|מעבדה|פריצת דרך מדעית|בנצ׳מרק)\b/i.test(
      hay
    );
  const isBeautiful =
    category === "wonder" ||
    /\b(space|nasa|telescope|biology|protein|medicine|climate|robot|דברים יפים|חלל|רפואה|מדע)\b/i.test(
      hay
    );
  return { isNewModel, isNewTool, isResearch, isBeautiful };
}

function whenPushPrefix(article, topic) {
  if (topic === "wonder") return "דברים יפים: ";
  if (article.isNewModel) return "מודל חדש: ";
  if (article.isNewTool) return "כלי חדש: ";
  if ((article.importance || 0) >= 8 || article.isResearch) return "חידוש חשוב: ";
  return "";
}

function buildTopicSearchQuery(rawTitle) {
  const stop = new Set([
    "with", "from", "that", "this", "into", "over", "after", "about", "using", "their", "your",
    "have", "will", "just", "more", "than", "what", "when", "where", "how", "why", "news", "blog",
    "announces", "announcing", "introduces", "introducing", "launches", "releases", "released",
  ]);
  const words = normalizeTitle(rawTitle)
    .split(" ")
    .filter((w) => w.length >= 3 && !stop.has(w))
    .slice(0, 4);
  return words.join(" ").trim();
}

function normalizeSourceKey(nameOrDomain) {
  return String(nameOrDomain || "")
    .toLowerCase()
    .replace(/^www\./, "")
    .replace(/[^a-z0-9\u0590-\u05ff]+/g, "")
    .trim();
}

async function fetchJsonWithTimeout(url, timeoutMs = 3500) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const res = await fetch(url, {
      method: "GET",
      signal: controller.signal,
      headers: {
        "User-Agent": "AI-Pulse-News-Consensus/1.0 (+https://github.com/actions)",
        Accept: "application/json",
      },
    });
    if (!res.ok) return null;
    return await res.json();
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Collects corroborating public discussion/coverage snippets across independent
 * free sources (other RSS outlets in this run + Hacker News Algolia + Reddit public search).
 * Opinions are ONLY produced when >= 3 distinct independent sources exist.
 */
async function collectIndependentConsensusOpinions(item, allPool) {
  const sourcesMap = new Map();
  const snippets = [];

  const addSource = (label, snippet) => {
    const key = normalizeSourceKey(label);
    if (!key || sourcesMap.has(key)) return;
    sourcesMap.set(key, label);
    if (snippet) snippets.push(`${label}: ${snippet.slice(0, 220)}`);
  };

  // Own primary outlet counts as 1 independent source
  addSource(item.sourceName, `${item.rawTitle}. ${item.rawSnippet.slice(0, 140)}`);

  // 1) Other independent RSS outlets in the fetched pool covering the same story
  for (const peer of allPool) {
    if (peer.id === item.id) continue;
    if (normalizeSourceKey(peer.sourceName) === normalizeSourceKey(item.sourceName)) continue;
    const sim = titleSimilarity(item.rawTitle, peer.rawTitle);
    if (sim >= 0.36) {
      addSource(peer.sourceName, `${peer.rawTitle}. ${peer.rawSnippet.slice(0, 120)}`);
    }
    if (sourcesMap.size >= 5) break;
  }

  // 2) Free public Hacker News Algolia & Reddit searches (only when English/tech query meaningful)
  const query = buildTopicSearchQuery(item.rawTitle);
  if (query.length >= 5) {
    const hnUrl = `https://hn.algolia.com/api/v1/search?query=${encodeURIComponent(query)}&tags=story&hitsPerPage=4`;
    const redditUrl = `https://www.reddit.com/search.json?q=${encodeURIComponent(query)}&sort=top&t=week&limit=4`;

    const [hnData, redditData] = await Promise.all([
      fetchJsonWithTimeout(hnUrl, 3500),
      fetchJsonWithTimeout(redditUrl, 3500),
    ]);

    const hnHits = Array.isArray(hnData?.hits) ? hnData.hits : [];
    const strongHn = hnHits.find((h) => Number(h?.num_comments || 0) >= 3 || Number(h?.points || 0) >= 10);
    if (strongHn) {
      addSource(
        "Hacker News",
        `${strongHn.title || query} (${strongHn.points || 0} points, ${strongHn.num_comments || 0} comments)`
      );
    }

    const redditChildren = Array.isArray(redditData?.data?.children) ? redditData.data.children : [];
    const strongReddit = redditChildren
      .map((c) => c?.data)
      .find((d) => d && (Number(d.num_comments || 0) >= 4 || Number(d.score || 0) >= 10));
    if (strongReddit) {
      const sub = strongReddit.subreddit_name_prefixed || "Reddit";
      addSource(
        `Reddit (${sub})`,
        `${strongReddit.title || query} (${strongReddit.score || 0} upvotes, ${strongReddit.num_comments || 0} comments)`
      );
    }
  }

  const independentSources = [...sourcesMap.values()];
  return {
    hasBroadConsensus: independentSources.length >= 3,
    independentSources: independentSources.slice(0, 6),
    snippets: independentSources.length >= 3 ? snippets.slice(0, 5) : [],
    relatedSnippets: snippets.slice(0, 4),
  };
}

function targetWordsForItem(item) {
  const material = item.factCard?.sourceTextLength ||
    mergeSourceTexts(item.articleText, item.rawContentText).length;
  if (material >= 6000) return "650-1000 מילים (כתבה חשובה: עד 1100)";
  if (material >= 3000) return "500-800 מילים";
  if (material >= 1400) return "400-650 מילים";
  return "250-450 מילים בלבד, ורק עובדות שיש בחומר; אם אין חומר, מבזק קצר ומדויק עדיף על מילוי מומצא";
}

function buildEditorialPrompt(items, { sourceChars = 12000 } = {}) {
  const inputPayload = items.map((item, idx) => ({
    index: idx,
    sourceName: item.sourceName,
    defaultCategory: item.defaultCategory,
    title: item.rawTitle,
    snippet: String(item.rawSnippet || "").slice(0, 900),
    // Full publisher text extracted from the article page / RSS body. This is
    // the material for a rich article; the snippet alone was the old bottleneck.
    sourceText: mergeSourceTexts(item.articleText, item.rawContentText).slice(0, sourceChars),
    factCard: item.factCard || buildFactCard(item),
    targetLength: targetWordsForItem(item),
    url: item.sourceUrl,
    consensusSourceCount: item.consensus?.independentSources?.length || 1,
    consensusSources: item.consensus?.hasBroadConsensus ? item.consensus.independentSources : [],
    consensusSnippets: item.consensus?.hasBroadConsensus ? item.consensus.snippets : [],
    relatedSnippets: item.consensus?.relatedSnippets || [],
  }));

  return `אתה כתב חדשות טכנולוגיה ותיק בעיתון ישראלי. אתה כותב כתבות חדשות בעברית לקהל רחב, גם לקוראים שמתחילים בתחום. הכתבה חייבת להיקרא כמו כתבה של כתב אנושי, לא כמו סיכום של מודל שפה.
קבל רשימת כתבות אמיתיות עם טקסט המקור (sourceText). עבור כל כתבה החזר אובייקט במערך JSON תקין בלבד, בלי טקסט מסביב.

עובדות וייחוס:
1. אל תמציא עובדות, מספרים, תאריכים, ציטוטים או שמות. כל פרט חייב לבוא מהכותרת, מהתקציר, מ-sourceText או מ-relatedSnippets.
2. יחס מידע למקורו בתוך הכתבה: "לפי החברה", "החוקרים כתבו", "כך עולה מההכרזה", "לפי הדיווח". הפרד עובדה מפרשנות: פרשנות תיכתב כהערכה ("המשמעות היא...", "זה עשוי..."), לא כעובדה.
3. אם פרט חשוב חסר בחומר, כתוב במפורש שהוא עדיין לא ידוע או לא פורסם. אל תמלא חללים בניחושים.
4. אל תפנה לקורא בשם פרטי, אל תסביר שהטקסט נוצר או סוכם, ואל תטען שהיית במקום.
4א. כרטיס העובדות (factCard) הוא חוזה הכתבה: אם factCard.promise=true ויש explicitAnswer, הפתיחה חייבת לומר מיד מה התשובה עצמה — שם המכשיר/הטכנולוגיה/ההחלטה, מי שאל או הכריז, איזה AI/גוף ענה, הנימוקים והציטוט המרכזי אם יש. אסור לכתוב "תשובה מעניינת/מפתיעה" בלי לומר מה היא. אם factCard.promise=true אבל explicitAnswer ריק, התשובה לא במקור: כתוב כותרת צנועה למה שידוע וציין במפורש שהתשובה המלאה לא פורסמה/לא ידועה; אל תבטיח תשובה ואל תמציא אותה.
4ב. שמר בכתבה את המספרים, התאריכים, המחירים, השמות והציטוטים שב-factCard וב-sourceText. תרגום שמשמיט את הפרט המרכזי הוא כתבה דלה, גם אם היא ארוכה.

כותרת ותקציר:
5. title: כותרת חדשות מדויקת וחדה כמו באתר חדשות ישראלי, עד כ-90 תווים. בלי קליקבייט ריק ("לא תאמינו", "זה משנה הכול") ובלי הבטחה שהכתבה לא מקיימת.
6. summary: שני משפטים שמושכים לקרוא ונותנים את העיקר, עד 260 תווים. לא לחזור על הכותרת במילים אחרות, והגוף לא יפתח באותו ניסוח של התקציר.

גוף הכתבה (bodyMarkdown):
7. אורך לפי targetLength של כל כתבה. כתבה רגילה עם חומר: בערך 450-800 מילים. כתבה חשובה: 700-1100. מבזק קצר רק כשבאמת אין חומר.
8. פתיחה (ליד) של 2-3 משפטים בלי כותרת משנה: מה החידוש, מי הכריז או מה קרה, ומה הפרט הכי מעניין. הפתיחה שונה בכל כתבה לפי הסיפור; אל תתחיל שתי כתבות באותה תבנית.
9. אחרי הפתיחה, 3-5 כותרות משנה קצרות (###) ספציפיות לסיפור: כל כותרת משנה מכילה שם, מספר או עובדה מהכתבה עצמה (למשל "79 דולר לעט, בלי מקלדת" ולא "הפרטים"). אסורות כותרות תבנית: "הפרטים", "הפרטים החשובים", "מה הלאה", "למה זה חשוב", "מה עדיין לא ידוע", "איך זה עובד", "למי זה משנה".
10. בתוך הסעיפים: פרטים ומספרים מהמקור, רקע קצר שמסביר מאיפה זה בא, דוגמה מעשית אחת כשאפשר מהחומר, מגבלות ומה שעדיין לא ידוע, ומה צפוי בהמשך אם המקור אומר.
11. פסקאות קצרות וקריאות (2-4 משפטים), משפטים מגוונים באורך, פעלים חזקים ומדויקים. רשימת תבליטים רק כשיש באמת רשימה (מחירים, תכונות, תאריכים), לא כתחליף לכתיבה.
12. מונח טכני שמופיע בפעם הראשונה מוסבר במשפט קצר בתוך הכתבה, בלי לעצור את הזרימה.

סגנון כתב חדשות, לא AI:
13. אסורות קלישאות ותבניות של מודל שפה: "בעולם המתפתח", "בעידן הדיגיטלי", "חשוב לציין", "לסיכום", "בנוסף לכך" בתחילת כל פסקה, "יתרה מכך", "אין ספק ש", "בסופו של דבר", "ממשיכות לייצר כותרות", "מעלה מחדש את השאלות", "לשנות את פני הדברים", "פותח את הפתח", "מהלך חדש ובלתי צפוי", "שאלות נוקבות", "ההתרגשות סביב", "צעד נוסף לעולם", "רק הזמן יגיד", "נותר לראות", "מהפכני" או "פורץ דרך" בלי הוכחה מהמקור, ומבנה זהה בכל כתבה.
13א. כותרת בנויה כרשת חדשות: מי עשה מה, עם הפרט המספרי אם יש. בלי כותרת שאלה אלא אם הכתבה עונה עליה מיד, ובלי סופרלטיבים ("מרשים", "מדהים", "חריג") במקום עובדה. הפתיחה מתחילה בעובדה החשובה ביותר, לא ברקע כללי ולא בחזרה על התקציר.
14. עברית עיתונאית טבעית: מילים פשוטות, בלי תרגום מילולי מאנגלית, בלי סופרלטיבים ריקים. שם של מוצר/מודל/חברה נשאר באנגלית כפי שהוא.
15. אל תסיים בפסקת סיכום גנרית. הסיום הוא הפרט האחרון החשוב: מגבלה, שאלה פתוחה, או הצעד הבא.

סיווג:
16. category אחת מתוך: "ai", "models", "tools", "hardware", "security", "wonder", "quotes". "wonder" לסיפורי מדע, חלל, רובוטיקה ודברים יפים מעוררי השראה. "quotes" רק כשהכתבה עצמה היא ציטוט מרכזי של אדם מזוהה ויש quoteText ו-quoteSpeaker מאומתים לפי סעיף 22; אחרת קטגוריה רגילה.
22. ציטוט: quoteText הוא הציטוט המדויק מילה במילה מתוך sourceText (בשפת המקור, בלי תרגום ובלי שינוי), ו-quoteSpeaker הוא שם הדובר המדויק כפי שמופיע ב-sourceText. אם אין ציטוט מדויק עם דובר מזוהה במקור — quoteText="" ו-quoteSpeaker="" ואסור להמציא ציטוט או דובר. השרת מאמת את שניהם מול טקסט המקור ודוחה ציטוט שלא מופיע בו.
17. importance: 1-10. 8-10 רק לחדשות גדולות באמת (מודל משמעותי, כלי מרכזי, פריצת דרך מוכחת).
18. isNewModel / isNewTool / isResearch / isBeautiful: בוליאני מדויק לפי הכתבה בלבד.
19. terms: 2-4 מושגים טכניים מהכתבה עם הסבר פשוט מאפס בעברית: {"term": "...", "simple": "..."}.
20. readTimeMinutes: לפי אורך הגוף שכתבת, 2-6.
21. "מה אומרים על זה": רק אם consensusSourceCount >= 3 ו-consensusSnippets לא ריק, סכם עד 240 תווים ב-opinionSummary את התגובה הכללית מהמקורות בלבד, קבע opinionSentiment ("positive"|"negative"|"mixed") ורשום opinionSources. אחרת opinionSummary="", opinionSentiment="", opinionSources=[]. relatedSnippets הם הקשר בלבד, לא בסיס לדעה.

סכמת הפלט לכל איבר במערך:
{
  "index": number,
  "title": string,
  "summary": string,
  "bodyMarkdown": string,
  "category": "ai" | "models" | "tools" | "hardware" | "security" | "wonder" | "quotes",
  "quoteText": string,
  "quoteSpeaker": string,
  "importance": number,
  "readTimeMinutes": number,
  "isNewModel": boolean,
  "isNewTool": boolean,
  "isResearch": boolean,
  "isBeautiful": boolean,
  "opinionSummary": string,
  "opinionSentiment": "positive" | "negative" | "mixed" | "",
  "opinionSources": [string],
  "terms": [{"term": string, "simple": string}]
}

להלן הכתבות:
${JSON.stringify(inputPayload, null, 2)}`;
}

function buildRewritePrompt(entries, { sourceChars = 12000, draftChars = 6000 } = {}) {
  const payload = entries.map((entry, idx) => ({
    index: idx,
    sourceName: entry.item.sourceName,
    title: entry.item.rawTitle,
    snippet: String(entry.item.rawSnippet || "").slice(0, 900),
    sourceText: mergeSourceTexts(entry.item.articleText, entry.item.rawContentText).slice(0, sourceChars),
    factCard: entry.item.factCard || buildFactCard(entry.item),
    targetLength: targetWordsForItem(entry.item),
    url: entry.item.sourceUrl,
    currentDraft: {
      title: entry.ai.title || "",
      summary: entry.ai.summary || "",
      bodyMarkdown: String(entry.ai.bodyMarkdown || "").slice(0, draftChars),
    },
    problems: (entry.quality.reasons || []).join("; ") ||
      "הטיוטה קצרה/גנרית או חסרת מבנה של כתבת חדשות",
  }));
  return `אתה כתב חדשות טכנולוגיה ותיק. הטיוטות הבאות נדחו בעריכה כי הן קצרות או נשמעות כמו טקסט של מודל שפה. כתוב כל אחת מחדש ככתבת חדשות עברית מלאה, רק מהעובדות ב-sourceText ובתקציר, בלי להמציא מספרים או ציטוטים.
אורך לפי targetLength. תקן במפורש כל בעיה ב-problems. אם factCard.promise=true ויש explicitAnswer, הפתיחה חייבת לומר מה התשובה עצמה, מי שאל/הכריז, איזה AI ענה, הנימוקים והציטוט; אסור "תשובה מעניינת" בלי התשובה. אם explicitAnswer ריק, כותרת צנועה וציון מפורש שהתשובה לא פורסמה. שמר מספרים/תאריכים/מחירים/שמות/ציטוטים מה-factCard. פתיחה חדה בלי כותרת משנה, אחריה 3-5 כותרות משנה (###) לפי הסיפור: מה הוכרז, הפרטים, למה זה חשוב, למי זה משנה, מה עדיין לא ידוע, מה הלאה.
יחס למקור ("לפי החברה", "החוקרים כתבו"), הפרד עובדה מפרשנות, פסקאות קצרות, פעלים חזקים.
אסור: "בעולם המתפתח", "חשוב לציין", "לסיכום", "בנוסף לכך", "ממשיכות לייצר כותרות", "מעלה מחדש את השאלות", "לשנות את פני הדברים", "פותח את הפתח", "רק הזמן יגיד", "נותר לראות", "מהפכני/פורץ דרך" בלי הוכחה, פנייה לקורא בשם, הסבר שהטקסט נוצר או סוכם, סיום גנרי, פתיחה שחוזרת על התקציר, וכותרות משנה מתבנית ("הפרטים", "מה הלאה", "למה זה חשוב") — כל כותרת משנה ספציפית לסיפור עם שם או מספר.
החזר מערך JSON בלבד באותה סכמה: index, title, summary (עד 260 תווים), bodyMarkdown, category, quoteText, quoteSpeaker, importance, readTimeMinutes, isNewModel, isNewTool, isResearch, isBeautiful, opinionSummary, opinionSentiment, opinionSources, terms. שמור category/importance/דגלים מהטיוטה אם הם נכונים, ו-opinion ריק אם לא היה קונצנזוס. quoteText/quoteSpeaker רק ציטוט מדויק ודובר מזוהה מתוך sourceText, אחרת ריק — אסור להמציא.

הטיוטות והחומר:
${JSON.stringify(payload, null, 2)}`;
}

async function callGroqBatch(items, prompt) {
  if (!GROQ_API_KEY) {
    throw new Error("GROQ_API_KEY is not configured.");
  }
  if (groqExhausted()) {
    throw new Error("Groq daily quota exhausted (circuit breaker); skipping until Pacific reset.");
  }
  if (aiState.groqCallsToday >= AI_DAILY_GROQ_BUDGET) {
    throw new Error(`Groq daily budget spent (${aiState.groqCallsToday}/${AI_DAILY_GROQ_BUDGET}); skipping.`);
  }
  const groqPrompt = `${prompt}\n\nחשוב לפורמט JSON: החזר אובייקט JSON יחיד בלבד בצורה {"articles": [ ... ]} שבו המערך articles מכיל את כל הכתבות לפי הסכמה שלמעלה.`;
  // ONE attempt only. A 429 here is quota, not a transient error: retrying
  // burns the tiny free tokens/day budget and delays the cycle. The prompt
  // passed in is already trimmed for Groq's per-minute token limit, and
  // max_tokens is capped so input+output stays under it.
  const groqTimeoutMs = activeCycleBudget
    ? activeCycleBudget.callTimeoutMs(GROQ_TIMEOUT_MS, 45_000)
    : GROQ_TIMEOUT_MS;
  if (!groqTimeoutMs) {
    throw new Error("Cycle budget: no safe room for Groq call; deferring to next cycle.");
  }
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), groqTimeoutMs);
  aiState.groqCallsToday++;
  aiState.groqCallsThisCycle++;
  aiState.dirty = true;
  try {
    const res = await fetch("https://api.groq.com/openai/v1/chat/completions", {
      method: "POST",
      signal: controller.signal,
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${GROQ_API_KEY}`,
      },
      body: JSON.stringify({
        model: GROQ_MODEL,
        ...(GROQ_MODEL.startsWith("openai/gpt-oss") ? { reasoning_effort: "low" } : {}),
        temperature: 0.35,
        max_tokens: 3500,
        response_format: { type: "json_object" },
        messages: [
          {
            role: "system",
            content:
              "You are a careful Hebrew tech news editor. Return valid JSON only matching {\"articles\": [...]}. Do not invent facts.",
          },
          { role: "user", content: groqPrompt },
        ],
      }),
    });
    if (res.status === 429) {
      const errText = await res.text().catch(() => "");
      const kind = classify429(errText);
      if (kind === "daily" || kind === "unknown") {
        // Groq free tokens/day is the binding limit for our prompt size;
        // treat an unclassified 429 as daily exhaustion rather than
        // hammering it every 5 minutes.
        aiState.groqExhaustedUntilMs = nextPacificMidnightMs();
        aiState.lastQuotaReason = `groq_429_${kind}`;
        aiState.dirty = true;
      } else {
        aiState.cooldownUntilByProvider.groq =
          Date.now() + Math.max(60_000, parseRetryDelayMs(errText, res.headers));
      }
      throw new Error(`Groq HTTP 429 (${kind} quota/rate limit)`);
    }
    if (!res.ok) {
      const errText = await res.text();
      throw new Error(`HTTP ${res.status}: ${sanitizeErrorMessage(errText)}`);
    }
    const data = await res.json();
    const rawText = data?.choices?.[0]?.message?.content || "";
    if (!rawText) throw new Error("Empty Groq response");
    const trimmed = rawText
      .replace(/^```json\s*/i, "")
      .replace(/^```\s*/i, "")
      .replace(/```\s*$/i, "")
      .trim();
    const parsedObj = parseJsonWithControlCharFallback(trimmed);
    const articlesArray = Array.isArray(parsedObj)
      ? parsedObj
      : Array.isArray(parsedObj?.articles)
        ? parsedObj.articles
        : null;
    if (!Array.isArray(articlesArray)) {
      throw new Error("Groq JSON output did not contain an articles array");
    }
    return { results: articlesArray, modelUsed: GROQ_MODEL, providerUsed: "groq" };
  } finally {
    clearTimeout(timer);
  }
}

async function callAiBatchOnce(items, prompt, groqPrompt = null, { allowGroq = true } = {}) {
  let lastGeminiError = null;

  for (const model of GEMINI_MODELS) {
    if (geminiModelExhausted(model)) {
      console.warn(`Gemini ${model} daily quota exhausted (circuit breaker); skipping until Pacific reset.`);
      continue;
    }
    if (Number(aiState.cooldownUntilByProvider[model] || 0) > Date.now()) {
      console.warn(`Gemini ${model} in minute-rate cooldown; skipping this cycle.`);
      continue;
    }
    // At most 2 attempts, and the second only after a transient 503.
    // A 429 is quota: never retry it in a loop (the old 3-attempts-per-model
    // loop could burn 6 Gemini + 2 Groq requests per chunk, and failed
    // requests still count against the daily quota).
    for (let attempt = 1; attempt <= 2; attempt++) {
      try {
        const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent?key=${encodeURIComponent(GEMINI_API_KEY)}`;
        const geminiTimeoutMs = activeCycleBudget
          ? activeCycleBudget.callTimeoutMs(GEMINI_TIMEOUT_MS, 45_000)
          : GEMINI_TIMEOUT_MS;
        if (!geminiTimeoutMs) {
          lastGeminiError = new Error(
            "Cycle budget: no safe room for another Gemini attempt; deferring to next cycle.",
          );
          break;
        }
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), geminiTimeoutMs);
        let res;
        aiState.geminiCallsToday++;
        aiState.geminiCallsThisCycle++;
        aiState.dirty = true;
        try {
          res = await fetch(endpoint, {
            method: "POST",
            signal: controller.signal,
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({
              contents: [{ role: "user", parts: [{ text: prompt }] }],
              generationConfig: {
                temperature: 0.35,
                maxOutputTokens: 8192,
                responseMimeType: "application/json",
              },
            }),
          });
        } finally {
          clearTimeout(timer);
        }

        if (res.status === 429) {
          const errText = await res.text().catch(() => "");
          const kind = classify429(errText);
          if (kind === "daily" || kind === "unknown") {
            aiState.geminiExhaustedUntilByModel[model] = nextPacificMidnightMs();
            aiState.lastQuotaReason = `gemini_429_${kind}:${model}`;
            aiState.dirty = true;
            console.warn(`Gemini ${model} returned 429 (${kind} quota); circuit breaker on until Pacific reset.`);
          } else {
            aiState.cooldownUntilByProvider[model] =
              Date.now() + Math.max(60_000, parseRetryDelayMs(errText, res.headers));
            console.warn(`Gemini ${model} returned 429 (minute rate); cooling down, no retry this cycle.`);
          }
          lastGeminiError = new Error(`Gemini ${model} HTTP 429 (${kind} quota/rate limit)`);
          break;
        }
        if (res.status === 503 && attempt === 1 && !deferOptional("Gemini 503 retry", 105_000)) {
          console.warn(`Gemini ${model} returned 503, one retry in 4s...`);
          await new Promise((r) => setTimeout(r, 4000));
          continue;
        }
        if (res.status === 404) {
          console.warn(`Gemini model ${model} not available (404), trying fallback model...`);
          break;
        }
        if (!res.ok) {
          const errText = await res.text();
          throw new Error(`HTTP ${res.status}: ${sanitizeErrorMessage(errText)}`);
        }

        const data = await res.json();
        const text =
          data?.candidates?.[0]?.content?.parts?.map((p) => p.text || "").join("") || "";
        if (!text) throw new Error("Empty Gemini response");
        const parsed = extractJsonArray(text);
        if (!Array.isArray(parsed)) throw new Error("Gemini JSON output was not an array");
        return { results: parsed, modelUsed: model, providerUsed: "gemini" };
      } catch (err) {
        lastGeminiError = err;
        console.warn(`Attempt ${attempt} on ${model} failed: ${sanitizeErrorMessage(err)}`);
        break;
      }
    }
  }

  // Groq is the EMERGENCY lane for Gemini daily-quota exhaustion only.
  // Falling back on a transient 503/minute-429/model-404 burned the tiny
  // Groq tokens/day budget in a few cycles (3 chunks + rewrites per cycle),
  // leaving nothing for the evening; the next 5-minute cycle retries Gemini
  // instead and articles stay fresh for 48h. Uses the trimmed prompt.
  if (allowGroq && GROQ_API_KEY && allGeminiExhausted()) {
    console.warn("All Gemini models unavailable; falling back to Groq backup API...");
    return await callGroqBatch(items, groqPrompt || prompt);
  }

  throw lastGeminiError || new Error("All Gemini models failed for batch processing.");
}

/**
 * Long-form articles do not fit 8-at-a-time: split into chunks of 2 (max 2 in
 * flight) so 450-1100-word bodies are not truncated, then remap indexes.
 */
async function callGeminiBatch(items, { allowGroq = true } = {}) {
  const chunks = [];
  for (let i = 0; i < items.length; i += 2) {
    chunks.push({ offset: i, items: items.slice(i, i + 2) });
  }
  const results = [];
  const chunkErrors = [];
  let modelUsed = "";
  let providerUsed = "gemini";
  let cursor = 0;
  async function worker() {
    while (cursor < chunks.length) {
      if (results.length > 0 && deferOptional("next AI chunk", 105_000)) {
        // Articles in unstarted chunks are not marked seen; the next
        // cycle retries them. No AI quota was spent on them.
        cursor = chunks.length;
        break;
      }
      const chunk = chunks[cursor++];
      try {
        const out = await callAiBatchOnce(
          chunk.items,
          buildEditorialPrompt(chunk.items),
          buildEditorialPrompt(chunk.items, { sourceChars: 3500 }),
          { allowGroq },
        );
        modelUsed = out.modelUsed || modelUsed;
        providerUsed = out.providerUsed || providerUsed;
        for (const entry of out.results || []) {
          // Reject out-of-range/duplicate indexes: a bad index used to
          // silently overwrite another article in the byIndex map.
          if (
            Number.isInteger(entry?.index) &&
            entry.index >= 0 &&
            entry.index < chunk.items.length &&
            !results.some((r) => r.index === entry.index + chunk.offset)
          ) {
            results.push({ ...entry, index: entry.index + chunk.offset });
          }
        }
      } catch (err) {
        // One failed chunk must not discard the chunks that already
        // succeeded (Promise.all rejection lost the whole cycle's articles
        // after their AI quota was spent, and the sibling worker kept
        // calling AI in the background after main() had returned).
        chunkErrors.push(err);
        console.warn(`AI chunk at offset ${chunk.offset} failed, keeping other chunks: ${sanitizeErrorMessage(err)}`);
      }
    }
  }
  const workerErrors = await settleWorkers([worker(), worker()]);
  for (const err of workerErrors) {
    chunkErrors.push(err);
    console.warn(`AI worker failed, keeping completed chunks: ${sanitizeErrorMessage(err)}`);
  }
  if (results.length === 0 && chunkErrors.length > 0) throw chunkErrors[0];
  return { results, modelUsed, providerUsed };
}

/** One rewrite pass for drafts that fail completeness (promise unanswered,
 * missing facts, too short for their material, generic, invented numbers).
 * Chunked by 2: a single 8192-token response cannot hold many long Hebrew
 * articles, which itself truncated rewrites into thin teasers. */
async function improveArticleQuality(items, aiResults, { allowGroq = true } = {}) {
  const byIndex = new Map();
  for (const entry of aiResults || []) {
    if (typeof entry?.index === "number") byIndex.set(entry.index, entry);
  }
  const weak = [];
  items.forEach((item, idx) => {
    const ai = byIndex.get(idx);
    if (!ai) return;
    if (!item.factCard) item.factCard = buildFactCard(item);
    const quality = assessArticleQuality(ai, item);
    // Quota: rewrite ONLY drafts that cannot publish at all. A publishable
    // draft scoring 55-74 used to burn a second full AI call per chunk;
    // that rewrite traffic was a large share of the daily quota burn.
    if (!quality.publishable) weak.push({ item, ai, quality, originalIndex: idx });
  });
  if (weak.length === 0) return aiResults;
  console.log(`Completeness gate: rewriting ${weak.length} thin/incomplete draft(s) once with fact cards.`);
  const rewriteChunks = Math.min(
    Math.ceil(weak.length / 2),
    REWRITE_MAX_CHUNKS_PER_CYCLE,
  );
  for (let c = 0; c < rewriteChunks; c++) {
    if (deferOptional("completeness rewrite", 90_000)) break;
    const chunk = weak.slice(c * 2, c * 2 + 2);
    try {
      const rewritten = await callAiBatchOnce(
        chunk.map((w) => w.item),
        buildRewritePrompt(chunk),
        buildRewritePrompt(chunk, { sourceChars: 3500, draftChars: 2500 }),
        { allowGroq },
      );
      for (const entry of rewritten.results || []) {
        if (typeof entry?.index !== "number") continue;
        const target = chunk[entry.index];
        if (!target) continue;
        const before = target.quality;
        const after = assessArticleQuality(entry, target.item);
        const better =
          (after.publishable && !before.publishable) ||
          after.score > before.score + 5 ||
          (after.promiseAnswered && !before.promiseAnswered);
        if (better) {
          byIndex.set(target.originalIndex, { ...entry, index: target.originalIndex });
          console.log(
            `✓ Rewrite accepted: completeness ${before.score} -> ${after.score}, ` +
            `promiseAnswered ${before.promiseAnswered} -> ${after.promiseAnswered}, ${before.words} -> ${after.words} words.`,
          );
        } else {
          console.log(
            `↷ Rewrite not better (completeness ${before.score} -> ${after.score}); keeping draft for final gate.`,
          );
        }
      }
    } catch (err) {
      console.warn(`Completeness rewrite failed, keeping original drafts for final gate: ${sanitizeErrorMessage(err)}`);
    }
  }
  return [...byIndex.values()];
}

// ---------------------------------------------------------------------------
// Main Pipeline
// ---------------------------------------------------------------------------
async function main() {
  console.log(`Starting AI Pulse RSS run (DB: ${DATABASE_ID})`);
  const runStartMs = Date.now();
  activeCycleBudget = createCycleBudget({
    startMs: runStartMs,
    budgetMs: CYCLE_BUDGET_MS,
    deadlineMs: numEnv("NEWS_CYCLE_DEADLINE_MS", 0, { min: 0 }),
  });
  console.log(
    `Cycle budget: soft deadline in ${Math.round(activeCycleBudget.budgetMs / 1000)}s ` +
      `(optional work defers instead of overrunning the job).`,
  );
  const { dateKey: runDateKey, dateLabel: runDateLabel, timeLabel: runTimeLabel } =
    getIsraelDateParts(new Date(runStartMs));
  const healthRef = db.collection("meta").doc("health");
  const statsRef = db.collection("meta").doc(`notif_stats_${runDateKey}`);
  await loadAiQuotaState(db);
  if (firestoreQuotaExhausted) {
    // Daily free read units gone until Pacific midnight (10:00 Israel).
    // Stop here: every extra read/write attempt only fails again.
    console.warn("saved=0 reason=firestore_read_quota_exhausted; skipping cycle until Pacific reset, no further Firestore calls.");
    return;
  }

  let prevMaintenanceAtMs = 0;
  let prevHealthReadOk = false;
  let prevConsecutiveSavedZero = 0;
  let prevTrendsSignature = "";
  try {
    const prevHealthSnap = await healthRef.get();
    prevHealthReadOk = true;
    if (prevHealthSnap.exists) {
      prevMaintenanceAtMs = Number(prevHealthSnap.data()?.lastMaintenanceAtMs || 0);
      prevConsecutiveSavedZero = Number(
        prevHealthSnap.data()?.consecutiveSavedZeroCycles || 0,
      );
      prevTrendsSignature = String(prevHealthSnap.data()?.trendsSignature || "");
    }
  } catch (err) {
    if (isFirestoreQuotaError(err)) firestoreQuotaExhausted = true;
    console.warn(`⚠ Could not read meta/health: ${sanitizeErrorMessage(err)}`);
  }

  const health = {
    status: "ok",
    lastRunAtMs: runStartMs,
    lastRunDateLabel: runDateLabel,
    lastRunTimeLabel: runTimeLabel,
    totalFeeds: FEEDS.length,
    healthyFeeds: 0,
    failedFeeds: 0,
    failedFeedNames: [],
    articlesSaved: 0,
    imagesBackfilled: 0,
    imageAuditChecked: 0,
    imageAuditDuplicates: 0,
    imageAuditReplacedSource: 0,
    imageAuditReplacedFallback: 0,
    imageAuditReplacedIllustration: 0,
    imageAuditSuspectRelevance: 0,
    imageAuditMarkedNeedsRepair: 0,
    imageAuditRemaining: 0,
    fieldsRepaired: 0,
    duplicatesPrevented: 0,
    additionalSourcesAttached: 0,
    additionalSourcesMergedDb: 0,
    imagesSourceThisCycle: 0,
    imagesPlaceholderThisCycle: 0,
    googleNewsResolved: 0,
    googleNewsUnresolved: 0,
    googleNewsUnresolvedReason: "",
    trendsSignature: prevTrendsSignature,
    topTrends: [],
    duplicatesDeleted: 0,
    geminiModelUsed: "",
    aiProviderUsed: "",
    groqConfigured: Boolean(GROQ_API_KEY),
    sentToday: 0,
    dailyPushLimit: DEFAULT_DAILY_PUSH_LIMIT,
    savedZeroReason: "",
    candidatesFetched: 0,
    freshUniqueCandidates: 0,
    consecutiveSavedZeroCycles: 0,
    monitorVerdict: "",
    monitorReason: "",
    // Generated illustrations stay OFF until a future Cloudflare Workers
    // AI token is pasted by the owner into GitHub Secrets (deferred by
    // his choice); no provider is connected and no key is read here.
    generatedIllustrationsEnabled: generatedIllustrationsEnabled(process.env),
    aiQuotaMode: "",
    geminiCallsToday: aiState.geminiCallsToday,
    groqCallsToday: aiState.groqCallsToday,
    geminiCallsThisCycle: 0,
    groqCallsThisCycle: 0,
    lastMaintenanceAtMs: prevMaintenanceAtMs,
    cycleBudgetMs: activeCycleBudget.budgetMs,
    cycleElapsedMs: 0,
    cycleBudgetExceeded: false,
    recentErrors: [],
  };

  const pushError = (msg) => {
    const safe = sanitizeErrorMessage(msg);
    if (safe && health.recentErrors.length < MAX_RECENT_ERRORS) {
      health.recentErrors.push(safe);
    }
  };

  try {
    let cleanup;
    try {
      cleanup = await cleanupDuplicatesAndImages(db);
    } catch (err) {
      // Firestore quota/permission failure here used to fail every cycle in
      // the hour loop. Degrade clearly and let the next cycle retry.
      health.status = "degraded";
      if (isFirestoreQuotaError(err)) {
        firestoreQuotaExhausted = true;
        health.savedZeroReason = "firestore_read_quota_exhausted";
      }
      pushError(`cleanup: ${sanitizeErrorMessage(err)}`);
      console.warn(`⚠ Cleanup failed, skipping this cycle: ${sanitizeErrorMessage(err)}`);
      return;
    }
    health.duplicatesDeleted += cleanup.deleted;
    health.imagesBackfilled += cleanup.backfilled;

    if (!cleanup.personalRefCleanupDone) {
      health.fieldsRepaired += await cleanupPersonalReferencesOnce(db, cleanup);
    }

    // If meta/health could not be read, prevMaintenanceAtMs stays 0 and
    // maintenance (60+30 article reads + enrichment AI calls) would re-run
    // every 5-minute cycle. Skip it until the health read works again.
    const shouldRunPeriodicMaint =
      prevHealthReadOk && runStartMs - prevMaintenanceAtMs >= MAINTENANCE_INTERVAL_MS;
    const youtubeCatalogPromise = fetchOfficialYouTubeCatalog();

    const imageRegistry = createImageRegistry(db);
    if (shouldRunPeriodicMaint) {
      const maintCatalog = await youtubeCatalogPromise;
      const maint = await runPeriodicMaintenance(db, cleanup, statsRef, runStartMs, maintCatalog);
      health.imagesBackfilled += maint.imagesBackfilled;
      health.fieldsRepaired += maint.fieldsRepaired;
      health.duplicatesDeleted += maint.duplicatesDeleted;
      health.lastMaintenanceAtMs = runStartMs;
      for (const mErr of maint.errors) pushError(mErr);
    }
    await runImageRegistryAndAudit(db, imageRegistry, health, {
      forceAudit: shouldRunPeriodicMaint && !deferOptional("image audit", 210_000),
    });

    const fetched = [];
    const nowMs = Date.now();

    // Fetch feeds in parallel (bounded pool): sequentially, 29 feeds with a
    // 10s timeout each could consume the whole 5-minute cycle before a
    // single article published, which starved the feed of fresh stories.
    async function fetchFeedCandidates(feed) {
      const items = [];
      try {
        const parsed = await fetchAndParseFeed(feed);
        const topItems = (parsed.items || []).slice(0, 15);
        for (const item of topItems) {
          const rawLink = item.link || item.guid || "";
          const sourceUrl = normalizeUrl(rawLink);
          if (!sourceUrl) continue; // Strict: ONLY valid https:// URLs

          const { rawTitle, sourceName } = extractSourceAndTitle(item, feed.name);
          if (!rawTitle || rawTitle.length < 6) continue;

          const rawSnippet = stripHtml(
            item.contentSnippet || item.summary || item.content || ""
          ).slice(0, 1200);
          const rawContentText = stripHtml(
            item["content:encoded"] || item.contentEncoded || item.content || ""
          ).slice(0, 14000);
          if (!isRelevantCandidate({ title: rawTitle, snippet: rawSnippet })) continue;

          // Never backdate missing/unparseable dates to `nowMs` (prevents evergreen quota padding)
          const pubRaw = item.isoDate || item.pubDate || "";
          if (!pubRaw) continue;
          const pubDate = new Date(pubRaw);
          let publishedAtMs = pubDate.getTime();
          if (!Number.isFinite(publishedAtMs) || Number.isNaN(publishedAtMs)) continue;

          // Enforce strict 48h freshness window for new articles (never pad with old items)
          if (publishedAtMs < nowMs - FRESH_CANDIDATE_MAX_AGE_MS) continue;
          if (publishedAtMs > nowMs + 24 * 60 * 60 * 1000) continue;
          if (publishedAtMs > nowMs + MAX_FUTURE_SKEW_MS) publishedAtMs = nowMs;

          const rssImageCandidates = extractRssImageCandidates(item, sourceUrl, {
            title: rawTitle,
            summary: rawSnippet,
            category: feed.defaultCategory,
            sourceName,
            sourceUrl,
          });
          const rssImageUrl = rssImageCandidates.find((c) => c.relevanceAccepted)?.url || "";
          const rssYt = extractRssYouTubeVideo(item);
          const candidateObj = {
            id: docIdForUrl(sourceUrl),
            sourceName,
            isAggregatorFeed: feed.name.startsWith("Google News") || feed.name === "Hacker News" || feed.name === "Show HN AI",
            isOfficialFeed: OFFICIAL_FEED_NAMES.has(feed.name),
            defaultCategory: feed.defaultCategory,
            sourceUrl,
            rawTitle,
            sourceTitle: rawTitle,
            rawSnippet,
            rawContentText,
            rssImageUrl,
            rssImageCandidates,
            rssYouTubeVideoId: rssYt.videoId,
            rssVideoDurationSec: rssYt.durationSec,
            publishedAtMs,
          };
          candidateObj.fp = buildStoryFingerprint(candidateObj);
          items.push(candidateObj);
        }
        return items;
      } catch (err) {
        err.feedName = feed.name;
        throw err;
      }
    }
    {
      let feedCursor = 0;
      async function feedWorker() {
        while (feedCursor < FEEDS.length) {
          const feed = FEEDS[feedCursor++];
          try {
            const items = await fetchFeedCandidates(feed);
            fetched.push(...items);
            health.healthyFeeds++;
            console.log(`✓ Feed ${feed.name}: scanned (${items.length} candidates)`);
          } catch (err) {
            health.failedFeeds++;
            if (health.failedFeedNames.length < FEEDS.length) {
              health.failedFeedNames.push(feed.name);
            }
            const safeErr = sanitizeErrorMessage(err);
            pushError(`feed(${feed.name}): ${safeErr}`);
            console.warn(`⚠ Feed ${feed.name} failed: ${safeErr}`);
          }
        }
      }
      await Promise.all(
        Array.from({ length: Math.min(8, FEEDS.length) }, () => feedWorker()),
      );
    }

    if (health.failedFeeds === FEEDS.length) {
      health.status = "error";
      throw new Error(`All ${FEEDS.length} RSS feeds failed.`);
    }
    if (health.failedFeeds > 0) {
      health.status = "degraded";
    }

    health.candidatesFetched = fetched.length;
    // Rank candidates: prefer direct primary outlets + newest timestamp so best source wins story clustering
    const sortedCandidates = [...fetched].sort((a, b) => {
      const aDirect = a.isAggregatorFeed ? 0 : 1;
      const bDirect = b.isAggregatorFeed ? 0 : 1;
      if (aDirect !== bDirect) return bDirect - aDirect;
      return b.publishedAtMs - a.publishedAtMs;
    });

    const keptTitleFps = cleanup.keptTitles.map((t) => buildStoryFingerprint({ title: t }));
    const dbSourceMergeMatches = [];

    // Multi-signal same-story clustering BEFORE Gemini (do NOT drop unique stories just because a publisher reused a default og:image)
    const runUnique = [];
    for (const item of sortedCandidates) {
      const dupKept = runUnique.find(
        (existing) =>
          isSameStory(item.fp, existing.fp, { matchImage: false }) ||
          isPolicySameStory(item.fp, existing.fp),
      );
      if (dupKept) {
        health.duplicatesPrevented++;
        // The duplicate outlet is evidence, not trash: record it on the
        // kept story so readers see every source for the same event.
        if (attachAdditionalSource(dupKept, item)) health.additionalSourcesAttached++;
        continue;
      }
      const dupDbFp = cleanup.recentFingerprints.find(
        (knownFp) =>
          isSameStory(item.fp, knownFp, { matchImage: false }) ||
          isPolicySameStory(item.fp, knownFp),
      );
      const dupInDb =
        cleanup.knownIds.has(item.id) ||
        Boolean(dupDbFp) ||
        keptTitleFps.some((tFp) => isSameStory(item.fp, tFp, { matchImage: false }));
      if (dupInDb) {
        health.duplicatesPrevented++;
        if (dupDbFp?.id) dbSourceMergeMatches.push({ articleId: dupDbFp.id, item });
        continue;
      }
      runUnique.push(item);
    }

    // A fresh direct outlet joining an already-published story is merged
    // into that article (bounded + fresh-only in planDbSourceMerges, so
    // re-fetched feed items cannot burn Firestore quota every cycle).
    if (!deferOptional("additional-sources merge", 150_000)) {
      for (const merge of planDbSourceMerges(dbSourceMergeMatches, { nowMs: Date.now() })) {
        try {
          const ref = db.collection("articles").doc(merge.articleId);
          const snap = await ref.get();
          if (!snap.exists) continue;
          const data = snap.data() || {};
          const merged = mergeAdditionalSources(data.additionalSources, [merge.entry], {
            selfUrl: data.sourceUrl,
          });
          const before = Array.isArray(data.additionalSources) ? data.additionalSources.length : 0;
          if (merged.length > before) {
            await ref.update({ additionalSources: merged });
            health.additionalSourcesMergedDb++;
          }
        } catch (err) {
          console.warn(`⚠ additionalSources merge skipped: ${sanitizeErrorMessage(err)}`);
        }
      }
    }

    // Re-sort genuinely unique candidates newest-first and resolve any remaining Google News wrapper URLs
    runUnique.sort((a, b) => b.publishedAtMs - a.publishedAtMs);
    // Diverse shortlist with backfill headroom: gates below (redirect dedup,
    // completeness, image relevance) legitimately drop candidates, and a
    // pure newest-first list let one aggregator flood every slot.
    const candidateShortlist = selectDiverseCandidates(
      runUnique,
      MAX_NEW_PER_RUN * 3,
      6,
    );
    {
      let redirectCursor = 0;
      const redirectWorker = async () => {
        while (redirectCursor < candidateShortlist.length) {
          const item = candidateShortlist[redirectCursor++];
          if (!item.sourceUrl.includes("news.google.com")) continue;
          const resolved = await resolveGoogleNewsRedirectIfNeeded(item.sourceUrl, health);
          if (resolved && resolved !== item.sourceUrl) {
            item.sourceUrl = resolved;
            item.id = docIdForUrl(resolved);
            item.fp = buildStoryFingerprint(item);
          }
        }
      };
      await Promise.all(
        Array.from({ length: Math.min(6, candidateShortlist.length) }, () => redirectWorker()),
      );
    }

    // Re-verify uniqueness after resolving Google News redirects;
    // MAX_NEW_PER_RUN is a CEILING, never a target! Selection is diverse
    // (max 3 per source in the first pass) so the lead and feed actually
    // change instead of repeating one outlet's cluster.
    const eligibleItems = [];
    for (const item of candidateShortlist) {
      const dupPicked = eligibleItems.find(
        (picked) => isSameStory(item.fp, picked.fp) || isPolicySameStory(item.fp, picked.fp),
      );
      const dupKnown =
        cleanup.knownIds.has(item.id) ||
        cleanup.recentFingerprints.some(
          (knownFp) => isSameStory(item.fp, knownFp) || isPolicySameStory(item.fp, knownFp),
        ) ||
        Boolean(dupPicked);
      if (dupKnown) {
        health.duplicatesPrevented++;
        if (dupPicked && attachAdditionalSource(dupPicked, item)) {
          health.additionalSourcesAttached++;
        }
        continue;
      }
      eligibleItems.push(item);
    }
    health.freshUniqueCandidates = eligibleItems.length;
    const newItems = selectDiverseCandidates(eligibleItems, MAX_NEW_PER_RUN, 3);

    console.log(
      `Quality gate: selected ${newItems.length}/${MAX_NEW_PER_RUN} genuinely fresh & unique articles ` +
        `(prevented ${health.duplicatesPrevented} duplicates before AI; zero quota padding).`
    );

    // Quota pacing: spread the free daily AI budget across the Pacific
    // quota day so the evening still publishes. When paced/emergency,
    // major stories (new model/tool) go first.
    const quotaCap = cycleItemCap({
      nowMs: Date.now(),
      baseCap: MAX_NEW_PER_RUN,
      geminiCallsToday: aiState.geminiCallsToday,
      dailyBudget: AI_DAILY_GEMINI_BUDGET,
      geminiExhausted: allGeminiExhausted(),
      groqAvailable: Boolean(GROQ_API_KEY) && !groqExhausted(),
      groqCallsToday: aiState.groqCallsToday,
      groqDailyBudget: AI_DAILY_GROQ_BUDGET,
    });
    health.aiQuotaMode = quotaCap.mode;
    if (quotaCap.cap === 0 && newItems.length > 0) {
      health.status = "degraded";
      health.savedZeroReason = quotaCap.reason;
      pushError(`quota: ${quotaCap.reason}`);
      console.warn(
        `saved=0 reason=${quotaCap.reason} geminiCallsToday=${aiState.geminiCallsToday} ` +
          `groqCallsToday=${aiState.groqCallsToday} pacificDay=${aiState.pacificDayKey}; ` +
          `skipping AI this cycle, articles stay fresh for the next cycle/reset.`,
      );
      return;
    }
    if (quotaCap.cap < newItems.length) {
      const priorityScore = (item) => {
        const flags = classifyArticleFlagsHeuristic({
          title: item.rawTitle,
          summary: item.rawSnippet,
          category: item.defaultCategory,
        });
        return (
          (flags.isNewModel ? 45 : 0) +
          (flags.isNewTool ? 25 : 0) +
          (flags.isResearch ? 12 : 0) +
          (flags.isBeautiful ? 6 : 0)
        );
      };
      newItems.sort(
        (a, b) => priorityScore(b) - priorityScore(a) || b.publishedAtMs - a.publishedAtMs,
      );
      console.log(
        `Quota pacing (${quotaCap.mode}): saving up to ${quotaCap.cap}/${newItems.length} ` +
          `items this cycle (geminiCallsToday=${aiState.geminiCallsToday}` +
          `${quotaCap.allowed ? `, allowedByNow=${quotaCap.allowed}` : ""}); ` +
          `rejected candidates backfill from the same pool (run 420 fix).`,
      );
      // Do NOT truncate the pool: the cap is the save target. If the top
      // candidates are rejected (completeness/image/dup gates), the next
      // candidates in this pool are attempted in the same cycle, bounded
      // by MAX_NEW_PER_RUN attempts so AI spend never exceeds an unpaced
      // cycle. Truncating here made the same 2 rejected items return
      // every cycle while 4 fresh candidates were never tried.
    }

    if (newItems.length === 0) {
      health.savedZeroReason = "no_fresh_unique";
      console.log("saved=0 reason=no_fresh_unique (no genuinely fresh unique articles; no padding). Done.");
      return;
    }

    // Read current daily push counter for health reporting
    const statsSnapInitial = await statsRef.get().catch((err) => {
      health.status = "degraded";
      pushError(`stats: ${sanitizeErrorMessage(err)}`);
      return { exists: false, data: () => ({}) };
    });
    let sentToday = statsSnapInitial.exists ? Number(statsSnapInitial.data()?.sentCount || 0) : 0;
    if (!Number.isFinite(sentToday) || sentToday < 0) sentToday = 0;
    let lastPushAtMs = statsSnapInitial.exists ? Number(statsSnapInitial.data()?.lastPushAtMs || 0) : 0;
    if (!Number.isFinite(lastPushAtMs) || lastPushAtMs < 0) lastPushAtMs = 0;
    health.sentToday = sentToday;


    const saveTarget = Math.min(quotaCap.cap, newItems.length);
    const savedForPush = [];
    const savedFps = [];
    const usedImageKeysInRun = new Set(cleanup.knownImageKeys || []);
    const usedImageIdentitiesInRun = new Set(
      [...usedImageKeysInRun].map((k) => imageIdentityForKey(k)).filter(Boolean)
    );
    health.candidateAttempts = 0;
    health.backfillBatches = 0;

    // Fetch page metadata (og:image + canonical redirect URL + embedded YouTube), consensus, and YouTube catalog in parallel
    const youtubeCatalog = await youtubeCatalogPromise;
    let candidateCursor = 0;
    let aiProviderFailed = false;
    while (!aiProviderFailed) {
      const plan = planBackfillBatch({
        pool: newItems,
        cursor: candidateCursor,
        savedCount: savedForPush.length,
        saveTarget,
        attemptedCount: health.candidateAttempts,
        maxAttempts: MAX_NEW_PER_RUN,
      });
      if (plan.done) {
        if (plan.reason !== "save_target_met") {
          console.log(
            `Candidate backfill done: ${plan.reason} ` +
              `(saved=${savedForPush.length}/${saveTarget}, attempted=${health.candidateAttempts}/${MAX_NEW_PER_RUN}).`,
          );
        }
        break;
      }
      if (health.candidateAttempts > 0 && deferOptional("candidate backfill batch", 60_000)) break;
      candidateCursor = plan.nextCursor;
      health.candidateAttempts += plan.batch.length;
      if (plan.reason === "backfill_after_rejection") {
        health.backfillBatches++;
        console.log(
          `Candidate backfill: trying next ${plan.batch.length} candidate(s) ` +
            `(saved=${savedForPush.length}/${saveTarget}, attempted=${health.candidateAttempts}/${MAX_NEW_PER_RUN}).`,
        );
      }
      const batchItems = plan.batch;
    await Promise.all(
      batchItems.map(async (item) => {
        const [pageMeta, consensus] = await Promise.all([
          fetchArticlePageMetadata(item.sourceUrl, {
            title: item.rawTitle,
            summary: item.rawSnippet,
            category: item.defaultCategory,
            sourceName: item.sourceName,
            sourceUrl: item.sourceUrl,
          }),
          collectIndependentConsensusOpinions(item, fetched),
        ]);
        if (pageMeta.finalUrl && pageMeta.finalUrl !== item.sourceUrl && !pageMeta.finalUrl.includes("news.google.com")) {
          item.sourceUrl = pageMeta.finalUrl;
          item.id = docIdForUrl(pageMeta.finalUrl);
          item.fp = buildStoryFingerprint(item);
        }
        const combinedCandidates = [
          ...(Array.isArray(pageMeta.imageCandidates) ? pageMeta.imageCandidates : []),
          ...(Array.isArray(item.rssImageCandidates) ? item.rssImageCandidates : []),
        ];
        item.imageCandidates = combinedCandidates;
        item.sameSiteLinks = Array.isArray(pageMeta.sameSiteLinks) ? pageMeta.sameSiteLinks : [];
        item.imageUrl = combinedCandidates.find((c) => c.relevanceAccepted)?.url || "";
        item.imageKey = normalizeImageKey(item.imageUrl);
        item.imageCredit = item.imageUrl ? `תמונה: ${item.sourceName}` : "";
        item.consensus = consensus;
        // Merge, never replace: a short page teaser must not discard a rich
        // RSS content:encoded body (a root cause of thin articles).
        item.articleText = mergeSourceTexts(pageMeta.articleText, item.rawContentText);
        item.factCard = buildFactCard(item);

        // Safe & free official YouTube video resolution (embedded in source OR official company YouTube channel feed)
        const directVideoId = item.rssYouTubeVideoId || pageMeta.youtubeVideoId || "";
        let resolvedVideo = null;
        if (directVideoId) {
          resolvedVideo = await verifyYouTubeVideoOembed(directVideoId, item.rssVideoDurationSec);
        }
        if (!resolvedVideo && youtubeCatalog.length > 0) {
          const officialMatch = findMatchingOfficialYouTubeVideo(item, youtubeCatalog);
          if (officialMatch) {
            resolvedVideo = await verifyYouTubeVideoOembed(officialMatch.videoId, 0);
          }
        }
        item.video = resolvedVideo;
      })
    );

    // Filter out ONLY same-story/URL collisions before spending AI tokens.
    // Unique stories sharing a publisher's default og:image are kept and given unique images at save time!
    const filteredForAi = [];
    for (const item of batchItems) {
      const collidesPostMeta =
        cleanup.knownIds.has(item.id) ||
        cleanup.recentFingerprints.some(
          (kfp) => isSameStory(item.fp, kfp, { matchImage: false }) || isPolicySameStory(item.fp, kfp),
        ) ||
        filteredForAi.some(
          (kept) =>
            kept.id === item.id ||
            isSameStory(item.fp, kept.fp, { matchImage: false }) ||
            isPolicySameStory(item.fp, kept.fp)
        ) ||
        savedFps.some(
          (fp) => isSameStory(item.fp, fp, { matchImage: false }) || isPolicySameStory(item.fp, fp),
        );
      if (collidesPostMeta) {
        health.duplicatesPrevented++;
        continue;
      }
      filteredForAi.push(item);
    }

    if (filteredForAi.length === 0) {
      console.log("Candidate batch collapsed into duplicates after canonical URL resolution; backfilling next candidates.");
      continue;
    }

    // ONE batched AI request (Gemini primary -> optional Groq backup if GROQ_API_KEY is set)
    let aiBatch;
    try {
      aiBatch = await callGeminiBatch(filteredForAi);
    } catch (err) {
      // All AI providers down/quota: skip this cycle degraded instead of
      // failing the whole hour-long workflow run. Articles are not marked
      // seen, so the next 5-minute cycle retries them.
      health.status = "degraded";
      health.savedZeroReason = /429|quota|budget/i.test(String(err?.message || ""))
        ? `ai_quota:${aiState.lastQuotaReason || "provider_429"}`
        : "ai_provider_error";
      pushError(`ai: ${sanitizeErrorMessage(err)}`);
      console.warn(
        `saved=${savedForPush.length} reason=${health.savedZeroReason} AI batch failed, ` +
          `stopping candidate backfill this cycle: ${sanitizeErrorMessage(err)}`,
      );
      aiProviderFailed = true;
      break;
    }
    const aiResults = await improveArticleQuality(filteredForAi, aiBatch.results);
    const { modelUsed, providerUsed } = aiBatch;
    health.geminiModelUsed = modelUsed;
    health.aiProviderUsed = providerUsed || "gemini";
    const byIndex = new Map();
    for (const entry of aiResults) {
      if (typeof entry?.index === "number") {
        byIndex.set(entry.index, entry);
      }
    }

    // Validate & save verified articles to Firestore (with post-translation dedup check).
    // savedForPush/savedFps/image registries live outside the backfill loop
    // so later batches dedupe against earlier saves in the same cycle.
    const saveNowMs = Date.now();
    for (let i = 0; i < filteredForAi.length; i++) {
      const src = filteredForAi[i];
      const ai = byIndex.get(i);
      if (!ai || !src.sourceUrl.startsWith("https://")) continue;

      if (!src.factCard) src.factCard = buildFactCard(src);
      const completeness = assessCompleteness(ai, src, src.factCard);
      if (!completeness.publishable) {
        // Never publish a teaser that promises an answer it does not give,
        // or a draft with invented numbers. The story is not marked seen,
        // so a later cycle can retry with fuller source text; after the
        // freshness window it simply drops instead of padding the feed.
        health.status = "degraded";
        pushError(`completeness(${completeness.score}): ${src.sourceName}`);
        console.warn(
          `⚠ Deferred incomplete article (score ${completeness.score}): ${ai?.title || src.rawTitle} — ${completeness.reasons.join("; ")}`,
        );
        continue;
      }
      // Quotes gate: the AI may propose category "quotes" and quote
      // fields, but entry requires a verbatim quote + named speaker +
      // source name + https link, verified against the fetched source
      // text. Unverified/invented quotes fall back to the normal
      // category with no quote fields stored.
      const quoteCheck = classifyQuote({
        quoteText: ai.quoteText,
        quoteSpeaker: ai.quoteSpeaker,
        sourceName: src.sourceName,
        additionalSources: mergeAdditionalSources(src.additionalSources, [], {
          selfUrl: src.sourceUrl,
        }),
        sourceUrl: src.sourceUrl,
        sourceText: `${src.rawTitle || ""}\n${src.rawSnippet || ""}\n${mergeSourceTexts(src.articleText, src.rawContentText)}`,
        category: src.defaultCategory,
      });
      const category =
        ai.category === "quotes" && quoteCheck.isQuote
          ? "quotes"
          : ALLOWED_CATEGORIES.has(ai.category) && ai.category !== "quotes"
            ? ai.category
            : src.defaultCategory;
      if (ai.category === "quotes" && !quoteCheck.isQuote) {
        console.log(
          `↷ Quotes gate rejected unverified quote (${quoteCheck.requires.join(",")}); keeping category ${category}: ${ai.title || src.rawTitle}`,
        );
      }
      const importance = Math.max(1, Math.min(10, Math.round(Number(ai.importance) || 5)));
      const bodyWordCount = countWords(String(ai.bodyMarkdown || "").replace(/[#>*_-]/g, " "));
      const readTimeMinutes = Math.max(
        1,
        Math.min(8, Math.ceil(bodyWordCount / 180) || Math.round(Number(ai.readTimeMinutes) || 2)),
      );
      const terms = Array.isArray(ai.terms)
        ? ai.terms
            .filter((t) => t?.term && t?.simple)
            .slice(0, 5)
            .map((t) => ({
              term: sanitizeReaderAddressing(String(t.term).trim()).slice(0, 80),
              simple: sanitizeReaderAddressing(String(t.simple).trim()).slice(0, 400),
            }))
        : [];

      const aiTitle = sanitizeReaderAddressing(String(ai.title || "").trim()).slice(0, 180);
      const aiSummary = sanitizeReaderAddressing(String(ai.summary || "").trim()).slice(0, 300);
      const aiBody = sanitizeReaderAddressing(String(ai.bodyMarkdown || "").trim()).slice(0, 12000);
      const heuristicFlags = classifyArticleFlagsHeuristic({
        title: `${src.rawTitle} ${aiTitle}`,
        summary: `${src.rawSnippet} ${aiSummary}`,
        category,
      });
      const isNewModel = Boolean(ai.isNewModel) || heuristicFlags.isNewModel;
      const isNewTool = Boolean(ai.isNewTool) || heuristicFlags.isNewTool;
      const isResearch = Boolean(ai.isResearch) || heuristicFlags.isResearch;
      const isBeautiful = Boolean(ai.isBeautiful) || heuristicFlags.isBeautiful;

      // Enforce >= 3 genuinely independent sources before storing consensus opinion
      const validSentiment = new Set(["positive", "negative", "mixed"]);
      const rawSentiment = String(ai.opinionSentiment || "").trim().toLowerCase();
      const rawOpinionSummary = sanitizeReaderAddressing(String(ai.opinionSummary || "").trim()).slice(0, 320);
      const consensusSources = src.consensus?.hasBroadConsensus ? src.consensus.independentSources : [];
      const hasVerifiedConsensus =
        consensusSources.length >= 3 &&
        rawOpinionSummary.length >= 12 &&
        hasHebrew(rawOpinionSummary) &&
        validSentiment.has(rawSentiment);

      const opinionSummary = hasVerifiedConsensus ? rawOpinionSummary : "";
      const opinionSentiment = hasVerifiedConsensus ? rawSentiment : "";
      const opinionSources = hasVerifiedConsensus ? consensusSources.slice(0, 6) : [];

      const { dateLabel, timeLabel } = getIsraelDateParts(new Date(src.publishedAtMs));
      const preImgFp = buildStoryFingerprint({
        id: src.id,
        title: aiTitle,
        sourceTitle: src.rawTitle,
        summary: aiSummary,
        sourceUrl: src.sourceUrl,
        publishedAtMs: src.publishedAtMs,
      });

      // Last-chance server duplicate guard after Hebrew translation (before reserving image identity)
      const dupAfterAi =
        savedFps.some(
          (fp) => isSameStory(preImgFp, fp, { matchImage: false }) || isPolicySameStory(preImgFp, fp),
        ) ||
        keptTitleFps.some((tFp) => isSameStory(preImgFp, tFp, { matchImage: false })) ||
        cleanup.recentFingerprints.some(
          (fp) => isSameStory(preImgFp, fp, { matchImage: false }) || isPolicySameStory(preImgFp, fp),
        );
      if (dupAfterAi) {
        health.duplicatesPrevented++;
        console.log(`↷ Post-AI same-story duplicate suppressed: ${aiTitle}`);
        continue;
      }

      // Allocate a GLOBALLY UNIQUE primary image (source -> same-site -> Wikimedia/Openverse)
      // AND a DISTINCT registered fallbackImageUrl via the permanent sharded Firestore registry.
      let allocatedImgs;
      try {
        allocatedImgs = await allocateArticleImages({
        articleId: src.id,
        title: src.rawTitle || aiTitle,
        translatedTitle: aiTitle,
        summary: `${src.rawSnippet || ""} ${aiSummary || ""}`.trim(),
        category,
        sourceName: src.sourceName,
        sourceUrl: src.sourceUrl,
        // Tier order inside allocateArticleImages: source -> official ->
        // licensed -> quality-gated generated -> labelled illustration.
        // Official-feed article images go in the official tier; other
        // outlets' images are the source tier. Generated candidates are
        // intentionally empty: no image provider/key is connected
        // (Cloudflare Workers AI token deferred by the owner's choice;
        // never a Gemini key for images — not free-tier, can bill).
        sourceCandidates: src.isOfficialFeed
          ? []
          : src.imageCandidates || (src.imageUrl ? [{ url: src.imageUrl, source: "og:image" }] : []),
        officialCandidates: src.isOfficialFeed
          ? src.imageCandidates || (src.imageUrl ? [{ url: src.imageUrl, source: "og:image" }] : [])
          : [],
        generatedCandidates: [],
        registry: imageRegistry,
        usedIdentitiesInRun: usedImageIdentitiesInRun,
        usedKeysInRun: usedImageKeysInRun,
        // Deliberately no same-site related-page images: a photo from a
        // different article is not evidence for this story.
          timeoutMs: Math.max(
            1500,
            Math.min(IMAGE_CHECK_TIMEOUT_MS, cycleRemainingMs() - 30_000),
          ),
          // Past the soft deadline allocation skips provider search and
          // uses the labelled illustration, so the article still saves.
          deadlineMs: activeCycleBudget ? activeCycleBudget.deadlineMs - 30_000 : 0,
        });
      } catch (err) {
        health.status = "degraded";
        pushError(`image_allocate: ${sanitizeErrorMessage(err)}`);
        console.warn(`⚠ Image allocation failed, skipping article: ${aiTitle} (${sanitizeErrorMessage(err)})`);
        continue;
      }

      const finalImageUrl = allocatedImgs.imageUrl;
      const primarySlotOk =
        finalImageUrl?.startsWith("https://") ||
        allocatedImgs.imageKind === "illustration" ||
        allocatedImgs.imageKind === "generated_illustration";
      const fallbackSlotOk =
        allocatedImgs.fallbackImageUrl?.startsWith("https://") ||
        allocatedImgs.fallbackImageKind === "illustration" ||
        allocatedImgs.fallbackImageKind === "generated_illustration";
      if (
        !primarySlotOk ||
        !fallbackSlotOk ||
        (finalImageUrl && allocatedImgs.fallbackImageUrl === finalImageUrl) ||
        !allocatedImgs.imageIdentity ||
        !allocatedImgs.fallbackImageIdentity ||
        allocatedImgs.fallbackImageIdentity === allocatedImgs.imageIdentity ||
        (allocatedImgs.imageKind === "photo" && Number(allocatedImgs.imageRelevanceScore || 0) < 42)
      ) {
        // Delivery condition: never publish an article that can show a blank
        // image rectangle or an unrelated low-relevance photo. A labelled
        // category illustration is a valid slot; registry failure is not.
        health.status = "degraded";
        pushError(`image_gate: no unique primary+fallback for ${src.sourceName}`);
        console.warn(`⚠ Skipped article without unique primary+fallback image: ${aiTitle}`);
        continue;
      }
      const postAiFp = {
        ...preImgFp,
        imageKey: normalizeImageUrlKey(finalImageUrl),
      };

      const docData = {
        title: aiTitle,
        summary: aiSummary,
        bodyMarkdown: aiBody || aiSummary,
        category,
        importance,
        isNewModel,
        isNewTool,
        isResearch,
        isBeautiful,
        opinionSummary,
        opinionSentiment,
        opinionSources,
        isQuote: quoteCheck.isQuote,
        quoteText: quoteCheck.display?.quoteText || "",
        quoteSpeaker: quoteCheck.display?.quoteSpeaker || "",
        quoteSourceName: quoteCheck.display?.quoteSourceName || "",
        quoteSourceUrl: quoteCheck.display?.quoteSourceUrl || "",
        videoId: src.video?.videoId || "",
        videoTitle: src.video?.videoTitle || "",
        videoChannel: src.video?.videoChannel || "",
        videoThumbnailUrl: src.video?.videoThumbnailUrl || "",
        videoDurationSec: src.video?.videoDurationSec || 0,
        sourceName: src.sourceName,
        sourceTitle: src.rawTitle.slice(0, 180),
        storyKey: postAiFp.storyKey.slice(0, 120),
        sourceUrl: src.sourceUrl,
        imageUrl: finalImageUrl,
        imageThumbnailUrl: allocatedImgs.imageThumbnailUrl || finalImageUrl,
        imageIdentity: allocatedImgs.imageIdentity,
        imageOrigin: allocatedImgs.imageOrigin,
        imageKind: allocatedImgs.imageKind || "photo",
        imageCredit: allocatedImgs.imageCredit,
        imageLicense: allocatedImgs.imageLicense,
        imageAlt: allocatedImgs.imageAlt || "",
        imageCaption: allocatedImgs.imageCaption || "",
        imageSourceKind: allocatedImgs.imageSourceKind || "",
        imageRelevanceScore: Number(allocatedImgs.imageRelevanceScore || 0),
        imageRelevanceReason: allocatedImgs.imageRelevanceReason || "",
        imageNeedsRepair: Boolean(allocatedImgs.imageNeedsRepair),
        imageDecisionReason: allocatedImgs.imageDecisionReason || "",
        imageLabel: allocatedImgs.imageLabel || "",
        imageIsGenerated: Boolean(allocatedImgs.imageIsGenerated),
        imageQualityGate: allocatedImgs.imageQualityGate || null,
        fallbackImageUrl: allocatedImgs.fallbackImageUrl,
        fallbackImageThumbnailUrl:
          allocatedImgs.fallbackImageThumbnailUrl || allocatedImgs.fallbackImageUrl,
        fallbackImageIdentity: allocatedImgs.fallbackImageIdentity,
        fallbackImageOrigin: allocatedImgs.fallbackImageOrigin || "",
        fallbackImageKind: allocatedImgs.fallbackImageKind || "photo",
        fallbackImageCredit: allocatedImgs.fallbackImageCredit,
        fallbackImageLicense: allocatedImgs.fallbackImageLicense,
        fallbackImageAlt: allocatedImgs.fallbackImageAlt || "",
        fallbackImageCaption: allocatedImgs.fallbackImageCaption || "",
        fallbackImageSourceKind: allocatedImgs.fallbackImageSourceKind || "",
        fallbackImageRelevanceScore: Number(allocatedImgs.fallbackImageRelevanceScore || 0),
        fallbackImageRelevanceReason: allocatedImgs.fallbackImageRelevanceReason || "",
        fallbackImageNeedsRepair: Boolean(allocatedImgs.fallbackImageNeedsRepair),
        fallbackImageLabel: allocatedImgs.fallbackImageLabel || "",
        fallbackImageIsGenerated: Boolean(allocatedImgs.fallbackImageIsGenerated),
        readTimeMinutes,
        bodyVersion: 3,
        bodyWordCount,
        completenessScore: completeness.score,
        completenessReason: completeness.reasons.join("; ").slice(0, 300),
        promiseAnswered: completeness.promiseAnswered,
        sourceTextLength: completeness.sourceTextLength,
        factsCount: completeness.factsCount,
        bodyNeedsRepair: completeness.score < 75,
        publishedAtMs: src.publishedAtMs,
        publishedDateLabel: dateLabel,
        publishedTimeLabel: timeLabel,
        terms,
        notified: false,
        createdAt: FieldValue.serverTimestamp(),
      };

      const validation = validateArticleData(docData, saveNowMs);
      if (!validation.ok) {
        health.status = "degraded";
        pushError(`validation(${validation.reason}): ${src.sourceName}`);
        console.warn(`⚠ Rejected malformed article (${validation.reason}) for index ${i}: ${src.sourceUrl}`);
        continue;
      }

      try {
        // Atomic create prevents overlapping runs from overwriting `notified` or double-pushing
        await db.collection("articles").doc(src.id).create(docData);
        health.articlesSaved++;
        if (docData.imageKind === "illustration" || docData.imageOrigin === "illustration") {
          health.imagesPlaceholderThisCycle++;
        } else {
          health.imagesSourceThisCycle++;
        }
        console.log(`✓ Saved article [${importance}/10][${category}]: ${docData.title}`);
        savedForPush.push({ id: src.id, ...docData });
        savedFps.push(postAiFp);
      } catch (err) {
        if (err?.code === 6 || /ALREADY_EXISTS/i.test(err?.message || "")) {
          health.duplicatesPrevented++;
          console.log(`↷ Article ${src.id} already exists, skipping duplicate write/push.`);
          continue;
        }
        health.status = "degraded";
        pushError(`save(${src.id}): ${sanitizeErrorMessage(err)}`);
        console.warn(`⚠ Saving article failed, skipping: ${docData.title} (${sanitizeErrorMessage(err)})`);
        continue;
      }
    }

    } // end candidate backfill loop
    health.freshUniqueCandidates = eligibleItems.length;
    if (savedForPush.length === 0 && !health.savedZeroReason) {
      health.savedZeroReason = aiProviderFailed ? health.savedZeroReason : "candidates_rejected";
    }

    // ALWAYS update meta/titleIndex BEFORE Shabbat check so articles are never re-processed during Shabbat!
    if (savedForPush.length > 0) {
      const mergedTitles = [...new Set([...savedForPush.map((a) => a.title), ...cleanup.keptTitles])]
        .filter(Boolean)
        .slice(0, TITLE_INDEX_MAX_TITLES);
      const mergedIds = [...new Set([...savedForPush.map((a) => a.id), ...cleanup.knownIds])]
        .filter(Boolean)
        .slice(0, TITLE_INDEX_MAX_IDS);
      const mergedImageKeys = [
        ...new Set([
          ...savedForPush.map((a) => normalizeImageKey(a.imageUrl)).filter(Boolean),
          ...(cleanup.knownImageKeys || []),
        ]),
      ].slice(0, TITLE_INDEX_MAX_TITLES);
      const mergedFps = [
        ...savedForPush.map((a) => serializeFingerprintForIndex(a)),
        ...(cleanup.recentFingerprints || []).map((fp) => serializeFingerprintForIndex(fp)),
      ].slice(0, TITLE_INDEX_MAX_FINGERPRINTS);
      try {
        await cleanup.indexRef.set(
          {
            cleanupDone: true,
            dedupVersion: DEDUP_INDEX_VERSION,
            titles: mergedTitles,
            ids: mergedIds,
            imageKeys: mergedImageKeys,
            recentFingerprints: mergedFps,
            updatedAtMs: Date.now(),
          },
          { merge: true }
        );
      } catch (err) {
        // Articles are already saved; a titleIndex failure must not abort
        // the cycle before push (next cycle dedupes by article doc id).
        health.status = "degraded";
        pushError(`titleIndex: ${sanitizeErrorMessage(err)}`);
        console.warn(`⚠ titleIndex update failed, continuing to push: ${sanitizeErrorMessage(err)}`);
      }
    }

    // Trends from published stories only (titleIndex fingerprints already
    // read this cycle + what was just saved): zero extra reads, one write
    // to meta/trends only when the hot-topic set actually changes.
    try {
      const trendFps = [
        ...savedForPush.map((a) => buildStoryFingerprint(a)),
        ...(cleanup.recentFingerprints || []),
      ];
      const trends = computeTrends(trendFps, { nowMs: Date.now() });
      health.topTrends = trends.trends;
      if (trends.signature !== prevTrendsSignature) {
        await db.collection("meta").doc("trends").set(
          { ...trends, updatedAtMs: Date.now(), updatedAt: FieldValue.serverTimestamp() },
          { merge: true },
        );
        health.trendsSignature = trends.signature;
        console.log(
          `Trends updated: ${trends.trends.map((t) => `${t.labelHe} (${t.articleCount})`).join(", ") || "none with 3+ stories"}.`,
        );
      }
    } catch (err) {
      console.warn(`⚠ Trends update skipped: ${sanitizeErrorMessage(err)}`);
    }

    // Push via FCM Topics (`news` and `wonder`) respecting Shabbat (Fri 16:00 -> Sat 20:30), admin pause, & daily cap (300)
    const quietReason = isQuietOrShabbatIsrael(new Date());
    if (quietReason) {
      console.log(`Quiet mode active (${quietReason}). Saved ${savedForPush.length} articles; skipping push notifications.`);
      return;
    }

    try {
      const pushControlSnap = await db.collection("meta").doc("pushControl").get();
      const pausedUntilMs = pushControlSnap.exists ? Number(pushControlSnap.data()?.pausedUntilMs || 0) : 0;
      if (pausedUntilMs > Date.now()) {
        console.log(`Admin push pause active until ${new Date(pausedUntilMs).toISOString()}. Saved ${savedForPush.length} articles; skipping push notifications.`);
        return;
      }
    } catch {
      // Non-fatal: continue normal push dispatch
    }

    // Prioritize pushing major innovations & new models first, then newest timestamp
    const isMajorPush = (x) =>
      Boolean(x.isNewModel || x.isNewTool || Number(x.importance || 5) >= 8);
    const prioritizedForPush = [...savedForPush].sort((a, b) => {
      const score = (x) =>
        (x.isNewModel ? 45 : 0) +
        (x.isNewTool ? 25 : 0) +
        (x.isResearch ? 12 : 0) +
        (Number(x.importance || 5) >= 8 ? 20 : Number(x.importance || 5));
      const diff = score(b) - score(a);
      if (diff !== 0) return diff;
      return Number(b.publishedAtMs || 0) - Number(a.publishedAtMs || 0);
    });

    // Smart anti-flood pacing: max 2 pushes per 5-minute run, routine pushes spaced >= 15 min.
    // All articles remain saved in Firestore and arrive normally inside the app.
    const MIN_STANDARD_PUSH_SPACING_MS = 15 * 60 * 1000;
    const MAX_PUSHES_PER_RUN = 2;
    const pushedIdsInRun = new Set();
    let pushesSentThisRun = 0;

    for (const article of prioritizedForPush) {
      if (sentToday >= DEFAULT_DAILY_PUSH_LIMIT) {
        console.log(`Daily server push cap (${DEFAULT_DAILY_PUSH_LIMIT}) reached.`);
        break;
      }
      if (pushesSentThisRun >= MAX_PUSHES_PER_RUN) {
        console.log(`Run push cap (${MAX_PUSHES_PER_RUN}) reached; remaining saved articles available in app.`);
        break;
      }
      if (article.notified || pushedIdsInRun.has(article.id)) continue;

      const major = isMajorPush(article);
      if (pushesSentThisRun >= 1 && !major) {
        console.log(`↷ Skipping secondary non-breaking push this run to avoid flooding: ${article.title}`);
        continue;
      }
      const nowPushMs = Date.now();
      if (!major && lastPushAtMs > 0 && nowPushMs - lastPushAtMs < MIN_STANDARD_PUSH_SPACING_MS) {
        console.log(`↷ Spacing routine push (${Math.round((nowPushMs - lastPushAtMs) / 60000)}m since last push): ${article.title}`);
        continue;
      }

      let topic = "news";
      if (article.importance >= 8 || article.isNewModel || article.isNewTool) {
        topic = "news";
      } else if (article.category === "wonder" && article.importance >= 6) {
        topic = "wonder";
      }
      if (!topic) continue;

      try {
        const prefix = whenPushPrefix(article, topic);
        const notifTitle = prefix ? `${prefix}${article.title}` : article.title;
        const notificationPayload = {
          title: notifTitle,
          body: article.summary,
        };
        const notifImage = article.imageThumbnailUrl || article.imageUrl;
        if (notifImage && notifImage.startsWith("https://")) {
          notificationPayload.imageUrl = notifImage;
        }

        await messaging.send({
          topic,
          notification: notificationPayload,
          data: {
            target: "article",
            articleId: article.id,
            topic,
            title: notificationPayload.title,
            body: article.summary,
            imageUrl: article.imageUrl || "",
            imageThumbnailUrl: article.imageThumbnailUrl || "",
            imageIdentity: article.imageIdentity || "",
            fallbackImageUrl: article.fallbackImageUrl || "",
            fallbackImageThumbnailUrl: article.fallbackImageThumbnailUrl || "",
            sourceUrl: article.sourceUrl,
            importance: String(article.importance || 5),
            isNewModel: String(Boolean(article.isNewModel)),
            isNewTool: String(Boolean(article.isNewTool)),
            isResearch: String(Boolean(article.isResearch)),
            isBeautiful: String(Boolean(article.isBeautiful)),
            publishedAtMs: String(article.publishedAtMs || 0),
          },
          android: {
            priority: major ? "high" : "normal",
            notification: {
              channelId: topic === "wonder" ? "ai_pulse_wonder" : "ai_pulse_breaking",
            },
          },
        });

        // Count the push BEFORE persisting: if the notified/stats writes
        // fail after FCM delivered, the old order left counters unmoved, so
        // the run could exceed its push cap and later cycles re-read a
        // stale sentToday/lastPushAtMs (daily cap + spacing bypass).
        pushedIdsInRun.add(article.id);
        sentToday += 1;
        pushesSentThisRun += 1;
        lastPushAtMs = Date.now();
        health.sentToday = sentToday;
        console.log(`✓ Sent FCM push to topic '${topic}' for: ${article.title}`);
        try {
          await db.collection("articles").doc(article.id).update({ notified: true });
          await statsRef.set(
            {
              sentCount: sentToday,
              lastPushAtMs,
              updatedAt: FieldValue.serverTimestamp(),
            },
            { merge: true }
          );
        } catch (persistErr) {
          health.status = "degraded";
          pushError(`fcm_persist(${article.id}): ${sanitizeErrorMessage(persistErr)}`);
          console.warn(`⚠ Push sent but notified/stats persist failed for ${article.id}: ${sanitizeErrorMessage(persistErr)}`);
        }
      } catch (err) {
        health.status = "degraded";
        pushError(`fcm(${article.id}): ${sanitizeErrorMessage(err)}`);
        console.warn(`⚠ FCM send failed for ${article.id}: ${sanitizeErrorMessage(err)}`);
      }
    }

    console.log(
      `Run summary: saved ${health.articlesSaved} articles, failedFeeds ${health.failedFeeds}/${FEEDS.length}, ` +
        `dupesPrevented ${health.duplicatesPrevented}, dupesDeleted ${health.duplicatesDeleted}, ` +
        `imagesBackfilled ${health.imagesBackfilled}, fieldsRepaired ${health.fieldsRepaired}, ` +
        `model ${health.geminiModelUsed || "none"}.`
    );
    console.log("AI Pulse RSS run completed successfully.");
  } catch (err) {
    health.status = "error";
    pushError(`fatal: ${sanitizeErrorMessage(err)}`);
    throw err;
  } finally {
    health.cycleElapsedMs = activeCycleBudget ? activeCycleBudget.elapsedMs() : 0;
    health.cycleBudgetExceeded = activeCycleBudget ? activeCycleBudget.exceeded() : false;
    if (health.cycleBudgetExceeded) {
      console.warn(
        `Cycle budget exceeded by ${Math.round((health.cycleElapsedMs - health.cycleBudgetMs) / 1000)}s ` +
          `(saved=${health.articlesSaved}); optional work was deferred, health/FCM still completed.`,
      );
    }
    health.geminiCallsToday = aiState.geminiCallsToday;
    health.groqCallsToday = aiState.groqCallsToday;
    health.geminiCallsThisCycle = aiState.geminiCallsThisCycle;
    health.groqCallsThisCycle = aiState.groqCallsThisCycle;
    if (health.articlesSaved === 0 && !health.savedZeroReason) {
      health.savedZeroReason = health.recentErrors.length ? "degraded_see_errors" : "none_saved";
    }
    // Monitor verdict: a green cycle that repeatedly saves 0 for a failure
    // reason is recorded as FAILED in meta/health (status=error), not as
    // success. The watchdog and the workflow log line below surface it.
    const verdict = evaluateHealthVerdict({
      articlesSaved: health.articlesSaved,
      savedZeroReason: health.savedZeroReason,
      status: health.status,
      prevConsecutiveSavedZero,
      candidatesFetched: health.candidatesFetched,
      freshUniqueCandidates: health.freshUniqueCandidates,
    });
    health.consecutiveSavedZeroCycles = verdict.consecutiveSavedZeroCycles;
    health.monitorVerdict = verdict.verdict;
    health.monitorReason = verdict.reason;
    if (verdict.savedZeroReason) health.savedZeroReason = verdict.savedZeroReason;
    if (verdict.verdict === "failed") {
      health.status = "error";
      console.error(
        `MONITOR_VERDICT=failed reason=${verdict.reason} consecutiveSavedZero=${verdict.consecutiveSavedZeroCycles} saved=0`,
      );
    } else {
      console.log(
        `MONITOR_VERDICT=${verdict.verdict} reason=${verdict.reason} saved=${health.articlesSaved} consecutiveSavedZero=${verdict.consecutiveSavedZeroCycles}`,
      );
    }
    // NOTE: no `return` in finally — it would swallow a fatal throw and
    // report the cycle as success to the workflow loop.
    if (!firestoreQuotaExhausted) {
      await saveAiQuotaState(db);
      try {
        await healthRef.set(
          {
            ...health,
            updatedAt: FieldValue.serverTimestamp(),
          },
          { merge: true }
        );
      } catch (healthErr) {
        console.warn(`⚠ Failed writing meta/health: ${sanitizeErrorMessage(healthErr)}`);
      }
    }
  }
}

main().catch((err) => {
  console.error("FATAL:", err);
  process.exit(1);
});
