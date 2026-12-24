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
  remediateExistingArticlesImages,
  unwrapProxyOrRedirectUrl,
} from "./image-utils.mjs";

// ---------------------------------------------------------------------------
// Configuration (ALL secrets come strictly from GitHub Actions Secrets / env)
// ---------------------------------------------------------------------------
const GEMINI_API_KEY = process.env.GEMINI_API_KEY || "";
const GROQ_API_KEY = (process.env.GROQ_API_KEY || "").trim();
const GROQ_MODEL = (process.env.GROQ_MODEL || "llama-3.3-70b-versatile").trim();
const GROQ_TIMEOUT_MS = Number(process.env.GROQ_TIMEOUT_MS || "45000");
const FIREBASE_SERVICE_ACCOUNT = process.env.FIREBASE_SERVICE_ACCOUNT || "";
const DATABASE_ID =
  process.env.FIREBASE_DATABASE_ID ||
  "ai-studio-android-aipulse-270afc62-1d29-4fbc-8d37-08b336efbfcc";
const DEFAULT_DAILY_PUSH_LIMIT = Number(process.env.DAILY_PUSH_LIMIT || "300");
const MAX_NEW_PER_RUN = Number(process.env.MAX_NEW_PER_RUN || "8");
const FEED_TIMEOUT_MS = Number(process.env.FEED_TIMEOUT_MS || "10000");
const GEMINI_TIMEOUT_MS = Number(process.env.GEMINI_TIMEOUT_MS || "45000");
const MAX_ARTICLE_AGE_MS = 7 * 24 * 60 * 60 * 1000;
const MAX_FUTURE_SKEW_MS = 15 * 60 * 1000;
const IMAGE_CHECK_TIMEOUT_MS = Number(process.env.IMAGE_CHECK_TIMEOUT_MS || "5000");
const MAINTENANCE_INTERVAL_MS = 6 * 60 * 60 * 1000; // Every 6 hours (Spark low-quota)
const MAINTENANCE_BATCH_LIMIT = 60;
const MAINTENANCE_IMAGE_CHECKS_MAX = 12;
const MAINTENANCE_VIDEO_BACKFILL_MAX = 8;
const IMAGE_AUDIT_SCAN_LIMIT = 300;
const IMAGE_AUDIT_MAX_REPLACEMENTS_PER_RUN = 20;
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
  { name: "Microsoft AI", url: "https://blogs.microsoft.com/ai/feed/", defaultCategory: "models" },
  { name: "AWS Machine Learning", url: "https://aws.amazon.com/blogs/machine-learning/feed/", defaultCategory: "tools" },
  { name: "arXiv CS.AI", url: "https://export.arxiv.org/rss/cs.AI", defaultCategory: "models" },
  { name: "arXiv CS.CL", url: "https://export.arxiv.org/rss/cs.CL", defaultCategory: "models" },
  { name: "Show HN AI", url: "https://hnrss.org/show?q=AI+OR+LLM+OR+Claude+OR+Gemini", defaultCategory: "tools" },
  { name: "Product Hunt", url: "https://www.producthunt.com/feed", defaultCategory: "tools" },
  { name: "MarkTechPost", url: "https://www.marktechpost.com/feed/", defaultCategory: "ai" },
  { name: "Google News Benchmarks", url: "https://news.google.com/rss/search?q=Anthropic%20OR%20DeepMind%20OR%20OpenAI%20release%20OR%20benchmark%20when%3A12h&hl=en-US&gl=US&ceid=US%3Aen", defaultCategory: "models" },
];

const ALLOWED_CATEGORIES = new Set([
  "ai",
  "models",
  "tools",
  "hardware",
  "security",
  "wonder",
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
async function resolveGoogleNewsRedirectIfNeeded(candidateUrl) {
  try {
    const parsed = new URL(candidateUrl);
    if (!parsed.hostname.toLowerCase().endsWith("news.google.com")) {
      return candidateUrl;
    }
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 4500);
    try {
      const res = await fetch(candidateUrl, {
        method: "GET",
        redirect: "follow",
        signal: controller.signal,
        headers: {
          "User-Agent": "Mozilla/5.0 (compatible; AI-Pulse-Reader/1.0)",
          Accept: "text/html,application/xhtml+xml",
        },
      });
      if (res.body && typeof res.body.cancel === "function") {
        res.body.cancel().catch(() => {});
      }
      const resolved = normalizeUrl(res.url || "");
      if (resolved && !resolved.includes("news.google.com")) {
        return resolved;
      }
    } finally {
      clearTimeout(timer);
    }
  } catch {
    // Keep current canonical URL if redirect probe fails
  }
  return candidateUrl;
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
    const rawText = await res.text();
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

async function fetchImageCandidatesFromPage(pageUrl, timeoutMs = 6000) {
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
    const html = (await res.text()).slice(0, 180000);
    return extractRankedImageCandidatesFromHtml(html, res.url || pageUrl);
  } catch {
    return [];
  } finally {
    clearTimeout(timer);
  }
}

async function fetchArticlePageMetadata(articleUrl) {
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
    if (!res.ok) return { imageUrl: "", imageCandidates: [], sameSiteLinks: [], youtubeVideoId: "", finalUrl };
    const contentType = res.headers.get("content-type") || "";
    if (!contentType.includes("text/html")) {
      return { imageUrl: "", imageCandidates: [], sameSiteLinks: [], youtubeVideoId: "", finalUrl };
    }

    // Read bounded chunk to stay fast & light while capturing JSON-LD and body <img>/srcset
    const html = (await res.text()).slice(0, 180000);
    const effectiveBase = finalUrl || articleUrl;
    const imageCandidates = extractRankedImageCandidatesFromHtml(html, effectiveBase);
    const sameSiteLinks = extractSameSiteRelatedLinks(html, effectiveBase, 2);
    const imageUrl = imageCandidates[0]?.url || "";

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
    return { imageUrl, imageCandidates, sameSiteLinks, youtubeVideoId, finalUrl };
  } catch {
    return { imageUrl: "", imageCandidates: [], sameSiteLinks: [], youtubeVideoId: "", finalUrl: "" };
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
        const xml = await res.text();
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
  if (!imageUrl) {
    return { ok: false, reason: "invalid_image_url" };
  }
  return { ok: true, reason: null };
}

function serializeFingerprintForIndex(item) {
  const fp = buildStoryFingerprint(item);
  return {
    id: String(item.id || "").slice(0, 48),
    title: sanitizeReaderAddressing(String(item.title || item.rawTitle || "")).slice(0, 180),
    sourceTitle: String(item.sourceTitle || item.rawTitle || "").slice(0, 180),
    summary: sanitizeReaderAddressing(String(item.summary || item.rawSnippet || "")).slice(0, 180),
    sourceUrl: fp.urlKey.slice(0, 260),
    imageKey: fp.imageKey.slice(0, 200),
    storyKey: fp.storyKey.slice(0, 120),
    publishedAtMs: Number(item.publishedAtMs || 0),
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

    console.log(
      `Maintenance: scanned ${docs.length}, deleted ${duplicatesDeleted} dupes, backfilled ${imagesBackfilled} images, repaired ${fieldsRepaired} docs.`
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
  const rootRef = db.collection("meta").doc("imageRegistry");
  let rootData = {};
  try {
    const snap = await rootRef.get();
    if (snap.exists) rootData = snap.data() || {};
  } catch {
    // non-fatal
  }

  const needsSeed = !rootData.seeded;
  const shouldAudit =
    forceAudit ||
    needsSeed ||
    Number(rootData.lastAuditRemaining || 0) > 0 ||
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
        return await fetchImageCandidatesFromPage(data.sourceUrl, 6000);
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
    health.imageAuditRemaining = stats.imageAuditRemaining;
    health.imagesBackfilled += stats.imageAuditReplacedSource + stats.imageAuditReplacedFallback;

    await rootRef.set(
      {
        seeded: true,
        lastAuditAtMs: Date.now(),
        lastAuditChecked: stats.imageAuditChecked,
        lastAuditDuplicates: stats.imageAuditDuplicates,
        lastAuditReplacedSource: stats.imageAuditReplacedSource,
        lastAuditReplacedFallback: stats.imageAuditReplacedFallback,
        lastAuditRemaining: stats.imageAuditRemaining,
        olderCursorMs: Number(rootData.olderCursorMs || 0),
        updatedAtMs: Date.now(),
      },
      { merge: true }
    );

    console.log(
      `Image audit: checked ${stats.imageAuditChecked}, dupes ${stats.imageAuditDuplicates}, ` +
        `replacedSource ${stats.imageAuditReplacedSource}, replacedFallback ${stats.imageAuditReplacedFallback}, ` +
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
  return JSON.parse(trimmed.slice(start, end + 1));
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
  };
}

function buildEditorialPrompt(items) {
  const inputPayload = items.map((item, idx) => ({
    index: idx,
    sourceName: item.sourceName,
    defaultCategory: item.defaultCategory,
    title: item.rawTitle,
    snippet: item.rawSnippet.slice(0, 700),
    url: item.sourceUrl,
    consensusSourceCount: item.consensus?.independentSources?.length || 1,
    consensusSources: item.consensus?.hasBroadConsensus ? item.consensus.independentSources : [],
    consensusSnippets: item.consensus?.hasBroadConsensus ? item.consensus.snippets : [],
  }));

  return `אתה עורך החדשות הטכנולוגי של "AI Pulse" המיועד לקהל הקוראים הרחב בישראל ולקוראים מתחילים שרוצים להבין טכנולוגיה ובינה מלאכותית מאפס.
קבל רשימת כתבות אמיתיות מ-RSS. עבור כל כתבה החזר אובייקט ב-JSON בלבד (מערך JSON תקין, ללא טקסט מסביב).

כללים קריטיים:
1. אל תמציא עובדות! התבסס אך ורק על הכותרת והתקציר שסופקו.
2. תרגם/כתוב בעברית טבעית, ברורה ופשוטה הפונה לקהל הקוראים הכללי. אסור בהחלט לפנות לאדם מסוים או לשם פרטי (כגון "דודי", "למה זה שווה לדודי" או "בשבילך, דודי"). השתמש תמיד בניסוח ניטרלי לכל הקוראים כגון "למה זה חשוב" או "מה זה אומר למשתמשים".
3. קטגוריה (category) חייבת להיות אחת מתוך: "ai", "models", "tools", "hardware", "security", "wonder".
   - השתמש ב-"wonder" (דברים יפים) לסיפורים מעוררי השראה, מדע, חלל, רובוטיקה מדהימה או פריצות דרך מפתיעות.
4. חשיבות (importance): מספר שלם בין 1 ל-10. תן 8-10 רק לחדשות באמת גדולות וחשובות (השקת מודל משמעותי, כלי מפתח מרכזי, פריצת דרך אמיתית).
5. סיווג מדויק (בוליאני):
   - "isNewModel": true רק אם הכתבה מכריזה על מודל AI חדש או גרסה חדשה של מודל.
   - "isNewTool": true רק אם הכתבה מציגה כלי/סוכן/פלטפורמה חדשה למפתחים או למשתמשים.
   - "isResearch": true רק אם זה מחקר מדעי, מאמר אקדמי, arXiv או בנצ'מרק טכני.
   - "isBeautiful": true רק אם זה סיפור מעורר השראה/מדע/חלל/רובוטיקה מופלאה.
6. סיכום קצר (summary): 1-2 משפטים תמציתיים (עד 190 תווים).
7. גוף הכתבה (bodyMarkdown): 3-4 פסקאות קצרות בפורמט Markdown עם כותרות משנה (### למה זה חשוב / ### מה זה אומר למשתמשים) שמסבירות מה קרה ולמה זה חשוב לכל קורא. הפרידו בין עובדות לפרשנות.
8. מושגים טכניים (terms): רשימה של 2-4 מושגים טכניים שמופיעים בכתבה עם הסבר פשוט מאפס בעברית (כל אובייקט: {"term": "...", "simple": "..."}).
9. קונצנזוס של מקורות מרובים ("מה אומרים על זה"):
   - רק אם consensusSourceCount >= 3 ו-consensusSnippets אינו ריק:
     סכם בקצרה בעברית (עד 240 תווים ב-opinionSummary) מה ההתרשמות/התגובה הכללית של התעשייה והקהילה על בסיס consensusSnippets בלבד, קבע opinionSentiment ("positive" | "negative" | "mixed"), ורשום את שמות המקורות ב-opinionSources.
   - אם consensusSourceCount < 3 או consensusSnippets ריק: חובה להשאיר opinionSummary="", opinionSentiment="", opinionSources=[]. אסור להמציא דעות!
10. זמן קריאה (readTimeMinutes): 1 עד 4.

סכמת הפלט לכל איבר במערך:
{
  "index": number,
  "title": string,
  "summary": string,
  "bodyMarkdown": string,
  "category": "ai" | "models" | "tools" | "hardware" | "security" | "wonder",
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

async function callGroqBatch(items, prompt) {
  if (!GROQ_API_KEY) {
    throw new Error("GROQ_API_KEY is not configured.");
  }
  const groqPrompt = `${prompt}\n\nחשוב לפורמט JSON: החזר אובייקט JSON יחיד בלבד בצורה {"articles": [ ... ]} שבו המערך articles מכיל את כל הכתבות לפי הסכמה שלמעלה.`;
  for (let attempt = 1; attempt <= 2; attempt++) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), GROQ_TIMEOUT_MS);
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
          temperature: 0.2,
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
      if (res.status === 429 || res.status === 503) {
        const waitMs = attempt * 4000;
        console.warn(`Groq ${GROQ_MODEL} returned ${res.status}, retrying in ${waitMs}ms...`);
        await new Promise((r) => setTimeout(r, waitMs));
        continue;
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
      const parsedObj = JSON.parse(trimmed);
      const articlesArray = Array.isArray(parsedObj)
        ? parsedObj
        : Array.isArray(parsedObj?.articles)
          ? parsedObj.articles
          : null;
      if (!Array.isArray(articlesArray)) {
        throw new Error("Groq JSON output did not contain an articles array");
      }
      return { results: articlesArray, modelUsed: GROQ_MODEL, providerUsed: "groq" };
    } catch (err) {
      console.warn(`Groq attempt ${attempt} failed: ${sanitizeErrorMessage(err)}`);
      if (attempt === 2) throw err;
      await new Promise((r) => setTimeout(r, attempt * 2500));
    } finally {
      clearTimeout(timer);
    }
  }
  throw new Error("Groq fallback failed.");
}

async function callGeminiBatch(items) {
  const prompt = buildEditorialPrompt(items);
  let lastGeminiError = null;

  for (const model of GEMINI_MODELS) {
    for (let attempt = 1; attempt <= 3; attempt++) {
      try {
        const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent?key=${encodeURIComponent(GEMINI_API_KEY)}`;
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), GEMINI_TIMEOUT_MS);
        let res;
        try {
          res = await fetch(endpoint, {
            method: "POST",
            signal: controller.signal,
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({
              contents: [{ role: "user", parts: [{ text: prompt }] }],
              generationConfig: {
                temperature: 0.2,
                responseMimeType: "application/json",
              },
            }),
          });
        } finally {
          clearTimeout(timer);
        }

        if (res.status === 429 || res.status === 503) {
          const waitMs = attempt * 4000;
          console.warn(`Gemini ${model} returned ${res.status}, retrying in ${waitMs}ms...`);
          await new Promise((r) => setTimeout(r, waitMs));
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
        if (attempt === 3) break;
        await new Promise((r) => setTimeout(r, attempt * 2500));
      }
    }
  }

  // Optional backup provider: Groq (ONLY if GROQ_API_KEY secret is set)
  if (GROQ_API_KEY) {
    console.warn("All Gemini models failed; falling back to Groq backup API...");
    return await callGroqBatch(items, prompt);
  }

  throw lastGeminiError || new Error("All Gemini models failed for batch processing.");
}

// ---------------------------------------------------------------------------
// Main Pipeline
// ---------------------------------------------------------------------------
async function main() {
  console.log(`Starting AI Pulse RSS run (DB: ${DATABASE_ID})`);
  const runStartMs = Date.now();
  const { dateKey: runDateKey, dateLabel: runDateLabel, timeLabel: runTimeLabel } =
    getIsraelDateParts(new Date(runStartMs));
  const healthRef = db.collection("meta").doc("health");
  const statsRef = db.collection("meta").doc(`notif_stats_${runDateKey}`);

  let prevMaintenanceAtMs = 0;
  try {
    const prevHealthSnap = await healthRef.get();
    if (prevHealthSnap.exists) {
      prevMaintenanceAtMs = Number(prevHealthSnap.data()?.lastMaintenanceAtMs || 0);
    }
  } catch (err) {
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
    imageAuditRemaining: 0,
    fieldsRepaired: 0,
    duplicatesPrevented: 0,
    duplicatesDeleted: 0,
    geminiModelUsed: "",
    aiProviderUsed: "",
    groqConfigured: Boolean(GROQ_API_KEY),
    sentToday: 0,
    dailyPushLimit: DEFAULT_DAILY_PUSH_LIMIT,
    lastMaintenanceAtMs: prevMaintenanceAtMs,
    recentErrors: [],
  };

  const pushError = (msg) => {
    const safe = sanitizeErrorMessage(msg);
    if (safe && health.recentErrors.length < MAX_RECENT_ERRORS) {
      health.recentErrors.push(safe);
    }
  };

  try {
    const cleanup = await cleanupDuplicatesAndImages(db);
    health.duplicatesDeleted += cleanup.deleted;
    health.imagesBackfilled += cleanup.backfilled;

    if (!cleanup.personalRefCleanupDone) {
      health.fieldsRepaired += await cleanupPersonalReferencesOnce(db, cleanup);
    }

    const shouldRunPeriodicMaint = runStartMs - prevMaintenanceAtMs >= MAINTENANCE_INTERVAL_MS;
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
    await runImageRegistryAndAudit(db, imageRegistry, health, { forceAudit: shouldRunPeriodicMaint });

    const fetched = [];
    const nowMs = Date.now();

    for (const feed of FEEDS) {
      try {
        const parsed = await fetchAndParseFeed(feed);
        const topItems = (parsed.items || []).slice(0, 10);
        for (const item of topItems) {
          const rawLink = item.link || item.guid || "";
          const sourceUrl = normalizeUrl(rawLink);
          if (!sourceUrl) continue; // Strict: ONLY valid https:// URLs

          const { rawTitle, sourceName } = extractSourceAndTitle(item, feed.name);
          if (!rawTitle || rawTitle.length < 6) continue;

          const rawSnippet = stripHtml(
            item.contentSnippet || item.summary || item.content || ""
          );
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

          const rssImageCandidates = extractRssImageCandidates(item, sourceUrl);
          const rssImageUrl = rssImageCandidates[0]?.url || "";
          const rssYt = extractRssYouTubeVideo(item);
          const candidateObj = {
            id: docIdForUrl(sourceUrl),
            sourceName,
            isAggregatorFeed: feed.name.startsWith("Google News") || feed.name === "Hacker News" || feed.name === "Show HN AI",
            defaultCategory: feed.defaultCategory,
            sourceUrl,
            rawTitle,
            sourceTitle: rawTitle,
            rawSnippet,
            rssImageUrl,
            rssImageCandidates,
            rssYouTubeVideoId: rssYt.videoId,
            rssVideoDurationSec: rssYt.durationSec,
            publishedAtMs,
          };
          candidateObj.fp = buildStoryFingerprint(candidateObj);
          fetched.push(candidateObj);
        }
        health.healthyFeeds++;
        console.log(`✓ Feed ${feed.name}: scanned`);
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

    if (health.failedFeeds === FEEDS.length) {
      health.status = "error";
      throw new Error(`All ${FEEDS.length} RSS feeds failed.`);
    }
    if (health.failedFeeds > 0) {
      health.status = "degraded";
    }

    // Rank candidates: prefer direct primary outlets + newest timestamp so best source wins story clustering
    const sortedCandidates = [...fetched].sort((a, b) => {
      const aDirect = a.isAggregatorFeed ? 0 : 1;
      const bDirect = b.isAggregatorFeed ? 0 : 1;
      if (aDirect !== bDirect) return bDirect - aDirect;
      return b.publishedAtMs - a.publishedAtMs;
    });

    // Multi-signal same-story clustering BEFORE Gemini (do NOT drop unique stories just because a publisher reused a default og:image)
    const runUnique = [];
    for (const item of sortedCandidates) {
      const dupInRun = runUnique.some((existing) => isSameStory(item.fp, existing.fp, { matchImage: false }));
      if (dupInRun) {
        health.duplicatesPrevented++;
        continue;
      }
      const dupInDb =
        cleanup.knownIds.has(item.id) ||
        cleanup.keptTitles.some((t) => isSameStory(item.fp, buildStoryFingerprint({ title: t }), { matchImage: false })) ||
        cleanup.recentFingerprints.some((knownFp) => isSameStory(item.fp, knownFp, { matchImage: false }));
      if (dupInDb) {
        health.duplicatesPrevented++;
        continue;
      }
      runUnique.push(item);
    }

    // Re-sort genuinely unique candidates newest-first and resolve any remaining Google News wrapper URLs
    runUnique.sort((a, b) => b.publishedAtMs - a.publishedAtMs);
    const candidateShortlist = runUnique.slice(0, MAX_NEW_PER_RUN * 2);
    await Promise.all(
      candidateShortlist.map(async (item) => {
        if (item.sourceUrl.includes("news.google.com")) {
          const resolved = await resolveGoogleNewsRedirectIfNeeded(item.sourceUrl);
          if (resolved && resolved !== item.sourceUrl) {
            item.sourceUrl = resolved;
            item.id = docIdForUrl(resolved);
            item.fp = buildStoryFingerprint(item);
          }
        }
      })
    );

    // Re-verify uniqueness after resolving Google News redirects; MAX_NEW_PER_RUN=8 is a CEILING, never a target!
    const newItems = [];
    for (const item of candidateShortlist) {
      const dupKnown =
        cleanup.knownIds.has(item.id) ||
        cleanup.recentFingerprints.some((knownFp) => isSameStory(item.fp, knownFp)) ||
        newItems.some((picked) => isSameStory(item.fp, picked.fp));
      if (dupKnown) {
        health.duplicatesPrevented++;
        continue;
      }
      newItems.push(item);
      if (newItems.length >= MAX_NEW_PER_RUN) break;
    }

    console.log(
      `Quality gate: selected ${newItems.length}/${MAX_NEW_PER_RUN} genuinely fresh & unique articles ` +
        `(prevented ${health.duplicatesPrevented} duplicates before AI; zero quota padding).`
    );

    // Read current daily push counter for health reporting
    const statsSnapInitial = await statsRef.get();
    let sentToday = statsSnapInitial.exists ? Number(statsSnapInitial.data()?.sentCount || 0) : 0;
    if (!Number.isFinite(sentToday) || sentToday < 0) sentToday = 0;
    let lastPushAtMs = statsSnapInitial.exists ? Number(statsSnapInitial.data()?.lastPushAtMs || 0) : 0;
    if (!Number.isFinite(lastPushAtMs) || lastPushAtMs < 0) lastPushAtMs = 0;
    health.sentToday = sentToday;

    if (newItems.length === 0) {
      console.log("No genuinely fresh unique AI/tech articles found this run (0 published, no padding). Done.");
      return;
    }

    // Fetch page metadata (og:image + canonical redirect URL + embedded YouTube), consensus, and YouTube catalog in parallel
    const youtubeCatalog = await youtubeCatalogPromise;
    await Promise.all(
      newItems.map(async (item) => {
        const [pageMeta, consensus] = await Promise.all([
          fetchArticlePageMetadata(item.sourceUrl),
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
        item.imageUrl = combinedCandidates[0]?.url || "";
        item.imageKey = normalizeImageKey(item.imageUrl);
        item.imageCredit = item.imageUrl ? `תמונה: ${item.sourceName}` : "";
        item.consensus = consensus;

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
    for (const item of newItems) {
      const collidesPostMeta =
        cleanup.knownIds.has(item.id) ||
        cleanup.recentFingerprints.some((kfp) => isSameStory(item.fp, kfp, { matchImage: false })) ||
        filteredForAi.some(
          (kept) =>
            kept.id === item.id ||
            isSameStory(item.fp, kept.fp, { matchImage: false })
        );
      if (collidesPostMeta) {
        health.duplicatesPrevented++;
        continue;
      }
      filteredForAi.push(item);
    }

    if (filteredForAi.length === 0) {
      console.log("All shortlisted articles collapsed into duplicates after canonical URL/image resolution. Done.");
      return;
    }

    // ONE batched AI request (Gemini primary -> optional Groq backup if GROQ_API_KEY is set)
    const { results: aiResults, modelUsed, providerUsed } = await callGeminiBatch(filteredForAi);
    health.geminiModelUsed = modelUsed;
    health.aiProviderUsed = providerUsed || "gemini";
    const byIndex = new Map();
    for (const entry of aiResults) {
      if (typeof entry?.index === "number") {
        byIndex.set(entry.index, entry);
      }
    }

    // Validate & save verified articles to Firestore (with post-translation dedup check)
    const savedForPush = [];
    const savedFps = [];
    // BUG FIX: cleanup returns `knownImageKeys` (Set), NOT `cleanup.imageKeys`!
    const usedImageKeysInRun = new Set(cleanup.knownImageKeys || []);
    const usedImageIdentitiesInRun = new Set(
      [...usedImageKeysInRun].map((k) => imageIdentityForKey(k)).filter(Boolean)
    );
    const saveNowMs = Date.now();
    for (let i = 0; i < filteredForAi.length; i++) {
      const src = filteredForAi[i];
      const ai = byIndex.get(i);
      if (!ai || !src.sourceUrl.startsWith("https://")) continue;

      const category = ALLOWED_CATEGORIES.has(ai.category)
        ? ai.category
        : src.defaultCategory;
      const importance = Math.max(1, Math.min(10, Math.round(Number(ai.importance) || 5)));
      const readTimeMinutes = Math.max(1, Math.min(10, Math.round(Number(ai.readTimeMinutes) || 2)));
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
        savedFps.some((fp) => isSameStory(preImgFp, fp, { matchImage: false })) ||
        cleanup.keptTitles.some((t) => isSameStory(preImgFp, buildStoryFingerprint({ title: t }), { matchImage: false })) ||
        cleanup.recentFingerprints.some((fp) => isSameStory(preImgFp, fp, { matchImage: false }));
      if (dupAfterAi) {
        health.duplicatesPrevented++;
        console.log(`↷ Post-AI same-story duplicate suppressed: ${aiTitle}`);
        continue;
      }

      // Allocate a GLOBALLY UNIQUE primary image (source -> same-site -> Wikimedia/Openverse)
      // AND a DISTINCT registered fallbackImageUrl via the permanent sharded Firestore registry.
      const allocatedImgs = await allocateArticleImages({
        articleId: src.id,
        title: src.rawTitle || aiTitle,
        summary: src.rawSnippet || aiSummary,
        category,
        sourceName: src.sourceName,
        sourceCandidates: src.imageCandidates || (src.imageUrl ? [{ url: src.imageUrl }] : []),
        registry: imageRegistry,
        usedIdentitiesInRun: usedImageIdentitiesInRun,
        usedKeysInRun: usedImageKeysInRun,
        fetchSameSiteCandidatesFn: async () => {
          const extra = [];
          for (const link of (src.sameSiteLinks || []).slice(0, 2)) {
            const cands = await fetchImageCandidatesFromPage(link, 5000);
            extra.push(...cands);
          }
          return extra;
        },
        timeoutMs: IMAGE_CHECK_TIMEOUT_MS,
      });

      const finalImageUrl = allocatedImgs.imageUrl;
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
        imageIdentity: allocatedImgs.imageIdentity,
        imageOrigin: allocatedImgs.imageOrigin,
        imageCredit: allocatedImgs.imageCredit,
        imageLicense: allocatedImgs.imageLicense,
        fallbackImageUrl: allocatedImgs.fallbackImageUrl,
        fallbackImageIdentity: allocatedImgs.fallbackImageIdentity,
        fallbackImageCredit: allocatedImgs.fallbackImageCredit,
        fallbackImageLicense: allocatedImgs.fallbackImageLicense,
        readTimeMinutes,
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
        console.log(`✓ Saved article [${importance}/10][${category}]: ${docData.title}`);
        savedForPush.push({ id: src.id, ...docData });
        savedFps.push(postAiFp);
      } catch (err) {
        if (err?.code === 6 || /ALREADY_EXISTS/i.test(err?.message || "")) {
          health.duplicatesPrevented++;
          console.log(`↷ Article ${src.id} already exists, skipping duplicate write/push.`);
          continue;
        }
        throw err;
      }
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
        if (article.imageUrl && article.imageUrl.startsWith("https://")) {
          notificationPayload.imageUrl = article.imageUrl;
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

        pushedIdsInRun.add(article.id);
        await db.collection("articles").doc(article.id).update({ notified: true });
        sentToday += 1;
        pushesSentThisRun += 1;
        lastPushAtMs = Date.now();
        health.sentToday = sentToday;
        await statsRef.set(
          {
            sentCount: sentToday,
            lastPushAtMs,
            updatedAt: FieldValue.serverTimestamp(),
          },
          { merge: true }
        );
        console.log(`✓ Sent FCM push to topic '${topic}' for: ${article.title}`);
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

main().catch((err) => {
  console.error("FATAL:", err);
  process.exit(1);
});
