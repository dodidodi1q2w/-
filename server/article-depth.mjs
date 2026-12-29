/**
 * Article depth / completeness engine for AI Pulse.
 *
 * Why this exists: articles could promise an interesting answer in the
 * headline ("asked AI what will replace phones, got a surprising answer")
 * while the body never said what the answer was. The old quality gate only
 * measured word count, headings and generic phrases, so a thin teaser passed.
 *
 * This module is pure (no network, no Firestore) so it is unit-testable:
 *  - extractArticleTextFromHtml: fuller publisher text (JSON-LD Article,
 *    meta, article/main/all paragraphs, quotes, lists, tables, captions).
 *  - mergeSourceTexts: page text must never REPLACE richer RSS full text.
 *  - buildFactCard: central question/promise, explicit answer sentence,
 *    entities, numbers, dates, quotes, key facts, unknowns.
 *  - assessCompleteness: publish gate. A promised answer that is in the
 *    source must appear in the article; a promised answer that is NOT in
 *    the source must not be teased — modest title + "not published" or defer.
 *  - assessExistingArticleDepth: dry-run audit of already-published articles.
 */

const ENTITY_ALIASES = [
  ["OpenAI", ["openai", "אופן־איי־איי"]],
  ["ChatGPT", ["chatgpt", "צ׳אט־ג׳יפיטי", "צ'אטג'יפיטי"]],
  ["Google", ["google", "גוגל"]],
  ["DeepMind", ["deepmind", "דיפמיינד"]],
  ["Gemini", ["gemini", "ג׳מיני", "ג'מיני"]],
  ["Anthropic", ["anthropic", "אנתרופיק"]],
  ["Claude", ["claude", "קלוד"]],
  ["Meta", ["meta", "מטא"]],
  ["Llama", ["llama", "למה"]],
  ["Microsoft", ["microsoft", "מיקרוסופט"]],
  ["Copilot", ["copilot", "קופיילוט"]],
  ["NVIDIA", ["nvidia", "אנבידיה", "אנווידיה"]],
  ["Apple", ["apple", "אפל"]],
  ["iPhone", ["iphone", "אייפון"]],
  ["Amazon", ["amazon", "אמזון"]],
  ["Tesla", ["tesla", "טסלה"]],
  ["Samsung", ["samsung", "סמסונג"]],
  ["Intel", ["intel", "אינטל"]],
  ["AMD", ["amd"]],
  ["xAI", ["xai"]],
  ["Grok", ["grok", "גרוק"]],
  ["Mistral", ["mistral", "מיסטרל"]],
  ["DeepSeek", ["deepseek", "דיפסיק"]],
  ["Qwen", ["qwen"]],
  ["Sora", ["sora", "סורה"]],
  ["Veo", ["veo"]],
  ["Midjourney", ["midjourney", "מידג׳רני"]],
  ["Runway", ["runway", "ראנוויי"]],
  ["Perplexity", ["perplexity", "פרפלקסיטי"]],
  ["Hugging Face", ["hugging face"]],
  ["GitHub", ["github", "גיטהאב"]],
  ["YouTube", ["youtube", "יוטיוב"]],
  ["WhatsApp", ["whatsapp", "וואטסאפ"]],
  ["SpaceX", ["spacex"]],
  ["NASA", ["nasa", "נאס״א", "נאס\"א"]],
  ["Sam Altman", ["sam altman", "סם אלטמן"]],
  ["Elon Musk", ["elon musk", "אילון מאסק"]],
  ["Mark Zuckerberg", ["mark zuckerberg", "מארק צוקרברג"]],
  ["Sundar Pichai", ["sundar pichai", "סונדר פיצ׳אי"]],
  ["smart glasses", ["smart glasses", "ai glasses", "משקפיים חכמים", "משקפי ai", "משקפיים עם ai"]],
  ["wearable", ["wearable", "wearables", "מכשיר לביש", "מכשירים לבישים", "לביש"]],
  ["brain-computer interface", ["brain-computer", "brain computer interface", "neural interface", "ממשק מוח", "שבב מוחי", "שתל מוחי"]],
  ["AI pin", ["ai pin", "סיכת ai", "תג ai"]],
  ["smartwatch", ["smartwatch", "שעון חכם"]],
  ["earbuds", ["earbuds", "אוזניות חכמות"]],
  ["humanoid robot", ["humanoid", "רובוט דמוי אדם", "רובוט הומנואידי"]],
];

export const GENERIC_AI_PHRASES = [
  "בעולם המתפתח", "בעידן הדיגיטלי", "חשוב לציין", "לסיכום", "בנוסף לכך",
  "יתרה מכך", "מהפכני", "פורץ דרך", "משנה את כללי המשחק", "צעד משמעותי קדימה",
  "אין ספק ש", "בסופו של דבר", "כידוע", "לאחרונה,",
  // Found verbatim in live articles (2026-12-30 audit): filler that sounds
  // like a language model, not a newsroom.
  "ממשיכות לייצר כותרות", "מעלה מחדש את השאלות", "לשנות את פני הדברים",
  "פותח את הפתח", "מהלך חדש ובלתי צפוי", "שאלות נוקבות", "ההתרגשות סביב",
  "תשואה מרשימה", "צעד נוסף לעולם", "מעורר מחשבה", "רק הזמן יגיד",
  "נותר לראות", "ימים יגידו", "במרכז הסערה", "גובה מחיר כבד",
];

const VAGUE_TEASER_PHRASES = [
  "תשובה מעניינת", "תשובה מפתיעה", "תשובה מסקרנת", "תשובה לא צפויה",
  "לא תאמינו", "זה משנה הכול", "זה משנה הכל", "מפתיע במיוחד",
  "surprising answer", "interesting answer", "unexpected answer",
  "you won't believe", "you wont believe",
];

const PROMISE_PATTERNS = [
  /\basked (?:an? )?(?:ai|chatgpt|gemini|claude|grok)\b/i,
  /\bwhat will replace\b/i,
  /\bwho will replace\b/i,
  /\bthe answer (?:was|is|might surprise)\b/i,
  /\bhere(?:'s| is) (?:what|why|how)\b/i,
  /\bthis is (?:what|why|how)\b/i,
  /שאל(?:ה|ו)?\s+(?:את\s+)?(?:ה־?)?(?:ai|בינה מלאכותית|צ׳אט|chatgpt|gemini|claude)/i,
  /מי\s+(?:יחליף|תחליף|יחליפו)/,
  /מה\s+(?:יחליף|תחליף|יחליפו)/,
  /התשובה\s+(?:הייתה|היא|הפתיעה|מעניינת|מפתיעה)/,
  /קיבל(?:ה|ו)?\s+תשובה/,
  /זה מה ש(?:הוא|היא|הם|ה־ai|הבינה)/i,
];

const ANSWER_CUES = [
  /\b(?:answered|replied|said|predicted|forecast|believes?|expects?|argued|claimed|told|explained)\b/i,
  /\bwill (?:replace|be replaced|take over|disappear|become)\b/i,
  /\bthe (?:answer|future|replacement) is\b/i,
  /\binstead of (?:phones|smartphones)\b/i,
  /ענה|ענתה|השיב|השיבה|אמר|אמרה|טען|טענה|חזה|צופה|מעריך|הסביר|הסבירה/,
  /התשובה היא|יחליף|תחליף|יוחלף|במקום (?:ה)?(?:נייד|טלפון|סמארטפון)/,
  /לדבריו|לדבריה|לפי התחזית|לדעתו|לדעתה/,
];

const UNKNOWN_PHRASES = [
  "לא פורסם", "לא פורסמה", "עדיין לא ידוע", "לא ידוע עדיין", "לא נמסר",
  "המקור לא", "לא צוין", "טרם פורסם", "not published", "not disclosed",
  "unknown", "did not say", "didn't say",
];

const STOPWORDS = new Set([
  "the", "a", "an", "and", "or", "of", "to", "in", "on", "for", "with", "is", "are",
  "was", "were", "will", "would", "that", "this", "it", "as", "at", "by", "from",
  "what", "who", "how", "why", "when", "asked", "answer", "interesting", "surprising",
  "של", "את", "על", "עם", "הוא", "היא", "הם", "זה", "זו", "לא", "גם", "אבל",
  "כי", "אם", "מה", "מי", "איך", "למה", "מתי", "שאל", "שאלה", "תשובה",
  "מעניינת", "מפתיעה", "יהיה", "תהיה", "אחד", "אחת", "אמר", "אמרה",
]);

export function decodeHtmlEntities(text) {
  return String(text || "")
    .replace(/&#x([0-9a-f]+);/gi, (_, h) => {
      try { return String.fromCodePoint(parseInt(h, 16)); } catch { return " "; }
    })
    .replace(/&#(\d+);/g, (_, d) => {
      try { return String.fromCodePoint(parseInt(d, 10)); } catch { return " "; }
    })
    .replace(/&nbsp;/gi, " ")
    .replace(/&quot;/gi, '"')
    .replace(/&apos;/gi, "'")
    .replace(/&lt;/gi, "<")
    .replace(/&gt;/gi, ">")
    .replace(/&amp;/gi, "&");
}

function stripTags(html) {
  return decodeHtmlEntities(String(html || "").replace(/<[^>]+>/g, " "))
    .replace(/\s+/g, " ")
    .trim();
}

const BOILERPLATE_RE =
  /subscribe|sign in|log in|cookie|advertisement|related (articles|stories)|read more|share this|follow us|all rights reserved|privacy policy|terms of (use|service)|newsletter|הירשמו|התחברו|פרסומת|כתבות נוספות|קראו עוד|שתפו|כל הזכויות שמורות/i;

function blocksFromRegion(region) {
  const cleaned = String(region || "")
    .replace(/<script[\s\S]*?<\/script>/gi, " ")
    .replace(/<style[\s\S]*?<\/style>/gi, " ")
    .replace(/<(nav|header|footer|aside|form|noscript|svg|button|select)[\s\S]*?<\/\1>/gi, " ");
  const blocks = [];
  for (const m of cleaned.matchAll(/<(h1|h2|h3|h4|p|li|blockquote|figcaption|td|th|dt|dd)[^>]*>([\s\S]*?)<\/\1>/gi)) {
    const tag = m[1].toLowerCase();
    const text = stripTags(m[2]);
    if (!text || BOILERPLATE_RE.test(text)) continue;
    // Short blocks still matter when they carry the answer: a quote, a
    // number, a named product, or a heading. The old >=40-char cut dropped
    // exactly those lines.
    const carriesFact = /["“”״]|\d/.test(text) || extractEntities(text).length > 0;
    if (text.length < 25 && !carriesFact && !/^h[1-4]$/.test(tag)) continue;
    if (tag === "blockquote") blocks.push(`> ${text}`);
    else if (/^h[2-4]$/.test(tag)) blocks.push(`## ${text}`);
    else blocks.push(text);
  }
  return blocks;
}

function dedupeBlocks(blocks) {
  const seen = new Set();
  const out = [];
  for (const block of blocks) {
    const text = String(block || "").trim();
    if (!text) continue;
    const key = text.toLowerCase().replace(/\s+/g, " ").slice(0, 180);
    if (seen.has(key)) continue;
    seen.add(key);
    out.push(text);
  }
  return out;
}

/**
 * Fuller publisher text. JSON-LD is limited to Article-like nodes (an
 * Organization description is not the story), meta description is kept as
 * context, and paragraph extraction picks the richest region instead of
 * stopping at the first non-greedy </article>.
 */
export function extractArticleTextFromHtml(html) {
  const source = String(html || "");
  const blocks = [];

  for (const m of source.matchAll(/<script[^>]+type=["']application\/ld\+json["'][^>]*>([\s\S]*?)<\/script>/gi)) {
    try {
      const parsed = JSON.parse(m[1].trim());
      const nodes = Array.isArray(parsed) ? parsed : [parsed, ...(parsed?.["@graph"] || [])];
      for (const node of nodes) {
        const type = String(node?.["@type"] || "");
        const isArticle = /article|news|blogposting|report/i.test(type);
        if (!isArticle && type) continue;
        if (typeof node?.articleBody === "string" && node.articleBody.trim().length > 200) {
          blocks.push(node.articleBody.trim());
        }
        if (typeof node?.description === "string" && node.description.trim().length > 80) {
          blocks.push(node.description.trim());
        }
        const author = Array.isArray(node?.author) ? node.author[0] : node?.author;
        const authorName = typeof author === "string" ? author : author?.name;
        if (authorName) blocks.push(`Author: ${authorName}`);
        if (node?.datePublished) blocks.push(`Published: ${node.datePublished}`);
      }
    } catch { /* malformed JSON-LD */ }
  }

  const metaDesc =
    source.match(/<meta[^>]+(?:property|name)=["'](?:og:description|description|twitter:description)["'][^>]+content=["']([^"']+)["']/i) ||
    source.match(/<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["'](?:og:description|description|twitter:description)["']/i);
  if (metaDesc) blocks.push(decodeHtmlEntities(metaDesc[1]).trim());

  const jsonLdLength = blocks.join("\n\n").length;
  // Always also read paragraphs unless JSON-LD already gave a full body;
  // a 2,500-char teaser must not suppress the real article text.
  if (jsonLdLength < 6000) {
    const regions = [];
    for (const m of source.matchAll(/<article[\s>][\s\S]*?<\/article>/gi)) regions.push(m[0]);
    const main = source.match(/<main[\s>][\s\S]*?<\/main>/i);
    if (main) regions.push(main[0]);
    regions.push(source);
    let best = [];
    for (const region of regions) {
      const candidate = blocksFromRegion(region);
      if (candidate.join("\n\n").length > best.join("\n\n").length) best = candidate;
      if (best.join("\n\n").length > 9000) break;
    }
    blocks.push(...best);
  }

  return dedupeBlocks(blocks).join("\n\n").slice(0, 16000);
}

/**
 * Merge page text with RSS full text. The old code did
 * `pageText || rssText`, so a short paywall teaser from the page replaced a
 * rich content:encoded body and the writer had almost no knowledge.
 */
export function mergeSourceTexts(...texts) {
  const parts = texts.map((t) => String(t || "").trim()).filter(Boolean);
  if (parts.length === 0) return "";
  const longest = [...parts].sort((a, b) => b.length - a.length)[0];
  const blocks = [];
  for (const part of parts) {
    for (const block of part.split(/\n{2,}/)) blocks.push(block.trim());
  }
  const merged = dedupeBlocks(blocks).join("\n\n");
  // If merging only added fragments around the longest text, keep the
  // longest coherent version; otherwise the merged superset wins.
  return (merged.length >= longest.length ? merged : longest).slice(0, 16000);
}

export function countWords(text) {
  return String(text || "").trim().split(/\s+/).filter(Boolean).length;
}

function normalizeForMatch(text) {
  return String(text || "")
    .toLowerCase()
    .replace(/[׳'״"]/g, "")
    .replace(/[-–—]/g, " ")
    .replace(/\s+/g, " ");
}

export function extractEntities(text) {
  const hay = normalizeForMatch(text);
  const found = [];
  for (const [canonical, aliases] of ENTITY_ALIASES) {
    if (aliases.some((a) => hay.includes(normalizeForMatch(a)))) found.push(canonical);
  }
  // Capitalized multi-word names / product-like tokens from the source.
  for (const m of String(text || "").matchAll(/\b[A-Z][A-Za-z0-9]+(?:[ -][A-Z][A-Za-z0-9]+){1,2}\b/g)) {
    const name = m[0].trim();
    if (!/^(The|This|That|With|From|After|Before|Read More|Sign In)$/i.test(name) && !found.includes(name)) {
      found.push(name);
    }
    if (found.length >= 24) break;
  }
  return found.slice(0, 24);
}

export function extractNumbers(text) {
  const out = [];
  const re = /\$?\d[\d,]*(?:\.\d+)?\s*(?:%|אחוז|מיליון|מיליארד|אלף|דולר|שקל|₪|million|billion|trillion|percent|tokens?|parameters?|x\b)?/gi;
  for (const m of String(text || "").matchAll(re)) {
    const value = m[0].trim().replace(/\s+/g, " ");
    const bare = value.replace(/[$,]/g, "");
    if (/^(19|20)\d{2}$/.test(bare)) { out.push(value); continue; }
    if (Number.parseFloat(bare) >= 2 || /[%$₪]|מיליון|מיליארד|million|billion/i.test(value)) {
      out.push(value);
    }
    if (out.length >= 30) break;
  }
  return [...new Set(out)];
}

function splitSentences(text) {
  return String(text || "")
    .replace(/^#{1,4}\s+/gm, "")
    .replace(/^>\s+/gm, "")
    .split(/(?<=[.!?؟])\s+|\n{2,}/)
    .map((s) => s.replace(/\s+/g, " ").trim())
    .filter((s) => s.length >= 25 && s.length <= 600);
}

function contentWords(text) {
  return [...new Set(
    normalizeForMatch(text)
      .split(/[^a-z0-9\u0590-\u05FF]+/i)
      .filter((w) => w.length >= 3 && !STOPWORDS.has(w)),
  )];
}

export function detectPromise(text) {
  const hay = String(text || "");
  return PROMISE_PATTERNS.some((re) => re.test(hay)) ||
    VAGUE_TEASER_PHRASES.some((p) => normalizeForMatch(hay).includes(normalizeForMatch(p)));
}

/**
 * Build the fact card the writer must honour. explicitAnswer is the best
 * source sentence that actually answers the headline promise — ranked by
 * answer cues, entity/number presence and overlap with the title — never a
 * sentence that merely repeats the question/teaser.
 */
export function buildFactCard(item = {}) {
  const title = String(item.rawTitle || item.sourceTitle || item.title || "");
  const snippet = String(item.rawSnippet || item.summary || "");
  const sourceText = mergeSourceTexts(item.articleText, item.rawContentText, snippet);
  const sentences = splitSentences(sourceText);
  const titleWords = new Set(contentWords(`${title} ${snippet}`));
  const promise = detectPromise(`${title} ${snippet}`);

  const scored = sentences.map((sentence) => {
    const words = contentWords(sentence);
    const overlap = words.filter((w) => titleWords.has(w)).length;
    const cues = ANSWER_CUES.filter((re) => re.test(sentence)).length;
    const entities = extractEntities(sentence);
    const numbers = extractNumbers(sentence);
    const isTeaser = VAGUE_TEASER_PHRASES.some(
      (p) => normalizeForMatch(sentence).includes(normalizeForMatch(p)),
    );
    const isQuestionOnly = /\?/.test(sentence) || /\basked\b[^.]*\b(?:what|who|how|why)\b/i.test(sentence) || /שאל[^.]*\b(?:מה|מי|איך|למה)\b/.test(sentence);
    const answerMissing = /cropped|not published|did not publish|full reply|answer was (?:interesting|surprising)|התשובה (?:חתוכה|לא פורסמה)|לא פורסמה התשובה/i.test(sentence);
    let score = overlap * 2 + cues * 6 + entities.length * 3 + numbers.length * 2;
    if (isTeaser) score -= 12;
    if (isQuestionOnly) score -= 18;
    if (answerMissing) score -= 16;
    if (sentence.length > 320) score -= 3;
    return { sentence, score, cues, entities, numbers, answerMissing, isQuestionOnly };
  }).sort((a, b) => b.score - a.score);

  const best = scored[0];
  // A promised answer needs an actual answering sentence (said/answered/
  // will replace/התשובה היא...). A sentence that merely repeats the question
  // with a named AI is not the answer.
  const explicitAnswer =
    best && best.score >= 10 && best.cues > 0 && !best.answerMissing && !best.isQuestionOnly
      ? best.sentence
      : "";

  const quotes = [];
  for (const m of sourceText.matchAll(/[“"]([^“”"]{20,280})[”"]/g)) {
    quotes.push(m[1].trim());
    if (quotes.length >= 5) break;
  }
  for (const line of sourceText.split("\n")) {
    if (line.startsWith("> ") && line.length > 25) quotes.push(line.slice(2).trim());
    if (quotes.length >= 5) break;
  }

  const entities = extractEntities(`${title} ${sourceText}`);
  const numbers = extractNumbers(sourceText);
  const dates = [...new Set(
    [...sourceText.matchAll(/\b(?:20\d{2}-\d{2}-\d{2}|\d{1,2}[./]\d{1,2}[./]20\d{2}|(?:January|February|March|April|May|June|July|August|September|October|November|December)\s+\d{1,2},?\s+20\d{2}|20\d{2})\b/g)]
      .map((m) => m[0]),
  )].slice(0, 8);

  const keyFacts = scored
    .filter((s) => s.score >= 6)
    .slice(0, 8)
    .map((s) => s.sentence);

  const unknowns = [];
  if (promise && !explicitAnswer) {
    unknowns.push("התשובה המפורשת להבטחת הכותרת לא נמצאה בטקסט המקור שחולץ");
  }
  if (sourceText.length < 700) unknowns.push("טקסט המקור קצר/חסום; אין להרחיב בהמצאות");

  return {
    centralQuestion: promise ? title : "",
    promise,
    explicitAnswer,
    answerPresentInSource: Boolean(explicitAnswer),
    who: entities.slice(0, 6),
    entities,
    numbers,
    dates,
    quotes: [...new Set(quotes)].slice(0, 5),
    keyFacts,
    unknowns,
    sourceName: String(item.sourceName || ""),
    sourceUrl: String(item.sourceUrl || ""),
    sourceTextLength: sourceText.length,
    factsCount: keyFacts.length + entities.length + numbers.length + quotes.length,
    materialLevel:
      sourceText.length >= 6000 ? "rich" :
      sourceText.length >= 2500 ? "good" :
      sourceText.length >= 1200 ? "medium" :
      sourceText.length >= 500 ? "thin" : "blocked",
  };
}

function answerKeyTerms(factCard, titleText) {
  if (!factCard?.explicitAnswer) return [];
  const titleWords = new Set(contentWords(titleText));
  const terms = contentWords(factCard.explicitAnswer).filter((w) => !titleWords.has(w));
  const entityTerms = extractEntities(factCard.explicitAnswer)
    .flatMap((e) => contentWords(e));
  return [...new Set([...entityTerms, ...terms])].slice(0, 24);
}

function termPresent(term, normalizedBody) {
  return normalizedBody.includes(normalizeForMatch(term));
}

/**
 * Completeness / publish gate for a drafted article.
 * publishable=false means: do not save it as-is. Rewrite once with the fact
 * card; if it still fails, defer/reject rather than publish a teaser.
 */
export function assessCompleteness(ai = {}, item = {}, factCard = null) {
  const card = factCard || item.factCard || buildFactCard(item);
  const title = String(ai.title || "");
  const summary = String(ai.summary || "");
  const body = String(ai.bodyMarkdown || "");
  const full = `${title}\n${summary}\n${body}`;
  const normalized = normalizeForMatch(full);
  const words = countWords(body.replace(/[#>*_-]/g, " "));
  const headings = (body.match(/^#{2,3}\s/gm) || []).length;
  const genericHits = GENERIC_AI_PHRASES.filter((p) => body.includes(p)).length;
  const reasons = [];
  let score = 100;

  const material = card.sourceTextLength;
  const targetWords = material >= 6000 ? 550 : material >= 2500 ? 380 : material >= 1200 ? 280 : material >= 500 ? 160 : 70;
  if (words < targetWords) {
    const deficit = 1 - words / targetWords;
    score -= Math.round(deficit * 35);
    reasons.push(`גוף קצר מדי ביחס לחומר המקור (${words}/${targetWords} מילים)`);
  }
  if (words >= 300 && headings < 2) {
    score -= 8;
    reasons.push("חסרות כותרות משנה בכתבה ארוכה");
  }
  if (genericHits >= 2) {
    score -= genericHits * 4;
    reasons.push(`קלישאות AI חוזרות (${genericHits})`);
  }

  // Newsroom voice gate (2026-12-30 live audit): every sampled article
  // opened by repeating its summary verbatim and used template headings
  // ("הפרטים", "מה הלאה"). Both read as AI, not as a news network.
  const GENERIC_HEADINGS = ["הפרטים", "הפרטים החשובים", "מה הלאה", "למה זה חשוב",
    "מה עדיין לא ידוע", "מה שעדיין לא ידוע", "מה הוכרז", "איך זה עובד", "למי זה משנה"];
  const headingTexts = [...body.matchAll(/^#{2,3}\s*(.+)$/gm)].map((m) => m[1].trim());
  const genericHeadingHits = headingTexts.filter((h) => GENERIC_HEADINGS.includes(h)).length;
  if (genericHeadingHits >= 2) {
    score -= genericHeadingHits * 6;
    reasons.push(`כותרות משנה גנריות מתבנית (${genericHeadingHits}); חובה כותרות ספציפיות לסיפור`);
  }
  const bodyStart = normalizeForMatch(body.replace(/^#{1,3}.*$/m, "").slice(0, 400));
  const summaryStart = normalizeForMatch(summary).slice(0, 80);
  if (summaryStart.length >= 40 && bodyStart.includes(summaryStart)) {
    score -= 15;
    reasons.push("הפתיחה חוזרת מילה במילה על התקציר; ליד חדשותי נכתב בניסוח אחר ומתחיל בעובדה");
  }

  // Fact coverage: numbers/entities/quotes that exist in the source should
  // survive into the article instead of being translated away.
  const checkableNumbers = card.numbers.slice(0, 10);
  const coveredNumbers = checkableNumbers.filter((n) => {
    const bare = n.replace(/[$,]/g, "").split(/\s/)[0];
    return normalized.includes(normalizeForMatch(bare));
  });
  if (checkableNumbers.length >= 3 && coveredNumbers.length / checkableNumbers.length < 0.5) {
    score -= 18;
    reasons.push(`מספרים מהמקור חסרים בכתבה (${coveredNumbers.length}/${checkableNumbers.length})`);
  }
  const checkableEntities = card.entities.slice(0, 8);
  const coveredEntities = checkableEntities.filter((e) =>
    ENTITY_ALIASES.some(([canonical, aliases]) =>
      canonical === e && aliases.some((a) => termPresent(a, normalized))) ||
    termPresent(e, normalized));
  if (checkableEntities.length >= 3 && coveredEntities.length / checkableEntities.length < 0.5) {
    score -= 14;
    reasons.push(`שמות/ישויות מהמקור חסרים בכתבה (${coveredEntities.length}/${checkableEntities.length})`);
  }
  if (card.quotes.length > 0) {
    const quoteCovered = card.quotes.some((q) => {
      const qWords = contentWords(q).slice(0, 12);
      const hits = qWords.filter((w) => termPresent(w, normalized)).length;
      return qWords.length > 0 && hits / qWords.length >= 0.35;
    });
    if (!quoteCovered) {
      score -= 10;
      reasons.push("ציטוט מרכזי מהמקור לא נשמר בכתבה");
    }
  }

  // Invented numbers: figures in the body that appear nowhere in the source.
  const sourceNumbers = new Set(
    extractNumbers(`${item.rawTitle || ""} ${item.rawSnippet || ""} ${item.articleText || ""} ${item.rawContentText || ""} ${card.explicitAnswer}`)
      .map((n) => n.replace(/[$,]/g, "").split(/\s/)[0]),
  );
  const inventedNumbers = extractNumbers(body)
    .map((n) => n.replace(/[$,]/g, "").split(/\s/)[0])
    .filter((n) => n && !sourceNumbers.has(n) && !/^(19|20)\d{2}$/.test(n));
  if (inventedNumbers.length > 0) {
    score -= Math.min(30, inventedNumbers.length * 12);
    reasons.push(`מספרים בכתבה שלא נמצאו במקור (${[...new Set(inventedNumbers)].slice(0, 4).join(", ")})`);
  }

  // The headline-promise gate — the exact failure Dudi reported.
  let promiseAnswered = true;
  // Reporting the question while honestly saying the answer was not
  // published is a modest title, not a teaser promise.
  const titleStatesUnknown = UNKNOWN_PHRASES.some(
    (p) => normalizeForMatch(`${title} ${summary}`).includes(normalizeForMatch(p)),
  );
  const titleHasVagueTeaser = VAGUE_TEASER_PHRASES.some(
    (p) => normalizeForMatch(title).includes(normalizeForMatch(p)),
  );
  const aiTitlePromises =
    detectPromise(`${title} ${summary}`) && (!titleStatesUnknown || titleHasVagueTeaser);
  if (card.promise && card.answerPresentInSource) {
    const terms = answerKeyTerms(card, `${item.rawTitle || ""} ${title}`);
    const hits = terms.filter((t) => termPresent(t, normalized));
    const entityHit = extractEntities(card.explicitAnswer).some((e) =>
      ENTITY_ALIASES.some(([canonical, aliases]) =>
        canonical === e && aliases.some((a) => termPresent(a, normalized))) ||
      termPresent(e, normalized));
    promiseAnswered = entityHit || hits.length >= 2;
    if (!promiseAnswered) {
      score -= 45;
      reasons.push("הבטחת הכותרת לא נענתה: התשובה המפורשת מהמקור חסרה בכתבה");
    }
  } else if (card.promise && !card.answerPresentInSource) {
    const statesUnknown = UNKNOWN_PHRASES.some((p) => normalized.includes(normalizeForMatch(p)));
    promiseAnswered = !aiTitlePromises && statesUnknown;
    if (aiTitlePromises) {
      score -= 45;
      reasons.push("הכותרת מבטיחה תשובה שאינה בטקסט המקור; חובה כותרת צנועה או דחייה");
    } else if (!statesUnknown) {
      score -= 20;
      reasons.push("התשובה לא במקור ולא נכתב במפורש שהיא לא פורסמה/לא ידועה");
    }
  }

  const vagueHits = VAGUE_TEASER_PHRASES.filter(
    (p) => normalized.includes(normalizeForMatch(p)),
  ).length;
  if (vagueHits > 0 && !promiseAnswered) {
    score -= 12;
    reasons.push("ניסוח טיזר מעורפל בלי התשובה עצמה");
  }

  score = Math.max(0, Math.min(100, score));
  const publishable = promiseAnswered && inventedNumbers.length === 0 && score >= 55;
  return {
    score,
    publishable,
    needsRewrite: !publishable || score < 75,
    reasons,
    promise: card.promise,
    promiseAnswered,
    answerPresentInSource: card.answerPresentInSource,
    words,
    headings,
    genericHits,
    inventedNumbers: [...new Set(inventedNumbers)],
    factsCovered: coveredNumbers.length + coveredEntities.length,
    factsTotal: checkableNumbers.length + checkableEntities.length,
    sourceTextLength: card.sourceTextLength,
    factsCount: card.factsCount,
    materialLevel: card.materialLevel,
  };
}

/**
 * Audit an already-published article from a local export (no source text).
 * Flags thin bodies and promise/teaser headlines with no specific answer
 * terms, entities or numbers in the body.
 */
export function assessExistingArticleDepth(data = {}) {
  const title = String(data.title || "");
  const summary = String(data.summary || "");
  const body = String(data.bodyMarkdown || "");
  const words = countWords(body.replace(/[#>*_-]/g, " "));
  const headings = (body.match(/^#{2,3}\s/gm) || []).length;
  const entities = extractEntities(`${title} ${body}`);
  const numbers = extractNumbers(body);
  const promise = detectPromise(`${title} ${summary} ${data.sourceTitle || ""}`);
  const vague = VAGUE_TEASER_PHRASES.some(
    (p) => normalizeForMatch(`${title} ${summary} ${body}`).includes(normalizeForMatch(p)),
  );
  const statesUnknown = UNKNOWN_PHRASES.some(
    (p) => normalizeForMatch(body).includes(normalizeForMatch(p)),
  );
  const reasons = [];
  let score = 100;
  if (words < 120) { score -= 35; reasons.push(`גוף דל (${words} מילים)`); }
  else if (words < 200) { score -= 16; reasons.push(`גוף קצר (${words} מילים)`); }
  else if (words < 320) { score -= 7; reasons.push(`גוף בינוני (${words} מילים)`); }
  if (words >= 300 && headings < 2) { score -= 8; reasons.push("חסרות כותרות משנה"); }
  if (entities.length === 0 && numbers.length === 0) {
    score -= 20;
    reasons.push("אין שמות/ישויות/מספרים ספציפיים בגוף");
  }
  if (promise && vague && !statesUnknown) {
    score -= 35;
    reasons.push("כותרת/פתיחה מבטיחות תשובה מעניינת בלי לתת אותה");
  } else if (promise && words < 320 && entities.length <= 1) {
    score -= 25;
    reasons.push("הבטחת כותרת עם גוף דל ומעט פרטים ספציפיים");
  }
  if (Number(data.completenessScore || 0) > 0 && Number(data.completenessScore) < 70) {
    score = Math.min(score, Number(data.completenessScore));
    reasons.push(`ציון שלמות שמור נמוך (${data.completenessScore})`);
  }
  score = Math.max(0, Math.min(100, score));
  const suspect = score < 70 || reasons.some((r) => r.includes("מבטיח"));
  return {
    score,
    suspect,
    reasons,
    words,
    headings,
    promise,
    vagueTeaser: vague,
    entities: entities.slice(0, 8),
    numbers: numbers.slice(0, 8),
    action: suspect
      ? "fetch_exact_source_and_rewrite_after_admin_approval"
      : "keep",
  };
}
