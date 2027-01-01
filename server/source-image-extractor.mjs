const FOREIGN_SCRIPT_RE =
  /[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF\u4E00-\u9FFF\u3400-\u4DBF\u3040-\u30FF\uAC00-\uD7AF\u0400-\u04FF\u0E00-\u0E7F]/;
const BLOCKED_RE =
  /(?:^|[\/._-])(?:logo|favicon|icon|avatar|headshot|author[-_]?photo|profile|sprite|spacer|pixel|tracking|advert|banner[-_]?ad|sponsor|badge|emoji|placeholder|no[-_]?image|default[-_]?image|default[-_]?og|og[-_]?default|share[-_]?default|site[-_]?logo|wordmark|masthead|newsletter|subscribe|promo|related[-_]?story|generic[-_]?hero|homepage[-_]?hero)(?:$|[\/._-])/i;
const ARCHIVAL_RE =
  /\b(?:book|archive|manuscript|poster|infographic|leaderboard|newspaper|magazine|street scene|screenshot|login error|error message|transit errors)\b|\(\s*(?:1[5-9]\d\d|20[0-2]\d)\s*\)/i;
const BAD_EXT_RE = /\.(?:svg|ico|bmp|tiff?|gif|avif|heic|heif|jxl)(?:$|[?#])/i;

export function decodeEntities(value = "") {
  return String(value)
    .replace(/&amp;/gi, "&").replace(/&quot;/gi, '"')
    .replace(/&#39;|&apos;/gi, "'").replace(/&lt;/gi, "<").replace(/&gt;/gi, ">")
    .replace(/&#(\d+);/g, (_, n) => String.fromCodePoint(Number(n) || 32))
    .replace(/&#x([0-9a-f]+);/gi, (_, n) => String.fromCodePoint(parseInt(n, 16) || 32));
}

function attr(tag, name) {
  const re = new RegExp(`\\b${name}\\s*=\\s*(?:"([^"]*)"|'([^']*)'|([^\\s"'>]+))`, "i");
  const m = String(tag).match(re);
  return m ? decodeEntities(m[1] ?? m[2] ?? m[3] ?? "").trim() : "";
}

export function resolveHttps(raw, baseUrl = "") {
  const clean = decodeEntities(raw).trim();
  if (!clean || /^(?:data:|javascript:|blob:|mailto:|tel:|about:)/i.test(clean)) return "";
  try {
    const url = clean.startsWith("//") ? new URL(`https:${clean}`) : new URL(clean, baseUrl || undefined);
    if (url.protocol === "http:") url.protocol = "https:";
    return url.protocol === "https:" && url.hostname.includes(".") ? url.toString() : "";
  } catch { return ""; }
}

/** Srcset tokenizer that tolerates commas inside CDN transform URLs. */
export function parseSrcset(srcset = "", baseUrl = "") {
  const out = [];
  const text = decodeEntities(srcset);
  let i = 0;
  while (i < text.length) {
    while (i < text.length && /[\s,]/.test(text[i])) i++;
    if (i >= text.length) break;
    const start = i;
    while (i < text.length && !/\s/.test(text[i])) i++;
    let url = text.slice(start, i);
    // A trailing comma is a separator only when no descriptor follows.
    const hadTrailingComma = url.endsWith(",");
    if (hadTrailingComma) url = url.slice(0, -1);
    let descriptor = "";
    if (!hadTrailingComma) {
      while (i < text.length && /\s/.test(text[i])) i++;
      const dStart = i;
      while (i < text.length && text[i] !== ",") i++;
      descriptor = text.slice(dStart, i).trim();
      if (text[i] === ",") i++;
    }
    const resolved = resolveHttps(url, baseUrl);
    if (!resolved) continue;
    const width = Number(descriptor.match(/^(\d+)w$/i)?.[1] || 0);
    const density = Number(descriptor.match(/^(\d+(?:\.\d+)?)x$/i)?.[1] || 0);
    out.push({ url: resolved, width, score: width || Math.round(density * 700) || 500 });
  }
  return out.sort((a, b) => b.score - a.score);
}

function bestSrcset(srcset, baseUrl) {
  return parseSrcset(srcset, baseUrl)[0] || { url: "", width: 0 };
}

function imageFromTag(tag, baseUrl) {
  const set = bestSrcset(
    attr(tag, "srcset") || attr(tag, "data-srcset") || attr(tag, "data-lazy-srcset") ||
    attr(tag, "imagesrcset") || attr(tag, "data-imagesrcset"), baseUrl);
  const direct = [
    "data-src", "data-lazy-src", "data-original", "data-hi-res-src", "data-full-src",
    "data-image", "data-img", "data-url", "data-bg", "data-background", "src", "href", "content",
  ].map((name) => attr(tag, name)).find(Boolean) || "";
  return {
    url: set.url || resolveHttps(direct, baseUrl),
    width: set.width || Number(attr(tag, "width") || 0),
    height: Number(attr(tag, "height") || 0),
    alt: attr(tag, "alt") || attr(tag, "aria-label") || attr(tag, "title"),
    caption: attr(tag, "data-caption") || attr(tag, "data-credit") || "",
    className: attr(tag, "class"),
  };
}

function collectSchemaImages(node, out, baseUrl, articleContext = false, depth = 0) {
  if (!node || depth > 8 || out.length >= 24) return;
  if (typeof node === "string") {
    if (articleContext) out.push({ url: resolveHttps(node, baseUrl), source: "json_ld", baseScore: 88 });
    return;
  }
  if (Array.isArray(node)) {
    for (const item of node) collectSchemaImages(item, out, baseUrl, articleContext, depth + 1);
    return;
  }
  if (typeof node !== "object") return;
  const type = String(node["@type"] || "").toLowerCase();
  const isArticle = /(newsarticle|article|blogposting|report|liveblogposting)/.test(type);
  const isEntity = /(organization|person|website|webpage|publisher|author|brand|localbusiness)/.test(type);
  if (isEntity && !isArticle && !articleContext) {
    // Still allow an article nested under mainEntity/@graph.
    for (const key of ["@graph", "mainEntity", "mainEntityOfPage"]) {
      if (node[key]) collectSchemaImages(node[key], out, baseUrl, false, depth + 1);
    }
    return;
  }
  const inArticle = articleContext || isArticle;
  if (inArticle && (type.includes("imageobject") || node.contentUrl)) {
    const url = resolveHttps(node.contentUrl || node.url || "", baseUrl);
    if (url) out.push({
      url, source: "json_ld", baseScore: 88,
      width: Number(node.width?.value ?? node.width ?? 0),
      height: Number(node.height?.value ?? node.height ?? 0),
      alt: String(node.caption || node.name || node.description || ""),
      caption: String(node.caption || ""),
      credit: String(node.creditText || node.creator?.name || ""),
    });
  }
  for (const key of ["image", "thumbnailUrl", "associatedMedia", "primaryImageOfPage", "@graph", "mainEntity"]) {
    if (node[key] !== undefined) collectSchemaImages(node[key], out, baseUrl, inArticle, depth + 1);
  }
}

/**
 * Additional exact-article extraction for formats the current extractor misses:
 * structured og:image groups, preload, picture/source, amp-img, noscript,
 * microdata, video posters, lazy data attributes and inline hero backgrounds.
 * It only returns candidates; relevance/probe/registry gates still decide.
 */
export function extractAdditionalSourceImageCandidates(html = "", baseUrl = "") {
  const source = String(html || "");
  const candidates = [];
  const add = (candidate) => {
    if (!candidate?.url) return null;
    const stored = { baseUrl, pageUrl: baseUrl, position: candidates.length, ...candidate };
    candidates.push(stored);
    return stored;
  };

  // Structured Open Graph: width/height/alt belong to the preceding image.
  let currentOg = null;
  for (const tag of source.match(/<meta\b[^>]*>/gi) || []) {
    const prop = (attr(tag, "property") || attr(tag, "name") || attr(tag, "itemprop")).toLowerCase();
    const content = attr(tag, "content");
    if (!prop || !content) continue;
    if (["og:image", "og:image:url", "og:image:secure_url"].includes(prop)) {
      currentOg = add({ url: resolveHttps(content, baseUrl), source: prop, baseScore: 100, width: 0, height: 0, alt: "" });
    } else if (currentOg && prop === "og:image:width") currentOg.width = Number(content) || 0;
    else if (currentOg && prop === "og:image:height") currentOg.height = Number(content) || 0;
    else if (currentOg && prop === "og:image:alt") currentOg.alt = content;
    else if (["twitter:image", "twitter:image:src"].includes(prop)) {
      add({ url: resolveHttps(content, baseUrl), source: "twitter:image", baseScore: 94 });
    } else if (prop === "image" || prop === "thumbnail" || prop === "parsely-image-url" || prop === "sailthru.image.full") {
      add({ url: resolveHttps(content, baseUrl), source: "json_ld", baseScore: 86 });
    }
  }

  for (const tag of source.match(/<link\b[^>]*>/gi) || []) {
    const rel = attr(tag, "rel").toLowerCase();
    const as = attr(tag, "as").toLowerCase();
    if (rel.includes("image_src")) add({ ...imageFromTag(tag, baseUrl), source: "link_image_src", baseScore: 86 });
    else if (rel.includes("preload") && as === "image") {
      const set = bestSrcset(attr(tag, "imagesrcset"), baseUrl);
      add({ url: set.url || resolveHttps(attr(tag, "href"), baseUrl), width: set.width, source: "figure_img", baseScore: 90, alt: attr(tag, "imagesizes") ? "" : "" });
    }
  }

  for (const match of source.matchAll(/<script\b[^>]*type=["']application\/ld\+json["'][^>]*>([\s\S]*?)<\/script>/gi)) {
    try { collectSchemaImages(JSON.parse(match[1].trim()), candidates, baseUrl); } catch { /* malformed schema */ }
  }

  // Microdata image, excluding logo properties.
  for (const tag of source.match(/<(?:meta|img|link)\b[^>]*itemprop=["'][^"']*image[^"']*["'][^>]*>/gi) || []) {
    if (/logo/i.test(attr(tag, "itemprop"))) continue;
    add({ ...imageFromTag(tag, baseUrl), source: "json_ld", baseScore: 84 });
  }

  // Picture: choose a decodable source for Android 11; AVIF-only is skipped.
  for (const block of source.match(/<picture\b[^>]*>[\s\S]*?<\/picture>/gi) || []) {
    const img = block.match(/<img\b[^>]*>/i)?.[0] || "";
    const imgData = img ? imageFromTag(img, baseUrl) : {};
    let chosen = null;
    for (const tag of block.match(/<source\b[^>]*>/gi) || []) {
      const type = attr(tag, "type").toLowerCase();
      if (type && !/^image\/(jpeg|png|webp)$/.test(type)) continue;
      const set = bestSrcset(attr(tag, "srcset") || attr(tag, "data-srcset"), baseUrl);
      if (set.url && (!chosen || set.width > chosen.width)) chosen = set;
    }
    add({
      ...imgData,
      url: chosen?.url || imgData.url,
      width: chosen?.width || imgData.width || 0,
      source: "figure_img", baseScore: 88,
    });
  }

  for (const tag of source.match(/<(?:amp-img|amp-video|video)\b[^>]*>/gi) || []) {
    const poster = attr(tag, "poster");
    const data = imageFromTag(tag, baseUrl);
    add({ ...data, url: resolveHttps(poster, baseUrl) || data.url, source: "figure_img", baseScore: poster ? 82 : 86 });
  }

  for (const block of source.match(/<noscript\b[^>]*>[\s\S]*?<\/noscript>/gi) || []) {
    for (const tag of block.match(/<img\b[^>]*>/gi) || []) {
      add({ ...imageFromTag(tag, baseUrl), source: "article_img", baseScore: 76 });
    }
  }

  // Inline hero backgrounds only. Generic CSS backgrounds are too often
  // branding/decoration, so require an article/hero/lead/post-thumbnail hint.
  for (const tag of source.match(/<(?:article|header|section|div|figure)\b[^>]*style=["'][^"']*background(?:-image)?\s*:[^"']*url\([^)]+\)[^"']*["'][^>]*>/gi) || []) {
    const hint = `${attr(tag, "class")} ${attr(tag, "id")}`;
    if (!/(hero|article[-_ ]?(header|image|media)|lead[-_ ]?(image|media)|post[-_ ]?thumbnail|featured[-_ ]?image)/i.test(hint)) continue;
    const url = attr(tag, "style").match(/url\(["']?([^"')]+)["']?\)/i)?.[1] || "";
    add({ url: resolveHttps(url, baseUrl), source: "figure_img", baseScore: 80, alt: attr(tag, "aria-label"), className: hint });
  }

  return filterAndDedupeImageCandidates(candidates);
}

export function rejectionReason(candidate = {}) {
  const url = resolveHttps(candidate.url || "", candidate.baseUrl || "");
  if (!url) return "invalid_or_non_https";
  const parsed = new URL(url);
  const decodedUrl = (() => { try { return decodeURIComponent(url); } catch { return url; } })();
  const text = [candidate.alt, candidate.caption, candidate.title, candidate.providerTitle, candidate.description]
    .filter(Boolean).join(" ");
  if (BAD_EXT_RE.test(parsed.pathname)) return "unsupported_format";
  if (BLOCKED_RE.test(parsed.pathname) || BLOCKED_RE.test(String(candidate.className || ""))) return "logo_avatar_ad_or_generic";
  if (FOREIGN_SCRIPT_RE.test(text) || FOREIGN_SCRIPT_RE.test(decodedUrl)) return "foreign_script_text";
  // "poster.jpg" is normally a video poster, not an archival poster.
  const archivalUrl = decodedUrl.replace(/([\/._-])poster(?=[\/._-]|$)/gi, "$1video-frame");
  if (ARCHIVAL_RE.test(`${text} ${archivalUrl}`)) return "archival_or_text_image";
  const width = Number(candidate.width || 0), height = Number(candidate.height || 0);
  if ((width > 0 && width < 320) || (height > 0 && height < 180)) return "too_small";
  return "";
}

export function filterAndDedupeImageCandidates(candidates = []) {
  const byUrl = new Map();
  for (const candidate of candidates) {
    const url = resolveHttps(candidate?.url || "", candidate?.baseUrl || "");
    if (!url || rejectionReason({ ...candidate, url })) continue;
    const key = url.replace(/^https:\/\/www\./, "https://").split("#")[0];
    const normalized = { ...candidate, url };
    const previous = byUrl.get(key);
    if (!previous || Number(normalized.baseScore || 0) > Number(previous.baseScore || 0)) byUrl.set(key, normalized);
  }
  return [...byUrl.values()].sort((a, b) =>
    Number(b.baseScore || 0) - Number(a.baseScore || 0) ||
    Number(b.width || 0) - Number(a.width || 0));
}

export function classifyImageCoverage(articles = []) {
  const counts = { total: 0, source: 0, official: 0, licensedFallback: 0, generated: 0, placeholder: 0, missing: 0, suspect: 0 };
  for (const item of articles) {
    const data = item?.data || item || {};
    counts.total++;
    const origin = String(data.imageOrigin || "").toLowerCase();
    const kind = String(data.imageKind || "").toLowerCase();
    if (kind === "generated_illustration" || origin === "generated_illustration") counts.generated++;
    else if (kind === "illustration" || origin === "illustration") counts.placeholder++;
    else if (!data.imageUrl) counts.missing++;
    else if (["fallback", "wikimedia", "openverse"].includes(origin)) counts.licensedFallback++;
    else if (origin === "official") counts.official++;
    else counts.source++;
    if (data.imageNeedsRepair || data.suspect || Number(data.imageRelevanceScore) < 42 && data.imageUrl) counts.suspect++;
  }
  const pct = (n) => counts.total ? Math.round((n / counts.total) * 1000) / 10 : 0;
  return {
    ...counts,
    withImagePct: pct(counts.total - counts.placeholder - counts.missing),
    placeholderOrMissingPct: pct(counts.placeholder + counts.missing),
    sourceOrOfficialPct: pct(counts.source + counts.official),
    licensedFallbackPct: pct(counts.licensedFallback),
  };
}
