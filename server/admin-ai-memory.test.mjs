import test from "node:test";
import assert from "node:assert/strict";
import {
  appendAdminMemory,
  containsSecretLikeText,
  formatAdminHistory,
  ADMIN_MEMORY_MAX_CHARS,
} from "./admin-ai-memory.mjs";

test("memory appends, caps lines/chars, and drops secret-like text", () => {
  let mem = "";
  for (let i = 0; i < 320; i++) {
    mem = appendAdminMemory(mem, `שאלה מספר ${i} על נושא כללי`, `תשובה קצרה ${i}`, "25/12/2026");
  }
  assert.ok(mem.length <= ADMIN_MEMORY_MAX_CHARS);
  assert.ok(mem.split("\n").length <= 300);
  assert.ok(mem.includes("שאלה מספר 319"));
  const before = mem;
  mem = appendAdminMemory(mem, "הסיסמה שלי היא abc123", "לא שומר סיסמאות");
  assert.equal(mem, before);
  assert.equal(containsSecretLikeText("api_key=xyz"), true);
  assert.equal(containsSecretLikeText("מה מזג האוויר מחר"), false);
});

test("history keeps a long conversation within a generous context budget", () => {
  const msgs = Array.from({ length: 100 }, (_, i) => ({
    role: i % 2 ? "assistant" : "user",
    content: `הודעה ${i} ` + "א".repeat(500),
  }));
  const out = formatAdminHistory(msgs);
  assert.ok(out.split("\n").length <= 80);
  assert.ok(out.length <= 120000 + 80);
  assert.ok(out.includes("הודעה 99"));
});
