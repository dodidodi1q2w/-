// Firestore rules tests (ESM entry; body identical to firestore.test.js).
// Run: npx firebase emulators:exec --config firebase.emulator.json --only firestore --project demo-ai-pulse "node --test firestore.rules.test.mjs"
import { createRequire } from "node:module";
const require = createRequire(import.meta.url);
const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");
const crypto = require("node:crypto");

// serverTimestamp sentinel matching the compat API used in this file.
// Falls back to the modular SDK sentinel if compat is unavailable; both come
// from the `firebase` package that @firebase/rules-unit-testing already needs.
function serverTimestamp() {
  try {
    const firebase = require("firebase/compat/app");
    require("firebase/compat/firestore");
    return firebase.firestore.FieldValue.serverTimestamp();
  } catch (_) {
    return require("firebase/firestore").serverTimestamp();
  }
}

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const DUDI_UID = "dudi_uid_123";
const OTHER_UID = "other_uid_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write private user collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const past = new Date(Date.now() - 2000);
  await assertFails(unauthDb.collection("users").doc(DUDI_UID).get());
  await assertFails(unauthDb.collection("users").get());
  await assertFails(unauthDb.collection("users").doc(DUDI_UID).collection("favorites").get());
  await assertFails(
    unauthDb.collection("users").doc(DUDI_UID).collection("favorites").doc("fav_1").set({
      userId: DUDI_UID,
      title: "שמירה",
      content: "תוכן",
      section: "chat",
      sources: [],
      createdAt: past,
      updatedAt: past,
    })
  );
  await assertFails(
    unauthDb.collection("users").doc(DUDI_UID).collection("learning_progress").doc("level_1").get()
  );
});

test("Owner can list empty subcollections and CRUD favorites without id field", async () => {
  const dudiDb = testEnv.authenticatedContext(DUDI_UID).firestore();
  const past = new Date(Date.now() - 5000);

  // Empty list queries must succeed
  await assertSucceeds(dudiDb.collection("users").doc(DUDI_UID).collection("favorites").get());
  await assertSucceeds(dudiDb.collection("users").doc(DUDI_UID).collection("learning_progress").get());
  await assertSucceeds(dudiDb.collection("users").doc(DUDI_UID).collection("daily_briefings").get());
  await assertSucceeds(dudiDb.collection("users").doc(DUDI_UID).collection("conversations").get());

  // Valid create
  await assertSucceeds(
    dudiDb.collection("users").doc(DUDI_UID).collection("favorites").doc("fav_1").set({
      userId: DUDI_UID,
      title: "מה זה API?",
      content: "API הוא ממשק תקשורת בין תוכנות.",
      section: "computers",
      sources: ["https://example.com"],
      createdAt: past,
      updatedAt: past,
    })
  );

  // Reject ghost field / @DocumentId `id`
  await assertFails(
    dudiDb.collection("users").doc(DUDI_UID).collection("favorites").doc("fav_bad").set({
      id: "fav_bad",
      userId: DUDI_UID,
      title: "שגיאה",
      content: "אסור לכלול id",
      section: "chat",
      sources: [],
      createdAt: past,
      updatedAt: past,
    })
  );

  // Reject future timestamp
  await assertFails(
    dudiDb.collection("users").doc(DUDI_UID).collection("favorites").doc("fav_future").set({
      userId: DUDI_UID,
      title: "עתיד",
      content: "זמן עתידי",
      section: "chat",
      sources: [],
      createdAt: new Date(Date.now() + 60000),
      updatedAt: past,
    })
  );

  // Valid delete
  await assertSucceeds(
    dudiDb.collection("users").doc(DUDI_UID).collection("favorites").doc("fav_1").delete()
  );
});

test("Cross-user access is denied across all user subcollections", async () => {
  const past = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(DUDI_UID).collection("favorites").doc("fav_dudi").set({
      userId: DUDI_UID,
      title: "פרטי",
      content: "תוכן פרטי",
      section: "chat",
      sources: [],
      createdAt: past,
      updatedAt: past,
    });
    await db.collection("users").doc(DUDI_UID).collection("learning_progress").doc("level_1").set({
      userId: DUDI_UID,
      levelNumber: 1,
      completed: true,
      createdAt: past,
      updatedAt: past,
    });
  });

  const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
  await assertFails(otherDb.collection("users").doc(DUDI_UID).collection("favorites").doc("fav_dudi").get());
  await assertFails(otherDb.collection("users").doc(DUDI_UID).collection("favorites").get());
  await assertFails(
    otherDb.collection("users").doc(DUDI_UID).collection("learning_progress").doc("level_1").update({
      completed: false,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Learning progress create, partial update, and bounds enforcement", async () => {
  const dudiDb = testEnv.authenticatedContext(DUDI_UID).firestore();
  const past = new Date(Date.now() - 5000);

  await assertSucceeds(
    dudiDb.collection("users").doc(DUDI_UID).collection("learning_progress").doc("level_1").set({
      userId: DUDI_UID,
      levelNumber: 1,
      completed: false,
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    dudiDb.collection("users").doc(DUDI_UID).collection("learning_progress").doc("level_1").update({
      completed: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject levelNumber out of 1..8
  await assertFails(
    dudiDb.collection("users").doc(DUDI_UID).collection("learning_progress").doc("level_9").set({
      userId: DUDI_UID,
      levelNumber: 9,
      completed: true,
      createdAt: past,
      updatedAt: past,
    })
  );

  // Reject mutating createdAt
  await assertFails(
    dudiDb.collection("users").doc(DUDI_UID).collection("learning_progress").doc("level_1").update({
      completed: false,
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Daily briefing and conversation messages enforce schema and role enum", async () => {
  const dudiDb = testEnv.authenticatedContext(DUDI_UID).firestore();
  const past = new Date(Date.now() - 5000);

  await assertSucceeds(
    dudiDb.collection("users").doc(DUDI_UID).collection("daily_briefings").doc("2026-12-20").set({
      userId: DUDI_UID,
      dateKey: "2026-12-20",
      content: "### חדשות היום\n1. עדכון חשוב ב-AI",
      sources: ["https://blog.google"],
      lastUpdatedLabel: "20/12/2026 09:00",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Reject mismatched dateKey vs document ID
  await assertFails(
    dudiDb.collection("users").doc(DUDI_UID).collection("daily_briefings").doc("2026-12-21").set({
      userId: DUDI_UID,
      dateKey: "2026-12-20",
      content: "שגוי",
      sources: [],
      lastUpdatedLabel: "20/12/2026 09:00",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    dudiDb.collection("users").doc(DUDI_UID).collection("conversations").doc("conv_1").set({
      userId: DUDI_UID,
      title: "שיחה חדשה",
      section: "chat",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    dudiDb.collection("users").doc(DUDI_UID).collection("conversations").doc("conv_1").collection("messages").doc("msg_1").set({
      userId: DUDI_UID,
      role: "user",
      content: "מה זה בינה מלאכותית?",
      sources: [],
      createdAt: past,
      updatedAt: past,
    })
  );

  // Reject invalid role
  await assertFails(
    dudiDb.collection("users").doc(DUDI_UID).collection("conversations").doc("conv_1").collection("messages").doc("msg_bad").set({
      userId: DUDI_UID,
      role: "admin",
      content: "לא חוקי",
      sources: [],
      createdAt: past,
      updatedAt: past,
    })
  );
});

test("Shared /articles collection is publicly readable (guests included) and closed to clients for writes", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("articles").doc("art_rss_001").set({
      headline: "כותרת בדיקה",
      summary: "תקציר בדיקה",
      category: "ai",
      sourceName: "The Verge",
      sourceUrl: "https://www.theverge.com/test",
      importance: 8,
      publishedAt: new Date(Date.now() - 10000),
    });
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const dudiDb = testEnv.authenticatedContext(DUDI_UID).firestore();

  // Guests can list and get articles (public read)
  await assertSucceeds(unauthDb.collection("articles").limit(60).get());
  await assertFails(unauthDb.collection("articles").get());
  await assertFails(unauthDb.collection("articles").limit(61).get());
  await assertSucceeds(unauthDb.collection("articles").doc("art_rss_001").get());

  await assertSucceeds(dudiDb.collection("articles").limit(60).get());
  await assertSucceeds(dudiDb.collection("articles").doc("art_rss_001").get());

  // Guests and signed-in non-admins still cannot write articles
  await assertFails(
    unauthDb.collection("articles").doc("art_hacked").set({
      headline: "מזויף",
      sourceUrl: "https://evil.example",
    })
  );
  await assertFails(
    dudiDb.collection("articles").doc("art_hacked").set({
      headline: "מזויף",
      sourceUrl: "https://evil.example",
    })
  );
  await assertFails(unauthDb.collection("articles").doc("art_rss_001").delete());
  await assertFails(dudiDb.collection("articles").doc("art_rss_001").delete());

  const unverifiedAdminDb = testEnv.authenticatedContext("admin_uid_001", {
    email: "d0527102665@gmail.com",
    email_verified: false,
  }).firestore();
  await assertFails(unverifiedAdminDb.collection("articles").doc("art_rss_001").delete());

  const adminDb = testEnv.authenticatedContext("admin_uid_001", {
    email: "d0527102665@gmail.com",
    email_verified: true,
  }).firestore();
  await assertSucceeds(adminDb.collection("articles").doc("art_rss_001").delete());
});

test("User profiles allow owner write/read and admin-only list", async () => {
  const past = new Date(Date.now() - 5000);
  const nowish = new Date(Date.now() - 1000);
  const ADMIN_UID = "admin_uid_001";
  const ADMIN_EMAIL = "d0527102665@gmail.com";

  const userDb = testEnv.authenticatedContext(DUDI_UID, {
    email: "reader@example.com",
    email_verified: true,
  }).firestore();
  const otherDb = testEnv.authenticatedContext(OTHER_UID, {
    email: "other@example.com",
    email_verified: true,
  }).firestore();
  const unverifiedAdminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  // Owner can create their own profile
  await assertSucceeds(
    userDb.collection("users").doc(DUDI_UID).set({
      uid: DUDI_UID,
      displayName: "דודי",
      email: "reader@example.com",
      photoUrl: "https://lh3.googleusercontent.com/avatar.jpg",
      firstSeen: past,
      lastSeen: past,
      deviceModel: "Samsung SM-X800",
      appVersion: "1.0",
    })
  );

  // Owner can update lastSeen without mutating firstSeen
  await assertSucceeds(
    userDb.collection("users").doc(DUDI_UID).update({
      lastSeen: nowish,
      displayName: "דודי לוי",
    })
  );

  // Owner CANNOT mutate firstSeen
  await assertFails(
    userDb.collection("users").doc(DUDI_UID).update({
      firstSeen: nowish,
      lastSeen: nowish,
    })
  );

  // Regular user cannot list /users or read another user
  await assertFails(userDb.collection("users").get());
  await assertFails(otherDb.collection("users").doc(DUDI_UID).get());
  await assertFails(otherDb.collection("users").get());

  // Unverified admin email cannot list /users
  await assertFails(unverifiedAdminDb.collection("users").get());

  // Verified admin CAN list /users and get any user
  await assertSucceeds(adminDb.collection("users").get());
  await assertSucceeds(adminDb.collection("users").doc(DUDI_UID).get());

  // Clients cannot delete profiles
  await assertFails(userDb.collection("users").doc(DUDI_UID).delete());
  await assertFails(adminDb.collection("users").doc(DUDI_UID).delete());
});

test("Open article comments enforce anti-spoofing, length bounds, and author/admin delete", async () => {
  const past = new Date(Date.now() - 3000);
  const ADMIN_UID = "admin_uid_001";
  const ADMIN_EMAIL = "d0527102665@gmail.com";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("articles").doc("art_001").set({
      title: "כתבה לבדיקה",
      sourceUrl: "https://example.com/news",
    });
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const dudiDb = testEnv.authenticatedContext(DUDI_UID, {
    email: "dudi@example.com",
    email_verified: true,
  }).firestore();
  const otherDb = testEnv.authenticatedContext(OTHER_UID, {
    email: "other@example.com",
    email_verified: true,
  }).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  const commentsRef = (db) => db.collection("articles").doc("art_001").collection("comments");

  // Guests can read comments (public read) but cannot post
  await assertSucceeds(commentsRef(unauthDb).limit(20).get());
  await assertFails(
    commentsRef(unauthDb).doc("c_unauth").set({
      articleId: "art_001",
      authorUid: "anon",
      authorName: "אורח",
      text: "שלום",
      createdAt: past,
    })
  );

  // Signed-in user can post free text including links (NO content filtering)
  await assertSucceeds(
    commentsRef(dudiDb).doc("c_1").set({
      articleId: "art_001",
      authorUid: DUDI_UID,
      authorName: "דודי",
      authorPhotoUrl: "https://lh3.googleusercontent.com/photo.jpg",
      text: "דעה פתוחה עם קישור https://example.org",
      createdAt: serverTimestamp(),
    })
  );

  // Signed-in users and guests can read/list comments
  await assertSucceeds(commentsRef(otherDb).limit(20).get());
  await assertSucceeds(commentsRef(otherDb).doc("c_1").get());
  await assertSucceeds(commentsRef(unauthDb).limit(20).get());
  await assertSucceeds(commentsRef(unauthDb).doc("c_1").get());
  // Guests still cannot delete comments
  await assertFails(commentsRef(unauthDb).doc("c_1").delete());

  // Spoofed authorUid rejected
  await assertFails(
    commentsRef(otherDb).doc("c_spoof").set({
      articleId: "art_001",
      authorUid: DUDI_UID,
      authorName: "מתחזה",
      text: "מתחזה למשתמש אחר",
      createdAt: past,
    })
  );

  // 2000 chars allowed, 2001 rejected; backdated createdAt rejected
  await assertSucceeds(
    commentsRef(dudiDb).doc("c_max").set({
      articleId: "art_001", authorUid: DUDI_UID, authorName: "דודי",
      text: "א".repeat(2000), createdAt: serverTimestamp(),
    })
  );
  await assertFails(
    commentsRef(dudiDb).doc("c_backdated").set({
      articleId: "art_001", authorUid: DUDI_UID, authorName: "דודי",
      text: "ישן", createdAt: past,
    })
  );
  // Blocked author cannot post; blockedUsers is admin-only
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("blockedUsers").doc(OTHER_UID).set({ reason: "spam" });
  });
  await assertFails(
    commentsRef(otherDb).doc("c_blocked").set({
      articleId: "art_001", authorUid: OTHER_UID, authorName: "קורא",
      text: "חסום", createdAt: serverTimestamp(),
    })
  );
  await assertFails(otherDb.collection("blockedUsers").doc(OTHER_UID).get());
  await assertSucceeds(adminDb.collection("blockedUsers").doc(OTHER_UID).get());

  // Over-limit comment (>2000 chars) rejected
  await assertFails(
    commentsRef(dudiDb).doc("c_long").set({
      articleId: "art_001",
      authorUid: DUDI_UID,
      authorName: "דודי",
      text: "א".repeat(2001),
      createdAt: past,
    })
  );

  // Extra field rejected
  await assertFails(
    commentsRef(dudiDb).doc("c_extra").set({
      articleId: "art_001",
      authorUid: DUDI_UID,
      authorName: "דודי",
      text: "שלום",
      createdAt: past,
      isAdmin: true,
    })
  );

  // Text updates disabled; only admin may hide/restore via status.
  await assertFails(commentsRef(dudiDb).doc("c_1").update({ text: "ערוך" }));
  await assertFails(commentsRef(dudiDb).doc("c_1").update({ status: "hidden", moderatedAt: serverTimestamp() }));
  await assertFails(commentsRef(adminDb).doc("c_1").update({ status: "hidden", text: "ערוך" }));
  await assertSucceeds(commentsRef(adminDb).doc("c_1").update({ status: "hidden", moderatedAt: serverTimestamp() }));
  await assertSucceeds(commentsRef(adminDb).doc("c_1").update({ status: "visible", moderatedAt: serverTimestamp() }));
  // Creating an already-hidden comment is not allowed.
  await assertFails(commentsRef(dudiDb).doc("c_hidden_create").set({
    articleId: "art_001", authorUid: DUDI_UID, authorName: "דודי",
    text: "מוסתרת", createdAt: serverTimestamp(), status: "hidden",
  }));

  // Non-author non-admin cannot delete someone else's comment
  await assertFails(commentsRef(otherDb).doc("c_1").delete());

  // Author CAN delete own comment
  await assertSucceeds(commentsRef(dudiDb).doc("c_1").delete());

  // Another comment deleted by verified admin
  await assertSucceeds(
    commentsRef(otherDb).doc("c_2").set({
      articleId: "art_001",
      authorUid: OTHER_UID,
      authorName: "קורא",
      text: "תגובה למחיקת מנהל",
      createdAt: serverTimestamp(),
    })
  );
  await assertSucceeds(commentsRef(adminDb).doc("c_2").delete());
});

test("meta/health is readable only by verified admin and closed to all client writes", async () => {
  const ADMIN_UID = "admin_uid_001";
  const ADMIN_EMAIL = "d0527102665@gmail.com";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("meta").doc("health").set({
      status: "ok",
      healthyFeeds: 20,
      failedFeeds: 1,
    });
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const userDb = testEnv.authenticatedContext(DUDI_UID, {
    email: "reader@example.com",
    email_verified: true,
  }).firestore();
  const unverifiedAdminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  await assertFails(unauthDb.collection("meta").doc("health").get());
  await assertFails(userDb.collection("meta").doc("health").get());
  await assertFails(unverifiedAdminDb.collection("meta").doc("health").get());
  await assertSucceeds(adminDb.collection("meta").doc("health").get());
  await assertFails(adminDb.collection("meta").get());
  await assertFails(adminDb.collection("meta").doc("health").set({ status: "hacked" }));
});

test("meta/imageRegistry and identities shards are server-write only and closed to non-admin clients", async () => {
  const ADMIN_UID = "admin_uid_001";
  const ADMIN_EMAIL = "d0527102665@gmail.com";
  const sampleHash = "a".repeat(32);

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const root = ctx.firestore().collection("meta").doc("imageRegistry");
    await root.set({ version: 1, seeded: true });
    await root.collection("identities").doc(sampleHash).set({
      identity: sampleHash,
      key: "example.com/photo.jpg",
      origin: "source",
    });
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const userDb = testEnv.authenticatedContext(DUDI_UID, {
    email: "reader@example.com",
    email_verified: true,
  }).firestore();
  const unverifiedAdminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  await assertFails(unauthDb.collection("meta").doc("imageRegistry").get());
  await assertFails(userDb.collection("meta").doc("imageRegistry").get());
  await assertFails(unverifiedAdminDb.collection("meta").doc("imageRegistry").get());
  await assertSucceeds(adminDb.collection("meta").doc("imageRegistry").get());
  await assertFails(adminDb.collection("meta").doc("imageRegistry").set({ seeded: false }));

  const adminIdentities = adminDb.collection("meta").doc("imageRegistry").collection("identities");
  const userIdentities = userDb.collection("meta").doc("imageRegistry").collection("identities");
  await assertFails(unauthDb.collection("meta").doc("imageRegistry").collection("identities").doc(sampleHash).get());
  await assertFails(userIdentities.doc(sampleHash).get());
  await assertFails(adminIdentities.get());
  await assertSucceeds(adminIdentities.doc(sampleHash).get());
  await assertFails(userIdentities.doc("b".repeat(32)).set({ identity: "b".repeat(32) }));
  await assertFails(adminIdentities.doc("b".repeat(32)).set({ identity: "b".repeat(32) }));
  await assertFails(adminIdentities.doc(sampleHash).update({ origin: "tampered" }));
  await assertFails(adminIdentities.doc(sampleHash).delete());
});

test("Article mistake reports allow signed-in creation without PII and restrict read/manage to admin", async () => {
  const past = new Date(Date.now() - 2000);
  const ADMIN_UID = "admin_uid_001";
  const ADMIN_EMAIL = "d0527102665@gmail.com";

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("articles").doc("art_001").set({
      title: "מודל חדש שוחרר",
      sourceUrl: "https://example.com/news",
    });
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const userDb = testEnv.authenticatedContext(DUDI_UID, {
    email: "reader@example.com",
    email_verified: true,
  }).firestore();
  const otherDb = testEnv.authenticatedContext(OTHER_UID, {
    email: "other@example.com",
    email_verified: true,
  }).firestore();
  const unverifiedAdminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  // Unauthenticated cannot create or read
  await assertFails(unauthDb.collection("article_reports").get());
  await assertFails(
    unauthDb.collection("article_reports").doc("rep_unauth").set({
      articleId: "art_001",
      articleTitle: "מודל חדש שוחרר",
      reason: "factual",
      reporterUid: "anon",
      status: "open",
      createdAt: past,
    })
  );

  // Valid signed-in report without optional details
  await assertSucceeds(
    userDb.collection("article_reports").doc("rep_1").set({
      articleId: "art_001",
      articleTitle: "מודל חדש שוחרר",
      reason: "translation",
      reporterUid: DUDI_UID,
      status: "open",
      createdAt: past,
    })
  );

  // Valid signed-in report with optional details
  await assertSucceeds(
    otherDb.collection("article_reports").doc("rep_2").set({
      articleId: "art_001",
      articleTitle: "מודל חדש שוחרר",
      reason: "broken_media",
      details: "התמונה לא נטענת בכתבה",
      reporterUid: OTHER_UID,
      status: "open",
      createdAt: past,
    })
  );

  // Reject PII / extra ghost field
  await assertFails(
    userDb.collection("article_reports").doc("rep_pii").set({
      articleId: "art_001",
      articleTitle: "מודל חדש שוחרר",
      reason: "other",
      reporterUid: DUDI_UID,
      email: "leak@example.com",
      status: "open",
      createdAt: past,
    })
  );

  // Reject spoofed reporterUid
  await assertFails(
    otherDb.collection("article_reports").doc("rep_spoof").set({
      articleId: "art_001",
      articleTitle: "מודל חדש שוחרר",
      reason: "factual",
      reporterUid: DUDI_UID,
      status: "open",
      createdAt: past,
    })
  );

  // Reject nonexistent articleId
  await assertFails(
    userDb.collection("article_reports").doc("rep_missing_art").set({
      articleId: "missing_art",
      articleTitle: "לא קיים",
      reason: "factual",
      reporterUid: DUDI_UID,
      status: "open",
      createdAt: past,
    })
  );

  // Reject invalid reason or initial resolved status
  await assertFails(
    userDb.collection("article_reports").doc("rep_bad_reason").set({
      articleId: "art_001",
      articleTitle: "מודל חדש שוחרר",
      reason: "spam",
      reporterUid: DUDI_UID,
      status: "open",
      createdAt: past,
    })
  );
  await assertFails(
    userDb.collection("article_reports").doc("rep_bad_status").set({
      articleId: "art_001",
      articleTitle: "מודל חדש שוחרר",
      reason: "factual",
      reporterUid: DUDI_UID,
      status: "resolved",
      createdAt: past,
    })
  );

  // Regular users & unverified admin cannot list, read, update, or delete reports
  await assertFails(userDb.collection("article_reports").get());
  await assertFails(userDb.collection("article_reports").doc("rep_1").get());
  await assertFails(unverifiedAdminDb.collection("article_reports").get());
  await assertFails(userDb.collection("article_reports").doc("rep_1").update({ status: "resolved" }));
  await assertFails(userDb.collection("article_reports").doc("rep_1").delete());

  // Verified admin can list, resolve status, and delete
  await assertSucceeds(adminDb.collection("article_reports").get());
  await assertSucceeds(adminDb.collection("article_reports").doc("rep_1").update({ status: "resolved" }));
  await assertSucceeds(adminDb.collection("article_reports").doc("rep_2").delete());
});

test("adminAiRequests restricts read/write/update solely to verified admin own requests and requires approved=true for actions", async () => {
  const past = new Date(Date.now() - 2000);
  const nowish = new Date(Date.now() - 1000);
  const ADMIN_UID = "admin_uid_001";
  const ADMIN_EMAIL = "d0527102665@gmail.com";

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const readerDb = testEnv.authenticatedContext(OTHER_UID, {
    email: "reader@example.com",
    email_verified: true,
  }).firestore();
  const unverifiedAdminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  const adminQuery = (db) => db.collection("adminAiRequests").where("adminUid", "==", ADMIN_UID);

  // Empty admin query must succeed for verified admin
  await assertSucceeds(adminQuery(adminDb).get());

  // Unauthenticated, regular users, and unverified admin are denied
  await assertFails(adminQuery(unauthDb).get());
  await assertFails(adminQuery(readerDb).get());
  await assertFails(readerDb.collection("adminAiRequests").get());
  await assertFails(adminQuery(unverifiedAdminDb).get());

  await assertFails(
    readerDb.collection("adminAiRequests").doc("req_hack").set({
      type: "question",
      question: "סכם חדשות",
      adminEmail: ADMIN_EMAIL,
      adminUid: OTHER_UID,
      status: "pending",
      createdAt: past,
    })
  );

  // Verified admin creates a valid question request
  await assertSucceeds(
    adminDb.collection("adminAiRequests").doc("req_q1").set({
      type: "question",
      question: "מה מצב השרת ומה המודל החדש היום?",
      articleId: "art_001",
      articleContext: "כותרת: GPT-5\nמקור: OpenAI",
      adminEmail: ADMIN_EMAIL,
      adminUid: ADMIN_UID,
      status: "pending",
      createdAt: past,
    })
  );

  await assertSucceeds(
    adminDb.collection("adminAiRequests").doc("req_legacy").set({
      prompt: "שאלה ממבנה ישן",
      requestedBy: ADMIN_UID,
      status: "pending",
      createdAt: past,
    })
  );
  await assertSucceeds(
    adminDb.collection("adminAiRequests").where("requestedBy", "==", ADMIN_UID).get()
  );
  await assertFails(readerDb.collection("adminAiRequests").doc("req_legacy").get());

  // Verified admin can list & get own request; reader cannot
  await assertSucceeds(adminQuery(adminDb).get());
  await assertSucceeds(adminDb.collection("adminAiRequests").doc("req_q1").get());
  await assertFails(readerDb.collection("adminAiRequests").doc("req_q1").get());

  // Verified admin can update status/answer cleanly without mutating immutable fields
  await assertSucceeds(
    adminDb.collection("adminAiRequests").doc("req_q1").update({
      status: "done",
      answer: "השרת תקין לחלוטין.",
      provider: "Gemini (gemini-3.5-flash-lite)",
      completedAt: nowish,
    })
  );

  // Cannot create action without approved: true
  await assertFails(
    adminDb.collection("adminAiRequests").doc("req_act_unapproved").set({
      type: "action",
      question: "מחק כתבה",
      actionType: "delete_article",
      actionLabel: "מחיקת כתבה",
      articleId: "art_001",
      approved: false,
      adminEmail: ADMIN_EMAIL,
      adminUid: ADMIN_UID,
      status: "pending",
      createdAt: past,
    })
  );

  // Cannot create with status != pending or invalid actionType
  await assertFails(
    adminDb.collection("adminAiRequests").doc("req_bad_status").set({
      type: "question",
      question: "בדיקה",
      adminEmail: ADMIN_EMAIL,
      adminUid: ADMIN_UID,
      status: "done",
      createdAt: past,
    })
  );
  await assertFails(
    adminDb.collection("adminAiRequests").doc("req_bad_action").set({
      type: "action",
      question: "הרס",
      actionType: "drop_all",
      approved: true,
      adminEmail: ADMIN_EMAIL,
      adminUid: ADMIN_UID,
      status: "pending",
      createdAt: past,
    })
  );

  // Valid explicitly approved action request succeeds
  await assertSucceeds(
    adminDb.collection("adminAiRequests").doc("req_act_ok").set({
      type: "action",
      question: "בדיקת שרת",
      actionType: "check_server",
      actionLabel: "בדיקת שרת",
      approved: true,
      adminEmail: ADMIN_EMAIL,
      adminUid: ADMIN_UID,
      status: "pending",
      createdAt: past,
    })
  );

  // Non-admin cannot delete; verified admin can delete own request
  await assertFails(readerDb.collection("adminAiRequests").doc("req_q1").delete());
  await assertSucceeds(adminDb.collection("adminAiRequests").doc("req_q1").delete());
});

test("admin AI chat history is private to the verified administrator", async () => {
  const past = new Date(Date.now() - 2000);
  const ADMIN_UID = "admin_uid_001";
  const ADMIN_EMAIL = "d0527102665@gmail.com";
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const readerDb = testEnv.authenticatedContext(OTHER_UID, {
    email: "reader@example.com",
    email_verified: true,
  }).firestore();
  const unverifiedAdminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();

  const chat = adminDb.collection("adminAiChats").doc("chat_1");
  const message = chat.collection("messages").doc("message_1");
  const batch = adminDb.batch();
  batch.set(chat, {
    adminUid: ADMIN_UID,
    title: "סיכום מצב השרת",
    lastMessagePreview: "מה מצב השרת?",
    createdAt: past,
    updatedAt: past,
  });
  batch.set(message, {
    role: "user",
    content: "מה מצב השרת?",
    status: "pending",
    errorMessage: "",
    requestId: "request_1",
    createdAt: past,
    updatedAt: past,
  });
  batch.set(adminDb.collection("adminAiRequests").doc("request_1"), {
    type: "question",
    question: "מה מצב השרת?",
    adminEmail: ADMIN_EMAIL,
    adminUid: ADMIN_UID,
    status: "pending",
    chatId: "chat_1",
    messageId: "message_1",
    createdAt: past,
  });
  await assertSucceeds(batch.commit());

  await assertSucceeds(adminDb.collection("adminAiChats").where("adminUid", "==", ADMIN_UID).get());
  await assertSucceeds(chat.collection("messages").get());
  await assertFails(readerDb.collection("adminAiChats").get());
  await assertFails(readerDb.collection("adminAiChats").doc("chat_1").get());
  await assertFails(readerDb.collection("adminAiChats").doc("chat_1").collection("messages").get());
  await assertFails(unverifiedAdminDb.collection("adminAiChats").get());
  await assertFails(
    readerDb.collection("adminAiChats").doc("chat_hack").set({
      adminUid: OTHER_UID,
      title: "שיחה מזויפת",
      lastMessagePreview: "לא מורשה",
      createdAt: past,
      updatedAt: past,
    })
  );
  // Direct admin-AI flow: the verified admin client saves the streamed
  // assistant reply into their own chat; a regular reader still cannot.
  await assertSucceeds(
    chat.collection("messages").doc("assistant_direct").set({
      role: "assistant",
      content: "תשובה ישירה מהמנהל",
      status: "done",
      errorMessage: "",
      requestId: "request_2",
      createdAt: past,
      updatedAt: past,
    })
  );
  await assertFails(
    readerDb.collection("adminAiChats").doc("chat_1")
      .collection("messages").doc("assistant_hack").set({
        role: "assistant",
        content: "תשובה מזויפת",
        status: "done",
        errorMessage: "",
        requestId: "request_2",
        createdAt: past,
        updatedAt: past,
      })
  );
  await assertSucceeds(message.delete());
  await assertSucceeds(chat.delete());
});




test("admin AI exact short question batch (הי) and legacy fallback payload are allowed for verified admin only", async () => {
  const past = new Date(Date.now() - 2000);
  const ADMIN_UID = "admin_uid_001";
  const ADMIN_EMAIL = "d0527102665@gmail.com";
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const unverifiedDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();

  // Field-for-field the payload the app sends for a new chat with question "הי"
  // (serverTimestamp resolves to request.time, modelled here as a past Date).
  const chat = adminDb.collection("adminAiChats").doc("chat_exact");
  const batch = adminDb.batch();
  batch.set(chat, {
    adminUid: ADMIN_UID,
    title: "הי",
    lastMessagePreview: "הי",
    createdAt: past,
    updatedAt: past,
  });
  batch.set(chat.collection("messages").doc("msg_exact"), {
    role: "user",
    content: "הי",
    status: "pending",
    errorMessage: "",
    requestId: "req_exact",
    createdAt: past,
    updatedAt: past,
  });
  batch.set(adminDb.collection("adminAiRequests").doc("req_exact"), {
    type: "question",
    question: "הי",
    adminEmail: ADMIN_EMAIL,
    adminUid: ADMIN_UID,
    status: "pending",
    chatId: "chat_exact",
    messageId: "msg_exact",
    createdAt: past,
  });
  await assertSucceeds(batch.commit());

  // Request-only fallback (no chat/message fields) and legacy prompt fallback.
  await assertSucceeds(
    adminDb.collection("adminAiRequests").doc("req_only").set({
      type: "question",
      question: "הי",
      adminEmail: ADMIN_EMAIL,
      adminUid: ADMIN_UID,
      status: "pending",
      createdAt: past,
    })
  );
  await assertSucceeds(
    adminDb.collection("adminAiRequests").doc("req_legacy_exact").set({
      prompt: "הי",
      status: "pending",
      requestedBy: ADMIN_UID,
      createdAt: past,
    })
  );

  // Same payloads must fail when the admin email is not verified.
  await assertFails(
    unverifiedDb.collection("adminAiRequests").doc("req_unverified").set({
      type: "question",
      question: "הי",
      adminEmail: ADMIN_EMAIL,
      adminUid: ADMIN_UID,
      status: "pending",
      createdAt: past,
    })
  );
});


test("admin AI memory is readable/writable only by the verified admin owner", async () => {
  const past = new Date(Date.now() - 2000);
  const ADMIN_UID = "admin_uid_001";
  const ADMIN_EMAIL = "d0527102665@gmail.com";
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const readerDb = testEnv.authenticatedContext(OTHER_UID, {
    email: "reader@example.com",
    email_verified: true,
  }).firestore();
  const unverifiedDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();
  const payload = {
    adminUid: ADMIN_UID,
    summary: "• המנהל אוהב תשובות קצרות בעברית",
    updatedAt: past,
    updatedAtMs: Date.now() - 2000,
  };
  await assertSucceeds(adminDb.collection("adminAiMemory").doc(ADMIN_UID).set(payload));
  await assertSucceeds(adminDb.collection("adminAiMemory").doc(ADMIN_UID).get());
  await assertFails(readerDb.collection("adminAiMemory").doc(ADMIN_UID).get());
  await assertFails(readerDb.collection("adminAiMemory").doc(OTHER_UID).set({ ...payload, adminUid: OTHER_UID }));
  await assertFails(unverifiedDb.collection("adminAiMemory").doc(ADMIN_UID).get());
  await assertFails(adminDb.collection("adminAiMemory").get());
  await assertFails(
    adminDb.collection("adminAiMemory").doc(ADMIN_UID).set({ ...payload, summary: "x".repeat(60001) })
  );
  await assertSucceeds(adminDb.collection("adminAiMemory").doc(ADMIN_UID).delete());
});


test("newsletterSubscribers: double opt-in, owner profile, token transitions, admin-only list", async () => {
  const ADMIN_UID = "admin_uid_001";
  const ADMIN_EMAIL = "d0527102665@gmail.com";
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const userDb = testEnv.authenticatedContext(DUDI_UID, {
    email: "reader@example.com",
    email_verified: true,
  }).firestore();
  const unverifiedAdminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const ownerDbFor = (email, verified = true) =>
    testEnv
      .authenticatedContext("owner_" + email, { email, email_verified: verified })
      .firestore();

  const TOKEN = "123e4567-e89b-12d3-a456-426614174000";
  const CONFIRM_TOKEN = "223e4567-e89b-12d3-a456-426614174000";
  const OTHER_TOKEN = "323e4567-e89b-12d3-a456-426614174000";
  const idFor = (email) => crypto.createHash("sha256").update(email).digest("hex");
  const validPayload = (email, source, overrides = {}) => ({
    email,
    status: "pending",
    consent: true,
    consentAt: serverTimestamp(),
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp(),
    source,
    locale: "he",
    frequency: "weekly-thursday",
    unsubscribeToken: TOKEN,
    confirmationToken: CONFIRM_TOKEN,
    confirmationSentAt: null,
    confirmedAt: null,
    welcomeSentAt: null,
    confirmationRequestedAt: serverTimestamp(),
    topics: ["all"],
    digestLength: "short",
    followCompanies: [],
    followKeywords: [],
    ...overrides,
  });
  const subs = (db) => db.collection("newsletterSubscribers");

  // Manual signup always creates pending (guest app + signed-in web)
  const appEmail = "app-reader@example.com";
  const webEmail = "web-reader@example.com";
  await assertSucceeds(subs(unauthDb).doc(idFor(appEmail)).set(validPayload(appEmail, "app")));
  await assertSucceeds(
    subs(userDb).doc(idFor(webEmail)).set(validPayload(webEmail, "web", {
      topics: ["models", "research"],
      digestLength: "full",
      followCompanies: ["openai", "google"],
      followKeywords: ["סוכנים"],
    }))
  );
  const pendingSnap = await subs(adminDb).doc(idFor(appEmail)).get();
  if (pendingSnap.data().status !== "pending") throw new Error("manual signup must be pending");
  if (pendingSnap.data().confirmationSentAt !== null) throw new Error("confirmationSentAt must start null");
  if ("unsubscribeTokenAttempt" in pendingSnap.data()) throw new Error("attempt field must not exist at signup");

  // Read privacy: guest/other/unverified-owner cannot get; verified owner
  // gets only their own record; nobody except admin can list.
  await assertFails(subs(unauthDb).doc(idFor(appEmail)).get());
  await assertFails(subs(unauthDb).get());
  await assertFails(subs(userDb).doc(idFor(appEmail)).get());
  await assertFails(subs(userDb).get());
  await assertFails(subs(ownerDbFor(appEmail, false)).doc(idFor(appEmail)).get());
  await assertSucceeds(subs(ownerDbFor(appEmail)).doc(idFor(appEmail)).get());
  await assertFails(subs(ownerDbFor(appEmail)).doc(idFor(webEmail)).get());
  await assertFails(subs(ownerDbFor(appEmail)).get());
  await assertFails(subs(unverifiedAdminDb).doc(idFor(appEmail)).get());
  await assertSucceeds(subs(adminDb).get());
  await assertSucceeds(subs(adminDb).doc(idFor(appEmail)).get());

  // Rejected creates
  const badEmail = "bad-reader@example.com";
  for (const overrides of [
    { status: "subscribed" },
    { consent: false },
    { isAdmin: true },
    { unsubscribeToken: "short-token" },
    { confirmationToken: TOKEN },
    { confirmationSentAt: serverTimestamp() },
    { topics: ["business"] },
    { topics: [] },
    { digestLength: "medium" },
    { followCompanies: ["tesla"] },
    { followKeywords: Array(11).fill("x") },
    { unsubscribeTokenAttempt: TOKEN + ":nonce1" },
    { consentAt: new Date(Date.now() - 60000) },
  ]) {
    await assertFails(subs(unauthDb).doc(idFor(badEmail)).set(validPayload(badEmail, "app", overrides)));
  }
  await assertFails(subs(unauthDb).doc(idFor(badEmail)).set(validPayload(badEmail, "sms")));
  await assertFails(subs(unauthDb).doc("not-a-sha256-id").set(validPayload(badEmail, "app")));
  // Create-style set() over an existing record cannot overwrite it
  await assertFails(subs(unauthDb).doc(idFor(appEmail)).set(validPayload(appEmail, "web")));

  // Confirmation: missing/wrong attempt and extra-field change rejected,
  // correct attempt passes pending -> subscribed exactly once.
  await assertFails(subs(unauthDb).doc(idFor(appEmail)).update({
    status: "subscribed", confirmedAt: serverTimestamp(), updatedAt: serverTimestamp(),
  }));
  await assertFails(subs(unauthDb).doc(idFor(appEmail)).update({
    status: "subscribed", confirmedAt: serverTimestamp(), updatedAt: serverTimestamp(),
    confirmationTokenAttempt: OTHER_TOKEN,
  }));
  await assertFails(subs(unauthDb).doc(idFor(appEmail)).update({
    status: "subscribed", confirmedAt: serverTimestamp(), updatedAt: serverTimestamp(),
    confirmationTokenAttempt: CONFIRM_TOKEN + ":cnonce", email: "changed@example.com",
  }));
  await assertSucceeds(subs(unauthDb).doc(idFor(appEmail)).update({
    status: "subscribed", confirmedAt: serverTimestamp(), updatedAt: serverTimestamp(),
    confirmationTokenAttempt: CONFIRM_TOKEN + ":cnonce",
  }));
  await assertFails(subs(unauthDb).doc(idFor(appEmail)).update({
    status: "subscribed", confirmedAt: serverTimestamp(), updatedAt: serverTimestamp(),
    confirmationTokenAttempt: CONFIRM_TOKEN + ":cnonce",
  }));

  // Profile preferences: owner and token holder pass; other/unverified and
  // invalid values / status smuggling fail.
  await assertSucceeds(subs(ownerDbFor(appEmail)).doc(idFor(appEmail)).update({
    topics: ["tools"], digestLength: "full", followCompanies: ["anthropic"],
    followKeywords: ["קלוד"], updatedAt: serverTimestamp(),
  }));
  await assertFails(subs(userDb).doc(idFor(appEmail)).update({
    topics: ["tools"], updatedAt: serverTimestamp(),
  }));
  await assertFails(subs(ownerDbFor(appEmail, false)).doc(idFor(appEmail)).update({
    topics: ["tools"], updatedAt: serverTimestamp(),
  }));
  await assertFails(subs(ownerDbFor(appEmail)).doc(idFor(appEmail)).update({
    topics: ["israel"], updatedAt: serverTimestamp(),
  }));
  await assertFails(subs(ownerDbFor(appEmail)).doc(idFor(appEmail)).update({
    status: "pending", topics: ["tools"], updatedAt: serverTimestamp(),
  }));
  await assertSucceeds(subs(unauthDb).doc(idFor(appEmail)).update({
    topics: ["all"], updatedAt: serverTimestamp(), unsubscribeTokenAttempt: TOKEN + ":nonce2",
  }));

  // Unsubscribe: no proof / wrong token / other user / unverified owner
  // fail; verified owner without token passes; resubscribe needs renewed
  // consent and then passes for the owner.
  await assertFails(subs(unauthDb).doc(idFor(appEmail)).update({
    status: "unsubscribed", updatedAt: serverTimestamp(),
  }));
  await assertFails(subs(unauthDb).doc(idFor(appEmail)).update({
    status: "unsubscribed", updatedAt: serverTimestamp(), unsubscribeTokenAttempt: OTHER_TOKEN,
  }));
  // REGRESSION: reusing the exact attempt value already stored in the
  // document (stale attempt) must not prove anything.
  await assertFails(subs(unauthDb).doc(idFor(appEmail)).update({
    status: "unsubscribed", updatedAt: serverTimestamp(),
    unsubscribeTokenAttempt: TOKEN + ":nonce2",
  }));
  await assertFails(subs(userDb).doc(idFor(appEmail)).update({
    status: "unsubscribed", updatedAt: serverTimestamp(),
  }));
  await assertFails(subs(ownerDbFor(appEmail, false)).doc(idFor(appEmail)).update({
    status: "unsubscribed", updatedAt: serverTimestamp(),
  }));
  await assertSucceeds(subs(ownerDbFor(appEmail)).doc(idFor(appEmail)).update({
    status: "unsubscribed", updatedAt: serverTimestamp(),
  }));
  await assertFails(subs(ownerDbFor(appEmail)).doc(idFor(appEmail)).update({
    status: "subscribed", updatedAt: serverTimestamp(),
  }));
  await assertSucceeds(subs(ownerDbFor(appEmail)).doc(idFor(appEmail)).update({
    status: "subscribed", consent: true, consentAt: serverTimestamp(),
    confirmedAt: serverTimestamp(), updatedAt: serverTimestamp(),
  }));

  // Token unsubscribe from pending + token resubscribe (device/email link)
  const pendingEmail = "pending-reader@example.com";
  await assertSucceeds(subs(unauthDb).doc(idFor(pendingEmail)).set(validPayload(pendingEmail, "web")));
  // Resend request with token passes while never sent; after the server
  // marks confirmationSentAt=now (admin here), an immediate resend fails
  // the 15-minute rule; wrong token fails too.
  await assertSucceeds(subs(unauthDb).doc(idFor(pendingEmail)).update({
    confirmationRequestedAt: serverTimestamp(), updatedAt: serverTimestamp(),
    unsubscribeTokenAttempt: TOKEN + ":nonce3",
  }));
  await assertSucceeds(subs(adminDb).doc(idFor(pendingEmail)).update({
    confirmationSentAt: serverTimestamp(),
  }));
  await assertFails(subs(unauthDb).doc(idFor(pendingEmail)).update({
    confirmationRequestedAt: serverTimestamp(), updatedAt: serverTimestamp(),
    unsubscribeTokenAttempt: TOKEN + ":nonce4",
  }));
  await assertFails(subs(unauthDb).doc(idFor(pendingEmail)).update({
    confirmationRequestedAt: serverTimestamp(), updatedAt: serverTimestamp(),
    unsubscribeTokenAttempt: OTHER_TOKEN,
  }));
  await assertSucceeds(subs(unauthDb).doc(idFor(pendingEmail)).update({
    status: "unsubscribed", updatedAt: serverTimestamp(), unsubscribeTokenAttempt: TOKEN + ":nonce5",
  }));
  await assertFails(subs(unauthDb).doc(idFor(pendingEmail)).update({
    status: "subscribed", updatedAt: serverTimestamp(), unsubscribeTokenAttempt: TOKEN + ":nonce6",
  }));
  await assertSucceeds(subs(unauthDb).doc(idFor(pendingEmail)).update({
    status: "subscribed", consent: true, consentAt: serverTimestamp(),
    confirmedAt: serverTimestamp(), updatedAt: serverTimestamp(),
    unsubscribeTokenAttempt: TOKEN + ":nonce7",
  }));

  // No public delete; verified admin can delete (manage)
  await assertFails(subs(unauthDb).doc(idFor(webEmail)).delete());
  await assertFails(subs(ownerDbFor(webEmail)).doc(idFor(webEmail)).delete());
  await assertSucceeds(subs(adminDb).doc(idFor(webEmail)).delete());
});

test("users settings/preferences and reading/state are owner-only and schema-bound", async () => {
  const ownerDb = testEnv.authenticatedContext(DUDI_UID, {
    email: "reader@example.com",
    email_verified: true,
  }).firestore();
  const otherDb = testEnv.authenticatedContext(OTHER_UID, {
    email: "other@example.com",
    email_verified: true,
  }).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const prefs = (db, uid = DUDI_UID) =>
    db.collection("users").doc(uid).collection("settings").doc("preferences");
  const reading = (db, uid = DUDI_UID) =>
    db.collection("users").doc(uid).collection("reading").doc("state");

  await assertSucceeds(prefs(ownerDb).set({
    themeMode: "dark", textScale: 1.12, interests: ["models", "tools"],
    followCompanies: ["openai"], followKeywords: ["סוכנים"],
    updatedAt: serverTimestamp(),
  }));
  await assertSucceeds(prefs(ownerDb).get());
  await assertSucceeds(prefs(ownerDb).update({
    themeMode: "auto", updatedAt: serverTimestamp(),
  }));
  await assertFails(prefs(otherDb).get());
  await assertFails(prefs(unauthDb).get());
  await assertFails(prefs(otherDb).set({ themeMode: "dark", updatedAt: serverTimestamp() }));
  await assertFails(ownerDb.collection("users").doc(DUDI_UID).collection("settings").get());
  await assertFails(
    ownerDb.collection("users").doc(DUDI_UID).collection("settings").doc("other").set({
      themeMode: "dark", updatedAt: serverTimestamp(),
    })
  );
  await assertFails(prefs(ownerDb).update({ themeMode: "neon", updatedAt: serverTimestamp() }));
  await assertFails(prefs(ownerDb).update({ textScale: 3, updatedAt: serverTimestamp() }));
  await assertFails(prefs(ownerDb).update({ interests: ["business"], updatedAt: serverTimestamp() }));
  await assertFails(prefs(ownerDb).update({ followCompanies: ["tesla"], updatedAt: serverTimestamp() }));
  await assertFails(prefs(ownerDb).update({ isAdmin: true, updatedAt: serverTimestamp() }));

  await assertSucceeds(reading(ownerDb).set({
    readIds: ["a1", "a2"], hiddenIds: ["a3"], lastArticleId: "a2",
    updatedAt: serverTimestamp(),
  }));
  await assertSucceeds(reading(ownerDb).get());
  await assertSucceeds(reading(ownerDb).update({
    readIds: ["a1", "a2", "a4"], updatedAt: serverTimestamp(),
  }));
  await assertFails(reading(otherDb).get());
  await assertFails(reading(unauthDb).get());
  await assertFails(reading(otherDb).set({ readIds: [], updatedAt: serverTimestamp() }));
  await assertFails(ownerDb.collection("users").doc(DUDI_UID).collection("reading").get());
  await assertFails(reading(ownerDb).update({
    readIds: Array(801).fill("x"), updatedAt: serverTimestamp(),
  }));
  await assertFails(reading(ownerDb).update({
    lastArticleId: "bad id!", updatedAt: serverTimestamp(),
  }));
});

test("admin AI direct chat: many messages in one chat, assistant replies saved by admin only", async () => {
  const ADMIN_EMAIL = "d0527102665@gmail.com";
  const adminDb = testEnv.authenticatedContext("admin_direct_uid", {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const userDb = testEnv.authenticatedContext(OTHER_UID, {
    email: "other@example.com",
    email_verified: true,
  }).firestore();
  const chat = adminDb.collection("adminAiChats").doc("chat_direct_1");
  await assertSucceeds(chat.set({
    adminUid: "admin_direct_uid",
    title: "שאלה ראשונה",
    lastMessagePreview: "שאלה ראשונה",
    articleId: "article_1",
    articleTitle: "כתבה לדוגמה",
    articleContext: "הקשר כתבה קצר",
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp(),
  }));
  const msg = (role, content, status, requestId) => ({
    role, content, status, errorMessage: "", requestId,
    createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
  });
  // Two full Q&A rounds in the SAME chat (direct endpoint flow: user
  // message saved as done, streamed assistant reply saved when finished).
  await assertSucceeds(chat.collection("messages").doc("msg_q1").set(msg("user", "שאלה ראשונה", "done", "req_1")));
  await assertSucceeds(chat.collection("messages").doc("msg_a1").set(msg("assistant", "תשובה ראשונה", "done", "req_1")));
  await assertSucceeds(chat.collection("messages").doc("msg_q2").set(msg("user", "שאלת המשך", "done", "req_2")));
  await assertSucceeds(chat.collection("messages").doc("msg_a2").set({
    ...msg("assistant", "תשובה חלקית", "stopped", "req_2"),
    errorMessage: "התשובה נעצרה על ידי המנהל",
  }));
  const snap = await chat.collection("messages").orderBy("createdAt", "asc").get();
  if (snap.size !== 4) throw new Error("expected 4 messages in one chat, got " + snap.size);
  // Non-admin cannot read/write the chat or its messages
  await assertFails(userDb.collection("adminAiChats").doc("chat_direct_1").get());
  await assertFails(
    userDb.collection("adminAiChats").doc("chat_direct_1")
      .collection("messages").doc("msg_evil").set(msg("assistant", "זיוף", "done", "req_x"))
  );
  await assertFails(
    userDb.collection("adminAiChats").doc("chat_direct_1").collection("messages").get()
  );
  // Assistant message cannot be pending; user content cap still enforced
  await assertFails(chat.collection("messages").doc("msg_bad1").set(msg("assistant", "x", "pending", "req_3")));
  await assertFails(chat.collection("messages").doc("msg_bad2").set(msg("user", "x".repeat(30001), "done", "req_3")));
  // Chat title stays immutable; preview/context update passes
  await assertFails(chat.update({ title: "כותרת אחרת", updatedAt: serverTimestamp() }));
  await assertSucceeds(chat.update({ lastMessagePreview: "שאלת המשך", updatedAt: serverTimestamp() }));
});

test("adminReports: bounded public create as reported, admin-only read/update", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const userDb = testEnv.authenticatedContext(OTHER_UID, {
    email: "other@example.com", email_verified: true,
  }).firestore();
  const adminDb = testEnv.authenticatedContext("admin_uid_001", {
    email: "d0527102665@gmail.com", email_verified: true,
  }).firestore();
  const base = {
    type: "privacy", url: "https://gen-lang-client-0655823956.web.app/article/art_001",
    details: "פרט אישי בכתבה", requested: "הסרה", contact: "",
    articleId: "art_001", commentId: null, reporterUid: null,
    status: "reported", createdAt: serverTimestamp(),
  };
  await assertSucceeds(unauthDb.collection("adminReports").doc("rep_1").set(base));
  await assertFails(unauthDb.collection("adminReports").doc("rep_1").get());
  await assertFails(userDb.collection("adminReports").limit(10).get());
  await assertSucceeds(adminDb.collection("adminReports").doc("rep_1").get());
  await assertSucceeds(adminDb.collection("adminReports").limit(100).get());
  await assertFails(adminDb.collection("adminReports").get());
  // Wrong initial status / oversized details / spoofed reporter rejected
  await assertFails(unauthDb.collection("adminReports").doc("rep_2").set({ ...base, status: "resolved", createdAt: serverTimestamp() }));
  await assertFails(unauthDb.collection("adminReports").doc("rep_3").set({ ...base, details: "א".repeat(3001), createdAt: serverTimestamp() }));
  await assertFails(userDb.collection("adminReports").doc("rep_4").set({ ...base, reporterUid: DUDI_UID, createdAt: serverTimestamp() }));
  await assertSucceeds(userDb.collection("adminReports").doc("rep_5").set({ ...base, reporterUid: OTHER_UID, createdAt: serverTimestamp() }));
  // Only admin updates, and only status
  await assertFails(userDb.collection("adminReports").doc("rep_1").update({ status: "resolved" }));
  await assertSucceeds(adminDb.collection("adminReports").doc("rep_1").update({ status: "resolved" }));
  await assertFails(adminDb.collection("adminReports").doc("rep_1").update({ details: "שונה" }));
});
