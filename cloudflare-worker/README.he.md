# שומר חיצוני חינמי ב-Cloudflare Worker (אופציונלי)

הקובץ `watchdog-worker.js` מוכן לשימוש, **אינו פרוס**, ואינו מכיל שום טוקן או סוד.
תפקידו להפעיל מחדש את שרת החדשות ב-GitHub Actions (`news.yml`) רק אם ה-cron של GitHub נתקע מעל 20 דקות ואין ריצה פעילה כרגע.

## הפעלה קצרה (חינם לגמרי)
1. צרו חשבון חינמי ב-Cloudflare (ללא כרטיס אשראי).
2. צרו **Fine-grained Personal Access Token** ב-GitHub עם הרשאה אחת בלבד על הריפו הזה:
   - `Actions`: **Read and write**
3. העתיקו את `wrangler.toml.example` ל-`wrangler.toml` והגדירו סודות (לעולם לא בקוד):
   ```bash
   npx wrangler secret put GITHUB_OWNER
   npx wrangler secret put GITHUB_REPO
   npx wrangler secret put GITHUB_TOKEN
   ```
   (אופציונלי: `npx wrangler secret put MANUAL_SECRET` אם רוצים הפעלה ידנית דרך HTTP.)
4. פרסו פעם אחת:
   ```bash
   npx wrangler deploy
   ```

## איך זה מגן מפני כפילויות?
לפני שליחת `workflow_dispatch`, ה-Worker בודק את הריצה האחרונה ב-GitHub:
- אם יש ריצה במצב `queued` או `in_progress` — מדלג.
- אם הריצה האחרונה התחילה לפני פחות מ-20 דקות — מדלג.
- בנוסף, `news.yml` שומר על `concurrency` ועל יצירה אטומית ב-Firestore (`create()`), כך שלא ייווצרו כתבות או התראות כפולות.
