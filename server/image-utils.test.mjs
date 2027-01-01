import test from "node:test";
import assert from "node:assert/strict";
import {
  allocateArticleImages,
  createImageRegistry,
  deriveThumbnailUrl,
  probeImageMetadata,
  extractRankedImageCandidatesFromHtml,
  extractRssImageCandidates,
  fetchLicensedFallbackImage,
  imageIdentityForKey,
  imageIdentityForUrl,
  isBlockedImageCandidate,
  isLegacyGenericImage,
  normalizeImageUrlKey,
  assessExistingArticleImage,
  planExistingImageRepairs,
  rankImageCandidatesForArticle,
  remediateExistingArticlesImages,
  scoreImageRelevance,
  unwrapProxyOrRedirectUrl,
} from "./image-utils.mjs";

function makeMockFetch(routes = {}) {
  let wmSeq = 1;
  let ovSeq = 1;
  return async (url, init = {}) => {
    const s = String(url);
    if (typeof routes.handler === "function") {
      const handled = await routes.handler(s, init);
      if (handled) return handled;
    }
    if (s.includes("commons.wikimedia.org/w/api.php")) {
      const query = new URL(s).searchParams.get("gsrsearch")?.replace(/\s+filetype:bitmap$/, "") || "technology";
      const queryTitle = query.replace(/[^a-z0-9]+/gi, "_");
      const pages = {};
      for (let i = 0; i < 6; i++) {
        const id = 1000 + wmSeq++;
        pages[id] = {
          pageid: id,
          title: `File:${queryTitle}_photo_${id}.jpg`,
          imageinfo: [
            {
              url: `https://upload.wikimedia.org/wikipedia/commons/a/a1/${queryTitle}_photo_${id}.jpg`,
              thumburl: `https://upload.wikimedia.org/wikipedia/commons/thumb/a/a1/${queryTitle}_photo_${id}.jpg/1200px-${queryTitle}_photo_${id}.jpg`,
              width: 1600,
              height: 1000,
              thumbwidth: 1200,
              thumbheight: 750,
              mime: "image/jpeg",
              extmetadata: {
                LicenseShortName: { value: "CC BY-SA 4.0" },
                Artist: { value: `Photographer ${id}` },
              },
            },
          ],
        };
      }
      return new Response(JSON.stringify({ query: { pages } }), {
        status: 200,
        headers: { "content-type": "application/json" },
      });
    }
    if (s.includes("api.openverse.org/v1/images")) {
      const query = new URL(s).searchParams.get("q") || "technology";
      const results = [];
      for (let i = 0; i < 6; i++) {
        const id = `ov-uuid-${ovSeq++}`;
        results.push({
          id,
          title: `${query} photo ${id}`,
          url: `https://live.staticflickr.com/65535/${id}.jpg`,
          width: 1400,
          height: 900,
          license: "by",
          license_version: "2.0",
          creator: `Creator ${id}`,
          source: "flickr",
        });
      }
      return new Response(JSON.stringify({ results }), {
        status: 200,
        headers: { "content-type": "application/json" },
      });
    }
    // Default image HEAD/GET probe OK
    return new Response(null, {
      status: 200,
      headers: {
        "content-type": "image/jpeg",
        "content-length": "85000",
        etag: `"etag-${s.replace(/[^a-z0-9]/gi, "").slice(-16)}"`,
      },
    });
  };
}

test("(א) Two articles with the same og:image receive different unique images", async () => {
  const store = new Map();
  const registry = createImageRegistry(null, { inMemoryStore: store });
  const mockFetch = makeMockFetch();
  const usedIds = new Set();
  const usedKeys = new Set();

  const sharedOg = "https://publisher.example.com/images/openai-coding-benchmark.jpg";

  const first = await allocateArticleImages({
    articleId: "art_1",
    title: "OpenAI announces new coding benchmark",
    category: "ai",
    sourceName: "ExampleTech",
    sourceCandidates: [{ url: sharedOg, source: "og:image", alt: "OpenAI coding benchmark presentation", width: 1200, height: 675 }],
    registry,
    usedIdentitiesInRun: usedIds,
    usedKeysInRun: usedKeys,
    fetchFn: mockFetch,
  });

  const second = await allocateArticleImages({
    articleId: "art_2",
    title: "NVIDIA expands liquid cooled server chips",
    category: "hardware",
    sourceName: "ExampleTech",
    sourceCandidates: [{ url: sharedOg, source: "og:image", alt: "OpenAI coding benchmark presentation", width: 1200, height: 675 }],
    registry,
    usedIdentitiesInRun: usedIds,
    usedKeysInRun: usedKeys,
    fetchFn: mockFetch,
  });

  assert.equal(first.imageUrl, sharedOg);
  assert.ok(first.imageRelevanceScore >= 70);
  assert.equal(first.imageOrigin, "source");
  assert.ok(second.imageUrl && second.imageUrl !== first.imageUrl);
  assert.notEqual(second.imageIdentity, first.imageIdentity);
  assert.equal(second.imageOrigin, "fallback");
  assert.ok(second.imageRelevanceScore >= 50);
  assert.ok(second.imageLicense.includes("CC") || second.imageCredit.includes("Wikimedia") || second.imageCredit.includes("flickr"));
  assert.ok(first.fallbackImageUrl && first.fallbackImageUrl !== first.imageUrl);
  assert.ok(second.fallbackImageUrl && second.fallbackImageUrl !== second.imageUrl);
  assert.notEqual(first.fallbackImageIdentity, second.fallbackImageIdentity);
});

test("(ב) Article without source image gets a unique registered CC fallback (non-empty, not Picsum, not local)", async () => {
  const store = new Map();
  const registry = createImageRegistry(null, { inMemoryStore: store });
  const mockFetch = makeMockFetch();

  const alloc = await allocateArticleImages({
    articleId: "art_no_img",
    title: "Google DeepMind robotics update",
    summary: "New warehouse manipulation policy",
    category: "models",
    sourceName: "Blog",
    sourceCandidates: [],
    registry,
    usedIdentitiesInRun: new Set(),
    usedKeysInRun: new Set(),
    fetchFn: mockFetch,
  });

  assert.ok(alloc.imageUrl.startsWith("https://"));
  assert.ok(!alloc.imageUrl.includes("picsum.photos"));
  assert.ok(!isLegacyGenericImage(alloc.imageUrl));
  assert.equal(alloc.imageOrigin, "fallback");
  assert.ok(alloc.imageIdentity.length === 32);
  assert.ok(alloc.imageCredit.length > 0);
  assert.ok(alloc.imageLicense.length > 0);
  assert.ok(alloc.fallbackImageUrl.startsWith("https://"));
  assert.notEqual(alloc.fallbackImageIdentity, alloc.imageIdentity);
  assert.equal(await registry.isReserved(alloc.imageIdentity), true);
  assert.equal(await registry.isReserved(alloc.fallbackImageIdentity), true);
});

test("(ג) Second run with persistent registry never reuses previous identities including legacy fallbacks", async () => {
  const persistentStore = new Map();
  const legacyUnsplash = "https://images.unsplash.com/photo-1677442136019-21780ecad995?auto=format&fit=crop&w=1200&q=80";
  const repeatedProviderUrl = "https://upload.wikimedia.org/wikipedia/commons/thumb/a/a1/Server_Cluster_Fixed_Photo.jpg/1200px-Server_Cluster_Fixed_Photo.jpg";

  const fixedFetch = async (url) => {
    const s = String(url);
    if (s.includes("commons.wikimedia.org")) {
      return new Response(
        JSON.stringify({
          query: {
            pages: {
              501: {
                pageid: 501,
                title: "File:Server_Cluster_Fixed_Photo.jpg",
                imageinfo: [{
                  thumburl: repeatedProviderUrl,
                  width: 1200,
                  height: 800,
                  mime: "image/jpeg",
                  extmetadata: { LicenseShortName: { value: "CC BY 4.0" }, Artist: { value: "Alice" } },
                }],
              },
              502: {
                pageid: 502,
                title: "File:Server_Cluster_Second_Photo.jpg",
                imageinfo: [{
                  thumburl: "https://upload.wikimedia.org/wikipedia/commons/thumb/b/b2/Server_Cluster_Second_Photo.jpg/1200px-Server_Cluster_Second_Photo.jpg",
                  width: 1200,
                  height: 800,
                  mime: "image/jpeg",
                  extmetadata: { LicenseShortName: { value: "CC BY 4.0" }, Artist: { value: "Bob" } },
                }],
              },
            },
          },
        }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    if (s.includes("api.openverse.org")) {
      return new Response(JSON.stringify({ results: [] }), { status: 200 });
    }
    // Image probe of the exact fallback variant
    return new Response(null, {
      status: 200,
      headers: { "content-type": "image/jpeg", "content-length": "85000" },
    });
  };

  // Run 1: seed legacy fallback + reserve wm:501
  const regRun1 = createImageRegistry(null, { inMemoryStore: persistentStore });
  await regRun1.seedFromArticles([{ id: "old_1", imageUrl: legacyUnsplash }]);
  assert.equal(await regRun1.isReserved(imageIdentityForUrl(legacyUnsplash)), true);

  const firstPick = await fetchLicensedFallbackImage({
    title: "server cluster",
    category: "ai",
    articleId: "run1_art",
    registry: regRun1,
    fetchFn: fixedFetch,
  });
  assert.ok(firstPick.url.includes("Server_Cluster_Fixed_Photo.jpg"));

  // Run 2: brand new registry instance sharing persistentStore + empty run sets
  const regRun2 = createImageRegistry(null, { inMemoryStore: persistentStore });
  const secondPick = await fetchLicensedFallbackImage({
    title: "server cluster",
    category: "ai",
    articleId: "run2_art",
    registry: regRun2,
    fetchFn: fixedFetch,
  });
  assert.ok(secondPick.url.includes("Server_Cluster_Second_Photo.jpg"));
  assert.notEqual(secondPick.identity, firstPick.identity);
});

test("(ד) Normalization collapses query/size/proxy/redirect/WP-suffix/Cloudinary transforms without merging distinct images", () => {
  const base = "https://cdn.example.com/uploads/2026/05/chip-launch.jpg";
  const withTracking = "https://www.cdn.example.com/uploads/2026/05/chip-launch.jpg?w=1200&q=80&auto=format&utm_source=rss&fbclid=xyz";
  const withWpSize = "https://cdn.example.com/uploads/2026/05/chip-launch-300x200.jpg";
  const withThumb = "https://cdn.example.com/uploads/2026/05/chip-launch_thumb.jpg";
  const withScaled = "https://cdn.example.com/uploads/2026/05/chip-launch-scaled.jpg";
  const photonProxy = "https://i0.wp.com/cdn.example.com/uploads/2026/05/chip-launch.jpg?resize=800%2C450&ssl=1";
  const nextProxy = "https://news.example.org/_next/image?url=https%3A%2F%2Fcdn.example.com%2Fuploads%2F2026%2F05%2Fchip-launch.jpg&w=640&q=75";
  const distinct = "https://cdn.example.com/uploads/2026/05/chip-launch-2.jpg";

  const kBase = normalizeImageUrlKey(base);
  assert.equal(normalizeImageUrlKey(withTracking), kBase);
  assert.equal(normalizeImageUrlKey(withWpSize), kBase);
  assert.equal(normalizeImageUrlKey(withThumb), kBase);
  assert.equal(normalizeImageUrlKey(withScaled), kBase);
  assert.equal(normalizeImageUrlKey(photonProxy), kBase);
  assert.equal(normalizeImageUrlKey(nextProxy), kBase);
  assert.equal(imageIdentityForUrl(withWpSize), imageIdentityForUrl(nextProxy));
  assert.notEqual(normalizeImageUrlKey(distinct), kBase);
  assert.equal(
    normalizeImageUrlKey("https://media.wired.com/photos/abc/16:9/w_1200,q_80/hero.jpg"),
    normalizeImageUrlKey("https://media.wired.com/photos/abc/4:3/w_640,c_limit/hero.jpg")
  );
  assert.equal(unwrapProxyOrRedirectUrl(nextProxy), base);

  // HTML extraction picks largest srcset variant and ignores logos/icons
  const html = `
    <html><head>
      <meta property="og:image" content="/assets/site-logo.png" />
      <meta name="twitter:image" content="https://cdn.example.com/2026/real-hero.jpg?w=1200" />
    </head><body>
      <article>
        <img src="https://cdn.example.com/2026/body-small.jpg"
             srcset="https://cdn.example.com/2026/body-400.jpg 400w, https://cdn.example.com/2026/body-1600.jpg 1600w"
             alt="Server room hardware" />
      </article>
    </body></html>
  `;
  const ranked = extractRankedImageCandidatesFromHtml(html, "https://site.example.com/post/1");
  assert.ok(ranked.every((c) => !c.url.includes("site-logo")));
  assert.ok(ranked.some((c) => c.url.includes("real-hero.jpg")));
  assert.ok(ranked.some((c) => c.url.includes("body-1600.jpg")));
  assert.ok(!ranked.some((c) => c.url.includes("body-400.jpg")));

  const rssCands = extractRssImageCandidates({
    link: "https://site.example.com/rss-post",
    mediaContent: [
      { $: { url: "https://cdn.example.com/small.jpg", width: "100", height: "60" } },
      { $: { url: "https://cdn.example.com/large.jpg", width: "1200", height: "675" } },
    ],
  });
  assert.equal(rssCands.length, 1);
  assert.ok(rssCands[0].url.includes("large.jpg"));
});

test("(ה) Filters logo, icon, avatar, favicon, small dimensions, tracking pixels, sprites, SVG, GIF, and Picsum", () => {
  const blockedSamples = [
    "https://example.com/images/company-logo.png",
    "https://example.com/assets/favicon.png",
    "https://example.com/users/avatar.jpg",
    "https://example.com/ui/sprite.png",
    "https://example.com/ads/tracking-pixel.png",
    "https://example.com/img/spacer.png",
    "https://example.com/photo/1x1.png",
    "https://example.com/photo-16x16.png",
    "https://example.com/photo.jpg?w=50&h=50",
    "https://example.com/vector.svg",
    "https://example.com/anim.gif",
    "https://example.com/default-og.jpg",
    "https://picsum.photos/seed/abc/1200/800",
    "https://images.unsplash.com/photo-1677442136019-21780ecad995?w=1200",
  ];
  for (const url of blockedSamples) {
    assert.equal(isBlockedImageCandidate(url), true, `Expected blocked: ${url}`);
  }
  assert.equal(isBlockedImageCandidate("https://cdn.example.com/news/robot-demo.jpg", { width: 1200, height: 675 }), false);
  assert.equal(isBlockedImageCandidate("https://cdn.example.com/news/robot-demo.jpg", { width: 120, height: 80 }), true);
  assert.equal(isBlockedImageCandidate("https://cdn.example.com/news/robot-demo.jpg", { alt: "Author headshot" }), true);
});

test("(ו) Remediation over 300 articles replaces duplicates & legacy fallbacks, preserves stories/text, and leaves zero empty images", async () => {
  const store = new Map();
  const registry = createImageRegistry(null, { inMemoryStore: store });
  const mockFetch = makeMockFetch();
  const legacyUrl = "https://images.unsplash.com/photo-1677442136019-21780ecad995?auto=format&fit=crop&w=1200&q=80";

  const articles = [];
  for (let i = 0; i < 300; i++) {
    const isLegacy = i % 25 === 0;
    const isDup = i === 10 || i === 11;
    articles.push({
      id: `art_${i}`,
      data: {
        title: `כותרת כתבה ${i}`,
        summary: `תקציר ${i}`,
        bodyMarkdown: `גוף מלא ${i}`,
        category: i % 2 === 0 ? "ai" : "hardware",
        sourceName: "Source",
        sourceUrl: `https://source.example.com/story-${i}`,
        imageUrl: isLegacy
          ? legacyUrl
          : isDup
            ? "https://cdn.example.com/unique/photo-5.jpg"
            : `https://cdn.example.com/unique/photo-${i}.jpg`,
      },
    });
  }

  const applied = new Map();
  const { stats } = await remediateExistingArticlesImages({
    articles,
    registry,
    maxReplacements: 30,
    maxProbes: 0,
    fetchFn: mockFetch,
    applyPatchFn: async (item, patch) => {
      // Confirm remediation NEVER touches title, summary, or bodyMarkdown
      assert.equal("title" in patch, false);
      assert.equal("summary" in patch, false);
      assert.equal("bodyMarkdown" in patch, false);
      applied.set(item.id, patch);
      Object.assign(item.data, patch);
    },
  });

  assert.equal(stats.imageAuditChecked, 300);
  assert.ok(stats.imageAuditDuplicates >= 2);
  assert.ok(stats.imageAuditReplacedFallback + stats.imageAuditReplacedSource + stats.imageAuditReplacedIllustration >= 14);

  // Verify ALL replaced articles have unique, non-legacy, non-empty https images + distinct fallbackImageUrl
  const replacedIds = new Set();
  for (const [id, patch] of applied.entries()) {
    if (patch.imageIdentity && (patch.imageUrl || patch.imageKind === "illustration")) {
      assert.ok(patch.imageUrl.startsWith("https://") || patch.imageKind === "illustration", `${id} missing image slot`);
      assert.equal(isLegacyGenericImage(patch.imageUrl), false, `${id} still legacy`);
      assert.ok(!replacedIds.has(patch.imageIdentity), `${id} reused identity`);
      replacedIds.add(patch.imageIdentity);
      assert.ok(patch.fallbackImageUrl.startsWith("https://") || patch.fallbackImageKind === "illustration");
      assert.notEqual(patch.fallbackImageIdentity, patch.imageIdentity);
    }
  }
});


test("(ו) deriveThumbnailUrl snaps Wikimedia to standard widths and never breaks signed URLs", () => {
  const thumb = deriveThumbnailUrl(
    "https://thumb.wikimedia.org/wikipedia/commons/thumb/3/35/Deepseek_login_error.png/1280px-Deepseek_login_error.png?utm_source=commons",
    720,
    405,
  );
  assert.ok(thumb.includes("/960px-Deepseek_login_error.png"), thumb);
  assert.ok(!thumb.includes("utm_"), thumb);

  const signed = "https://cdn.example.com/img.jpg?w=2000&signature=abc&expires=999";
  assert.equal(deriveThumbnailUrl(signed, 720, 405), signed);

  assert.ok(
    deriveThumbnailUrl("https://images.unsplash.com/photo-1?auto=format&w=2400&q=90", 720, 405).includes("w=720"),
  );
  assert.equal(
    deriveThumbnailUrl("https://publisher.example.com/images/hero.jpg", 720, 405),
    "https://publisher.example.com/images/hero.jpg",
  );
});

test("(ז) probe rejects AVIF/HEIC and huge files that Android 11 cannot show", async () => {
  const mk = (ct, len) => async () =>
    new Response(null, { status: 200, headers: { "content-type": ct, "content-length": String(len) } });
  assert.equal((await probeImageMetadata("https://x.example.com/a.avif", { fetchFn: mk("image/avif", 50000) })).ok, false);
  assert.equal((await probeImageMetadata("https://x.example.com/a.heic", { fetchFn: mk("image/heic", 50000) })).ok, false);
  assert.equal((await probeImageMetadata("https://x.example.com/a.jpg", { fetchFn: mk("image/jpeg", 9000000) })).ok, false);
  assert.equal((await probeImageMetadata("https://x.example.com/a.jpg", { fetchFn: mk("image/jpeg", 85000) })).ok, true);
});

test("(ח) allocation always returns primary+fallback thumbnails with distinct identities", async () => {
  const registry = createImageRegistry(null, { inMemoryStore: new Map() });
  const alloc = await allocateArticleImages({
    articleId: "art_thumb",
    title: "New AI accelerator announced",
    category: "hardware",
    sourceName: "ExampleTech",
    sourceCandidates: [{ url: "https://publisher.example.com/images/ai-accelerator-announced-2400.jpg", source: "og:image", alt: "New AI accelerator chip", width: 1600, height: 900 }],
    registry,
    usedIdentitiesInRun: new Set(),
    usedKeysInRun: new Set(),
    fetchFn: makeMockFetch(),
  });
  assert.ok(alloc.imageUrl.startsWith("https://"));
  assert.ok(alloc.imageThumbnailUrl.startsWith("https://"));
  assert.ok(alloc.fallbackImageUrl.startsWith("https://") || alloc.fallbackImageKind === "illustration");
  assert.ok(alloc.fallbackImageThumbnailUrl.startsWith("https://") || alloc.fallbackImageKind === "illustration");
  assert.notEqual(alloc.fallbackImageUrl, alloc.imageUrl);
  assert.notEqual(alloc.fallbackImageIdentity, alloc.imageIdentity);
});

test("(ט) registry quota failure degrades allocation instead of throwing (run #241 regression)", async () => {
  const quotaDb = {
    collection: () => ({
      doc: () => ({
        collection: () => ({
          doc: () => ({
            get: async () => ({ exists: false, data: () => ({}) }),
            create: async () => {
              const err = new Error("RESOURCE_EXHAUSTED: Quota exceeded.");
              err.code = 8;
              throw err;
            },
          }),
        }),
      }),
    }),
  };
  const registry = createImageRegistry(quotaDb);
  assert.equal(await registry.reserve("a".repeat(32), { url: "https://x.example.com/a.jpg" }), false);
  const alloc = await allocateArticleImages({
    articleId: "art_quota",
    title: "Quota failure article",
    category: "ai",
    sourceName: "ExampleTech",
    sourceCandidates: [{ url: "https://publisher.example.com/images/hero.jpg" }],
    registry,
    usedIdentitiesInRun: new Set(),
    usedKeysInRun: new Set(),
    fetchFn: makeMockFetch(),
  });
  // No throw: caller skips this article via the image gate and the cycle completes.
  assert.equal(alloc.imageUrl, "");
  assert.equal(alloc.fallbackImageUrl, "");
});


test("(י) relevance: exact-article OpenAI image wins; car/logo/avatar/generic provider photo are rejected", async () => {
  const context = {
    title: "OpenAI launches a new coding model",
    translatedTitle: "OpenAI משיקה מודל קוד חדש",
    summary: "The model improves software engineering benchmarks.",
    category: "models",
    sourceName: "ExampleTech",
    sourceUrl: "https://example.com/openai-coding-model",
  };
  const relevant = scoreImageRelevance({
    url: "https://cdn.example.com/openai-coding-model.jpg",
    source: "og:image",
    alt: "OpenAI coding model presentation",
    width: 1200,
    height: 675,
  }, context);
  assert.equal(relevant.accepted, true);
  assert.ok(relevant.score >= 70);
  assert.deepEqual(relevant.matchedEntities, ["openai"]);

  const car = scoreImageRelevance({
    url: "https://cdn.example.com/red-sports-car.jpg",
    source: "og:image",
    alt: "A red sports car on a road",
    width: 1200,
    height: 675,
  }, context);
  assert.equal(car.accepted, false);
  assert.ok(car.mismatchTerms.length > 0);

  for (const bad of [
    { url: "https://cdn.example.com/openai-logo.png", source: "og:image", alt: "OpenAI logo" },
    { url: "https://cdn.example.com/author-avatar.jpg", source: "article_img", alt: "Author avatar" },
    { url: "https://cdn.example.com/default-hero.jpg", source: "og:image", alt: "", width: 1200, height: 675 },
  ]) {
    assert.equal(scoreImageRelevance(bad, context).accepted, false, bad.url);
  }

  const ranked = rankImageCandidatesForArticle([
    { url: "https://cdn.example.com/city-skyline.jpg", source: "body_img", alt: "City skyline at sunset", width: 1600, height: 900, position: 0 },
    { url: "https://cdn.example.com/stage.jpg", source: "figure_img", alt: "Stage", caption: "OpenAI presents the coding model", width: 1200, height: 675, position: 0 },
  ], context);
  assert.equal(ranked[0].url, "https://cdn.example.com/stage.jpg");
  assert.equal(ranked[0].relevanceAccepted, true);
  assert.equal(ranked[1].relevanceAccepted, false);

  const genericProviderFetch = async (url) => {
    const s = String(url);
    if (s.includes("commons.wikimedia.org")) {
      return new Response(JSON.stringify({ query: { pages: { 900: {
        pageid: 900,
        title: "File:Red_sports_car.jpg",
        imageinfo: [{ thumburl: "https://upload.wikimedia.org/wikipedia/commons/thumb/a/a1/Red_sports_car.jpg/1200px-Red_sports_car.jpg", width: 1200, height: 675, mime: "image/jpeg", extmetadata: { LicenseShortName: { value: "CC BY 4.0" }, Artist: { value: "Alice" } } }],
      } } } }), { status: 200, headers: { "content-type": "application/json" } });
    }
    if (s.includes("api.openverse.org")) return new Response(JSON.stringify({ results: [] }), { status: 200 });
    return new Response(null, { status: 200, headers: { "content-type": "image/jpeg", "content-length": "85000" } });
  };
  const alloc = await allocateArticleImages({
    articleId: "openai_no_safe_photo",
    ...context,
    sourceCandidates: [{ url: "https://cdn.example.com/red-sports-car.jpg", source: "og:image", alt: "A red sports car", width: 1200, height: 675 }],
    registry: createImageRegistry(null, { inMemoryStore: new Map() }),
    usedIdentitiesInRun: new Set(),
    usedKeysInRun: new Set(),
    fetchFn: genericProviderFetch,
  });
  assert.equal(alloc.imageKind, "illustration");
  assert.equal(alloc.imageUrl, "");
  assert.equal(alloc.imageCredit, "איור AI Pulse");
  assert.equal(alloc.imageNeedsRepair, true);
  assert.notEqual(alloc.fallbackImageIdentity, alloc.imageIdentity);
});

test("(יא) existing-image audit marks legacy generic fallback and only proposes a safer relevant replacement", () => {
  const article = {
    id: "old_openai",
    data: {
      title: "OpenAI משיקה מודל חדש",
      sourceTitle: "OpenAI launches a new model",
      summary: "מודל חדש למפתחים",
      category: "models",
      sourceName: "ExampleTech",
      sourceUrl: "https://example.com/openai-model",
      imageUrl: "https://upload.wikimedia.org/wikipedia/commons/thumb/a/a1/Technology_Server_1.jpg/1200px-Technology_Server_1.jpg",
      imageOrigin: "fallback",
    },
  };
  const assessment = assessExistingArticleImage(article.data);
  assert.equal(assessment.suspect, true);
  assert.equal(assessment.reason, "legacy_generic_fallback_unverified");

  const [plan] = planExistingImageRepairs([article], {
    old_openai: [{
      url: "https://cdn.example.com/openai-model-launch.jpg",
      source: "og:image",
      alt: "OpenAI model launch",
      width: 1200,
      height: 675,
    }],
  });
  assert.equal(plan.action, "replace_after_admin_approval");
  assert.equal(plan.requiresAdminApproval, true);
  assert.ok(plan.proposedRelevanceScore > plan.relevanceScore);

  const [noSafePlan] = planExistingImageRepairs([article], {
    old_openai: [{
      url: "https://cdn.example.com/red-sports-car.jpg",
      source: "og:image",
      alt: "Red sports car",
      width: 1200,
      height: 675,
    }],
  });
  assert.equal(noSafePlan.action, "keep_and_mark_needs_repair_no_safe_replacement");
  assert.equal(noSafePlan.proposedImageUrl, "");
});

test("(יב) allocation tier order: official photo beats licensed/generated; generated only after quality gate", async () => {
  const context = {
    title: "OpenAI launches a new coding model",
    translatedTitle: "OpenAI משיקה מודל קוד חדש",
    summary: "The model improves software engineering benchmarks.",
    category: "models",
    sourceName: "OpenAI",
    sourceUrl: "https://openai.com/news/coding-model",
  };
  const probeOk = async (url) => ({ ok: true, finalUrl: url });
  const noLicensed = async () => null;
  const goodSignals = {
    hasText: false, hasLogo: false, identifiableFace: false,
    deformedHands: false, mergedObjects: false, plasticLook: false,
    aiGlow: false, excessiveSymmetry: false, naturalLight: true,
    editorialComposition: true, looksAiScore: 0.1,
    width: 1280, height: 720, mime: "image/jpeg",
  };

  // Official candidate wins when there is no source-article photo.
  const officialAlloc = await allocateArticleImages({
    articleId: "official_tier",
    ...context,
    sourceCandidates: [],
    officialCandidates: [{
      url: "https://cdn.openai.com/coding-model-official.jpg",
      source: "og:image", alt: "OpenAI coding model presentation",
      width: 1200, height: 675,
    }],
    generatedCandidates: [{ url: "https://example.com/gen.jpg", attempt: 1, qualitySignals: goodSignals }],
    registry: createImageRegistry(null, { inMemoryStore: new Map() }),
    usedIdentitiesInRun: new Set(), usedKeysInRun: new Set(),
    probeFn: probeOk, fetchFallbackFn: noLicensed,
  });
  assert.equal(officialAlloc.imageOrigin, "official");
  assert.equal(officialAlloc.imageKind, "photo");
  assert.match(officialAlloc.imageCredit, /תמונה רשמית/);

  // Generated candidate that looks AI (text/plastic) is rejected and the
  // labelled placeholder illustration is used instead — never published.
  const rejectedAlloc = await allocateArticleImages({
    articleId: "generated_rejected",
    ...context,
    sourceCandidates: [], officialCandidates: [],
    generatedCandidates: [{
      url: "https://example.com/gen-bad.jpg", attempt: 2,
      qualitySignals: { ...goodSignals, hasText: true, plasticLook: true, looksAiScore: 0.9 },
    }],
    registry: createImageRegistry(null, { inMemoryStore: new Map() }),
    usedIdentitiesInRun: new Set(), usedKeysInRun: new Set(),
    probeFn: probeOk, fetchFallbackFn: noLicensed,
  });
  assert.equal(rejectedAlloc.imageKind, "illustration");
  assert.equal(rejectedAlloc.imageUrl, "");
  assert.equal(rejectedAlloc.imageLabel, "איור AI Pulse");
  assert.equal(rejectedAlloc.imageCredit, "איור AI Pulse");
  assert.match(rejectedAlloc.imageAlt, /איור AI Pulse/);
  assert.equal(rejectedAlloc.imageNeedsRepair, true);
  assert.equal(rejectedAlloc.generatedRejections.length, 1);

  // Quality-accepted generated illustration: labelled, needs repair,
  // never presented as a photo.
  const acceptedAlloc = await allocateArticleImages({
    articleId: "generated_accepted",
    ...context,
    sourceCandidates: [], officialCandidates: [],
    generatedCandidates: [{
      url: "https://example.com/gen-good.jpg", attempt: 1,
      qualitySignals: goodSignals, model: "test-model",
    }],
    registry: createImageRegistry(null, { inMemoryStore: new Map() }),
    usedIdentitiesInRun: new Set(), usedKeysInRun: new Set(),
    probeFn: probeOk, fetchFallbackFn: noLicensed,
  });
  assert.equal(acceptedAlloc.imageKind, "generated_illustration");
  assert.equal(acceptedAlloc.imageOrigin, "generated_illustration");
  assert.equal(acceptedAlloc.imageLabel, "איור AI Pulse");
  assert.equal(acceptedAlloc.imageCredit, "איור AI Pulse");
  assert.match(acceptedAlloc.imageAlt, /איור AI Pulse/);
  assert.equal(acceptedAlloc.imageIsGenerated, true);
  assert.equal(acceptedAlloc.imageNeedsRepair, true);
  assert.equal(acceptedAlloc.imageQualityGate.accepted, true);
});

test("(יב) provider homonym/archival/foreign-text photos are rejected; corroborated provider photo accepted", () => {
  const grokCtx = { title: "xAI Grok 5 launch expected in late 2026", translatedTitle: "Grok 5 של xAI יושק בסוף 2026" };
  const xaiStreet = scoreImageRelevance({
    url: "https://upload.wikimedia.org/wikipedia/commons/thumb/0/05/Xai-Xai_street_scene.jpg/1280px-Xai-Xai_street_scene.jpg",
    alt: "Xai Xai street scene", source: "wikimedia", width: 1280, height: 720,
  }, grokCtx);
  assert.equal(xaiStreet.accepted, false);

  const claudeCtx = { title: "Claude Code helps write a Minecraft mod without Java", translatedTitle: "Claude Code עוזר לכתוב מוד" };
  const stClaude = scoreImageRelevance({
    url: "https://upload.wikimedia.org/wikipedia/commons/thumb/5/59/MICF_-_Travail_sur_le_Code_Noir_par_les_Etudiants_de_St_Claude%2C_Guadeloupe_.png/1280px-MICF.png",
    alt: "MICF Travail sur le Code Noir par les Etudiants de St Claude, Guadeloupe",
    source: "wikimedia", width: 1280, height: 720,
  }, claudeCtx);
  assert.equal(stClaude.accepted, false);

  const book = scoreImageRelevance({
    url: "https://thumb.wikimedia.org/wikipedia/commons/thumb/6/62/The_Indians_secrets_of_health_%281917%29.jpg/1280px-book.jpg",
    alt: "The Indians' secrets of health (1917)", source: "wikimedia", width: 1280, height: 720,
  }, { title: "California bans AI emotion reading at work", translatedTitle: "קליפורניה תאסור AI לקריאת רגשות" });
  assert.equal(book.accepted, false);

  const leaderboard = scoreImageRelevance({
    url: "https://thumb.wikimedia.org/wikipedia/commons/thumb/e/e2/2010_Womens_British_Open_leaderboard.jpg/1280px-x.jpg",
    alt: "2010 Women's British Open leaderboard", source: "wikimedia", width: 1280, height: 720,
  }, { title: "Vals AI publishes Terminal-Bench-Science benchmark methods", translatedTitle: "מדד Terminal-Bench-Science" });
  assert.equal(leaderboard.accepted, false);

  const arabicOg = scoreImageRelevance({
    url: "https://example.com/images/story.jpg",
    alt: "الذكاء الاصطناعي يغير العالم", source: "og:image", width: 1200, height: 675,
  }, { title: "OpenAI releases a new model", translatedTitle: "OpenAI משחררת מודל חדש" });
  assert.equal(arabicOg.accepted, false);
  assert.equal(arabicOg.foreignScriptText, true);

  const chineseOg = scoreImageRelevance({
    url: "https://example.com/images/story2.jpg",
    alt: "人工智能最新进展", source: "og:image", width: 1200, height: 675,
  }, { title: "OpenAI releases a new model", translatedTitle: "OpenAI משחררת מודל חדש" });
  assert.equal(chineseOg.accepted, false);

  const legit = scoreImageRelevance({
    url: "https://upload.wikimedia.org/wikipedia/commons/thumb/a/a1/NVIDIA_liquid_cooled_server.jpg/1280px-NVIDIA_liquid_cooled_server.jpg",
    alt: "NVIDIA liquid cooled server rack", source: "wikimedia", width: 1280, height: 720,
  }, { title: "NVIDIA expands liquid cooled server chips", translatedTitle: "אנבידיה מרחיבה שבבי שרתים" });
  assert.equal(legit.accepted, true);

  const musk = scoreImageRelevance({
    url: "https://live.staticflickr.com/4172/33486317334_185fc13b3c_b.jpg",
    alt: "Elon Musk at TED 2017", source: "openverse", width: 1024, height: 576,
  }, { title: "Elon Musk closely linked to Anthropic, report says", translatedTitle: "אילון מאסק קשור לאנתרופיק" });
  assert.equal(musk.accepted, true);
});

test("(יג) existing-image audit re-gates a stored high-score homonym fallback", () => {
  const assessed = assessExistingArticleImage({
    title: "Grok 5 של xAI יושק בסוף 2026",
    sourceTitle: "xAI Grok 5 launch expected in late 2026",
    imageUrl: "https://upload.wikimedia.org/wikipedia/commons/thumb/0/05/Xai-Xai_street_scene.jpg/1280px-Xai-Xai_street_scene.jpg",
    imageAlt: "Xai Xai street scene",
    imageOrigin: "fallback",
    imageRelevanceScore: 74,
    imageNeedsRepair: false,
  });
  assert.equal(assessed.suspect, true);
  assert.equal(assessed.needsRepair, true);
});
