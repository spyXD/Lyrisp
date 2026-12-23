const { guard } = require("./_guard");
const { googleToken } = require("./_maintenance");

const PROJECT_ID = "zennith-app-d24c6";
const FS = "https://firestore.googleapis.com/v1/projects/" + PROJECT_ID + "/databases/(default)/documents";
const CACHE_MS = 60 * 1000;

const DEFAULT_RELEASE = {
  appVersion: "0.1",
  patchVersion: "2026.12.22.1",
  minSupportedVersion: "0.1",
  mandatory: false,
  releaseNotes: "Initial Desktop Release",
  releasePage: "https://github.com/spyXD/Lyrisp/releases/latest",
  downloadUrls: {},
  hotPatch: {}
};

let releaseCache = { data: null, exp: 0 };

function readStr(fields, key, fallback = "") {
  const f = fields && fields[key];
  return f && f.stringValue !== undefined ? String(f.stringValue) : fallback;
}

function readBool(fields, key, fallback = false) {
  const f = fields && fields[key];
  return f && f.booleanValue !== undefined ? Boolean(f.booleanValue) : fallback;
}

const TRUSTED_REPO_PREFIXES = ["/spyxd/lyrisp/", "/spyxd/zennith-pc-/"];
const TRUSTED_APP_HOSTS = new Set(["lyrisp.vercel.app", "zennith-pc-public-two.vercel.app"]);

function safeTrustedUrl(raw) {
  const s = String(raw || "").trim();
  if (!s || !s.startsWith("https://")) return "";
  try {
    const u = new URL(s);
    if (u.protocol !== "https:" || !u.host) return "";
    const host = u.hostname.toLowerCase();
    const path = u.pathname.toLowerCase();
    if (TRUSTED_APP_HOSTS.has(host)) return s;
    if ((host === "github.com" || host === "raw.githubusercontent.com") && TRUSTED_REPO_PREFIXES.some((p) => path.startsWith(p))) {
      return s;
    }
    return "";
  } catch (err) {
    return "";
  }
}

function normalizeRelease(raw) {
  const r = raw && typeof raw === "object" ? raw : {};
  const du = r.downloadUrls && typeof r.downloadUrls === "object" ? r.downloadUrls : {};
  const hp = r.hotPatch && typeof r.hotPatch === "object" ? r.hotPatch : {};
  const sha = String(hp.enginePySha256 || "").trim().toLowerCase();
  const validSha = /^[a-f0-9]{64}$/.test(sha) ? sha : "";
  const safeEngineUrl = validSha ? safeTrustedUrl(hp.enginePyUrl) : "";
  return {
    appVersion: String(r.appVersion || DEFAULT_RELEASE.appVersion),
    patchVersion: String(r.patchVersion || DEFAULT_RELEASE.patchVersion),
    minSupportedVersion: String(r.minSupportedVersion || DEFAULT_RELEASE.minSupportedVersion),
    mandatory: Boolean(r.mandatory),
    releaseNotes: String(r.releaseNotes || DEFAULT_RELEASE.releaseNotes),
    releasePage: safeTrustedUrl(r.releasePage) || DEFAULT_RELEASE.releasePage,
    downloadUrls: {
      windows_standard: safeTrustedUrl(du.windows_standard),
      windows_deluxe: safeTrustedUrl(du.windows_deluxe),
      macos_arm_standard: safeTrustedUrl(du.macos_arm_standard),
      macos_arm_deluxe: safeTrustedUrl(du.macos_arm_deluxe),
      macos_intel: safeTrustedUrl(du.macos_intel)
    },
    hotPatch: {
      version: String(hp.version || ""),
      slangDictUrl: safeTrustedUrl(hp.slangDictUrl),
      enginePyUrl: safeEngineUrl,
      enginePySha256: safeEngineUrl ? validSha : "",
      automixModelUrl: safeTrustedUrl(hp.automixModelUrl)
    }
  };
}

module.exports = async (req, res) => {
  res.setHeader("Cache-Control", "no-store");
  if (!guard(req, res, "patch", 120, 60 * 1000)) return;
  if (req.method !== "GET") {
    res.status(405).json({ error: "method_not_allowed" });
    return;
  }

  const now = Date.now();
  if (releaseCache.data && now < releaseCache.exp) {
    res.status(200).json(releaseCache.data);
    return;
  }

  if (!process.env.FIREBASE_SERVICE_ACCOUNT) {
    res.status(200).json(DEFAULT_RELEASE);
    return;
  }

  try {
    const token = await googleToken();
    const got = await fetch(FS + "/config/app_release", {
      headers: { Authorization: "Bearer " + token },
      signal: AbortSignal.timeout(6000)
    });
    if (got.status === 404) {
      releaseCache = { data: DEFAULT_RELEASE, exp: now + CACHE_MS };
      res.status(200).json(DEFAULT_RELEASE);
      return;
    }
    if (!got.ok) throw new Error("firestore get app_release " + got.status);
    const f = (await got.json()).fields || {};
    const rawJson = readStr(f, "releaseJson");
    let parsed = null;
    if (rawJson) {
      try { parsed = JSON.parse(rawJson); } catch (err) { parsed = null; }
    }
    const data = parsed
      ? normalizeRelease(parsed)
      : normalizeRelease({
          appVersion: readStr(f, "appVersion", DEFAULT_RELEASE.appVersion),
          patchVersion: readStr(f, "patchVersion", DEFAULT_RELEASE.patchVersion),
          minSupportedVersion: readStr(f, "minSupportedVersion", DEFAULT_RELEASE.minSupportedVersion),
          mandatory: readBool(f, "mandatory", false),
          releaseNotes: readStr(f, "releaseNotes", DEFAULT_RELEASE.releaseNotes),
          releasePage: readStr(f, "releasePage", DEFAULT_RELEASE.releasePage)
        });
    releaseCache = { data, exp: now + CACHE_MS };
    res.status(200).json(data);
  } catch (error) {
    res.status(200).json(releaseCache.data || DEFAULT_RELEASE);
  }
};
