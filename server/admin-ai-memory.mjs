// Long-term memory (generous technical bound only, compressed near model context limits) for the admin-only general AI chat.
// Stored in Firestore adminAiMemory/{adminUid}; only the verified admin can
// read/write it (see firestore.rules). Never store secrets: lines that look
// like passwords/keys/tokens are dropped before saving.

export const ADMIN_MEMORY_MAX_CHARS = 60000;
export const ADMIN_MEMORY_MAX_LINES = 300;
export const ADMIN_HISTORY_MAX_MESSAGES = 80;
export const ADMIN_HISTORY_MAX_CHARS = 120000;

const SECRET_RE =
  /(api[_-]?key|password|passwd|secret|token|bearer\s|ghp_[a-z0-9]|sk-[a-z0-9]|AIza[0-9A-Za-z_-]{10,}|סיסמ|מפתח\s*(api|סודי))/i;

export function containsSecretLikeText(text) {
  return SECRET_RE.test(String(text || ""));
}

function cleanLine(text, max) {
  return String(text || "")
    .replace(/\s+/g, " ")
    .trim()
    .slice(0, max);
}

/** Append one Q/A fact line, compressing oldest lines beyond the caps. */
export function appendAdminMemory(existingSummary, question, answer, dateLabel = "") {
  const q = cleanLine(question, 1000);
  const a = cleanLine(answer, 2000);
  if (!q || !a || containsSecretLikeText(q) || containsSecretLikeText(a)) {
    return String(existingSummary || "").slice(0, ADMIN_MEMORY_MAX_CHARS);
  }
  const line = `• ${dateLabel ? `${dateLabel}: ` : ""}שאל: ${q} | ענה: ${a}`;
  let lines = String(existingSummary || "")
    .split("\n")
    .map((l) => l.trim())
    .filter(Boolean)
    .filter((l) => l !== line);
  lines.push(line);
  lines = lines.slice(-ADMIN_MEMORY_MAX_LINES);
  let summary = lines.join("\n");
  while (summary.length > ADMIN_MEMORY_MAX_CHARS && lines.length > 1) {
    lines.shift();
    summary = lines.join("\n");
  }
  return summary.slice(0, ADMIN_MEMORY_MAX_CHARS);
}

/** Format at most the last N chat messages within a char budget. */
export function formatAdminHistory(messages = []) {
  const recent = (Array.isArray(messages) ? messages : [])
    .filter((m) => m && (m.role === "user" || m.role === "assistant"))
    .slice(-ADMIN_HISTORY_MAX_MESSAGES);
  const lines = [];
  let total = 0;
  for (const m of recent) {
    const who = m.role === "user" ? "המנהל" : "ה-AI";
    const line = `${who}: ${cleanLine(m.content, 8000)}`;
    if (total + line.length > ADMIN_HISTORY_MAX_CHARS) break;
    lines.push(line);
    total += line.length;
  }
  return lines.join("\n");
}
