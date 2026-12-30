import { initializeApp, cert } from "firebase-admin/app";
import { getFirestore } from "firebase-admin/firestore";

const DATABASE_ID =
  process.env.FIREBASE_DATABASE_ID ||
  "ai-studio-android-aipulse-270afc62-1d29-4fbc-8d37-08b336efbfcc";
const FIREBASE_SERVICE_ACCOUNT = process.env.FIREBASE_SERVICE_ACCOUNT || "";
const STALE_THRESHOLD_MS = (() => { const v = Number(process.env.STALE_THRESHOLD_MINUTES || "20"); return (Number.isFinite(v) && v > 0 ? v : 20) * 60 * 1000; })();

let app;
if (FIREBASE_SERVICE_ACCOUNT) {
  app = initializeApp({ credential: cert(JSON.parse(FIREBASE_SERVICE_ACCOUNT)) });
} else {
  app = initializeApp({ projectId: "gen-lang-client-0655823956" });
}
const db = getFirestore(app, DATABASE_ID);

async function main() {
  const healthSnap = await db.collection("meta").doc("health").get();
  if (!healthSnap.exists) {
    console.log("meta/health missing — triggering backup news fetch.");
    process.stdout.write("SHOULD_TRIGGER=true\n");
    return;
  }

  const data = healthSnap.data() || {};
  const lastRunAtMs = Number(data.lastRunAtMs || 0);
  const ageMs = Date.now() - lastRunAtMs;
  const ageMinutes = Math.round(ageMs / 60000);

  if (!Number.isFinite(lastRunAtMs) || lastRunAtMs <= 0 || ageMs > STALE_THRESHOLD_MS) {
    console.log(`Server health is stale (${ageMinutes}m old, threshold ${Math.round(STALE_THRESHOLD_MS / 60000)}m) — triggering backup news fetch.`);
    process.stdout.write("SHOULD_TRIGGER=true\n");
  } else {
    console.log(`Server health is fresh (${ageMinutes}m old, status=${data.status || "ok"}) — no backup trigger needed.`);
    process.stdout.write("SHOULD_TRIGGER=false\n");
  }
}

main().catch((err) => {
  console.error("Watchdog check failed:", err?.message || err);
  const quotaExhausted =
    err?.code === 8 ||
    err?.code === "resource-exhausted" ||
    /RESOURCE_EXHAUSTED|Quota limit exceeded/i.test(String(err?.message || err || ""));
  if (quotaExhausted) {
    // Dispatching a news run cannot help while the daily Firestore read
    // quota is exhausted; it only burns Actions minutes and more failed
    // Firestore attempts every 30 minutes until the Pacific reset.
    console.log("Firestore quota exhausted; not dispatching a recovery run.");
    process.stdout.write("SHOULD_TRIGGER=false\n");
    return;
  }
  // Fail open to let workflow decide safely rather than hiding stale state
  process.stdout.write("SHOULD_TRIGGER=true\n");
});
