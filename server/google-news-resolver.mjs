// Safe Google News wrapper resolution for AI Pulse.
//
// Why: Google News RSS links (news.google.com/rss/articles/CBM...) do not
// embed the publisher URL in the token anymore, and the wrapper page is a
// JavaScript shell with no og:image. Deep image extraction therefore never
// reaches the publisher article, which is the main reason most Google
// News-sourced articles saved with a placeholder instead of a source photo.
//
// What this does, and only this:
//   1. Follow the normal HTTP redirect chain (what any reader's browser
//      does when clicking the link).
//   2. If Google serves an HTML page instead, read publisher URLs Google
//      itself published in that page: <link rel="canonical">, og:url and
//      <meta http-equiv="refresh">.
// It does NOT call undocumented Google endpoints, forge signatures, solve
// CAPTCHAs, log in, or bypass paywalls/robots protections. When Google
// serves only the JS shell, resolution fails honestly with a reason code
// and the article keeps its wrapper URL; direct publisher feeds are the
// durable fix for coverage.

const GOOGLE_HOSTS = new Set(["news.google.com", "www.google.com", "google.com"]);

function isGoogleHost(hostname) {
  const h = String(hostname || "").toLowerCase();
  return GOOGLE_HOSTS.has(h) || h.endsWith(".google.com") || h.endsWith(".gstatic.com");
}

export function isGoogleNewsUrl(raw) {
  try {
    return new URL(String(raw || "")).hostname.toLowerCase() === "news.google.com";
  } catch {
    return false;
  }
}

function cleanCandidate(raw) {
  if (!raw) return "";
  const decoded = String(raw)
    .replace(/&amp;/gi, "&")
    .replace(/\\u003d/gi, "=")
    .replace(/\\u0026/gi, "&")
    .trim();
  try {
    const u = new URL(decoded);
    if (u.protocol === "http:") u.protocol = "https:";
    if (u.protocol !== "https:") return "";
    if (isGoogleHost(u.hostname)) return "";
    // A bare homepage is not the article; it would yield a logo/generic
    // hero and a wrong source link.
    if (u.pathname === "/" || u.pathname === "") return "";
    return u.toString();
  } catch {
    return "";
  }
}

function attr(tag, name) {
  const m = tag.match(new RegExp(`${name}\\s*=\\s*["']([^"']+)["']`, "i"));
  return m ? m[1] : "";
}

/**
 * Extract a publisher article URL from HTML Google itself served for a
 * wrapper link. Returns "" when the page is only the JS shell.
 */
export function extractPublisherUrlFromGoogleNewsHtml(html) {
  const text = String(html || "").slice(0, 512 * 1024);
  if (!text) return "";

  for (const tag of text.match(/<link\b[^>]*>/gi) || []) {
    if (/rel\s*=\s*["'][^"']*canonical/i.test(tag)) {
      const url = cleanCandidate(attr(tag, "href"));
      if (url) return url;
    }
  }
  for (const tag of text.match(/<meta\b[^>]*>/gi) || []) {
    if (/property\s*=\s*["']og:url["']/i.test(tag)) {
      const url = cleanCandidate(attr(tag, "content"));
      if (url) return url;
    }
    if (/http-equiv\s*=\s*["']refresh["']/i.test(tag)) {
      const content = attr(tag, "content");
      const m = content.match(/url\s*=\s*(.+)$/i);
      const url = cleanCandidate(m ? m[1].replace(/^["']|["']$/g, "") : "");
      if (url) return url;
    }
  }
  return "";
}

/**
 * Resolve one Google News wrapper URL.
 * Returns { url, resolved, method, reason } where reason is a stable
 * machine code for health reporting:
 *   not_google_news | http_redirect | html_canonical |
 *   google_js_shell_no_publisher_url | http_<status> | fetch_failed
 */
export async function resolveGoogleNewsUrl(candidateUrl, { fetchImpl = fetch, timeoutMs = 4500, readText = null } = {}) {
  const original = String(candidateUrl || "");
  if (!isGoogleNewsUrl(original)) {
    return { url: original, resolved: false, method: "none", reason: "not_google_news" };
  }
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const res = await fetchImpl(original, {
      method: "GET",
      redirect: "follow",
      signal: controller.signal,
      headers: {
        "User-Agent": "Mozilla/5.0 (compatible; AI-Pulse-Reader/1.0)",
        Accept: "text/html,application/xhtml+xml",
      },
    });
    const finalUrl = cleanCandidate(res.url || "");
    if (finalUrl) {
      try { await res.body?.cancel?.(); } catch { /* ignore */ }
      return { url: finalUrl, resolved: true, method: "http_redirect", reason: "http_redirect" };
    }
    if (!res.ok) {
      try { await res.body?.cancel?.(); } catch { /* ignore */ }
      return { url: original, resolved: false, method: "none", reason: `http_${res.status}` };
    }
    const html = readText ? await readText(res) : await res.text();
    const fromHtml = extractPublisherUrlFromGoogleNewsHtml(html);
    if (fromHtml) {
      return { url: fromHtml, resolved: true, method: "html_canonical", reason: "html_canonical" };
    }
    return { url: original, resolved: false, method: "none", reason: "google_js_shell_no_publisher_url" };
  } catch {
    return { url: original, resolved: false, method: "none", reason: "fetch_failed" };
  } finally {
    clearTimeout(timer);
  }
}
