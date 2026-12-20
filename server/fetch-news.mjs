import crypto from "node:crypto";
import { initializeApp, cert } from "firebase-admin/app";
import { getFirestore, FieldValue } from "firebase-admin/firestore";
import { getMessaging } from "firebase-admin/messaging";
import Parser from "rss-parser";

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
const MAINTENANCE_BATCH_LIMIT = 50;
const MAINTENANCE_IMAGE_CHECKS_MAX = 12;
const TITLE_INDEX_MAX_TITLES = 500;
const TITLE_INDEX_MAX_IDS = 1000;
const MAX_RECENT_ERRORS = 10;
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
// Helpers
// ---------------------------------------------------------------------------
function normalizeUrl(raw) {
  if (!raw || typeof raw !== "string") return null;
  try {
    const parsed = new URL(raw.trim());
    if (parsed.protocol !== "https:") return null;
    parsed.hostname = parsed.hostname.toLowerCase();
    parsed.hash = "";
    // Drop common tracking parameters
    for (const key of [...parsed.searchParams.keys()]) {
      const k = key.toLowerCase();
      if (
        k.startsWith("utm_") ||
        k === "ref" ||
        k === "ref_src" ||
        k === "fbclid" ||
        k === "gclid" ||
        k === "mc_cid" ||
        k === "mc_eid" ||
        k === "igshid" ||
        k === "si" ||
        k === "ved" ||
        k === "usg" ||
        k === "oc"
      ) {
        parsed.searchParams.delete(key);
      }
    }
    parsed.searchParams.sort();
    return parsed.toString().replace(/\/$/, "");
  } catch {
    return null;
  }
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

function docIdForUrl(url) {
  return crypto.createHash("sha256").update(url).digest("hex").slice(0, 32);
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
  const candidates = [];
  if (item.enclosure?.url) candidates.push(item.enclosure.url);
  if (Array.isArray(item.mediaContent)) {
    for (const mc of item.mediaContent) {
      if (mc?.$?.url) candidates.push(mc.$.url);
    }
  }
  if (Array.isArray(item.mediaThumbnail)) {
    for (const mt of item.mediaThumbnail) {
      if (mt?.$?.url) candidates.push(mt.$.url);
    }
  }
  const html = `${item.contentEncoded || ""} ${item.content || ""}`;
  const imgMatch = html.match(/<img[^>]+src=["'](https:\/\/[^"']+)["']/i);
  if (imgMatch?.[1]) candidates.push(imgMatch[1]);

  for (const url of candidates) {
    const clean = normalizeHttpsImage(url);
    if (clean) return clean;
  }
  return "";
}

function normalizeHttpsImage(raw) {
  if (!raw || typeof raw !== "string") return "";
  try {
    const u = new URL(raw.trim());
    if (u.protocol !== "https:") return "";
    if (/\.(svg|ico)(\?|$)/i.test(u.pathname)) return "";
    if (/tracking|pixel|1x1|blank\.gif/i.test(u.href)) return "";
    return u.toString();
  } catch {
    return "";
  }
}

async function fetchOgImage(articleUrl) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 7000);
  try {
    const res = await fetch(articleUrl, {
      method: "GET",
      redirect: "follow",
      signal: controller.signal,
      headers: {
        "User-Agent": "Mozilla/5.0 (compatible; AI-Pulse-Reader/1.0)",
        Accept: "text/html,application/xhtml+xml",
      },
    });
    if (!res.ok) return "";
    const contentType = res.headers.get("content-type") || "";
    if (!contentType.includes("text/html")) return "";

    // Read only head chunk to stay fast & light
    const html = (await res.text()).slice(0, 60000);
    const patterns = [
      /<meta[^>]+property=["']og:image["'][^>]+content=["']([^"']+)["']/i,
      /<meta[^>]+content=["']([^"']+)["'][^>]+property=["']og:image["']/i,
      /<meta[^>]+name=["']twitter:image["'][^>]+content=["']([^"']+)["']/i,
      /<meta[^>]+content=["']([^"']+)["'][^>]+name=["']twitter:image["']/i,
    ];
    for (const regex of patterns) {
      const match = html.match(regex);
      if (match?.[1]) {
        const resolved = match[1].startsWith("http")
          ? match[1]
          : new URL(match[1], articleUrl).toString();
        const valid = normalizeHttpsImage(resolved);
        if (valid) return valid;
      }
    }
    return "";
  } catch {
    return "";
  } finally {
    clearTimeout(timer);
  }
}

function normalizeTitle(t) { return String(t || "").toLowerCase().replace(/[^\p{L}\p{N} ]+/gu, " ").replace(/\s+/g, " ").trim(); }
function titleSimilarity(a, b) { const A = new Set(normalizeTitle(a).split(" ").filter((w) => w.length > 2)); const B = new Set(normalizeTitle(b).split(" ").filter((w) => w.length > 2)); if (!A.size || !B.size) return 0; let inter = 0; for (const w of A) if (B.has(w)) inter++; return inter / (A.size + B.size - inter); }
function isSimilarTitle(a, b) { return normalizeTitle(a) === normalizeTitle(b) || titleSimilarity(a, b) >= 0.72; }
const RELEVANCE_RE = /(\bai\b|artificial intelligence|machine learning|deep learning|chatgpt|openai|anthropic|claude|gemini|deepmind|llm|large language model|generative|neural|robot|chip|gpu|nvidia|semiconductor|quantum|cyber|cybersecurity|software|hardware|developer|coding|open source|agent|data center|cloud|google|apple|microsoft|meta|amazon|tesla|spacex|technology|startup|smartphone|iphone|android|בינה מלאכותית|מודל|קלוד|ג['׳]?מיני|אופן אי איי|אנבידיה|טכנולוגיה|הייטק|סטארטאפ|רובוט|שבב|מעבד|מחשב|סייבר|אבטחת מידע|תוכנה|חומרה|תכנות|פיתוח|קוד|ענן|אפליקציה|גוגל|אפל|מיקרוסופט|אמזון)/i;
function isRelevant(item) {
  // Check ONLY title + snippet (never feed.name, which falsely matches general news in tech feeds)
  return RELEVANCE_RE.test(`${item.title || ""} ${item.snippet || ""}`);
}
const FALLBACK_IMAGES = { ai: "https://images.unsplash.com/photo-1677442136019-21780ecad995?auto=format&fit=crop&w=1200&q=80", models: "https://images.unsplash.com/photo-1620712943543-bcc4688e7485?auto=format&fit=crop&w=1200&q=80", tools: "https://images.unsplash.com/photo-1551288049-bebda4e38f71?auto=format&fit=crop&w=1200&q=80", hardware: "https://images.unsplash.com/photo-1518770660439-4636190af475?auto=format&fit=crop&w=1200&q=80", security: "https://images.unsplash.com/photo-1563986768609-322da13575f3?auto=format&fit=crop&w=1200&q=80", wonder: "https://images.unsplash.com/photo-1446776811953-b23d57bd21aa?auto=format&fit=crop&w=1200&q=80" };
function fallbackImage(category) { return FALLBACK_IMAGES[category] || FALLBACK_IMAGES.ai; }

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
  const normalized = normalizeHttpsImage(rawUrl);
  if (!normalized) return false;
  const checkRequest = async (method, extraHeaders = {}) => {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), IMAGE_CHECK_TIMEOUT_MS);
    try {
      const res = await fetch(normalized, {
        method,
        redirect: "follow",
        signal: controller.signal,
        headers: {
          "User-Agent": "Mozilla/5.0 (compatible; AI-Pulse-Image-Check/1.0)",
          ...extraHeaders,
        },
      });
      const ct = (res.headers.get("content-type") || "").toLowerCase();
      // Abort body download immediately for GET range requests
      if (res.body && typeof res.body.cancel === "function") {
        res.body.cancel().catch(() => {});
      }
      return { ok: res.ok, status: res.status, contentType: ct };
    } finally {
      clearTimeout(timer);
    }
  };
  try {
    let info = await checkRequest("HEAD");
    if (info.status === 405 || info.status === 403 || info.status === 501) {
      info = await checkRequest("GET", { Range: "bytes=0-0" });
    }
    if (!info.ok) return false;
    if (!info.contentType.startsWith("image/")) return false;
    if (info.contentType.includes("svg")) return false;
    return true;
  } catch {
    return false;
  }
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

async function cleanupDuplicatesAndImages(db) {
  const indexRef = db.collection("meta").doc("titleIndex");
  const indexSnap = await indexRef.get();
  if (indexSnap.exists && indexSnap.data().cleanupDone) {
    const d = indexSnap.data();
    console.log("Cleanup: already done, using meta/titleIndex (1 read).");
    return {
      keptTitles: (d.titles || []).slice(0, TITLE_INDEX_MAX_TITLES),
      knownIds: new Set((d.ids || []).slice(0, TITLE_INDEX_MAX_IDS)),
      indexRef,
      deleted: 0,
      backfilled: 0,
    };
  }
  const snap = await db.collection("articles").orderBy("publishedAtMs", "desc").limit(300).get();
  const docs = snap.docs.map((d) => ({ id: d.id, ref: d.ref, data: d.data() }));
  const score = (x) => (x.data.imageUrl ? 2 : 0) + ((x.data.bodyMarkdown || "").length > 200 ? 2 : 0) + (x.data.summary ? 1 : 0);
  const sorted = [...docs].sort((a, b) => score(b) - score(a) || (a.data.publishedAtMs || 0) - (b.data.publishedAtMs || 0));
  const kept = []; const dupes = [];
  for (const doc of sorted) { if (kept.some((k) => isSimilarTitle(doc.data.title, k.data.title))) dupes.push(doc); else kept.push(doc); }
  const batch = db.batch(); let backfilled = 0;
  for (const d of dupes) batch.delete(d.ref);
  for (const k of kept) if (!k.data.imageUrl) { batch.update(k.ref, { imageUrl: fallbackImage(k.data.category), imageCredit: "Unsplash" }); backfilled++; }
  if (dupes.length || backfilled) await batch.commit();
  const titles = kept.map((k) => k.data.title).filter(Boolean).slice(0, TITLE_INDEX_MAX_TITLES);
  const ids = kept.map((k) => k.id).slice(0, TITLE_INDEX_MAX_IDS);
  await indexRef.set({ cleanupDone: true, titles, ids, updatedAtMs: Date.now() }, { merge: true });
  console.log(`Cleanup: deleted ${dupes.length} duplicate articles, backfilled images for ${backfilled} articles, wrote meta/titleIndex.`);
  return { keptTitles: titles, knownIds: new Set(ids), indexRef, deleted: dupes.length, backfilled };
}

/**
 * Low-quota periodic self-healing maintenance (runs at most once every 6 hours,
 * scanning only the latest 50 articles). Never deletes unique articles.
 */
async function runPeriodicMaintenance(db, cleanup, statsRef, nowMs) {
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
    const score = (x) =>
      (normalizeHttpsImage(x.data.imageUrl) ? 2 : 0) +
      ((x.data.bodyMarkdown || "").length > 200 ? 2 : 0) +
      (x.data.summary ? 1 : 0);

    // Prefer richer doc (tie-break: keep older doc to preserve notification history)
    const sorted = [...docs].sort(
      (a, b) => score(b) - score(a) || (a.data.publishedAtMs || 0) - (b.data.publishedAtMs || 0)
    );

    const kept = [];
    const seenUrls = new Set();
    const dupes = [];
    for (const doc of sorted) {
      const normUrl = normalizeUrl(doc.data.sourceUrl);
      const isUrlDupe = normUrl && seenUrls.has(normUrl);
      const isTitleDupe = kept.some(
        (k) => doc.data.title && k.data.title && titleSimilarity(doc.data.title, k.data.title) >= 0.85
      );
      if (isUrlDupe || isTitleDupe) {
        dupes.push(doc);
      } else {
        if (normUrl) seenUrls.add(normUrl);
        kept.push(doc);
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
    for (const k of kept) {
      const data = k.data;
      const patch = {};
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
        patch.summary = data.bodyMarkdown.trim().slice(0, 190);
      }
      if (!data.bodyMarkdown && typeof data.summary === "string" && data.summary.trim()) {
        patch.bodyMarkdown = data.summary.trim();
      }

      const curImg = normalizeHttpsImage(data.imageUrl);
      const isFallback = Object.values(FALLBACK_IMAGES).includes(curImg);
      if (!curImg) {
        patch.imageUrl = fallbackImage(validCat);
        patch.imageCredit = "Unsplash";
        imagesBackfilled++;
      } else if (!isFallback && remoteChecks < MAINTENANCE_IMAGE_CHECKS_MAX) {
        remoteChecks++;
        const ok = await verifyImageUrlReachable(curImg);
        if (!ok) {
          patch.imageUrl = fallbackImage(validCat);
          patch.imageCredit = "Unsplash";
          imagesBackfilled++;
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
    const trimmedTitles = [...new Set([...kept.map((k) => k.data.title).filter(Boolean), ...cleanup.keptTitles])]
      .slice(0, TITLE_INDEX_MAX_TITLES);
    const trimmedIds = [...new Set([...kept.map((k) => k.id).filter(Boolean), ...cleanup.knownIds])]
      .slice(0, TITLE_INDEX_MAX_IDS);
    await cleanup.indexRef.set(
      { cleanupDone: true, titles: trimmedTitles, ids: trimmedIds, updatedAtMs: nowMs },
      { merge: true }
    );
    cleanup.keptTitles = trimmedTitles;
    cleanup.knownIds = new Set(trimmedIds);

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

function buildEditorialPrompt(items) {
  const inputPayload = items.map((item, idx) => ({
    index: idx,
    sourceName: item.sourceName,
    defaultCategory: item.defaultCategory,
    title: item.rawTitle,
    snippet: item.rawSnippet.slice(0, 700),
    url: item.sourceUrl,
  }));

  return `אתה עורך החדשות הטכנולוגי של "AI Pulse" המיועד לקורא מתחיל בישראל (דודי) שרוצה להבין טכנולוגיה ובינה מלאכותית מאפס.
קבל רשימת כתבות אמיתיות מ-RSS. עבור כל כתבה החזר אובייקט ב-JSON בלבד (מערך JSON תקין, ללא טקסט מסביב).

כללים קריטיים:
1. אל תמציא עובדות! התבסס אך ורק על הכותרת והתקציר שסופקו.
2. תרגם/כתוב בעברית טבעית, ברורה ופשוטה.
3. קטגוריה (category) חייבת להיות אחת מתוך: "ai", "models", "tools", "hardware", "security", "wonder".
   - השתמש ב-"wonder" (דברים יפים) לסיפורים מעוררי השראה, מדע, חלל, רובוטיקה מדהימה או פריצות דרך מפתיעות.
4. חשיבות (importance): מספר שלם בין 1 ל-10. תן 8-10 רק לחדשות באמת גדולות וחשובות.
5. סיכום קצר (summary): 1-2 משפטים תמציתיים (עד 190 תווים).
6. גוף הכתבה (bodyMarkdown): 3-4 פסקאות קצרות בפורמט Markdown עם כותרות משנה (###) שמסבירות מה קרה ולמה זה חשוב למתחיל.
7. מושגים טכניים (terms): רשימה של 2-4 מושגים טכניים שמופיעים בכתבה עם הסבר פשוט מאפס בעברית (כל אובייקט: {"term": "...", "simple": "..."}).
8. זמן קריאה (readTimeMinutes): 1 עד 4.

סכמת הפלט לכל איבר במערך:
{
  "index": number,
  "title": string,
  "summary": string,
  "bodyMarkdown": string,
  "category": "ai" | "models" | "tools" | "hardware" | "security" | "wonder",
  "importance": number,
  "readTimeMinutes": number,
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

    if (runStartMs - prevMaintenanceAtMs >= MAINTENANCE_INTERVAL_MS) {
      const maint = await runPeriodicMaintenance(db, cleanup, statsRef, runStartMs);
      health.imagesBackfilled += maint.imagesBackfilled;
      health.fieldsRepaired += maint.fieldsRepaired;
      health.duplicatesDeleted += maint.duplicatesDeleted;
      health.lastMaintenanceAtMs = runStartMs;
      for (const mErr of maint.errors) pushError(mErr);
    }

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
          if (!isRelevant({ title: rawTitle, snippet: rawSnippet })) continue;

          const pubRaw = item.isoDate || item.pubDate || "";
          const pubDate = pubRaw ? new Date(pubRaw) : new Date(nowMs);
          let publishedAtMs = Number.isNaN(pubDate.getTime()) ? nowMs : pubDate.getTime();
          // Reject very old articles (>7 days) or absurdly far future dates (>24h)
          if (publishedAtMs < nowMs - MAX_ARTICLE_AGE_MS) continue;
          if (publishedAtMs > nowMs + 24 * 60 * 60 * 1000) continue;
          // Clamp minor clock skew in future to now
          if (publishedAtMs > nowMs + MAX_FUTURE_SKEW_MS) publishedAtMs = nowMs;

          fetched.push({
            id: docIdForUrl(sourceUrl),
            sourceName,
            defaultCategory: feed.defaultCategory,
            sourceUrl,
            rawTitle,
            rawSnippet,
            rssImageUrl: extractRssImage(item),
            publishedAtMs,
          });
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

    // Deduplicate within run by doc ID, sort newest first
    const uniqueMap = new Map();
    for (const item of fetched) {
      if (!uniqueMap.has(item.id)) uniqueMap.set(item.id, item);
      else health.duplicatesPrevented++;
    }
    const orderedAll = [...uniqueMap.values()].sort((a, b) => b.publishedAtMs - a.publishedAtMs);
    const ordered = [];
    for (const item of orderedAll) {
      if (ordered.some((o) => isSimilarTitle(item.rawTitle, o.rawTitle))) {
        health.duplicatesPrevented++;
        continue;
      }
      ordered.push(item);
    }

    // Deduplicate against meta/titleIndex (no per-article reads)
    const newItems = [];
    for (const item of ordered) {
      if (cleanup.knownIds.has(item.id)) {
        health.duplicatesPrevented++;
        continue;
      }
      if (cleanup.keptTitles.some((t) => isSimilarTitle(item.rawTitle, t))) {
        health.duplicatesPrevented++;
        continue;
      }
      newItems.push(item);
      if (newItems.length >= MAX_NEW_PER_RUN) break;
    }

    // Read current daily push counter for health reporting
    const statsSnapInitial = await statsRef.get();
    let sentToday = statsSnapInitial.exists ? Number(statsSnapInitial.data()?.sentCount || 0) : 0;
    if (!Number.isFinite(sentToday) || sentToday < 0) sentToday = 0;
    health.sentToday = sentToday;

    if (newItems.length === 0) {
      console.log("Nothing new to publish. Done.");
      return;
    }

    // Fetch og:image URLs & verify reachability (never save broken/blocked images!)
    await Promise.all(
      newItems.map(async (item) => {
        const og = await fetchOgImage(item.sourceUrl);
        const candidates = [og, item.rssImageUrl].filter(Boolean);
        let verifiedUrl = "";
        for (const cand of candidates) {
          if (await verifyImageUrlReachable(cand)) {
            verifiedUrl = cand;
            break;
          }
        }
        item.imageUrl = verifiedUrl;
        item.imageCredit = verifiedUrl ? `תמונה: ${item.sourceName}` : "";
      })
    );

    // ONE batched AI request (Gemini primary -> optional Groq backup if GROQ_API_KEY is set)
    const { results: aiResults, modelUsed, providerUsed } = await callGeminiBatch(newItems);
    health.geminiModelUsed = modelUsed;
    health.aiProviderUsed = providerUsed || "gemini";
    const byIndex = new Map();
    for (const entry of aiResults) {
      if (typeof entry?.index === "number") {
        byIndex.set(entry.index, entry);
      }
    }

    // Validate & save verified articles to Firestore
    const savedForPush = [];
    const saveNowMs = Date.now();
    for (let i = 0; i < newItems.length; i++) {
      const src = newItems[i];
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
              term: String(t.term).trim().slice(0, 80),
              simple: String(t.simple).trim().slice(0, 400),
            }))
        : [];

      const aiTitle = String(ai.title || "").trim().slice(0, 180);
      const aiSummary = String(ai.summary || "").trim().slice(0, 300);
      const aiBody = String(ai.bodyMarkdown || "").trim().slice(0, 12000);
      const { dateLabel, timeLabel } = getIsraelDateParts(new Date(src.publishedAtMs));
      const finalImageUrl = src.imageUrl || fallbackImage(category);
      const finalImageCredit = src.imageUrl ? src.imageCredit : "Unsplash";
      const docData = {
        title: aiTitle,
        summary: aiSummary,
        bodyMarkdown: aiBody || aiSummary,
        category,
        importance,
        sourceName: src.sourceName,
        sourceUrl: src.sourceUrl,
        imageUrl: finalImageUrl,
        imageCredit: finalImageCredit,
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
      await cleanup.indexRef.set(
        { cleanupDone: true, titles: mergedTitles, ids: mergedIds, updatedAtMs: Date.now() },
        { merge: true }
      );
    }

    // Push via FCM Topics (`news` and `wonder`) respecting Shabbat (Fri 16:00 -> Sat 20:30) & daily cap (300)
    const quietReason = isQuietOrShabbatIsrael(new Date());
    if (quietReason) {
      console.log(`Quiet mode active (${quietReason}). Saved ${savedForPush.length} articles; skipping push notifications.`);
      return;
    }

    // Only push articles that were actually saved in Firestore above
    for (const article of savedForPush) {
      if (sentToday >= DEFAULT_DAILY_PUSH_LIMIT) {
        console.log(`Daily server push cap (${DEFAULT_DAILY_PUSH_LIMIT}) reached.`);
        break;
      }

      let topic = "news";
      if (article.importance >= 8) {
        topic = "news";
      } else if (article.category === "wonder" && article.importance >= 6) {
        topic = "wonder";
      }
      if (!topic) continue;

      try {
        const notificationPayload = {
          title: topic === "wonder" ? `דברים יפים: ${article.title}` : article.title,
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
          },
          android: {
            priority: "high",
            notification: {
              channelId: "ai_pulse_breaking",
            },
          },
        });

        await db.collection("articles").doc(article.id).update({ notified: true });
        sentToday += 1;
        health.sentToday = sentToday;
        await statsRef.set(
          { sentCount: sentToday, updatedAt: FieldValue.serverTimestamp() },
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
