// AI models sometimes emit raw control characters (newline/tab) inside JSON
// string values, which JSON.parse rejects ("Bad control character in string
// literal"). Escape those characters inside strings only; valid JSON and
// existing escape sequences are left untouched.
export function escapeControlCharsInJsonStrings(text) {
  const input = String(text ?? "");
  let out = "";
  let inString = false;
  let escaped = false;
  for (const ch of input) {
    if (!inString) {
      out += ch;
      if (ch === '"') inString = true;
      continue;
    }
    if (escaped) {
      out += ch;
      escaped = false;
      continue;
    }
    if (ch === "\\") {
      out += ch;
      escaped = true;
      continue;
    }
    if (ch === '"') {
      out += ch;
      inString = false;
      continue;
    }
    const code = ch.codePointAt(0);
    if (code <= 0x1f) {
      if (ch === "\n") out += "\\n";
      else if (ch === "\r") out += "\\r";
      else if (ch === "\t") out += "\\t";
      else out += `\\u${code.toString(16).padStart(4, "0")}`;
      continue;
    }
    out += ch;
  }
  return out;
}

export function parseJsonWithControlCharFallback(text) {
  try {
    return JSON.parse(text);
  } catch (err) {
    const repaired = escapeControlCharsInJsonStrings(text);
    if (repaired === text) throw err;
    return JSON.parse(repaired);
  }
}

// Run worker promises to completion; one rejection must not discard the
// results the other workers already collected.
export async function settleWorkers(workers) {
  const settled = await Promise.allSettled(workers);
  return settled
    .filter((s) => s.status === "rejected")
    .map((s) => s.reason);
}
