const escapeHtml = (value = "") => String(value)
  .replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
  .replace(/"/g, "&quot;").replace(/'/g, "&#39;");

/**
 * Last-resort visual: a clean editorial text card, not a fake photo.
 * No purple field and no logo in the centre. The label stays explicit.
 */
export function renderNewsTextPlaceholder({ category = "בינה מלאכותית", title = "", sourceName = "", timeLabel = "" } = {}) {
  const meta = [sourceName, timeLabel].filter(Boolean).join(" · ");
  return `<div class="ai-pulse-text-placeholder" role="img" aria-label="איור AI Pulse: ${escapeHtml(title || category)}">
  <span class="ai-pulse-text-placeholder__rule" aria-hidden="true"></span>
  <span class="ai-pulse-text-placeholder__category">${escapeHtml(category)}</span>
  <strong class="ai-pulse-text-placeholder__title">${escapeHtml(title)}</strong>
  <span class="ai-pulse-text-placeholder__meta">${escapeHtml(meta)}</span>
  <span class="ai-pulse-text-placeholder__label">איור AI Pulse</span>
</div>`;
}

export const NEWS_TEXT_PLACEHOLDER_CSS = `
.ai-pulse-text-placeholder{position:relative;box-sizing:border-box;width:100%;height:100%;min-height:180px;
  display:flex;flex-direction:column;justify-content:flex-end;gap:.45rem;padding:1rem 1.1rem;
  background:#f7f7f4;color:#111;border:1px solid #e3e3de;text-align:right;overflow:hidden}
.ai-pulse-text-placeholder__rule{position:absolute;inset:0 0 auto;height:5px;
  background:linear-gradient(90deg,#087f9c,#6d4bd8 55%,#d93662)}
.ai-pulse-text-placeholder__category{font:700 .78rem/1.2 system-ui,sans-serif;color:#087f9c}
.ai-pulse-text-placeholder__title{font:800 clamp(1.15rem,2.4vw,1.7rem)/1.25 Georgia,"Times New Roman",serif;
  display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden}
.ai-pulse-text-placeholder__meta{font:500 .78rem/1.3 system-ui,sans-serif;color:#666}
.ai-pulse-text-placeholder__label{position:absolute;inset-block-start:.8rem;inset-inline-start:1rem;
  font:700 .68rem/1 system-ui,sans-serif;color:#555;background:#fff;border:1px solid #ddd;
  border-radius:999px;padding:.32rem .55rem}
@media (prefers-color-scheme:dark){
  .ai-pulse-text-placeholder{background:#171717;color:#f4f4f0;border-color:#333}
  .ai-pulse-text-placeholder__meta{color:#aaa}
  .ai-pulse-text-placeholder__label{background:#222;color:#ddd;border-color:#444}
}`;
