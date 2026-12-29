import assert from "node:assert/strict";
import {
  assessCompleteness,
  assessExistingArticleDepth,
  buildFactCard,
  extractArticleTextFromHtml,
  mergeSourceTexts,
} from "./article-depth.mjs";

let passed = 0;
function check(name, fn) {
  fn();
  passed++;
  console.log(`✓ ${name}`);
}

// --- Fixture 1: asked AI what replaces phones, explicit answer in source ---
const phoneItem = {
  sourceName: "Example Tech",
  sourceUrl: "https://example.com/ai-replace-phones",
  rawTitle: "He asked AI what will replace smartphones and got an interesting answer",
  rawSnippet: "A founder asked ChatGPT what will replace smartphones. The answer was surprising.",
  articleText: [
    "Tech founder Daniel Levi asked ChatGPT a simple question: what will replace smartphones in the next decade?",
    "ChatGPT answered that AI smart glasses will replace smartphones, because a camera, microphone and display in front of the eyes can see and hear context without holding a screen.",
    "\"The phone will not disappear overnight, but smart glasses will become the main interface within 7 years,\" ChatGPT said in the conversation Levi published.",
    "Levi said the reasoning focused on hands-free access: directions, translation and messages would appear only when needed, while a wearable pin or earbuds would handle voice input.",
    "The model also warned that battery life, privacy and price remain open problems, and that no company has yet shipped glasses people wear all day.",
  ].join("\n\n"),
};

check("fact card finds the explicit answer, asker, AI and quote", () => {
  const card = buildFactCard(phoneItem);
  assert.equal(card.promise, true);
  assert.equal(card.answerPresentInSource, true);
  assert.match(card.explicitAnswer, /smart glasses/i);
  assert.ok(card.entities.includes("ChatGPT"));
  assert.ok(card.entities.includes("smart glasses"));
  assert.ok(card.quotes.length >= 1);
  assert.ok(card.numbers.some((n) => n.includes("7")));
});

check("BEFORE: teaser draft that never says the answer is rejected", () => {
  const before = {
    title: "שאל את ה־AI מה יחליף את הניידים וקיבל תשובה מעניינת",
    summary: "מייסד טכנולוגיה שאל בינה מלאכותית מה יחליף את הטלפונים החכמים, והתשובה שקיבל הייתה מפתיעה במיוחד.",
    bodyMarkdown: [
      "מייסד בתחום הטכנולוגיה החליט לשאול מערכת בינה מלאכותית שאלה פשוטה: מה יחליף את הניידים בעשור הבא? התשובה שקיבל הייתה מעניינת ומעוררת מחשבה.",
      "### שאלה שמעסיקה את התעשייה",
      "חברות רבות מנסות להבין איך ייראה המכשיר הבא. חשוב לציין שהעתיד עדיין לא ברור, ויש עוד הרבה שאלות פתוחות לגבי המחיר, הסוללה והפרטיות של המשתמשים.",
      "### מה הלאה",
      "בסופו של דבר, רק הזמן יגיד איזה מכשיר ינצח. בינתיים, הנייד נשאר איתנו.",
    ].join("\n\n"),
  };
  const result = assessCompleteness(before, phoneItem);
  assert.equal(result.promiseAnswered, false);
  assert.equal(result.publishable, false);
  assert.ok(result.reasons.some((r) => r.includes("הבטחת הכותרת לא נענתה")));
});

check("AFTER: draft that names the answer, reasons and quote passes", () => {
  const after = {
    title: "ChatGPT: משקפיים חכמים יחליפו את הניידים בתוך שבע שנים",
    summary: "דניאל לוי שאל את ChatGPT מה יחליף את הסמארטפונים. התשובה: משקפיים חכמים עם מצלמה ותצוגה מול העיניים, בלי להחזיק מסך ביד.",
    bodyMarkdown: [
      "דניאל לוי, מייסד בתחום הטכנולוגיה, שאל את ChatGPT מה יחליף את הסמארטפונים בעשור הבא. התשובה הייתה ברורה: משקפיים חכמים עם AI, שבהם מצלמה, מיקרופון ותצוגה מול העיניים רואים ושומעים את ההקשר בלי להחזיק מסך ביד.",
      "### למה דווקא משקפיים",
      "לפי ההסבר שפרסם לוי, ניווט, תרגום והודעות יופיעו רק כשצריך אותם, ואוזניות או מכשיר לביש קטן יטפלו בקלט קולי. כך הידיים נשארות פנויות והמידע מגיע בדיוק למקום שבו מסתכלים.",
      "\"הטלפון לא ייעלם בן לילה, אבל המשקפיים החכמים יהפכו לממשק העיקרי בתוך 7 שנים\", נכתב בשיחה שפרסם לוי.",
      "### מה עדיין לא פתור",
      "ChatGPT עצמו הזהיר שחיי סוללה, פרטיות ומחיר נשארו בעיות פתוחות, ושום חברה עדיין לא הוציאה משקפיים שאנשים מרכיבים כל היום. לכן התחזית היא כיוון, לא מוצר מוכן.",
    ].join("\n\n"),
  };
  const result = assessCompleteness(after, phoneItem);
  assert.equal(result.promiseAnswered, true);
  assert.equal(result.publishable, true, result.reasons.join("; "));
});

// --- Fixture 2: same promise, but source has NO answer ---
const noAnswerItem = {
  ...phoneItem,
  articleText: [
    "Tech founder Daniel Levi asked ChatGPT a simple question: what will replace smartphones in the next decade?",
    "Levi published a screenshot of the conversation and said the answer was interesting, but the full reply was cropped out of the image.",
    "Readers debated the post for hours. The company did not publish the complete conversation.",
  ].join("\n\n"),
};

check("promise with no answer in source: teasing title is rejected", () => {
  const card = buildFactCard(noAnswerItem);
  assert.equal(card.promise, true);
  assert.equal(card.answerPresentInSource, false);
  const teaser = {
    title: "שאל את ה־AI מה יחליף את הניידים וקיבל תשובה מעניינת",
    summary: "התשובה הייתה מפתיעה, אבל היא לא פורסמה במלואה.",
    bodyMarkdown: "דניאל לוי שאל את ChatGPT מה יחליף את הסמארטפונים ופרסם צילום מסך חלקי של השיחה. התגובות ברשת היו סוערות, אבל התשובה המלאה לא פורסמה.",
  };
  const result = assessCompleteness(teaser, noAnswerItem, card);
  assert.equal(result.publishable, false);
});

check("promise with no answer in source: modest title + explicit unknown passes the promise gate", () => {
  const modest = {
    title: "שאל את ChatGPT מה יחליף את הניידים; התשובה המלאה לא פורסמה",
    summary: "דניאל לוי פרסם צילום מסך חלקי משיחה עם ChatGPT על עתיד הסמארטפונים, בלי התשובה המלאה.",
    bodyMarkdown: [
      "דניאל לוי שאל את ChatGPT מה יחליף את הסמארטפונים בעשור הבא ופרסם צילום מסך של השיחה. בתמונה התשובה חתוכה, והחברה לא פרסמה את השיחה המלאה.",
      "### מה ידוע ומה לא",
      "ידוע שהשאלה נשאלה ושהפוסט עורר דיון ארוך בין הקוראים. התשובה המפורשת עצמה לא פורסמה, ולכן אי אפשר לדעת מה בדיוק הציע המודל או על מה התבסס.",
    ].join("\n\n"),
  };
  const result = assessCompleteness(modest, noAnswerItem);
  assert.equal(result.promiseAnswered, true, result.reasons.join("; "));
});

// --- Fixture 3: model launch numbers/date/price must survive ---
const modelItem = {
  sourceName: "Example AI",
  sourceUrl: "https://example.com/model-x2",
  rawTitle: "OpenAI launches Model X2 with 2 million token context",
  rawSnippet: "OpenAI launched Model X2 on March 4, 2027, priced at $20 per month.",
  articleText: [
    "OpenAI launched Model X2 on March 4, 2027, with a context window of 2 million tokens and a price of $20 per month for Plus users.",
    "The company said Model X2 scores 91% on its internal coding benchmark, up from 84% for the previous model, and answers 40% faster.",
    "\"This is the first model our engineers reach for every morning,\" OpenAI said in the announcement.",
    "A free tier remains available with lower limits, and API pricing starts at $5 per million tokens.",
  ].join("\n\n"),
};

check("model article missing price/date/benchmark is flagged", () => {
  const thin = {
    title: "OpenAI השיקה מודל חדש וחזק יותר",
    summary: "המודל החדש של OpenAI מהיר וחכם יותר מקודמו וזמין למשתמשים.",
    bodyMarkdown: "OpenAI השיקה מודל חדש בשם Model X2. בחברה אומרים שהוא חכם ומהיר יותר, ומשתמשים כבר יכולים לנסות אותו. חשוב לציין שמדובר בצעד משמעותי קדימה בתחום.",
  };
  const result = assessCompleteness(thin, modelItem);
  assert.equal(result.needsRewrite, true);
  assert.ok(result.reasons.some((r) => r.includes("מספרים")));
});

check("model article keeping numbers, date, price and quote passes", () => {
  const rich = {
    title: "OpenAI השיקה את Model X2: חלון הקשר של 2 מיליון טוקנים ב־20 דולר",
    summary: "Model X2 הושק ב־4 במרץ 2027 עם ציון 91% במבחן הקידוד הפנימי ותשובות מהירות ב־40%.",
    bodyMarkdown: [
      "OpenAI השיקה ב־4 במרץ 2027 את Model X2, עם חלון הקשר של 2 מיליון טוקנים ומחיר של 20 דולר בחודש למשתמשי Plus.",
      "### המספרים",
      "לפי החברה, המודל קיבל 91% במבחן הקידוד הפנימי, לעומת 84% במודל הקודם, והוא עונה מהר ב־40%. מחיר ה־API מתחיל ב־5 דולר למיליון טוקנים, והמסלול החינמי נשאר עם מגבלות נמוכות יותר.",
      "\"זה המודל הראשון שהמהנדסים שלנו פותחים בכל בוקר\", נכתב בהכרזה של OpenAI.",
      "### למי זה משנה",
      "חלון הקשר גדול מאפשר להזין למודל מסמכים ארוכים בבת אחת, אבל הציון מגיע ממבחן פנימי של החברה עצמה, לא מבדיקה עצמאית.",
    ].join("\n\n"),
  };
  const result = assessCompleteness(rich, modelItem);
  assert.equal(result.publishable, true, result.reasons.join("; "));
  assert.deepEqual(result.inventedNumbers, []);
});

// --- Fixture 4: short source must not inflate with inventions ---
check("short source inflated with invented price is flagged", () => {
  const shortItem = {
    sourceName: "Example",
    sourceUrl: "https://example.com/short",
    rawTitle: "Google tests a new AI feature in Search",
    rawSnippet: "Google is testing a new AI feature in Search with a small group of users.",
    articleText: "Google is testing a new AI feature in Search with a small group of users. The company did not announce a launch date.",
  };
  const inflated = {
    title: "גוגל בודקת תכונת AI חדשה בחיפוש",
    summary: "גוגל בודקת תכונת בינה מלאכותית חדשה בחיפוש עם קבוצה קטנה של משתמשים.",
    bodyMarkdown: "גוגל בודקת תכונת AI חדשה בחיפוש. לפי ההערכות, התכונה תושק בעוד 3 חודשים ותעלה 15 דולר בחודש, וצפויה להגיע ל־500 מיליון משתמשים בשנה הראשונה.",
  };
  const result = assessCompleteness(inflated, shortItem);
  assert.ok(result.inventedNumbers.length >= 2);
  assert.equal(result.publishable, false);
});

// --- Extraction / merge ---
check("page teaser never replaces richer RSS full text", () => {
  const rss = "First full paragraph with the actual answer and details. ".repeat(30);
  const teaser = "Subscribe to read the full story about smart glasses.";
  const merged = mergeSourceTexts(teaser, rss);
  assert.ok(merged.length >= rss.trim().length);
  assert.match(merged, /actual answer/);
});

check("HTML extraction keeps quotes, lists, captions and article JSON-LD only", () => {
  const html = `<!doctype html><html><head>
    <meta property="og:description" content="A founder asked ChatGPT what will replace smartphones.">
    <script type="application/ld+json">{"@type":"Organization","description":"We are a media company founded long ago with many offices and a long history that is not the story at all."}</script>
    <script type="application/ld+json">{"@type":"NewsArticle","articleBody":"${"ChatGPT answered that AI smart glasses will replace smartphones because they see context. ".repeat(4)}","author":{"name":"Dana Reporter"},"datePublished":"2027-03-04"}</script>
    </head><body><nav><p>Subscribe sign in read more related articles</p></nav>
    <article><h2>The answer</h2>
    <p>Daniel Levi asked ChatGPT what will replace smartphones in the next decade, and published the full conversation for readers.</p>
    <blockquote>"Smart glasses will become the main interface within 7 years."</blockquote>
    <ul><li>Battery life is still an open problem for all-day glasses.</li></ul>
    <figure><figcaption>Prototype smart glasses with a camera and display.</figcaption></figure>
    </article></body></html>`;
  const text = extractArticleTextFromHtml(html);
  assert.match(text, /smart glasses will replace smartphones/i);
  assert.match(text, /> "Smart glasses/);
  assert.match(text, /Battery life/);
  assert.match(text, /Prototype smart glasses/);
  assert.match(text, /Dana Reporter/);
  assert.doesNotMatch(text, /media company founded/);
});

// --- Existing-article audit ---
check("existing teaser article is flagged for dry-run repair", () => {
  const audit = assessExistingArticleDepth({
    title: "שאל את ה־AI מה יחליף את הניידים וקיבל תשובה מעניינת",
    summary: "התשובה הייתה מפתיעה במיוחד.",
    bodyMarkdown: "אדם שאל בינה מלאכותית מה יחליף את הניידים וקיבל תשובה מעניינת. חשוב לציין שהעתיד לא ברור.",
    sourceTitle: "He asked AI what will replace smartphones",
  });
  assert.equal(audit.suspect, true);
  assert.equal(audit.action, "fetch_exact_source_and_rewrite_after_admin_approval");
});

check("existing rich article is kept", () => {
  const body = [
    "OpenAI השיקה את Model X2 ב־4 במרץ 2027 עם חלון הקשר של 2 מיליון טוקנים ומחיר של 20 דולר בחודש למשתמשי Plus, לפי הכרזת החברה.",
    "### המספרים החשובים",
    "המודל קיבל 91% במבחן הקידוד הפנימי לעומת 84% במודל הקודם, והוא עונה מהר ב־40%. מחיר ה־API מתחיל ב־5 דולר למיליון טוקנים, והמסלול החינמי נשאר זמין עם מגבלות נמוכות יותר למשתמשים שרק רוצים לנסות.",
    "### מה עדיין לא ידוע",
    "הציון מגיע ממבחן פנימי של OpenAI ולא מבדיקה עצמאית, והחברה לא פרסמה עדיין נתוני שימוש אמיתיים מהשטח. גם לא ברור מתי התכונות יגיעו לכל המדינות והשפות, כולל עברית, ומה יהיו מגבלות השימוש במסלול החינמי לאורך זמן.",
    "### למי זה משנה",
    "מפתחים שמעבדים מסמכים ארוכים ירגישו את חלון ההקשר הגדול מיד, כי אפשר להזין חוזים ודוחות שלמים בבת אחת בלי לחתוך אותם לחלקים. משתמשים רגילים ירגישו בעיקר מהירות, אבל יצטרכו לבדוק אם התשובות בעברית באמת השתפרו ולא רק באנגלית.",
  ].join("\n\n");
  const audit = assessExistingArticleDepth({
    title: "OpenAI השיקה את Model X2 עם חלון הקשר של 2 מיליון טוקנים",
    summary: "המודל הושק ב־20 דולר בחודש עם ציון 91% במבחן פנימי.",
    bodyMarkdown: body,
  });
  assert.equal(audit.suspect, false, audit.reasons.join("; "));
});

console.log(`\narticle-depth: ${passed} checks passed`);

check("newsroom voice: summary repeated as lead + template headings penalized", () => {
  const draft = {
    title: "אמזון פותחת את הפלטפורמה לצ'אטבוטים מתחרים",
    summary: "אמזון מאפשרת שילוב צ'אטבוטים מתחרים במערכות שלה, לפי דיווחים שעלו ברשת בימים האחרונים.",
    bodyMarkdown: [
      "אמזון מאפשרת שילוב צ'אטבוטים מתחרים במערכות שלה, לפי דיווחים שעלו ברשת בימים האחרונים. המהלך ממשיכות לייצר כותרות בתעשייה.",
      "### הפרטים",
      "החברה לא פרסמה תאריך. מעלה מחדש את השאלות סביב תחרות, ונותר לראות מה יקרה.",
      "### מה הלאה",
      "רק הזמן יגיד אם המתחרים יצטרפו.",
    ].join("\n\n"),
  };
  const result = assessCompleteness(draft, phoneItem);
  assert.ok(result.reasons.some((r) => r.includes("חוזרת מילה במילה על התקציר")));
  assert.ok(result.reasons.some((r) => r.includes("כותרות משנה גנריות")));
});
