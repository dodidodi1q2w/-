/**
 * AI Pulse — Unified Watchdog & Admin-Only AI Worker (Cloudflare Free Tier)
 *
 * Security invariants:
 *   - ZERO API keys, tokens, or service accounts are stored in code.
 *   - All admin HTTP routes verify a real Firebase ID Token (RS256 signature via Google JWKS),
 *     audience/issuer/expiry, email_verified === true, AND email === "d0527102665@gmail.com".
 *   - Gemini/Groq keys live strictly in Cloudflare Worker Secrets (`GEMINI_API_KEY`, optional `GROQ_API_KEY`).
 *   - Mutating actions (`/admin/action`) NEVER run automatically; they require `confirmed: true`.
 */

const DEFAULT_PROJECT_ID = "gen-lang-client-0655823956";
const DEFAULT_DATABASE_ID = "ai-studio-android-aipulse-270afc62-1d29-4fbc-8d37-08b336efbfcc";
const ADMIN_EMAIL = "d0527102665@gmail.com";
const WORKFLOW_FILE = "news.yml";
const DEFAULT_STALE_MINUTES = 20;
const JWKS_URL =
  "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";

let cachedJwks = { expiresAtMs: 0, keys: [] };

function jsonResponse(data, status = 200) {
  return new Response(JSON.stringify(data, null, 2), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
    },
  });
}

function base64UrlToUint8Array(b64url) {
  const padded = b64url.replace(/-/g, "+").replace(/_/g, "/") + "=".repeat((4 - (b64url.length % 4)) % 4);
  const binary = atob(padded);
  const out = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) out[i] = binary.charCodeAt(i);
  return out;
}

function uint8ArrayToBase64Url(bytes) {
  let binary = "";
  for (let i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function decodeJwtPart(b64url) {
  const bytes = base64UrlToUint8Array(b64url);
  return JSON.parse(new TextDecoder().decode(bytes));
}

async function getGoogleJwks() {
  if (cachedJwks.keys.length > 0 && Date.now() < cachedJwks.expiresAtMs) {
    return cachedJwks.keys;
  }
  const res = await fetch(JWKS_URL);
  if (!res.ok) throw new Error(`Failed loading Google JWKS (${res.status})`);
  const cc = res.headers.get("cache-control") || "";
  const maxAgeMatch = cc.match(/max-age=(\d+)/i);
  const maxAgeSec = maxAgeMatch ? Number(maxAgeMatch[1]) : 3600;
  const data = await res.json();
  const keys = Array.isArray(data?.keys) ? data.keys : [];
  cachedJwks = { expiresAtMs: Date.now() + Math.max(300, maxAgeSec) * 1000, keys };
  return keys;
}

async function verifyAdminFirebaseToken(request, env) {
  const authHeader = request.headers.get("authorization") || "";
  const match = authHeader.match(/^Bearer\s+(.+)$/i);
  if (!match) {
    return { ok: false, status: 401, error: "חסר טוקן אימות (Bearer token)." };
  }
  const token = match[1].trim();
  const parts = token.split(".");
  if (parts.length !== 3) {
    return { ok: false, status: 401, error: "פורמט טוקן אינו תקין." };
  }

  let header;
  let payload;
  try {
    header = decodeJwtPart(parts[0]);
    payload = decodeJwtPart(parts[1]);
  } catch {
    return { ok: false, status: 401, error: "לא ניתן לפענח את הטוקן." };
  }

  const projectId = (env.FIREBASE_PROJECT_ID || DEFAULT_PROJECT_ID).trim();
  const nowSec = Math.floor(Date.now() / 1000);
  if (header?.alg !== "RS256" || !header?.kid) {
    return { ok: false, status: 401, error: "אלגוריתם אימות לא נתמך." };
  }
  if (payload?.aud !== projectId || payload?.iss !== `https://securetoken.google.com/${projectId}`) {
    return { ok: false, status: 403, error: "פרויקט Firebase אינו תואם." };
  }
  if (!payload?.sub || typeof payload.exp !== "number" || payload.exp <= nowSec) {
    return { ok: false, status: 401, error: "פג תוקף ההתחברות. יש לנסות שוב." };
  }

  const jwks = await getGoogleJwks();
  const jwk = jwks.find((k) => k.kid === header.kid);
  if (!jwk) {
    return { ok: false, status: 401, error: "מפתח האימות של Google לא נמצא." };
  }

  const cryptoKey = await crypto.subtle.importKey(
    "jwk",
    jwk,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["verify"]
  );
  const signedData = new TextEncoder().encode(`${parts[0]}.${parts[1]}`);
  const signature = base64UrlToUint8Array(parts[2]);
  const validSig = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", cryptoKey, signature, signedData);
  if (!validSig) {
    return { ok: false, status: 401, error: "חתימת הטוקן אינה תקינה." };
  }

  const email = String(payload.email || "").toLowerCase().trim();
  if (email !== ADMIN_EMAIL || payload.email_verified !== true) {
    return { ok: false, status: 403, error: "גישה שמורה למנהל המערכת בלבד." };
  }

  return { ok: true, uid: payload.sub, email };
}

async function getGithubLatestRun(env) {
  const owner = (env.GITHUB_OWNER || "").trim();
  const repo = (env.GITHUB_REPO || "").trim();
  const token = (env.GITHUB_TOKEN || "").trim();
  if (!owner || !repo || !token) return null;

  const headers = {
    Authorization: `Bearer ${token}`,
    Accept: "application/vnd.github+json",
    "User-Agent": "AI-Pulse-Watchdog-Worker/2.0",
    "X-GitHub-Api-Version": "2022-11-28",
  };
  const runsUrl = `https://api.github.com/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/actions/workflows/${WORKFLOW_FILE}/runs?per_page=1`;
  const runsRes = await fetch(runsUrl, { method: "GET", headers });
  if (!runsRes.ok) return { errorStatus: runsRes.status };
  const data = await runsRes.json();
  return Array.isArray(data?.workflow_runs) ? data.workflow_runs[0] || null : null;
}

async function checkAndTrigger(env, forceDispatch = false) {
  const owner = (env.GITHUB_OWNER || "").trim();
  const repo = (env.GITHUB_REPO || "").trim();
  const token = (env.GITHUB_TOKEN || "").trim();
  const branch = (env.GITHUB_BRANCH || "main").trim();
  const staleMinutes = Number(env.STALE_THRESHOLD_MINUTES || DEFAULT_STALE_MINUTES);
  const staleMs = Math.max(10, staleMinutes) * 60 * 1000;

  if (!owner || !repo || !token) {
    return {
      ok: false,
      action: "skipped_missing_config",
      message: "חסרים סודות GITHUB_OWNER / GITHUB_REPO / GITHUB_TOKEN ב-Cloudflare.",
    };
  }

  const headers = {
    Authorization: `Bearer ${token}`,
    Accept: "application/vnd.github+json",
    "User-Agent": "AI-Pulse-Watchdog-Worker/2.0",
    "X-GitHub-Api-Version": "2022-11-28",
  };

  const runsUrl = `https://api.github.com/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/actions/workflows/${WORKFLOW_FILE}/runs?per_page=1`;
  const runsRes = await fetch(runsUrl, { method: "GET", headers });
  if (!runsRes.ok) {
    return { ok: false, action: "error_checking_runs", status: runsRes.status };
  }

  const runsData = await runsRes.json();
  const latest = Array.isArray(runsData?.workflow_runs) ? runsData.workflow_runs[0] : null;

  if (latest) {
    if (latest.status === "queued" || latest.status === "in_progress") {
      return {
        ok: true,
        action: "skipped_already_running",
        latestStatus: latest.status,
        message: "סריקת חדשות כבר פועלת כרגע ב-GitHub Actions.",
      };
    }
    const lastStartedMs = Date.parse(latest.run_started_at || latest.created_at || "");
    if (!forceDispatch && Number.isFinite(lastStartedMs) && Date.now() - lastStartedMs < staleMs) {
      return {
        ok: true,
        action: "skipped_fresh",
        ageMinutes: Math.round((Date.now() - lastStartedMs) / 60000),
      };
    }
  }

  const dispatchUrl = `https://api.github.com/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/actions/workflows/${WORKFLOW_FILE}/dispatches`;
  const dispatchRes = await fetch(dispatchUrl, {
    method: "POST",
    headers: { ...headers, "Content-Type": "application/json" },
    body: JSON.stringify({ ref: branch }),
  });

  if (!dispatchRes.ok) {
    return { ok: false, action: "error_dispatch", status: dispatchRes.status };
  }

  return {
    ok: true,
    action: "dispatched",
    branch,
    message: "סריקת הכתבות הופעלה ב-GitHub Actions ותתעדכן תוך כדקה.",
  };
}

function pemToArrayBuffer(pem) {
  const b64 = pem
    .replace(/-----BEGIN [^-]+-----/, "")
    .replace(/-----END [^-]+-----/, "")
    .replace(/\s+/g, "");
  const binary = atob(b64);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes.buffer;
}

async function getGoogleServiceAccountAccessToken(env) {
  const raw = (env.FIREBASE_SERVICE_ACCOUNT || "").trim();
  if (!raw) return null;
  const sa = JSON.parse(raw);
  const nowSec = Math.floor(Date.now() / 1000);
  const header = uint8ArrayToBase64Url(
    new TextEncoder().encode(JSON.stringify({ alg: "RS256", typ: "JWT" }))
  );
  const claim = uint8ArrayToBase64Url(
    new TextEncoder().encode(
      JSON.stringify({
        iss: sa.client_email,
        scope: "https://www.googleapis.com/auth/datastore",
        aud: "https://oauth2.googleapis.com/token",
        iat: nowSec,
        exp: nowSec + 3600,
      })
    )
  );
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToArrayBuffer(sa.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sigBuf = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    key,
    new TextEncoder().encode(`${header}.${claim}`)
  );
  const jwt = `${header}.${claim}.${uint8ArrayToBase64Url(new Uint8Array(sigBuf))}`;
  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: `grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=${encodeURIComponent(jwt)}`,
  });
  if (!res.ok) throw new Error(`Service account OAuth failed (${res.status})`);
  const data = await res.json();
  return data.access_token || null;
}

async function deleteFirestoreDocument(env, docRelativePath) {
  const accessToken = await getGoogleServiceAccountAccessToken(env);
  if (!accessToken) {
    return { ok: false, missingServiceAccount: true, message: "סוד FIREBASE_SERVICE_ACCOUNT לא מוגדר ב-Worker." };
  }
  const projectId = (env.FIREBASE_PROJECT_ID || DEFAULT_PROJECT_ID).trim();
  const databaseId = (env.FIREBASE_DATABASE_ID || DEFAULT_DATABASE_ID).trim();
  const cleanPath = String(docRelativePath || "").replace(/^\/+/, "");
  const url = `https://firestore.googleapis.com/v1/projects/${encodeURIComponent(projectId)}/databases/${encodeURIComponent(databaseId)}/documents/${cleanPath}`;
  const res = await fetch(url, {
    method: "DELETE",
    headers: { Authorization: `Bearer ${accessToken}` },
  });
  if (!res.ok) {
    return { ok: false, status: res.status, message: `מחיקה ב-Firestore נכשלה (HTTP ${res.status}).` };
  }
  return { ok: true, message: "המסמך נמחק מ-Firestore." };
}

async function callAdminAiModel(env, systemPrompt, userPrompt) {
  const geminiKey = (env.GEMINI_API_KEY || "").trim();
  const groqKey = (env.GROQ_API_KEY || "").trim();
  const models = [env.GEMINI_MODEL || "gemini-2.5-flash", "gemini-3.5-flash-lite", "gemini-3.8-flash"];

  if (geminiKey) {
    for (const model of models) {
      try {
        const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent?key=${encodeURIComponent(geminiKey)}`;
        const res = await fetch(endpoint, {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            systemInstruction: { parts: [{ text: systemPrompt }] },
            contents: [{ role: "user", parts: [{ text: userPrompt }] }],
            generationConfig: { temperature: 0.3 },
          }),
        });
        if (!res.ok) continue;
        const data = await res.json();
        const text = data?.candidates?.[0]?.content?.parts?.map((p) => p.text || "").join("").trim();
        if (text) return { reply: text, provider: `Gemini (${model})` };
      } catch {
        // try next model
      }
    }
  }

  if (groqKey) {
    const groqModel = (env.GROQ_MODEL || "llama-3.3-70b-versatile").trim();
    const res = await fetch("https://api.groq.com/openai/v1/chat/completions", {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${groqKey}`,
      },
      body: JSON.stringify({
        model: groqModel,
        temperature: 0.3,
        messages: [
          { role: "system", content: systemPrompt },
          { role: "user", content: userPrompt },
        ],
      }),
    });
    if (res.ok) {
      const data = await res.json();
      const text = data?.choices?.[0]?.message?.content?.trim();
      if (text) return { reply: text, provider: `Groq (${groqModel})` };
    }
  }

  throw new Error("אין מפתח AI פעיל ב-Worker (הגדירו GEMINI_API_KEY או GROQ_API_KEY ב-Cloudflare Secrets).");
}

function detectSuggestedAdminAction(question, articleId) {
  const q = String(question || "").toLowerCase();
  if ((q.includes("מחק") || q.includes("תמחק") || q.includes("להסיר") || q.includes("delete")) && articleId) {
    return { type: "delete_article", label: "מחק כתבה זו מהמאגר", articleId };
  }
  if (q.includes("סריקה") || q.includes("סרוק") || q.includes("תביא חדשות") || q.includes("רענן שרת")) {
    return { type: "trigger_scan", label: "הפעל סריקת כתבות עכשיו" };
  }
  if (q.includes("בדוק שרת") || q.includes("מצב שרת") || q.includes("בריאות") || q.includes("תקלה")) {
    return { type: "check_server", label: "בדוק מצב שרת" };
  }
  if (q.includes("עצור התראות") || q.includes("השהה התראות") || q.includes("שקט")) {
    return { type: "pause_notifications", label: "השהה התראות לשעה" };
  }
  return null;
}

export default {
  async scheduled(_event, env, ctx) {
    ctx.waitUntil(
      checkAndTrigger(env, false).then((result) => {
        console.log("AI Pulse watchdog scheduled result:", JSON.stringify(result));
      })
    );
  },

  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname;

    if (request.method === "GET" && (path === "/" || path === "/health")) {
      return jsonResponse({ ok: true, service: "ai-pulse-worker", mode: "ready" });
    }

    // Legacy manual watchdog trigger via secret header
    if (path === "/watchdog" || (request.method === "GET" && path === "/trigger")) {
      const expected = (env.MANUAL_SECRET || "").trim();
      if (!expected) {
        return new Response("Manual HTTP trigger disabled (set MANUAL_SECRET to enable).", { status: 403 });
      }
      const provided = request.headers.get("x-watchdog-secret") || "";
      if (provided !== expected) {
        return new Response("Unauthorized", { status: 401 });
      }
      const result = await checkAndTrigger(env, false);
      return jsonResponse(result, result.ok ? 200 : 502);
    }

    // Admin-only routes (Firebase ID Token verified cryptographically + d0527102665@gmail.com only)
    if (path === "/admin/ai-chat" || path === "/admin/action") {
      if (request.method !== "POST") {
        return jsonResponse({ ok: false, error: "Method not allowed" }, 405);
      }

      const authResult = await verifyAdminFirebaseToken(request, env);
      if (!authResult.ok) {
        return jsonResponse({ ok: false, error: authResult.error }, authResult.status);
      }

      let body = {};
      try {
        body = await request.json();
      } catch {
        return jsonResponse({ ok: false, error: "גוף הבקשה חייב להיות JSON תקין." }, 400);
      }

      if (path === "/admin/ai-chat") {
        const question = String(body.question || "").trim().slice(0, 2000);
        if (!question) {
          return jsonResponse({ ok: false, error: "השאלה ריקה." }, 400);
        }

        const latestRun = await getGithubLatestRun(env).catch(() => null);
        const contextBlock = [
          body.articleTitle ? `כותרת הכתבה הפתוחה: ${body.articleTitle}` : "",
          body.articleSource ? `מקור: ${body.articleSource}` : "",
          body.articleSummary ? `תקציר הכתבה: ${body.articleSummary}` : "",
          body.articleBodySnippet ? `קטע מהכתבה: ${String(body.articleBodySnippet).slice(0, 1200)}` : "",
          body.serverHealthSummary ? `מצב שרת מהאפליקציה: ${body.serverHealthSummary}` : "",
          body.usersSummary ? `סיכום משתמשים: ${body.usersSummary}` : "",
          latestRun?.status
            ? `ריצת GitHub Actions אחרונה: status=${latestRun.status}, conclusion=${latestRun.conclusion || "running"}, created=${latestRun.created_at || ""}`
            : "",
        ]
          .filter(Boolean)
          .join("\n");

        const systemPrompt = `אתה עוזר הניהול הפרטי של דודי (בעל האפליקציה AI Pulse).
ענה תמיד בעברית ברורה, עניינית ותמציתית.
התבסס על הנתונים שסופקו. אם תצטרך לבצע פעולת שינוי או מחיקה, ציין זאת והסבר שהביצוע דורש אישור מפורש בכפתור.`;

        const userPrompt = contextBlock
          ? `הקשר מערכת נוכחי:\n${contextBlock}\n\nשאלת דודי: ${question}`
          : `שאלת דודי: ${question}`;

        try {
          const { reply, provider } = await callAdminAiModel(env, systemPrompt, userPrompt);
          const suggestedAction = detectSuggestedAdminAction(question, body.articleId || "");
          return jsonResponse({
            ok: true,
            reply,
            provider,
            suggestedAction,
          });
        } catch (err) {
          return jsonResponse({ ok: false, error: err?.message || "שגיאת AI ב-Worker." }, 502);
        }
      }

      if (path === "/admin/action") {
        if (body.confirmed !== true) {
          return jsonResponse(
            { ok: false, error: "פעולת מנהל חסומה: נדרש אישור מפורש (confirmed=true)." },
            400
          );
        }
        const action = String(body.action || "").trim();

        if (action === "check_server") {
          const latestRun = await getGithubLatestRun(env).catch(() => null);
          const msg = latestRun?.status
            ? `מצב שרת GitHub Actions: ${latestRun.status} (${latestRun.conclusion || "פעיל כעת"}).`
            : "בדיקת שרת הושלמה. ניתן לראות פירוט מלא בכרטיס 'מצב שרת'.";
          return jsonResponse({ ok: true, action, message: msg, latestRun });
        }

        if (action === "trigger_scan") {
          const res = await checkAndTrigger(env, true);
          return jsonResponse(res, res.ok ? 200 : 502);
        }

        if (action === "delete_article") {
          const articleId = String(body.articleId || "").trim();
          if (!/^[a-zA-Z0-9_-]{1,128}$/.test(articleId)) {
            return jsonResponse({ ok: false, error: "מזהה כתבה אינו תקין." }, 400);
          }
          const delRes = await deleteFirestoreDocument(env, `articles/${articleId}`);
          return jsonResponse(delRes, delRes.ok ? 200 : 502);
        }

        if (action === "delete_comment") {
          const articleId = String(body.articleId || "").trim();
          const commentId = String(body.commentId || "").trim();
          if (!/^[a-zA-Z0-9_-]{1,128}$/.test(articleId) || !/^[a-zA-Z0-9_-]{1,128}$/.test(commentId)) {
            return jsonResponse({ ok: false, error: "מזהה כתבה או תגובה אינו תקין." }, 400);
          }
          const delRes = await deleteFirestoreDocument(env, `articles/${articleId}/comments/${commentId}`);
          return jsonResponse(delRes, delRes.ok ? 200 : 502);
        }

        return jsonResponse({ ok: false, error: "פעולה אינה נתמכת." }, 400);
      }
    }

    return jsonResponse({ ok: false, error: "Not found" }, 404);
  },
};
