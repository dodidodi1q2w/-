import test from "node:test";
import assert from "node:assert/strict";
import {
  classifyImageCoverage,
  extractAdditionalSourceImageCandidates,
  parseSrcset,
  rejectionReason,
} from "./source-image-extractor.mjs";
import { renderNewsTextPlaceholder, NEWS_TEXT_PLACEHOLDER_CSS } from "./news-text-placeholder.mjs";

const base = "https://example.com/news/story";

test("structured og groups keep their own alt and dimensions", () => {
  const html = `
    <meta property="og:image" content="/first.jpg">
    <meta property="og:image:width" content="1200"><meta property="og:image:height" content="675">
    <meta property="og:image:alt" content="OpenAI office">
    <meta property="og:image" content="/second.jpg">
    <meta property="og:image:alt" content="Second scene">`;
  const out = extractAdditionalSourceImageCandidates(html, base);
  assert.equal(out[0].url, "https://example.com/first.jpg");
  assert.equal(out[0].width, 1200);
  assert.equal(out[0].alt, "OpenAI office");
  assert.equal(out[1].alt, "Second scene");
});

test("picture chooses decodable source, preload and amp-img are found", () => {
  const html = `
    <link rel="preload" as="image" imagesrcset="/hero-800.jpg 800w, /hero-1400.jpg 1400w">
    <picture><source type="image/avif" srcset="/photo.avif 1600w">
    <source type="image/webp" srcset="/photo-1200.webp 1200w">
    <img src="/photo-600.jpg" alt="Anthropic researchers"></picture>
    <amp-img src="/amp.jpg" width="1000" height="562" alt="Claude research"></amp-img>`;
  const urls = extractAdditionalSourceImageCandidates(html, base).map((c) => c.url);
  assert.ok(urls.includes("https://example.com/hero-1400.jpg"));
  assert.ok(urls.includes("https://example.com/photo-1200.webp"));
  assert.ok(urls.includes("https://example.com/amp.jpg"));
  assert.ok(!urls.some((u) => u.endsWith(".avif")));
});

test("schema, microdata, noscript, poster and inline hero are found", () => {
  const html = `
    <script type="application/ld+json">{"@graph":[
      {"@type":"Organization","logo":"/logo.png"},
      {"@type":"NewsArticle","image":{"@type":"ImageObject","contentUrl":"/schema.jpg","width":1200,"height":675,"caption":"NVIDIA chip"}}
    ]}</script>
    <meta itemprop="image" content="/micro.jpg">
    <noscript><img data-src="/noscript.jpg" alt="Google lab"></noscript>
    <article><video poster="/poster.jpg"></video>
    <div class="article-hero" style="background-image:url('/hero-bg.jpg')" aria-label="Meta AI lab"></div></article>`;
  const urls = extractAdditionalSourceImageCandidates(html, base).map((c) => c.url);
  for (const name of ["schema.jpg", "micro.jpg", "noscript.jpg", "poster.jpg", "hero-bg.jpg"]) {
    assert.ok(urls.some((u) => u.endsWith(name)), name);
  }
  assert.ok(!urls.some((u) => u.endsWith("logo.png")));
});

test("foreign script, archival, logo and tiny candidates are rejected", () => {
  assert.equal(rejectionReason({ url: "https://example.com/photo.jpg", alt: "صورة الخبر" }), "foreign_script_text");
  assert.equal(rejectionReason({ url: "https://example.com/photo.jpg", alt: "新闻图片" }), "foreign_script_text");
  assert.equal(rejectionReason({ url: "https://example.com/book-1917.jpg", alt: "Old book (1917)" }), "archival_or_text_image");
  assert.equal(rejectionReason({ url: "https://example.com/site-logo.png" }), "logo_avatar_ad_or_generic");
  assert.equal(rejectionReason({ url: "https://example.com/photo.jpg", width: 200, height: 120 }), "too_small");
});

test("srcset tolerates commas in CDN transforms", () => {
  const out = parseSrcset("https://cdn.example.com/w_800,h_450/photo.jpg 800w, https://cdn.example.com/w_1400,h_788/photo.jpg 1400w", base);
  assert.equal(out[0].width, 1400);
  assert.match(out[0].url, /w_1400,h_788/);
});

test("coverage classifier separates placeholder, fallback and source", () => {
  const out = classifyImageCoverage([
    { imageUrl: "https://example.com/a.jpg", imageOrigin: "source" },
    { imageUrl: "https://example.com/b.jpg", imageOrigin: "wikimedia" },
    { imageUrl: "", imageOrigin: "illustration", imageKind: "illustration" },
    { imageUrl: "", imageOrigin: "" },
  ]);
  assert.equal(out.withImagePct, 50);
  assert.equal(out.placeholderOrMissingPct, 50);
  assert.equal(out.sourceOrOfficialPct, 25);
  assert.equal(out.licensedFallbackPct, 25);
});

test("placeholder is a labelled text card without purple/logo centre", () => {
  const html = renderNewsTextPlaceholder({ category: "מודלים", title: "כותרת <b>בטוחה</b>", sourceName: "מקור", timeLabel: "04:54" });
  assert.match(html, /איור AI Pulse/);
  assert.match(html, /&lt;b&gt;/);
  assert.doesNotMatch(html, /<img|logo/i);
  assert.doesNotMatch(NEWS_TEXT_PLACEHOLDER_CSS, /background:#(?:6|7|8)[0-9a-f]{5}/i);
});
