import crypto from "node:crypto";

export const FRESH_CANDIDATE_MAX_AGE_MS = 48 * 60 * 60 * 1000; // 48h max age for new candidates
export const SAME_STORY_WINDOW_MS = 48 * 60 * 60 * 1000; // 48h story clustering window

export const FALLBACK_IMAGES = {
  ai: "https://images.unsplash.com/photo-1677442136019-21780ecad995?auto=format&fit=crop&w=1200&q=80",
  models: "https://images.unsplash.com/photo-1620712943543-bcc4688e7485?auto=format&fit=crop&w=1200&q=80",
  tools: "https://images.unsplash.com/photo-1551288049-bebda4e38f71?auto=format&fit=crop&w=1200&q=80",
  hardware: "https://images.unsplash.com/photo-1518770660439-4636190af475?auto=format&fit=crop&w=1200&q=80",
  security: "https://images.unsplash.com/photo-1563986768609-322da13575f3?auto=format&fit=crop&w=1200&q=80",
  wonder: "https://images.unsplash.com/photo-1446776811953-b23d57bd21aa?auto=format&fit=crop&w=1200&q=80",
};

export const DIVERSE_FALLBACK_IMAGES = {
  ai: [
    "https://images.unsplash.com/photo-1677442136019-21780ecad995?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1618005182384-a83a8bd57fbe?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1620712943543-bcc4688e7485?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1634017839464-5c339ebe3cb4?auto=format&fit=crop&w=1200&q=80",
  ],
  models: [
    "https://images.unsplash.com/photo-1620712943543-bcc4688e7485?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1677442136019-21780ecad995?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1633493106115-f53856ebfe96?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1618005182384-a83a8bd57fbe?auto=format&fit=crop&w=1200&q=80",
  ],
  tools: [
    "https://images.unsplash.com/photo-1551288049-bebda4e38f71?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1555066931-4365d14bab8c?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1526374965328-7f61d4dc18c5?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1542831371-29b0f74f9713?auto=format&fit=crop&w=1200&q=80",
  ],
  hardware: [
    "https://images.unsplash.com/photo-1518770660439-4636190af475?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1591488320449-011701bb6704?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1550751827-4bd374c3f58b?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1525547719571-a2d4ac8945e2?auto=format&fit=crop&w=1200&q=80",
  ],
  security: [
    "https://images.unsplash.com/photo-1563986768609-322da13575f3?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1550751827-4bd374c3f58b?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1614064641938-3bbee52942c7?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1526374965328-7f61d4dc18c5?auto=format&fit=crop&w=1200&q=80",
  ],
  wonder: [
    "https://images.unsplash.com/photo-1446776811953-b23d57bd21aa?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1451187580459-43490279c0fa?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1462331940025-496dfbfc7564?auto=format&fit=crop&w=1200&q=80",
    "https://images.unsplash.com/photo-1506703719100-a0f3a48c0f86?auto=format&fit=crop&w=1200&q=80",
  ],
};

const ALL_FALLBACKS = [
  ...Object.values(FALLBACK_IMAGES),
  ...Object.values(DIVERSE_FALLBACK_IMAGES).flat(),
];
const FALLBACK_IMAGE_SET = new Set(ALL_FALLBACKS);

export function getDiverseFallbackImage(category, seed = 0, usedImageKeys = new Set()) {
  const cat = String(category || "ai").toLowerCase();
  const pool = DIVERSE_FALLBACK_IMAGES[cat] || DIVERSE_FALLBACK_IMAGES.ai;
  const unused = pool.filter((url) => !usedImageKeys.has(normalizeImageKey(url)));
  if (unused.length > 0) {
    const idx = Math.abs(Number(seed) || 0) % unused.length;
    return unused[idx];
  }
  const idx = Math.abs(Number(seed) || 0) % pool.length;
  return pool[idx];
}

const TRACKING_QUERY_PARAMS = new Set([
  "ref", "ref_src", "fbclid", "gclid", "mc_cid", "mc_eid", "igshid",
  "si", "ved", "usg", "oc", "guccounter", "guce_referrer", "guce_referrer_sig",
  "srsltid", "ncid", "cmpid", "taid", "mkt_tok", "yclid", "spm", "s",
  "output", "outputtype", "amp", "hl", "gl", "ceid", "_hsenc", "_hsmi",
]);

const ENTITY_CANON_GROUPS = [
  { key: "ent_openai", terms: ["openai", "chatgpt", "gpt", "אופן אי איי", "ג'יפיטי", "גיפיטי", "צאט גיפיטי", "צ'אט ג'יפיטי", "sora", "סורה"] },
  { key: "ent_anthropic", terms: ["anthropic", "claude", "אנתרופיק", "קלוד"] },
  { key: "ent_google", terms: ["google", "gemini", "deepmind", "gemma", "veo", "גוגל", "ג'מיני", "גמיני", "דיפמיינד", "דיפ מיינד"] },
  { key: "ent_meta", terms: ["meta", "llama", "מטא", "לאמה"] },
  { key: "ent_nvidia", terms: ["nvidia", "blackwell", "rubin", "cuda", "אנבידיה", "אנווידיה"] },
  { key: "ent_microsoft", terms: ["microsoft", "copilot", "azure", "מיקרוסופט", "קופילוט", "אז'ור"] },
  { key: "ent_apple", terms: ["apple", "siri", "iphone", "ios", "macbook", "אפל", "סירי", "אייפון"] },
  { key: "ent_deepseek", terms: ["deepseek", "דיפסיק", "דיפ סיק"] },
  { key: "ent_mistral", terms: ["mistral", "מיסטרל"] },
  { key: "ent_xai", terms: ["xai", "grok", "גרוק"] },
  { key: "ent_qwen", terms: ["qwen", "alibaba", "קוון", "עליבאבא"] },
  { key: "ent_huggingface", terms: ["huggingface", "hugging face", "האגינג פייס"] },
  { key: "ent_amazon", terms: ["amazon", "aws", "אמזון"] },
  { key: "ent_tesla_spacex", terms: ["tesla", "spacex", "טסלה", "ספייס אקס"] },
  { key: "ent_nasa", terms: ["nasa", "נאסא", "טלסקופ"] },
  { key: "ent_perplexity", terms: ["perplexity", "פרפלקסיטי"] },
  { key: "ent_cursor", terms: ["cursor", "קרסור"] },
];

const TOPIC_CANON_GROUPS = [
  { key: "top_launch", terms: ["launch", "launches", "launched", "release", "releases", "released", "unveil", "unveils", "introduces", "announces", "announce", "משיקה", "השיקה", "השקה", "חשפה", "מציגה", "הכריזה", "משוחרר", "זמין"] },
  { key: "top_opensource", terms: ["open source", "opensource", "open-source", "open weights", "קוד פתוח", "משקלים פתוחים"] },
  { key: "top_security", terms: ["breach", "hack", "hacked", "vulnerability", "exploit", "ransomware", "zero-day", "malware", "פגיעות", "חולשה", "פריצה", "סייבר", "התקפה", "מתקפה", "כופרה"] },
  { key: "top_funding", terms: ["funding", "raises", "raised", "valuation", "billion", "invest", "investment", "גיוס", "מיליארד", "השקעה", "שווי"] },
  { key: "top_acquire", terms: ["acquire", "acquires", "acquired", "acquisition", "merger", "רוכשת", "רכישה", "מיזוג"] },
  { key: "top_benchmark", terms: ["benchmark", "benchmarks", "outperforms", "leaderboard", "בנצ׳מרק", "מבחן", "ביצועים"] },
  { key: "top_agent", terms: ["agent", "agents", "agentic", "סוכן", "סוכנים", "סוכני"] },
  { key: "top_chip", terms: ["chip", "chips", "gpu", "gpus", "tpu", "semiconductor", "processor", "שבב", "שבבים", "מעבד", "מעבדים"] },
  { key: "top_robot", terms: ["robot", "robots", "robotics", "humanoid", "רובוט", "רובוטים", "רובוטיקה"] },
  { key: "top_voice", terms: ["voice", "audio", "speech", "whisper", "קול", "שמע", "דיבור"] },
  { key: "top_video", terms: ["video", "sora", "veo", "וידאו", "סרטון"] },
  { key: "top_code", terms: ["coding", "code", "developer", "developers", "ide", "cli", "sdk", "תכנות", "קוד", "מפתחים"] },
  { key: "top_regulation", terms: ["lawsuit", "sues", "ban", "banned", "antitrust", "regulation", "copyright", "תביעה", "איסור", "חוק", "רגולציה", "זכויות יוצרים"] },
];

const GENERIC_STOPWORDS = new Set([
  "the", "and", "for", "with", "from", "that", "this", "into", "over", "after", "about", "using",
  "their", "your", "have", "will", "just", "more", "than", "what", "when", "where", "how", "why",
  "news", "blog", "report", "says", "said", "could", "would", "make", "makes", "new", "now", "here",
  "article", "post", "tech", "technology", "artificial", "intelligence",
  "של", "על", "את", "עם", "אל", "מן", "או", "גם", "רק", "לא", "כן", "זה", "זו", "הוא", "היא",
  "הם", "הן", "כי", "כך", "כמו", "בין", "אחרי", "לפני", "מתוך", "לפי", "עבור", "חדש", "חדשה",
  "חדשות", "מודל", "בינה", "מלאכותית", "טכנולוגיה", "מערכת", "קוראים", "היום", "כעת", "עוד",
  "מאמר", "דיווח", "חברת", "החברה", "משתמשים", "למשתמשים", "אפשר", "יכול", "באמצעות",
]);

const PROMO_NOISE_RE = /\b(hiring|job opening|we are hiring|careers at|sponsored post|paid partnership|promo code|coupon code|black friday deal|gift guide|horoscope|daily crossword|wordle hints)\b/i;

export const RELEVANCE_RE = /(\bai\b|artificial intelligence|machine learning|deep learning|chatgpt|openai|anthropic|claude|gemini|deepmind|llm|large language model|generative|neural|robot|chip|gpu|nvidia|semiconductor|quantum|cyber|cybersecurity|software|hardware|developer|coding|open source|agent|data center|cloud|google|apple|microsoft|meta|amazon|tesla|spacex|technology|startup|smartphone|iphone|android|deepseek|mistral|perplexity| בינה מלאכותית|מודל|קלוד|ג['׳]?מיני|אופן אי איי|אנבידיה|טכנולוגיה|הייטק|סטארטאפ|רובוט|שבב|מעבד|מחשב|סייבר|אבטחת מידע|תוכנה|חומרה|תכנות|פיתוח|קוד|ענן|אפליקציה|גוגל|אפל|מיקרוסופט|אמזון)/i;

/**
 * Synchronously decodes embedded publisher URLs inside Google News RSS article tokens
 * (`/rss/articles/CBM...` or `/articles/CBM...`) when base64-encoded directly in the token.
 */
export function decodeGoogleNewsUrlFast(rawUrl) {
  if (!rawUrl || typeof rawUrl !== "string") return "";
  try {
    const parsed = new URL(rawUrl.trim());
    if (!parsed.hostname.toLowerCase().endsWith("news.google.com")) {
      return rawUrl;
    }
    const urlParam = parsed.searchParams.get("url") || parsed.searchParams.get("q");
    if (urlParam && urlParam.startsWith("https://")) {
      return urlParam;
    }
    const parts = parsed.pathname.split("/").filter(Boolean);
    const articlesIdx = parts.indexOf("articles");
    const token = articlesIdx >= 0 ? parts[articlesIdx + 1] : parts[parts.length - 1];
    if (!token || token.length < 16) return rawUrl;

    const b64 = token.replace(/-/g, "+").replace(/_/g, "/");
    const padded = b64 + "=".repeat((4 - (b64.length % 4)) % 4);
    const buf = Buffer.from(padded, "base64");
    const text = buf.toString("latin1");
    const match = text.match(/https?:\/\/[A-Za-z0-9\-._~:/?#[\]@!$&'()*+,;=%]{8,}/);
    if (match?.[0]) {
      // Trim trailing non-ASCII/protobuf control characters if present
      const clean = match[0].replace(/[\x00-\x1F\x7F-\xFF]+.*$/, "");
      const target = new URL(clean);
      if (target.protocol === "http:") target.protocol = "https:";
      if (target.protocol === "https:" && !target.hostname.endsWith("news.google.com")) {
        return target.toString();
      }
    }
  } catch {
    // Fall back to original Google News URL; network redirect resolver can still follow it
  }
  return rawUrl;
}

/**
 * Strips Google News / AMP / mobile host prefixes, AMP path suffixes, and tracking query parameters.
 */
export function normalizeUrl(raw) {
  if (!raw || typeof raw !== "string") return null;
  try {
    const decodedFirst = decodeGoogleNewsUrlFast(raw.trim());
    const parsed = new URL(decodedFirst);
    if (parsed.protocol !== "https:") return null;

    let host = parsed.hostname.toLowerCase().replace(/^www\./, "");
    if (/^(m|mobile|amp)\./.test(host) && host.split(".").length >= 3) {
      host = host.replace(/^(m|mobile|amp)\./, "");
    }
    parsed.hostname = host;
    parsed.hash = "";

    // Normalize AMP path suffixes (/amp, /amp/, .amp)
    let path = parsed.pathname.replace(/\/amp\/?$/i, "").replace(/\.amp$/i, "");
    if (!path) path = "/";
    parsed.pathname = path;

    for (const key of [...parsed.searchParams.keys()]) {
      const k = key.toLowerCase();
      if (
        k.startsWith("utm_") ||
        k.startsWith("fb_") ||
        k.startsWith("guce_") ||
        TRACKING_QUERY_PARAMS.has(k)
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

export function normalizeImageKey(rawUrl) {
  if (!rawUrl || typeof rawUrl !== "string") return "";
  try {
    const parsed = new URL(rawUrl.trim());
    if (parsed.protocol !== "https:") return "";
    const full = parsed.toString();
    if (FALLBACK_IMAGE_SET.has(full)) return "";
    for (const fallback of FALLBACK_IMAGE_SET) {
      const fBase = fallback.split("?")[0];
      if (`${parsed.origin}${parsed.pathname}` === fBase) return "";
    }
    // Strip pure resizing/quality CDN params so identical crops compare identically
    for (const k of ["w", "width", "h", "height", "q", "quality", "auto", "fit", "crop", "dpr", "format", "fm", "s", "resize"]) {
      parsed.searchParams.delete(k);
    }
    parsed.hash = "";
    parsed.searchParams.sort();
    return `${parsed.hostname.toLowerCase().replace(/^www\./, "")}${parsed.pathname}${parsed.search}`.replace(/\/$/, "");
  } catch {
    return "";
  }
}

export function docIdForUrl(url) {
  return crypto.createHash("sha256").update(url).digest("hex").slice(0, 32);
}

export function isRelevantCandidate(item) {
  const title = String(item?.title || "").trim();
  const snippet = String(item?.snippet || "").trim();
  if (title.length < 6) return false;
  const hay = `${title} ${snippet}`;
  if (PROMO_NOISE_RE.test(hay)) return false;
  return RELEVANCE_RE.test(hay);
}

export function normalizeTextForMatch(text) {
  return String(text || "")
    .toLowerCase()
    .replace(/[׳'`]/g, "")
    .replace(/[״"]/g, "")
    .replace(/gpt[\s-]+(\d)/gi, "gpt$1")
    .replace(/claude[\s-]+(\d)/gi, "claude$1")
    .replace(/gemini[\s-]+(\d)/gi, "gemini$1")
    .replace(/llama[\s-]+(\d)/gi, "llama$1")
    .replace(/grok[\s-]+(\d)/gi, "grok$1")
    .replace(/[^\p{L}\p{N} ]+/gu, " ")
    .replace(/\s+/g, " ")
    .trim();
}

export function normalizeTitle(t) {
  return normalizeTextForMatch(t);
}

function tokenizeKeywords(text) {
  return normalizeTextForMatch(text)
    .split(" ")
    .filter((w) => w.length >= 2 && !GENERIC_STOPWORDS.has(w));
}

function tokenOverlapStats(tokensA, tokensB) {
  const A = new Set(tokensA);
  const B = new Set(tokensB);
  if (!A.size || !B.size) return { jaccard: 0, containment: 0, inter: 0, minSize: 0 };
  let inter = 0;
  for (const w of A) {
    if (B.has(w)) inter++;
  }
  const minSize = Math.min(A.size, B.size);
  return {
    jaccard: inter / (A.size + B.size - inter),
    containment: inter / minSize,
    inter,
    minSize,
  };
}

export function titleSimilarity(a, b) {
  const stats = tokenOverlapStats(tokenizeKeywords(a), tokenizeKeywords(b));
  return stats.jaccard;
}

function levenshteinRatio(aRaw, bRaw) {
  const a = normalizeTextForMatch(aRaw);
  const b = normalizeTextForMatch(bRaw);
  if (!a || !b) return 0;
  if (a === b) return 1;
  const maxLen = Math.max(a.length, b.length);
  if (maxLen < 12) return 0;
  if (Math.abs(a.length - b.length) / maxLen > 0.35) return 0;

  let prev = new Array(b.length + 1);
  let curr = new Array(b.length + 1);
  for (let j = 0; j <= b.length; j++) prev[j] = j;
  for (let i = 1; i <= a.length; i++) {
    curr[0] = i;
    for (let j = 1; j <= b.length; j++) {
      const cost = a[i - 1] === b[j - 1] ? 0 : 1;
      curr[j] = Math.min(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost);
    }
    [prev, curr] = [curr, prev];
  }
  return 1 - prev[b.length] / maxLen;
}

function matchCanonGroupKeys(normalizedHay, groups) {
  const out = new Set();
  for (const g of groups) {
    for (const term of g.terms) {
      const nt = normalizeTextForMatch(term);
      if (!nt) continue;
      if (
        normalizedHay === nt ||
        ` ${normalizedHay} `.includes(` ${nt} `) ||
        (nt.length >= 5 && normalizedHay.includes(nt))
      ) {
        out.add(g.key);
        break;
      }
    }
  }
  return out;
}

function extractSpecificVersionAnchors(normalizedHay, entities) {
  const anchors = new Set();
  const specificModels = normalizedHay.match(/\b(?:gpt\d+[a-z0-9]*|claude\d+[a-z0-9]*|gemini\d+[a-z0-9]*|llama\d+[a-z0-9]*|grok\d+[a-z0-9]*|o[134](?:mini|pro)?|r1|v3|b\d{3}|h\d{3}|ios\d+|iphone\d+)\b/g) || [];
  for (const m of specificModels) anchors.add(m);
  if (entities.size > 0) {
    const numTokens = normalizedHay.match(/\b\d+(?:\.\d+)?\b/g) || [];
    for (const ent of entities) {
      for (const n of numTokens) {
        if (n.length <= 4) anchors.add(`${ent}_${n}`);
      }
    }
  }
  return anchors;
}

/**
 * Produces a deterministic bilingual fingerprint + compact storyKey so equivalent
 * coverage across RSS feeds and languages maps to the same story cluster.
 */
export function buildStoryFingerprint(item) {
  const title = String(item?.title || item?.rawTitle || "").trim();
  const sourceTitle = String(item?.sourceTitle || item?.rawTitle || "").trim();
  const summary = String(item?.summary || item?.rawSnippet || "").trim();
  const combinedTitle = `${title} ${sourceTitle}`.trim();
  const normCombinedTitle = normalizeTextForMatch(combinedTitle);
  const normAll = normalizeTextForMatch(`${combinedTitle} ${summary}`);

  const entities = matchCanonGroupKeys(normAll, ENTITY_CANON_GROUPS);
  const topics = matchCanonGroupKeys(normAll, TOPIC_CANON_GROUPS);
  const versions = extractSpecificVersionAnchors(normAll, entities);

  const kwSet = new Set([
    ...tokenizeKeywords(combinedTitle),
    ...entities,
    ...topics,
    ...versions,
  ]);
  const summaryKwSet = new Set([
    ...tokenizeKeywords(`${combinedTitle} ${summary}`),
    ...entities,
    ...topics,
    ...versions,
  ]);

  const anchorParts = [
    ...[...entities].sort().slice(0, 2),
    ...[...versions].sort().slice(0, 2),
    ...[...topics].sort().slice(0, 2),
  ];
  const fallbackStems = tokenizeKeywords(combinedTitle)
    .filter((w) => w.length >= 4)
    .slice(0, 4);
  const storyKey =
    anchorParts.length >= 2
      ? anchorParts.join("|")
      : [...new Set([...anchorParts, ...fallbackStems])].slice(0, 4).join("|");

  return {
    id: String(item?.id || ""),
    urlKey: normalizeUrl(item?.sourceUrl || "") || "",
    imageKey: normalizeImageKey(item?.imageUrl || item?.rssImageUrl || ""),
    normTitle: normalizeTextForMatch(title),
    normSourceTitle: normalizeTextForMatch(sourceTitle),
    titleTokens: tokenizeKeywords(title),
    sourceTitleTokens: tokenizeKeywords(sourceTitle),
    allTokens: [...summaryKwSet],
    kwTokens: [...kwSet],
    entities,
    topics,
    versions,
    storyKey: String(item?.storyKey || storyKey),
    publishedAtMs: Number(item?.publishedAtMs || 0),
  };
}

export function isSameStory(itemA, itemB) {
  if (!itemA || !itemB) return false;
  const fpA = itemA.urlKey !== undefined ? itemA : buildStoryFingerprint(itemA);
  const fpB = itemB.urlKey !== undefined ? itemB : buildStoryFingerprint(itemB);

  if (fpA.id && fpB.id && fpA.id === fpB.id) return true;
  if (fpA.urlKey && fpB.urlKey && fpA.urlKey === fpB.urlKey) return true;
  if (fpA.imageKey && fpB.imageKey && fpA.imageKey === fpB.imageKey) return true;

  if (fpA.normTitle && fpB.normTitle && fpA.normTitle === fpB.normTitle) return true;
  if (fpA.normSourceTitle && fpB.normSourceTitle && fpA.normSourceTitle === fpB.normSourceTitle) return true;

  if (fpA.normTitle && fpB.normTitle && levenshteinRatio(fpA.normTitle, fpB.normTitle) >= 0.78) return true;
  if (fpA.normSourceTitle && fpB.normSourceTitle && levenshteinRatio(fpA.normSourceTitle, fpB.normSourceTitle) >= 0.78) return true;

  const titleStats = tokenOverlapStats(fpA.titleTokens, fpB.titleTokens);
  if ((titleStats.inter >= 2 && titleStats.jaccard >= 0.50) || (titleStats.inter >= 3 && titleStats.containment >= 0.65)) return true;

  const srcTitleStats = tokenOverlapStats(fpA.sourceTitleTokens, fpB.sourceTitleTokens);
  if ((srcTitleStats.inter >= 2 && srcTitleStats.jaccard >= 0.50) || (srcTitleStats.inter >= 3 && srcTitleStats.containment >= 0.65)) return true;

  const crossTitleStats = tokenOverlapStats(fpA.kwTokens, fpB.kwTokens);
  if ((crossTitleStats.inter >= 3 && crossTitleStats.jaccard >= 0.55) || (crossTitleStats.inter >= 4 && crossTitleStats.containment >= 0.70)) {
    return true;
  }

  // Time-bounded cross-outlet story clustering (within 48 hours)
  const bothTimed = fpA.publishedAtMs > 0 && fpB.publishedAtMs > 0;
  const withinWindow = !bothTimed || Math.abs(fpA.publishedAtMs - fpB.publishedAtMs) <= SAME_STORY_WINDOW_MS;
  if (!withinWindow) return false;

  if (fpA.storyKey && fpB.storyKey && fpA.storyKey === fpB.storyKey) {
    const keyParts = fpA.storyKey.split("|").filter(Boolean);
    if (keyParts.length >= 3 || (fpA.versions.size > 0 && keyParts.length >= 2)) {
      return true;
    }
  }

  const sharedEntities = [...fpA.entities].filter((e) => fpB.entities.has(e));
  const sharedVersions = [...fpA.versions].filter((v) => fpB.versions.has(v));
  const sharedTopics = [...fpA.topics].filter((t) => fpB.topics.has(t));
  const allStats = tokenOverlapStats(fpA.allTokens, fpB.allTokens);

  if (sharedEntities.length >= 1 && sharedVersions.length >= 1 && allStats.inter >= 3) {
    return true;
  }
  if (sharedEntities.length >= 1 && sharedTopics.length >= 1 && (allStats.containment >= 0.42 || allStats.jaccard >= 0.34)) {
    return true;
  }
  if (allStats.inter >= 5 && allStats.containment >= 0.50) {
    return true;
  }

  return false;
}

export function articleRichnessScore(docData) {
  const d = docData || {};
  const hasRealImage = Boolean(normalizeImageKey(d.imageUrl || ""));
  const hasAnyImage = Boolean(d.imageUrl);
  const bodyLen = String(d.bodyMarkdown || "").length;
  const summaryLen = String(d.summary || "").length;
  const hasVideo = Boolean(d.videoId);
  const hasConsensus = Boolean(d.opinionSummary && Array.isArray(d.opinionSources) && d.opinionSources.length >= 3);
  const imp = Number(d.importance || 5);
  return (
    (hasRealImage ? 20 : hasAnyImage ? 5 : 0) +
    (hasVideo ? 10 : 0) +
    (bodyLen > 350 ? 12 : bodyLen > 120 ? 6 : 0) +
    (summaryLen >= 40 ? 6 : 0) +
    (hasConsensus ? 5 : 0) +
    Math.min(10, Math.max(1, imp))
  );
}
