/**
 * AI Pulse — External Watchdog Cloudflare Worker (READY TO DEPLOY, NOT DEPLOYED)
 *
 * Purpose:
 *   If GitHub Actions' internal cron stalls or skips runs, this free Cloudflare Worker
 *   checks the latest run of `news.yml` via the GitHub API. Only if NO run is currently
 *   queued/in_progress AND the last run started more than STALE_THRESHOLD_MINUTES ago,
 *   it triggers `workflow_dispatch` on `news.yml`.
 *
 * Security:
 *   - ZERO tokens hardcoded here!
 *   - Store secrets strictly in Cloudflare Worker Secrets:
 *       GITHUB_TOKEN   (fine-grained PAT with Actions: Read & Write on this repo only)
 *       GITHUB_OWNER   (e.g. "your-github-username")
 *       GITHUB_REPO    (e.g. "ai-pulse")
 *       GITHUB_BRANCH  (optional, default: "main")
 *       MANUAL_SECRET  (optional, guards manual HTTP calls to this worker)
 */

const WORKFLOW_FILE = "news.yml";
const DEFAULT_STALE_MINUTES = 20;

async function checkAndTrigger(env) {
  const owner = (env.GITHUB_OWNER || "").trim();
  const repo = (env.GITHUB_REPO || "").trim();
  const token = (env.GITHUB_TOKEN || "").trim();
  const branch = (env.GITHUB_BRANCH || "main").trim();
  const staleMinutes = Number(env.STALE_THRESHOLD_MINUTES || DEFAULT_STALE_MINUTES);
  const staleMs = Math.max(10, staleMinutes) * 60 * 1000;

  if (!owner || !repo || !token) {
    return {
      ok: false,
      action: "skipped_missing_config",
      message: "Set GITHUB_OWNER, GITHUB_REPO, and GITHUB_TOKEN secrets in Cloudflare.",
    };
  }

  const headers = {
    Authorization: `Bearer ${token}`,
    Accept: "application/vnd.github+json",
    "User-Agent": "AI-Pulse-Watchdog-Worker/1.0",
    "X-GitHub-Api-Version": "2022-11-28",
  };

  // 1) Inspect latest workflow run to avoid duplicate/overlapping dispatches
  const runsUrl = `https://api.github.com/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/actions/workflows/${WORKFLOW_FILE}/runs?per_page=1`;
  const runsRes = await fetch(runsUrl, { method: "GET", headers });
  if (!runsRes.ok) {
    return {
      ok: false,
      action: "error_checking_runs",
      status: runsRes.status,
    };
  }

  const runsData = await runsRes.json();
  const latest = Array.isArray(runsData?.workflow_runs) ? runsData.workflow_runs[0] : null;

  if (latest) {
    if (latest.status === "queued" || latest.status === "in_progress") {
      return {
        ok: true,
        action: "skipped_already_running",
        latestStatus: latest.status,
      };
    }
    const lastStartedMs = Date.parse(latest.run_started_at || latest.created_at || "");
    if (Number.isFinite(lastStartedMs) && Date.now() - lastStartedMs < staleMs) {
      return {
        ok: true,
        action: "skipped_fresh",
        ageMinutes: Math.round((Date.now() - lastStartedMs) / 60000),
      };
    }
  }

  // 2) Dispatch news.yml (main workflow enforces concurrency + atomic dedupe)
  const dispatchUrl = `https://api.github.com/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/actions/workflows/${WORKFLOW_FILE}/dispatches`;
  const dispatchRes = await fetch(dispatchUrl, {
    method: "POST",
    headers: { ...headers, "Content-Type": "application/json" },
    body: JSON.stringify({ ref: branch }),
  });

  if (!dispatchRes.ok) {
    return {
      ok: false,
      action: "error_dispatch",
      status: dispatchRes.status,
    };
  }

  return {
    ok: true,
    action: "dispatched",
    branch,
  };
}

export default {
  async scheduled(_event, env, ctx) {
    ctx.waitUntil(
      checkAndTrigger(env).then((result) => {
        console.log("AI Pulse watchdog scheduled result:", JSON.stringify(result));
      })
    );
  },

  async fetch(request, env) {
    // Require MANUAL_SECRET on HTTP requests so public traffic cannot spam GitHub API
    const expected = (env.MANUAL_SECRET || "").trim();
    if (!expected) {
      return new Response("Manual HTTP trigger disabled (set MANUAL_SECRET to enable).", {
        status: 403,
      });
    }
    const provided = request.headers.get("x-watchdog-secret") || "";
    if (provided !== expected) {
      return new Response("Unauthorized", { status: 401 });
    }
    const result = await checkAndTrigger(env);
    return new Response(JSON.stringify(result, null, 2), {
      status: result.ok ? 200 : 502,
      headers: { "Content-Type": "application/json; charset=utf-8" },
    });
  },
};
