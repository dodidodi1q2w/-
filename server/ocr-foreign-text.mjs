// Optional OCR gate for foreign-script text baked into image pixels.
// Default OFF. Enabling requires the free `tesseract.js` package (WASM, no
// API key) and OCR_FOREIGN_TEXT=1. It is deliberately bounded: callers should
// run it only on the single chosen candidate, never on every candidate, so a
// news cycle is not slowed by OCR. If the package is missing or OCR times
// out, the result is "unknown" and the caller keeps the metadata gates only.
const FOREIGN_SCRIPT_RE =
  /[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF\u4E00-\u9FFF\u3400-\u4DBF\u3040-\u30FF\uAC00-\uD7AF\u0400-\u04FF\u0E00-\u0E7F]/g;

export function foreignScriptRatio(text = "") {
  const clean = String(text).replace(/\s+/g, "");
  if (!clean) return 0;
  const hits = clean.match(FOREIGN_SCRIPT_RE)?.length || 0;
  return hits / clean.length;
}

export async function ocrForeignTextCheck(imageUrl, {
  enabled = process.env.OCR_FOREIGN_TEXT === "1",
  timeoutMs = 8000,
  recognizeFn = null,
} = {}) {
  if (!enabled) return { status: "disabled", foreign: false };
  if (!imageUrl) return { status: "no_image", foreign: false };
  try {
    let recognize = recognizeFn;
    if (!recognize) {
      const mod = await import("tesseract.js").catch(() => null);
      if (!mod) return { status: "tesseract_not_installed", foreign: false };
      recognize = async (url) => {
        const { data } = await mod.default.recognize(url, "eng+ara+chi_sim+rus", { logger: () => {} });
        return data?.text || "";
      };
    }
    const text = await Promise.race([
      recognize(imageUrl),
      new Promise((_, reject) => setTimeout(() => reject(new Error("ocr_timeout")), timeoutMs)),
    ]);
    const ratio = foreignScriptRatio(text);
    // Reject only when foreign script is a meaningful share of visible text,
    // so a stray glyph or watermark character does not kill a good photo.
    return { status: "checked", foreign: ratio >= 0.25 && String(text).trim().length >= 8, ratio };
  } catch (err) {
    return { status: String(err?.message || "ocr_failed"), foreign: false };
  }
}
