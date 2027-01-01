import crypto from "node:crypto";
import {
  assessGeneratedImageQuality,
  GENERATED_IMAGE_LABEL,
} from "./policy-utils.mjs";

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
  /(?:^|[\/._-])(?:logo|logos|favicon|apple-touch-icon|touch-icon|icon|icons|avatar|avatars|headshot|author-photo|profile-pic|sprite|sprites|spacer|blank|transparent|pixel|tracking|tracker|beacon|1x1|2x2|adserver|adsense|advert|advertisement|doubleclick|banner-ad|sponsor|badge|emoji|placeholder|no[-_]?image|default[-_]?image|default[-_]?og|og[-_]?default|fallback|share[-_]?default|site[-_]?logo|brand[-_]?mark|wordmark|watermark|masthead|newsletter|subscribe|promo|promotion|author|profile|headshot|related[-_]?story|generic[-_]?hero|homepage[-_]?hero)(?:$|[\/._-])/i;

const BLOCKED_ALT_OR_CLASS_RE =
  /\b(?:logo|favicon|avatar|icon|sprite|tracking|pixel|spacer|placeholder|advertisement|sponsored|promo|newsletter|subscribe|author[-_ ]photo|author portrait|headshot|profile picture|site[-_ ]brand|brand[-_ ]logo|wordmark|masthead)\b/i;

const BLOCKED_COMMONS_TITLE_RE =
  /\b(?:logo|icon|flag|coat of arms|emblem|seal|map|diagram|chart|graph|signature|autograph|screenshot|text|stamp|coin|badge|symbol|locator|svg|book|archive|manuscript|poster|infographic|leaderboard|newspaper|magazine|street scene|login|error)\b/i;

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

function dedupeAndSortCandidates(candidates, context = null) {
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
      alt: String(c.alt || "").slice(0, 300),
      caption: String(c.caption || "").slice(0, 300),
      title: String(c.title || c.providerTitle || "").slice(0, 300),
      providerTitle: String(c.providerTitle || c.title || "").slice(0, 300),
      description: String(c.description || "").slice(0, 500),
      tags: Array.isArray(c.tags) ? c.tags.map((t) => String(t).slice(0, 60)).slice(0, 20) : [],
      position: Number.isFinite(Number(c.position)) ? Number(c.position) : 999,
      pageUrl: String(c.pageUrl || c.baseUrl || "").slice(0, 500),
      className: String(c.className || "").slice(0, 160),
      credit: String(c.credit || "").slice(0, 160),
      score: scoreImageCandidate({ ...c, url: unwrapped }),
    };
    const prev = byKey.get(key);
    if (!prev || scored.score > prev.score || (scored.width > prev.width && scored.score >= prev.score - 5)) {
      byKey.set(key, scored);
    }
  }
  const ranked = [...byKey.values()];
  if (context) return rankImageCandidatesForArticle(ranked, context);
  return ranked.sort((a, b) => b.score - a.score || b.width - a.width);
}

// ---------------------------------------------------------------------------
// Image relevance: an image is not relevant merely because it is large, is an
// og:image, or came from a category search.  Score the exact-article
// provenance together with entity/keyword evidence in alt, caption, provider
// title/description and the file URL.  Generic category photography is not
// accepted as an article photo; allocation falls back to a clearly labelled
// branded illustration instead of attaching an unrelated picture.
// ---------------------------------------------------------------------------

const KNOWN_IMAGE_ENTITIES = [
  ["openai", ["openai", "open ai", "אופן איי", "אופן־איי"]],
  ["chatgpt", ["chatgpt", "chat gpt", "צ'אט ג'יפיטי", "צאט גיפיטי"]],
  ["google", ["google", "גוגל"]],
  ["deepmind", ["deepmind", "deep mind", "דיפמיינד"]],
  ["gemini", ["gemini", "ג'מיני", "גמיני"]],
  ["anthropic", ["anthropic", "אנתרופיק"]],
  ["claude", ["claude", "קלוד"]],
  ["meta", ["meta", "מטא"]],
  ["llama", ["llama", "לאמה"]],
  ["microsoft", ["microsoft", "מיקרוסופט"]],
  ["copilot", ["copilot", "קופיילוט"]],
  ["nvidia", ["nvidia", "אנבידיה", "אנווידיה"]],
  ["apple", ["apple", "אפל"]],
  ["amazon", ["amazon", "אמזון"]],
  ["tesla", ["tesla", "טסלה"]],
  ["samsung", ["samsung", "סמסונג"]],
  ["intel", ["intel", "אינטל"]],
  ["amd", ["amd"]],
  ["xai", ["xai", "x.ai"]],
  ["grok", ["grok", "גרוק"]],
  ["mistral", ["mistral", "מיסטרל"]],
  ["deepseek", ["deepseek", "deep seek", "דיפסיק"]],
  ["qwen", ["qwen", "קוון"]],
  ["sora", ["sora", "סורה"]],
  ["veo", ["veo", "ויאו"]],
  ["imagen", ["imagen"]],
  ["midjourney", ["midjourney", "מידג'רני"]],
  ["runway", ["runway"]],
  ["perplexity", ["perplexity", "פרפלקסיטי"]],
  ["hugging face", ["hugging face", "huggingface"]],
  ["github", ["github", "גיטהאב"]],
  ["youtube", ["youtube", "יוטיוב"]],
  ["whatsapp", ["whatsapp", "וואטסאפ"]],
  ["telegram", ["telegram", "טלגרם"]],
  ["spacex", ["spacex", "space x"]],
  ["nasa", ["nasa", "נאסא", "נאס\"א"]],
];

const IMAGE_CONTEXT_STOP_WORDS = new Set([
  "the", "and", "for", "with", "from", "that", "this", "into", "over", "after",
  "about", "using", "their", "your", "have", "will", "just", "more", "than",
  "what", "when", "where", "how", "why", "news", "blog", "report", "says",
  "said", "could", "would", "make", "new", "now", "here", "today", "launch",
  "launches", "launched", "release", "releases", "released", "announces",
  "announced", "artificial", "intelligence", "technology", "tech", "company",
  "users", "user", "model", "models", "system", "platform", "feature",
  "features", "update", "version", "first", "could", "image", "photo",
  "של", "את", "על", "עם", "לא", "זה", "זו", "הוא", "היא", "גם", "כי",
  "אבל", "או", "אם", "כל", "יותר", "חדש", "חדשה", "חדשים", "מודל",
  "בינה", "מלאכותית", "טכנולוגיה", "חברה", "משתמשים", "מערכת", "גרסה",
]);

const GENERIC_IMAGE_TOKENS = new Set([
  "default", "generic", "stock", "hero", "banner", "share", "social", "cover",
  "placeholder", "homepage", "home", "site", "brand", "branding", "fallback",
  "thumbnail", "thumb", "featured", "header", "background", "wallpaper",
  "illustration", "concept", "abstract", "technology", "tech", "digital",
  "futuristic", "innovation", "data", "network", "computer", "screen",
]);

const MISMATCH_TOPIC_LEXICON = {
  vehicle: ["car", "cars", "automobile", "vehicle", "sports car", "motorcycle", "truck", "מכונית", "רכב", "אופנוע"],
  food: ["food", "restaurant", "recipe", "burger", "pizza", "coffee", "cooking", "אוכל", "מסעדה", "מתכון"],
  nature: ["forest", "mountain", "beach", "ocean", "sunset", "flower", "wildlife", "יער", "הר", "חוף", "פרח"],
  sports: ["football", "soccer", "basketball", "tennis", "stadium", "athlete", "כדורגל", "כדורסל", "אצטדיון"],
  fashion: ["fashion", "dress", "runway model", "makeup", "אופנה", "שמלה", "איפור"],
  travel: ["travel", "tourism", "hotel", "vacation", "airport", "flight", "טיול", "מלון", "חופשה", "טיסה"],
  animal: ["dog", "cat", "horse", "bird", "elephant", "כלב", "חתול", "סוס", "ציפור"],
  realestate: ["apartment", "real estate", "house for sale", "דירה", "נדלן", "נדל\"ן"],
};


// Entity names that are also ordinary words, places or people's names.
// A single match on one of these is NOT evidence the photo is about the
// company/product: "Xai-Xai street scene" is a town in Mozambique, not xAI;
// "St Claude, Guadeloupe" is a place, not Anthropic's Claude.
const AMBIGUOUS_IMAGE_ENTITIES = new Set([
  "claude", "meta", "apple", "amazon", "llama", "sora", "veo", "runway",
  "grok", "xai", "amd", "intel", "gemini", "copilot", "samsung",
]);

// Scripts that must never appear as baked-in text/metadata on an article
// image for a Hebrew news app (Arabic, CJK, kana, Hangul, Cyrillic, Thai).
// Hebrew and Latin are fine. Detection is on alt/title/caption/URL text;
// there is no OCR, so a photo whose only foreign text is inside the pixels
// with clean metadata can still slip through — see report.
const FOREIGN_SCRIPT_RE =
  /[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF\u4E00-\u9FFF\u3400-\u4DBF\u3040-\u30FF\uAC00-\uD7AF\u0400-\u04FF\u0E00-\u0E7F]/;

// Archival / text-heavy material that Commons/Openverse search returns for
// keyword collisions (1917 book scans, leaderboard photos, login errors).
const ARCHIVAL_OR_TEXT_IMAGE_RE =
  /\b(?:book|archive|manuscript|poster|infographic|leaderboard|newspaper|magazine|street scene|screenshot|login error|error message|transit errors|coat of arms|benchmark\s*[-–]?\s*geograph|ordnance survey)\b|\(\s*(?:1[5-9]\d\d|20[0-2]\d)\s*\)/i;

export function normalizeImageSearchText(raw) {
  let text = decodeHtmlEntities(String(raw || ""));
  try { text = decodeURIComponent(text); } catch { /* keep raw text */ }
  return text
    .replace(/([a-z0-9])([A-Z])/g, "$1 $2")
    .toLowerCase()
    .replace(/[_\-./\\|:+#?&=%()[\]{}'"“”‘’`~!@$^*;,<>]+/g, " ")
    .replace(/\s+/g, " ")
    .trim();
}

function imageTextTokens(raw) {
  return normalizeImageSearchText(raw).split(/\s+/).filter(Boolean);
}

function containsNormalizedPhrase(haystack, phrase) {
  const h = ` ${normalizeImageSearchText(haystack)} `;
  const p = normalizeImageSearchText(phrase);
  return Boolean(p && h.includes(` ${p} `));
}

export function extractArticleImageContext(input = {}) {
  const title = String(input.title || input.sourceTitle || "");
  const translatedTitle = String(input.translatedTitle || input.hebrewTitle || "");
  const summary = String(input.summary || input.rawSnippet || "");
  const allText = `${title} ${translatedTitle} ${summary}`;
  const entities = [];
  for (const [canonical, aliases] of KNOWN_IMAGE_ENTITIES) {
    if (aliases.some((alias) => containsNormalizedPhrase(allText, alias))) {
      entities.push({ canonical, aliases });
    }
  }
  // Capitalized product/company phrases and model-like tokens from the
  // original title are useful when the entity is not in the known list.
  const phraseMatches = title.match(/\b(?:[A-Z][A-Za-z0-9]+(?:[- ][A-Z0-9][A-Za-z0-9]+){0,2}|[A-Za-z]+[- ]?\d+(?:\.\d+)?[A-Za-z]*)\b/g) || [];
  for (const phrase of phraseMatches.slice(0, 8)) {
    const canonical = normalizeImageSearchText(phrase);
    const compact = canonical.replace(/\s+/g, "");
    if (
      canonical.length >= 3 &&
      !IMAGE_CONTEXT_STOP_WORDS.has(canonical) &&
      !entities.some((e) =>
        e.canonical === canonical ||
        e.canonical.replace(/\s+/g, "") === compact ||
        e.aliases.some((alias) => normalizeImageSearchText(alias).replace(/\s+/g, "") === compact)
      )
    ) {
      entities.push({ canonical, aliases: [phrase, canonical] });
    }
  }
  const keywordTokens = imageTextTokens(`${title} ${translatedTitle}`)
    .filter((w) => w.length >= 3 && !IMAGE_CONTEXT_STOP_WORDS.has(w) && !GENERIC_IMAGE_TOKENS.has(w) && !/^\d+$/.test(w));
  const keywords = [...new Set(keywordTokens)].slice(0, 14);
  // Capitalized name tokens from the original title (Elon, Musk, Riemann):
  // two of these in a provider photo title is real corroboration, unlike
  // two generic words (benchmark, science).
  const properKeywords = [...new Set(
    (title.match(/\b[A-Z][a-z]{2,}\b/g) || []).map((w) => w.toLowerCase())
  )].filter((w) => keywords.includes(w));
  return {
    properKeywords,
    title,
    translatedTitle,
    summary,
    category: String(input.category || "ai").toLowerCase(),
    sourceName: String(input.sourceName || ""),
    sourceUrl: String(input.sourceUrl || input.pageUrl || ""),
    entities,
    keywords,
    contextText: allText,
  };
}

function decodeURIComponentSafe(raw) {
  try { return decodeURIComponent(String(raw || "")); } catch { return String(raw || ""); }
}

function candidateUrlText(url) {
  try {
    const u = new URL(url);
    return `${u.hostname} ${decodeURIComponent(u.pathname)}`;
  } catch {
    return String(url || "");
  }
}

function relevanceThresholdForSource(source) {
  const s = String(source || "").toLowerCase();
  if (["og:image", "og:image:secure_url", "twitter:image", "json_ld", "link_image_src"].includes(s)) return 42;
  if (["rss_media_content", "rss_enclosure", "rss_thumbnail"].includes(s)) return 42;
  if (["figure_img", "article_img"].includes(s)) return 48;
  if (["rss_body_img", "body_img"].includes(s)) return 52;
  if (["wikimedia", "openverse", "fallback", "provider"].includes(s)) return 58;
  return 55;
}

export function scoreImageRelevance(candidate = {}, contextInput = {}) {
  const context = contextInput?.entities && contextInput?.keywords
    ? contextInput
    : extractArticleImageContext(contextInput);
  const source = String(candidate.source || candidate.provider || candidate.origin || "").toLowerCase();
  const reasons = [];
  if (source.includes("same_site") || source.includes("related")) {
    return {
      score: 0,
      threshold: relevanceThresholdForSource(source),
      accepted: false,
      reasons: ["other_article_image"],
      matchedEntities: [],
      matchedKeywords: [],
      mismatchTerms: [],
    };
  }

  const provenanceBase = {
    "og:image:secure_url": 44,
    "og:image": 44,
    "twitter:image": 42,
    json_ld: 42,
    link_image_src: 40,
    rss_media_content: 40,
    rss_enclosure: 38,
    rss_thumbnail: 34,
    figure_img: 38,
    article_img: 34,
    rss_body_img: 26,
    body_img: 22,
    wikimedia: 18,
    openverse: 18,
    fallback: 18,
    provider: 18,
  }[source] ?? 16;
  let score = provenanceBase;
  reasons.push(`provenance:${source || "unknown"}`);

  const descriptiveText = [
    candidate.alt,
    candidate.caption,
    candidate.title,
    candidate.providerTitle,
    candidate.description,
    Array.isArray(candidate.tags) ? candidate.tags.join(" ") : "",
  ].filter(Boolean).join(" ");
  const urlText = candidateUrlText(candidate.url || "");
  const candidateText = `${descriptiveText} ${urlText}`;
  const candidateTokens = new Set(imageTextTokens(candidateText));

  const matchedEntities = [];
  for (const entity of context.entities || []) {
    const inDescription = entity.aliases.some((alias) => containsNormalizedPhrase(descriptiveText, alias));
    const inUrl = entity.aliases.some((alias) => containsNormalizedPhrase(urlText, alias));
    if (inDescription || inUrl) {
      matchedEntities.push(entity.canonical);
      score += inDescription ? 30 : 22;
      reasons.push(`entity:${entity.canonical}${inDescription ? ":alt_caption" : ":url"}`);
    }
  }

  const matchedKeywords = (context.keywords || []).filter((w) => candidateTokens.has(w));
  if (matchedKeywords.length) {
    score += Math.min(30, matchedKeywords.length * 12);
    reasons.push(`keywords:${matchedKeywords.slice(0, 5).join(",")}`);
  }

  if (descriptiveText.trim().length >= 18) {
    score += 4;
    reasons.push("descriptive_alt_or_caption");
  }

  const width = Number(candidate.width || 0);
  const height = Number(candidate.height || 0);
  if (width >= 800) score += 5;
  else if (width >= 500) score += 3;
  if (width > 0 && height > 0) {
    const ratio = width / height;
    if (ratio >= 1.2 && ratio <= 2.3) score += 4;
    else if (ratio < 0.75 || ratio > 3.2) score -= 14;
  }
  const position = Number(candidate.position);
  if (Number.isFinite(position) && position >= 0 && position <= 2 && ["figure_img", "article_img"].includes(source)) {
    score += 5;
    reasons.push("early_in_article");
  }

  const urlTokens = new Set(imageTextTokens(urlText));
  const genericHits = [...GENERIC_IMAGE_TOKENS].filter((w) => urlTokens.has(w) || candidateTokens.has(w));
  if (!matchedEntities.length && matchedKeywords.length === 0 && genericHits.length) {
    score -= Math.min(28, 14 + genericHits.length * 5);
    reasons.push(`generic:${genericHits.slice(0, 4).join(",")}`);
  }

  const mismatchTerms = [];
  for (const [topic, terms] of Object.entries(MISMATCH_TOPIC_LEXICON)) {
    const inCandidate = terms.filter((term) => containsNormalizedPhrase(candidateText, term));
    const inContext = terms.some((term) => containsNormalizedPhrase(context.contextText, term));
    if (inCandidate.length && !inContext && !matchedEntities.length) {
      mismatchTerms.push(...inCandidate.slice(0, 2));
      score -= 34;
      reasons.push(`mismatch:${topic}`);
    }
  }

  const titleAltText = [
    candidate.alt, candidate.caption, candidate.title, candidate.providerTitle,
  ].filter(Boolean).join(" ");
  let foreignScriptText = false;
  let archivalOrTextImage = false;
  if (FOREIGN_SCRIPT_RE.test(titleAltText) || FOREIGN_SCRIPT_RE.test(decodeURIComponentSafe(candidate.url || ""))) {
    foreignScriptText = true;
    score = Math.min(score, 10);
    reasons.push("foreign_script_text");
  }
  if (ARCHIVAL_OR_TEXT_IMAGE_RE.test(`${titleAltText} ${urlText}`)) {
    archivalOrTextImage = true;
    if (["wikimedia", "openverse", "fallback", "provider"].includes(source)) {
      score = Math.min(score, 10);
    } else {
      score -= 25;
    }
    reasons.push("archival_or_text_image");
  }

  if (isBlockedImageCandidate(candidate.url || "", candidate)) {
    score = Math.min(score, 5);
    reasons.push("blocked_logo_avatar_ad_or_tiny");
  }

  score = Math.max(0, Math.min(100, Math.round(score)));
  const threshold = relevanceThresholdForSource(source);
  const isProvider = ["wikimedia", "openverse", "fallback", "provider"].includes(source);
  // A provider (Commons/Openverse) photo needs corroboration, not one
  // colliding word: entity + keyword, two entities, three keywords, or
  // two proper-name keywords. An ambiguous entity (Claude/xAI/Meta...)
  // alone never suffices.
  const properMatchedAll = matchedKeywords.filter((w) => (context.properKeywords || []).includes(w));
  // Corroboration keywords exclude the entity's own name and weak generic
  // words: "St Claude ... Code Noir" matches claude+code and is still a
  // place in Guadeloupe, not Anthropic.
  const entityTokens = new Set(
    (context.entities || []).flatMap((e) => e.aliases.flatMap((a) => imageTextTokens(a)))
  );
  const WEAK_KEYWORDS = new Set(["code", "data", "science", "benchmark", "research", "study", "report", "online", "digital", "future", "world", "people", "work"]);
  const corroborationKeywords = matchedKeywords.filter(
    (w) => !entityTokens.has(w) && !WEAK_KEYWORDS.has(w)
  );
  const onlyAmbiguousEntity =
    matchedEntities.length > 0 &&
    matchedEntities.every((e) => AMBIGUOUS_IMAGE_ENTITIES.has(e));
  const corroborated =
    (matchedEntities.length >= 1 && corroborationKeywords.length >= (onlyAmbiguousEntity ? 2 : 1)) ||
    (!onlyAmbiguousEntity && matchedEntities.length >= 1 && matchedKeywords.length >= 2) ||
    matchedEntities.length >= 2 ||
    matchedKeywords.length >= 3 ||
    (matchedKeywords.length >= 2 && matchedKeywords.length >= (context.keywords || []).length) ||
    properMatchedAll.filter((w) => !entityTokens.has(w) && !WEAK_KEYWORDS.has(w)).length >= 2;
  if (properMatchedAll.filter((w) => !entityTokens.has(w) && !WEAK_KEYWORDS.has(w)).length >= 2) {
    score = Math.min(100, score + 8);
    reasons.push("proper_name_corroboration");
  }
  if (matchedKeywords.length >= 2 && matchedKeywords.length >= (context.keywords || []).length) {
    score = Math.min(100, score + 8);
    reasons.push("full_title_keyword_coverage");
  }
  const providerNeedsEvidence = isProvider && !corroborated;
  if (providerNeedsEvidence) reasons.push("provider_needs_corroboration");
  return {
    score,
    threshold,
    accepted: score >= threshold && !providerNeedsEvidence && mismatchTerms.length === 0 &&
      !foreignScriptText && !(archivalOrTextImage && isProvider),
    reasons,
    matchedEntities,
    matchedKeywords,
    mismatchTerms,
    foreignScriptText,
    archivalOrTextImage,
  };
}

export function rankImageCandidatesForArticle(candidates = [], contextInput = {}) {
  const context = extractArticleImageContext(contextInput);
  return (Array.isArray(candidates) ? candidates : [])
    .filter((c) => c?.url)
    .map((candidate) => {
      const relevance = scoreImageRelevance(candidate, context);
      return {
        ...candidate,
        relevanceScore: relevance.score,
        relevanceThreshold: relevance.threshold,
        relevanceAccepted: relevance.accepted,
        relevanceReason: relevance.reasons.join(";"),
        matchedEntities: relevance.matchedEntities,
        matchedKeywords: relevance.matchedKeywords,
      };
    })
    .sort((a, b) =>
      Number(b.relevanceAccepted) - Number(a.relevanceAccepted) ||
      b.relevanceScore - a.relevanceScore ||
      (b.score || 0) - (a.score || 0) ||
      (b.width || 0) - (a.width || 0)
    );
}

export function assessExistingArticleImage(data = {}) {
  const origin = String(data.imageOrigin || "").toLowerCase();
  const kind = String(data.imageKind || "").toLowerCase();
  const url = String(data.imageUrl || "");
  const storedScore = Number(data.imageRelevanceScore);
  const hasStoredScore = Number.isFinite(storedScore) && data.imageRelevanceScore !== undefined && data.imageRelevanceScore !== null && data.imageRelevanceScore !== "";
  if (
    kind === "illustration" || origin === "illustration" ||
    kind === "generated_illustration" || origin === "generated_illustration"
  ) {
    // Labelled illustration (incl. quality-gated generated): valid slot,
    // never a real photo, always waiting for a relevant real photo.
    return {
      suspect: false,
      needsRepair: true,
      score: hasStoredScore ? storedScore : 0,
      reason: "illustration_waiting_for_relevant_photo",
    };
  }
  if (!url || isLegacyGenericImage(url) || isBlockedImageCandidate(url)) {
    return { suspect: true, needsRepair: true, score: 0, reason: "missing_legacy_or_blocked_image" };
  }
  if (hasStoredScore && storedScore < 42) {
    return { suspect: true, needsRepair: true, score: storedScore, reason: data.imageRelevanceReason || "low_relevance_score" };
  }
  const context = extractArticleImageContext({
    title: data.sourceTitle || data.title || "",
    translatedTitle: data.title || "",
    summary: data.summary || "",
    category: data.category || "ai",
    sourceName: data.sourceName || "",
    sourceUrl: data.sourceUrl || "",
  });
  const assessed = scoreImageRelevance({
    url,
    alt: data.imageAlt || "",
    caption: data.imageCaption || "",
    source: data.imageSourceKind || (origin === "fallback" ? "fallback" : "og:image"),
    width: data.imageWidth || 0,
    height: data.imageHeight || 0,
  }, context);
  if ((origin === "fallback" || origin === "wikimedia" || origin === "openverse") && !hasStoredScore) {
    return {
      suspect: true,
      needsRepair: true,
      score: Math.min(assessed.score, 35),
      reason: "legacy_generic_fallback_unverified",
      matchedEntities: assessed.matchedEntities,
      matchedKeywords: assessed.matchedKeywords,
    };
  }
  if (
    !assessed.accepted &&
    (assessed.mismatchTerms.length || assessed.foreignScriptText ||
      (assessed.archivalOrTextImage && (origin === "fallback" || origin === "wikimedia" || origin === "openverse")) ||
      ((origin === "fallback" || origin === "wikimedia" || origin === "openverse") &&
        assessed.reasons.includes("provider_needs_corroboration")))
  ) {
    return {
      suspect: true,
      needsRepair: true,
      score: assessed.score,
      reason: assessed.reasons.join(";"),
      matchedEntities: assessed.matchedEntities,
      matchedKeywords: assessed.matchedKeywords,
    };
  }
  if (!hasStoredScore && assessed.score < 42) {
    return {
      suspect: true,
      needsRepair: true,
      score: assessed.score,
      reason: assessed.reasons.join(";") || "unverified_low_relevance",
      matchedEntities: assessed.matchedEntities,
      matchedKeywords: assessed.matchedKeywords,
    };
  }
  return {
    suspect: false,
    needsRepair: Boolean(data.imageNeedsRepair),
    score: hasStoredScore ? storedScore : assessed.score,
    reason: data.imageRelevanceReason || assessed.reasons.join(";"),
    matchedEntities: assessed.matchedEntities,
    matchedKeywords: assessed.matchedKeywords,
  };
}

export function planExistingImageRepairs(articles = [], candidateMap = {}) {
  return (Array.isArray(articles) ? articles : []).map((item) => {
    const data = item?.data || item || {};
    const id = String(item?.id || data.id || "");
    const assessment = assessExistingArticleImage(data);
    const supplied = candidateMap[id] || data.imageCandidates || [];
    const ranked = rankImageCandidatesForArticle(supplied, {
      title: data.sourceTitle || data.title || "",
      translatedTitle: data.title || "",
      summary: data.summary || "",
      category: data.category || "ai",
      sourceName: data.sourceName || "",
      sourceUrl: data.sourceUrl || "",
    });
    const proposed = ranked.find((c) =>
      c.relevanceAccepted &&
      normalizeImageUrlKey(c.url) !== normalizeImageUrlKey(data.imageUrl || "") &&
      c.relevanceScore > assessment.score
    ) || null;
    return {
      id,
      title: data.title || data.sourceTitle || "",
      sourceUrl: data.sourceUrl || "",
      currentImageUrl: data.imageUrl || "",
      currentOrigin: data.imageOrigin || "",
      suspect: assessment.suspect,
      needsRepair: assessment.needsRepair,
      relevanceScore: assessment.score,
      reason: assessment.reason,
      proposedImageUrl: proposed?.url || "",
      proposedRelevanceScore: proposed?.relevanceScore || 0,
      proposedReason: proposed?.relevanceReason || "",
      action: !assessment.needsRepair
        ? "keep"
        : proposed
          ? "replace_after_admin_approval"
          : "keep_and_mark_needs_repair_no_safe_replacement",
      requiresAdminApproval: Boolean(assessment.needsRepair && proposed),
    };
  }).filter((row) => row.needsRepair || row.suspect);
}


/**
 * Extracts ALL ranked, filtered image candidates from an RSS feed item.
 */
export function extractRssImageCandidates(item, baseUrl = "", context = null) {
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
          title: String(mc?.["media:title"] || ""),
          description: String(mc?.["media:description"] || ""),
          alt: String(mc?.["media:title"] || mc?.["media:description"] || ""),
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
          title: String(mt?.["media:title"] || ""),
          description: String(mt?.["media:description"] || ""),
          alt: String(mt?.["media:title"] || mt?.["media:description"] || ""),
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

  return dedupeAndSortCandidates(raw, context);
}

function collectJsonLdImages(node, out, baseUrl, inArticle = false) {
  if (!node || out.length >= 20) return;
  if (typeof node === "string") {
    if (inArticle) out.push({ url: node, baseUrl, source: "json_ld", baseScore: 86 });
    return;
  }
  if (Array.isArray(node)) {
    for (const item of node) collectJsonLdImages(item, out, baseUrl, inArticle);
    return;
  }
  if (typeof node === "object") {
    const type = String(node["@type"] || "").toLowerCase();
    const isArticle = /(?:newsarticle|article|blogposting|report|liveblogposting)/.test(type);
    const isNonArticleEntity = /(?:organization|person|website|webpage|publisher|author|brand|localbusiness)/.test(type);
    if (isNonArticleEntity && !isArticle) return;
    if (inArticle && (type.includes("imageobject") || (!type && (node.url || node.contentUrl)))) {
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
    const childInArticle = inArticle || isArticle;
    if (childInArticle && node.image) collectJsonLdImages(node.image, out, baseUrl, true);
    if (childInArticle && node.thumbnailUrl) collectJsonLdImages(node.thumbnailUrl, out, baseUrl, true);
    if (Array.isArray(node["@graph"])) {
      for (const g of node["@graph"]) collectJsonLdImages(g, out, baseUrl, inArticle);
    }
    if (Array.isArray(node.mainEntity)) {
      for (const g of node.mainEntity) collectJsonLdImages(g, out, baseUrl, inArticle);
    } else if (node.mainEntity && typeof node.mainEntity === "object") {
      collectJsonLdImages(node.mainEntity, out, baseUrl, inArticle);
    }
  }
}

/**
 * Extracts ranked, deduplicated, strictly filtered image candidates from HTML.
 * Checks og:image:secure_url, og:image, twitter:image, link[rel=image_src],
 * JSON-LD image objects, and body/article/figure <img> (src, srcset largest, data-src, data-lazy-src).
 */
export function extractRankedImageCandidatesFromHtml(html, baseUrl = "", context = null) {
  if (!html || typeof html !== "string") return [];
  const candidates = [];

  // 1. Meta tags (capture og:image dimensions if declared)
  const metaTags = html.match(/<meta\b[^>]*>/gi) || [];
  let ogWidth = 0;
  let ogHeight = 0;
  let ogAlt = "";
  let twitterAlt = "";
  const metaImages = [];

  for (const tag of metaTags) {
    const prop = (getAttr(tag, "property") || getAttr(tag, "name")).toLowerCase();
    const content = getAttr(tag, "content");
    if (!prop || !content) continue;
    if (prop === "og:image:width") ogWidth = Number(content) || ogWidth;
    else if (prop === "og:image:height") ogHeight = Number(content) || ogHeight;
    else if (prop === "og:image:alt") ogAlt = content;
    else if (prop === "twitter:image:alt") twitterAlt = content;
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
      alt: m.source.startsWith("twitter") ? twitterAlt : ogAlt,
      pageUrl: baseUrl,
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

  // 4a. Figure images carry the strongest in-article evidence: caption text.
  const figureBlocks = html.match(/<figure\b[^>]*>[\s\S]*?<\/figure>/gi) || [];
  figureBlocks.slice(0, 24).forEach((block, position) => {
    const imgTag = block.match(/<img\b[^>]*>/i)?.[0] || "";
    if (!imgTag) return;
    const captionRaw = block.match(/<figcaption\b[^>]*>([\s\S]*?)<\/figcaption>/i)?.[1] || "";
    const caption = decodeHtmlEntities(captionRaw.replace(/<[^>]+>/g, " ")).replace(/\s+/g, " ").trim();
    const srcsetBest = pickLargestFromSrcset(
      getAttr(imgTag, "srcset") || getAttr(imgTag, "data-srcset") || getAttr(imgTag, "data-lazy-srcset"),
      baseUrl
    );
    const chosen =
      srcsetBest.url ||
      getAttr(imgTag, "data-src") ||
      getAttr(imgTag, "data-lazy-src") ||
      getAttr(imgTag, "data-original") ||
      getAttr(imgTag, "src");
    if (!chosen) return;
    candidates.push({
      url: chosen,
      baseUrl,
      pageUrl: baseUrl,
      source: "figure_img",
      width: srcsetBest.width || Number(getAttr(imgTag, "width") || 0),
      height: Number(getAttr(imgTag, "height") || 0),
      alt: getAttr(imgTag, "alt"),
      caption,
      className: getAttr(imgTag, "class"),
      position,
      baseScore: 78,
    });
  });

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
    for (const [position, tag] of imgTags.slice(0, 40).entries()) {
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
          caption: getAttr(tag, "data-caption") || getAttr(tag, "title"),
          className,
          position,
          pageUrl: baseUrl,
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
          caption: getAttr(tag, "data-caption") || getAttr(tag, "title"),
          className,
          position,
          pageUrl: baseUrl,
          baseScore: baseScore - 8,
        });
      }
    }
  }

  return dedupeAndSortCandidates(candidates, context);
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
    // Never consume the body; cancel it so a server ignoring the Range
    // header cannot keep downloading a full image in the background.
    try { await res.body?.cancel?.(); } catch { /* ignore */ }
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

export function extractTopicSearchQueries({ title = "", translatedTitle = "", summary = "", category = "ai" } = {}) {
  void category; // Category alone is not evidence that a photograph fits.
  const context = extractArticleImageContext({ title, translatedTitle, summary, category });
  const queries = [];
  const entityNames = context.entities.map((e) => e.canonical).filter(Boolean);
  const specificKeywords = context.keywords.filter(
    (w) => !entityNames.some((entity) => entity.split(" ").includes(w))
  );
  for (const entity of entityNames.slice(0, 3)) {
    if (specificKeywords.length) queries.push(`${entity} ${specificKeywords.slice(0, 2).join(" ")}`);
    // Bare "claude"/"xai"/"meta" searches return places and people with
    // that name; only unambiguous entities may be searched alone.
    if (!AMBIGUOUS_IMAGE_ENTITIES.has(entity)) queries.push(entity);
  }
  if (specificKeywords.length >= 3) queries.push(specificKeywords.slice(0, 3).join(" "));
  else if (specificKeywords.length === 2) queries.push(specificKeywords.join(" "));
  // A single generic word is not a safe photo search.  Allocation will use
  // a labelled illustration rather than a category stock photograph.
  return [...new Set(queries.map((q) => q.trim()).filter(Boolean))].slice(0, 6);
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
    const cleanTitle = title.replace(/^File:/i, "").replace(/\.[a-z0-9]+$/i, "").replace(/[_-]+/g, " ");
    const description = stripHtmlTags(meta.ImageDescription?.value || meta.Categories?.value || "");
    out.push({
      url,
      key: providerKey,
      urlKey: normalizeImageUrlKey(url),
      identity: imageIdentityForKey(providerKey),
      provider: "wikimedia",
      source: "wikimedia",
      title: cleanTitle,
      providerTitle: cleanTitle,
      alt: cleanTitle,
      description,
      caption: description,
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
    const tags = Array.isArray(item?.tags)
      ? item.tags.map((t) => String(t?.name || t || "")).filter(Boolean)
      : [];
    out.push({
      url,
      key: providerKey,
      urlKey: normalizeImageUrlKey(url),
      identity: imageIdentityForKey(providerKey),
      provider: "openverse",
      source: "openverse",
      title,
      providerTitle: title,
      alt: title,
      description: String(item?.description || ""),
      caption: String(item?.description || ""),
      tags,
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
  translatedTitle = "",
  summary = "",
  category = "ai",
  sourceName = "",
  sourceUrl = "",
  articleId = "",
  registry,
  usedIdentitiesInRun = new Set(),
  usedKeysInRun = new Set(),
  fetchFn = fetch,
  timeoutMs = 6000,
  preferProvider = "wikimedia",
  probeFn = probeImageMetadata,
} = {}) {
  const context = extractArticleImageContext({ title, translatedTitle, summary, category, sourceName, sourceUrl });
  const queries = extractTopicSearchQueries({ title, translatedTitle, summary, category });
  const providerOrder =
    preferProvider === "openverse"
      ? [searchOpenverse, searchWikimediaCommons]
      : [searchWikimediaCommons, searchOpenverse];

  for (const query of queries) {
    for (const searchFn of providerOrder) {
      const foundCandidates = await searchFn(query, { timeoutMs, fetchFn });
      const candidates = rankImageCandidatesForArticle(foundCandidates, context)
        .filter((candidate) => candidate.relevanceAccepted);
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
            relevanceScore: cand.relevanceScore,
            relevanceReason: cand.relevanceReason,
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
          kind: "photo",
          provider: cand.provider,
          title: cand.title || cand.providerTitle || "",
          providerTitle: cand.providerTitle || cand.title || "",
          alt: cand.alt || cand.title || "",
          caption: cand.caption || cand.description || "",
          description: cand.description || "",
          tags: cand.tags || [],
          width: cand.width || 0,
          height: cand.height || 0,
          credit: cand.credit,
          license: cand.license,
          relevanceScore: cand.relevanceScore,
          relevanceReason: cand.relevanceReason,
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
 *  - a globally unique primary image in fixed tier order: source photo ->
 *    official photo -> licensed (Wikimedia/Openverse) photo -> generated
 *    illustration ONLY if the strict quality gate accepts it -> clearly
 *    labelled «איור AI Pulse» illustration placeholder.
 *  - a distinct globally unique `fallbackImageUrl` (for runtime network failure on device)
 *
 * No generated-image provider/key is connected here: `generatedCandidates`
 * defaults to empty and may only be fed by a future free-without-card
 * provider (planned: Cloudflare Workers AI Free; never a Gemini key for
 * images — Gemini image generation is not free-tier and can bill).
 */
export async function allocateArticleImages({
  articleId = "",
  title = "",
  translatedTitle = "",
  summary = "",
  category = "ai",
  sourceName = "",
  sourceUrl = "",
  sourceCandidates = [],
  officialCandidates = [],
  generatedCandidates = [],
  registry,
  usedIdentitiesInRun = new Set(),
  usedKeysInRun = new Set(),
  // Deprecated: images from other same-site articles are not evidence for
  // this article and are intentionally never used as its photo.
  fetchSameSiteCandidatesFn = null,
  probeFn = probeImageMetadata,
  fetchFallbackFn = fetchLicensedFallbackImage,
  fetchFn = fetch,
  timeoutMs = 5000,
  // Soft cycle deadline: past it, provider search/probes are skipped and
  // the labelled illustration is used so the article still saves in time.
  deadlineMs = 0,
} = {}) {
  void fetchSameSiteCandidatesFn;
  const pastDeadline = () => deadlineMs > 0 && Date.now() >= deadlineMs;
  const context = extractArticleImageContext({
    title,
    translatedTitle,
    summary,
    category,
    sourceName,
    sourceUrl,
  });

  const decisionStats = { sourceCandidates: (sourceCandidates||[]).length, officialCandidates: (officialCandidates||[]).length, relevanceRejected: 0, blocked: 0, duplicateOrReserved: 0, probeFailed: 0 };
  const tryReserveSourceCandidates = async (candidates, origin = "source") => {
    const allRanked = rankImageCandidatesForArticle(candidates, context);
    decisionStats.relevanceRejected += allRanked.filter((c) => !c.relevanceAccepted).length;
    const ranked = allRanked.filter((candidate) => candidate.relevanceAccepted);
    for (const cand of ranked) {
      if (pastDeadline()) break;
      const url = unwrapProxyOrRedirectUrl(cand?.url || cand);
      if (!url || isBlockedImageCandidate(url, cand)) { decisionStats.blocked++; continue; }
      const key = normalizeImageUrlKey(url);
      if (!key) continue;
      const identity = imageIdentityForKey(key);
      if (usedIdentitiesInRun.has(identity) || usedKeysInRun.has(key)) { decisionStats.duplicateOrReserved++; continue; }
      if (registry && await registry.isReserved(identity)) { decisionStats.duplicateOrReserved++; continue; }

      const probe = await probeFn(url, { timeoutMs, fetchFn });
      if (!probe?.ok) { decisionStats.probeFailed++; continue; }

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
        : origin === "official"
          ? `תמונה רשמית: ${sourceName || "החברה"}`
          : sourceName
            ? `תמונה: ${sourceName}`
            : "תמונת מקור";

      if (registry) {
        const reserved = await registry.reserve(finalIdentity, {
          key: finalKey,
          url: finalUrl,
          origin,
          provider: sourceName || "source",
          articleId,
          credit,
          license: "",
          relevanceScore: cand.relevanceScore,
          relevanceReason: cand.relevanceReason,
        });
        if (!reserved) continue;
        if (fpIdentity) {
          const fpReserved = await registry.reserve(fpIdentity, {
            key: probe.contentFingerprint,
            url: finalUrl,
            origin,
            provider: sourceName || "source",
            articleId,
            credit,
            relevanceScore: cand.relevanceScore,
            relevanceReason: cand.relevanceReason,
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
        origin,
        kind: "photo",
        credit,
        license: "",
        alt: String(cand.alt || "").slice(0, 300),
        caption: String(cand.caption || "").slice(0, 300),
        sourceKind: String(cand.source || "source"),
        relevanceScore: cand.relevanceScore,
        relevanceReason: cand.relevanceReason,
        needsRepair: false,
      };
    }
    return null;
  };

  const reserveIllustration = async (role) => reserveCategoryIllustration({
    articleId,
    title,
    category,
    role,
    registry,
    usedIdentitiesInRun,
  });
  const relevantProviderImage = async (preferProvider) => {
    if (pastDeadline()) return null;
    const found = await fetchFallbackFn({
      title,
      translatedTitle,
      summary,
      category,
      sourceName,
      sourceUrl,
      articleId,
      registry,
      usedIdentitiesInRun,
      usedKeysInRun,
      fetchFn,
      timeoutMs,
      preferProvider,
      probeFn,
    });
    if (!found?.url) return null;
    // Defence in depth for injected/legacy fallback functions: a provider
    // photo still has to prove relevance to this exact article.
    const relevance = scoreImageRelevance({
      ...found,
      source: found.provider || found.origin || "fallback",
      title: found.title || found.providerTitle || "",
      alt: found.alt || found.title || found.providerTitle || "",
      caption: found.caption || found.description || "",
    }, context);
    const score = Number(found.relevanceScore ?? relevance.score);
    if (!relevance.accepted || score < relevance.threshold) return null;
    return {
      ...found,
      kind: "photo",
      alt: String(found.alt || found.title || found.providerTitle || "").slice(0, 300),
      caption: String(found.caption || found.description || "").slice(0, 300),
      sourceKind: String(found.provider || found.origin || "fallback"),
      relevanceScore: score,
      relevanceReason: found.relevanceReason || relevance.reasons.join(";"),
      needsRepair: false,
    };
  };

  // Generated illustration: last resort before the labelled placeholder,
  // and only when the strict quality gate accepts the inspected result.
  // A rejected/unverified candidate is never published; the caller may
  // retry generation at most once (attempt 2) and then must stop.
  const generatedRejections = [];
  const tryReserveGeneratedCandidates = async (candidates) => {
    for (const cand of Array.isArray(candidates) ? candidates : []) {
      const quality = assessGeneratedImageQuality({
        attempt: cand?.attempt || 1,
        signals: cand?.qualitySignals || null,
      });
      if (!quality.accepted) {
        generatedRejections.push({ attempt: quality.attempt, reasons: quality.reasons });
        continue;
      }
      const url = unwrapProxyOrRedirectUrl(cand?.url || "");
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
      if (registry) {
        const reserved = await registry.reserve(finalIdentity, {
          key: finalKey,
          url: finalUrl,
          origin: "generated_illustration",
          provider: String(cand.provider || "generated"),
          articleId,
          credit: GENERATED_IMAGE_LABEL,
          license: "",
          relevanceScore: 0,
          relevanceReason: "generated_illustration_quality_gate_accepted",
        });
        if (!reserved) continue;
      }
      usedIdentitiesInRun.add(identity);
      usedIdentitiesInRun.add(finalIdentity);
      usedKeysInRun.add(key);
      usedKeysInRun.add(finalKey);
      return {
        url: finalUrl,
        key: finalKey,
        identity: finalIdentity,
        origin: "generated_illustration",
        kind: "generated_illustration",
        credit: GENERATED_IMAGE_LABEL,
        label: GENERATED_IMAGE_LABEL,
        license: "",
        alt: `${GENERATED_IMAGE_LABEL} בנושא הכתבה`,
        caption: GENERATED_IMAGE_LABEL,
        sourceKind: "generated_illustration",
        relevanceScore: 0,
        relevanceReason: "generated_illustration_quality_gate_accepted",
        needsRepair: true,
        isGenerated: true,
        model: String(cand.model || ""),
        qualityGate: {
          version: 1,
          accepted: true,
          attempts: quality.attempt,
          reasons: [],
        },
      };
    }
    return null;
  };

  // Priority 1: a relevant photo from the exact source article.
  // Priority 2: a relevant official photo (company/organization source).
  // Priority 3: a relevant licensed photo matching entities/exact topic.
  // Priority 4: a quality-gated generated illustration, labelled.
  // Priority 5: a clearly labelled unique category illustration.  A generic
  // category photograph is never promoted to look like the article photo.
  let primary = await tryReserveSourceCandidates(sourceCandidates, "source");
  if (!primary) primary = await tryReserveSourceCandidates(officialCandidates, "official");
  if (!primary) primary = await relevantProviderImage("wikimedia");
  if (!primary) primary = await tryReserveGeneratedCandidates(generatedCandidates);
  if (!primary) primary = await reserveIllustration("primary");

  // Distinct runtime fallback: another relevant photo if one exists,
  // otherwise a distinct illustration seed.  Never a generic stock photo.
  let fallback = await relevantProviderImage(primary?.provider === "wikimedia" ? "openverse" : "wikimedia");
  if (!fallback) fallback = await reserveIllustration("fallback");

  const describe = (image, prefix) => ({
    [`${prefix}Url`]: image?.url || "",
    [`${prefix}ThumbnailUrl`]: image?.url ? deriveThumbnailUrl(image.url, 720, 405) : "",
    [`${prefix}Identity`]: image?.identity || "",
    [`${prefix}Origin`]: image?.origin || "",
    [`${prefix}Kind`]: image?.kind || (image?.url ? "photo" : ""),
    [`${prefix}Credit`]: image?.credit || "",
    [`${prefix}License`]: image?.license || "",
    [`${prefix}Alt`]: image?.alt || "",
    [`${prefix}Caption`]: image?.caption || "",
    [`${prefix}SourceKind`]: image?.sourceKind || "",
    [`${prefix}RelevanceScore`]: Number(image?.relevanceScore || 0),
    [`${prefix}RelevanceReason`]: image?.relevanceReason || "",
    [`${prefix}NeedsRepair`]: Boolean(image?.needsRepair),
    [`${prefix}Label`]:
      image?.label ||
      (image?.kind === "illustration" || image?.kind === "generated_illustration"
        ? GENERATED_IMAGE_LABEL
        : ""),
    [`${prefix}IsGenerated`]: Boolean(image?.isGenerated),
    [`${prefix}QualityGate`]: image?.qualityGate || null,
  });

  const imageDecisionReason = primary?.kind === "photo"
    ? `selected_${primary.origin || "source"}:${primary.sourceKind || ""};score=${Number(primary.relevanceScore||0)}`
    : primary?.kind === "generated_illustration" ? "generated_illustration_quality_gate_accepted"
    : `placeholder_no_safe_image;src=${decisionStats.sourceCandidates};official=${decisionStats.officialCandidates};relevanceRejected=${decisionStats.relevanceRejected};blocked=${decisionStats.blocked};duplicateOrReserved=${decisionStats.duplicateOrReserved};probeFailed=${decisionStats.probeFailed};generatedRejected=${generatedRejections.length}`;
  return {
    imageDecisionReason,
    ...describe(primary, "image"),
    ...describe(fallback, "fallbackImage"),
    // Compatibility aliases used by older callers/tests.
    imageNeedsRepair: Boolean(primary?.needsRepair),
    generatedRejections,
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
export async function reserveCategoryIllustration({
  articleId = "",
  title = "",
  category = "ai",
  role = "primary",
  registry = null,
  usedIdentitiesInRun = new Set(),
} = {}) {
  for (let variant = 0; variant < 8; variant++) {
    const seed = `illustration:${articleId || title}:${role}:${category}:${variant}`;
    const identity = imageIdentityForKey(seed);
    if (usedIdentitiesInRun.has(identity)) continue;
    if (registry && await registry.isReserved(identity)) continue;
    if (registry) {
      const reserved = await registry.reserve(identity, {
        key: seed,
        url: "",
        origin: "illustration",
        provider: "ai-pulse",
        articleId,
        credit: GENERATED_IMAGE_LABEL,
        license: "",
        relevanceScore: 0,
        relevanceReason: "category_illustration_no_relevant_photo",
      });
      if (!reserved) return null;
    }
    usedIdentitiesInRun.add(identity);
    return {
      url: "",
      key: seed,
      identity,
      origin: "illustration",
      kind: "illustration",
      credit: GENERATED_IMAGE_LABEL,
      label: GENERATED_IMAGE_LABEL,
      license: "",
      alt: `${GENERATED_IMAGE_LABEL} בנושא הכתבה`,
      caption: GENERATED_IMAGE_LABEL,
      sourceKind: "category_illustration",
      relevanceScore: 0,
      relevanceReason: "category_illustration_no_relevant_photo",
      needsRepair: true,
    };
  }
  return null;
}

export async function remediateExistingArticlesImages({
  articles = [],
  registry,
  maxReplacements = 20,
  maxFallbackBackfills = 20,
  maxProbes = 12,
  extractCandidatesForArticleFn = null,
  probeFn = probeImageMetadata,
  fetchFallbackFn = fetchLicensedFallbackImage,
  fetchFn = fetch,
  timeoutMs = 5000,
  applyPatchFn = null,
  nowMs = Date.now(),
} = {}) {
  const stats = {
    imageAuditChecked: articles.length,
    imageAuditDuplicates: 0,
    imageAuditReplacedSource: 0,
    imageAuditReplacedFallback: 0,
    imageAuditReplacedIllustration: 0,
    imageAuditSuspectRelevance: 0,
    imageAuditMarkedNeedsRepair: 0,
    imageAuditBackfilledMeta: 0,
    imageAuditRemaining: 0,
  };

  const usedIdentities = new Set();
  const usedKeys = new Set();
  let replacementsDone = 0;
  let fallbackBackfillsDone = 0;
  let probesDone = 0;
  const patches = [];
  const repairRetryMs = 7 * 24 * 60 * 60 * 1000;

  const imagePatchFields = (allocated, prefix) => ({
    [`${prefix}Url`]: allocated[`${prefix}Url`] || "",
    [`${prefix}ThumbnailUrl`]: allocated[`${prefix}ThumbnailUrl`] || "",
    [`${prefix}Identity`]: allocated[`${prefix}Identity`] || "",
    [`${prefix}Origin`]: allocated[`${prefix}Origin`] || "",
    [`${prefix}Kind`]: allocated[`${prefix}Kind`] || "",
    [`${prefix}Credit`]: allocated[`${prefix}Credit`] || "",
    [`${prefix}License`]: allocated[`${prefix}License`] || "",
    [`${prefix}Alt`]: allocated[`${prefix}Alt`] || "",
    [`${prefix}Caption`]: allocated[`${prefix}Caption`] || "",
    [`${prefix}SourceKind`]: allocated[`${prefix}SourceKind`] || "",
    [`${prefix}RelevanceScore`]: Number(allocated[`${prefix}RelevanceScore`] || 0),
    [`${prefix}RelevanceReason`]: allocated[`${prefix}RelevanceReason`] || "",
    [`${prefix}NeedsRepair`]: Boolean(allocated[`${prefix}NeedsRepair`]),
    [`${prefix}Label`]: allocated[`${prefix}Label`] || "",
    [`${prefix}IsGenerated`]: Boolean(allocated[`${prefix}IsGenerated`]),
    [`${prefix}QualityGate`]: allocated[`${prefix}QualityGate`] || null,
  });

  for (const item of articles) {
    const id = String(item?.id || "");
    const data = item?.data || item || {};
    const curUrl = unwrapProxyOrRedirectUrl(data.imageUrl || "");
    const curKey = curUrl ? normalizeImageUrlKey(curUrl) : "";
    const curIdentity = data.imageIdentity || (curKey ? imageIdentityForKey(curKey) : "");
    const curFallbackUrl = unwrapProxyOrRedirectUrl(data.fallbackImageUrl || "");
    const curFallbackKey = curFallbackUrl ? normalizeImageUrlKey(curFallbackUrl) : "";
    const curFallbackId = data.fallbackImageIdentity || (curFallbackKey ? imageIdentityForKey(curFallbackKey) : "");
    const assessment = assessExistingArticleImage(data);
    const fallbackAssessment = assessExistingArticleImage({
      ...data,
      imageUrl: data.fallbackImageUrl || "",
      imageOrigin: data.fallbackImageOrigin || (data.fallbackImageUrl ? "fallback" : ""),
      imageKind: data.fallbackImageKind || "",
      imageAlt: data.fallbackImageAlt || "",
      imageCaption: data.fallbackImageCaption || "",
      imageSourceKind: data.fallbackImageSourceKind || "",
      imageRelevanceScore: data.fallbackImageRelevanceScore,
      imageRelevanceReason: data.fallbackImageRelevanceReason || "",
    });

    const isIllustration =
      data.imageKind === "illustration" || data.imageOrigin === "illustration" ||
      data.imageKind === "generated_illustration" || data.imageOrigin === "generated_illustration";
    const isLegacy = !isIllustration && (!curUrl || isLegacyGenericImage(curUrl) || isBlockedImageCandidate(curUrl));
    const isDup = Boolean(curIdentity && usedIdentities.has(curIdentity));
    let isBroken = false;
    if (!isIllustration && !isLegacy && !isDup && probesDone < maxProbes && curUrl) {
      probesDone++;
      const probe = await probeFn(curUrl, { timeoutMs, fetchFn });
      if (!probe?.ok) isBroken = true;
    }
    if (isDup) stats.imageAuditDuplicates++;
    if (assessment.suspect) stats.imageAuditSuspectRelevance++;

    const hardReplace = isLegacy || isDup || isBroken;
    const recentlyChecked = Number(data.imageRepairCheckedAt || 0) > nowMs - repairRetryMs;
    const relevanceRepairDue = assessment.needsRepair && !recentlyChecked;
    const needsFallbackReplace =
      (!curFallbackUrl && data.fallbackImageKind !== "illustration" && data.fallbackImageOrigin !== "illustration") ||
      isLegacyGenericImage(curFallbackUrl) ||
      Boolean(curFallbackId && (curFallbackId === curIdentity || usedIdentities.has(curFallbackId))) ||
      fallbackAssessment.suspect;

    if (!hardReplace && !relevanceRepairDue) {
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
            relevanceScore: assessment.score,
            relevanceReason: assessment.reason,
          });
        }
      }
      if (!needsFallbackReplace && curFallbackId) {
        usedIdentities.add(curFallbackId);
        if (curFallbackKey) usedKeys.add(curFallbackKey);
      }

      const patch = {};
      const wantedThumb = curUrl ? deriveThumbnailUrl(curUrl, 720, 405) : "";
      if (wantedThumb && data.imageThumbnailUrl !== wantedThumb) patch.imageThumbnailUrl = wantedThumb;
      const wantedFallbackThumb = curFallbackUrl ? deriveThumbnailUrl(curFallbackUrl, 720, 405) : "";
      if (wantedFallbackThumb && data.fallbackImageThumbnailUrl !== wantedFallbackThumb) {
        patch.fallbackImageThumbnailUrl = wantedFallbackThumb;
      }
      if (!data.imageIdentity && curIdentity) {
        patch.imageIdentity = curIdentity;
        patch.imageOrigin = data.imageOrigin || "source";
      }
      if (data.imageRelevanceScore === undefined || data.imageRelevanceScore === null) {
        patch.imageRelevanceScore = assessment.score;
        patch.imageRelevanceReason = assessment.reason;
        patch.imageNeedsRepair = Boolean(assessment.needsRepair);
        if (assessment.needsRepair) patch.imageRepairCheckedAt = nowMs;
      }
      if (needsFallbackReplace && fallbackBackfillsDone < maxFallbackBackfills) {
        const context = extractArticleImageContext({
          title: data.sourceTitle || data.title || "",
          translatedTitle: data.title || "",
          summary: data.summary || "",
          category: data.category || "ai",
          sourceName: data.sourceName || "",
          sourceUrl: data.sourceUrl || "",
        });
        let fb = await fetchFallbackFn({
          title: data.sourceTitle || data.title || "",
          translatedTitle: data.title || "",
          summary: data.summary || "",
          category: data.category || "ai",
          sourceName: data.sourceName || "",
          sourceUrl: data.sourceUrl || "",
          articleId: id,
          registry,
          usedIdentitiesInRun: usedIdentities,
          usedKeysInRun: usedKeys,
          fetchFn,
          timeoutMs,
          probeFn,
        });
        if (fb?.url) {
          const relevance = scoreImageRelevance({
            ...fb,
            source: fb.provider || fb.origin || "fallback",
            title: fb.title || fb.providerTitle || "",
            alt: fb.alt || fb.title || fb.providerTitle || "",
            caption: fb.caption || fb.description || "",
          }, context);
          if (!relevance.accepted) fb = null;
          else {
            fb = {
              ...fb,
              kind: "photo",
              alt: fb.alt || fb.title || "",
              caption: fb.caption || fb.description || "",
              sourceKind: fb.provider || fb.origin || "fallback",
              relevanceScore: Number(fb.relevanceScore ?? relevance.score),
              relevanceReason: fb.relevanceReason || relevance.reasons.join(";"),
              needsRepair: false,
            };
          }
        }
        if (!fb) {
          fb = await reserveCategoryIllustration({
            articleId: id,
            title: data.title || data.sourceTitle || "",
            category: data.category || "ai",
            role: "fallback",
            registry,
            usedIdentitiesInRun: usedIdentities,
          });
        }
        if (fb) {
          fallbackBackfillsDone++;
          Object.assign(patch, imagePatchFields({
            fallbackImageUrl: fb.url || "",
            fallbackImageThumbnailUrl: fb.url ? deriveThumbnailUrl(fb.url, 720, 405) : "",
            fallbackImageIdentity: fb.identity,
            fallbackImageOrigin: fb.origin || "fallback",
            fallbackImageKind: fb.kind || "photo",
            fallbackImageCredit: fb.credit || "",
            fallbackImageLicense: fb.license || "",
            fallbackImageAlt: fb.alt || "",
            fallbackImageCaption: fb.caption || "",
            fallbackImageSourceKind: fb.sourceKind || fb.provider || "fallback",
            fallbackImageRelevanceScore: Number(fb.relevanceScore || 0),
            fallbackImageRelevanceReason: fb.relevanceReason || "",
            fallbackImageNeedsRepair: Boolean(fb.needsRepair),
          }, "fallbackImage"));
          if (fb.identity) usedIdentities.add(fb.identity);
        }
      }
      if (Object.keys(patch).length > 0) {
        stats.imageAuditBackfilledMeta++;
        if (patch.imageNeedsRepair) stats.imageAuditMarkedNeedsRepair++;
        patches.push({ id, ref: item?.ref, patch });
        if (applyPatchFn) await applyPatchFn(item, patch);
      }
      continue;
    }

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

    // For a merely suspect photo, do not let the current identity block a
    // better exact-source candidate, but also do not swap it for an
    // illustration or generic provider photo.
    const allocationUsedIdentities = new Set(usedIdentities);
    const allocationUsedKeys = new Set(usedKeys);
    if (!hardReplace && curIdentity) {
      allocationUsedIdentities.delete(curIdentity);
      if (curKey) allocationUsedKeys.delete(curKey);
    }
    const allocated = await allocateArticleImages({
      articleId: id,
      title: data.sourceTitle || data.title || "",
      translatedTitle: data.title || "",
      summary: data.summary || "",
      category: data.category || "ai",
      sourceName: data.sourceName || "",
      sourceUrl: data.sourceUrl || "",
      sourceCandidates,
      registry,
      usedIdentitiesInRun: allocationUsedIdentities,
      usedKeysInRun: allocationUsedKeys,
      probeFn,
      fetchFallbackFn,
      fetchFn,
      timeoutMs,
    });

    const allocatedIsBetterPhoto =
      allocated.imageKind === "photo" &&
      allocated.imageUrl &&
      allocated.imageIdentity !== curIdentity &&
      Number(allocated.imageRelevanceScore || 0) > assessment.score;

    if (hardReplace ? Boolean(allocated.imageIdentity) : allocatedIsBetterPhoto) {
      replacementsDone++;
      if (allocated.imageOrigin === "source") stats.imageAuditReplacedSource++;
      else if (allocated.imageKind === "illustration") stats.imageAuditReplacedIllustration++;
      else stats.imageAuditReplacedFallback++;

      const patch = {
        ...imagePatchFields(allocated, "image"),
        ...imagePatchFields(allocated, "fallbackImage"),
        imageRepairCheckedAt: nowMs,
      };
      if (allocated.imageIdentity) usedIdentities.add(allocated.imageIdentity);
      if (allocated.fallbackImageIdentity) usedIdentities.add(allocated.fallbackImageIdentity);
      patches.push({ id, ref: item?.ref, patch });
      if (applyPatchFn) await applyPatchFn(item, patch);
    } else {
      // Keep the existing photo, mark it for a future bounded retry, and
      // never replace it with a less relevant/generic image.
      if (curIdentity) usedIdentities.add(curIdentity);
      if (curKey) usedKeys.add(curKey);
      const patch = {
        imageRelevanceScore: assessment.score,
        imageRelevanceReason: assessment.reason,
        imageNeedsRepair: true,
        imageRepairCheckedAt: nowMs,
      };
      stats.imageAuditMarkedNeedsRepair++;
      stats.imageAuditRemaining++;
      patches.push({ id, ref: item?.ref, patch });
      if (applyPatchFn) await applyPatchFn(item, patch);
    }
  }

  return { stats, patches };
}
