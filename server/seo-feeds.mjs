#!/usr/bin/env node
/**
 * Generate sitemap.xml + news-sitemap.xml + rss.xml for AI Pulse.
 * Safe server hook: after a news cycle adds articles, export the latest
 * articles (id/title/summary/body/category/image/source/timestamps) to
 * JSON, run this module, redeploy only Hosting XML files, then optionally
 * submit changed URLs to IndexNow. It never reads/writes Firestore itself
 * and needs no secrets; IndexNow key is public by design (key file).
 *
 * This script never touches Firestore. Feed it a JSON export produced by
 * the news server / a deploy job (array, or { "articles": [...] }), e.g.:
 *
 *   node server/seo-feeds.mjs --input articles.json --out .
 *   node server/seo-feeds.mjs --input - --out . --site https://example.com < articles.json
 *
 * Run it at deploy time and after each server run that adds articles,
 * then redeploy Hosting (or upload the two XML files) so the snapshot
 * stays fresh. The committed sitemap.xml/rss.xml are only a basic
 * snapshot (home + newsletter) until this runs on real articles.
 */
import { mkdir, readFile, writeFile } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";

const DEFAULT_SITE = "https://gen-lang-client-0655823956.web.app";
export const STATIC_PATHS = [
  { path: "/", changefreq: "hourly", priority: "1.0" },
  { path: "/category/models", changefreq: "hourly", priority: "0.9" },
  { path: "/category/tools", changefreq: "hourly", priority: "0.9" },
  { path: "/category/ai", changefreq: "hourly", priority: "0.9" },
  { path: "/category/research", changefreq: "daily", priority: "0.8" },
  { path: "/category/hardware", changefreq: "daily", priority: "0.8" },
  { path: "/category/security", changefreq: "daily", priority: "0.8" },
  { path: "/category/wonder", changefreq: "daily", priority: "0.7" },
  { path: "/newsletter", changefreq: "weekly", priority: "0.6" },
  { path: "/about", changefreq: "monthly", priority: "0.5" },
  { path: "/editorial", changefreq: "monthly", priority: "0.5" },
  { path: "/privacy", changefreq: "monthly", priority: "0.4" },
  { path: "/terms", changefreq: "monthly", priority: "0.4" },
  { path: "/accessibility", changefreq: "monthly", priority: "0.4" },
  { path: "/copyright", changefreq: "monthly", priority: "0.4" },
  { path: "/cookies", changefreq: "monthly", priority: "0.3" },
  { path: "/ai-disclosure", changefreq: "monthly", priority: "0.4" },
];
const CATEGORY_LABEL = {
  ai: "בינה מלאכותית",
  models: "מודלים חדשים",
  tools: "כלים חדשים",
  hardware: "מחשבים וחומרה",
  security: "אבטחה",
  wonder: "דברים יפים",
  research: "מחקר",
};
const VALID_ID = /^[A-Za-z0-9_-]{1,128}$/;

export function xmlEscape(value) {
  return String(value ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&apos;");
}

function cleanText(value, max = 300) {
  const text = String(value || "")
    .replace(/!\[[^\]]*\]\([^)]*\)/g, " ")
    .replace(/\[([^\]]+)\]\([^)]*\)/g, "$1")
    .replace(/<[^>]+>/g, " ")
    .replace(/[#>*_`~|-]+/g, " ")
    .replace(/\s+/g, " ")
    .trim();
  return text.length > max ? text.slice(0, max - 1).trimEnd() + "…" : text;
}

function dateMs(article) {
  const raw =
    article.publishedAtMs ?? article.publishedAt ?? article.createdAtMs ?? article.createdAt;
  if (typeof raw === "number" && raw > 0) return raw;
  if (raw && typeof raw.toMillis === "function") return raw.toMillis();
  if (typeof raw === "string") {
    const parsed = Date.parse(raw);
    return Number.isFinite(parsed) ? parsed : 0;
  }
  return 0;
}

function modifiedMs(article) {
  const raw = article.updatedAtMs ?? article.modifiedAtMs ?? article.updatedAt ?? article.modifiedAt;
  if (typeof raw === "number" && raw > 0) return raw;
  if (typeof raw === "string") {
    const parsed = Date.parse(raw);
    return Number.isFinite(parsed) ? parsed : dateMs(article);
  }
  return dateMs(article);
}

export function normalizeArticles(input) {
  const list = Array.isArray(input) ? input : input?.articles;
  if (!Array.isArray(list)) {
    throw new Error("Input must be a JSON array or an object with an articles array");
  }
  const seen = new Set();
  return list
    .filter((a) => a && VALID_ID.test(String(a.id || "")) && cleanText(a.title, 220))
    .filter((a) => {
      if (seen.has(a.id)) return false;
      seen.add(a.id);
      return true;
    })
    .map((a) => ({ ...a, _publishedMs: dateMs(a), _modifiedMs: modifiedMs(a) }))
    .sort((a, b) => b._publishedMs - a._publishedMs);
}

function isoDate(ms) {
  return ms > 0 ? new Date(ms).toISOString().slice(0, 10) : "";
}

function articleImage(article) {
  if (String(article.imageKind || "").toLowerCase() === "illustration") return null;
  const url = String(article.imageUrl || article.imageThumbnailUrl || "").trim();
  if (!url.startsWith("https://")) return null;
  return { url, title: cleanText(article.imageAlt || article.title || "", 220),
    caption: cleanText(article.imageCaption || article.imageCredit || "", 300) };
}

export function buildSitemap(articles, site = DEFAULT_SITE, now = new Date()) {
  const base = site.replace(/\/+$/, "");
  const latest = articles[0]?._modifiedMs || articles[0]?._publishedMs || 0;
  const homeLastmod = latest ? isoDate(latest) : now.toISOString().slice(0, 10);
  const urls = [
    ...STATIC_PATHS.map((u) => ({ loc: base + u.path, lastmod: homeLastmod,
      changefreq: u.changefreq, priority: u.priority })),
    ...articles.slice(0, 5000).map((a, index) => ({
      loc: `${base}/article/${encodeURIComponent(a.id)}`,
      lastmod: isoDate(a._modifiedMs || a._publishedMs),
      changefreq: index < 50 ? "daily" : "weekly",
      priority: index < 20 ? "0.8" : "0.6",
      image: articleImage(a),
    })),
  ];
  const body = urls.map((u) => {
      const image = u.image ? `\n    <image:image>\n      <image:loc>${xmlEscape(u.image.url)}</image:loc>` +
        (u.image.title ? `\n      <image:title>${xmlEscape(u.image.title)}</image:title>` : "") +
        (u.image.caption ? `\n      <image:caption>${xmlEscape(u.image.caption)}</image:caption>` : "") +
        `\n    </image:image>` : "";
      return `  <url>\n    <loc>${xmlEscape(u.loc)}</loc>` +
        (u.lastmod ? `\n    <lastmod>${u.lastmod}</lastmod>` : "") +
        `\n    <changefreq>${u.changefreq}</changefreq>\n    <priority>${u.priority}</priority>${image}\n  </url>`;
    }).join("\n");
  return `<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9" xmlns:image="http://www.google.com/schemas/sitemap-image/1.1">\n${body}\n</urlset>\n`;
}

export function buildNewsSitemap(articles, site = DEFAULT_SITE, now = new Date()) {
  const base = site.replace(/\/+$/, "");
  const cutoff = now.getTime() - 48 * 3600e3;
  const recent = articles.filter((a) => a._publishedMs >= cutoff).slice(0, 1000);
  const body = recent.map((a) => `  <url>
    <loc>${xmlEscape(base + "/article/" + encodeURIComponent(a.id))}</loc>
    <news:news>
      <news:publication>
        <news:name>AI Pulse</news:name>
        <news:language>he</news:language>
      </news:publication>
      <news:publication_date>${new Date(a._publishedMs).toISOString()}</news:publication_date>
      <news:title>${xmlEscape(cleanText(a.title, 220))}</news:title>
    </news:news>
  </url>`).join("\n");
  return `<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9" xmlns:news="http://www.google.com/schemas/sitemap-news/0.9">${body ? "\n" + body + "\n" : "\n"}</urlset>\n`;
}

export function buildIndexNowPayload(urls, site = DEFAULT_SITE, key = "") {
  const base = site.replace(/\/+$/, "");
  const host = new URL(base).hostname;
  const clean = [...new Set((urls || []).map((u) => String(u || "").trim())
    .filter((u) => u.startsWith(base + "/") || u === base))].slice(0, 10000);
  if (!/^[A-Za-z0-9-]{8,128}$/.test(key)) throw new Error("IndexNow key is missing or invalid");
  return { host, key, keyLocation: `${base}/${key}.txt`, urlList: clean };
}

export async function submitIndexNow(urls, { site = DEFAULT_SITE, key = "", fetchImpl = fetch, dryRun = true } = {}) {
  const payload = buildIndexNowPayload(urls, site, key);
  if (!payload.urlList.length) return { dryRun, submitted: 0, payload };
  if (dryRun) return { dryRun: true, submitted: 0, payload };
  const res = await fetchImpl("https://api.indexnow.org/indexnow", {
    method: "POST", headers: { "content-type": "application/json; charset=utf-8" },
    body: JSON.stringify(payload),
  });
  if (![200, 202].includes(res.status)) throw new Error(`IndexNow failed: HTTP ${res.status}`);
  return { dryRun: false, submitted: payload.urlList.length, status: res.status, payload };
}

function enclosure(article) {
  if (String(article.imageKind || "").toLowerCase() === "illustration") return "";
  const url = String(article.imageUrl || "").trim();
  if (!url.startsWith("https://")) return "";
  const ext = url.split(/[?#]/)[0].split(".").pop()?.toLowerCase();
  const type = { jpg: "image/jpeg", jpeg: "image/jpeg", png: "image/png", webp: "image/webp" }[ext];
  return type ? `\n      <enclosure url="${xmlEscape(url)}" type="${type}" />` : "";
}

export function buildRss(articles, site = DEFAULT_SITE, now = new Date()) {
  const base = site.replace(/\/+$/, "");
  const latest = articles.slice(0, 50);
  const lastBuild = latest[0]?._publishedMs
    ? new Date(latest[0]._publishedMs).toUTCString()
    : now.toUTCString();
  const items = latest
    .map((a) => {
      const link = `${base}/article/${encodeURIComponent(a.id)}`;
      const description = cleanText(a.summary || a.bodyMarkdown || a.content || "", 500);
      const full = cleanText([a.summary, a.bodyMarkdown || a.content].filter(Boolean).join("\n\n"), 12000);
      const image = articleImage(a);
      const source = String(a.sourceUrl || "").startsWith("https://") ? a.sourceUrl : "";
      const category = CATEGORY_LABEL[a.category] || cleanText(a.category || "", 60);
      return `    <item>
      <title>${xmlEscape(cleanText(a.title, 220))}</title>
      <link>${xmlEscape(link)}</link>
      <guid isPermaLink="true">${xmlEscape(link)}</guid>
      <description>${xmlEscape(description)}</description>${full ? `\n      <content:encoded><![CDATA[${full.replaceAll("]]>", "]]]]><![CDATA[>")}]]></content:encoded>` : ""}${category ? `\n      <category>${xmlEscape(category)}</category>` : ""}${a._publishedMs ? `\n      <pubDate>${new Date(a._publishedMs).toUTCString()}</pubDate>` : ""}\n      <dc:creator>AI Pulse</dc:creator>${source ? `\n      <source url="${xmlEscape(source)}">${xmlEscape(cleanText(a.sourceName || "מקור הכתבה", 120))}</source>` : ""}${image ? `\n      <media:content url="${xmlEscape(image.url)}" medium="image" />\n      <media:thumbnail url="${xmlEscape(image.url)}" />` : ""}${enclosure(a)}
    </item>`;
    })
    .join("\n");
  return `<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0" xmlns:atom="http://www.w3.org/2005/Atom" xmlns:content="http://purl.org/rss/1.0/modules/content/" xmlns:media="http://search.yahoo.com/mrss/" xmlns:dc="http://purl.org/dc/elements/1.1/">
  <channel>
    <title>AI Pulse — חדשות בינה מלאכותית בעברית</title>
    <link>${xmlEscape(base)}/</link>
    <description>מודלים חדשים, כלי AI, מחקר וטכנולוגיה בעברית ברורה, עם מקור בכל כתבה.</description>
    <language>he-IL</language>
    <lastBuildDate>${lastBuild}</lastBuildDate>
    <ttl>60</ttl>
    <atom:link href="${xmlEscape(base)}/rss.xml" rel="self" type="application/rss+xml" />
    <image>
      <url>${xmlEscape(base)}/apple-touch-icon.png</url>
      <title>AI Pulse</title>
      <link>${xmlEscape(base)}/</link>
    </image>${items ? "\n" + items : ""}
  </channel>
</rss>
`;
}

// One-call generator for deploy/server hooks: real articles in,
// sitemap + news-sitemap + RSS out. No Firestore, no network.
export function buildSeoFeeds({ articles = [], site = DEFAULT_SITE, now = new Date() } = {}) {
  const normalized = normalizeArticles(articles);
  const base = String(site || DEFAULT_SITE).replace(/\/+$/, "");
  return {
    articleCount: normalized.length,
    sitemap: buildSitemap(normalized, base, now),
    newsSitemap: buildNewsSitemap(normalized, base, now),
    rss: buildRss(normalized, base, now),
  };
}

function parseArgs(argv) {
  const args = { input: "", out: ".", site: process.env.SITE_URL || DEFAULT_SITE, indexnowKey: process.env.INDEXNOW_KEY || "", indexnowSubmit: false };
  for (let i = 2; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--input") args.input = argv[++i] || "";
    else if (arg === "--out") args.out = argv[++i] || ".";
    else if (arg === "--site") args.site = argv[++i] || DEFAULT_SITE;
    else if (arg === "--indexnow-key") args.indexnowKey = argv[++i] || "";
    else if (arg === "--indexnow-submit") args.indexnowSubmit = true;
    else if (arg === "--help" || arg === "-h") args.help = true;
    else throw new Error(`Unknown argument: ${arg}`);
  }
  return args;
}

async function readInput(input) {
  if (!input) throw new Error("Missing --input <articles.json|->");
  if (input === "-") {
    const chunks = [];
    for await (const chunk of process.stdin) chunks.push(chunk);
    return Buffer.concat(chunks).toString("utf8");
  }
  return readFile(input, "utf8");
}

export async function main(argv = process.argv) {
  const args = parseArgs(argv);
  if (args.help) {
    console.log("Usage: node server/seo-feeds.mjs --input articles.json --out . [--site https://example.com] [--indexnow-key KEY] [--indexnow-submit]");
    return;
  }
  const site = String(args.site || DEFAULT_SITE).replace(/\/+$/, "");
  if (!/^https:\/\/[^/]+$/.test(site)) throw new Error(`--site must be an https origin, got: ${site}`);
  const articles = normalizeArticles(JSON.parse(await readInput(args.input)));
  await mkdir(args.out, { recursive: true });
  await writeFile(path.join(args.out, "sitemap.xml"), buildSitemap(articles, site));
  await writeFile(path.join(args.out, "news-sitemap.xml"), buildNewsSitemap(articles, site));
  await writeFile(path.join(args.out, "rss.xml"), buildRss(articles, site));
  console.log(`Wrote sitemap.xml + news-sitemap.xml + rss.xml for ${articles.length} article(s) to ${args.out}`);
  if (args.indexnowKey) {
    const changed = [site + "/", ...articles.slice(0, 100).map((a) => `${site}/article/${encodeURIComponent(a.id)}`)];
    const result = await submitIndexNow(changed, { site, key: args.indexnowKey, dryRun: !args.indexnowSubmit });
    console.log(result.dryRun
      ? `IndexNow dry-run: ${result.payload.urlList.length} URL(s), keyLocation ${result.payload.keyLocation}`
      : `IndexNow submitted: ${result.submitted} URL(s), HTTP ${result.status}`);
  }
}

if (process.argv[1] && fileURLToPath(import.meta.url) === path.resolve(process.argv[1])) {
  main().catch((error) => {
    console.error(error.message || error);
    process.exitCode = 1;
  });
}
