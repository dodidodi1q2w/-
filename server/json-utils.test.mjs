import test from "node:test";
import assert from "node:assert/strict";
import {
  escapeControlCharsInJsonStrings,
  parseJsonWithControlCharFallback,
  settleWorkers,
} from "./json-utils.mjs";

test("raw newline/tab inside Hebrew string parses via fallback", () => {
  const raw = '[{"title":"שלום\nעולם\tחדש","index":0}]';
  assert.throws(() => JSON.parse(raw), /Bad control character/);
  const parsed = parseJsonWithControlCharFallback(raw);
  assert.equal(parsed[0].title, "שלום\nעולם\tחדש");
});

test("valid JSON is unchanged by escape", () => {
  const valid = '[{"title":"שלום עולם","index":0}]';
  assert.equal(escapeControlCharsInJsonStrings(valid), valid);
  assert.deepEqual(parseJsonWithControlCharFallback(valid), [
    { title: "שלום עולם", index: 0 },
  ]);
});

test("existing escape sequences are not broken", () => {
  const valid = '[{"title":"שורה\\nשנייה \\"מצוטטת\\"","index":0}]';
  assert.equal(escapeControlCharsInJsonStrings(valid), valid);
  assert.equal(
    parseJsonWithControlCharFallback(valid)[0].title,
    'שורה\nשנייה "מצוטטת"',
  );
});

test("control chars outside strings are left alone", () => {
  const raw = '[\n\t{"index":0}\n]';
  assert.equal(escapeControlCharsInJsonStrings(raw), raw);
});

test("one failed chunk keeps the successful chunk results", async () => {
  const results = [];
  const errors = await settleWorkers([
    (async () => {
      results.push({ index: 0, title: "נשמר" });
    })(),
    (async () => {
      throw new Error("chunk failed");
    })(),
  ]);
  assert.equal(results.length, 1);
  assert.equal(results[0].title, "נשמר");
  assert.equal(errors.length, 1);
  assert.match(String(errors[0].message), /chunk failed/);
});
