import crypto from "node:crypto";
import { initializeApp, cert } from "firebase-admin/app";
import { getFirestore, FieldValue } from "firebase-admin/firestore";
import {
  appendAdminMemory,
  formatAdminHistory,
  ADMIN_MEMORY_MAX_CHARS,
} from "./admin-ai-memory.mjs";

const ADMIN_EMAIL = "d0527102665@gmail.com";
const DATABASE_ID =
  process.env.FIREBASE_DATABASE_ID ||
  "ai-studio-android-aipulse-270afc62-1d29-4fbc-8d37-08b336efbfcc";
const FIREBASE_SERVICE_ACCOUNT = process.env.FIREBASE_SERVICE_ACCOUNT || "";
const GEMINI_API_KEY = (process.env.GEMINI_API_KEY || "").trim();
const GEMINI_ADMIN_API_KEY = (process.env.GEMINI_ADMIN_API_KEY || "").trim();
// Dedicated admin-chat key when Dudi adds it as a GitHub Secret. Selection is
// by presence only: if GEMINI_ADMIN_API_KEY exists, the main news key is not
// used by this processor at all (no key rotation to bypass quota). If it does
// not exist, admin chat uses GEMINI_API_KEY, then Groq as provider fallback.
const ADMIN_GEMINI_KEY = GEMINI_ADMIN_API_KEY || GEMINI_API_KEY;
const ADMIN_GEMINI_KEY_LABEL = GEMINI_ADMIN_API_KEY ? "Gemini admin" : "Gemini";
const GROQ_API_KEY = (process.env.GROQ_API_KEY || "").trim();
const GROQ_MODEL = (process.env.GROQ_MODEL || "openai/gpt-oss-120b").trim();
const GEMINI_MODELS = [
  process.env.GEMINI_MODEL || "gemini-3.5-flash-lite",
  "gemini-3.8-flash",
];
const MAX_REQUESTS_PER_RUN = 20; // sequential queue so requests never mix; no artificial rate limit
const REQUEST_TIMEOUT_MS = (() => { const v = Number(process.env.ADMIN_AI_TIMEOUT_MS || "120000"); return Number.isFinite(v) && v >= 1000 ? Math.min(v, 180000) : 120000; })();
const STALE_PROCESSING_MS = 10 * 60 * 1000;
const VALID_ID_RE = /^[a-zA-Z0-9_-]{1,128}$/;
const RUN_ID = process.env.GITHUB_RUN_ID || crypto.randomBytes(6).toString("hex");

function sanitizeErrorMessage(err) {
  let msg = err instanceof Error ? err.message : String(err || "Unknown error");
  if (GEMINI_API_KEY) msg = msg.replaceAll(GEMINI_API_KEY, "[REDACTED]");
  if (GEMINI_ADMIN_API_KEY) msg = msg.replaceAll(GEMINI_ADMIN_API_KEY, "[REDACTED]");
  if (GROQ_API_KEY) msg = msg.replaceAll(GROQ_API_KEY, "[REDACTED]");
  const ghTok = (process.env.GH_TOKEN || process.env.GITHUB_TOKEN || "").trim();
  if (ghTok) msg = msg.replaceAll(ghTok, "[REDACTED]");
  return msg.replace(/key=[^&\s]+/gi, "key=[REDACTED]").slice(0, 400);
}

function getIsraelDateParts(date = new Date()) {
  const formatter = new Intl.DateTimeFormat("en-GB", {
    timeZone: "Asia/Jerusalem",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  });
  const parts = Object.fromEntries(
    formatter.formatToParts(date).map((p) => [p.type, p.value])
  );
  const hh = String(Number(parts.hour) % 24).padStart(2, "0");
  return {
    dateKey: `${parts.year}-${parts.month}-${parts.day}`,
    dateLabel: `${parts.day}/${parts.month}/${parts.year}`,
    timeLabel: `${hh}:${parts.minute}`,
  };
}

function timestampToMs(val) {
  if (!val) return 0;
  if (typeof val.toMillis === "function") return val.toMillis();
  if (typeof val._seconds === "number") return val._seconds * 1000;
  if (typeof val.seconds === "number") return val.seconds * 1000;
  const n = Number(val);
  return Number.isFinite(n) ? n : 0;
}

let app;
if (FIREBASE_SERVICE_ACCOUNT) {
  app = initializeApp({ credential: cert(JSON.parse(FIREBASE_SERVICE_ACCOUNT)) });
} else {
  app = initializeApp({ projectId: "gen-lang-client-0655823956" });
}
const db = getFirestore(app, DATABASE_ID);

async function gatherServerContext(articleId) {
  // Firestore read quota: this ran per admin question and read up to 200
  // user docs every time. Count aggregation (~1 read unit) gives the total;
  // only users seen in the last 7 days are read for activity/version stats.
  const sevenDaysAgo = new Date(Date.now() - 7 * 24 * 60 * 60 * 1000);
  const [healthSnap, recentArticlesSnap, usersSnap, usersCountSnap, reportsSnap, pushControlSnap] = await Promise.all([
    db.collection("meta").doc("health").get().catch(() => null),
    db.collection("articles").orderBy("publishedAtMs", "desc").limit(8).get().catch(() => null),
    db.collection("users").where("lastSeen", ">=", sevenDaysAgo).select("lastSeen", "appVersion").limit(200).get().catch(() => null),
    db.collection("users").count().get().catch(() => null),
    db.collection("article_reports").limit(10).get().catch(() => null),
    db.collection("meta").doc("pushControl").get().catch(() => null),
  ]);

  let targetArticle = null;
  if (articleId && VALID_ID_RE.test(articleId)) {
    const aSnap = await db.collection("articles").doc(articleId).get().catch(() => null);
    if (aSnap?.exists) {
      const a = aSnap.data() || {};
      targetArticle = {
        id: aSnap.id,
        title: String(a.title || ""),
        sourceName: String(a.sourceName || ""),
        sourceUrl: String(a.sourceUrl || ""),
        category: String(a.category || ""),
        importance: Number(a.importance || 5),
        publishedDateLabel: String(a.publishedDateLabel || ""),
        publishedTimeLabel: String(a.publishedTimeLabel || ""),
        summary: String(a.summary || ""),
        bodySnippet: String(a.bodyMarkdown || "").slice(0, 1000),
        opinionSummary: String(a.opinionSummary || ""),
      };
    }
  }

  const recentArticles = (recentArticlesSnap?.docs || []).map((d) => {
    const a = d.data() || {};
    return {
      id: d.id,
      title: String(a.title || ""),
      sourceName: String(a.sourceName || ""),
      category: String(a.category || ""),
      importance: Number(a.importance || 5),
      isNewModel: Boolean(a.isNewModel),
      isNewTool: Boolean(a.isNewTool),
      publishedLabel: `${a.publishedDateLabel || ""} ${a.publishedTimeLabel || ""}`.trim(),
    };
  });

  const health = healthSnap?.exists ? healthSnap.data() : null;
  const pushControl = pushControlSnap?.exists ? pushControlSnap.data() : null;

  // Aggregated users summary ONLY — never leak personal emails or names into LLM prompts
  const nowIsrael = getIsraelDateParts(new Date()).dateKey;
  const userDocs = usersSnap?.docs || [];
  const totalUsers = Number(usersCountSnap?.data()?.count ?? userDocs.length);
  let activeToday = 0;
  let active7d = 0;
  const appVersions = new Map();
  const sevenDaysAgoMs = Date.now() - 7 * 24 * 60 * 60 * 1000;
  for (const uDoc of userDocs) {
    const u = uDoc.data() || {};
    const lastSeenMs = timestampToMs(u.lastSeen);
    if (lastSeenMs > 0) {
      if (getIsraelDateParts(new Date(lastSeenMs)).dateKey === nowIsrael) activeToday++;
      if (lastSeenMs >= sevenDaysAgoMs) active7d++;
    }
    const ver = String(u.appVersion || "").trim();
    if (ver) appVersions.set(ver, (appVersions.get(ver) || 0) + 1);
  }

  const openReports = (reportsSnap?.docs || [])
    .map((d) => d.data() || {})
    .filter((r) => r.status !== "resolved")
    .slice(0, 6)
    .map((r) => `${r.reason || "other"}: ${String(r.articleTitle || "").slice(0, 90)}`);

  return {
    targetArticle,
    recentArticles,
    health,
    pushControl,
    usersSummary: {
      totalUsers,
      activeToday,
      active7d,
      versions: [...appVersions.entries()].map(([v, count]) => `${v}: ${count}`).slice(0, 5),
    },
    openReportsCount: openReports.length,
    openReportSamples: openReports,
  };
}

function formatContextForPrompt(reqData, ctx) {
  const parts = [];
  if (ctx.targetArticle) {
    const a = ctx.targetArticle;
    parts.push(
      `כתבה ממוקדת (articleId=${a.id}):\n` +
        `כותרת: ${a.title}\nמקור: ${a.sourceName} | קטגוריה: ${a.category} | חשיבות: ${a.importance}/10\n` +
        `זמן: ${a.publishedDateLabel} ${a.publishedTimeLabel}\nקישור: ${a.sourceUrl}\n` +
        `תקציר: ${a.summary}\nגוף הכתבה:\n${a.bodySnippet}` +
        (a.opinionSummary ? `\nתגובת קהילה: ${a.opinionSummary}` : "")
    );
  } else if (reqData.articleContext) {
    parts.push(`הקשר כתבה מהאפליקציה:\n${String(reqData.articleContext).slice(0, 1500)}`);
  }

  if (ctx.health) {
    const h = ctx.health;
    parts.push(
      `מצב שרת (meta/health):\n` +
        `סטטוס=${h.status || "ok"}, עדכון אחרון=${h.lastRunDateLabel || ""} ${h.lastRunTimeLabel || ""}, ` +
        `מקורות תקינים=${h.healthyFeeds || 0}/${h.totalFeeds || 0}, כתבות שנשמרו בריצה=${h.articlesSaved || 0}, ` +
        `כפילויות שנמנעו/נמחקו=${h.duplicatesPrevented || 0}/${h.duplicatesDeleted || 0}, ` +
        `התראות היום=${h.sentToday || 0}/${h.dailyPushLimit || 300}, ספק AI=${h.aiProviderUsed || "gemini"} (${h.geminiModelUsed || ""})` +
        (Array.isArray(h.failedFeedNames) && h.failedFeedNames.length
          ? `, מקורות שנכשלו=[${h.failedFeedNames.join(", ")}]`
          : "") +
        (Array.isArray(h.recentErrors) && h.recentErrors.length
          ? `\nשגיאות אחרונות: ${h.recentErrors.slice(0, 4).join(" | ")}`
          : "")
    );
  }

  const pushPausedUntil = Number(ctx.pushControl?.pausedUntilMs || 0);
  if (pushPausedUntil > Date.now()) {
    const until = getIsraelDateParts(new Date(pushPausedUntil));
    parts.push(`השהיית התראות שרת פעילה עד ${until.dateLabel} ${until.timeLabel}`);
  }

  parts.push(
    `סיכום משתמשים (סטטיסטי בלבד): סך משתמשים=${ctx.usersSummary.totalUsers}, ` +
      `פעילים היום=${ctx.usersSummary.activeToday}, פעילים ב-7 ימים=${ctx.usersSummary.active7d}` +
      (ctx.usersSummary.versions.length ? `, גרסאות=[${ctx.usersSummary.versions.join(", ")}]` : "")
  );

  if (ctx.openReportsCount > 0) {
    parts.push(`דיווחי טעויות פתוחים (${ctx.openReportsCount}): ${ctx.openReportSamples.join(" ; ")}`);
  }

  if (ctx.recentArticles.length > 0) {
    const lines = ctx.recentArticles
      .slice(0, 6)
      .map(
        (a, idx) =>
          `${idx + 1}. [${a.importance}/10${a.isNewModel ? " · מודל חדש" : ""}${a.isNewTool ? " · כלי חדש" : ""}] ` +
          `${a.title} (${a.sourceName}, ${a.publishedLabel})`
      );
    parts.push(`כתבות אחרונות במערכת:\n${lines.join("\n")}`);
  }

  return parts.join("\n\n");
}

function detectSuggestedAdminAction(question, articleId) {
  const q = String(question || "").toLowerCase();
  if ((q.includes("מחק") || q.includes("תמחק") || q.includes("להסיר") || q.includes("delete")) && articleId) {
    return {
      suggestedActionType: "delete_article",
      suggestedActionLabel: "מחק כתבה זו מהמאגר",
      suggestedArticleId: articleId,
    };
  }
  if (q.includes("סריקה") || q.includes("סרוק") || q.includes("תביא חדשות") || q.includes("רענן שרת")) {
    return {
      suggestedActionType: "trigger_scan",
      suggestedActionLabel: "הפעל סריקת כתבות עכשיו",
    };
  }
  if (q.includes("בדוק שרת") || q.includes("מצב שרת") || q.includes("בריאות") || q.includes("תקלה")) {
    return {
      suggestedActionType: "check_server",
      suggestedActionLabel: "בדוק מצב שרת",
    };
  }
  if (q.includes("עצור התראות") || q.includes("השהה התראות")) {
    return {
      suggestedActionType: "pause_notifications",
      suggestedActionLabel: "השהה התראות שרת לשעה",
    };
  }
  return {};
}

// Admin chat: GEMINI_ADMIN_API_KEY if present, otherwise GEMINI_API_KEY,
// then Groq. Keys stay in GitHub Secrets only, never in the APK/Firestore.
// No artificial rate limit or small answer cap; only a technical timeout and
// sequential queue processing. No key rotation to bypass provider quota.
let lastQuotaRetryAfterSec = 0;

async function callGroqChat(systemPrompt, userPrompt) {
  if (!GROQ_API_KEY) return null;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS);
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
        temperature: 0.3,
        max_tokens: 8192,
        messages: [
          { role: "system", content: systemPrompt },
          { role: "user", content: userPrompt },
        ],
      }),
    });
    if (res.status === 429) {
      lastQuotaRetryAfterSec = Number(res.headers.get("retry-after") || 0) || 0;
      console.warn("Groq HTTP 429 (quota/rate limit)");
      return null;
    }
    if (!res.ok) {
      console.warn(`Groq HTTP ${res.status}`);
      return null;
    }
    const data = await res.json();
    const text = data?.choices?.[0]?.message?.content?.trim();
    return text ? { reply: text, provider: `Groq (${GROQ_MODEL})` } : null;
  } catch (err) {
    console.warn(`Groq failed: ${sanitizeErrorMessage(err)}`);
    return null;
  } finally {
    clearTimeout(timer);
  }
}

async function callGeminiChat(systemPrompt, userPrompt) {
  if (!ADMIN_GEMINI_KEY) return null;
  for (const model of GEMINI_MODELS) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS);
    try {
      const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent?key=${encodeURIComponent(ADMIN_GEMINI_KEY)}`;
      const res = await fetch(endpoint, {
        method: "POST",
        signal: controller.signal,
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          systemInstruction: { parts: [{ text: systemPrompt }] },
          contents: [{ role: "user", parts: [{ text: userPrompt }] }],
          generationConfig: { temperature: 0.3, maxOutputTokens: 8192 },
        }),
      });
      if (res.status === 429) {
        lastQuotaRetryAfterSec = Number(res.headers.get("retry-after") || 0) || lastQuotaRetryAfterSec;
        console.warn(`Gemini ${model} HTTP 429 (quota/rate limit)`);
        continue;
      }
      if (!res.ok) {
        console.warn(`Gemini ${model} HTTP ${res.status}`);
        continue;
      }
      const data = await res.json();
      const text = data?.candidates?.[0]?.content?.parts?.map((p) => p.text || "").join("").trim();
      if (text) return { reply: text, provider: `${ADMIN_GEMINI_KEY_LABEL} (${model})` };
    } catch (err) {
      console.warn(`Gemini ${model} failed: ${sanitizeErrorMessage(err)}`);
    } finally {
      clearTimeout(timer);
    }
  }
  return null;
}

async function callAdminAiModel(systemPrompt, userPrompt) {
  lastQuotaRetryAfterSec = 0;
  const gemini = await callGeminiChat(systemPrompt, userPrompt);
  if (gemini) return gemini;
  const groq = await callGroqChat(systemPrompt, userPrompt);
  if (groq) return groq;
  if (lastQuotaRetryAfterSec > 0) {
    const mins = Math.max(1, Math.ceil(lastQuotaRetryAfterSec / 60));
    throw new Error(
      `מכסת ה-AI החינמית נוצלה כרגע (429). נסו שוב בעוד כ-${mins} דקות. שרת החדשות לא הושפע.`,
    );
  }
  throw new Error(
    "לא הצלחנו לקבל תשובה מספקי ה-AI כרגע (מכסה, זמן תגובה או תקלה זמנית). נסו שוב בעוד כמה דקות. שרת החדשות לא הושפע.",
  );
}

async function loadAdminChatHistoryAndMemory(data) {
  let historyText = "";
  let memorySummary = "";
  const chatId = String(data.chatId || "");
  const adminUid = String(data.adminUid || "");
  try {
    if (VALID_ID_RE.test(chatId)) {
      const snap = await db
        .collection("adminAiChats")
        .doc(chatId)
        .collection("messages")
        .orderBy("createdAt", "desc")
        .limit(81)
        .get();
      const msgs = snap.docs
        .map((d) => ({ id: d.id, ...(d.data() || {}) }))
        .filter((m) => m.id !== String(data.messageId || ""))
        .reverse();
      historyText = formatAdminHistory(msgs);
    }
  } catch (err) {
    console.warn(`Admin history load failed: ${sanitizeErrorMessage(err)}`);
  }
  try {
    if (VALID_ID_RE.test(adminUid)) {
      const memSnap = await db.collection("adminAiMemory").doc(adminUid).get();
      if (memSnap.exists) {
        memorySummary = String(memSnap.data()?.summary || "").slice(0, ADMIN_MEMORY_MAX_CHARS);
      }
    }
  } catch (err) {
    console.warn(`Admin memory load failed: ${sanitizeErrorMessage(err)}`);
  }
  return { historyText, memorySummary };
}

async function updateAdminMemory(data, question, answer) {
  const adminUid = String(data.adminUid || "");
  if (!VALID_ID_RE.test(adminUid)) return;
  try {
    const ref = db.collection("adminAiMemory").doc(adminUid);
    const snap = await ref.get();
    const existing = snap.exists ? String(snap.data()?.summary || "") : "";
    const { dateLabel } = getIsraelDateParts(new Date());
    const summary = appendAdminMemory(existing, question, answer, dateLabel);
    if (summary && summary !== existing) {
      await ref.set(
        {
          adminUid,
          summary,
          updatedAt: FieldValue.serverTimestamp(),
          updatedAtMs: Date.now(),
        },
        { merge: true },
      );
    }
  } catch (err) {
    console.warn(`Admin memory update failed: ${sanitizeErrorMessage(err)}`);
  }
}

async function executeConfirmedAction(reqData) {
  if (reqData.approved !== true) {
    throw new Error("הפעולה חסומה: חסר אישור מפורש מהמנהל (approved=true).");
  }

  const actionType = String(reqData.actionType || "").trim();
  if (actionType === "delete_article") {
    const articleId = String(reqData.articleId || "").trim();
    if (!VALID_ID_RE.test(articleId)) throw new Error("מזהה כתבה למחיקה אינו תקין.");
    const ref = db.collection("articles").doc(articleId);
    const snap = await ref.get();
    if (!snap.exists) {
      return {
        answer: `הכתבה (${articleId}) כבר אינה קיימת במאגר Firestore.`,
        provider: "GitHub Actions Server",
      };
    }
    const title = String(snap.data()?.title || articleId);
    await ref.delete();
    return {
      answer: `הכתבה "${title}" נמחקה לצמיתות ממאגר Firestore לכל המשתמשים.`,
      provider: "GitHub Actions Server",
    };
  }

  if (actionType === "delete_comment") {
    const articleId = String(reqData.articleId || "").trim();
    const commentId = String(reqData.commentId || "").trim();
    if (!VALID_ID_RE.test(articleId) || !VALID_ID_RE.test(commentId)) {
      throw new Error("מזהה כתבה או תגובה אינו תקין.");
    }
    const ref = db.collection("articles").doc(articleId).collection("comments").doc(commentId);
    await ref.delete();
    return {
      answer: `התגובה (${commentId}) נמחקה לצמיתות מתוך הכתבה ${articleId}.`,
      provider: "GitHub Actions Server",
    };
  }

  if (actionType === "pause_notifications") {
    const pausedUntilMs = Date.now() + 60 * 60 * 1000;
    const { dateLabel, timeLabel } = getIsraelDateParts(new Date(pausedUntilMs));
    await db.collection("meta").doc("pushControl").set(
      {
        pausedUntilMs,
        updatedAtMs: Date.now(),
        updatedBy: ADMIN_EMAIL,
      },
      { merge: true }
    );
    return {
      answer: `שליחת התראות Push מהשרת הושהתה לשעה הקרובה (עד ${dateLabel} בשעה ${timeLabel}). הכתבות ימשיכו להישמר כרגיל באפליקציה.`,
      provider: "GitHub Actions Server",
    };
  }

  if (actionType === "check_server") {
    const ctx = await gatherServerContext("");
    const h = ctx.health || {};
    const statusText =
      h.status === "ok" ? "תקין" : h.status === "degraded" ? "חלקי" : h.status || "לא ידוע";
    const errText =
      Array.isArray(h.recentErrors) && h.recentErrors.length > 0
        ? `\nשגיאות אחרונות: ${h.recentErrors.slice(0, 3).join(" | ")}`
        : "\nאין שגיאות רשומות בריצה האחרונה.";
    return {
      answer:
        `בדיקת שרת הושלמה:\n` +
        `• סטטוס: ${statusText} (עודכן ${h.lastRunDateLabel || ""} ${h.lastRunTimeLabel || ""})\n` +
        `• מקורות תקינים: ${h.healthyFeeds || 0}/${h.totalFeeds || 0}\n` +
        `• כתבות שנשמרו בריצה אחרונה: ${h.articlesSaved || 0}\n` +
        `• כפילויות שנמנעו / הוסרו: ${h.duplicatesPrevented || 0} / ${h.duplicatesDeleted || 0}\n` +
        `• התראות היום: ${h.sentToday || 0}/${h.dailyPushLimit || 300}\n` +
        `• משתמשים רשומים: ${ctx.usersSummary.totalUsers} (פעילים היום: ${ctx.usersSummary.activeToday})\n` +
        `• דיווחי טעויות פתוחים: ${ctx.openReportsCount}` +
        errText,
      provider: "GitHub Actions Server",
    };
  }

  if (actionType === "trigger_scan") {
    const ghToken = (process.env.GH_TOKEN || process.env.GITHUB_TOKEN || "").trim();
    const ghRepo = (process.env.GITHUB_REPOSITORY || "").trim();
    const ghRef = (process.env.GITHUB_REF_NAME || "main").trim();
    if (ghToken && ghRepo) {
      try {
        const dispatchUrl = `https://api.github.com/repos/${ghRepo}/actions/workflows/news.yml/dispatches`;
        const res = await fetch(dispatchUrl, {
          method: "POST",
          headers: {
            Authorization: `Bearer ${ghToken}`,
            Accept: "application/vnd.github+json",
            "User-Agent": "AI-Pulse-Admin-AI/1.0",
            "Content-Type": "application/json",
            "X-GitHub-Api-Version": "2022-11-28",
          },
          body: JSON.stringify({ ref: ghRef }),
        });
        if (res.ok || res.status === 204) {
          return {
            answer: "סריקת החדשות (news.yml) הופעלה ידנית כעת ב-GitHub Actions ותעדכן את הכתבות תוך כדקה.",
            provider: "GitHub Actions Dispatch",
          };
        }
        console.warn(`workflow_dispatch returned HTTP ${res.status}`);
      } catch (err) {
        console.warn(`workflow_dispatch failed: ${sanitizeErrorMessage(err)}`);
      }
    }
    return {
      answer:
        "לא ניתן להפעיל workflow_dispatch מיידי עם ההרשאות הנוכחיות, ולכן הבקשה סומנה — סריקת החדשות האוטומטית תופעל ממילא במחזור הבא (הלולאה בודקת כל 5 דקות).",
      provider: "GitHub Actions Schedule",
    };
  }

  throw new Error(`סוג פעולה אינו מוכר: ${actionType}`);
}

async function recoverStuckProcessingDocs() {
  const procSnap = await db
    .collection("adminAiRequests")
    .where("status", "==", "processing")
    .limit(5)
    .get();
  if (procSnap.empty) return;

  const cutoffMs = Date.now() - STALE_PROCESSING_MS;
  for (const doc of procSnap.docs) {
    const d = doc.data() || {};
    const startedMs = Number(d.processingStartedAtMs || 0) || timestampToMs(d.processingStartedAt);
    if (startedMs > 0 && startedMs < cutoffMs) {
      const batch = db.batch();
      batch.update(doc.ref, {
        status: "error",
        errorMessage: "זמן העיבוד פג לפני השלמת התשובה. ניתן לשלוח שוב.",
        completedAt: FieldValue.serverTimestamp(),
        completedAtMs: Date.now(),
      });
      const chatId = String(d.chatId || "");
      const messageId = String(d.messageId || "");
      if (VALID_ID_RE.test(chatId) && VALID_ID_RE.test(messageId)) {
        const chatRef = db.collection("adminAiChats").doc(chatId);
        const messageRef = chatRef.collection("messages").doc(messageId);
        const [chatSnap, messageSnap] = await Promise.all([chatRef.get(), messageRef.get()]);
        if (messageSnap.exists) {
          batch.update(messageRef, {
            status: "error",
            errorMessage: "העיבוד נתקע לפני השלמת התשובה. אפשר לנסות שוב.",
            updatedAt: FieldValue.serverTimestamp(),
          });
        }
        if (chatSnap.exists) batch.update(chatRef, { updatedAt: FieldValue.serverTimestamp() });
      }
      await batch.commit();
      console.log(`Recovered stale admin AI request ${doc.id}.`);
    }
  }
}

async function isAuthorizedAdminRequest(data) {
  const declaredEmail = String(data.adminEmail || "").trim().toLowerCase();
  if (declaredEmail === ADMIN_EMAIL) return true;
  const requestedBy = String(data.requestedBy || "").trim();
  if (!requestedBy) return false;
  if (requestedBy.toLowerCase() === ADMIN_EMAIL) return true;
  if (!VALID_ID_RE.test(requestedBy)) return false;
  const profile = await db.collection("users").doc(requestedBy).get();
  return String(profile.data()?.email || "").trim().toLowerCase() === ADMIN_EMAIL;
}

async function processSingleRequest(docSnap) {
  const docRef = docSnap.ref;
  const claimed = await db.runTransaction(async (tx) => {
    const fresh = await tx.get(docRef);
    if (!fresh.exists) return null;
    const data = fresh.data() || {};
    if (data.status !== "pending") return null;
    const chatId = String(data.chatId || "");
    const messageId = String(data.messageId || "");
    let messageRef = null;
    if (VALID_ID_RE.test(chatId) && VALID_ID_RE.test(messageId)) {
      messageRef = db.collection("adminAiChats").doc(chatId).collection("messages").doc(messageId);
      const messageSnap = await tx.get(messageRef);
      if (messageSnap.exists) {
        tx.update(messageRef, {
          status: "processing",
          errorMessage: "",
          updatedAt: FieldValue.serverTimestamp(),
        });
      } else {
        messageRef = null;
      }
    }
    tx.update(docRef, {
      status: "processing",
      processingStartedAt: FieldValue.serverTimestamp(),
      processingStartedAtMs: Date.now(),
      processingByRunId: RUN_ID,
    });
    return { data, messageRef };
  });

  if (!claimed) {
    console.log(`↷ Skipped ${docSnap.id} (already claimed by another runner).`);
    return;
  }

  const { data: lockedData, messageRef } = claimed;
  try {
    if (!(await isAuthorizedAdminRequest(lockedData))) {
      throw new Error("בקשה נדחתה: כתובת המייל אינה מורשית לניהול.");
    }

    const reqType = String(lockedData.type || "question").trim();
    if (reqType === "action") {
      const result = await executeConfirmedAction(lockedData);
      const batch = db.batch();
      batch.update(docRef, {
        status: "done",
        answer: String(result.answer || "").slice(0, 60000),
        response: String(result.answer || "").slice(0, 60000),
        provider: String(result.provider || "GitHub Actions").slice(0, 120),
        errorMessage: "",
        completedAt: FieldValue.serverTimestamp(),
        completedAtMs: Date.now(),
      });
      await batch.commit();
      console.log(`✓ Completed approved action ${docSnap.id} (${lockedData.actionType})`);
      return;
    }

    const question = String(lockedData.question || lockedData.prompt || "").trim();
    if (!question) throw new Error("השאלה ריקה.");

    const ctx = await gatherServerContext(String(lockedData.articleId || "").trim());
    const contextText = formatContextForPrompt(lockedData, ctx);
    const { historyText, memorySummary } = await loadAdminChatHistoryAndMemory(lockedData);

    const systemPrompt = `אתה עוזר ה-AI הפרטי של דודי, מנהל האפליקציה AI Pulse. אפשר לשאול אותך כל שאלה כללית, וגם שאלות על כתבות, שרת וניהול.
ענה תמיד בעברית ברורה, עניינית ומדויקת, באורך שמתאים לשאלה ולמה שהמנהל ביקש.
בשאלות על המערכת התבסס על הנתונים שסופקו ואל תמציא נתונים. בשאלות כלליות ענה מהידע שלך וציין אי-ודאות כשצריך.
השתמש בזיכרון ובהיסטוריית השיחה שסופקו כדי להמשיך שיחה טבעית, אבל אל תחשוף אותם כרשימה אלא אם ביקשו.
לעולם אל תבצע או תטען שביצעת פעולות מחיקה או שינוי בעצמך — אם נדרשת פעולה, ציין שהמנהל יכול לאשר אותה מפורשות בכפתור האישור באפליקציה.
אל תבקש ואל תשמור סיסמאות, מפתחות API או סודות.`;

    const promptParts = [];
    if (memorySummary) promptParts.push(`זיכרון מתמשך על המנהל והשיחות הקודמות:\n${memorySummary}`);
    if (historyText) promptParts.push(`היסטוריית השיחה האחרונה:\n${historyText}`);
    if (contextText) promptParts.push(`נתוני מערכת עדכניים מ-Firestore:\n${contextText}`);
    promptParts.push(`שאלת המנהל: ${question.slice(0, 30000)}`);
    const userPrompt = promptParts.join("\n\n").slice(0, 240000);

    const { reply, provider } = await callAdminAiModel(systemPrompt, userPrompt);
    const suggestion = detectSuggestedAdminAction(question, String(lockedData.articleId || "").trim());

    const answer = String(reply).slice(0, 60000);
    const batch = db.batch();
    batch.update(docRef, {
      status: "done",
      answer,
      response: answer,
      provider: String(provider).slice(0, 120),
      errorMessage: "",
      ...(suggestion.suggestedActionType ? suggestion : {}),
      completedAt: FieldValue.serverTimestamp(),
      completedAtMs: Date.now(),
    });
    if (messageRef) {
      const chatRef = messageRef.parent.parent;
      const responseRef = messageRef.parent.doc(`${messageRef.id}_assistant`);
      batch.update(messageRef, {
        status: "done",
        errorMessage: "",
        updatedAt: FieldValue.serverTimestamp(),
      });
      batch.set(responseRef, {
        role: "assistant",
        content: answer,
        status: "done",
        errorMessage: "",
        requestId: docSnap.id,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      });
      if (chatRef) {
        batch.update(chatRef, {
          lastMessagePreview: answer.slice(0, 240),
          updatedAt: FieldValue.serverTimestamp(),
        });
      }
    }
    await batch.commit();
    await updateAdminMemory(lockedData, question, answer);
    console.log(`✓ Answered admin AI question ${docSnap.id} via ${provider}`);
  } catch (err) {
    const safeErr = sanitizeErrorMessage(err);
    const batch = db.batch();
    batch.update(docRef, {
      status: "error",
      errorMessage: safeErr,
      completedAt: FieldValue.serverTimestamp(),
      completedAtMs: Date.now(),
    });
    if (messageRef) {
      batch.update(messageRef, {
        status: "error",
        errorMessage: safeErr,
        updatedAt: FieldValue.serverTimestamp(),
      });
    }
    await batch.commit().catch((writeError) => {
      console.error(`Failed to persist error status for ${docSnap.id}: ${sanitizeErrorMessage(writeError)}`);
    });
    const errorType = err instanceof Error ? err.name : "UnknownError";
    console.warn(`⚠ Failed admin AI request ${docSnap.id} (${errorType}).`);
  }
}

async function main() {
  await recoverStuckProcessingDocs();

  // Single-field equality query without orderBy requires zero composite index in Firestore
  const pendingSnap = await db
    .collection("adminAiRequests")
    .where("status", "==", "pending")
    .limit(20)
    .get();

  if (pendingSnap.empty) {
    console.log("No pending admin AI requests. Exiting cleanly.");
    return;
  }

  const orderedDocs = [...pendingSnap.docs]
    .sort((a, b) => timestampToMs(a.data()?.createdAt) - timestampToMs(b.data()?.createdAt))
    .slice(0, MAX_REQUESTS_PER_RUN);

  console.log(`Found ${pendingSnap.size} pending adminAiRequests; processing ${orderedDocs.length}...`);
  const cycleStartMs = Date.now();
  for (const docSnap of orderedDocs) {
    // The workflow cycle is 2 minutes; one request can take up to
    // 2 Gemini models + Groq timeouts. Starting another request late in
    // the cycle pushes the 27-cycle job past its 65-minute timeout and
    // the run gets cancelled mid-request (stuck "processing"). Leave the
    // rest pending for the next cycle instead.
    if (Date.now() - cycleStartMs > 100_000) {
      console.log("Admin AI cycle deadline reached; remaining requests stay pending for the next cycle.");
      break;
    }
    await processSingleRequest(docSnap);
  }
  console.log("Admin AI queue processing complete.");
}

main().catch((err) => {
  const errorType = err instanceof Error ? err.name : "UnknownError";
  const safeMessage = sanitizeErrorMessage(err);
  const code = String(err?.code || err?.status || "");
  console.error(`Admin AI processor fatal error (${errorType}${code ? ` ${code}` : ""}): ${safeMessage}`);
  // Firestore free daily quota exhausted is a known degraded state, not a
  // code failure: exit cleanly so the hourly loop does not spam failure
  // emails. The next cycle/hour retries after the quota resets.
  if (code === "8" || /RESOURCE_EXHAUSTED|Free daily read units|Quota limit exceeded/i.test(safeMessage)) {
    console.log("Firestore quota exhausted; admin AI queue will retry on a later cycle.");
    process.exit(0);
  }
  process.exit(1);
});
