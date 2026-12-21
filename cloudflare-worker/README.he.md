# Cloudflare Worker (ארכיון / אופציה עתידית בלבד — ללא תלות)

> **שימו לב:** עוזר ה-AI למנהל וגיבוי הסריקה עובדים היום **ישירות דרך Firestore (`adminAiRequests`) + GitHub Actions (`.github/workflows/admin-ai.yml` ו-`news-watchdog.yml`)** — ללא צורך בחשבון Cloudflare, ללא טוקן נוסף וללא פריסת Worker.
> הקבצים בתיקייה זו שמורים כאופציה עתידית בלבד אם תרצו בעתיד שרת HTTP בזמן אמת (תגובה תוך שניות במקום המתנה לריצת GitHub Actions המתוזמנת).

הקובץ `cloudflare-worker/watchdog-worker.js` מאחד במקום אחד (בתוכנית **החינמית** של Cloudflare, ללא כרטיס אשראי) שתי יכולות:
1. **שומר חיצוני לשרת החדשות (`news.yml`)**: בודק כל 15 דקות שאין תקיעה ב-GitHub Actions, ומפעיל מחדש רק אם עברו מעל 20 דקות ללא ריצה.
2. **עוזר AI פרטי למנהל (`d0527102665@gmail.com` בלבד)**:
   - מאמת את הטוקן של Firebase (RS256 מול מפתחות Google הרשמיים + אימות מייל מאושר `d0527102665@gmail.com`).
   - שומר את מפתחות ה-AI (`GEMINI_API_KEY` וגיבוי `GROQ_API_KEY`) **ב-Cloudflare Secrets בלבד** — שום מפתח לא נמצא באפליקציה.
   - פעולות כמו מחיקת כתבה או הפעלת סריקה מחייבות אישור מפורש בחלונית דיאלוג (`confirmed: true`).

## אופציונלי לעתיד (לא חובה כלל):
1. לפתוח חשבון חינמי ב-Cloudflare (ללא כרטיס אשראי).
2. לפרוס את התיקייה `cloudflare-worker` עם הקובץ `wrangler.toml` (העתק של `wrangler.toml.example`) ולהגדיר סודות ב-Cloudflare Worker:
   ```bash
   npx wrangler secret put GITHUB_OWNER
   npx wrangler secret put GITHUB_REPO
   npx wrangler secret put GITHUB_TOKEN
   npx wrangler secret put GEMINI_API_KEY
   # אופציונלי מומלץ:
   npx wrangler secret put GROQ_API_KEY
   npx wrangler secret put FIREBASE_SERVICE_ACCOUNT
   ```
3. לפרוס:
   ```bash
   npx wrangler deploy
   ```
   (או להפעיל את ה-workflow הידני `.github/workflows/deploy-worker.yml` אם תוסיפו ב-GitHub Secrets את `CLOUDFLARE_API_TOKEN` ו-`CLOUDFLARE_ACCOUNT_ID`).
4. להעתיק את כתובת ה-Worker שהתקבלה (למשל `https://ai-pulse-watchdog.<your-subdomain>.workers.dev`) לשדה `ADMIN_WORKER_URL` בהגדרות הסודות (`.env` / Secrets ב-AI Studio), ואז פאנל העוזר AI של המנהל יתחבר אוטומטית.
