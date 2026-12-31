// AI Pulse — weekly newsletter sender (GitHub Actions, free tier).
//
// What it does:
//   * Picks up to 10 articles from the last 7 days (importance + freshness
//     + category/source diversity, no duplicate titles).
//   * Sends a personal Hebrew RTL email to every document in
//     `newsletterSubscribers` with status="subscribed", a valid email and an
//     unsubscribeToken, through the Brevo Transactional API.
//   * Each email carries a personal unsubscribe link:
//       <site>/#/unsubscribe?id=<docId>&token=<unsubscribeToken>
//   * Weekly dedupe lives in `meta/newsletter` (weekId = ISO week of the
//     Asia/Jerusalem local date, e.g. "2026-W52").
//
// Modes (kind = digest | auto; NEWSLETTER_MODE / --auto / --digest):
//   node send-newsletter.mjs                  Thursday digest send (default)
//   node send-newsletter.mjs --auto           confirmation + welcome emails:
//       * status=pending, confirmationSentAt=null -> confirmation email
//         (<site>/#/confirm?id=<docId>&token=<confirmationToken>); a resend
//         only when confirmationRequestedAt > confirmationSentAt AND at
//         least 15 minutes passed since confirmationSentAt.
//       * status=subscribed, welcomeSentAt=null AND confirmedAt present ->
//         welcome email. Legacy subscribers (subscribed, no confirmedAt)
//         deliberately get NO sudden welcome email; for the digest they
//         count as topics=[all], digestLength=short.
//       Each auto send first claims the subscriber doc in a transaction
//       (confirmationSentAt / welcomeSentAt := claim time, eligibility
//       re-checked inside the transaction), so overlapping runs cannot
//       double-send. On a Brevo failure the field is restored to its
//       previous value, but only if the claim is still ours. Trade-off: a
//       crash between claim and send leaves the field set; a confirmation
//       can then be re-requested by the user (15-minute rule), a welcome
//       would not be resent.
//       Shabbat quiet: scheduled auto runs skip Fri 15:00 -> Sat 20:00
//       Asia/Jerusalem. Only an explicit manual run (workflow_dispatch /
//       local CLI, i.e. trigger != "schedule") or --allow-shabbat /
//       NEWSLETTER_ALLOW_SHABBAT=true bypasses it; dry-run/test never send
//       to subscribers, so they are not blocked.
//   node send-newsletter.mjs --dry-run        build + report, send nothing,
//                                             never touch dedupe or claims
//   node send-newsletter.mjs --test-email=a@b.c
//                                             send only to that address, with
//                                             clearly-marked inactive dummy
//                                             links; no dedupe/claim write.
//                                             With --auto the sample is the
//                                             confirmation email.
//   Env equivalents (used by the workflow): NEWSLETTER_MODE=digest|auto,
//   NEWSLETTER_DRY_RUN=true/false, NEWSLETTER_TEST_EMAIL=<email>.
//   CLI flags win over env. If both dry-run and test-email are set,
//   dry-run wins (nothing is sent).
//
// Digest personalization: only status=subscribed. Per subscriber, articles
// matching their topics OR their followed companies/keywords come first
// (follows get priority), short = up to 5 with a one-line summary, full =
// up to 10 with a wider summary. If topic/follow matches do not fill the
// digest, general important articles complete it under a separate
// "עוד חשוב השבוע" heading (never presented as a chosen topic).
//
// Required env for a real/test send (GitHub Secrets, never in code):
//   BREVO_API_KEY, NEWSLETTER_FROM_EMAIL (must be a verified Brevo sender)
// Optional env:
//   NEWSLETTER_FROM_NAME   default "AI Pulse"
//   NEWSLETTER_SITE_URL    default https://gen-lang-client-0655823956.web.app
//   NEWSLETTER_TRIGGER     github.event_name; the Thursday-evening window is
//                          enforced only when this is "schedule", so a manual
//                          workflow_dispatch send works at any hour.
//   FIREBASE_DATABASE_ID / FIREBASE_SERVICE_ACCOUNT — same optional pattern
//                          as fetch-news.mjs. In GitHub Actions neither is set:
//                          auth is Workload Identity Federation (OIDC) and the
//                          named database id below is used.
//
// Dedupe / claim behaviour (meta/newsletter):
//   Before a regular send we run a Firestore transaction ("claim"):
//     - same weekId + status "sent"                -> skip (already sent)
//     - same weekId + status "sending" < 30 min    -> skip (run in progress)
//     - otherwise                                   -> write status "sending"
//       with claimedAt and proceed.
//   After sending: at least one success -> status "sent" + sentAt + counts +
//   articleIds. Zero successes -> status "failed", so a later run may retry.
//   A crash mid-send leaves a "sending" claim that expires after 30 minutes,
//   so it never blocks the week forever; the trade-off is that a retry after
//   such a crash could re-email people who already got the mail before the
//   crash (there is no per-recipient ledger). The workflow concurrency group
//   makes overlapping runs unlikely in the first place.
//   Dry-run and test-email never read or write the dedupe doc.
//
// Exit codes: 0 = sent / dry-run ok / clean skip (outside window, already
// sent this week, no articles, no subscribers, partial send failures with at
// least one success — counts are logged). 1 = config error (missing/invalid
// env for a real send), Firestore/Brevo unreachable, or every send failed.
//
// Logs contain counts only — never subscriber email addresses.

import { pathToFileURL } from "node:url";

export const DEFAULT_SITE_URL = "https://gen-lang-client-0655823956.web.app";
export const DEFAULT_FROM_NAME = "AI Pulse";
export const TIME_ZONE = "Asia/Jerusalem";
export const MAX_ARTICLES = 10;
export const ARTICLE_WINDOW_MS = 7 * 24 * 60 * 60 * 1000;
export const CLAIM_TTL_MS = 30 * 60 * 1000;
export const CONFIRMATION_RESEND_MS = 15 * 60 * 1000;
export const BREVO_ENDPOINT = "https://api.brevo.com/v3/smtp/email";

export const TOPIC_IDS = ["all", "models", "tools", "research", "ai", "hardware", "security", "wonder"];
export const COMPANY_IDS = ["openai", "google", "anthropic", "meta", "microsoft", "apple", "xai", "nvidia"];
export const COMPANY_LABELS = {
  openai: "OpenAI",
  google: "Google",
  anthropic: "Anthropic",
  meta: "Meta",
  microsoft: "Microsoft",
  apple: "Apple",
  xai: "xAI",
  nvidia: "NVIDIA",
};
// Aliases matched in title/summary/body/source/terms. English aliases use
// word boundaries ("meta" inside "metadata" does not count); Hebrew aliases
// allow an attached prefix letter (לגוגל, באפל) but not a following Hebrew
// letter (מטא inside מטאפורה does not count).
export const COMPANY_ALIASES = {
  openai: ["OpenAI", "אופן־איי־איי"],
  google: ["Google", "גוגל", "DeepMind", "Gemini"],
  anthropic: ["Anthropic", "אנתרופיק", "Claude"],
  meta: ["Meta", "מטא", "פייסבוק"],
  microsoft: ["Microsoft", "מיקרוסופט", "Copilot"],
  apple: ["Apple", "אפל"],
  xai: ["xAI", "Grok"],
  nvidia: ["NVIDIA", "אנבידיה"],
};

const FIREBASE_PROJECT_ID = "gen-lang-client-0655823956";
const DEFAULT_DATABASE_ID =
  "ai-studio-android-aipulse-270afc62-1d29-4fbc-8d37-08b336efbfcc";

export const CATEGORY_LABELS = {
  ai: "בינה מלאכותית",
  models: "מודלים חדשים",
  tools: "כלים חדשים",
  hardware: "מחשבים וחומרה",
  security: "אבטחה",
  wonder: "דברים יפים",
  research: "מחקר",
};

export const TOPIC_LABELS = {
  all: "כל הנושאים",
  models: "מודלים חדשים",
  tools: "כלים חדשים",
  research: "מחקר",
  ai: "בינה מלאכותית",
  hardware: "מחשבים וחומרה",
  security: "אבטחה",
  wonder: "דברים יפים",
};

// ---------------------------------------------------------------------------
// Pure helpers (exported for unit tests)
// ---------------------------------------------------------------------------

const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/;

export function isValidEmail(value) {
  return typeof value === "string" && EMAIL_RE.test(value.trim());
}

export function escapeHtml(value) {
  return String(value ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

function normalizeSiteUrl(siteUrl) {
  const raw = String(siteUrl || DEFAULT_SITE_URL).trim();
  return raw.replace(/\/+$/, "");
}

// The website is a hash-routed single page: articles live at
// <site>/#/article/<id> (verified in the website code), unsubscribe at
// <site>/#/unsubscribe?id=<docId>&token=<token>.
export function buildArticleUrl(siteUrl, articleId) {
  const base = normalizeSiteUrl(siteUrl);
  if (!articleId) return `${base}/`;
  return `${base}/#/article/${encodeURIComponent(String(articleId))}`;
}

export function buildUnsubscribeUrl(siteUrl, docId, token) {
  const base = normalizeSiteUrl(siteUrl);
  return (
    `${base}/#/unsubscribe?id=${encodeURIComponent(String(docId ?? ""))}` +
    `&token=${encodeURIComponent(String(token ?? ""))}`
  );
}

export function buildConfirmUrl(siteUrl, docId, token) {
  const base = normalizeSiteUrl(siteUrl);
  return (
    `${base}/#/confirm?id=${encodeURIComponent(String(docId ?? ""))}` +
    `&token=${encodeURIComponent(String(token ?? ""))}`
  );
}

// --- Asia/Jerusalem calendar ------------------------------------------------

const jerusalemParts = new Intl.DateTimeFormat("en-US", {
  timeZone: TIME_ZONE,
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  hourCycle: "h23",
  weekday: "short",
});

export function jerusalemLocalParts(date) {
  const parts = {};
  for (const p of jerusalemParts.formatToParts(date)) parts[p.type] = p.value;
  return {
    year: Number(parts.year),
    month: Number(parts.month),
    day: Number(parts.day),
    hour: Number(parts.hour) % 24,
    minute: Number(parts.minute),
    weekday: parts.weekday, // "Thu", ...
  };
}

// ISO-8601 week id of the Asia/Jerusalem local date, e.g. "2026-W52".
// Using the local (Israel) date means both Thursday-evening schedule runs
// (16:00 and 17:00 UTC) always map to the same weekId in summer and winter.
export function weekIdForDate(date) {
  const { year, month, day } = jerusalemLocalParts(date);
  // Work on the local calendar date as a UTC date to avoid DST arithmetic.
  const d = new Date(Date.UTC(year, month - 1, day));
  // ISO week: shift to the Thursday of this week.
  const isoDay = d.getUTCDay() === 0 ? 7 : d.getUTCDay(); // Mon=1..Sun=7
  d.setUTCDate(d.getUTCDate() + (4 - isoDay));
  const isoYear = d.getUTCFullYear();
  const yearStart = Date.UTC(isoYear, 0, 1);
  const week = Math.ceil(((d.getTime() - yearStart) / 86400000 + 1) / 7);
  return `${isoYear}-W${String(week).padStart(2, "0")}`;
}

// Send window for scheduled runs: Thursday 19:00–20:59 Israel time.
// The workflow fires at 16:00 and 17:00 UTC on Thursday:
//   winter (IST, UTC+2): 18:00 and 19:00 local -> only the 19:00 run sends
//   summer (IDT, UTC+3): 19:00 and 20:00 local -> first sends, second is
//                        stopped by the weekly dedupe
// The two-hour window also absorbs normal GitHub cron delays.
export function isInSendWindow(date) {
  const p = jerusalemLocalParts(date);
  return p.weekday === "Thu" && (p.hour === 19 || p.hour === 20);
}

// Shabbat quiet for scheduled auto sends: Friday 15:00 until Saturday
// 20:00 Asia/Jerusalem (fixed clock times per spec, not sunset). At
// Saturday 20:00 exactly, sending resumes.
export function isShabbatQuiet(date) {
  const p = jerusalemLocalParts(date);
  if (p.weekday === "Fri") return p.hour >= 15;
  if (p.weekday === "Sat") return p.hour < 20;
  return false;
}

export function formatHebrewDate(date) {
  return new Intl.DateTimeFormat("he-IL", {
    timeZone: TIME_ZONE,
    weekday: "long",
    day: "numeric",
    month: "long",
    year: "numeric",
  }).format(date);
}

// --- Modes & env validation -------------------------------------------------

function truthy(value) {
  return ["1", "true", "yes"].includes(String(value ?? "").trim().toLowerCase());
}

// Returns { mode: "send"|"dry-run"|"test", kind: "digest"|"auto",
// testEmail, allowShabbat }. Kind comes from NEWSLETTER_MODE=auto|digest or
// --auto/--digest (CLI wins). allowShabbat is an explicit manual override
// of the auto Shabbat quiet (--allow-shabbat / NEWSLETTER_ALLOW_SHABBAT).
export function resolveMode(argv = [], env = {}) {
  let dryRun = truthy(env.NEWSLETTER_DRY_RUN);
  let testEmail = String(env.NEWSLETTER_TEST_EMAIL || "").trim();
  let kind = String(env.NEWSLETTER_MODE || "").trim().toLowerCase() === "auto" ? "auto" : "digest";
  let allowShabbat = truthy(env.NEWSLETTER_ALLOW_SHABBAT);
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--dry-run") dryRun = true;
    else if (arg === "--auto") kind = "auto";
    else if (arg === "--digest") kind = "digest";
    else if (arg === "--allow-shabbat") allowShabbat = true;
    else if (arg.startsWith("--test-email=")) testEmail = arg.slice("--test-email=".length).trim();
    else if (arg === "--test-email" && argv[i + 1]) testEmail = String(argv[++i]).trim();
  }
  if (dryRun) return { mode: "dry-run", kind, testEmail: "", allowShabbat };
  if (testEmail) return { mode: "test", kind, testEmail, allowShabbat };
  return { mode: "send", kind, testEmail: "", allowShabbat };
}

// Returns { ok, errors, warnings, config }. Missing Brevo env is a hard error
// for send/test, but only a warning for dry-run (a build check).
export function validateEnv(env = {}, mode = "send") {
  const errors = [];
  const warnings = [];
  const brevoApiKey = String(env.BREVO_API_KEY || "").trim();
  const fromEmail = String(env.NEWSLETTER_FROM_EMAIL || "").trim();
  const fromName = String(env.NEWSLETTER_FROM_NAME || "").trim() || DEFAULT_FROM_NAME;
  const siteUrl = normalizeSiteUrl(env.NEWSLETTER_SITE_URL || DEFAULT_SITE_URL);
  const trigger = String(env.NEWSLETTER_TRIGGER || "").trim();

  let siteOk = false;
  try {
    siteOk = new URL(siteUrl).protocol === "https:";
  } catch {
    siteOk = false;
  }
  if (!siteOk) errors.push("NEWSLETTER_SITE_URL must be a valid https URL");

  const needsBrevo = mode !== "dry-run";
  if (!brevoApiKey) {
    (needsBrevo ? errors : warnings).push(
      "BREVO_API_KEY is missing (add it as a GitHub Secret)",
    );
  }
  if (!fromEmail) {
    (needsBrevo ? errors : warnings).push(
      "NEWSLETTER_FROM_EMAIL is missing (add it as a GitHub Secret; it must be a verified Brevo sender)",
    );
  } else if (!isValidEmail(fromEmail)) {
    errors.push("NEWSLETTER_FROM_EMAIL is not a valid email address");
  }

  return {
    ok: errors.length === 0,
    errors,
    warnings,
    config: { brevoApiKey, fromEmail, fromName, siteUrl, trigger },
  };
}

// --- Article selection --------------------------------------------------------

function normalizeTitle(title) {
  return String(title || "")
    .toLowerCase()
    .replace(/[֑-ׇ]/g, "") // Hebrew niqqud
    .replace(/[^\p{L}\p{N}]+/gu, " ")
    .trim();
}

function titleTokens(title) {
  return new Set(normalizeTitle(title).split(" ").filter((t) => t.length > 1));
}

// Near-duplicate = same story reworded: high Jaccard similarity, or one
// title almost fully contained in the other. Plain overlap/min alone is too
// aggressive for short templated titles (5 of 6 words shared is not a dup).
function titlesAreNearDuplicates(a, b) {
  const ta = titleTokens(a);
  const tb = titleTokens(b);
  if (!ta.size || !tb.size) return false;
  let shared = 0;
  for (const t of ta) if (tb.has(t)) shared++;
  const jaccard = shared / (ta.size + tb.size - shared);
  const overlap = shared / Math.min(ta.size, tb.size);
  return jaccard >= 0.75 || (overlap >= 0.9 && Math.min(ta.size, tb.size) >= 4);
}

export function articleScore(article, nowMs) {
  const importance = Math.max(1, Math.min(10, Number(article.importance) || 5));
  const ageMs = Math.max(0, nowMs - Number(article.publishedAtMs || 0));
  const freshness = Math.max(0, 1 - ageMs / ARTICLE_WINDOW_MS); // 1=new, 0=7d
  let score = importance * 2 + freshness * 6;
  if (article.isNewModel) score += 1.5;
  if (article.isNewTool) score += 1.5;
  if (article.isResearch) score += 1;
  if (article.isBeautiful) score += 0.5;
  return score;
}

// Up to `limit` articles from the last 7 days. Greedy by score with
// diversity penalties; first pass caps 3 per category and 2 per source,
// second pass fills remaining slots ignoring the caps (title dedupe always
// applies). Future-dated articles beyond a small clock skew are excluded.
export function selectArticles(articles, { nowMs = Date.now(), limit = MAX_ARTICLES } = {}) {
  const cutoff = nowMs - ARTICLE_WINDOW_MS;
  const skew = 15 * 60 * 1000;
  const pool = (articles || [])
    .filter((a) => a && String(a.title || "").trim())
    .filter((a) => {
      const t = Number(a.publishedAtMs || 0);
      return Number.isFinite(t) && t >= cutoff && t <= nowMs + skew;
    })
    .map((a) => ({ ...a, _score: articleScore(a, nowMs) }))
    .sort((a, b) => b._score - a._score || Number(b.publishedAtMs) - Number(a.publishedAtMs));

  const picked = [];
  const seenTitles = new Set();
  const categoryCount = new Map();
  const sourceCount = new Map();

  const isDuplicateTitle = (a) => {
    const norm = normalizeTitle(a.title);
    if (seenTitles.has(norm)) return true;
    return picked.some((p) => titlesAreNearDuplicates(p.title, a.title));
  };
  const take = (a) => {
    picked.push(a);
    seenTitles.add(normalizeTitle(a.title));
    const cat = String(a.category || "ai");
    const src = String(a.sourceName || "").trim().toLowerCase();
    categoryCount.set(cat, (categoryCount.get(cat) || 0) + 1);
    if (src) sourceCount.set(src, (sourceCount.get(src) || 0) + 1);
  };

  for (const pass of [1, 2]) {
    while (picked.length < limit) {
      let best = null;
      let bestAdjusted = -Infinity;
      for (const a of pool) {
        if (picked.includes(a) || isDuplicateTitle(a)) continue;
        const cat = String(a.category || "ai");
        const src = String(a.sourceName || "").trim().toLowerCase();
        if (pass === 1) {
          if ((categoryCount.get(cat) || 0) >= 3) continue;
          if (src && (sourceCount.get(src) || 0) >= 2) continue;
        }
        const adjusted =
          a._score -
          (categoryCount.get(cat) || 0) * 1.2 -
          (src ? (sourceCount.get(src) || 0) * 2.5 : 0);
        if (adjusted > bestAdjusted) {
          bestAdjusted = adjusted;
          best = a;
        }
      }
      if (!best) break;
      take(best);
    }
    if (picked.length >= limit) break;
  }

  return picked.map(({ _score, ...a }) => a);
}

// --- Personalization: topics, follows, per-subscriber selection --------------

// Normalized preferences with legacy defaults: a subscribed doc without the
// new fields means topics=[all], digestLength=short, no follows.
export function normalizePreferences(doc = {}) {
  const rawTopics = Array.isArray(doc.topics) ? doc.topics : [];
  let topics = [...new Set(rawTopics.map((t) => String(t || "").trim().toLowerCase()))]
    .filter((t) => TOPIC_IDS.includes(t));
  if (!topics.length || topics.includes("all")) topics = ["all"];
  const digestLength = String(doc.digestLength || "").trim().toLowerCase() === "full" ? "full" : "short";
  const followCompanies = [...new Set(
    (Array.isArray(doc.followCompanies) ? doc.followCompanies : [])
      .map((c) => String(c || "").trim().toLowerCase()),
  )].filter((c) => COMPANY_IDS.includes(c));
  const seenKw = new Set();
  const followKeywords = [];
  for (const kw of Array.isArray(doc.followKeywords) ? doc.followKeywords : []) {
    const clean = String(kw || "").replace(/\s+/g, " ").trim().slice(0, 60);
    const key = clean.toLowerCase();
    if (!clean || seenKw.has(key)) continue;
    seenKw.add(key);
    followKeywords.push(clean);
    if (followKeywords.length >= 20) break;
  }
  return { topics, digestLength, followCompanies, followKeywords };
}

// Topic mapping for an article. No business/Israel topics: there is no
// reliable mapping for them, so they are not offered.
export function articleTopics(article = {}) {
  const topics = new Set();
  const category = String(article.category || "").trim().toLowerCase();
  if (["models", "tools", "ai", "hardware", "security", "wonder", "research"].includes(category)) {
    topics.add(category);
  }
  if (article.isNewModel) topics.add("models");
  if (article.isNewTool) topics.add("tools");
  if (article.isResearch) topics.add("research");
  return topics;
}

function escapeRegExp(value) {
  return String(value).replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

const HEBREW_RE = /[\u0590-\u05FF]/;

// Does `phrase` appear in `text` as itself, not as part of a longer word?
// Latin phrases: alphanumeric word boundaries (meta != metadata, but
// "Meta AI" / "meta-ai" count). Hebrew phrases: an attached prefix letter
// is allowed (לגוגל), a following Hebrew letter is not (מטאפורה != מטא);
// maqaf/hyphen/space separators inside the phrase are interchangeable.
export function containsPhrase(text, phrase) {
  const hay = String(text || "");
  const needle = String(phrase || "").trim();
  if (!hay || !needle) return false;
  if (HEBREW_RE.test(needle)) {
    const body = needle.split(/[־\-\s]+/).filter(Boolean).map(escapeRegExp).join("[־\\-\\s]+");
    return new RegExp(`(?:^|[^\\u0590-\\u05FF])[והלבמכש]{0,2}${body}(?![\\u0590-\\u05FF])`).test(hay);
  }
  const body = needle.split(/\s+/).map(escapeRegExp).join("\\s+");
  return new RegExp(`(?<![A-Za-z0-9])${body}(?![A-Za-z0-9])`, "i").test(hay);
}

export function articleHaystack(article = {}) {
  if (typeof article._haystack === "string") return article._haystack;
  const terms = Array.isArray(article.terms) ? article.terms.join(" ") : String(article.terms || "");
  return [article.title, article.summary, article.bodyMarkdown, article.sourceName, terms]
    .map((v) => String(v || ""))
    .join("\n");
}

export function articleMatchesCompany(article, companyId) {
  const aliases = COMPANY_ALIASES[String(companyId || "").toLowerCase()] || [];
  if (!aliases.length) return false;
  const hay = articleHaystack(article);
  return aliases.some((alias) => containsPhrase(hay, alias));
}

// Follow match = followed company alias or followed keyword anywhere in
// title/summary/body/source/terms.
export function articleMatchesFollow(article, prefs) {
  const p = normalizePreferences(prefs || {});
  if (!p.followCompanies.length && !p.followKeywords.length) return false;
  const hay = articleHaystack(article);
  for (const companyId of p.followCompanies) {
    if ((COMPANY_ALIASES[companyId] || []).some((alias) => containsPhrase(hay, alias))) return true;
  }
  return p.followKeywords.some((kw) => containsPhrase(hay, kw));
}

// Candidate pool for personalization: last-7-days articles, best first,
// near-duplicate titles removed once (so per-subscriber picks never repeat
// a story), haystack precomputed for follow matching.
export function prepareArticlePool(articles, { nowMs = Date.now(), limit = 120 } = {}) {
  const cutoff = nowMs - ARTICLE_WINDOW_MS;
  const skew = 15 * 60 * 1000;
  const sorted = (articles || [])
    .filter((a) => a && String(a.title || "").trim())
    .filter((a) => {
      const t = Number(a.publishedAtMs || 0);
      return Number.isFinite(t) && t >= cutoff && t <= nowMs + skew;
    })
    .map((a) => ({ ...a, _score: articleScore(a, nowMs) }))
    .sort((a, b) => b._score - a._score || Number(b.publishedAtMs) - Number(a.publishedAtMs));
  const pool = [];
  for (const a of sorted) {
    if (pool.some((p) => titlesAreNearDuplicates(p.title, a.title))) continue;
    const { _score, ...rest } = a;
    pool.push({ ...rest, _haystack: articleHaystack(rest) });
    if (pool.length >= limit) break;
  }
  return pool;
}

// Per-subscriber digest selection.
//   primary: topic matches and/or follow matches (follows first), up to
//            5 (short) or 10 (full). topics=[all] means everything is
//            primary and there is no separate general section.
//   extra:   only when primary does not fill the digest and topics are
//            specific — general important articles, shown under
//            "עוד חשוב השבוע", never as a chosen topic.
export function selectForSubscriber(pool, rawPrefs = {}, { nowMs = Date.now() } = {}) {
  const prefs = normalizePreferences(rawPrefs);
  const limit = prefs.digestLength === "full" ? 10 : 5;
  const wantsAll = prefs.topics.includes("all");
  const annotated = (pool || []).map((a) => {
    const topics = articleTopics(a);
    return {
      article: a,
      score: articleScore(a, nowMs),
      topicMatch: wantsAll || prefs.topics.some((t) => topics.has(t)),
      followMatch: articleMatchesFollow(a, prefs),
    };
  });

  const greedyPick = (candidates, count, bonus) => {
    const picked = [];
    const categoryCount = new Map();
    const sourceCount = new Map();
    const remaining = [...candidates];
    while (picked.length < count && remaining.length) {
      let bestIdx = -1;
      let bestAdjusted = -Infinity;
      remaining.forEach((c, i) => {
        const cat = String(c.article.category || "ai");
        const src = String(c.article.sourceName || "").trim().toLowerCase();
        const adjusted =
          c.score + bonus(c) -
          (categoryCount.get(cat) || 0) * 1.2 -
          (src ? (sourceCount.get(src) || 0) * 2.5 : 0);
        if (adjusted > bestAdjusted) {
          bestAdjusted = adjusted;
          bestIdx = i;
        }
      });
      const [chosen] = remaining.splice(bestIdx, 1);
      picked.push(chosen);
      const cat = String(chosen.article.category || "ai");
      const src = String(chosen.article.sourceName || "").trim().toLowerCase();
      categoryCount.set(cat, (categoryCount.get(cat) || 0) + 1);
      if (src) sourceCount.set(src, (sourceCount.get(src) || 0) + 1);
    }
    return picked;
  };

  const primaryCandidates = annotated.filter((c) => c.topicMatch || c.followMatch);
  const primary = greedyPick(primaryCandidates, limit, (c) =>
    (c.followMatch ? 100 : 0) + (!wantsAll && c.topicMatch ? 20 : 0),
  );
  let extra = [];
  if (!wantsAll && primary.length < limit) {
    const chosen = new Set(primary.map((c) => c.article));
    extra = greedyPick(
      annotated.filter((c) => !chosen.has(c.article) && !c.topicMatch && !c.followMatch),
      limit - primary.length,
      () => 0,
    );
  }
  const primaryArticles = primary.map((c) => c.article);
  const extraArticles = extra.map((c) => c.article);
  return {
    prefs,
    limit,
    primary: primaryArticles,
    extra: extraArticles,
    articles: [...primaryArticles, ...extraArticles],
    primaryHeading: wantsAll ? null : "לפי הנושאים והמעקבים שלך",
  };
}

// --- Subscribers --------------------------------------------------------------

// Test sends go ONLY to the owner's address, never to an arbitrary
// --test-email value, so a stray env/CLI value cannot mail a stranger.
export const NEWSLETTER_TEST_EMAIL = "d0527102665@gmail.com";
export function isAllowedTestEmail(value) {
  return String(value || "").trim().toLowerCase() === NEWSLETTER_TEST_EMAIL;
}

export function filterSubscribers(docs) {
  const seen = new Set();
  const out = [];
  for (const d of docs || []) {
    if (!d || d.status !== "subscribed") continue;
    // Explicit consent=false never receives mail. Legacy docs created
    // before the consent field (consent undefined) stay eligible, as
    // documented above; new signups always store consent=true + pending.
    if (d.consent === false) continue;
    const email = String(d.email || "").trim();
    const token = String(d.unsubscribeToken || "").trim();
    if (!isValidEmail(email) || !token || !d.id) continue;
    const key = email.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    out.push({ id: String(d.id), email, unsubscribeToken: token, ...normalizePreferences(d) });
  }
  return out;
}

// --- Email building -------------------------------------------------------------

function shortSummary(article, maxChars = 220) {
  const raw = String(article.summary || article.bodyMarkdown || "")
    .replace(/[#>*_`[\]()!]/g, " ")
    .replace(/\s+/g, " ")
    .trim();
  if (raw.length <= maxChars) return raw;
  const cut = raw.slice(0, maxChars);
  const lastSpace = cut.lastIndexOf(" ");
  return `${cut.slice(0, lastSpace > 80 ? lastSpace : maxChars).trim()}…`;
}

function httpsImageUrl(article) {
  for (const field of ["imageThumbnailUrl", "imageUrl", "fallbackImageThumbnailUrl", "fallbackImageUrl"]) {
    const url = String(article[field] || "").trim();
    if (url.startsWith("https://")) return url;
  }
  return "";
}

// Digest email. `articles` = primary (topic/follow) picks, `extraArticles`
// = general fill shown under "עוד חשוב השבוע". digestLength short = one-line
// summary per article, full = wider summary.
export function buildEmail({
  articles,
  extraArticles = [],
  digestLength = "short",
  primaryHeading = null,
  siteUrl,
  unsubscribeUrl,
  date = new Date(),
  isTest = false,
}) {
  const dateLabel = formatHebrewDate(date);
  const subject = `${isTest ? "[בדיקה] " : ""}AI Pulse — סיכום השבוע בבינה מלאכותית · ${dateLabel}`;
  const base = normalizeSiteUrl(siteUrl);
  const summaryChars = digestLength === "full" ? 600 : 150;

  const testBannerHtml = isTest
    ? `<div style="background:#fff7e6;border:1px solid #f0c36d;border-radius:8px;padding:10px 14px;margin:0 0 16px;font-size:14px;">זהו מייל בדיקה. קישור ההסרה שבתחתית אינו פעיל.</div>`
    : "";
  const testBannerText = isTest ? "זהו מייל בדיקה. קישור ההסרה שבתחתית אינו פעיל.\n\n" : "";

  const cardHtml = (a) => {
      const url = escapeHtml(buildArticleUrl(base, a.id));
      const cat = CATEGORY_LABELS[a.category] || "";
      const meta = [cat, String(a.sourceName || "").trim()].filter(Boolean).join(" · ");
      const img = httpsImageUrl(a);
      const imgHtml = img
        ? `<a href="${url}"><img src="${escapeHtml(img)}" alt="${escapeHtml(a.title)}" width="560" style="display:block;width:100%;max-width:560px;height:auto;border-radius:10px;margin:0 0 10px;" /></a>`
        : "";
      return `<div style="border:1px solid #e6e6ef;border-radius:12px;padding:16px;margin:0 0 14px;background:#ffffff;">
${imgHtml}<div style="font-size:12px;color:#7c3aed;font-weight:bold;margin:0 0 6px;">${escapeHtml(meta)}</div>
<h2 style="font-size:19px;line-height:1.35;margin:0 0 8px;"><a href="${url}" style="color:#14142b;text-decoration:none;">${escapeHtml(a.title)}</a></h2>
<p style="font-size:15px;line-height:1.6;color:#3c3c50;margin:0 0 10px;">${escapeHtml(shortSummary(a, summaryChars))}</p>
<a href="${url}" style="font-size:14px;font-weight:bold;color:#2563eb;text-decoration:none;">לקריאת הכתבה ←</a>
</div>`;
  };
  const sectionHeadingHtml = (label) =>
    `<h2 style="font-size:17px;color:#14142b;margin:20px 0 12px;">${escapeHtml(label)}</h2>`;
  const noMatchNote = !articles.length && extraArticles.length
    ? "לא נמצאו השבוע כתבות בנושאים שבחרת, אז הבאנו את החשובות ביותר."
    : "";
  const cardsHtml = [
    primaryHeading && articles.length ? sectionHeadingHtml(primaryHeading) : "",
    articles.map(cardHtml).join("\n"),
    extraArticles.length ? sectionHeadingHtml("עוד חשוב השבוע") : "",
    noMatchNote ? `<p style="font-size:14px;color:#6b6b80;margin:0 0 12px;">${escapeHtml(noMatchNote)}</p>` : "",
    extraArticles.map(cardHtml).join("\n"),
  ].filter(Boolean).join("\n");

  const html = `<!DOCTYPE html>
<html lang="he" dir="rtl">
<head><meta charset="utf-8" /><meta name="viewport" content="width=device-width,initial-scale=1" /><title>${escapeHtml(subject)}</title></head>
<body style="margin:0;padding:0;background:#f5f5fa;font-family:Arial,'Helvetica Neue',sans-serif;">
<div dir="rtl" style="max-width:600px;margin:0 auto;padding:20px 14px;">
<div style="background:linear-gradient(135deg,#00a8cc,#8b5cf6,#ec4899);border-radius:14px;padding:22px 18px;margin:0 0 18px;color:#ffffff;">
<div style="font-size:26px;font-weight:bold;">AI Pulse</div>
<div style="font-size:15px;margin-top:4px;">סיכום השבוע בבינה מלאכותית</div>
<div style="font-size:13px;margin-top:6px;opacity:.92;">${escapeHtml(dateLabel)}</div>
</div>
${testBannerHtml}
${cardsHtml}
<div style="text-align:center;font-size:13px;color:#6b6b80;line-height:1.7;padding:10px 6px 4px;">
קיבלת את המייל כי נרשמת לעדכוני AI Pulse.<br />
<a href="${escapeHtml(base)}/" style="color:#2563eb;">לאתר AI Pulse</a>
· <a href="${escapeHtml(unsubscribeUrl)}" style="color:#6b6b80;">הסרה מרשימת התפוצה</a>
</div>
</div>
</body>
</html>`;

  const cardText = (a, i) => {
    const cat = CATEGORY_LABELS[a.category] || "";
    const meta = [cat, String(a.sourceName || "").trim()].filter(Boolean).join(" · ");
    return [
      `${i + 1}. ${String(a.title || "").trim()}`,
      meta,
      shortSummary(a, summaryChars),
      buildArticleUrl(base, a.id),
    ]
      .filter(Boolean)
      .join("\n");
  };
  const cardsText = [
    primaryHeading && articles.length ? `== ${primaryHeading} ==` : "",
    articles.map(cardText).join("\n\n"),
    extraArticles.length ? "== עוד חשוב השבוע ==" : "",
    noMatchNote,
    extraArticles.map((a, i) => cardText(a, articles.length + i)).join("\n\n"),
  ].filter(Boolean).join("\n\n");

  const text = `AI Pulse — סיכום השבוע בבינה מלאכותית
${dateLabel}

${testBannerText}${cardsText}

לאתר AI Pulse: ${base}/
להסרה מרשימת התפוצה: ${unsubscribeUrl}
`;

  return { subject, html, text };
}

// Simple Hebrew RTL shell for confirmation / welcome emails.
function simpleEmail({ subject, heading, bodyHtml, bodyText, siteUrl, unsubscribeUrl }) {
  const base = normalizeSiteUrl(siteUrl);
  const footerHtml = unsubscribeUrl
    ? `<a href="${escapeHtml(base)}/" style="color:#2563eb;">לאתר AI Pulse</a> · <a href="${escapeHtml(unsubscribeUrl)}" style="color:#6b6b80;">הסרה מרשימת התפוצה</a>`
    : `<a href="${escapeHtml(base)}/" style="color:#2563eb;">לאתר AI Pulse</a>`;
  const html = `<!DOCTYPE html>
<html lang="he" dir="rtl">
<head><meta charset="utf-8" /><meta name="viewport" content="width=device-width,initial-scale=1" /><title>${escapeHtml(subject)}</title></head>
<body style="margin:0;padding:0;background:#f5f5fa;font-family:Arial,'Helvetica Neue',sans-serif;">
<div dir="rtl" style="max-width:600px;margin:0 auto;padding:20px 14px;">
<div style="background:linear-gradient(135deg,#00a8cc,#8b5cf6,#ec4899);border-radius:14px;padding:22px 18px;margin:0 0 18px;color:#ffffff;">
<div style="font-size:26px;font-weight:bold;">AI Pulse</div>
<div style="font-size:15px;margin-top:4px;">${escapeHtml(heading)}</div>
</div>
<div style="border:1px solid #e6e6ef;border-radius:12px;padding:18px;background:#ffffff;font-size:15px;line-height:1.7;color:#3c3c50;">
${bodyHtml}
</div>
<div style="text-align:center;font-size:13px;color:#6b6b80;line-height:1.7;padding:12px 6px 4px;">${footerHtml}</div>
</div>
</body>
</html>`;
  const text = `AI Pulse — ${heading}

${bodyText}

לאתר AI Pulse: ${base}/${unsubscribeUrl ? `\nלהסרה מרשימת התפוצה: ${unsubscribeUrl}` : ""}
`;
  return { subject, html, text };
}

export function buildConfirmationEmail({ siteUrl, confirmUrl, unsubscribeUrl = "", isTest = false }) {
  const subject = `${isTest ? "[בדיקה] " : ""}AI Pulse — אישור הרשמה לניוזלטר`;
  const testNote = isTest ? "זהו מייל בדיקה. קישור האישור אינו פעיל.\n\n" : "";
  const testNoteHtml = isTest
    ? `<p style="background:#fff7e6;border:1px solid #f0c36d;border-radius:8px;padding:10px 14px;">זהו מייל בדיקה. קישור האישור אינו פעיל.</p>`
    : "";
  return simpleEmail({
    subject,
    heading: "אישור הרשמה לניוזלטר",
    siteUrl,
    unsubscribeUrl,
    bodyHtml: `${testNoteHtml}<p style="margin:0 0 12px;">שלום, נרשמת לעדכוני AI Pulse — סיכום שבועי בעברית של החשוב בבינה מלאכותית, בכל יום חמישי בערב.</p>
<p style="margin:0 0 16px;">כדי להשלים את ההרשמה, לחצו על הכפתור:</p>
<p style="text-align:center;margin:0 0 16px;"><a href="${escapeHtml(confirmUrl)}" style="display:inline-block;background:#2563eb;color:#ffffff;font-weight:bold;font-size:16px;text-decoration:none;border-radius:10px;padding:12px 28px;">אישור ההרשמה</a></p>
<p style="margin:0 0 12px;font-size:13px;color:#6b6b80;">אם הכפתור לא עובד, אפשר להעתיק את הקישור לדפדפן:<br /><a href="${escapeHtml(confirmUrl)}" style="color:#2563eb;word-break:break-all;">${escapeHtml(confirmUrl)}</a></p>
<p style="margin:0;font-size:13px;color:#6b6b80;">לא נרשמתם? פשוט התעלמו מהמייל הזה — בלי אישור לא יישלחו אליכם עדכונים.</p>`,
    bodyText: `${testNote}שלום, נרשמת לעדכוני AI Pulse — סיכום שבועי בעברית של החשוב בבינה מלאכותית, בכל יום חמישי בערב.

כדי להשלים את ההרשמה, היכנסו לקישור:
${confirmUrl}

לא נרשמתם? פשוט התעלמו מהמייל הזה — בלי אישור לא יישלחו אליכם עדכונים.`,
  });
}

export function buildWelcomeEmail({ siteUrl, unsubscribeUrl, prefs = {}, isTest = false }) {
  const subject = `${isTest ? "[בדיקה] " : ""}AI Pulse — ברוכים הבאים לניוזלטר`;
  const p = normalizePreferences(prefs);
  const lines = [
    `נושאים: ${p.topics.map((t) => TOPIC_LABELS[t] || t).join(", ")}`,
    `אורך התמצית: ${p.digestLength === "full" ? "מלאה (עד 10 כתבות)" : "קצרה (עד 5 כתבות)"}`,
  ];
  if (p.followCompanies.length) {
    lines.push(`חברות במעקב: ${p.followCompanies.map((c) => COMPANY_LABELS[c] || c).join(", ")}`);
  }
  if (p.followKeywords.length) lines.push(`מילות מעקב: ${p.followKeywords.join(", ")}`);
  const prefsHtml = lines.map((l) => `<li>${escapeHtml(l)}</li>`).join("");
  return simpleEmail({
    subject,
    heading: "ברוכים הבאים לניוזלטר",
    siteUrl,
    unsubscribeUrl,
    bodyHtml: `<p style="margin:0 0 12px;">ההרשמה אושרה, תודה שהצטרפתם ל־AI Pulse.</p>
<p style="margin:0 0 12px;">בכל יום חמישי בערב תקבלו תמצית שבועית בעברית של החשוב בבינה מלאכותית, לפי הבחירות שלכם:</p>
<ul style="margin:0 0 12px;padding-inline-start:20px;">${prefsHtml}</ul>
<p style="margin:0;font-size:13px;color:#6b6b80;">אפשר להסיר את ההרשמה בכל עת מהקישור שבתחתית המייל.</p>`,
    bodyText: `ההרשמה אושרה, תודה שהצטרפתם ל־AI Pulse.

בכל יום חמישי בערב תקבלו תמצית שבועית בעברית של החשוב בבינה מלאכותית, לפי הבחירות שלכם:
${lines.map((l) => `- ${l}`).join("\n")}

אפשר להסיר את ההרשמה בכל עת מהקישור שבתחתית המייל.`,
  });
}

// --- Dedupe decision (pure part) ------------------------------------------------

// meta = current meta/newsletter data (or null). Returns what a regular send
// should do before claiming.
export function dedupeDecision(meta, weekId, nowMs = Date.now()) {
  if (!meta || meta.weekId !== weekId) return { action: "claim" };
  if (meta.status === "sent") return { action: "skip", reason: "already-sent" };
  if (meta.status === "sending") {
    const claimedAt = Number(meta.claimedAtMs || 0);
    if (claimedAt && nowMs - claimedAt < CLAIM_TTL_MS) {
      return { action: "skip", reason: "send-in-progress" };
    }
    return { action: "claim", reason: "stale-claim" };
  }
  // "failed" or anything else: a retry is allowed.
  return { action: "claim", reason: "previous-attempt-failed" };
}

// --- Auto eligibility (confirmation / welcome) ------------------------------------

// Firestore Timestamp | Date | epoch ms | ISO string -> ms, else null.
export function timestampMs(value) {
  if (value == null) return null;
  if (typeof value === "number") return Number.isFinite(value) ? value : null;
  if (value instanceof Date) return Number.isFinite(value.getTime()) ? value.getTime() : null;
  if (typeof value === "string") {
    const t = Date.parse(value);
    return Number.isFinite(t) ? t : null;
  }
  if (typeof value.toMillis === "function") {
    const t = value.toMillis();
    return Number.isFinite(t) ? t : null;
  }
  const seconds = value.seconds ?? value._seconds;
  if (typeof seconds === "number") {
    const nanos = value.nanoseconds ?? value._nanoseconds ?? 0;
    return seconds * 1000 + Math.floor(nanos / 1e6);
  }
  return null;
}

// Confirmation email eligibility for a pending subscriber.
// First send: confirmationSentAt null/missing. Resend: only when the user
// asked again (confirmationRequestedAt > confirmationSentAt) and at least
// 15 minutes passed since the last send.
export function confirmationEligibility(doc = {}, nowMs = Date.now()) {
  if (!doc || doc.status !== "pending") return { eligible: false, reason: "not-pending" };
  if (!doc.id || !isValidEmail(String(doc.email || "").trim())) return { eligible: false, reason: "invalid-email" };
  if (!String(doc.confirmationToken || "").trim()) return { eligible: false, reason: "missing-confirmation-token" };
  if (doc.confirmationSentAt == null) return { eligible: true, reason: "first-send" };
  const sentAt = timestampMs(doc.confirmationSentAt);
  if (sentAt == null) return { eligible: false, reason: "invalid-confirmation-sent-at" };
  const requestedAt = timestampMs(doc.confirmationRequestedAt);
  if (requestedAt == null || requestedAt <= sentAt) return { eligible: false, reason: "no-new-request" };
  if (nowMs - sentAt < CONFIRMATION_RESEND_MS) return { eligible: false, reason: "resend-too-soon" };
  return { eligible: true, reason: "resend" };
}

// Welcome email eligibility. Legacy subscribed docs without confirmedAt are
// NOT eligible: existing subscribers must not get a sudden welcome email.
// They still receive the Thursday digest with default preferences.
export function welcomeEligibility(doc = {}) {
  if (!doc || doc.status !== "subscribed") return { eligible: false, reason: "not-subscribed" };
  if (!doc.id || !isValidEmail(String(doc.email || "").trim())) return { eligible: false, reason: "invalid-email" };
  if (!String(doc.unsubscribeToken || "").trim()) return { eligible: false, reason: "missing-unsubscribe-token" };
  if (doc.welcomeSentAt != null) return { eligible: false, reason: "welcome-already-sent" };
  if (timestampMs(doc.confirmedAt) == null) return { eligible: false, reason: "legacy-no-confirmed-at" };
  return { eligible: true, reason: "welcome" };
}

export function classifyAutoCandidate(doc = {}, nowMs = Date.now()) {
  if (doc?.status === "pending") {
    const r = confirmationEligibility(doc, nowMs);
    return { kind: r.eligible ? "confirmation" : null, reason: r.reason };
  }
  if (doc?.status === "subscribed") {
    const r = welcomeEligibility(doc);
    return { kind: r.eligible ? "welcome" : null, reason: r.reason };
  }
  return { kind: null, reason: "other-status" };
}

// --- Brevo sending (fetch injected for tests) ------------------------------------

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

export async function sendViaBrevo({ config, toEmail, subject, html, text, unsubscribeUrl, weekId, tags, fetchFn = fetch }) {
  const payload = {
    sender: { name: config.fromName, email: config.fromEmail },
    to: [{ email: toEmail }],
    subject,
    htmlContent: html,
    textContent: text,
    ...(unsubscribeUrl ? { headers: { "List-Unsubscribe": `<${unsubscribeUrl}>` } } : {}),
    tags: tags?.length ? tags : ["ai-pulse-newsletter", weekId].filter(Boolean),
  };
  let lastError = "unknown";
  for (let attempt = 1; attempt <= 2; attempt++) {
    try {
      const res = await fetchFn(BREVO_ENDPOINT, {
        method: "POST",
        headers: {
          "api-key": config.brevoApiKey,
          "content-type": "application/json",
          accept: "application/json",
        },
        body: JSON.stringify(payload),
        signal: AbortSignal.timeout(15000),
      });
      if (res.ok) return { ok: true, status: res.status };
      // Log-safe: status + Brevo error code only (messages can echo emails).
      let code = "";
      try {
        code = String((await res.json())?.code || "");
      } catch { /* ignore */ }
      lastError = `http-${res.status}${code ? `-${code}` : ""}`;
      if (res.status !== 429 && res.status < 500) break; // no retry on 4xx
    } catch (err) {
      lastError = err?.name === "TimeoutError" ? "timeout" : "network-error";
    }
    if (attempt === 1) await sleep(1500);
  }
  return { ok: false, error: lastError };
}

// Personal email per subscriber: article selection by their topics/follows
// and digest length, personal unsubscribe link, small batches. `articles`
// is the candidate pool (prepareArticlePool). Returns the union of article
// ids actually included in sent/attempted digests.
export async function sendToSubscribers({ subscribers, articles, config, weekId, date, fetchFn = fetch, batchSize = 5, batchDelayMs = 300, claimFn = null, releaseFn = null }) {
  let sent = 0;
  let failed = 0;
  let skipped = 0;
  const failureKinds = {};
  const articleIds = new Set();
  const nowMs = (date || new Date()).getTime();
  for (let i = 0; i < subscribers.length; i += batchSize) {
    const batch = subscribers.slice(i, i + batchSize);
    const results = await Promise.all(
      batch.map(async (sub) => {
        // Per-subscriber weekly claim BEFORE sending: if the run dies
        // after some sends but before markSent, the stale week claim
        // used to resend the digest to everyone already served.
        let claim = null;
        if (claimFn && sub.id) {
          claim = await claimFn(String(sub.id), weekId, nowMs);
          if (!claim?.claimed) return { ok: false, skipped: true };
        }
        const selection = selectForSubscriber(articles, sub, { nowMs });
        for (const a of selection.articles) if (a.id) articleIds.add(String(a.id));
        const unsubscribeUrl = buildUnsubscribeUrl(config.siteUrl, sub.id, sub.unsubscribeToken);
        const email = buildEmail({
          articles: selection.primary,
          extraArticles: selection.extra,
          digestLength: selection.prefs.digestLength,
          primaryHeading: selection.primaryHeading,
          siteUrl: config.siteUrl,
          unsubscribeUrl,
          date,
        });
        const result = await sendViaBrevo({
          config,
          toEmail: sub.email,
          ...email,
          unsubscribeUrl,
          weekId,
          fetchFn,
        });
        if (!result.ok && claim && releaseFn && sub.id) {
          // Failed send: release the claim so a retry may serve them.
          try { await releaseFn(String(sub.id), weekId, claim.previousWeekId ?? null); } catch { /* keep claim */ }
        }
        return result;
      }),
    );
    for (const r of results) {
      if (r.ok) sent++;
      else if (r.skipped) skipped++;
      else {
        failed++;
        failureKinds[r.error] = (failureKinds[r.error] || 0) + 1;
      }
    }
    if (i + batchSize < subscribers.length && batchDelayMs > 0) await sleep(batchDelayMs);
  }
  return { sent, failed, skipped, failureKinds, articleIds: [...articleIds] };
}

// --- Orchestration (db injected; see Firestore adapter below) ---------------------
//
// db interface:
//   getRecentArticles(cutoffMs) -> [{id, ...article}]
//   getSubscribers()            -> [{id, ...doc}]  subscribed only (digest)
//   getAutoCandidates()         -> [{id, ...doc}]  pending + subscribed
//   claimWeek(weekId, nowMs)    -> {claimed:boolean, reason?}
//   markSent(weekId, data) / markFailed(weekId, data)
//   claimAutoSend(id, kind, nowMs) -> {claimed, previousMs, reason?}
//       transactional claim of confirmationSentAt/welcomeSentAt with
//       eligibility re-checked inside the transaction
//   releaseAutoClaim(id, kind, claimMs, previousMs) -> boolean
//       restores the field only if it still holds our claim value

// Auto mode: confirmation emails to pending subscribers and welcome emails
// to newly confirmed subscribers. Counts-only logs (never emails/tokens).
// Dry-run reports eligibility and writes no claim; test sends one sample
// confirmation email to the test address only and writes no claim.
export async function runAutoNewsletter({
  mode = "send",
  testEmail = "",
  config,
  db,
  fetchFn = fetch,
  now = new Date(),
  log = console,
  allowShabbat = false,
}) {
  const nowMs = now.getTime();

  if (mode === "test") {
    if (!isAllowedTestEmail(testEmail)) {
      log.error("ERROR: test email is restricted to the owner address only.");
      return { exitCode: 1, error: "invalid-test-email", kind: "auto" };
    }
    const unsubscribeUrl = buildUnsubscribeUrl(config.siteUrl, "test", "test-inactive");
    const email = buildConfirmationEmail({
      siteUrl: config.siteUrl,
      confirmUrl: buildConfirmUrl(config.siteUrl, "test", "test-inactive"),
      unsubscribeUrl,
      isTest: true,
    });
    const result = await sendViaBrevo({
      config,
      toEmail: testEmail,
      ...email,
      unsubscribeUrl,
      tags: ["ai-pulse-newsletter-confirmation-test"],
      fetchFn,
    });
    if (!result.ok) {
      log.error(`ERROR: test confirmation email failed (${result.error}). Check BREVO_API_KEY and that NEWSLETTER_FROM_EMAIL is a verified Brevo sender.`);
      return { exitCode: 1, error: result.error, kind: "auto" };
    }
    log.log("Test confirmation email sent to the test address only. No claims written.");
    return { exitCode: 0, test: true, kind: "auto" };
  }

  const quiet = isShabbatQuiet(now);
  // Shabbat quiet binds scheduled runs. An explicit manual run
  // (workflow_dispatch / local CLI) or --allow-shabbat bypasses it.
  const bypassQuiet = allowShabbat || config.trigger !== "schedule";
  if (mode === "send" && quiet && !bypassQuiet) {
    const p = jerusalemLocalParts(now);
    log.log(
      `Skipping auto sends: Shabbat quiet (Fri 15:00-Sat 20:00 Asia/Jerusalem, ` +
        `local ${p.weekday} ${String(p.hour).padStart(2, "0")}:${String(p.minute).padStart(2, "0")}). ` +
        `Pending confirmations/welcomes wait for the next run after Saturday 20:00.`,
    );
    return { exitCode: 0, skipped: "shabbat-quiet", kind: "auto" };
  }

  const candidates = db.getAutoCandidates ? await db.getAutoCandidates() : await db.getSubscribers();
  const eligible = [];
  const ineligibleReasons = {};
  for (const doc of candidates || []) {
    const { kind, reason } = classifyAutoCandidate(doc, nowMs);
    if (kind) eligible.push({ doc, kind });
    else ineligibleReasons[reason] = (ineligibleReasons[reason] || 0) + 1;
  }
  const confirmCount = eligible.filter((e) => e.kind === "confirmation").length;
  const welcomeCount = eligible.length - confirmCount;
  log.log(
    `Auto candidates: ${(candidates || []).length} pending/subscribed, eligible ` +
      `${confirmCount} confirmation(s), ${welcomeCount} welcome(s)` +
      (Object.keys(ineligibleReasons).length ? `; ineligible: ${JSON.stringify(ineligibleReasons)}` : "") +
      (quiet ? " (Shabbat quiet now; scheduled runs would skip)" : "") + ".",
  );

  if (mode === "dry-run") {
    log.log(`Dry run OK: would send ${confirmCount} confirmation(s) and ${welcomeCount} welcome(s). Nothing sent, no claims written.`);
    return { exitCode: 0, dryRun: true, kind: "auto", confirmCount, welcomeCount };
  }
  if (!eligible.length) {
    log.log("Skipping: no eligible confirmation/welcome emails.");
    return { exitCode: 0, skipped: "no-eligible", kind: "auto", confirmCount: 0, welcomeCount: 0 };
  }

  // Bound one auto run: public signup is unauthenticated, so a burst (or
  // abuse) of pending signups must not burn the whole Brevo daily quota in
  // a single run. Confirmations go first; the rest wait for the next
  // 30-minute run (claims/eligibility make deferral safe).
  const AUTO_MAX_PER_RUN = 50;
  const eligibleThisRun = [...eligible]
    .sort((a, b) => (a.kind === b.kind ? 0 : a.kind === "confirmation" ? -1 : 1))
    .slice(0, AUTO_MAX_PER_RUN);
  if (eligibleThisRun.length < eligible.length) {
    log.log(`Auto cap: sending ${eligibleThisRun.length}/${eligible.length} this run; the rest wait for the next run.`);
  }
  let sent = 0;
  let failed = 0;
  let claimSkipped = 0;
  const failureKinds = {};
  const batchSize = 5;
  for (let i = 0; i < eligibleThisRun.length; i += batchSize) {
    const batch = eligibleThisRun.slice(i, i + batchSize);
    const results = await Promise.all(batch.map(async ({ doc, kind }) => {
      // Transactional claim first: overlapping runs re-check eligibility
      // inside the transaction, so only one of them sends.
      const claim = await db.claimAutoSend(String(doc.id), kind, nowMs);
      if (!claim.claimed) return { outcome: "claim-skipped" };
      const unsubscribeToken = String(doc.unsubscribeToken || "").trim();
      const unsubscribeUrl = unsubscribeToken
        ? buildUnsubscribeUrl(config.siteUrl, doc.id, unsubscribeToken)
        : "";
      const email = kind === "confirmation"
        ? buildConfirmationEmail({
            siteUrl: config.siteUrl,
            confirmUrl: buildConfirmUrl(config.siteUrl, doc.id, String(doc.confirmationToken).trim()),
            unsubscribeUrl,
          })
        : buildWelcomeEmail({ siteUrl: config.siteUrl, unsubscribeUrl, prefs: doc });
      const result = await sendViaBrevo({
        config,
        toEmail: String(doc.email).trim(),
        ...email,
        unsubscribeUrl: unsubscribeUrl || undefined,
        tags: [`ai-pulse-newsletter-${kind}`],
        fetchFn,
      });
      if (result.ok) return { outcome: "sent" };
      // Send failed: restore the claimed field to its previous value, but
      // only if the claim is still ours (checked in the transaction).
      try {
        await db.releaseAutoClaim(String(doc.id), kind, nowMs, claim.previousMs ?? null);
      } catch {
        log.log("Warning: could not release a failed auto claim; that subscriber may need a re-request (confirmation) or manual check (welcome).");
      }
      return { outcome: "failed", error: result.error };
    }));
    for (const r of results) {
      if (r.outcome === "sent") sent++;
      else if (r.outcome === "claim-skipped") claimSkipped++;
      else {
        failed++;
        failureKinds[r.error] = (failureKinds[r.error] || 0) + 1;
      }
    }
    if (i + batchSize < eligibleThisRun.length) await sleep(300);
  }
  log.log(
    `Auto send finished: ${sent} sent, ${failed} failed, ${claimSkipped} claim-skipped ` +
      `out of ${eligibleThisRun.length} attempted (${eligible.length} eligible).` +
      (failed ? ` Failure kinds: ${JSON.stringify(failureKinds)}` : ""),
  );
  if (sent === 0 && failed > 0) {
    log.error("ERROR: every auto send failed; claims were released so a later run can retry. Check Brevo key/sender verification.");
    return { exitCode: 1, error: "all-auto-sends-failed", kind: "auto", sent, failed, claimSkipped };
  }
  return { exitCode: 0, kind: "auto", sent, failed, claimSkipped, confirmCount, welcomeCount };
}

export async function runNewsletter({ mode, kind = "digest", testEmail = "", config, db, fetchFn = fetch, now = new Date(), log = console, allowShabbat = false }) {
  const nowMs = now.getTime();
  const weekId = weekIdForDate(now);

  if (kind === "auto" || mode === "auto") {
    return runAutoNewsletter({
      mode: mode === "auto" ? "send" : mode,
      testEmail,
      config,
      db,
      fetchFn,
      now,
      log,
      allowShabbat,
    });
  }

  if (mode === "send" && config.trigger === "schedule" && !isInSendWindow(now)) {
    const p = jerusalemLocalParts(now);
    log.log(
      `Skipping: scheduled run outside the Thursday 19:00-20:59 Asia/Jerusalem window ` +
        `(local ${p.weekday} ${String(p.hour).padStart(2, "0")}:${String(p.minute).padStart(2, "0")}). ` +
        `The other Thursday run covers the 19:00 target; dedupe weekId=${weekId}.`,
    );
    return { exitCode: 0, skipped: "outside-window", weekId };
  }

  const rawArticles = await db.getRecentArticles(nowMs - ARTICLE_WINDOW_MS);
  // Pool for per-subscriber personalization; `articles` is the default
  // short-digest sample used by dry-run/test.
  const pool = prepareArticlePool(rawArticles, { nowMs });
  const articles = selectArticles(rawArticles, { nowMs, limit: 5 });
  log.log(`Articles: ${rawArticles.length} in last 7 days, pool ${pool.length}, sample ${articles.length} (weekId=${weekId}).`);
  if (!pool.length) {
    log.log("Skipping: no articles from the last 7 days, nothing to send.");
    return { exitCode: 0, skipped: "no-articles", weekId };
  }

  if (mode === "dry-run") {
    const subscribers = filterSubscribers(await db.getSubscribers());
    const sample = buildEmail({
      articles,
      siteUrl: config.siteUrl,
      unsubscribeUrl: buildUnsubscribeUrl(config.siteUrl, "DRY_RUN", "DRY_RUN"),
      date: now,
    });
    log.log(
      `Dry run OK: would send "${sample.subject}" to ${subscribers.length} subscriber(s); ` +
        `html ${sample.html.length} chars, text ${sample.text.length} chars. Nothing sent, dedupe untouched.`,
    );
    for (const a of articles) log.log(`  - [${a.category || "?"}] ${a.title}`);
    return { exitCode: 0, dryRun: true, weekId, articleCount: articles.length, subscriberCount: subscribers.length };
  }

  if (mode === "test") {
    if (!isAllowedTestEmail(testEmail)) {
      log.error("ERROR: test email is restricted to the owner address only.");
      return { exitCode: 1, error: "invalid-test-email", weekId };
    }
    const unsubscribeUrl = buildUnsubscribeUrl(config.siteUrl, "test", "test-inactive");
    const email = buildEmail({ articles, siteUrl: config.siteUrl, unsubscribeUrl, date: now, isTest: true });
    const result = await sendViaBrevo({
      config,
      toEmail: testEmail,
      ...email,
      unsubscribeUrl,
      weekId,
      fetchFn,
    });
    if (!result.ok) {
      log.error(`ERROR: test email failed (${result.error}). Check BREVO_API_KEY and that NEWSLETTER_FROM_EMAIL is a verified Brevo sender.`);
      return { exitCode: 1, error: result.error, weekId };
    }
    log.log("Test email sent to the test address only. Dedupe untouched.");
    return { exitCode: 0, test: true, weekId, articleCount: articles.length };
  }

  // Regular send.
  const subscribers = filterSubscribers(await db.getSubscribers());
  log.log(`Subscribers: ${subscribers.length} eligible (status=subscribed, valid email + token).`);
  if (!subscribers.length) {
    log.log("Skipping: no eligible subscribers, nothing to send.");
    return { exitCode: 0, skipped: "no-subscribers", weekId };
  }

  const claim = await db.claimWeek(weekId, nowMs);
  if (!claim.claimed) {
    log.log(
      claim.reason === "already-sent"
        ? `Skipping: newsletter for ${weekId} was already sent (weekly dedupe).`
        : `Skipping: another send for ${weekId} is in progress (claim < 30 min old).`,
    );
    return { exitCode: 0, skipped: claim.reason, weekId };
  }

  const { sent, failed, skipped = 0, failureKinds, articleIds } = await sendToSubscribers({
    subscribers,
    articles: pool,
    config,
    weekId,
    date: now,
    fetchFn,
    claimFn: db.claimDigestSend ? db.claimDigestSend.bind(db) : null,
    releaseFn: db.releaseDigestClaim ? db.releaseDigestClaim.bind(db) : null,
  });
  log.log(`Send finished: ${sent} sent, ${failed} failed, ${skipped} already-served out of ${subscribers.length}.` +
    (failed ? ` Failure kinds: ${JSON.stringify(failureKinds)}` : ""));

  if (sent === 0 && failed === 0 && skipped > 0) {
    // A previous attempt already delivered to everyone claimable; marking
    // failed here would invite a duplicate resend to all of them.
    await db.markSent(weekId, { sent, failed, articleIds, nowMs: Date.now() });
    log.log(`Week ${weekId} already delivered by a previous attempt; marked sent, no duplicates.`);
    return { exitCode: 0, weekId, sent, failed, skipped, articleCount: articleIds.length };
  }
  if (sent === 0) {
    await db.markFailed(weekId, { sent, failed, articleIds, nowMs: Date.now() });
    log.error("ERROR: every send failed; dedupe marked 'failed' so a later run can retry. Check Brevo key/sender verification.");
    return { exitCode: 1, error: "all-sends-failed", weekId, sent, failed };
  }

  await db.markSent(weekId, { sent, failed, articleIds, nowMs: Date.now() });
  if (failed) {
    log.log(`Warning: ${failed} send(s) failed but ${sent} succeeded; week ${weekId} marked sent (no resend to everyone).`);
  }
  return { exitCode: 0, weekId, sent, failed, articleCount: articleIds.length };
}

// --- Firestore adapter (same Firebase Admin / OIDC pattern as fetch-news.mjs) ----

async function createFirestoreDb(env) {
  // Dynamic import so unit tests of the pure functions need no node_modules.
  const { initializeApp, cert } = await import("firebase-admin/app");
  const { getFirestore, FieldValue, Timestamp } = await import("firebase-admin/firestore");

  const serviceAccountJson = env.FIREBASE_SERVICE_ACCOUNT || "";
  const databaseId = env.FIREBASE_DATABASE_ID || DEFAULT_DATABASE_ID;
  let app;
  if (serviceAccountJson) {
    let serviceAccountObj;
    try {
      serviceAccountObj = JSON.parse(serviceAccountJson);
    } catch (err) {
      throw new Error(`FIREBASE_SERVICE_ACCOUNT is not valid JSON: ${err.message}`);
    }
    app = initializeApp({ credential: cert(serviceAccountObj) });
  } else {
    // GitHub Actions: Workload Identity Federation provides ADC credentials.
    app = initializeApp({ projectId: FIREBASE_PROJECT_ID });
  }
  const db = getFirestore(app, databaseId);
  const metaRef = db.collection("meta").doc("newsletter");

  return {
    async getRecentArticles(cutoffMs) {
      const snap = await db
        .collection("articles")
        .where("publishedAtMs", ">=", cutoffMs)
        .orderBy("publishedAtMs", "desc")
        .limit(300)
        .get();
      return snap.docs.map((d) => ({ id: d.id, ...d.data() }));
    },
    async getSubscribers() {
      const snap = await db
        .collection("newsletterSubscribers")
        .where("status", "==", "subscribed")
        .limit(5000)
        .get();
      if (snap.size >= 5000) {
        console.warn("Warning: subscriber query hit the 5000 cap; some subscribers may be skipped.");
      }
      return snap.docs.map((d) => ({ id: d.id, ...d.data() }));
    },
    async getAutoCandidates() {
      // Read-quota: this runs every 30 minutes and used to read EVERY
      // pending+subscribed subscriber (48x/day), which alone can exhaust
      // the Spark daily reads as the list grows. Only two groups can be
      // eligible: pending (confirmation) and welcomeSentAt==null
      // (welcome; explicit null is required by the create rules, and
      // legacy docs without it are welcome-ineligible anyway).
      const byId = new Map();
      const queries = [
        ["pending", db.collection("newsletterSubscribers").where("status", "==", "pending")],
        ["welcome-pending", db.collection("newsletterSubscribers").where("welcomeSentAt", "==", null)],
      ];
      for (const [label, query] of queries) {
        const snap = await query.limit(5000).get();
        if (snap.size >= 5000) {
          console.warn(`Warning: auto candidate query (${label}) hit the 5000 cap; some may be skipped this run.`);
        }
        for (const d of snap.docs) byId.set(d.id, { id: d.id, ...d.data() });
      }
      return [...byId.values()];
    },
    // Transactional per-subscriber digest claim (see sendToSubscribers).
    async claimDigestSend(id, weekId, nowMs) {
      const ref = db.collection("newsletterSubscribers").doc(id);
      return db.runTransaction(async (tx) => {
        const snap = await tx.get(ref);
        if (!snap.exists) return { claimed: false, reason: "not-found" };
        const previousWeekId = snap.data().lastDigestWeekId || null;
        if (previousWeekId === weekId) return { claimed: false, reason: "already-served", previousWeekId };
        tx.update(ref, { lastDigestWeekId: weekId, lastDigestClaimMs: nowMs });
        return { claimed: true, previousWeekId };
      });
    },
    async releaseDigestClaim(id, weekId, previousWeekId) {
      const ref = db.collection("newsletterSubscribers").doc(id);
      return db.runTransaction(async (tx) => {
        const snap = await tx.get(ref);
        if (!snap.exists) return false;
        if (snap.data().lastDigestWeekId !== weekId) return false;
        tx.update(ref, { lastDigestWeekId: previousWeekId ?? null });
        return true;
      });
    },
    // Transactional per-subscriber claim: eligibility is re-checked on the
    // fresh doc inside the transaction, then confirmationSentAt /
    // welcomeSentAt is set to the claim time. A concurrent run sees the
    // fresh value and is no longer eligible, so it cannot double-send.
    async claimAutoSend(id, kind, nowMs) {
      const ref = db.collection("newsletterSubscribers").doc(id);
      const field = kind === "confirmation" ? "confirmationSentAt" : "welcomeSentAt";
      return db.runTransaction(async (tx) => {
        const snap = await tx.get(ref);
        if (!snap.exists) return { claimed: false, reason: "not-found" };
        const doc = { id: snap.id, ...snap.data() };
        const check = kind === "confirmation"
          ? confirmationEligibility(doc, nowMs)
          : welcomeEligibility(doc);
        if (!check.eligible) return { claimed: false, reason: check.reason };
        const previousMs = timestampMs(doc[field]);
        tx.update(ref, { [field]: Timestamp.fromMillis(nowMs) });
        return { claimed: true, previousMs };
      });
    },
    // Restore the claimed field after a failed send, only if it still
    // holds exactly our claim value (nobody else touched it meanwhile).
    async releaseAutoClaim(id, kind, claimMs, previousMs) {
      const ref = db.collection("newsletterSubscribers").doc(id);
      const field = kind === "confirmation" ? "confirmationSentAt" : "welcomeSentAt";
      return db.runTransaction(async (tx) => {
        const snap = await tx.get(ref);
        if (!snap.exists) return false;
        if (timestampMs(snap.data()[field]) !== claimMs) return false;
        tx.update(ref, {
          [field]: previousMs == null ? null : Timestamp.fromMillis(previousMs),
        });
        return true;
      });
    },
    async claimWeek(weekId, nowMs) {
      return db.runTransaction(async (tx) => {
        const snap = await tx.get(metaRef);
        const meta = snap.exists ? snap.data() : null;
        const decision = dedupeDecision(meta, weekId, nowMs);
        if (decision.action === "skip") return { claimed: false, reason: decision.reason };
        tx.set(
          metaRef,
          {
            weekId,
            status: "sending",
            claimedAtMs: nowMs,
            claimedAt: FieldValue.serverTimestamp(),
            previousWeekId: meta?.weekId || "",
            previousStatus: meta?.status || "",
          },
          { merge: true },
        );
        return { claimed: true, reason: decision.reason || "claimed" };
      });
    },
    async markSent(weekId, { sent, failed, articleIds, nowMs }) {
      await metaRef.set(
        {
          weekId,
          status: "sent",
          sentAtMs: nowMs,
          sentAt: FieldValue.serverTimestamp(),
          counts: { sent, failed, total: sent + failed },
          articleIds,
        },
        { merge: true },
      );
    },
    async markFailed(weekId, { sent, failed, articleIds, nowMs }) {
      await metaRef.set(
        {
          weekId,
          status: "failed",
          failedAtMs: nowMs,
          failedAt: FieldValue.serverTimestamp(),
          counts: { sent, failed, total: sent + failed },
          articleIds,
        },
        { merge: true },
      );
    },
  };
}

// --- CLI entry -------------------------------------------------------------------

async function main() {
  const { mode, kind, testEmail, allowShabbat } = resolveMode(process.argv.slice(2), process.env);
  const { ok, errors, warnings, config } = validateEnv(process.env, mode);
  for (const w of warnings) console.warn(`Warning: ${w}`);
  if (!ok) {
    for (const e of errors) console.error(`ERROR: ${e}`);
    process.exitCode = 1;
    return;
  }
  console.log(`AI Pulse newsletter: mode=${mode}, kind=${kind}, trigger=${config.trigger || "manual/local"}, site=${config.siteUrl}`);
  const db = await createFirestoreDb(process.env);
  const result = await runNewsletter({ mode, kind, testEmail, allowShabbat, config, db });
  process.exitCode = result.exitCode;
}

const isDirectRun =
  process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href;
if (isDirectRun) {
  main().catch((err) => {
    console.error("ERROR: newsletter run failed:", err?.message || err);
    process.exitCode = 1;
  });
}
