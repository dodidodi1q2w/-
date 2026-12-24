import crypto from "node:crypto";

export const IMAGE_REGISTRY_VERSION = 1;

/**
 * Legacy generic/fallback stock URLs previously assigned repeatedly by older versions.
 * These are tracked in the global registry and treated as legacy fallbacks during
 * remediation so they are NEVER reused again.
 */
export const LEGACY_GENERIC_IMAGE_SIGNATURES = [
  "1677442136019-21780ecad995",
  "1620712943543-bcc4688e7485",
  "1551288049-bebda4e38f71",
  "1518770660439-4636190af475",
  "1563986768609-322da13575f3",
  "1446776811953-b23d57bd21aa",
  "1618005182384-a83a8bd57fbe",
  "1634017839464-5c339ebe3cb4",
  "1633493106115-f53856ebfe96",
  "1555066931-4365d14bab8c",
  "1526374965328-7f61d4dc18c5",
  "1542831371-29b0f74f9713",
  "1591488320449-011701bb6704",
  "1550751827-4bd374c3f58b",
  "1525547719571-a2d4ac8945e2",
  "1614064641938-3bbee52942c7",
  "1451187580459-43490279c0fa",
  "1462331940025-496dfbfc7564",
  "1506703719100-a0f3a48c0f86",
];

const BLOCKED_HOSTS_RE =
  /(?:^|\.)(?:picsum\.photos|via\.placeholder\.com|placehold\.co|dummyimage\.com|placekitten\.com|source\.unsplash\.com|doubleclick\.net|googlesyndication\.com|googleadservices\.com|scorecardresearch\.com|quantserve\.com|gravatar\.com|favicon\.io)$/i;

const BLOCKED_EXTENSIONS_RE = /\.(?:svg|ico|bmp|tiff?|gif)(?:$|[?#])/i;

const BLOCKED_URL_PATTERN_RE =
  /(?:^|[\/._-])(?:logo|logos|favicon|apple-touch-icon|touch-icon|icon|icons|avatar|avatars|headshot|author-photo|profile-pic|sprite|sprites|spacer|blank|transparent|pixel|tracking|tracker|beacon|1x1|2x2|adserver|adsense|advert|advertisement|doubleclick|banner-ad|sponsor|badge|emoji|placeholder|no[-_]?image|default[-_]?image|default[-_]?og|og[-_]?default|fallback|share[-_]?default|site[-_]?logo|brand[-_]?mark|wordmark|watermark)(?:$|[\/._-])/i;

const BLOCKED_ALT_OR_CLASS_RE =
  /\b(?:logo|favicon|avatar|icon|sprite|tracking|pixel|spacer|placeholder|advertisement|author[-_ ]photo|headshot|site[-_ ]brand|brand[-_ ]logo|wordmark)\b/i;

const BLOCKED_COMMONS_TITLE_RE =
  /\b(?:logo|icon|flag|coat of arms|emblem|seal|map|diagram|chart|graph|signature|autograph|screenshot|text|stamp|coin|badge|symbol|locator|svg)\b/i;

const STRIP_IMAGE_QUERY_PARAMS = new Set([
  "w", "width", "h", "height", "q", "quality", "auto", "fit", "crop", "dpr",
  "format", "fm", "s", "resize", "size", "imwidth", "imdensity", "output",
  "ssl", "strip", "lossy", "sharp", "blur", "bg", "pad", "trim", "fp-x", "fp-y",
  "rect", "ar", "cs", "ch", "cb", "v", "ver", "version", "t", "ts", "cache",
  "cachebust", "_", "ref", "ref_src", "fbclid", "gclid", "mc_cid", "mc_eid",
  "igshid", "si", "ved", "usg", "oc", "guccounter", "guce_referrer",
  "guce_referrer_sig", "srsltid", "ncid", "cmpid", "taid", "mkt_tok", "yclid",
  "spm", "hl", "gl", "ceid", "_hsenc", "_hsmi",
]);

const PROXY_URL_PARAMS = ["url", "u", "image", "img", "src", "target", "media", "redirect", "dest"];

const WP_SIZE_SUFFIX_RE = /-(?:\d{2,4}x\d{2,4}|scaled)(?=\.(?:jpe?g|png|webp|avif)$)/i;
const WORD_SIZE_SUFFIX_RE = /_(?:thumb|thumbnail|small|medium|large|orig|original|scaled|preview)(?=\.(?:jpe?g|png|webp|avif)$)/i;
const RETINA_SUFFIX_RE = /@[234]x(?=\.(?:jpe?g|png|webp|avif)$)/i;

const USER_AGENT = "AI-Pulse-NewsReader/1.4 (https://github.com/aipulse; contact: editorial@aipulse.app)";

export function decodeHtmlEntities(input) {
  return String(input || "")
    .replace(/&amp;/gi, "&")
    .replace(/&quot;/gi, '"')
    .replace(/&#39;|&apos;/gi, "'")
    .replace(/&lt;/gi, "<")
    .replace(/&gt;/gi, ">")
    .replace(/&#(\d+);/g, (_, code) => {
      const n = Number(code);
      return Number.isFinite(n) ? String.fromCharCode(n) : "";
    })
    .replace(/&#x([0-9a-f]+);/gi, (_, hex) => {
      const n = parseInt(hex, 16);
      return Number.isFinite(n) ? String.fromCharCode(n) : "";
    });
}

export function isLegacyGenericImage(rawUrl) {
  if (!rawUrl || typeof rawUrl !== "string") return false;
  const s = rawUrl.trim().toLowerCase();
  if (!s) return false;
  if (s.includes("picsum.photos") || s.includes("source.unsplash.com") || s.includes("via.placeholder.com")) {
    return true;
  }
  return LEGACY_GENERIC_IMAGE_SIGNATURES.some((sig) => s.includes(sig));
}

export function sanitizeHttpsUrl(rawUrl, baseUrl = "") {
  if (!rawUrl || typeof rawUrl !== "string") return "";
  const cleaned = decodeHtmlEntities(rawUrl).trim();
  if (!cleaned || /^(?:data:|javascript:|blob:|mailto:|tel:|about:)/i.test(cleaned)) {
    return "";
  }
  try {
    const resolved = cleaned.startsWith("//")
      ? new URL(`https:${cleaned}`)
      : baseUrl
        ? new URL(cleaned, baseUrl)
        : new URL(cleaned);
    if (resolved.protocol === "http:") {
      resolved.protocol = "https:";
    }
    if (resolved.protocol !== "https:") return "";
    if (!resolved.hostname || !resolved.hostname.includes(".")) return "";
    return resolved.toString();
  } catch {
    return "";
  }
}

export function unwrapProxyOrRedirectUrl(rawUrl, baseUrl = "") {
  let current = sanitizeHttpsUrl(rawUrl, baseUrl);
  if (!current) return "";

  for (let depth = 0; depth < 3; depth++) {
    let parsed;
    try {
      parsed = new URL(current);
    } catch {
      break;
    }

    const host = parsed.hostname.toLowerCase();
    let unwrapped = "";

    // 1. WordPress Photon / Jetpack proxy: https://i0.wp.com/example.com/path/img.jpg?resize=...
    if (/^i[0-3]\.wp\.com$/i.test(host)) {
      const innerPath = parsed.pathname.replace(/^\/+/, "");
      if (innerPath.includes("/")) {
        const candidate = sanitizeHttpsUrl(`https://${innerPath}`);
        if (candidate) unwrapped = candidate;
      }
    }

    // 2. Cloudflare Image Resizing: /cdn-cgi/image/width=800,quality=80/https://example.com/img.jpg
    if (!unwrapped && parsed.pathname.includes("/cdn-cgi/image/")) {
      const match = parsed.pathname.match(/\/cdn-cgi\/image\/[^/]+\/(https?:\/\/.+)$/i);
      if (match?.[1]) {
        const candidate = sanitizeHttpsUrl(decodeURIComponent(match[1]));
        if (candidate) unwrapped = candidate;
      }
    }

    // 3. Substack CDN wrapper: https://substackcdn.com/image/fetch/.../https%3A%2F%2F...
    if (!unwrapped && host.includes("substackcdn.com") && parsed.pathname.includes("/image/fetch/")) {
      const match = parsed.pathname.match(/\/(https?(?::|%3a)(?:\/\/|%2f%2f).+)$/i);
      if (match?.[1]) {
        try {
          const decoded = decodeURIComponent(match[1]);
          const candidate = sanitizeHttpsUrl(decoded);
          if (candidate) unwrapped = candidate;
        } catch {
          // ignore malformed encoding
        }
      }
    }

    // 4. Next.js / generic proxy query params (?url=..., ?image=..., ?src=..., etc.)
    if (!unwrapped) {
      const isProxyPath =
        /\/(?:_next\/image|image-proxy|img-proxy|proxy|resize|redirect|amp-img|fetch)\b/i.test(parsed.pathname) ||
        host.includes("images.weserv.nl") ||
        host.includes("wsrv.nl") ||
        host.includes("googleusercontent.com");
      for (const param of PROXY_URL_PARAMS) {
        const val = parsed.searchParams.get(param);
        if (!val) continue;
        if (!isProxyPath && !/^https?(?::|%3a)/i.test(val)) continue;
        let decoded = val;
        try {
          decoded = decodeURIComponent(val);
        } catch {
          // keep raw
        }
        const candidate = sanitizeHttpsUrl(
          /^https?:\/\//i.test(decoded) ? decoded : host.includes("wsrv.nl") || host.includes("weserv.nl") ? `https://${decoded}` : ""
        );
        if (candidate && candidate !== current) {
          unwrapped = candidate;
          break;
        }
      }
    }

    if (!unwrapped || unwrapped === current) break;
    current = unwrapped;
  }

  return current;
}

function collapseCdnTransformPath(hostname, pathname) {
  let path = pathname || "";
  // Decode safe percent-encoding in paths (keep slashes intact)
  try {
    path = decodeURI(path);
  } catch {
    // keep raw
  }

  // Collapse Cloudinary/Wired/Fastly transform segments (e.g. /w_1200,q_80/, /c_fill,w_640,h_360/, /f_auto,q_auto/)
  const segments = path.split("/");
  const kept = [];
  for (let i = 0; i < segments.length; i++) {
    const seg = segments[i];
    if (!seg) {
      if (i === 0) kept.push("");
      continue;
    }
    const isTransformSeg =
      /^(?:[a-z]{1,3}_[^,/]+)(?:,[a-z]{1,3}_[^,/]+)*$/i.test(seg) &&
      /(?:^|,)(?:w|h|q|f|c|g|dpr|ar|fl|e|b|bo|r|t)_/i.test(seg);
    const isCloudinaryVersion =
      hostname.includes("cloudinary.com") && /^v\d{6,}$/.test(seg);
    const isRatioSeg = /^(?:16:9|4:3|3:2|1:1|master|pass)$/i.test(seg) &&
      (hostname.includes("wired.com") || hostname.includes("condenast") || hostname.includes("vogue") || hostname.includes("newyorker"));
    if (isTransformSeg || isCloudinaryVersion || isRatioSeg) continue;
    kept.push(seg);
  }
  path = kept.join("/") || "/";

  // Collapse /fit-in/1200x630/ or /unsafe/800x0/filters:quality(80)/ style Thumbor paths
  path = path.replace(/\/unsafe\/(?:fit-in\/)?\d*x\d*\/(?:filters:[^/]+\/)?/i, "/");
  path = path.replace(/\/fit-in\/\d+x\d+\//i, "/");

  // Strip trailing WordPress/CDN size suffixes before file extension
  path = path
    .replace(RETINA_SUFFIX_RE, "")
    .replace(WP_SIZE_SUFFIX_RE, "")
    .replace(WORD_SIZE_SUFFIX_RE, "");

  // Normalize duplicate slashes and trailing slash
  path = path.replace(/\/{2,}/g, "/").replace(/\/$/, "");
  return path;
}

/**
 * Produces a canonical normalized key for an image URL (used for identity hashing and dedupe).
 * Unlike older code, this does NOT return "" for legacy generic/fallback URLs so the
 * permanent registry tracks and blocks them too.
 */
export function normalizeImageUrlKey(rawUrl, baseUrl = "") {
  const unwrapped = unwrapProxyOrRedirectUrl(rawUrl, baseUrl);
  if (!unwrapped) return "";
  try {
    const parsed = new URL(unwrapped);
    if (parsed.protocol !== "https:") return "";
    const host = parsed.hostname.toLowerCase().replace(/^www\./, "");
    if (!host) return "";
    const path = collapseCdnTransformPath(host, parsed.pathname);

    // Strip resize, crop, format, quality, cache-busting, and tracking params
    for (const key of [...parsed.searchParams.keys()]) {
      const kLow = key.toLowerCase();
      if (
        STRIP_IMAGE_QUERY_PARAMS.has(kLow) ||
        kLow.startsWith("utm_") ||
        kLow.startsWith("fb_") ||
        kLow.startsWith("guce_") ||
        kLow.startsWith("ga_") ||
        kLow.startsWith("amp_")
      ) {
        parsed.searchParams.delete(key);
      }
    }
    parsed.hash = "";
    parsed.searchParams.sort();

    // Keep meaningful non-resize params (e.g. ?id=12345 on CMS/PHP endpoints)
    const search = parsed.searchParams.toString();
    return `${host}${path}${search ? `?${search}` : ""}`;
  } catch {
    return "";
  }
}

export function imageIdentityForKey(key) {
  const clean = String(key || "").trim();
  if (!clean) return "";
  return crypto.createHash("sha256").update(clean).digest("hex").slice(0, 32);
}

export function imageIdentityForUrl(rawUrl, baseUrl = "") {
  const key = normalizeImageUrlKey(rawUrl, baseUrl);
  return key ? imageIdentityForKey(key) : "";
}

const SIGNED_IMAGE_QUERY_KEYS = new Set([
  "sig", "signature", "token", "access_token", "auth", "expires", "expiry",
  "x-amz-signature", "x-amz-credential", "x-amz-date", "x-amz-expires",
  "x-goog-signature", "x-goog-credential", "x-goog-date", "x-goog-expires",
  "key-pair-id", "policy", "se", "sp", "sv", "sr", "spr", "st",
]);

/**
 * Derives the exact 720x405 home-card variant stored as imageThumbnailUrl.
 * Only known CDNs or URLs that already carry resize params are rewritten;
 * signed/arbitrary publisher URLs are returned unchanged. The app falls back
 * to imageUrl if a derived variant does not exist, and older articles without
 * this field keep working through the same logic on-device.
 */
export function deriveThumbnailUrl(rawUrl, targetWidth = 720, targetHeight = 405) {
  const clean = sanitizeHttpsUrl(rawUrl);
  if (!clean) return "";
  const width = Math.max(160, Math.min(1440, Math.round(targetWidth) || 720));
  const height = Math.max(90, Math.min(1080, Math.round(targetHeight) || 405));
  let u;
  try {
    u = new URL(clean);
  } catch {
    return clean;
  }
  const host = u.hostname.toLowerCase();
  for (const key of u.searchParams.keys()) {
    if (SIGNED_IMAGE_QUERY_KEYS.has(key.toLowerCase())) return clean;
  }

  if (host === "i.ytimg.com" || host.endsWith(".ytimg.com")) {
    u.pathname = u.pathname.replace(
      /\/(?:maxresdefault|sddefault|hqdefault|mqdefault)\.jpg$/i,
      width >= 560 ? "/hqdefault.jpg" : "/mqdefault.jpg",
    );
    u.search = "";
    return u.toString();
  }

  if (host === "upload.wikimedia.org" || host === "thumb.wikimedia.org") {
    // Wikimedia only serves standard thumbnail widths; 720px returns HTTP 400.
    const wikiWidth = [250, 330, 500, 960, 1280, 1920].find((w) => w >= width) || 1920;
    if (u.pathname.includes("/thumb/") && /\/\d+px-/.test(u.pathname)) {
      u.pathname = u.pathname.replace(/\/\d+px-/, `/${wikiWidth}px-`);
    } else {
      const parts = u.pathname.split("/").filter(Boolean);
      if (parts.length === 5 && /\.(?:jpe?g|png|webp)$/i.test(parts[4])) {
        u.pathname = `/${parts[0]}/${parts[1]}/thumb/${parts[2]}/${parts[3]}/${parts[4]}/${wikiWidth}px-${parts[4]}`;
      }
    }
    // Tracking params from the Commons API are not needed and can trigger limits.
    for (const key of [...u.searchParams.keys()]) {
      if (key.startsWith("utm_")) u.searchParams.delete(key);
    }
    return u.toString();
  }

  if (host.endsWith(".googleusercontent.com") || host === "googleusercontent.com") {
    const sized = u.pathname.replace(
      /=(?:w\d+|h\d+|s\d+)(?:-h\d+|-w\d+)?(?:-[a-z0-9-]+)?$/i,
      `=w${width}-h${height}-c`,
    );
    u.pathname = sized !== u.pathname ? sized : `${u.pathname}=w${width}-h${height}-c`;
    return u.toString();
  }

  if (host === "res.cloudinary.com" && u.pathname.includes("/image/upload/")) {
    const after = u.pathname.split("/image/upload/")[1] || "";
    const first = after.split("/")[0] || "";
    const transformed = first.includes(",") || /^(?:w|h|c|q|f|ar|dpr|e|g|x|y|z|r|b|o|l|u|t)_/.test(first);
    u.pathname = transformed
      ? u.pathname.replace(/w_\d+/, `w_${width}`).replace(/h_\d+/, `h_${height}`)
      : u.pathname.replace("/image/upload/", `/image/upload/w_${width},h_${height},c_fill,q_auto,f_auto/`);
    return u.toString();
  }

  const isImgix = host === "images.unsplash.com" || host.endsWith(".imgix.net") || u.searchParams.has("ixlib");
  const isPhoton = /^i[0-2]\.wp\.com$/.test(host);
  if (u.pathname.includes("/wp-content/uploads/")) {
    const sized = u.pathname.replace(
      /-(\d{2,4})x(\d{2,4})(?=\.(?:jpe?g|png|webp|avif)$)/i,
      `-${width}x${height}`,
    );
    if (sized !== u.pathname) {
      u.pathname = sized;
      return u.toString();
    }
  }
  if (isImgix) {
    u.searchParams.set("w", String(width));
    u.searchParams.set("h", String(height));
    u.searchParams.set("fit", "crop");
    u.searchParams.set("auto", "format,compress");
    u.searchParams.set("q", "75");
    u.searchParams.delete("dpr");
    return u.toString();
  }
  if (isPhoton) {
    u.searchParams.set("w", String(width));
    u.searchParams.set("h", String(height));
    u.searchParams.set("crop", "1");
    u.searchParams.set("quality", "75");
    u.searchParams.delete("resize");
    u.searchParams.delete("fit");
    return u.toString();
  }

  let changed = false;
  const setIfPresent = (keys, value) => {
    const key = keys.find((k) => u.searchParams.has(k));
    if (key && u.searchParams.get(key) !== value) {
      u.searchParams.set(key, value);
      changed = true;
    }
  };
  setIfPresent(["w", "width", "imwidth", "maxwidth", "max_width"], String(width));
  setIfPresent(["h", "height", "imheight", "maxheight", "max_height"], String(height));
  const resize = u.searchParams.get("resize");
  if (resize) {
    const updated = resize.includes("x")
      ? `${width}x${height}`
      : resize.includes(",")
        ? `${width},${height}`
        : /^\d+$/.test(resize)
          ? String(width)
          : resize;
    if (updated !== resize) {
      u.searchParams.set("resize", updated);
      changed = true;
    }
  }
  const qKey = ["q", "quality"].find((k) => u.searchParams.has(k));
  if (qKey) {
    const q = Number(u.searchParams.get(qKey));
    if (!Number.isFinite(q) || q > 78) {
      u.searchParams.set(qKey, "75");
      changed = true;
    }
  }
  if (u.searchParams.has("dpr") && u.searchParams.get("dpr") !== "1") {
    u.searchParams.set("dpr", "1");
    changed = true;
  }
  return changed ? u.toString() : clean;
}

function parseDimensionFromUrl(rawUrl) {
  try {
    const u = new URL(rawUrl);
    const w = Number(u.searchParams.get("w") || u.searchParams.get("width") || u.searchParams.get("imwidth") || 0);
    const h = Number(u.searchParams.get("h") || u.searchParams.get("height") || 0);
    if (w > 0 || h > 0) {
      return { width: w || 0, height: h || 0 };
    }
    // Check explicit path size like /16x16/ or -50x50.png
    const dimMatch = u.pathname.match(/[\/_-](\d{1,4})x(\d{1,4})(?:[\/._-]|$)/i);
    if (dimMatch) {
      return { width: Number(dimMatch[1]), height: Number(dimMatch[2]) };
    }
  } catch {
    // ignore
  }
  return { width: 0, height: 0 };
}

export function isBlockedImageCandidate(rawUrl, meta = {}) {
  const url = unwrapProxyOrRedirectUrl(rawUrl, meta.baseUrl || "");
  if (!url) return true;
  if (isLegacyGenericImage(url)) return true;

  let parsed;
  try {
    parsed = new URL(url);
  } catch {
    return true;
  }
  const host = parsed.hostname.toLowerCase().replace(/^www\./, "");
  if (BLOCKED_HOSTS_RE.test(host)) return true;
  if (BLOCKED_EXTENSIONS_RE.test(parsed.pathname) || BLOCKED_EXTENSIONS_RE.test(parsed.href)) {
    return true;
  }
  // Check only the pathname/filename against blocked tokens so legitimate hosts aren't over-filtered
  if (BLOCKED_URL_PATTERN_RE.test(parsed.pathname)) return true;
  if (/(?:^|[?&])(?:pixel|tracking|1x1)=/i.test(parsed.search)) return true;

  if (meta.alt && BLOCKED_ALT_OR_CLASS_RE.test(String(meta.alt))) return true;
  if (meta.className && BLOCKED_ALT_OR_CLASS_RE.test(String(meta.className))) return true;

  const explicitW = Number(meta.width || 0);
  const explicitH = Number(meta.height || 0);
  if ((explicitW > 0 && explicitW < 320) || (explicitH > 0 && explicitH < 180)) {
    return true;
  }

  // Also reject explicit tiny dimensions embedded in URL (e.g. w=50, 16x16, 1x1)
  const urlDim = parseDimensionFromUrl(rawUrl);
  if (
    (urlDim.width > 0 && urlDim.width < 200) ||
    (urlDim.height > 0 && urlDim.height < 120)
  ) {
    return true;
  }

  const contentLength = Number(meta.contentLength || 0);
  if (contentLength > 0 && contentLength < 5000) return true;

  return false;
}

export function pickLargestFromSrcset(srcsetRaw, baseUrl = "") {
  if (!srcsetRaw || typeof srcsetRaw !== "string") return { url: "", width: 0 };
  const parts = srcsetRaw.split(",");
  let bestUrl = "";
  let bestScore = -1;
  let bestWidth = 0;

  for (const part of parts) {
    const trimmed = part.trim();
    if (!trimmed) continue;
    const tokens = trimmed.split(/\s+/);
    const rawCandidate = tokens[0];
    const descriptor = tokens[1] || "";
    const resolved = unwrapProxyOrRedirectUrl(rawCandidate, baseUrl);
    if (!resolved) continue;

    let score = 0;
    let width = 0;
    if (/^\d+w$/i.test(descriptor)) {
      width = Number(descriptor.replace(/w$/i, ""));
      score = width;
    } else if (/^\d+(?:\.\d+)?x$/i.test(descriptor)) {
      const mult = Number(descriptor.replace(/x$/i, ""));
      score = Math.round(mult * 600);
    } else {
      score = 400;
    }

    if (score > bestScore) {
      bestScore = score;
      bestUrl = resolved;
      bestWidth = width;
    }
  }
  return { url: bestUrl, width: bestWidth };
}

function getAttr(tag, attrName) {
  const re = new RegExp(`\\b${attrName}\\s*=\\s*(?:"([^"]*)"|'([^']*)'|([^\\s"'>]+))`, "i");
  const m = tag.match(re);
  return m ? decodeHtmlEntities(m[1] ?? m[2] ?? m[3] ?? "").trim() : "";
}

function scoreImageCandidate(candidate) {
  let score = candidate.baseScore || 0;
  const w = Number(candidate.width || 0);
  const h = Number(candidate.height || 0);
  if (w >= 1200) score += 28;
  else if (w >= 800) score += 20;
  else if (w >= 500) score += 10;
  if (w > 0 && h > 0) {
    const ratio = w / h;
    // Prefer landscape editorial photography (roughly 1.25..2.2)
    if (ratio >= 1.25 && ratio <= 2.2) score += 16;
    else if (ratio < 0.75 || ratio > 3.2) score -= 22;
  }
  if (candidate.url && /\.(?:jpe?g|webp|avif)(?:$|\?)/i.test(candidate.url)) score += 6;
  return score;
}

function dedupeAndSortCandidates(candidates) {
  const byKey = new Map();
  for (const c of candidates) {
    if (!c || !c.url) continue;
    const unwrapped = unwrapProxyOrRedirectUrl(c.url, c.baseUrl || "");
    if (!unwrapped) continue;
    if (isBlockedImageCandidate(unwrapped, c)) continue;
    const key = normalizeImageUrlKey(unwrapped);
    if (!key) continue;
    const scored = {
      url: unwrapped,
      key,
      identity: imageIdentityForKey(key),
      source: c.source || "body",
      width: Number(c.width || 0),
      height: Number(c.height || 0),
      alt: String(c.alt || "").slice(0, 160),
      credit: String(c.credit || "").slice(0, 160),
      score: scoreImageCandidate({ ...c, url: unwrapped }),
    };
    const prev = byKey.get(key);
    if (!prev || scored.score > prev.score || (scored.width > prev.width && scored.score >= prev.score - 5)) {
      byKey.set(key, scored);
    }
  }
  return [...byKey.values()].sort((a, b) => b.score - a.score || b.width - a.width);
}

/**
 * Extracts ALL ranked, filtered image candidates from an RSS feed item.
 */
export function extractRssImageCandidates(item, baseUrl = "") {
  if (!item || typeof item !== "object") return [];
  const raw = [];
  const itemBase = baseUrl || sanitizeHttpsUrl(item.link || "");

  if (Array.isArray(item.mediaContent)) {
    for (const mc of item.mediaContent) {
      const url = mc?.$?.url || mc?.url || "";
      const medium = String(mc?.$?.medium || "").toLowerCase();
      const type = String(mc?.$?.type || "").toLowerCase();
      if (medium === "video" || type.startsWith("video/")) continue;
      if (url) {
        raw.push({
          url,
          baseUrl: itemBase,
          source: "rss_media_content",
          width: Number(mc?.$?.width || 0),
          height: Number(mc?.$?.height || 0),
          credit: mc?.["media:credit"] || "",
          baseScore: 78,
        });
      }
    }
  }

  if (item.enclosure?.url) {
    const type = String(item.enclosure.type || "").toLowerCase();
    if (!type || type.startsWith("image/")) {
      raw.push({
        url: item.enclosure.url,
        baseUrl: itemBase,
        source: "rss_enclosure",
        baseScore: 74,
      });
    }
  }

  if (Array.isArray(item.mediaThumbnail)) {
    for (const mt of item.mediaThumbnail) {
      const url = mt?.$?.url || mt?.url || "";
      if (url) {
        raw.push({
          url,
          baseUrl: itemBase,
          source: "rss_thumbnail",
          width: Number(mt?.$?.width || 0),
          height: Number(mt?.$?.height || 0),
          baseScore: 60,
        });
      }
    }
  }

  const html = `${item.contentEncoded || ""} ${item.content || ""} ${item.summary || ""}`;
  if (html.includes("<img")) {
    const imgTags = html.match(/<img\b[^>]*>/gi) || [];
    for (const tag of imgTags.slice(0, 20)) {
      const alt = getAttr(tag, "alt");
      const className = getAttr(tag, "class");
      const width = Number(getAttr(tag, "width") || 0);
      const height = Number(getAttr(tag, "height") || 0);
      const srcsetBest = pickLargestFromSrcset(
        getAttr(tag, "srcset") || getAttr(tag, "data-srcset"),
        itemBase
      );
      const direct =
        srcsetBest.url ||
        getAttr(tag, "data-src") ||
        getAttr(tag, "data-lazy-src") ||
        getAttr(tag, "data-original") ||
        getAttr(tag, "src");
      if (direct) {
        raw.push({
          url: direct,
          baseUrl: itemBase,
          source: "rss_body_img",
          width: srcsetBest.width || width,
          height,
          alt,
          className,
          baseScore: 52,
        });
      }
    }
  }

  return dedupeAndSortCandidates(raw);
}

function collectJsonLdImages(node, out, baseUrl) {
  if (!node || out.length >= 20) return;
  if (typeof node === "string") {
    out.push({ url: node, baseUrl, source: "json_ld", baseScore: 86 });
    return;
  }
  if (Array.isArray(node)) {
    for (const item of node) collectJsonLdImages(item, out, baseUrl);
    return;
  }
  if (typeof node === "object") {
    const type = String(node["@type"] || "").toLowerCase();
    if (type.includes("imageobject") || (!type && (node.url || node.contentUrl))) {
      const u = node.url || node.contentUrl || "";
      if (typeof u === "string" && u) {
        out.push({
          url: u,
          baseUrl,
          source: "json_ld",
          width: Number(node.width?.value ?? node.width ?? 0),
          height: Number(node.height?.value ?? node.height ?? 0),
          alt: String(node.caption || node.name || ""),
          credit: typeof node.creditText === "string" ? node.creditText : "",
          baseScore: 86,
        });
      }
      return;
    }
    if (node.image) collectJsonLdImages(node.image, out, baseUrl);
    if (node.thumbnailUrl) collectJsonLdImages(node.thumbnailUrl, out, baseUrl);
    if (Array.isArray(node["@graph"])) {
      for (const g of node["@graph"]) collectJsonLdImages(g, out, baseUrl);
    }
  }
}

/**
 * Extracts ranked, deduplicated, strictly filtered image candidates from HTML.
 * Checks og:image:secure_url, og:image, twitter:image, link[rel=image_src],
 * JSON-LD image objects, and body/article/figure <img> (src, srcset largest, data-src, data-lazy-src).
 */
export function extractRankedImageCandidatesFromHtml(html, baseUrl = "") {
  if (!html || typeof html !== "string") return [];
  const candidates = [];

  // 1. Meta tags (capture og:image dimensions if declared)
  const metaTags = html.match(/<meta\b[^>]*>/gi) || [];
  let ogWidth = 0;
  let ogHeight = 0;
  let ogAlt = "";
  const metaImages = [];

  for (const tag of metaTags) {
    const prop = (getAttr(tag, "property") || getAttr(tag, "name")).toLowerCase();
    const content = getAttr(tag, "content");
    if (!prop || !content) continue;
    if (prop === "og:image:width") ogWidth = Number(content) || ogWidth;
    else if (prop === "og:image:height") ogHeight = Number(content) || ogHeight;
    else if (prop === "og:image:alt") ogAlt = content;
    else if (prop === "og:image:secure_url") {
      metaImages.push({ url: content, source: "og:image:secure_url", baseScore: 100 });
    } else if (prop === "og:image" || prop === "og:image:url") {
      metaImages.push({ url: content, source: "og:image", baseScore: 98 });
    } else if (prop === "twitter:image:src" || prop === "twitter:image") {
      metaImages.push({ url: content, source: "twitter:image", baseScore: 92 });
    }
  }

  for (const m of metaImages) {
    candidates.push({
      ...m,
      baseUrl,
      width: ogWidth,
      height: ogHeight,
      alt: ogAlt,
    });
  }

  // 2. <link rel="image_src" href="...">
  const linkTags = html.match(/<link\b[^>]*image_src[^>]*>/gi) || [];
  for (const tag of linkTags.slice(0, 4)) {
    const href = getAttr(tag, "href");
    if (href) {
      candidates.push({ url: href, baseUrl, source: "link_image_src", baseScore: 84 });
    }
  }

  // 3. JSON-LD structured data
  const jsonLdRe = /<script\b[^>]*type=["']application\/ld\+json["'][^>]*>([\s\S]*?)<\/script>/gi;
  let ldMatch;
  let ldCount = 0;
  while ((ldMatch = jsonLdRe.exec(html)) !== null && ldCount < 6) {
    ldCount++;
    try {
      const parsed = JSON.parse(ldMatch[1].trim());
      collectJsonLdImages(parsed, candidates, baseUrl);
    } catch {
      // ignore malformed JSON-LD
    }
  }

  // 4. Prefer images inside <article>/<main>/<figure>, then general body <img>
  const scopedMatches = html.match(/<(?:article|figure|main)\b[^>]*>[\s\S]*?<\/(?:article|figure|main)>/gi) || [];
  const scopedHtml = scopedMatches.join("\n").slice(0, 120000);
  const scanSources = [
    { chunk: scopedHtml, source: "article_img", baseScore: 72 },
    { chunk: html.slice(0, 160000), source: "body_img", baseScore: 54 },
  ];

  for (const { chunk, source, baseScore } of scanSources) {
    if (!chunk) continue;
    const imgTags = chunk.match(/<img\b[^>]*>/gi) || [];
    for (const tag of imgTags.slice(0, 40)) {
      const alt = getAttr(tag, "alt");
      const className = getAttr(tag, "class");
      const width = Number(getAttr(tag, "width") || 0);
      const height = Number(getAttr(tag, "height") || 0);
      const srcsetBest = pickLargestFromSrcset(
        getAttr(tag, "srcset") || getAttr(tag, "data-srcset") || getAttr(tag, "data-lazy-srcset"),
        baseUrl
      );
      const dataSrc =
        getAttr(tag, "data-src") ||
        getAttr(tag, "data-lazy-src") ||
        getAttr(tag, "data-original") ||
        getAttr(tag, "data-hi-res-src") ||
        getAttr(tag, "data-full-src");
      const plainSrc = getAttr(tag, "src");

      const chosen = srcsetBest.url || dataSrc || plainSrc;
      if (chosen) {
        candidates.push({
          url: chosen,
          baseUrl,
          source,
          width: srcsetBest.width || width,
          height,
          alt,
          className,
          baseScore,
        });
      }
      if (dataSrc && plainSrc && dataSrc !== plainSrc) {
        candidates.push({
          url: plainSrc,
          baseUrl,
          source,
          width,
          height,
          alt,
          className,
          baseScore: baseScore - 8,
        });
      }
    }
  }

  return dedupeAndSortCandidates(candidates);
}

/**
 * Extracts up to `maxLinks` same-site article/gallery URLs referenced from an article page
 * so we can search the official source site for another unique photo before falling back.
 */
export function extractSameSiteRelatedLinks(html, baseUrl, maxLinks = 2) {
  if (!html || !baseUrl) return [];
  let base;
  try {
    base = new URL(baseUrl);
  } catch {
    return [];
  }
  const baseHost = base.hostname.toLowerCase().replace(/^www\./, "");
  const out = [];
  const seen = new Set([base.toString().replace(/\/$/, "")]);

  const aTags = html.match(/<a\b[^>]*href=["'][^"']+["'][^>]*>/gi) || [];
  for (const tag of aTags) {
    if (out.length >= maxLinks) break;
    const href = getAttr(tag, "href");
    if (!href || href.startsWith("#")) continue;
    const resolved = sanitizeHttpsUrl(href, baseUrl);
    if (!resolved) continue;
    try {
      const u = new URL(resolved);
      const uHost = u.hostname.toLowerCase().replace(/^www\./, "");
      if (uHost !== baseHost) continue;
      if (/\/(?:tag|category|author|about|contact|privacy|terms|login|signup|subscribe|search|feed|rss|page\/\d+)\b/i.test(u.pathname)) {
        continue;
      }
      if (u.pathname.split("/").filter(Boolean).length < 2) continue;
      const clean = `${u.origin}${u.pathname}`.replace(/\/$/, "");
      if (seen.has(clean)) continue;
      seen.add(clean);
      out.push(clean);
    } catch {
      // ignore
    }
  }
  return out;
}

/**
 * Bounded HEAD (or Range GET fallback) check verifying an image URL is reachable,
 * non-tiny, proper image/* MIME (no SVG/ICO/GIF), and returning optional ETag/Last-Modified
 * content fingerprint metadata.
 */
export async function probeImageMetadata(url, { timeoutMs = 5000, fetchFn = fetch } = {}) {
  const safeUrl = unwrapProxyOrRedirectUrl(url);
  if (!safeUrl || isBlockedImageCandidate(safeUrl)) {
    return { ok: false, reason: "blocked_or_invalid" };
  }

  const doRequest = async (method, headers = {}) => {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      return await fetchFn(safeUrl, {
        method,
        redirect: "follow",
        signal: controller.signal,
        headers: {
          "User-Agent": USER_AGENT,
          ...headers,
        },
      });
    } finally {
      clearTimeout(timer);
    }
  };

  try {
    let res = await doRequest("HEAD");
    if (res.status === 405 || res.status === 403 || res.status === 501) {
      res = await doRequest("GET", { Range: "bytes=0-0" });
    }
    if (!res.ok) return { ok: false, reason: `http_${res.status}` };
    const ct = String(res.headers?.get?.("content-type") || "").toLowerCase();
    // Android 11 (the target tablet) cannot decode AVIF/HEIC/JXL; accepting them
    // here is exactly how an article ends up with a blank image rectangle.
    if (
      ct &&
      (!ct.startsWith("image/") ||
        /svg|icon|gif|avif|heic|heif|jxl|tiff|bmp/.test(ct))
    ) {
      return { ok: false, reason: `bad_content_type_${ct}` };
    }
    const clRaw = res.headers?.get?.("content-length") || "";
    const contentRange = res.headers?.get?.("content-range") || "";
    let contentLength = Number(clRaw || 0);
    if (contentRange) {
      const m = contentRange.match(/\/(\d+)$/);
      if (m) contentLength = Number(m[1]);
    }
    if (contentLength > 0 && contentLength < 5000) {
      return { ok: false, reason: "too_small" };
    }
    if (contentLength > 6 * 1024 * 1024) {
      return { ok: false, reason: "too_large" };
    }
    const etag = String(res.headers?.get?.("etag") || "").replace(/["'W\/]/g, "").trim();
    const lastModified = String(res.headers?.get?.("last-modified") || "").trim();
    const finalUrl = unwrapProxyOrRedirectUrl(res.url || safeUrl) || safeUrl;
    const fpSource = etag
      ? `etag:${etag}|len:${contentLength}`
      : lastModified && contentLength > 0
        ? `lm:${lastModified}|len:${contentLength}`
        : "";
    const contentFingerprint = fpSource
      ? `fp:${crypto.createHash("sha256").update(fpSource).digest("hex").slice(0, 24)}`
      : "";

    return {
      ok: true,
      finalUrl,
      contentType: ct,
      contentLength,
      etag,
      lastModified,
      contentFingerprint,
    };
  } catch (err) {
    return { ok: false, reason: err?.name === "AbortError" ? "timeout" : "network_error" };
  }
}

// ---------------------------------------------------------------------------
// Global Permanent Sharded Firestore Image Registry
// ---------------------------------------------------------------------------

/**
 * Create-only sharded Firestore image registry:
 *   meta/imageRegistry (metadata doc)
 *   meta/imageRegistry/identities/{identityHash} (one tiny doc per reserved identity)
 *
 * Uses atomic `.create()` so concurrent runs cannot allocate the same image.
 * Supports an optional `inMemoryStore` (Map) for deterministic unit tests.
 */
export function createImageRegistry(db, { inMemoryStore = null } = {}) {
  const localKnown = inMemoryStore || new Map(); // identity -> metadata
  const checkedMissing = new Set();
  const registryRootRef = db ? db.collection("meta").doc("imageRegistry") : null;
  const identitiesCol = registryRootRef ? registryRootRef.collection("identities") : null;

  const isAlreadyExistsErr = (err) =>
    err?.code === 6 ||
    err?.code === "already-exists" ||
    /ALREADY_EXISTS/i.test(String(err?.message || ""));

  async function isReserved(identity) {
    if (!identity) return false;
    if (localKnown.has(identity)) return true;
    if (checkedMissing.has(identity)) return false;
    if (!identitiesCol) return false;
    try {
      const snap = await identitiesCol.doc(identity).get();
      if (snap.exists) {
        localKnown.set(identity, snap.data() || {});
        return true;
      }
      checkedMissing.add(identity);
      return false;
    } catch {
      return false;
    }
  }

  async function reserve(identity, payload = {}) {
    if (!identity) return false;
    if (localKnown.has(identity)) return false;
    const record = {
      identity,
      key: String(payload.key || "").slice(0, 500),
      url: String(payload.url || "").slice(0, 900),
      origin: String(payload.origin || "source").slice(0, 32),
      provider: String(payload.provider || "").slice(0, 48),
      articleId: String(payload.articleId || "").slice(0, 128),
      credit: String(payload.credit || "").slice(0, 160),
      license: String(payload.license || "").slice(0, 120),
      isLegacyGeneric: Boolean(payload.isLegacyGeneric),
      reservedAtMs: Number(payload.reservedAtMs || Date.now()),
    };

    if (!identitiesCol) {
      localKnown.set(identity, record);
      checkedMissing.delete(identity);
      return true;
    }

    try {
      await identitiesCol.doc(identity).create(record);
      localKnown.set(identity, record);
      checkedMissing.delete(identity);
      return true;
    } catch (err) {
      if (isAlreadyExistsErr(err)) {
        localKnown.set(identity, record);
        checkedMissing.delete(identity);
        return false;
      }
      // Quota/permission/transient Firestore errors must not kill the whole
      // news cycle (run #241: all 11 cycles failed after the registry landed).
      // Report "not reserved" so allocation degrades to the next candidate /
      // skips that article, and the cycle completes with health=degraded.
      console.warn(
        `Image registry reserve failed (${err?.code || err?.name || "error"}): ` +
          String(err?.message || err).slice(0, 160),
      );
      return false;
    }
  }

  /**
   * Seeds the registry from existing articles (including legacy generic/fallback URLs
   * and fallbackImageIdentity values) so no previously seen image is ever reused.
   */
  async function seedFromArticles(articles = [], { force = false } = {}) {
    let seeded = 0;
    let alreadyKnown = 0;

    if (registryRootRef && !force) {
      try {
        const rootSnap = await registryRootRef.get();
        if (rootSnap.exists && Number(rootSnap.data()?.version || 0) >= IMAGE_REGISTRY_VERSION && rootSnap.data()?.seeded === true) {
          return { skipped: true, seeded: 0, alreadyKnown: 0 };
        }
      } catch {
        // continue seeding attempt
      }
    }

    const toRegister = new Map();
    const pushUrl = (rawUrl, meta) => {
      if (!rawUrl || typeof rawUrl !== "string") return;
      const key = normalizeImageUrlKey(rawUrl);
      if (!key) return;
      const id = imageIdentityForKey(key);
      if (!toRegister.has(id)) {
        toRegister.set(id, {
          ...meta,
          key,
          url: rawUrl,
          isLegacyGeneric: isLegacyGenericImage(rawUrl),
        });
      }
    };

    for (const art of articles) {
      const data = art?.data || art || {};
      const articleId = String(art?.id || data?.id || "");
      pushUrl(data.imageUrl, {
        articleId,
        origin: data.imageOrigin || (isLegacyGenericImage(data.imageUrl) ? "legacy_fallback" : "source"),
        credit: data.imageCredit || "",
        license: data.imageLicense || "",
      });
      if (data.imageIdentity && !toRegister.has(data.imageIdentity)) {
        toRegister.set(data.imageIdentity, {
          articleId,
          key: data.imageIdentity,
          url: data.imageUrl || "",
          origin: data.imageOrigin || "source",
          credit: data.imageCredit || "",
          license: data.imageLicense || "",
        });
      }
      pushUrl(data.fallbackImageUrl, {
        articleId,
        origin: "fallback",
        credit: data.fallbackImageCredit || "",
        license: data.fallbackImageLicense || "",
      });
      if (data.fallbackImageIdentity && !toRegister.has(data.fallbackImageIdentity)) {
        toRegister.set(data.fallbackImageIdentity, {
          articleId,
          key: data.fallbackImageIdentity,
          url: data.fallbackImageUrl || "",
          origin: "fallback",
          credit: data.fallbackImageCredit || "",
          license: data.fallbackImageLicense || "",
        });
      }
    }

    // Ensure all known legacy Unsplash URL signatures are permanently blocked even if not in latest 300
    for (const sig of LEGACY_GENERIC_IMAGE_SIGNATURES) {
      const legacyUrl = `https://images.unsplash.com/photo-${sig}`;
      pushUrl(legacyUrl, {
        articleId: "legacy_seed",
        origin: "legacy_fallback",
        credit: "legacy_blocked",
      });
    }

    let reserveFailures = 0;
    for (const [identity, payload] of toRegister.entries()) {
      const before = localKnown.has(identity);
      const ok = await reserve(identity, payload);
      if (ok) seeded++;
      else if (before || localKnown.has(identity)) alreadyKnown++;
      else if (++reserveFailures >= 5) {
        console.warn("Image registry seeding paused after 5 reserve failures (quota/permission?); will retry on a later maintenance cycle.");
        break;
      }
    }

    if (registryRootRef) {
      try {
        await registryRootRef.set(
          {
            version: IMAGE_REGISTRY_VERSION,
            seeded: true,
            seededCount: seeded,
            updatedAtMs: Date.now(),
          },
          { merge: true }
        );
      } catch {
        // non-fatal
      }
    }

    return { skipped: false, seeded, alreadyKnown };
  }

  return {
    isReserved,
    reserve,
    seedFromArticles,
    size: () => localKnown.size,
  };
}

// ---------------------------------------------------------------------------
// Topic-Relevant Zero-Key Licensed Fallbacks (Wikimedia Commons + Openverse)
// ---------------------------------------------------------------------------

const STOP_QUERY_WORDS = new Set([
  "the", "and", "for", "with", "from", "that", "this", "into", "over", "after",
  "about", "using", "their", "your", "have", "will", "just", "more", "than",
  "what", "when", "where", "how", "why", "news", "blog", "report", "says",
  "said", "could", "would", "make", "new", "now", "here", "today", "launch",
  "launches", "launched", "release", "releases", "released", "announces",
  "artificial", "intelligence", "model", "models", "company", "users",
]);

const CATEGORY_FALLBACK_QUERIES = {
  ai: [
    "supercomputer server room data center",
    "humanoid robot research laboratory",
    "neural network scientific visualization",
    "technology conference stage presentation",
  ],
  models: [
    "data center server rack corridor",
    "high performance computing cluster",
    "research laboratory computer workstation",
    "fiber optic cables glowing network",
  ],
  tools: [
    "software developer workstation monitor code",
    "modern laptop desk minimal office",
    "computer keyboard closeup programming",
    "smartphone app interface display",
  ],
  hardware: [
    "silicon wafer microchip semiconductor",
    "computer motherboard processor closeup",
    "graphics card cooling fan hardware",
    "electronic circuit board macro photography",
  ],
  security: [
    "cybersecurity operations center screens",
    "network switch ethernet cables rack",
    "padlock digital security concept hardware",
    "server cabinet datacenter infrastructure",
  ],
  wonder: [
    "deep space nebula telescope photograph",
    "galaxy stars astronomy observatory",
    "earth horizon orbit space station",
    "particle physics accelerator laboratory",
  ],
};

export function extractTopicSearchQueries({ title = "", summary = "", category = "ai" } = {}) {
  const englishTokens = `${title} ${summary}`
    .toLowerCase()
    .replace(/[^a-z0-9\s-]/g, " ")
    .split(/\s+/)
    .filter((w) => w.length >= 3 && !STOP_QUERY_WORDS.has(w) && !/^\d+$/.test(w));

  const uniqueTokens = [...new Set(englishTokens)];
  const queries = [];

  if (uniqueTokens.length >= 2) {
    queries.push(uniqueTokens.slice(0, 3).join(" "));
  }
  if (uniqueTokens.length >= 1) {
    queries.push(`${uniqueTokens[0]} technology`);
  }

  const cat = String(category || "ai").toLowerCase();
  const catPool = CATEGORY_FALLBACK_QUERIES[cat] || CATEGORY_FALLBACK_QUERIES.ai;
  for (const q of catPool) queries.push(q);
  // Secondary cross-category general tech queries if category pool exhausted
  if (cat !== "ai") queries.push("supercomputer data center");
  if (cat !== "hardware") queries.push("semiconductor microchip macro");

  return [...new Set(queries)];
}

async function fetchJson(url, { timeoutMs = 6000, fetchFn = fetch } = {}) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const res = await fetchFn(url, {
      method: "GET",
      signal: controller.signal,
      headers: {
        "User-Agent": USER_AGENT,
        Accept: "application/json",
      },
    });
    if (!res.ok) return null;
    return await res.json();
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

function stripHtmlTags(raw) {
  return String(raw || "").replace(/<[^>]+>/g, " ").replace(/\s+/g, " ").trim();
}

async function searchWikimediaCommons(query, { timeoutMs = 6000, fetchFn = fetch } = {}) {
  const params = new URLSearchParams({
    action: "query",
    format: "json",
    generator: "search",
    gsrnamespace: "6",
    gsrlimit: "18",
    gsrsearch: `${query} filetype:bitmap`,
    prop: "imageinfo",
    iiprop: "url|size|mime|extmetadata",
    iiurlwidth: "1200",
  });
  const data = await fetchJson(`https://commons.wikimedia.org/w/api.php?${params.toString()}`, {
    timeoutMs,
    fetchFn,
  });
  const pages = Object.values(data?.query?.pages || {});
  const out = [];
  for (const page of pages) {
    const title = String(page?.title || "");
    if (!title || BLOCKED_COMMONS_TITLE_RE.test(title)) continue;
    const info = Array.isArray(page?.imageinfo) ? page.imageinfo[0] : null;
    if (!info) continue;
    const mime = String(info.mime || "").toLowerCase();
    if (!/^image\/(?:jpeg|png|webp)$/.test(mime)) continue;
    const width = Number(info.thumbwidth || info.width || 0);
    const height = Number(info.thumbheight || info.height || 0);
    if (width < 600 || height < 320) continue;
    const ratio = width / height;
    if (ratio < 1.1 || ratio > 2.4) continue;

    const url = sanitizeHttpsUrl(info.thumburl || info.url || "");
    if (!url || isBlockedImageCandidate(url, { width, height, alt: title })) continue;

    const meta = info.extmetadata || {};
    const license = stripHtmlTags(meta.LicenseShortName?.value || meta.UsageTerms?.value || "CC (Wikimedia Commons)").slice(0, 80);
    const artist = stripHtmlTags(meta.Artist?.value || "").slice(0, 80);
    const credit = artist ? `${artist} · Wikimedia Commons` : "Wikimedia Commons";
    const providerKey = `wm:${page.pageid || title}`;
    out.push({
      url,
      key: providerKey,
      urlKey: normalizeImageUrlKey(url),
      identity: imageIdentityForKey(providerKey),
      provider: "wikimedia",
      credit,
      license,
      width,
      height,
    });
  }
  return out;
}

async function searchOpenverse(query, { timeoutMs = 6000, fetchFn = fetch } = {}) {
  const params = new URLSearchParams({
    q: query,
    license_type: "commercial,modification",
    page_size: "20",
    aspect_ratio: "wide",
  });
  const data = await fetchJson(`https://api.openverse.org/v1/images/?${params.toString()}`, {
    timeoutMs,
    fetchFn,
  });
  const results = Array.isArray(data?.results) ? data.results : [];
  const out = [];
  for (const item of results) {
    const id = String(item?.id || "").trim();
    const title = String(item?.title || "");
    if (!id || BLOCKED_COMMONS_TITLE_RE.test(title)) continue;
    const width = Number(item?.width || 0);
    const height = Number(item?.height || 0);
    if ((width > 0 && width < 600) || (height > 0 && height < 320)) continue;
    if (width > 0 && height > 0) {
      const ratio = width / height;
      if (ratio < 1.1 || ratio > 2.4) continue;
    }

    const url = sanitizeHttpsUrl(item?.url || item?.thumbnail || "");
    if (!url || isBlockedImageCandidate(url, { width, height, alt: title })) continue;

    const licenseCode = String(item?.license || "cc").toUpperCase();
    const licenseVer = String(item?.license_version || "").trim();
    const license = `CC ${licenseCode}${licenseVer ? ` ${licenseVer}` : ""} (Openverse)`.replace(/\s+/g, " ").trim().slice(0, 80);
    const creator = String(item?.creator || "").trim().slice(0, 80);
    const sourceLabel = String(item?.source || "Openverse").trim();
    const credit = creator ? `${creator} · ${sourceLabel}` : `Openverse (${sourceLabel})`;
    const providerKey = `ov:${id}`;
    out.push({
      url,
      key: providerKey,
      urlKey: normalizeImageUrlKey(url),
      identity: imageIdentityForKey(providerKey),
      provider: "openverse",
      credit,
      license,
      width,
      height,
    });
  }
  return out;
}

/**
 * Fetches a topic-relevant CC-licensed image from Wikimedia Commons and/or Openverse,
 * atomically reserving its unique provider ID + URL identity in the global registry.
 */
export async function fetchLicensedFallbackImage({
  title = "",
  summary = "",
  category = "ai",
  articleId = "",
  registry,
  usedIdentitiesInRun = new Set(),
  usedKeysInRun = new Set(),
  fetchFn = fetch,
  timeoutMs = 6000,
  preferProvider = "wikimedia",
  probeFn = probeImageMetadata,
} = {}) {
  const queries = extractTopicSearchQueries({ title, summary, category });
  const providerOrder =
    preferProvider === "openverse"
      ? [searchOpenverse, searchWikimediaCommons]
      : [searchWikimediaCommons, searchOpenverse];

  for (const query of queries) {
    for (const searchFn of providerOrder) {
      const candidates = await searchFn(query, { timeoutMs, fetchFn });
      for (const cand of candidates) {
        if (!cand.url || !cand.identity) continue;
        if (usedIdentitiesInRun.has(cand.identity)) continue;
        if (cand.urlKey && usedKeysInRun.has(cand.urlKey)) continue;
        const urlIdentity = cand.urlKey ? imageIdentityForKey(cand.urlKey) : "";
        if (urlIdentity && usedIdentitiesInRun.has(urlIdentity)) continue;

        // A fallback that has never been probed can be a 403/404/AVIF/huge
        // original — exactly the blank-rectangle failure. Probe the exact
        // reader variant we will store, with a browser-like UA in the app.
        const readerVariant = deriveThumbnailUrl(cand.url, 1080, 608);
        const probe = await probeFn(readerVariant, { timeoutMs, fetchFn });
        if (!probe?.ok) continue;
        cand.url = probe.finalUrl || readerVariant;

        if (registry) {
          if (await registry.isReserved(cand.identity)) continue;
          if (urlIdentity && urlIdentity !== cand.identity && await registry.isReserved(urlIdentity)) continue;

          const reserved = await registry.reserve(cand.identity, {
            key: cand.key,
            url: cand.url,
            origin: "fallback",
            provider: cand.provider,
            articleId,
            credit: cand.credit,
            license: cand.license,
          });
          if (!reserved) continue;
          // Also reserve normalized URL hash so another endpoint returning same file cannot repeat it
          if (urlIdentity && urlIdentity !== cand.identity) {
            await registry.reserve(urlIdentity, {
              key: cand.urlKey,
              url: cand.url,
              origin: "fallback",
              provider: cand.provider,
              articleId,
              credit: cand.credit,
              license: cand.license,
            });
          }
        }

        usedIdentitiesInRun.add(cand.identity);
        if (urlIdentity) usedIdentitiesInRun.add(urlIdentity);
        if (cand.urlKey) usedKeysInRun.add(cand.urlKey);

        return {
          url: cand.url,
          key: cand.key,
          identity: cand.identity,
          origin: "fallback",
          provider: cand.provider,
          credit: cand.credit,
          license: cand.license,
        };
      }
    }
  }

  return null;
}

// ---------------------------------------------------------------------------
// Complete Allocation (Unique Source First + Distinct Registered Fallback)
// ---------------------------------------------------------------------------

/**
 * Allocates BOTH:
 *  - a globally unique primary image (source image preferred -> same-site -> CC fallback)
 *  - a distinct globally unique `fallbackImageUrl` (for runtime network failure on device)
 */
export async function allocateArticleImages({
  articleId = "",
  title = "",
  summary = "",
  category = "ai",
  sourceName = "",
  sourceCandidates = [],
  registry,
  usedIdentitiesInRun = new Set(),
  usedKeysInRun = new Set(),
  fetchSameSiteCandidatesFn = null,
  probeFn = probeImageMetadata,
  fetchFallbackFn = fetchLicensedFallbackImage,
  fetchFn = fetch,
  timeoutMs = 5000,
} = {}) {
  const tryReserveSourceCandidates = async (candidates) => {
    for (const cand of candidates) {
      const url = unwrapProxyOrRedirectUrl(cand?.url || cand);
      if (!url || isBlockedImageCandidate(url, cand)) continue;
      const key = normalizeImageUrlKey(url);
      if (!key) continue;
      const identity = imageIdentityForKey(key);
      if (usedIdentitiesInRun.has(identity) || usedKeysInRun.has(key)) continue;
      if (registry && await registry.isReserved(identity)) continue;

      const probe = await probeFn(url, { timeoutMs, fetchFn });
      if (!probe?.ok) continue;

      const finalUrl = probe.finalUrl || url;
      const finalKey = normalizeImageUrlKey(finalUrl) || key;
      const finalIdentity = imageIdentityForKey(finalKey);
      if (usedIdentitiesInRun.has(finalIdentity) || usedKeysInRun.has(finalKey)) continue;
      if (registry && finalIdentity !== identity && await registry.isReserved(finalIdentity)) continue;

      const fpIdentity = probe.contentFingerprint ? imageIdentityForKey(probe.contentFingerprint) : "";
      if (fpIdentity) {
        if (usedIdentitiesInRun.has(fpIdentity)) continue;
        if (registry && await registry.isReserved(fpIdentity)) continue;
      }

      const credit = cand?.credit
        ? String(cand.credit).slice(0, 160)
        : sourceName
          ? `תמונה: ${sourceName}`
          : "תמונת מקור";

      if (registry) {
        const reserved = await registry.reserve(finalIdentity, {
          key: finalKey,
          url: finalUrl,
          origin: "source",
          provider: sourceName || "source",
          articleId,
          credit,
          license: "",
        });
        if (!reserved) continue;
        if (fpIdentity) {
          const fpReserved = await registry.reserve(fpIdentity, {
            key: probe.contentFingerprint,
            url: finalUrl,
            origin: "source",
            provider: sourceName || "source",
            articleId,
            credit,
          });
          if (!fpReserved) continue;
        }
      }

      usedIdentitiesInRun.add(identity);
      usedIdentitiesInRun.add(finalIdentity);
      usedKeysInRun.add(key);
      usedKeysInRun.add(finalKey);
      if (fpIdentity) usedIdentitiesInRun.add(fpIdentity);

      return {
        url: finalUrl,
        key: finalKey,
        identity: finalIdentity,
        origin: "source",
        credit,
        license: "",
      };
    }
    return null;
  };

  // Priority 1: source article candidates
  let primary = await tryReserveSourceCandidates(sourceCandidates);

  // Priority 1b: official same-site related page/gallery if article's own images were used/blocked
  if (!primary && typeof fetchSameSiteCandidatesFn === "function") {
    const extraCandidates = await fetchSameSiteCandidatesFn();
    if (Array.isArray(extraCandidates) && extraCandidates.length > 0) {
      primary = await tryReserveSourceCandidates(extraCandidates);
    }
  }

  // Priority 2: topic-relevant zero-key CC fallback (Wikimedia Commons / Openverse)
  if (!primary) {
    primary = await fetchFallbackFn({
      title,
      summary,
      category,
      articleId,
      registry,
      usedIdentitiesInRun,
      usedKeysInRun,
      fetchFn,
      timeoutMs,
      preferProvider: "wikimedia",
      probeFn,
    });
  }

  // Always reserve a DISTINCT unique fallbackImageUrl for runtime image-load failures on device
  let fallback = await fetchFallbackFn({
    title,
    summary,
    category,
    articleId,
    registry,
    usedIdentitiesInRun,
    usedKeysInRun,
    fetchFn,
    timeoutMs,
    preferProvider: primary?.provider === "wikimedia" ? "openverse" : "wikimedia",
    probeFn,
  });
  if (!fallback) {
    // Delivery condition: no article without a distinct fallback. Try the
    // other provider / broader category queries once more before giving up.
    fallback = await fetchFallbackFn({
      title: "",
      summary: "",
      category,
      articleId,
      registry,
      usedIdentitiesInRun,
      usedKeysInRun,
      fetchFn,
      timeoutMs,
      preferProvider: primary?.provider === "openverse" ? "wikimedia" : "openverse",
      probeFn,
    });
  }

  // If primary failed completely (e.g. provider temporarily unreachable), promote fallback
  if (!primary && fallback) {
    primary = fallback;
    fallback = null;
  }

  return {
    imageUrl: primary?.url || "",
    imageThumbnailUrl: primary?.url ? deriveThumbnailUrl(primary.url, 720, 405) : "",
    imageIdentity: primary?.identity || "",
    imageOrigin: primary?.origin || "",
    imageCredit: primary?.credit || "",
    imageLicense: primary?.license || "",
    fallbackImageUrl: fallback?.url || "",
    fallbackImageThumbnailUrl: fallback?.url ? deriveThumbnailUrl(fallback.url, 720, 405) : "",
    fallbackImageIdentity: fallback?.identity || "",
    fallbackImageCredit: fallback?.credit || "",
    fallbackImageLicense: fallback?.license || "",
  };
}

// ---------------------------------------------------------------------------
// Existing Articles Image Remediation (Last 300 + bounded continuation)
// ---------------------------------------------------------------------------

/**
 * Scans articles (newest-first, keeping the first/best occurrence of each identity) and
 * replaces duplicates, legacy generic fallbacks, blocked/missing/broken URLs with unique
 * source candidates or unique registered CC fallback images.
 *
 * Never deletes stories. Never modifies title, summary, bodyMarkdown, or comments.
 */
export async function remediateExistingArticlesImages({
  articles = [],
  registry,
  maxReplacements = 20,
  maxProbes = 12,
  extractCandidatesForArticleFn = null,
  probeFn = probeImageMetadata,
  fetchFallbackFn = fetchLicensedFallbackImage,
  fetchFn = fetch,
  timeoutMs = 5000,
  applyPatchFn = null,
} = {}) {
  const stats = {
    imageAuditChecked: articles.length,
    imageAuditDuplicates: 0,
    imageAuditReplacedSource: 0,
    imageAuditReplacedFallback: 0,
    imageAuditBackfilledMeta: 0,
    imageAuditRemaining: 0,
  };

  const usedIdentities = new Set();
  const usedKeys = new Set();
  let replacementsDone = 0;
  let probesDone = 0;
  const patches = [];

  for (const item of articles) {
    const id = String(item?.id || "");
    const data = item?.data || item || {};
    const curUrl = unwrapProxyOrRedirectUrl(data.imageUrl || "");
    const curKey = curUrl ? normalizeImageUrlKey(curUrl) : "";
    const curIdentity = data.imageIdentity || (curKey ? imageIdentityForKey(curKey) : "");
    const curFallbackUrl = unwrapProxyOrRedirectUrl(data.fallbackImageUrl || "");
    const curFallbackKey = curFallbackUrl ? normalizeImageUrlKey(curFallbackUrl) : "";
    const curFallbackId = data.fallbackImageIdentity || (curFallbackKey ? imageIdentityForKey(curFallbackKey) : "");

    const isLegacy = !curUrl || isLegacyGenericImage(curUrl) || isBlockedImageCandidate(curUrl);
    const isDup = Boolean(curIdentity && usedIdentities.has(curIdentity));
    let isBroken = false;

    if (!isLegacy && !isDup && probesDone < maxProbes && curUrl) {
      probesDone++;
      const probe = await probeFn(curUrl, { timeoutMs, fetchFn });
      if (!probe?.ok) isBroken = true;
    }

    if (isDup) stats.imageAuditDuplicates++;

    const needsPrimaryReplace = isLegacy || isDup || isBroken;
    const needsFallbackBackfill =
      !curFallbackUrl ||
      isLegacyGenericImage(curFallbackUrl) ||
      (curFallbackId && (curFallbackId === curIdentity || usedIdentities.has(curFallbackId)));

    if (!needsPrimaryReplace) {
      // Keep this first/valid occurrence and register it
      if (curIdentity) {
        usedIdentities.add(curIdentity);
        if (curKey) usedKeys.add(curKey);
        if (registry) {
          await registry.reserve(curIdentity, {
            key: curKey || curIdentity,
            url: curUrl,
            origin: data.imageOrigin || "source",
            articleId: id,
            credit: data.imageCredit || "",
            license: data.imageLicense || "",
          });
        }
      }
      if (!needsFallbackBackfill && curFallbackId) {
        usedIdentities.add(curFallbackId);
        if (curFallbackKey) usedKeys.add(curFallbackKey);
      }

      const patch = {};
      const wantedThumb = curUrl ? deriveThumbnailUrl(curUrl, 720, 405) : "";
      if (wantedThumb && data.imageThumbnailUrl !== wantedThumb) {
        patch.imageThumbnailUrl = wantedThumb;
      }
      const wantedFallbackThumb = curFallbackUrl
        ? deriveThumbnailUrl(curFallbackUrl, 720, 405)
        : "";
      if (wantedFallbackThumb && data.fallbackImageThumbnailUrl !== wantedFallbackThumb) {
        patch.fallbackImageThumbnailUrl = wantedFallbackThumb;
      }
      if (!data.imageIdentity && curIdentity) {
        patch.imageIdentity = curIdentity;
        patch.imageOrigin = data.imageOrigin || "source";
      }
      if (needsFallbackBackfill && replacementsDone < maxReplacements) {
        const fb = await fetchFallbackFn({
          title: data.sourceTitle || data.title || "",
          summary: data.summary || "",
          category: data.category || "ai",
          articleId: id,
          registry,
          usedIdentitiesInRun: usedIdentities,
          usedKeysInRun: usedKeys,
          fetchFn,
          timeoutMs,
        });
        if (fb?.url) {
          patch.fallbackImageUrl = fb.url;
          patch.fallbackImageThumbnailUrl = deriveThumbnailUrl(fb.url, 720, 405);
          patch.fallbackImageIdentity = fb.identity;
          patch.fallbackImageCredit = fb.credit;
          patch.fallbackImageLicense = fb.license;
        }
      }
      if (Object.keys(patch).length > 0) {
        stats.imageAuditBackfilledMeta++;
        patches.push({ id, ref: item?.ref, patch });
        if (applyPatchFn) await applyPatchFn(item, patch);
      }
      continue;
    }

    // Needs primary replacement — respect bounded batch quota
    if (replacementsDone >= maxReplacements) {
      stats.imageAuditRemaining++;
      continue;
    }

    let sourceCandidates = [];
    if (typeof extractCandidatesForArticleFn === "function") {
      try {
        sourceCandidates = (await extractCandidatesForArticleFn(data)) || [];
      } catch {
        sourceCandidates = [];
      }
    }

    const allocated = await allocateArticleImages({
      articleId: id,
      title: data.sourceTitle || data.title || "",
      summary: data.summary || "",
      category: data.category || "ai",
      sourceName: data.sourceName || "",
      sourceCandidates,
      registry,
      usedIdentitiesInRun: usedIdentities,
      usedKeysInRun: usedKeys,
      probeFn,
      fetchFallbackFn,
      fetchFn,
      timeoutMs,
    });

    if (allocated.imageUrl) {
      replacementsDone++;
      if (allocated.imageOrigin === "source") stats.imageAuditReplacedSource++;
      else stats.imageAuditReplacedFallback++;

      // STRICT: only touch image metadata fields; NEVER touch title/summary/bodyMarkdown/comments
      const patch = {
        imageUrl: allocated.imageUrl,
        imageThumbnailUrl: allocated.imageThumbnailUrl || deriveThumbnailUrl(allocated.imageUrl, 720, 405),
        imageIdentity: allocated.imageIdentity,
        imageOrigin: allocated.imageOrigin,
        imageCredit: allocated.imageCredit,
        imageLicense: allocated.imageLicense,
        fallbackImageUrl: allocated.fallbackImageUrl,
        fallbackImageThumbnailUrl:
          allocated.fallbackImageThumbnailUrl ||
          deriveThumbnailUrl(allocated.fallbackImageUrl, 720, 405),
        fallbackImageIdentity: allocated.fallbackImageIdentity,
        fallbackImageCredit: allocated.fallbackImageCredit,
        fallbackImageLicense: allocated.fallbackImageLicense,
      };
      patches.push({ id, ref: item?.ref, patch });
      if (applyPatchFn) await applyPatchFn(item, patch);
    } else {
      stats.imageAuditRemaining++;
    }
  }

  return { stats, patches };
}
