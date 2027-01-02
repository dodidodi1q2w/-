// Server-side trends ("נושאים חמים") from data the cycle already read.
//
// The website could only compute hot topics from the articles it happened
// to load. The server already holds meta/titleIndex recentFingerprints
// (published stories, with canonical entity/topic keys), so trends are
// computed here at zero extra Firestore reads and written to meta/trends
// only when the signature changes. Evidence rule stays strict: a topic is
// hot only with >= 3 distinct published stories in the window; with no
// evidence nothing is shown.

export const TRENDS_WINDOW_MS = 24 * 60 * 60 * 1000;
export const TRENDS_MIN_STORIES = 3;
export const TRENDS_MAX = 6;

export const TREND_LABELS_HE = {
  ent_openai: "OpenAI ו־ChatGPT",
  ent_anthropic: "Anthropic ו־Claude",
  ent_google: "גוגל ו־Gemini",
  ent_meta: "Meta",
  ent_nvidia: "NVIDIA ושבבים",
  ent_microsoft: "מיקרוסופט ו־Copilot",
  ent_apple: "אפל",
  ent_deepseek: "DeepSeek",
  ent_mistral: "Mistral",
  ent_xai: "xAI ו־Grok",
  ent_qwen: "Qwen ועליבאבא",
  ent_huggingface: "Hugging Face",
  ent_amazon: "אמזון ו־AWS",
  ent_tesla_spacex: "טסלה ו־SpaceX",
  ent_nasa: "נאס״א וחלל",
  ent_perplexity: "Perplexity",
  ent_cursor: "Cursor",
  top_launch: "השקות חדשות",
  top_opensource: "קוד פתוח",
  top_security: "אבטחה וסייבר",
  top_funding: "גיוסים והשקעות",
  top_acquire: "רכישות ומיזוגים",
  top_benchmark: "מבחני ביצועים",
  top_agent: "סוכני AI",
  top_chip: "שבבים ומעבדים",
  top_robot: "רובוטיקה",
  top_voice: "קול ושמע",
  top_video: "וידאו",
  top_code: "פיתוח ותכנות",
  top_regulation: "רגולציה ומשפט",
};

function keysOf(value) {
  if (!value) return [];
  if (value instanceof Set) return [...value];
  if (Array.isArray(value)) return value;
  return [];
}

/**
 * fingerprints: published-story fingerprints (buildStoryFingerprint output:
 * id/storyKey, entities/topics Sets, publishedAtMs). Distinct stories are
 * counted once per key even if a fingerprint repeats.
 */
export function computeTrends(fingerprints, { nowMs = Date.now(), windowMs = TRENDS_WINDOW_MS, minStories = TRENDS_MIN_STORIES, max = TRENDS_MAX } = {}) {
  const byKey = new Map(); // key -> Map(storyId -> latestPublishedAtMs)
  for (const fp of Array.isArray(fingerprints) ? fingerprints : []) {
    const publishedAtMs = Number(fp?.publishedAtMs || 0);
    if (!publishedAtMs || nowMs - publishedAtMs > windowMs || publishedAtMs > nowMs + 15 * 60 * 1000) continue;
    const storyId = String(fp.id || fp.storyKey || fp.urlKey || "");
    if (!storyId) continue;
    for (const key of [...keysOf(fp.entities), ...keysOf(fp.topics)]) {
      if (!TREND_LABELS_HE[key]) continue;
      if (!byKey.has(key)) byKey.set(key, new Map());
      const stories = byKey.get(key);
      stories.set(storyId, Math.max(stories.get(storyId) || 0, publishedAtMs));
    }
  }
  const trends = [...byKey.entries()]
    .map(([key, stories]) => ({
      key,
      labelHe: TREND_LABELS_HE[key],
      articleCount: stories.size,
      latestPublishedAtMs: Math.max(...stories.values()),
    }))
    .filter((t) => t.articleCount >= minStories)
    .sort((a, b) => b.articleCount - a.articleCount || b.latestPublishedAtMs - a.latestPublishedAtMs)
    .slice(0, max);
  return {
    windowHours: Math.round(windowMs / 3600000),
    minStories,
    trends,
    signature: trends.map((t) => `${t.key}:${t.articleCount}`).join("|"),
  };
}
