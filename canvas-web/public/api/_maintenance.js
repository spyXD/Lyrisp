const crypto = require("crypto");
const { getClientIp } = require("./_guard");

const PROJECT_ID = "zennith-app-d24c6";
const FS = "https://firestore.googleapis.com/v1/projects/" + PROJECT_ID + "/databases/(default)/documents";
const DOC_URL = FS + "/config/maintenance";
const AUTH_URL = FS + "/config/admin_auth";
const CACHE_MS = 5000;
const AUTH_CACHE_MS = 10000;
const SESSION_SECONDS = 24 * 60 * 60; // 24-hour admin session
const MAX_FAILED_ATTEMPTS = 5;
const LOCKOUT_MS = 15 * 60 * 1000; // 15-minute global lockout across all serverless instances
const MAX_ACTIVE_SESSIONS = 20;

const tokenCache = { value: "", exp: 0 };
let stateCache = { value: { on: false, message: "", by: "" }, exp: 0 };
let authCache = { value: null, exp: 0 };

function b64u(obj) {
  return Buffer.from(JSON.stringify(obj)).toString("base64url");
}

function parseDeviceLabel(uaRaw) {
  const ua = String(uaRaw || "");
  let os = "Unknown OS";
  if (/iPhone/i.test(ua)) os = "iPhone";
  else if (/iPad/i.test(ua)) os = "iPad";
  else if (/Android/i.test(ua)) os = "Android";
  else if (/Windows NT 10|Windows NT 11/i.test(ua)) os = "Windows";
  else if (/Windows/i.test(ua)) os = "Windows";
  else if (/Macintosh|Mac OS X/i.test(ua)) os = "macOS";
  else if (/Linux/i.test(ua)) os = "Linux";

  let browser = "Browser";
  if (/Edg\//i.test(ua)) browser = "Edge";
  else if (/OPR\/|Opera/i.test(ua)) browser = "Opera";
  else if (/Firefox\//i.test(ua)) browser = "Firefox";
  else if (/Chrome\//i.test(ua) && !/Edg\//i.test(ua)) browser = "Chrome";
  else if (/Safari\//i.test(ua) && !/Chrome\//i.test(ua)) browser = "Safari";

  return os + " · " + browser;
}

function extractClientMeta(req) {
  const ip = getClientIp(req);
  const device = parseDeviceLabel(req && req.headers ? req.headers["user-agent"] : "");
  const country = String((req && req.headers && req.headers["x-vercel-ip-country"]) || "").trim();
  const cityRaw = String((req && req.headers && req.headers["x-vercel-ip-city"]) || "").trim();
  let city = "";
  if (cityRaw) {
    try { city = decodeURIComponent(cityRaw); } catch (err) { city = cityRaw; }
  }
  const location = [city, country].filter(Boolean).join(", ") || "Unknown";
  return {
    ip: String(ip || "unknown").slice(0, 64),
    device: device.slice(0, 64),
    location: location.slice(0, 80)
  };
}

function parseSessionsList(rawStr) {
  if (!rawStr) return [];
  try {
    const arr = JSON.parse(rawStr);
    if (!Array.isArray(arr)) return [];
    const nowSec = Math.floor(Date.now() / 1000);
    return arr
      .filter((s) => s && typeof s === "object" && s.sid && Number(s.exp || 0) > nowSec)
      .slice(-MAX_ACTIVE_SESSIONS);
  } catch (err) {
    return [];
  }
}

async function googleToken() {
  const now = Math.floor(Date.now() / 1000);
  if (tokenCache.value && tokenCache.exp - 60 > now) return tokenCache.value;
  const sa = JSON.parse(process.env.FIREBASE_SERVICE_ACCOUNT);
  const head = b64u({ alg: "RS256", typ: "JWT" });
  const claim = b64u({
    iss: sa.client_email,
    scope: "https://www.googleapis.com/auth/datastore",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600
  });
  const sig = crypto.createSign("RSA-SHA256").update(head + "." + claim).sign(sa.private_key).toString("base64url");
  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: head + "." + claim + "." + sig
    }),
    signal: AbortSignal.timeout(8000)
  });
  const json = await res.json();
  if (!res.ok || !json.access_token) throw new Error("google token " + res.status);
  tokenCache.value = json.access_token;
  tokenCache.exp = now + (json.expires_in || 3600);
  return tokenCache.value;
}

function parse(doc) {
  const f = (doc && doc.fields) || {};
  return {
    on: !!(f.enabled && f.enabled.booleanValue === true),
    message: f.message && f.message.stringValue ? f.message.stringValue : "",
    by: f.by && f.by.stringValue ? f.by.stringValue : ""
  };
}

async function getMaintenance(fresh) {
  const now = Date.now();
  if (!fresh && now < stateCache.exp) return stateCache.value;
  try {
    const token = await googleToken();
    const res = await fetch(DOC_URL, {
      headers: { Authorization: "Bearer " + token },
      signal: AbortSignal.timeout(5000)
    });
    let value = null;
    if (res.status === 404) value = { on: false, message: "", by: "" };
    else if (res.ok) value = parse(await res.json());
    if (value) {
      stateCache = { value, exp: now + CACHE_MS };
      return value;
    }
  } catch (error) {}
  return stateCache.value;
}

async function setMaintenance(on, message, by) {
  const token = await googleToken();
  const cleanMessage = String(message || "").trim().slice(0, 200);
  const cleanBy = String(by || "").slice(0, 100);
  const res = await fetch(
    DOC_URL + "?updateMask.fieldPaths=enabled&updateMask.fieldPaths=message&updateMask.fieldPaths=by&updateMask.fieldPaths=updatedAt",
    {
      method: "PATCH",
      headers: { Authorization: "Bearer " + token, "Content-Type": "application/json" },
      body: JSON.stringify({
        fields: {
          enabled: { booleanValue: !!on },
          message: { stringValue: cleanMessage },
          by: { stringValue: cleanBy },
          updatedAt: { timestampValue: new Date().toISOString() }
        }
      }),
      signal: AbortSignal.timeout(8000)
    }
  );
  if (!res.ok) throw new Error("firestore patch " + res.status);
  const value = { on: !!on, message: cleanMessage, by: cleanBy };
  stateCache = { value, exp: Date.now() + CACHE_MS };
  return value;
}

function signAdminSession(tokenVersion, sid) {
  const secret = process.env.SESSION_SECRET;
  const exp = Math.floor(Date.now() / 1000) + SESSION_SECONDS;
  const sessionId = String(sid || crypto.randomBytes(8).toString("hex"));
  const payload = { uid: "admin", name: "Admin", tv: String(tokenVersion || "init"), sid: sessionId, exp };
  const body = Buffer.from(JSON.stringify(payload)).toString("base64url");
  const sig = crypto.createHmac("sha256", secret).update(body).digest("base64url");
  return { token: body + "." + sig, exp, sid: sessionId };
}

function readSession(req) {
  if (!process.env.SESSION_SECRET) return null;
  const header = String(req.headers.authorization || "");
  const token = header.startsWith("Bearer ") ? header.slice(7) : "";
  const parts = token.split(".");
  if (parts.length !== 2) return null;
  const want = crypto.createHmac("sha256", process.env.SESSION_SECRET).update(parts[0]).digest("base64url");
  const a = Buffer.from(parts[1]);
  const b = Buffer.from(want);
  if (a.length !== b.length || !crypto.timingSafeEqual(a, b)) return null;
  try {
    const payload = JSON.parse(Buffer.from(parts[0], "base64url").toString());
    return payload.uid && payload.exp > Date.now() / 1000 ? payload : null;
  } catch (error) {
    return null;
  }
}

async function isAdminUid(uid) {
  return String(uid) === "admin";
}

function hashAdminPassword(password) {
  const salt = crypto.randomBytes(16).toString("hex");
  const hash = crypto.scryptSync(String(password), salt, 64).toString("hex");
  return "scrypt:" + salt + ":" + hash;
}

function verifyScrypt(password, stored) {
  const parts = String(stored || "").split(":");
  if (parts.length !== 3 || parts[0] !== "scrypt") return false;
  const want = Buffer.from(parts[2], "hex");
  const got = crypto.scryptSync(String(password), parts[1], 64);
  return want.length === got.length && crypto.timingSafeEqual(want, got);
}

function isStrongPassword(password) {
  const s = String(password || "");
  return s.length >= 12 && s.length <= 128 && /[A-Za-z]/.test(s) && /[0-9]/.test(s);
}

async function getAdminAuthDoc(useCache = false) {
  const now = Date.now();
  if (useCache && authCache.value && now < authCache.exp) {
    return authCache.value;
  }
  let token;
  let res;
  try {
    token = await googleToken();
    res = await fetch(AUTH_URL, {
      headers: { Authorization: "Bearer " + token },
      signal: AbortSignal.timeout(8000)
    });
  } catch (error) {
    return { ok: false, unavailable: true };
  }
  if (res.status === 404) {
    const empty = {
      ok: true,
      token,
      exists: false,
      passwordHash: "",
      tokenVersion: "init",
      failedAttempts: 0,
      lockedUntilMs: 0,
      sessions: []
    };
    authCache = { value: empty, exp: now + AUTH_CACHE_MS };
    return empty;
  }
  if (!res.ok) {
    return { ok: false, unavailable: true };
  }
  const doc = await res.json();
  const f = (doc && doc.fields) || {};
  const str = (k, fb = "") => (f[k] && f[k].stringValue !== undefined ? String(f[k].stringValue) : fb);
  const num = (k) => {
    if (!f[k]) return 0;
    if (f[k].integerValue !== undefined) return Number(f[k].integerValue) || 0;
    if (f[k].doubleValue !== undefined) return Number(f[k].doubleValue) || 0;
    return 0;
  };
  const parsed = {
    ok: true,
    token,
    exists: true,
    passwordHash: str("passwordHash", ""),
    tokenVersion: str("tokenVersion", "init") || "init",
    failedAttempts: num("failedAttempts"),
    lockedUntilMs: num("lockedUntilMs"),
    sessions: parseSessionsList(str("sessionsJson", "[]"))
  };
  authCache = { value: parsed, exp: now + AUTH_CACHE_MS };
  return parsed;
}

async function patchLockoutState(token, failedAttempts, lockedUntilMs) {
  try {
    const mask = "updateMask.fieldPaths=failedAttempts&updateMask.fieldPaths=lockedUntilMs";
    await fetch(AUTH_URL + "?" + mask, {
      method: "PATCH",
      headers: { Authorization: "Bearer " + token, "Content-Type": "application/json" },
      body: JSON.stringify({
        fields: {
          failedAttempts: { integerValue: String(Math.max(0, Math.round(failedAttempts))) },
          lockedUntilMs: { integerValue: String(Math.max(0, Math.round(lockedUntilMs))) }
        }
      }),
      signal: AbortSignal.timeout(5000)
    });
    authCache = { value: null, exp: 0 };
  } catch (error) {}
}

async function patchSessionsList(token, sessions) {
  const clean = sessions.slice(-MAX_ACTIVE_SESSIONS);
  const mask = "updateMask.fieldPaths=sessionsJson";
  const wr = await fetch(AUTH_URL + "?" + mask, {
    method: "PATCH",
    headers: { Authorization: "Bearer " + token, "Content-Type": "application/json" },
    body: JSON.stringify({
      fields: {
        sessionsJson: { stringValue: JSON.stringify(clean).slice(0, 16000) }
      }
    }),
    signal: AbortSignal.timeout(8000)
  });
  if (!wr.ok) throw new Error("firestore patch sessions " + wr.status);
  authCache = { value: null, exp: 0 };
  return clean;
}

async function registerAdminSession(req, tokenVersion, resetOthers = false) {
  const signed = signAdminSession(tokenVersion);
  const meta = extractClientMeta(req);
  const nowIso = new Date().toISOString();
  const entry = {
    sid: signed.sid,
    device: meta.device,
    ip: meta.ip,
    location: meta.location,
    createdAt: nowIso,
    lastSeenAt: nowIso,
    exp: signed.exp
  };
  try {
    const auth = await getAdminAuthDoc(false);
    const token = auth.ok && auth.token ? auth.token : await googleToken();
    const prev = !resetOthers && auth.ok && Array.isArray(auth.sessions) ? auth.sessions : [];
    const next = prev.filter((s) => s.sid !== entry.sid).concat([entry]);
    await patchSessionsList(token, next);
  } catch (err) {}
  return signed;
}

async function listActiveAdminSessions(currentSid) {
  const auth = await getAdminAuthDoc(false);
  if (!auth.ok) return [];
  return (auth.sessions || [])
    .slice()
    .sort((a, b) => String(b.lastSeenAt || b.createdAt || "").localeCompare(String(a.lastSeenAt || a.createdAt || "")))
    .map((s) => ({
      sid: String(s.sid || ""),
      device: String(s.device || "Unknown"),
      ip: String(s.ip || "unknown"),
      location: String(s.location || "Unknown"),
      createdAt: String(s.createdAt || ""),
      lastSeenAt: String(s.lastSeenAt || s.createdAt || ""),
      expiresAt: s.exp ? new Date(Number(s.exp) * 1000).toISOString() : "",
      isCurrent: Boolean(currentSid && String(s.sid) === String(currentSid))
    }));
}

async function revokeSingleAdminSession(sid) {
  const cleanSid = String(sid || "").trim();
  if (!/^[a-f0-9]{8,40}$/i.test(cleanSid)) return { ok: false, error: "bad_sid" };
  const auth = await getAdminAuthDoc(false);
  if (!auth.ok) return { ok: false, error: "auth_store_unavailable" };
  const next = (auth.sessions || []).filter((s) => String(s.sid) !== cleanSid);
  await patchSessionsList(auth.token, next);
  return { ok: true, remaining: next.length };
}

async function isSessionCurrent(session, req = null) {
  if (!session || String(session.uid) !== "admin") return false;
  const auth = await getAdminAuthDoc(true);
  if (!auth.ok) return false; // fail closed
  const currentTv = auth.tokenVersion || "init";
  const gotTv = String(session.tv || "init");
  const a = Buffer.from(gotTv);
  const b = Buffer.from(String(currentTv));
  if (a.length !== b.length || !crypto.timingSafeEqual(a, b)) return false;

  // Enforce per-device session revocation if session carries sid
  if (session.sid) {
    const sessions = auth.sessions || [];
    const hit = sessions.find((s) => String(s.sid) === String(session.sid));
    if (!hit) return false;
    // Update lastSeenAt at most once every 2 minutes to save Firestore writes
    const lastMs = hit.lastSeenAt ? Date.parse(hit.lastSeenAt) : 0;
    if (req && (!lastMs || Date.now() - lastMs > 2 * 60 * 1000)) {
      const meta = extractClientMeta(req);
      hit.lastSeenAt = new Date().toISOString();
      hit.ip = meta.ip;
      hit.location = meta.location;
      patchSessionsList(auth.token, sessions).catch(() => {});
    }
  }
  return true;
}

async function isMaintenance(req) {
  if (!process.env.FIREBASE_SERVICE_ACCOUNT) return false;
  const state = await getMaintenance(false);
  if (!state.on) return false;
  if (req) {
    const session = readSession(req);
    if (session && (await isSessionCurrent(session))) return false;
  }
  return true;
}

async function verifyAdminPassword(input) {
  const pwd = String(input || "");
  if (!pwd) return { ok: false, configured: false };

  const auth = await getAdminAuthDoc(false);
  if (!auth.ok) {
    return { ok: false, configured: true, unavailable: true };
  }

  const now = Date.now();
  if (auth.lockedUntilMs > now) {
    return {
      ok: false,
      configured: true,
      locked: true,
      retryAfterSec: Math.max(1, Math.ceil((auth.lockedUntilMs - now) / 1000))
    };
  }

  let matched = false;
  if (auth.passwordHash) {
    matched = verifyScrypt(pwd, auth.passwordHash);
  } else {
    const envPwd = String(process.env.ADMIN_PASSWORD || "");
    if (!envPwd) return { ok: false, configured: false };
    const a = crypto.createHash("sha256").update(pwd).digest();
    const b = crypto.createHash("sha256").update(envPwd).digest();
    matched = crypto.timingSafeEqual(a, b);
  }

  if (!matched) {
    const nextFails = (auth.failedAttempts || 0) + 1;
    const nextLock = nextFails >= MAX_FAILED_ATTEMPTS ? now + LOCKOUT_MS : 0;
    await patchLockoutState(auth.token, nextFails, nextLock);
    return {
      ok: false,
      configured: true,
      locked: nextLock > 0,
      retryAfterSec: nextLock > 0 ? Math.ceil(LOCKOUT_MS / 1000) : 0,
      attemptsRemaining: Math.max(0, MAX_FAILED_ATTEMPTS - nextFails)
    };
  }

  if (auth.failedAttempts > 0 || auth.lockedUntilMs > 0) {
    await patchLockoutState(auth.token, 0, 0);
  }
  const tv = auth.tokenVersion || "init";
  return { ok: true, configured: true, tokenVersion: tv };
}

async function updateAdminPassword(newPassword, req = null) {
  const token = await googleToken();
  const passwordHash = hashAdminPassword(newPassword);
  const tokenVersion = crypto.randomBytes(16).toString("hex");
  const updatedAt = new Date().toISOString();
  const signed = signAdminSession(tokenVersion);
  const meta = extractClientMeta(req);
  const sessions = [
    {
      sid: signed.sid,
      device: meta.device,
      ip: meta.ip,
      location: meta.location,
      createdAt: updatedAt,
      lastSeenAt: updatedAt,
      exp: signed.exp
    }
  ];
  const wr = await fetch(AUTH_URL, {
    method: "PATCH",
    headers: { Authorization: "Bearer " + token, "Content-Type": "application/json" },
    body: JSON.stringify({
      fields: {
        passwordHash: { stringValue: passwordHash },
        tokenVersion: { stringValue: tokenVersion },
        failedAttempts: { integerValue: "0" },
        lockedUntilMs: { integerValue: "0" },
        sessionsJson: { stringValue: JSON.stringify(sessions) },
        updatedAt: { stringValue: updatedAt }
      }
    }),
    signal: AbortSignal.timeout(8000)
  });
  if (!wr.ok) throw new Error("firestore patch admin_auth " + wr.status);
  authCache = { value: null, exp: 0 };
  return { tokenVersion, updatedAt, token: signed.token, exp: signed.exp, sid: signed.sid };
}

async function revokeAllAdminSessions() {
  const token = await googleToken();
  const tokenVersion = crypto.randomBytes(16).toString("hex");
  const updatedAt = new Date().toISOString();
  const mask = "updateMask.fieldPaths=tokenVersion&updateMask.fieldPaths=sessionsJson&updateMask.fieldPaths=updatedAt";
  const wr = await fetch(AUTH_URL + "?" + mask, {
    method: "PATCH",
    headers: { Authorization: "Bearer " + token, "Content-Type": "application/json" },
    body: JSON.stringify({
      fields: {
        tokenVersion: { stringValue: tokenVersion },
        sessionsJson: { stringValue: "[]" },
        updatedAt: { stringValue: updatedAt }
      }
    }),
    signal: AbortSignal.timeout(8000)
  });
  if (!wr.ok) throw new Error("firestore revoke sessions " + wr.status);
  authCache = { value: null, exp: 0 };
  return { tokenVersion, updatedAt };
}

module.exports = {
  googleToken,
  getMaintenance,
  setMaintenance,
  isMaintenance,
  signAdminSession,
  registerAdminSession,
  listActiveAdminSessions,
  revokeSingleAdminSession,
  readSession,
  isAdminUid,
  isSessionCurrent,
  hashAdminPassword,
  isStrongPassword,
  verifyAdminPassword,
  updateAdminPassword,
  revokeAllAdminSessions
};
