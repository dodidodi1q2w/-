# AI Pulse — עיתון AI וטכנולוגיה (100% חינם, Firebase Spark)

אפליקציית אנדרואיד בעברית מלאה (RTL) לקריאת חדשות טכנולוגיה ובינה מלאכותית בזמן אמת מ-Firestore — ללא צ'אט AI ציבורי, ללא כרטיס אשראי, ללא Cloud Functions, ללא Cloud Scheduler וללא Firebase Storage. עוזר ה-AI הפרטי למנהל מופעל דרך GitHub Actions.

## איך המערכת החינמית עובדת?
1. **GitHub Actions** מריץ כל 15 דקות את `server/fetch-news.mjs` (דרך `.github/workflows/news.yml`).
2. הסקריפט קורא 11 מקורות RSS אמיתיים (The Verge, TechCrunch, Ars Technica, Wired, OpenAI, Anthropic, Google AI, Hugging Face, Hacker News, Geektime, Ynet Tech).
3. שולח בקשה **אחת מרוכזת** ל-Gemini (שכבה חינמית עם `GEMINI_API_KEY`) לתרגם לעברית פשוטה, לקבוע חשיבות 1–10, קטגוריה, ולהסביר מושגים טכניים מאפס ("הסבר בפשטות").
4. שולף כתובת `og:image` בלבד (בלי להוריד או לאחסן קבצי תמונה!). כתבות ללא תמונה מוצגות נקי בלי ריבוע ריק.
5. שומר את הכתבות ב-Firestore (מסד הנתונים `ai-studio-android-aipulse-270afc62-1d29-4fbc-8d37-08b336efbfcc`, אוסף `articles`) **רק אם יש קישור `https://` אמיתי**.
6. שולח התראות FCM לנושאים `news` (חשיבות 8+) ו-`wonder` ("דברים יפים"), עם שעות שקט (22:00–07:00), שקט בשבת, ומגבלה יומית (ברירת מחדל 15).

## מדריך קצר מהטאבלט להפעלת השרת החינמי ב-GitHub
1. לחץ על כפתור **GitHub** בצ'אט כדי לייצא את הפרויקט לחשבון GitHub שלך (רצוי Repository פרטי או ציבורי — GitHub Actions חינמי).
2. היכנס אל הריפוזיטורי ב-GitHub מהטאבלט → **Settings** → **Secrets and variables** → **Actions** → **New repository secret**.
3. הוסף שני סודות (Secrets):
   - **`GEMINI_API_KEY`** — מפתח החינם מ-[Google AI Studio](https://aistudio.google.com/apikey).
   - **`FIREBASE_SERVICE_ACCOUNT`** — כל תוכן קובץ ה-JSON של חשבון השירות (ב-Firebase Console → הגדרות פרויקט → **Service accounts** → **Generate new private key**).
4. עבור ללשונית **Actions** בריפוזיטורי → אשר הפעלת Workflows → בחר **AI Pulse News Fetcher** → לחץ **Run workflow** לבדיקה ראשונה.
5. תראה נקודה ירוקה ליד הריצה, והכתבות יתחילו להופיע בזמן אמת באפליקציה תוך שניות!

> **הערה שקופה לגבי FCM**: מאחר שזו אפליקציית אנדרואיד אמיתית (Kotlin), ההתראות משתמשות ב-**`FirebaseMessagingService`** מובנה של אנדרואיד ולא ב-`service worker` של דפדפן.

## עוזר מנהל ושיחות שמורות
- בקשות המנהל נשמרות ב-`adminAiRequests` ומעובדות על ידי `.github/workflows/admin-ai.yml` כל חמש דקות או בהפעלה ידנית.
- שיחות חדשות והיסטוריה נשמרות ב-`adminAiChats/{chatId}/messages` ונגישות רק למנהל המאומת; תשובות השרת מוזרמות למסך דרך Firestore.
- תהליך העיבוד תובע בקשות בטרנזקציה, מתקן בקשות `processing` שנתקעו ומעבד עד 8 בקשות בכל ריצה. מפתחות הספקים נשמרים ב-GitHub Actions Secrets בלבד.
