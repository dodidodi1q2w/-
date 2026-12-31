import test from "node:test";
import assert from "node:assert/strict";
import {
  articleMatchesCompany,
  articleTopics,
  buildArticleUrl,
  buildConfirmUrl,
  buildConfirmationEmail,
  buildEmail,
  buildUnsubscribeUrl,
  buildWelcomeEmail,
  classifyAutoCandidate,
  confirmationEligibility,
  containsPhrase,
  dedupeDecision,
  escapeHtml,
  filterSubscribers,
  isAllowedTestEmail,
  isInSendWindow,
  isShabbatQuiet,
  normalizePreferences,
  prepareArticlePool,
  resolveMode,
  runNewsletter,
  selectArticles,
  selectForSubscriber,
  timestampMs,
  validateEnv,
  weekIdForDate,
  welcomeEligibility,
  CLAIM_TTL_MS,
} from "./send-newsletter.mjs";

const NOW = Date.UTC(2026, 11, 24, 17, 0); // Thu 2026-12-24 19:00 IST
const HOUR = 3600_000;
const DAY = 24 * HOUR;

function article(over = {}) {
  return {
    id: over.id || Math.random().toString(36).slice(2),
    title: "כתבה לדוגמה על מודל חדש",
    summary: "תקציר קצר של הכתבה.",
    category: "ai",
    importance: 5,
    sourceName: "מקור",
    publishedAtMs: NOW - HOUR,
    ...over,
  };
}

// --- weekId / send window (Asia/Jerusalem, DST) -------------------------------

test("weekId uses the Asia/Jerusalem local date (ISO week)", () => {
  // Thursday evening Israel, both schedule runs -> same weekId
  assert.equal(weekIdForDate(new Date(Date.UTC(2026, 11, 24, 16, 0))), "2026-W52"); // 18:00 IST
  assert.equal(weekIdForDate(new Date(Date.UTC(2026, 11, 24, 17, 0))), "2026-W52"); // 19:00 IST
  // Summer Thursday (IDT): 16:00/17:00 UTC = 19:00/20:00 local, same week
  assert.equal(weekIdForDate(new Date(Date.UTC(2026, 6, 2, 16, 0))), "2026-W27");
  assert.equal(weekIdForDate(new Date(Date.UTC(2026, 6, 2, 17, 0))), "2026-W27");
  // Year boundaries: ISO year can differ from calendar year
  assert.equal(weekIdForDate(new Date(Date.UTC(2026, 11, 31, 17, 0))), "2026-W53"); // Thu 31.12.2026
  assert.equal(weekIdForDate(new Date(Date.UTC(2027, 0, 1, 10, 0))), "2026-W53"); // Fri 1.1.2027
  assert.equal(weekIdForDate(new Date(Date.UTC(2025, 11, 29, 10, 0))), "2026-W01"); // Mon 29.12.2025
  // Just after midnight Israel but still previous day UTC -> local date wins
  assert.equal(weekIdForDate(new Date(Date.UTC(2026, 11, 27, 22, 30))), "2026-W53"); // Mon 28.12 00:30 IST
});

test("send window is Thursday 19:00-20:59 Israel time in winter and summer", () => {
  assert.equal(isInSendWindow(new Date(Date.UTC(2026, 11, 24, 16, 0))), false); // winter 18:00 IST
  assert.equal(isInSendWindow(new Date(Date.UTC(2026, 11, 24, 17, 0))), true); // winter 19:00 IST
  assert.equal(isInSendWindow(new Date(Date.UTC(2026, 6, 2, 16, 0))), true); // summer 19:00 IDT
  assert.equal(isInSendWindow(new Date(Date.UTC(2026, 6, 2, 17, 0))), true); // summer 20:00 IDT (dedupe stops it)
  assert.equal(isInSendWindow(new Date(Date.UTC(2026, 11, 24, 19, 0))), false); // winter 21:00 IST
  assert.equal(isInSendWindow(new Date(Date.UTC(2026, 11, 25, 17, 0))), false); // Friday 19:00 IST
});

// --- Article selection ----------------------------------------------------------

test("selectArticles keeps only the last 7 days and at most 10", () => {
  const topics = ["שבבים", "רובוטים", "תרגום", "מוזיקה", "רפואה", "חלל", "חינוך", "חקלאות", "תחבורה", "קולנוע", "ספורט", "מזגאוויר", "בנקאות", "משפטים", "אדריכלות", "ביולוגיה", "כימיה", "פיזיקה", "היסטוריה", "גאוגרפיה"];
  const many = Array.from({ length: 20 }, (_, i) =>
    article({ id: `a${i}`, title: `חידוש בתחום ${topics[i]} משנה את התמונה ${i}`, importance: 5, category: ["ai", "models", "tools", "hardware", "security", "wonder"][i % 6], sourceName: `מקור ${i}` }),
  );
  const old = article({ id: "old", title: "כתבה ישנה מאוד מהשבוע שעבר", publishedAtMs: NOW - 7 * DAY - HOUR, importance: 10 });
  const edge = article({ id: "edge", title: "כתבה בדיוק על גבול שבעת הימים", publishedAtMs: NOW - 7 * DAY + HOUR, importance: 10 });
  const future = article({ id: "future", title: "כתבה מהעתיד הרחוק לא אמורה להיכנס", publishedAtMs: NOW + DAY, importance: 10 });
  const picked = selectArticles([...many, old, edge, future], { nowMs: NOW });
  assert.equal(picked.length, 10);
  assert.ok(!picked.some((a) => a.id === "old"));
  assert.ok(!picked.some((a) => a.id === "future"));
  assert.ok(picked.every((a) => a.publishedAtMs >= NOW - 7 * DAY));
});

test("selectArticles prefers importance+freshness and diversifies category/source", () => {
  const pool = [
    // Five strong but same category+source items
    ...Array.from({ length: 5 }, (_, i) =>
      article({ id: `same${i}`, title: `ידיעה חזקה ${i} על שבבים ומעבדים חדשים ${i}`, category: "hardware", sourceName: "אתר אחד", importance: 9, publishedAtMs: NOW - HOUR }),
    ),
    article({ id: "diverse1", title: "מודל שפה חדש שוחרר היום לציבור", category: "models", sourceName: "אתר שני", importance: 8 }),
    article({ id: "diverse2", title: "כלי עריכה חדש מבוסס בינה מלאכותית", category: "tools", sourceName: "אתר שלישי", importance: 8 }),
    article({ id: "diverse3", title: "פרצת אבטחה חמורה התגלתה בדפדפן", category: "security", sourceName: "אתר רביעי", importance: 8 }),
    article({ id: "stale-important", title: "הכרזה גדולה אבל מלפני שישה ימים", category: "ai", sourceName: "אתר חמישי", importance: 10, publishedAtMs: NOW - 6 * DAY }),
  ];
  const picked = selectArticles(pool, { nowMs: NOW, limit: 6 });
  const ids = picked.map((a) => a.id);
  assert.ok(ids.includes("diverse1") && ids.includes("diverse2") && ids.includes("diverse3"));
  // First-pass caps: at most 2 from the same source while alternatives exist
  assert.ok(picked.filter((a) => a.sourceName === "אתר אחד").length <= 2);
  assert.ok(picked.filter((a) => a.category === "hardware").length <= 3);
});

test("selectArticles drops duplicate and near-duplicate titles", () => {
  const pool = [
    article({ id: "one", title: "OpenAI השיקה מודל חדש ומהיר יותר", importance: 9, sourceName: "א" }),
    article({ id: "two", title: "OpenAI השיקה מודל חדש ומהיר יותר!", importance: 9, sourceName: "ב" }),
    article({ id: "three", title: "גוגל הציגה עדכון גדול לחיפוש שלה", importance: 6, sourceName: "ג", category: "tools" }),
    article({ id: "subset", title: "OpenAI השיקה מודל חדש ומהיר יותר לציבור הרחב היום", importance: 8, sourceName: "ד" }),
  ];
  const picked = selectArticles(pool, { nowMs: NOW });
  assert.equal(picked.length, 2);
  assert.ok(!picked.some((a) => a.id === "subset"));
  assert.ok(picked.some((a) => a.id === "three"));
});

// --- Email building ---------------------------------------------------------------

test("buildEmail is Hebrew RTL, escapes HTML, and links article + unsubscribe", () => {
  const evil = article({
    id: "id/with spaces&?",
    title: `<script>alert("x")</script> כותרת`,
    summary: `תקציר עם <b>תגיות</b> & סימנים`,
    category: "models",
    sourceName: "מקור <רע>",
    imageUrl: "http://insecure.example/x.jpg", // http must not be embedded
  });
  const unsubscribeUrl = buildUnsubscribeUrl("https://example.web.app/", "doc 1", "tok/en+=");
  const { subject, html, text } = buildEmail({
    articles: [evil],
    siteUrl: "https://example.web.app",
    unsubscribeUrl,
    date: new Date(NOW),
  });
  assert.match(html, /<html lang="he" dir="rtl">/);
  assert.ok(!html.includes("<script>alert"));
  assert.ok(html.includes("&lt;script&gt;"));
  assert.ok(!html.includes("<b>תגיות</b>"));
  assert.ok(!html.includes("insecure.example"));
  assert.ok(html.includes("מודלים חדשים"));
  assert.ok(subject.includes("AI Pulse"));
  // Article link uses the website hash route with an encoded id
  assert.ok(html.includes(`https://example.web.app/#/article/${encodeURIComponent("id/with spaces&?")}`));
  // Unsubscribe link: exact shape, both params encoded
  assert.equal(
    unsubscribeUrl,
    `https://example.web.app/#/unsubscribe?id=${encodeURIComponent("doc 1")}&token=${encodeURIComponent("tok/en+=")}`,
  );
  assert.ok(html.includes(escapeHtml(unsubscribeUrl)));
  assert.ok(text.includes(unsubscribeUrl));
  assert.ok(text.includes("https://example.web.app/#/article/"));
});

test("buildEmail embeds only https images with alt text; test banner marks dummy link", () => {
  const withImg = article({ id: "x1", imageThumbnailUrl: "https://cdn.example/thumb.jpg" });
  const { html } = buildEmail({
    articles: [withImg],
    siteUrl: "https://example.web.app",
    unsubscribeUrl: buildUnsubscribeUrl("https://example.web.app", "test", "test-inactive"),
    date: new Date(NOW),
    isTest: true,
  });
  assert.ok(html.includes('src="https://cdn.example/thumb.jpg"'));
  assert.match(html, /alt="[^"]+"/);
  assert.ok(html.includes("מייל בדיקה"));
  assert.ok(html.includes("אינו פעיל"));
});

test("buildArticleUrl falls back to site root without an id", () => {
  assert.equal(buildArticleUrl("https://example.web.app/", ""), "https://example.web.app/");
  assert.equal(buildArticleUrl("https://example.web.app", "abc"), "https://example.web.app/#/article/abc");
});

// --- Subscribers / env / modes ------------------------------------------------------

test("filterSubscribers keeps only subscribed + valid email + token, dedupes email", () => {
  const out = filterSubscribers([
    { id: "1", email: "a@example.com", status: "subscribed", unsubscribeToken: "t1" },
    { id: "2", email: "A@example.com", status: "subscribed", unsubscribeToken: "t2" }, // dup email
    { id: "3", email: "b@example.com", status: "unsubscribed", unsubscribeToken: "t3" },
    { id: "4", email: "not-an-email", status: "subscribed", unsubscribeToken: "t4" },
    { id: "5", email: "c@example.com", status: "subscribed", unsubscribeToken: "" },
    { id: "6", email: "d@example.com", status: "subscribed" },
    null,
  ]);
  assert.deepEqual(out.map((s) => s.id), ["1"]);
});

test("resolveMode: CLI beats env, dry-run beats test-email, auto kind", () => {
  assert.deepEqual(resolveMode([], {}), { mode: "send", kind: "digest", testEmail: "", allowShabbat: false });
  assert.deepEqual(resolveMode(["--dry-run"], {}), { mode: "dry-run", kind: "digest", testEmail: "", allowShabbat: false });
  assert.deepEqual(resolveMode(["--test-email=a@b.co"], {}), { mode: "test", kind: "digest", testEmail: "a@b.co", allowShabbat: false });
  assert.deepEqual(resolveMode(["--test-email", "a@b.co"], {}), { mode: "test", kind: "digest", testEmail: "a@b.co", allowShabbat: false });
  assert.deepEqual(resolveMode([], { NEWSLETTER_DRY_RUN: "true", NEWSLETTER_TEST_EMAIL: "a@b.co" }), { mode: "dry-run", kind: "digest", testEmail: "", allowShabbat: false });
  assert.deepEqual(resolveMode([], { NEWSLETTER_DRY_RUN: "false", NEWSLETTER_TEST_EMAIL: "a@b.co" }), { mode: "test", kind: "digest", testEmail: "a@b.co", allowShabbat: false });
  assert.deepEqual(resolveMode([], { NEWSLETTER_DRY_RUN: "", NEWSLETTER_TEST_EMAIL: "" }), { mode: "send", kind: "digest", testEmail: "", allowShabbat: false });
  // auto kind from env or CLI; CLI wins; combines with dry-run/test
  assert.equal(resolveMode([], { NEWSLETTER_MODE: "auto" }).kind, "auto");
  assert.equal(resolveMode(["--auto"], { NEWSLETTER_MODE: "digest" }).kind, "auto");
  assert.equal(resolveMode(["--digest"], { NEWSLETTER_MODE: "auto" }).kind, "digest");
  assert.deepEqual(resolveMode(["--auto", "--dry-run"], {}), { mode: "dry-run", kind: "auto", testEmail: "", allowShabbat: false });
  assert.equal(resolveMode(["--allow-shabbat"], {}).allowShabbat, true);
  assert.equal(resolveMode([], { NEWSLETTER_ALLOW_SHABBAT: "true" }).allowShabbat, true);
});

test("validateEnv: missing Brevo env fails a real send, only warns on dry-run", () => {
  const send = validateEnv({}, "send");
  assert.equal(send.ok, false);
  assert.ok(send.errors.some((e) => e.includes("BREVO_API_KEY")));
  assert.ok(send.errors.some((e) => e.includes("NEWSLETTER_FROM_EMAIL")));

  const dry = validateEnv({}, "dry-run");
  assert.equal(dry.ok, true);
  assert.equal(dry.warnings.length, 2);
  assert.equal(dry.config.siteUrl, "https://gen-lang-client-0655823956.web.app");
  assert.equal(dry.config.fromName, "AI Pulse");

  const bad = validateEnv(
    { BREVO_API_KEY: "k", NEWSLETTER_FROM_EMAIL: "nope", NEWSLETTER_SITE_URL: "http://x.example" },
    "send",
  );
  assert.equal(bad.ok, false);
  assert.equal(bad.errors.length, 2);

  const good = validateEnv(
    { BREVO_API_KEY: "k", NEWSLETTER_FROM_EMAIL: "news@example.com", NEWSLETTER_FROM_NAME: "AI Pulse חדשות" },
    "test",
  );
  assert.equal(good.ok, true);
  assert.equal(good.config.fromName, "AI Pulse חדשות");
});

// --- Dedupe decision ------------------------------------------------------------------

test("dedupeDecision: sent/fresh-claim skip; failed/stale-claim/new week claim", () => {
  const week = "2026-W52";
  assert.equal(dedupeDecision(null, week, NOW).action, "claim");
  assert.equal(dedupeDecision({ weekId: "2026-W51", status: "sent" }, week, NOW).action, "claim");
  assert.deepEqual(dedupeDecision({ weekId: week, status: "sent" }, week, NOW), { action: "skip", reason: "already-sent" });
  assert.equal(dedupeDecision({ weekId: week, status: "sending", claimedAtMs: NOW - 60_000 }, week, NOW).action, "skip");
  assert.equal(dedupeDecision({ weekId: week, status: "sending", claimedAtMs: NOW - CLAIM_TTL_MS - 1 }, week, NOW).action, "claim");
  assert.equal(dedupeDecision({ weekId: week, status: "failed" }, week, NOW).action, "claim");
});

// --- Orchestration with a fake db (no Firebase, no real sending) -----------------------

function fakeDb({ articles, subscribers, claim = { claimed: true } }) {
  const calls = { claim: 0, markSent: 0, markFailed: 0 };
  return {
    calls,
    async getRecentArticles() { return articles; },
    async getSubscribers() { return subscribers; },
    async claimWeek() { calls.claim++; return claim; },
    async markSent() { calls.markSent++; },
    async markFailed() { calls.markFailed++; },
  };
}

const CONFIG = {
  brevoApiKey: "test-key",
  fromEmail: "news@example.com",
  fromName: "AI Pulse",
  siteUrl: "https://example.web.app",
  trigger: "workflow_dispatch",
};
const quiet = { log() {}, warn() {}, error() {} };
const sampleArticles = [article({ id: "a1" }), article({ id: "a2", title: "כתבה שנייה שונה לגמרי על כלים", category: "tools", sourceName: "אחר" })];
const sampleSubs = [
  { id: "s1", email: "one@example.com", status: "subscribed", unsubscribeToken: "tok1" },
  { id: "s2", email: "two@example.com", status: "subscribed", unsubscribeToken: "tok2" },
];

test("dry-run sends nothing and never touches dedupe", async () => {
  const db = fakeDb({ articles: sampleArticles, subscribers: sampleSubs });
  let fetchCalls = 0;
  const result = await runNewsletter({
    mode: "dry-run",
    config: CONFIG,
    db,
    fetchFn: async () => { fetchCalls++; throw new Error("must not be called"); },
    now: new Date(NOW),
    log: quiet,
  });
  assert.equal(result.exitCode, 0);
  assert.equal(result.subscriberCount, 2);
  assert.equal(fetchCalls, 0);
  assert.deepEqual(db.calls, { claim: 0, markSent: 0, markFailed: 0 });
});

test("test-email sends once to the test address only, dedupe untouched", async () => {
  const db = fakeDb({ articles: sampleArticles, subscribers: sampleSubs });
  const sentTo = [];
  const result = await runNewsletter({
    mode: "test",
    testEmail: "d0527102665@gmail.com",
    config: CONFIG,
    db,
    fetchFn: async (url, opts) => {
      sentTo.push(JSON.parse(opts.body));
      return { ok: true, status: 201, json: async () => ({}) };
    },
    now: new Date(NOW),
    log: quiet,
  });
  assert.equal(result.exitCode, 0);
  assert.equal(sentTo.length, 1);
  assert.deepEqual(sentTo[0].to, [{ email: "d0527102665@gmail.com" }]);
  assert.ok(sentTo[0].htmlContent.includes("מייל בדיקה"));
  assert.ok(sentTo[0].htmlContent.includes("test-inactive"));
  assert.deepEqual(db.calls, { claim: 0, markSent: 0, markFailed: 0 });
});

test("regular send claims, sends personally, marks sent; already-sent skips", async () => {
  const db = fakeDb({ articles: sampleArticles, subscribers: sampleSubs });
  const payloads = [];
  const result = await runNewsletter({
    mode: "send",
    config: CONFIG,
    db,
    fetchFn: async (url, opts) => {
      payloads.push(JSON.parse(opts.body));
      return { ok: true, status: 201, json: async () => ({}) };
    },
    now: new Date(NOW),
    log: quiet,
  });
  assert.equal(result.exitCode, 0);
  assert.equal(result.sent, 2);
  assert.equal(payloads.length, 2);
  // Personal unsubscribe link per subscriber
  assert.ok(payloads.some((p) => p.htmlContent.includes("id=s1") && p.htmlContent.includes("token=tok1")));
  assert.ok(payloads.some((p) => p.htmlContent.includes("id=s2") && p.htmlContent.includes("token=tok2")));
  assert.deepEqual(db.calls, { claim: 1, markSent: 1, markFailed: 0 });

  const db2 = fakeDb({ articles: sampleArticles, subscribers: sampleSubs, claim: { claimed: false, reason: "already-sent" } });
  let fetchCalls = 0;
  const skipped = await runNewsletter({
    mode: "send",
    config: CONFIG,
    db: db2,
    fetchFn: async () => { fetchCalls++; return { ok: true, status: 201, json: async () => ({}) }; },
    now: new Date(NOW),
    log: quiet,
  });
  assert.equal(skipped.exitCode, 0);
  assert.equal(skipped.skipped, "already-sent");
  assert.equal(fetchCalls, 0);
  assert.equal(db2.calls.markSent, 0);
});

test("one failed recipient does not stop the rest; all-failed marks failed + exit 1", async () => {
  const db = fakeDb({ articles: sampleArticles, subscribers: sampleSubs });
  const partial = await runNewsletter({
    mode: "send",
    config: CONFIG,
    db,
    fetchFn: async (url, opts) => {
      const to = JSON.parse(opts.body).to[0].email;
      return to.startsWith("one")
        ? { ok: false, status: 400, json: async () => ({ code: "invalid_parameter" }) }
        : { ok: true, status: 201, json: async () => ({}) };
    },
    now: new Date(NOW),
    log: quiet,
  });
  assert.equal(partial.exitCode, 0);
  assert.equal(partial.sent, 1);
  assert.equal(partial.failed, 1);
  assert.equal(db.calls.markSent, 1);

  const db2 = fakeDb({ articles: sampleArticles, subscribers: sampleSubs });
  const allFailed = await runNewsletter({
    mode: "send",
    config: CONFIG,
    db: db2,
    fetchFn: async () => ({ ok: false, status: 401, json: async () => ({ code: "unauthorized" }) }),
    now: new Date(NOW),
    log: quiet,
  });
  assert.equal(allFailed.exitCode, 1);
  assert.equal(db2.calls.markFailed, 1);
  assert.equal(db2.calls.markSent, 0);
});

test("scheduled send outside the window skips before touching Firestore data", async () => {
  const db = fakeDb({ articles: sampleArticles, subscribers: sampleSubs });
  const result = await runNewsletter({
    mode: "send",
    config: { ...CONFIG, trigger: "schedule" },
    db,
    fetchFn: async () => { throw new Error("must not be called"); },
    now: new Date(Date.UTC(2026, 11, 24, 16, 0)), // Thu 18:00 IST (winter early run)
    log: quiet,
  });
  assert.equal(result.exitCode, 0);
  assert.equal(result.skipped, "outside-window");
  assert.deepEqual(db.calls, { claim: 0, markSent: 0, markFailed: 0 });
});

test("no articles / no subscribers skip cleanly without claiming", async () => {
  const db = fakeDb({ articles: [], subscribers: sampleSubs });
  const r1 = await runNewsletter({ mode: "send", config: CONFIG, db, now: new Date(NOW), log: quiet });
  assert.equal(r1.skipped, "no-articles");
  assert.equal(db.calls.claim, 0);

  const db2 = fakeDb({ articles: sampleArticles, subscribers: [{ id: "x", email: "a@b.co", status: "unsubscribed", unsubscribeToken: "t" }] });
  const r2 = await runNewsletter({ mode: "send", config: CONFIG, db: db2, now: new Date(NOW), log: quiet });
  assert.equal(r2.skipped, "no-subscribers");
  assert.equal(db2.calls.claim, 0);
});

// --- Personalization: preferences, topics, follows --------------------------------

test("normalizePreferences: legacy defaults, invalid values dropped, all wins", () => {
  assert.deepEqual(normalizePreferences({}), {
    topics: ["all"], digestLength: "short", followCompanies: [], followKeywords: [],
  });
  assert.deepEqual(normalizePreferences({ topics: ["security", "bogus", "SECURITY"], digestLength: "full" }).topics, ["security"]);
  assert.equal(normalizePreferences({ topics: ["all", "security"] }).topics[0], "all");
  assert.equal(normalizePreferences({ digestLength: "huge" }).digestLength, "short");
  const p = normalizePreferences({
    followCompanies: ["OpenAI", "nope", "google", "openai"],
    followKeywords: ["  רובוטים  ", "רובוטים", "", "GPT"],
  });
  assert.deepEqual(p.followCompanies, ["openai", "google"]);
  assert.deepEqual(p.followKeywords, ["רובוטים", "GPT"]);
});

test("articleTopics maps category and flags; no business/Israel topics", () => {
  assert.deepEqual([...articleTopics(article({ category: "models" }))], ["models"]);
  assert.ok(articleTopics(article({ category: "ai", isNewModel: true })).has("models"));
  assert.ok(articleTopics(article({ category: "ai", isNewTool: true })).has("tools"));
  assert.ok(articleTopics(article({ category: "ai", isResearch: true })).has("research"));
  assert.ok(articleTopics(article({ category: "wonder" })).has("wonder"));
  assert.equal(articleTopics(article({ category: "business" })).size, 0);
});

test("company matching: word boundaries for English, Hebrew prefixes, aliases", () => {
  assert.equal(containsPhrase("new metadata format", "Meta"), false);
  assert.equal(containsPhrase("Meta AI launched", "Meta"), true);
  assert.equal(containsPhrase("meta-ai glasses", "Meta"), true);
  assert.equal(containsPhrase("זו מטאפורה יפה", "מטא"), false);
  assert.equal(containsPhrase("המטא הכריזה היום", "מטא"), true);
  assert.equal(containsPhrase("עדכון לגוגל יצא", "גוגל"), true);
  assert.equal(containsPhrase("אפילו זה עובד", "אפל"), false);
  assert.equal(containsPhrase("באפל הכריזו", "אפל"), true);
  assert.equal(articleMatchesCompany(article({ title: "אופן־איי־איי משיקה מודל" }), "openai"), true);
  assert.equal(articleMatchesCompany(article({ summary: "Gemini gets an update" }), "google"), true);
  assert.equal(articleMatchesCompany(article({ bodyMarkdown: "Claude ענה על השאלה" }), "anthropic"), true);
  assert.equal(articleMatchesCompany(article({ title: "Grok 4 is out" }), "xai"), true);
  assert.equal(articleMatchesCompany(article({ title: "שבב חדש של אנבידיה" }), "nvidia"), true);
  assert.equal(articleMatchesCompany(article({ sourceName: "פייסבוק" }), "meta"), true);
  assert.equal(articleMatchesCompany(article({ terms: ["Copilot", "windows"] }), "microsoft"), true);
  assert.equal(articleMatchesCompany(article({ title: "כתבה רגילה על רובוטים" }), "openai"), false);
});

function poolOf(specs) {
  return specs.map((s, i) => article({
    id: s.id || `p${i}`,
    title: s.title || `כותרת ייחודית מספר ${i} על נושא שונה ${i}`,
    category: s.category || "ai",
    importance: s.importance ?? 5,
    sourceName: s.sourceName || `מקור ${i}`,
    summary: s.summary || "תקציר.",
    isNewModel: !!s.isNewModel,
    isResearch: !!s.isResearch,
  }));
}

test("selectForSubscriber: topic picks first, general fill under extra, short=5", () => {
  const pool = poolOf([
    { id: "sec1", category: "security", importance: 6 },
    { id: "sec2", category: "security", importance: 5 },
    { id: "gen1", category: "ai", importance: 10 },
    { id: "gen2", category: "tools", importance: 9 },
    { id: "gen3", category: "models", importance: 8 },
    { id: "gen4", category: "hardware", importance: 7 },
  ]);
  const sel = selectForSubscriber(pool, { topics: ["security"], digestLength: "short" }, { nowMs: NOW });
  assert.equal(sel.limit, 5);
  assert.deepEqual(sel.primary.map((a) => a.id).sort(), ["sec1", "sec2"]);
  assert.equal(sel.extra.length, 3);
  assert.ok(sel.extra.every((a) => a.category !== "security"));
  assert.equal(sel.primaryHeading, "לפי הנושאים והמעקבים שלך");
  // Extra articles are the most important general ones
  assert.ok(sel.extra.some((a) => a.id === "gen1"));
});

test("selectForSubscriber: full=10, follows outrank topics, keyword follow counts", () => {
  const pool = poolOf([
    { id: "topic-strong", category: "security", importance: 10, title: "פרצה חמורה בדפדפן פופולרי" },
    { id: "follow-weak", category: "ai", importance: 3, title: "OpenAI מעדכנת את הממשק שלה" },
    { id: "kw", category: "wonder", importance: 4, title: "רובוטים רוקדים על במה גדולה" },
    ...Array.from({ length: 9 }, (_, i) => ({ id: `fill${i}`, category: "ai", importance: 6 })),
  ]);
  const sel = selectForSubscriber(pool, {
    topics: ["security"], digestLength: "full",
    followCompanies: ["openai"], followKeywords: ["רובוטים"],
  }, { nowMs: NOW });
  assert.equal(sel.limit, 10);
  assert.equal(sel.articles.length, 10);
  // Follows first (both of them), then the topic pick, then general fill
  assert.deepEqual(new Set(sel.primary.slice(0, 2).map((a) => a.id)), new Set(["follow-weak", "kw"]));
  assert.equal(sel.primary[2].id, "topic-strong");
  assert.equal(sel.primary.length, 3);
  assert.equal(sel.extra.length, 7);
});

test("selectForSubscriber: topics=[all] has no extra section; no match -> all extra", () => {
  const pool = poolOf(Array.from({ length: 8 }, (_, i) => ({ id: `a${i}`, importance: 5 + (i % 3) })));
  const legacy = selectForSubscriber(pool, {}, { nowMs: NOW }); // legacy defaults
  assert.equal(legacy.primary.length, 5);
  assert.equal(legacy.extra.length, 0);
  assert.equal(legacy.primaryHeading, null);

  const none = selectForSubscriber(pool, { topics: ["research"] }, { nowMs: NOW });
  assert.equal(none.primary.length, 0);
  assert.equal(none.extra.length, 5);
});

test("buildEmail: extra section heading, short vs full summary length", () => {
  const longSummary = "מילה ".repeat(120).trim();
  const primary = [article({ id: "m1", title: "כתבה בנושא שנבחר", summary: longSummary })];
  const extra = [article({ id: "m2", title: "כתבה כללית חשובה", summary: "קצר." })];
  const short = buildEmail({
    articles: primary, extraArticles: extra, digestLength: "short",
    primaryHeading: "לפי הנושאים והמעקבים שלך",
    siteUrl: "https://example.web.app",
    unsubscribeUrl: buildUnsubscribeUrl("https://example.web.app", "d", "t"),
    date: new Date(NOW),
  });
  assert.ok(short.html.includes("לפי הנושאים והמעקבים שלך"));
  assert.ok(short.html.includes("עוד חשוב השבוע"));
  assert.ok(short.text.includes("== עוד חשוב השבוע =="));
  assert.ok(short.text.length < 1200);

  const full = buildEmail({
    articles: primary, digestLength: "full",
    siteUrl: "https://example.web.app",
    unsubscribeUrl: buildUnsubscribeUrl("https://example.web.app", "d", "t"),
    date: new Date(NOW),
  });
  assert.ok(full.text.length > short.text.length + 200);
  assert.ok(!full.html.includes("עוד חשוב השבוע"));
});

// --- Auto: eligibility, links, Shabbat quiet ---------------------------------------

test("timestampMs accepts Firestore Timestamp, Date, ms, ISO, seconds", () => {
  assert.equal(timestampMs(null), null);
  assert.equal(timestampMs(undefined), null);
  assert.equal(timestampMs(NOW), NOW);
  assert.equal(timestampMs(new Date(NOW)), NOW);
  assert.equal(timestampMs({ toMillis: () => NOW }), NOW);
  assert.equal(timestampMs({ seconds: NOW / 1000, nanoseconds: 0 }), NOW);
  assert.equal(timestampMs(new Date(NOW).toISOString()), NOW);
  assert.equal(timestampMs("not a date"), null);
});

const pendingDoc = (over = {}) => ({
  id: "doc1", email: "new@example.com", status: "pending",
  confirmationToken: "ctok", unsubscribeToken: "utok",
  confirmationSentAt: null, confirmationRequestedAt: NOW - HOUR,
  ...over,
});

test("confirmationEligibility: first send, resend needs new request + 15 minutes", () => {
  assert.equal(confirmationEligibility(pendingDoc(), NOW).eligible, true);
  assert.equal(confirmationEligibility(pendingDoc({ confirmationSentAt: undefined }), NOW).eligible, true);
  // Sent, no new request since -> no resend even long after
  assert.equal(confirmationEligibility(pendingDoc({
    confirmationSentAt: NOW - DAY, confirmationRequestedAt: NOW - DAY - HOUR,
  }), NOW).reason, "no-new-request");
  // New request but only 14 minutes since send -> too soon
  assert.equal(confirmationEligibility(pendingDoc({
    confirmationSentAt: NOW - 14 * 60_000, confirmationRequestedAt: NOW - 60_000,
  }), NOW).reason, "resend-too-soon");
  // Exactly 15 minutes + new request -> resend
  assert.equal(confirmationEligibility(pendingDoc({
    confirmationSentAt: NOW - 15 * 60_000, confirmationRequestedAt: NOW - 60_000,
  }), NOW).eligible, true);
  // Firestore Timestamp shaped values work too
  assert.equal(confirmationEligibility(pendingDoc({
    confirmationSentAt: { toMillis: () => NOW - HOUR },
    confirmationRequestedAt: { toMillis: () => NOW - 60_000 },
  }), NOW).eligible, true);
  assert.equal(confirmationEligibility(pendingDoc({ status: "subscribed" }), NOW).eligible, false);
  assert.equal(confirmationEligibility(pendingDoc({ confirmationToken: "" }), NOW).eligible, false);
  assert.equal(confirmationEligibility(pendingDoc({ email: "bad" }), NOW).eligible, false);
});

test("welcomeEligibility: only newly confirmed; legacy gets no sudden welcome", () => {
  const base = { id: "d", email: "a@example.com", status: "subscribed", unsubscribeToken: "u" };
  assert.equal(welcomeEligibility({ ...base, confirmedAt: NOW - HOUR, welcomeSentAt: null }).eligible, true);
  assert.equal(welcomeEligibility({ ...base, confirmedAt: NOW - HOUR }).eligible, true); // missing = null
  assert.equal(welcomeEligibility({ ...base }).reason, "legacy-no-confirmed-at");
  assert.equal(welcomeEligibility({ ...base, confirmedAt: null, welcomeSentAt: null }).eligible, false);
  assert.equal(welcomeEligibility({ ...base, confirmedAt: NOW - DAY, welcomeSentAt: NOW - HOUR }).reason, "welcome-already-sent");
  assert.equal(welcomeEligibility({ ...base, status: "pending", confirmedAt: NOW }).eligible, false);
  assert.equal(classifyAutoCandidate(pendingDoc(), NOW).kind, "confirmation");
  assert.equal(classifyAutoCandidate({ ...base }, NOW).kind, null);
  assert.equal(classifyAutoCandidate({ status: "unsubscribed" }, NOW).kind, null);
});

test("confirm link shape and confirmation/welcome emails are Hebrew RTL", () => {
  const confirmUrl = buildConfirmUrl("https://example.web.app/", "doc 1", "tok/en+=");
  assert.equal(confirmUrl, `https://example.web.app/#/confirm?id=${encodeURIComponent("doc 1")}&token=${encodeURIComponent("tok/en+=")}`);
  const unsubscribeUrl = buildUnsubscribeUrl("https://example.web.app", "doc1", "utok");
  const conf = buildConfirmationEmail({ siteUrl: "https://example.web.app", confirmUrl, unsubscribeUrl });
  assert.match(conf.html, /<html lang="he" dir="rtl">/);
  assert.ok(conf.html.includes(escapeHtml(confirmUrl)));
  assert.ok(conf.text.includes(confirmUrl));
  assert.ok(conf.html.includes("אישור ההרשמה"));
  assert.ok(conf.html.includes(escapeHtml(unsubscribeUrl)));

  const welcome = buildWelcomeEmail({
    siteUrl: "https://example.web.app", unsubscribeUrl,
    prefs: { topics: ["security"], digestLength: "full", followCompanies: ["openai"], followKeywords: ["<script>x</script>"] },
  });
  assert.ok(welcome.html.includes("ברוכים הבאים"));
  assert.ok(welcome.html.includes("אבטחה"));
  assert.ok(welcome.html.includes("OpenAI"));
  assert.ok(!welcome.html.includes("<script>x</script>"));
  assert.ok(welcome.text.includes(unsubscribeUrl));
});

test("isShabbatQuiet: Fri 15:00 to Sat 20:00 Asia/Jerusalem", () => {
  // Winter (IST, UTC+2): Fri 2026-12-25, Sat 2026-12-26
  assert.equal(isShabbatQuiet(new Date(Date.UTC(2026, 11, 25, 12, 59))), false); // Fri 14:59 IST
  assert.equal(isShabbatQuiet(new Date(Date.UTC(2026, 11, 25, 13, 0))), true); // Fri 15:00 IST
  assert.equal(isShabbatQuiet(new Date(Date.UTC(2026, 11, 26, 17, 59))), true); // Sat 19:59 IST
  assert.equal(isShabbatQuiet(new Date(Date.UTC(2026, 11, 26, 18, 0))), false); // Sat 20:00 IST
  assert.equal(isShabbatQuiet(new Date(Date.UTC(2026, 11, 24, 17, 0))), false); // Thu evening
  // Summer (IDT, UTC+3): Fri 2026-07-03 15:00 IDT = 12:00 UTC
  assert.equal(isShabbatQuiet(new Date(Date.UTC(2026, 6, 3, 11, 59))), false);
  assert.equal(isShabbatQuiet(new Date(Date.UTC(2026, 6, 3, 12, 0))), true);
});

// --- Auto orchestration with a fake db ----------------------------------------------

function fakeAutoDb(candidates) {
  const docs = new Map(candidates.map((d) => [d.id, { ...d }]));
  const calls = { claim: [], release: [] };
  return {
    calls,
    docs,
    async getAutoCandidates() { return [...docs.values()].map((d) => ({ ...d })); },
    async getSubscribers() { return [...docs.values()].filter((d) => d.status === "subscribed"); },
    // Mirrors the Firestore transaction: re-check eligibility on fresh doc.
    async claimAutoSend(id, kind, nowMs) {
      calls.claim.push([id, kind]);
      const doc = docs.get(id);
      const check = kind === "confirmation" ? confirmationEligibility(doc, nowMs) : welcomeEligibility(doc);
      if (!check.eligible) return { claimed: false, reason: check.reason };
      const field = kind === "confirmation" ? "confirmationSentAt" : "welcomeSentAt";
      const previousMs = timestampMs(doc[field]);
      doc[field] = nowMs;
      return { claimed: true, previousMs };
    },
    async releaseAutoClaim(id, kind, claimMs, previousMs) {
      calls.release.push([id, kind, claimMs, previousMs]);
      const doc = docs.get(id);
      const field = kind === "confirmation" ? "confirmationSentAt" : "welcomeSentAt";
      if (timestampMs(doc[field]) !== claimMs) return false;
      doc[field] = previousMs;
      return true;
    },
  };
}

const okFetch = (payloads) => async (url, opts) => {
  payloads.push(JSON.parse(opts.body));
  return { ok: true, status: 201, json: async () => ({}) };
};

test("auto send: confirmation + welcome only; legacy and recent pending skipped", async () => {
  const db = fakeAutoDb([
    pendingDoc({ id: "p1", email: "p1@example.com" }),
    { id: "w1", email: "w1@example.com", status: "subscribed", unsubscribeToken: "uw", confirmedAt: NOW - HOUR, welcomeSentAt: null, topics: ["tools"] },
    { id: "legacy", email: "old@example.com", status: "subscribed", unsubscribeToken: "uo" },
    pendingDoc({ id: "p2", email: "p2@example.com", confirmationSentAt: NOW - 5 * 60_000, confirmationRequestedAt: NOW - 60_000 }),
  ]);
  const payloads = [];
  const result = await runNewsletter({
    mode: "send", kind: "auto", config: { ...CONFIG, trigger: "schedule" },
    db, fetchFn: okFetch(payloads), now: new Date(NOW), log: quiet,
  });
  assert.equal(result.exitCode, 0);
  assert.equal(result.sent, 2);
  assert.equal(payloads.length, 2);
  const conf = payloads.find((p) => p.to[0].email === "p1@example.com");
  assert.ok(conf.htmlContent.includes("#/confirm?id=p1"));
  assert.ok(conf.htmlContent.includes("token=ctok"));
  const welcome = payloads.find((p) => p.to[0].email === "w1@example.com");
  assert.ok(welcome.htmlContent.includes("ברוכים הבאים"));
  assert.ok(welcome.htmlContent.includes("#/unsubscribe?id=w1"));
  // Claims were written for exactly the two sent docs
  assert.equal(db.docs.get("p1").confirmationSentAt, NOW);
  assert.equal(db.docs.get("w1").welcomeSentAt, NOW);
  assert.equal(db.calls.release.length, 0);
});

test("auto send failure releases the claim back to the previous value", async () => {
  const previousSentAt = NOW - HOUR;
  const db = fakeAutoDb([
    pendingDoc({
      id: "p1", email: "p1@example.com",
      confirmationSentAt: previousSentAt, confirmationRequestedAt: NOW - 60_000,
    }),
    { id: "w1", email: "w1@example.com", status: "subscribed", unsubscribeToken: "uw", confirmedAt: NOW - HOUR, welcomeSentAt: null },
  ]);
  const result = await runNewsletter({
    mode: "send", kind: "auto", config: { ...CONFIG, trigger: "schedule" },
    db,
    fetchFn: async (url, opts) => {
      const to = JSON.parse(opts.body).to[0].email;
      return to.startsWith("p1")
        ? { ok: false, status: 400, json: async () => ({ code: "invalid_parameter" }) }
        : { ok: true, status: 201, json: async () => ({}) };
    },
    now: new Date(NOW), log: quiet,
  });
  assert.equal(result.exitCode, 0);
  assert.equal(result.sent, 1);
  assert.equal(result.failed, 1);
  assert.deepEqual(db.calls.release, [["p1", "confirmation", NOW, previousSentAt]]);
  assert.equal(db.docs.get("p1").confirmationSentAt, previousSentAt);
});

test("auto dry-run and test write no claims and send nothing to subscribers", async () => {
  const db = fakeAutoDb([pendingDoc({ id: "p1" })]);
  let fetchCalls = 0;
  const dry = await runNewsletter({
    mode: "dry-run", kind: "auto", config: { ...CONFIG, trigger: "schedule" },
    db, fetchFn: async () => { fetchCalls++; throw new Error("must not send"); },
    now: new Date(NOW), log: quiet,
  });
  assert.equal(dry.exitCode, 0);
  assert.equal(dry.confirmCount, 1);
  assert.equal(fetchCalls, 0);
  assert.equal(db.calls.claim.length, 0);
  assert.equal(db.docs.get("p1").confirmationSentAt, null);

  const payloads = [];
  const tst = await runNewsletter({
    mode: "test", kind: "auto", testEmail: "d0527102665@gmail.com",
    config: { ...CONFIG, trigger: "workflow_dispatch" },
    db, fetchFn: okFetch(payloads), now: new Date(NOW), log: quiet,
  });
  assert.equal(tst.exitCode, 0);
  assert.equal(payloads.length, 1);
  assert.deepEqual(payloads[0].to, [{ email: "d0527102665@gmail.com" }]);
  assert.ok(payloads[0].htmlContent.includes("מייל בדיקה"));
  assert.ok(payloads[0].htmlContent.includes("#/confirm?id=test"));
  assert.equal(db.calls.claim.length, 0);
});

test("auto Shabbat quiet: scheduled skips, explicit manual bypasses", async () => {
  const friEvening = new Date(Date.UTC(2026, 11, 25, 14, 0)); // Fri 16:00 IST
  const db = fakeAutoDb([pendingDoc({ id: "p1", confirmationRequestedAt: friEvening.getTime() - HOUR })]);
  let fetchCalls = 0;
  const skipped = await runNewsletter({
    mode: "send", kind: "auto", config: { ...CONFIG, trigger: "schedule" },
    db, fetchFn: async () => { fetchCalls++; return { ok: true, status: 201, json: async () => ({}) }; },
    now: friEvening, log: quiet,
  });
  assert.equal(skipped.exitCode, 0);
  assert.equal(skipped.skipped, "shabbat-quiet");
  assert.equal(fetchCalls, 0);
  assert.equal(db.calls.claim.length, 0);

  const payloads = [];
  const manual = await runNewsletter({
    mode: "send", kind: "auto", config: { ...CONFIG, trigger: "workflow_dispatch" },
    db, fetchFn: okFetch(payloads), now: friEvening, log: quiet,
  });
  assert.equal(manual.exitCode, 0);
  assert.equal(manual.sent, 1);
  assert.equal(payloads.length, 1);
});

test("digest send personalizes per subscriber; legacy gets no extra heading", async () => {
  const articles = poolOf([
    { id: "sec", category: "security", importance: 6, title: "פרצת אבטחה חדשה בדפדפן" },
    { id: "gen1", category: "ai", importance: 10, title: "הכרזה גדולה על בינה מלאכותית" },
    { id: "gen2", category: "tools", importance: 9, title: "כלי חדש לעריכת תמונות" },
    { id: "gen3", category: "models", importance: 8, title: "מודל שפה חדש שוחרר" },
  ]);
  const db = fakeDb({
    articles,
    subscribers: [
      { id: "s-sec", email: "sec@example.com", status: "subscribed", unsubscribeToken: "t1", topics: ["security"], digestLength: "short" },
      { id: "s-legacy", email: "legacy@example.com", status: "subscribed", unsubscribeToken: "t2" },
    ],
  });
  const payloads = [];
  const result = await runNewsletter({
    mode: "send", config: CONFIG, db, fetchFn: okFetch(payloads),
    now: new Date(NOW), log: quiet,
  });
  assert.equal(result.exitCode, 0);
  assert.equal(result.sent, 2);
  const secMail = payloads.find((p) => p.to[0].email === "sec@example.com");
  assert.ok(secMail.htmlContent.includes("פרצת אבטחה חדשה בדפדפן"));
  assert.ok(secMail.htmlContent.includes("עוד חשוב השבוע"));
  const legacyMail = payloads.find((p) => p.to[0].email === "legacy@example.com");
  assert.ok(!legacyMail.htmlContent.includes("עוד חשוב השבוע"));
  assert.ok(legacyMail.htmlContent.includes("הכרזה גדולה על בינה מלאכותית"));
});

test("prepareArticlePool dedupes near-identical titles and drops old articles", () => {
  const pool = prepareArticlePool([
    article({ id: "one", title: "OpenAI השיקה מודל חדש ומהיר יותר", importance: 9 }),
    article({ id: "two", title: "OpenAI השיקה מודל חדש ומהיר יותר!", importance: 8 }),
    article({ id: "old", title: "ידיעה ישנה מהשבוע שעבר לגמרי", publishedAtMs: NOW - 8 * DAY }),
    article({ id: "three", title: "גוגל הציגה עדכון גדול לחיפוש שלה", importance: 6 }),
  ], { nowMs: NOW });
  assert.deepEqual(pool.map((a) => a.id).sort(), ["one", "three"]);
});

test("digest per-subscriber claim: retry after crash does not resend to served subscribers", async () => {
  const served = new Map();
  const db = fakeDb({ articles: sampleArticles, subscribers: sampleSubs });
  db.claimDigestSend = async (id, weekId) => {
    if (served.get(id) === weekId) return { claimed: false, reason: "already-served" };
    const previousWeekId = served.get(id) ?? null;
    served.set(id, weekId);
    return { claimed: true, previousWeekId };
  };
  db.releaseDigestClaim = async (id, weekId, previousWeekId) => {
    if (served.get(id) !== weekId) return false;
    served.set(id, previousWeekId);
    return true;
  };
  const payloads = [];
  const r1 = await runNewsletter({ mode: "send", config: CONFIG, db, fetchFn: okFetch(payloads), now: new Date(NOW), log: quiet });
  assert.equal(r1.sent, 2);
  // Simulate stale week-claim retry (markSent was lost): nobody gets a duplicate.
  const r2 = await runNewsletter({ mode: "send", config: CONFIG, db, fetchFn: okFetch(payloads), now: new Date(NOW), log: quiet });
  assert.equal(r2.exitCode, 0);
  assert.equal(r2.sent, 0);
  assert.equal(r2.skipped, 2);
  assert.equal(payloads.length, 2);
});

test("auto send caps one run at 50 (burst/abuse cannot burn Brevo quota at once)", async () => {
  const candidates = Array.from({ length: 60 }, (_, i) =>
    pendingDoc({ id: `p${i}`, email: `p${i}@example.com` }));
  const db = fakeAutoDb(candidates);
  const payloads = [];
  const result = await runNewsletter({
    mode: "send", kind: "auto", config: { ...CONFIG, trigger: "schedule" },
    db, fetchFn: okFetch(payloads), now: new Date(NOW), log: quiet,
  });
  assert.equal(result.exitCode, 0);
  assert.equal(result.sent, 50);
  assert.equal(payloads.length, 50);
});

test("test email restricted to owner; consent=false and pending never receive digest", () => {
  assert.equal(isAllowedTestEmail("d0527102665@gmail.com"), true);
  assert.equal(isAllowedTestEmail(" D0527102665@Gmail.com "), true);
  assert.equal(isAllowedTestEmail("someone@example.com"), false);
  assert.equal(isAllowedTestEmail(""), false);
  const out = filterSubscribers([
    { id: "1", email: "a@example.com", status: "subscribed", consent: true, unsubscribeToken: "t1", topics: ["models"], digestLength: "full" },
    { id: "2", email: "b@example.com", status: "subscribed", consent: false, unsubscribeToken: "t2" },
    { id: "3", email: "c@example.com", status: "pending", consent: true, unsubscribeToken: "t3" },
    { id: "4", email: "d@example.com", status: "unsubscribed", consent: true, unsubscribeToken: "t4" },
  ]);
  assert.deepEqual(out.map((s) => s.email), ["a@example.com"]);
  assert.deepEqual(out[0].topics, ["models"]);
  assert.equal(out[0].digestLength, "full");
});
