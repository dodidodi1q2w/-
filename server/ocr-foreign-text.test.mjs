import test from "node:test";
import assert from "node:assert/strict";
import { foreignScriptRatio, ocrForeignTextCheck } from "./ocr-foreign-text.mjs";

test("ocr gate is off by default", async () => {
  const r = await ocrForeignTextCheck("https://example.com/a.jpg", { enabled: false });
  assert.equal(r.status, "disabled");
  assert.equal(r.foreign, false);
});

test("foreign script ratio detects arabic/cjk text", () => {
  assert.ok(foreignScriptRatio("أخبار عاجلة اليوم") > 0.8);
  assert.ok(foreignScriptRatio("Breaking news today") === 0);
});

test("injected recognizer flags foreign text and passes clean text", async () => {
  const bad = await ocrForeignTextCheck("https://example.com/a.jpg", {
    enabled: true, recognizeFn: async () => "新闻标题内容测试",
  });
  assert.equal(bad.foreign, true);
  const good = await ocrForeignTextCheck("https://example.com/a.jpg", {
    enabled: true, recognizeFn: async () => "OpenAI releases a new model",
  });
  assert.equal(good.foreign, false);
});

test("ocr timeout fails open to metadata gates", async () => {
  const r = await ocrForeignTextCheck("https://example.com/a.jpg", {
    enabled: true, timeoutMs: 20,
    recognizeFn: () => new Promise((res) => setTimeout(() => res("late"), 200)),
  });
  assert.equal(r.foreign, false);
  assert.match(r.status, /timeout/);
});
