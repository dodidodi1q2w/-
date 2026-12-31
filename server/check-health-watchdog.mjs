import { initializeApp, cert } from "firebase-admin/app";
import { getFirestore } from "firebase-admin/firestore";
import { evaluateWatchdogHealth } from "./policy-utils.mjs";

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
  // Exactly one Firestore read (meta/health): the monitor verdict must not
  // burn the free daily read quota it is trying to protect.
  const healthSnap = await db.collection("meta").doc("health").get();
  const data = healthSnap.exists ? healthSnap.data() || {} : null;
  const verdict = evaluateWatchdogHealth(data, {
    nowMs: Date.now(),
    staleThresholdMs: STALE_THRESHOLD_MS,
  });

  // A fresh-but-failed health doc (green runs repeatedly saving 0 for a
  // failure reason) is a failure, not a success — surface it explicitly.
  console.log(
    `MONITOR_VERDICT=${verdict.verdict} reason=${verdict.reason}` +
      (verdict.ageMinutes != null ? ` healthAgeMinutes=${verdict.ageMinutes}` : "") +
      (verdict.savedZeroReason ? ` savedZeroReason=${verdict.savedZeroReason}` : "") +
      (verdict.consecutiveSavedZeroCycles
        ? ` consecutiveSavedZero=${verdict.consecutiveSavedZeroCycles}`
        : ""),
  );
  if (verdict.verdict === "failed") {
    console.log(
      verdict.shouldTrigger
        ? "Server health FAILED — triggering backup news fetch."
        : "Server health FAILED but dispatch cannot fix it (quota) — not triggering.",
    );
  } else if (verdict.verdict === "degraded") {
    console.log("Server health degraded — main loop is alive, no backup trigger needed.");
  } else {
    console.log("Server health is fresh — no backup trigger needed.");
  }
  process.stdout.write(`SHOULD_TRIGGER=${verdict.shouldTrigger ? "true" : "false"}\n`);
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
    console.log("MONITOR_VERDICT=failed reason=firestore_read_quota_exhausted");
    console.log("Firestore quota exhausted; not dispatching a recovery run.");
    process.stdout.write("SHOULD_TRIGGER=false\n");
    return;
  }
  // Fail open to let workflow decide safely rather than hiding stale state
  console.log("MONITOR_VERDICT=failed reason=watchdog_check_error");
  process.stdout.write("SHOULD_TRIGGER=true\n");
});
