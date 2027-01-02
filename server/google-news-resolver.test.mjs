import test from "node:test";
import assert from "node:assert/strict";
import {
  extractPublisherUrlFromGoogleNewsHtml,
  isGoogleNewsUrl,
  resolveGoogleNewsUrl,
} from "./google-news-resolver.mjs";

const WRAPPER = "https://news.google.com/rss/articles/CBMiExampleToken?oc=5";

test("canonical publisher URL is extracted from served HTML", () => {
  const html = `<html><head><link rel="canonical" href="https://www.engadget.com/ai/story-123.html"></head></html>`;
  assert.equal(extractPublisherUrlFromGoogleNewsHtml(html), "https://www.engadget.com/ai/story-123.html");
});

test("og:url and meta refresh are accepted, Google hosts and homepages rejected", () => {
  assert.equal(
    extractPublisherUrlFromGoogleNewsHtml(`<meta property="og:url" content="https://example.com/news/ai">`),
    "https://example.com/news/ai",
  );
  assert.equal(
    extractPublisherUrlFromGoogleNewsHtml(`<meta http-equiv="refresh" content="0; url=https://example.com/a/b">`),
    "https://example.com/a/b",
  );
  assert.equal(
    extractPublisherUrlFromGoogleNewsHtml(`<link rel="canonical" href="https://news.google.com/articles/x">`),
    "",
  );
  assert.equal(
    extractPublisherUrlFromGoogleNewsHtml(`<link rel="canonical" href="https://example.com/">`),
    "",
  );
});

test("JS shell without publisher URL fails honestly", async () => {
  const fetchImpl = async () => ({
    ok: true,
    status: 200,
    url: WRAPPER,
    body: { cancel: async () => {} },
    text: async () => `<html><head><title>Google News</title></head><body><div id="app"></div></body></html>`,
  });
  const r = await resolveGoogleNewsUrl(WRAPPER, { fetchImpl });
  assert.equal(r.resolved, false);
  assert.equal(r.url, WRAPPER);
  assert.equal(r.reason, "google_js_shell_no_publisher_url");
});

test("HTTP redirect to publisher resolves", async () => {
  const fetchImpl = async () => ({
    ok: true,
    status: 200,
    url: "https://www.theverge.com/2027/1/2/ai-story",
    body: { cancel: async () => {} },
    text: async () => "",
  });
  const r = await resolveGoogleNewsUrl(WRAPPER, { fetchImpl });
  assert.equal(r.resolved, true);
  assert.equal(r.method, "http_redirect");
});

test("non-Google URL is untouched and fetch failure is coded", async () => {
  assert.equal(isGoogleNewsUrl("https://example.com/a"), false);
  const direct = await resolveGoogleNewsUrl("https://example.com/a", {
    fetchImpl: async () => { throw new Error("must not fetch"); },
  });
  assert.equal(direct.reason, "not_google_news");
  const failed = await resolveGoogleNewsUrl(WRAPPER, {
    fetchImpl: async () => { throw new Error("network"); },
  });
  assert.equal(failed.resolved, false);
  assert.equal(failed.reason, "fetch_failed");
});
