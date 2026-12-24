const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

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

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const past = new Date(Date.now() - 2000);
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

test("Shared /articles collection is read-only for signed-in users and closed to clients for writes", async () => {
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

  await assertFails(unauthDb.collection("articles").get());
  await assertFails(unauthDb.collection("articles").doc("art_rss_001").get());

  await assertSucceeds(dudiDb.collection("articles").get());
  await assertSucceeds(dudiDb.collection("articles").doc("art_rss_001").get());

  await assertFails(
    dudiDb.collection("articles").doc("art_hacked").set({
      headline: "מזויף",
      sourceUrl: "https://evil.example",
    })
  );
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

  // Unauthenticated denied
  await assertFails(commentsRef(unauthDb).get());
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
      createdAt: past,
    })
  );

  // Signed-in users can read/list comments
  await assertSucceeds(commentsRef(otherDb).get());
  await assertSucceeds(commentsRef(otherDb).doc("c_1").get());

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

  // Over-limit comment (>1000 chars) rejected
  await assertFails(
    commentsRef(dudiDb).doc("c_long").set({
      articleId: "art_001",
      authorUid: DUDI_UID,
      authorName: "דודי",
      text: "א".repeat(1001),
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

  // Updates disabled
  await assertFails(commentsRef(dudiDb).doc("c_1").update({ text: "ערוך" }));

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
      createdAt: past,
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
  await assertFails(
    chat.collection("messages").doc("assistant_hack").set({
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
