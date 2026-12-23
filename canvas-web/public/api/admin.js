const { guard } = require("./_guard");
const {
  googleToken,
  readSession,
  isSessionCurrent,
  listActiveAdminSessions,
  revokeSingleAdminSession,
  isStrongPassword,
  verifyAdminPassword,
  updateAdminPassword,
  revokeAllAdminSessions
} = require("./_maintenance");

const PROJECT_ID = "zennith-app-d24c6";
const FS = "https://firestore.googleapis.com/v1/projects/" + PROJECT_ID + "/databases/(default)/documents";
const VIDEO_ID_RE = /^[A-Za-z0-9_-]{4,64}$/;
const ALLOWED_LYRICS_STATUSES = new Set(["approved", "pending", "rejected", "delete"]);

function fsStr(val, maxLen = 24000) {
  return { stringValue: String(val == null ? "" : val).slice(0, maxLen) };
}

function fsInt(val) {
  const n = Number(val);
  return { integerValue: String(Number.isFinite(n) ? Math.round(n) : 0) };
}

function fsDouble(val) {
  const n = Number(val);
  return { doubleValue: Number.isFinite(n) ? n : 0 };
}

function readStr(fields, key, fallback = "") {
  const f = fields && fields[key];
  return f && f.stringValue !== undefined ? String(f.stringValue) : fallback;
}

function readNum(fields, key, fallback = 0) {
  const f = fields && fields[key];
  if (!f) return fallback;
  if (f.integerValue !== undefined) return Number(f.integerValue) || 0;
  if (f.doubleValue !== undefined) return Number(f.doubleValue) || 0;
  return fallback;
}

function readBool(fields, key, fallback = false) {
  const f = fields && fields[key];
  return f && f.booleanValue !== undefined ? Boolean(f.booleanValue) : fallback;
}

function readTs(fields, key) {
  const f = fields && fields[key];
  if (!f) return "";
  if (f.timestampValue !== undefined) return String(f.timestampValue);
  if (f.stringValue !== undefined) return String(f.stringValue);
  return "";
}

function readMapFields(fields, key) {
  const f = fields && fields[key];
  return f && f.mapValue && f.mapValue.fields ? f.mapValue.fields : {};
}

function decodeStringMap(fields, jsonKey, mapKey) {
  const raw = readStr(fields, jsonKey);
  if (raw) {
    try {
      const parsed = JSON.parse(raw);
      if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) return parsed;
    } catch (err) {}
  }
  const mf = readMapFields(fields, mapKey);
  const out = {};
  for (const [k, v] of Object.entries(mf)) {
    if (v && v.stringValue !== undefined) out[k] = String(v.stringValue);
  }
  return out;
}

function parseBody(req) {
  if (req.body && typeof req.body === "object") return req.body;
  if (typeof req.body === "string" && req.body.trim()) {
    try {
      const parsed = JSON.parse(req.body);
      return parsed && typeof parsed === "object" ? parsed : null;
    } catch (err) {
      return null;
    }
  }
  return null;
}

function getParam(req, url, key, fallback = "") {
  const q = req.query && typeof req.query === "object" ? req.query : {};
  if (q[key] !== undefined) return String(q[key]);
  const v = url.searchParams.get(key);
  return v !== null ? String(v) : fallback;
}

function csvCell(v) {
  let s = String(v == null ? "" : v);
  if (/^[=+\-@\t\r]/.test(s)) s = "'" + s;
  if (/[",\r\n]/.test(s)) return '"' + s.replace(/"/g, '""') + '"';
  return s;
}

function normalizeLinesJsonForAdmin(rawStr) {
  try {
    const parsed = JSON.parse(rawStr || "[]");
    if (Array.isArray(parsed)) return JSON.stringify(parsed);
    if (parsed && typeof parsed === "object") {
      const thArr = Array.isArray(parsed.th) ? parsed.th : (Array.isArray(parsed.lines) ? parsed.lines : []);
      const origArr = Array.isArray(parsed.orig) ? parsed.orig : thArr;
      const pronArr = Array.isArray(parsed.pron) ? parsed.pron : [];
      const out = thArr.map((item, idx) => {
        const thTxt = item && typeof item === "object" ? (item.th || item.text || "") : String(item || "");
        const origItem = origArr[idx];
        const origTxt = origItem && typeof origItem === "object" ? (origItem.text || "") : String(origItem || "");
        const prItem = pronArr[idx];
        const prTxt = prItem && typeof prItem === "object" ? (prItem.text || prItem.pron || "") : String(prItem || "");
        const ms = item && typeof item === "object" ? Number(item.time_ms || 0) : 0;
        return { time_ms: ms, text: origTxt, pron: prTxt, th: thTxt };
      });
      return JSON.stringify(out);
    }
  } catch (err) {}
  return "[]";
}

const TRUSTED_REPO_PREFIXES = ["/spyxd/lyrisp/", "/spyxd/zennith-pc-/"];
const TRUSTED_APP_HOSTS = new Set(["lyrisp.vercel.app", "zennith-pc-public-two.vercel.app"]);

function isTrustedReleaseUrl(u) {
  const host = u.hostname.toLowerCase();
  const path = u.pathname.toLowerCase();
  if (TRUSTED_APP_HOSTS.has(host)) return true;
  if (host === "github.com" || host === "raw.githubusercontent.com") {
    return TRUSTED_REPO_PREFIXES.some((p) => path.startsWith(p));
  }
  return false;
}

function validateHttpsUrl(raw, maxLen = 1024, trustedOnly = false) {
  const s = String(raw == null ? "" : raw).trim();
  if (!s) return "";
  if (s.length > maxLen || !s.startsWith("https://")) return null;
  try {
    const u = new URL(s);
    if (u.protocol !== "https:" || !u.host) return null;
    if (trustedOnly && !isTrustedReleaseUrl(u)) return null;
    return s;
  } catch (err) {
    return null;
  }
}

function defaultAppRelease() {
  return {
    appVersion: "0.1",
    patchVersion: "2026.12.22.1",
    minSupportedVersion: "0.1",
    mandatory: false,
    releaseNotes: "Initial Desktop Release",
    releasePage: "https://github.com/spyXD/Lyrisp/releases/latest",
    downloadUrls: {
      windows_standard: "",
      windows_deluxe: "",
      macos_arm_standard: "",
      macos_arm_deluxe: "",
      macos_intel: ""
    },
    hotPatch: {
      version: "",
      slangDictUrl: "",
      enginePyUrl: "",
      enginePySha256: "",
      automixModelUrl: ""
    },
    updatedAt: ""
  };
}

function parseMixEventRow(fields) {
  return {
    ts: readTs(fields, "createdAt"),
    user_hash: readStr(fields, "userHash"),
    from_title: readStr(fields, "fromTitle") || readStr(fields, "from_title"),
    to_title: readStr(fields, "toTitle") || readStr(fields, "to_title"),
    rating: readNum(fields, "rating", 0),
    skip_early: readBool(fields, "skipEarly", false),
    bpm_a: readNum(fields, "bpmA", 0),
    bpm_b: readNum(fields, "bpmB", 0),
    bpm_diff: readNum(fields, "bpmDiff", 0),
    key_diff: readNum(fields, "keyDiff", 0),
    energy_a: readNum(fields, "energyA", 0),
    energy_b: readNum(fields, "energyB", 0),
    out_sec: readNum(fields, "outSec", 0),
    out_beat: readNum(fields, "outBeat", 0),
    in_sec: readNum(fields, "inSec", 0),
    in_beat: readNum(fields, "inBeat", 0),
    crossfade_sec: readNum(fields, "crossfadeSec", 0),
    dj_mode: readStr(fields, "djMode", "smart"),
    style: readStr(fields, "style", "blend")
  };
}

async function fetchMixEvents(token, limit) {
  const headers = { Authorization: "Bearer " + token, "Content-Type": "application/json" };
  try {
    const rq = await fetch(FS + ":runQuery", {
      method: "POST",
      headers,
      body: JSON.stringify({
        structuredQuery: {
          from: [{ collectionId: "mix_events" }],
          orderBy: [{ field: { fieldPath: "createdAt" }, direction: "DESCENDING" }],
          limit
        }
      }),
      signal: AbortSignal.timeout(8000)
    });
    if (rq.ok) {
      const rows = await rq.json();
      const out = [];
      for (const row of Array.isArray(rows) ? rows : []) {
        if (row && row.document && row.document.fields) out.push(parseMixEventRow(row.document.fields));
      }
      return out;
    }
  } catch (err) {}

  const r = await fetch(FS + "/mix_events?pageSize=" + Math.min(300, limit), {
    headers: { Authorization: "Bearer " + token },
    signal: AbortSignal.timeout(8000)
  });
  if (!r.ok) return [];
  const data = await r.json();
  const docs = Array.isArray(data.documents) ? data.documents : [];
  return docs.map((d) => parseMixEventRow(d.fields || {}));
}

async function fetchOverview(token) {
  const authHdr = { Authorization: "Bearer " + token };
  const jsonHdr = { Authorization: "Bearer " + token, "Content-Type": "application/json" };

  const [lyricsRes, slangRes, modelRes, releaseRes, mixRows, wrappedRes, missingRes, issuesRes] = await Promise.all([
    fetch(FS + "/songs_lyrics?pageSize=150", { headers: authHdr, signal: AbortSignal.timeout(8000) }).catch(() => null),
    fetch(FS + "/config/slang_dict", { headers: authHdr, signal: AbortSignal.timeout(8000) }).catch(() => null),
    fetch(FS + "/ml_models/automix_latest", { headers: authHdr, signal: AbortSignal.timeout(8000) }).catch(() => null),
    fetch(FS + "/config/app_release", { headers: authHdr, signal: AbortSignal.timeout(8000) }).catch(() => null),
    fetchMixEvents(token, 300),
    fetch(FS + ":runQuery", {
      method: "POST",
      headers: jsonHdr,
      body: JSON.stringify({
        structuredQuery: {
          from: [{ collectionId: "monthly_stats", allDescendants: true }],
          limit: 500
        }
      }),
      signal: AbortSignal.timeout(8000)
    }).catch(() => null),
    fetch(FS + "/missing_lyrics?pageSize=100", { headers: authHdr, signal: AbortSignal.timeout(8000) }).catch(() => null),
    fetch(FS + "/issue_reports?pageSize=100", { headers: authHdr, signal: AbortSignal.timeout(8000) }).catch(() => null)
  ]);

  const lyrics = [];
  if (lyricsRes && lyricsRes.ok) {
    const lData = await lyricsRes.json();
    for (const d of Array.isArray(lData.documents) ? lData.documents : []) {
      const f = d.fields || {};
      const id = readStr(f, "videoId") || String(d.name || "").split("/").pop();
      lyrics.push({
        videoId: id,
        title: readStr(f, "title"),
        artist: readStr(f, "artist"),
        targetLang: readStr(f, "targetLang", "th"),
        status: readStr(f, "status", "pending"),
        provider: readStr(f, "provider"),
        linesJson: normalizeLinesJsonForAdmin(readStr(f, "linesJson", "[]")),
        updatedAt: readStr(f, "updatedAt")
      });
    }
    lyrics.sort((a, b) => {
      if (a.status !== b.status) {
        if (a.status === "pending") return -1;
        if (b.status === "pending") return 1;
      }
      return String(b.updatedAt || "").localeCompare(String(a.updatedAt || ""));
    });
  }

  let slangDict = { hints: {}, pre_replace: {} };
  if (slangRes && slangRes.ok) {
    const sf = (await slangRes.json()).fields || {};
    slangDict = {
      hints: decodeStringMap(sf, "hintsJson", "hints"),
      pre_replace: decodeStringMap(sf, "preReplaceJson", "pre_replace")
    };
  }

  let automixModel = null;
  if (modelRes && modelRes.ok) {
    const mf = (await modelRes.json()).fields || {};
    automixModel = {
      version: readNum(mf, "version", 1),
      valAccuracy: readNum(mf, "valAccuracy", 0),
      samples: readNum(mf, "samples", 0),
      updatedAt: readStr(mf, "updatedAt")
    };
  }

  let appRelease = defaultAppRelease();
  if (releaseRes && releaseRes.ok) {
    const rf = (await releaseRes.json()).fields || {};
    const rawRel = readStr(rf, "releaseJson");
    let parsedRel = null;
    if (rawRel) {
      try { parsedRel = JSON.parse(rawRel); } catch (err) { parsedRel = null; }
    }
    if (parsedRel && typeof parsedRel === "object") {
      const def = defaultAppRelease();
      appRelease = {
        ...def,
        ...parsedRel,
        downloadUrls: { ...def.downloadUrls, ...(parsedRel.downloadUrls || {}) },
        hotPatch: { ...def.hotPatch, ...(parsedRel.hotPatch || {}) },
        updatedAt: readStr(rf, "updatedAt") || String(parsedRel.updatedAt || "")
      };
    }
  }

  const mixUserHashes = new Set();
  const allUserHashes = new Set();
  const songStatsMap = new Map();
  let smooth = 0;
  let clashing = 0;
  let skipEarly = 0;
  let smartCount = 0;
  let defaultCount = 0;
  let smartWins = 0;
  let defaultWins = 0;
  for (const row of mixRows) {
    const uh = String(row.user_hash || "").trim();
    if (uh) {
      mixUserHashes.add(uh);
      allUserHashes.add(uh);
    }
    const fromTitle = String(row.from_title || "").replace(/[\r\n\t]+/g, " ").trim().slice(0, 120);
    const toTitle = String(row.to_title || "").replace(/[\r\n\t]+/g, " ").trim().slice(0, 120);
    if (fromTitle || toTitle) {
      const pairKey = fromTitle + "\u0000" + toTitle;
      let pair = songStatsMap.get(pairKey);
      if (!pair) {
        pair = {
          fromTitle: fromTitle || "Unknown",
          toTitle: toTitle || "Unknown",
          count: 0,
          smooth: 0,
          clashing: 0,
          skipEarly: 0,
          bpmDiffSum: 0
        };
        songStatsMap.set(pairKey, pair);
      }
      pair.count += 1;
      if (row.rating === 1) pair.smooth += 1;
      else if (row.rating === -1) pair.clashing += 1;
      if (row.skip_early) pair.skipEarly += 1;
      const bpmDiffVal = Number.isFinite(row.bpm_diff) && row.bpm_diff !== 0
        ? Math.abs(row.bpm_diff)
        : (row.bpm_a > 0 && row.bpm_b > 0 ? Math.abs(row.bpm_a - row.bpm_b) : 0);
      pair.bpmDiffSum += bpmDiffVal;
    }
    if (row.rating === 1) smooth += 1;
    else if (row.rating === -1) clashing += 1;
    if (row.skip_early) skipEarly += 1;
    const isWin = row.rating === 1 || (!row.skip_early && row.rating >= 0);
    if (row.dj_mode === "smart") {
      smartCount += 1;
      if (isWin) smartWins += 1;
    } else {
      defaultCount += 1;
      if (isWin) defaultWins += 1;
    }
  }
  const songStats = [...songStatsMap.values()]
    .sort((a, b) => (b.count - a.count) || (b.smooth - a.smooth) || a.fromTitle.localeCompare(b.fromTitle))
    .slice(0, 40)
    .map((s) => ({
      fromTitle: s.fromTitle,
      toTitle: s.toTitle,
      count: s.count,
      smooth: s.smooth,
      clashing: s.clashing,
      skipEarly: s.skipEarly,
      avgBpmDiff: s.count > 0 ? Math.round((s.bpmDiffSum / s.count) * 10) / 10 : 0
    }));
  const mixSummary = {
    total: mixRows.length,
    uniqueUsers: mixUserHashes.size,
    smooth,
    clashing,
    skipEarly,
    smartCount,
    defaultCount,
    smartWinRate: smartCount > 0 ? Math.round((smartWins / smartCount) * 1000) / 1000 : 0,
    defaultWinRate: defaultCount > 0 ? Math.round((defaultWins / defaultCount) * 1000) / 1000 : 0,
    songStats,
    recent: mixRows.slice(0, 25).map(({ user_hash, ...rest }) => rest)
  };

  let totalPlays = 0;
  let totalMinutes = 0;
  const hoursHistogram = {};
  for (let h = 0; h < 24; h += 1) hoursHistogram[String(h).padStart(2, "0")] = 0;
  const genreMap = new Map();
  const songMap = new Map();
  const artistMap = new Map();

  if (wrappedRes && wrappedRes.ok) {
    const rows = await wrappedRes.json();
    for (const row of Array.isArray(rows) ? rows : []) {
      if (!row || !row.document || !row.document.fields) continue;
      const f = row.document.fields;
      const docName = String(row.document.name || "");
      const userMatch = docName.match(/\/users\/([^/]+)\/monthly_stats\//);
      const monthlyUh = String((userMatch && userMatch[1]) || readStr(f, "userHash") || "").trim();
      if (monthlyUh) allUserHashes.add(monthlyUh);
      totalPlays += readNum(f, "total_plays");
      totalMinutes += readNum(f, "total_minutes");

      for (const [hk, hv] of Object.entries(readMapFields(f, "listening_hours"))) {
        const key = String(hk).padStart(2, "0");
        if (hoursHistogram[key] !== undefined) hoursHistogram[key] += readNum({ v: hv }, "v");
      }
      for (const [gk, gv] of Object.entries(readMapFields(f, "top_genres"))) {
        const val = readNum({ v: gv }, "v");
        const cur = genreMap.get(gk) || { genre: gk, listenMs: 0, plays: 0 };
        cur.listenMs += Math.round(val);
        genreMap.set(gk, cur);
      }
      for (const [sk, sv] of Object.entries(readMapFields(f, "top_songs"))) {
        const val = readNum({ v: sv }, "v");
        const cur = songMap.get(sk) || { videoId: sk, title: sk, artist: "", listenMs: 0, plays: 0 };
        cur.listenMs += Math.round(val);
        songMap.set(sk, cur);
      }
      for (const [ak, av] of Object.entries(readMapFields(f, "top_artists"))) {
        const val = readNum({ v: av }, "v");
        const cur = artistMap.get(ak) || { name: ak, listenMs: 0, plays: 0 };
        cur.listenMs += Math.round(val);
        artistMap.set(ak, cur);
      }
    }
  }

  const topGenres = [...genreMap.values()]
    .sort((a, b) => b.listenMs - a.listenMs)
    .slice(0, 20)
    .map((g) => ({ ...g, count: g.plays > 0 ? g.plays : (Math.round(g.listenMs / 60000) + " min") }));
  const topSongs = [...songMap.values()]
    .sort((a, b) => b.listenMs - a.listenMs)
    .slice(0, 25)
    .map((s) => ({ ...s, count: s.plays > 0 ? s.plays : (Math.round(s.listenMs / 60000) + " min") }));
  const topArtists = [...artistMap.values()]
    .sort((a, b) => b.listenMs - a.listenMs)
    .slice(0, 25)
    .map((a) => ({ ...a, count: a.plays > 0 ? a.plays : (Math.round(a.listenMs / 60000) + " min") }));

  const wrapped = {
    activeUsers: allUserHashes.size,
    totalPlays,
    totalMinutes: Math.round(totalMinutes * 100) / 100,
    hoursHistogram,
    topGenres,
    topSongs,
    topArtists
  };

  const missingLyrics = [];
  if (missingRes && missingRes.ok) {
    const mData = await missingRes.json();
    for (const d of Array.isArray(mData.documents) ? mData.documents : []) {
      const f = d.fields || {};
      const id = String(d.name || "").split("/").pop();
      missingLyrics.push({
        id,
        videoId: readStr(f, "videoId", id),
        title: readStr(f, "title"),
        artist: readStr(f, "artist"),
        durationSec: readNum(f, "durationSec"),
        reason: readStr(f, "reason", "not_found"),
        status: readStr(f, "status", "open"),
        lastReportedAt: readTs(f, "lastReportedAt")
      });
    }
    missingLyrics.sort((a, b) => (a.status === "open" ? -1 : 1) - (b.status === "open" ? -1 : 1) || String(b.lastReportedAt).localeCompare(String(a.lastReportedAt)));
  }

  const issueReports = [];
  if (issuesRes && issuesRes.ok) {
    const iData = await issuesRes.json();
    for (const d of Array.isArray(iData.documents) ? iData.documents : []) {
      const f = d.fields || {};
      const id = String(d.name || "").split("/").pop();
      issueReports.push({
        id,
        category: readStr(f, "category", "bug"),
        title: readStr(f, "title"),
        message: readStr(f, "message"),
        videoId: readStr(f, "videoId"),
        appVersion: readStr(f, "appVersion"),
        os: readStr(f, "os"),
        edition: readStr(f, "edition"),
        status: readStr(f, "status", "open"),
        adminNote: readStr(f, "adminNote"),
        createdAt: readTs(f, "createdAt"),
        updatedAt: readTs(f, "updatedAt")
      });
    }
    issueReports.sort((a, b) => (a.status === "open" ? -1 : 1) - (b.status === "open" ? -1 : 1) || String(b.createdAt).localeCompare(String(a.createdAt)));
  }

  return {
    ok: true,
    lyrics,
    songsLyrics: lyrics,
    slangDict,
    mixSummary,
    recentMixEvents: mixSummary.recent,
    automixModel,
    appRelease,
    wrapped,
    missingLyrics,
    issueReports
  };
}

module.exports = async (req, res) => {
  res.setHeader("Cache-Control", "no-store");
  if (!guard(req, res, "admin", 60, 60 * 1000)) return;
  if (req.method !== "GET" && req.method !== "POST") {
    res.status(405).json({ error: "method_not_allowed" });
    return;
  }
  if (!process.env.FIREBASE_SERVICE_ACCOUNT || !process.env.SESSION_SECRET) {
    res.status(503).json({ error: "not_configured" });
    return;
  }

  const session = readSession(req);
  if (!session) {
    res.status(401).json({ error: "unauthorized" });
    return;
  }
  if (!(await isSessionCurrent(session, req))) {
    res.status(401).json({ error: "session_revoked" });
    return;
  }

  try {
    const token = await googleToken();
    const url = new URL(String(req.url || "/"), "http://localhost");
    const headers = { Authorization: "Bearer " + token, "Content-Type": "application/json" };

    if (req.method === "GET") {
      const action = getParam(req, url, "action", "overview").trim().toLowerCase();
      if (action === "overview") {
        const [overview, activeSessions] = await Promise.all([
          fetchOverview(token),
          listActiveAdminSessions(session.sid || "")
        ]);
        overview.activeSessions = activeSessions;
        res.status(200).json(overview);
        return;
      }
      if (action === "export_mix_events") {
        const format = getParam(req, url, "format", "csv").trim().toLowerCase();
        const rows = await fetchMixEvents(token, 1000);
        if (format === "jsonl") {
          res.setHeader("Content-Type", "application/x-ndjson; charset=utf-8");
          res.setHeader("Content-Disposition", 'attachment; filename="mix_events.jsonl"');
          res.status(200).send(rows.map((r) => JSON.stringify(r)).join("\n") + (rows.length ? "\n" : ""));
          return;
        }
        const cols = [
          "ts", "user_hash", "rating", "skip_early", "bpm_a", "bpm_b", "bpm_diff", "key_diff",
          "energy_a", "energy_b", "out_sec", "out_beat", "in_sec", "in_beat", "crossfade_sec", "dj_mode", "style"
        ];
        const lines = [cols.join(",")];
        for (const row of rows) {
          lines.push(cols.map((c) => csvCell(row[c])).join(","));
        }
        res.setHeader("Content-Type", "text/csv; charset=utf-8");
        res.setHeader("Content-Disposition", 'attachment; filename="mix_events.csv"');
        res.status(200).send(lines.join("\n") + "\n");
        return;
      }
      res.status(400).json({ error: "bad_action" });
      return;
    }

    // POST
    const body = parseBody(req);
    if (!body) {
      res.status(400).json({ error: "bad_json" });
      return;
    }
    const action = String(body.action || "").trim().toLowerCase();

    if (action === "approve_lyrics") {
      const videoId = String(body.videoId || "").trim();
      const status = String(body.status || "approved").trim().toLowerCase();
      if (!VIDEO_ID_RE.test(videoId)) {
        res.status(400).json({ error: "bad_video_id" });
        return;
      }
      if (!ALLOWED_LYRICS_STATUSES.has(status)) {
        res.status(400).json({ error: "bad_status" });
        return;
      }
      const docUrl = FS + "/songs_lyrics/" + encodeURIComponent(videoId);
      if (status === "delete") {
        const del = await fetch(docUrl, { method: "DELETE", headers: { Authorization: "Bearer " + token }, signal: AbortSignal.timeout(8000) });
        if (!del.ok && del.status !== 404) throw new Error("firestore delete " + del.status);
        res.status(200).json({ ok: true, videoId, status: "deleted" });
        return;
      }
      const rawLinesJson = typeof body.linesJson === "string" ? body.linesJson : JSON.stringify(body.linesJson || {});
      if (Buffer.byteLength(rawLinesJson, "utf8") >= 24576) {
        res.status(413).json({ error: "doc_too_large" });
        return;
      }
      try { JSON.parse(rawLinesJson); } catch (err) {
        res.status(400).json({ error: "bad_lines_json" });
        return;
      }
      const updatedAt = new Date().toISOString();
      const wr = await fetch(docUrl, {
        method: "PATCH",
        headers,
        body: JSON.stringify({
          fields: {
            videoId: fsStr(videoId, 64),
            title: fsStr(body.title || "", 200),
            artist: fsStr(body.artist || "", 160),
            targetLang: fsStr(body.targetLang || "th", 12),
            status: fsStr(status, 32),
            linesJson: fsStr(rawLinesJson, 24500),
            provider: fsStr(body.provider || "Admin Reviewed", 80),
            updatedAt: fsStr(updatedAt, 64)
          }
        }),
        signal: AbortSignal.timeout(8000)
      });
      if (!wr.ok) throw new Error("firestore patch lyrics " + wr.status);
      res.status(200).json({ ok: true, videoId, status, updatedAt });
      return;
    }

    if (action === "save_slang") {
      const hints = body.hints;
      const preReplace = body.pre_replace;
      if (!hints || typeof hints !== "object" || Array.isArray(hints) ||
          !preReplace || typeof preReplace !== "object" || Array.isArray(preReplace)) {
        res.status(400).json({ error: "bad_slang_payload" });
        return;
      }
      const hintsJson = JSON.stringify(hints);
      const preReplaceJson = JSON.stringify(preReplace);
      if (Buffer.byteLength(hintsJson, "utf8") + Buffer.byteLength(preReplaceJson, "utf8") >= 60 * 1024) {
        res.status(413).json({ error: "slang_too_large" });
        return;
      }
      const updatedAt = new Date().toISOString();
      const wr = await fetch(FS + "/config/slang_dict", {
        method: "PATCH",
        headers,
        body: JSON.stringify({
          fields: {
            hintsJson: fsStr(hintsJson, 58000),
            preReplaceJson: fsStr(preReplaceJson, 30000),
            updatedAt: fsStr(updatedAt, 64)
          }
        }),
        signal: AbortSignal.timeout(8000)
      });
      if (!wr.ok) throw new Error("firestore patch slang " + wr.status);
      res.status(200).json({ ok: true, updatedAt });
      return;
    }

    if (action === "upload_model") {
      const model = body.model;
      if (!model || typeof model !== "object" || Array.isArray(model)) {
        res.status(400).json({ error: "bad_model" });
        return;
      }
      const features = Array.isArray(model.features) ? model.features : model.feature_names;
      const weights = model.weights;
      const bias = Number(model.bias);
      if (!Array.isArray(features) || !Array.isArray(weights) || features.length === 0 ||
          features.length !== weights.length || !weights.every((w) => Number.isFinite(Number(w))) ||
          !Number.isFinite(bias)) {
        res.status(400).json({ error: "invalid_model_weights" });
        return;
      }
      const modelJson = JSON.stringify(model);
      if (Buffer.byteLength(modelJson, "utf8") >= 90 * 1024) {
        res.status(413).json({ error: "model_too_large" });
        return;
      }
      const updatedAt = new Date().toISOString();
      const version = Number(model.version) || 1;
      const valAccuracy = Number(model.val_accuracy !== undefined ? model.val_accuracy : model.valAccuracy) || 0;
      const samples = Number(model.n_samples !== undefined ? model.n_samples : model.samples) || 0;
      const wr = await fetch(FS + "/ml_models/automix_latest", {
        method: "PATCH",
        headers,
        body: JSON.stringify({
          fields: {
            modelJson: fsStr(modelJson, 92000),
            version: fsInt(version),
            valAccuracy: fsDouble(valAccuracy),
            samples: fsInt(samples),
            updatedAt: fsStr(updatedAt, 64)
          }
        }),
        signal: AbortSignal.timeout(8000)
      });
      if (!wr.ok) throw new Error("firestore patch model " + wr.status);
      res.status(200).json({ ok: true, version, valAccuracy, samples, updatedAt });
      return;
    }

    if (action === "publish_release") {
      const rel = body.release;
      if (!rel || typeof rel !== "object" || Array.isArray(rel)) {
        res.status(400).json({ error: "bad_release" });
        return;
      }
      const appVersion = String(rel.appVersion || "").trim();
      const patchVersion = String(rel.patchVersion || "").trim();
      const minSupportedVersion = String(rel.minSupportedVersion || "0.1").trim();
      if (!/^[0-9A-Za-z._-]{1,32}$/.test(appVersion) || patchVersion.length > 40) {
        res.status(400).json({ error: "bad_version" });
        return;
      }
      if (!/^[0-9A-Za-z._-]{1,32}$/.test(minSupportedVersion)) {
        res.status(400).json({ error: "bad_min_version" });
        return;
      }
      const releasePage = validateHttpsUrl(rel.releasePage || "https://github.com/spyXD/Lyrisp/releases/latest", 1024, true);
      if (releasePage === null) {
        res.status(400).json({ error: "untrusted_or_invalid_https_url", field: "releasePage" });
        return;
      }

      const rawDu = rel.downloadUrls && typeof rel.downloadUrls === "object" ? rel.downloadUrls : {};
      const downloadUrls = {};
      for (const k of ["windows_standard", "windows_deluxe", "macos_arm_standard", "macos_arm_deluxe", "macos_intel"]) {
        const u = validateHttpsUrl(rawDu[k] || "", 1024, true);
        if (u === null) {
          res.status(400).json({ error: "untrusted_or_invalid_https_url", field: "downloadUrls." + k });
          return;
        }
        downloadUrls[k] = u;
      }

      const rawHp = rel.hotPatch && typeof rel.hotPatch === "object" ? rel.hotPatch : {};
      const hotPatch = { version: String(rawHp.version || "").trim().slice(0, 40) };
      for (const k of ["slangDictUrl", "enginePyUrl", "automixModelUrl"]) {
        const u = validateHttpsUrl(rawHp[k] || "", 1024, true);
        if (u === null) {
          res.status(400).json({ error: "untrusted_or_invalid_https_url", field: "hotPatch." + k });
          return;
        }
        hotPatch[k] = u;
      }
      const sha = String(rawHp.enginePySha256 || "").trim().toLowerCase();
      if (sha && !/^[a-f0-9]{64}$/.test(sha)) {
        res.status(400).json({ error: "bad_sha256" });
        return;
      }
      if (hotPatch.enginePyUrl && !sha) {
        res.status(400).json({ error: "engine_py_sha256_required" });
        return;
      }
      hotPatch.enginePySha256 = sha;

      const updatedAt = new Date().toISOString();
      const cleanRelease = {
        appVersion,
        patchVersion,
        minSupportedVersion,
        mandatory: Boolean(rel.mandatory),
        releaseNotes: String(rel.releaseNotes || "").slice(0, 8000),
        releasePage,
        downloadUrls,
        hotPatch,
        updatedAt
      };
      const releaseJson = JSON.stringify(cleanRelease);
      const wr = await fetch(FS + "/config/app_release", {
        method: "PATCH",
        headers,
        body: JSON.stringify({
          fields: {
            releaseJson: fsStr(releaseJson, 24000),
            appVersion: fsStr(appVersion, 32),
            patchVersion: fsStr(patchVersion, 40),
            minSupportedVersion: fsStr(minSupportedVersion, 32),
            mandatory: { booleanValue: Boolean(cleanRelease.mandatory) },
            updatedAt: fsStr(updatedAt, 64)
          }
        }),
        signal: AbortSignal.timeout(8000)
      });
      if (!wr.ok) throw new Error("firestore patch app_release " + wr.status);
      res.status(200).json({ ok: true, release: cleanRelease });
      return;
    }

    if (action === "set_password") {
      const currentPassword = String(body.currentPassword || "");
      const newPassword = String(body.newPassword || "");
      if (!isStrongPassword(newPassword)) {
        res.status(400).json({ error: "weak_password_need_12_chars_letters_numbers" });
        return;
      }
      const check = await verifyAdminPassword(currentPassword);
      if (check.unavailable) {
        res.status(503).json({ error: "auth_store_unavailable" });
        return;
      }
      if (check.locked) {
        res.status(429).json({ error: "account_locked", retryAfterSec: check.retryAfterSec });
        return;
      }
      if (!check.ok) {
        res.status(403).json({ error: "invalid_current_password" });
        return;
      }
      const updated = await updateAdminPassword(newPassword, req);
      res.status(200).json({ ok: true, updatedAt: updated.updatedAt, token: updated.token, exp: updated.exp, sid: updated.sid });
      return;
    }

    if (action === "revoke_session") {
      const rawSid = String(body.sid || "").trim();
      const sid = (!rawSid || rawSid === "current") ? String(session.sid || "") : rawSid;
      const out = await revokeSingleAdminSession(sid);
      if (!out.ok) {
        res.status(out.error === "bad_sid" ? 400 : 503).json({ error: out.error });
        return;
      }
      res.status(200).json({ ok: true, sid, remaining: out.remaining });
      return;
    }

    if (action === "revoke_sessions") {
      const { updatedAt } = await revokeAllAdminSessions();
      res.status(200).json({ ok: true, updatedAt });
      return;
    }

    if (action === "resolve_missing") {
      const id = String(body.id || "").trim();
      const status = String(body.status || "resolved").trim();
      if (!id || !/^[A-Za-z0-9_-]{1,128}$/.test(id)) {
        res.status(400).json({ error: "bad_id" });
        return;
      }
      if (!["open", "resolved", "ignored"].includes(status)) {
        res.status(400).json({ error: "bad_status" });
        return;
      }
      const updatedAt = new Date().toISOString();
      const wr = await fetch(FS + "/missing_lyrics/" + encodeURIComponent(id) + "?updateMask.fieldPaths=status&updateMask.fieldPaths=updatedAt", {
        method: "PATCH",
        headers,
        body: JSON.stringify({
          fields: {
            status: fsStr(status, 24),
            updatedAt: fsStr(updatedAt, 64)
          }
        }),
        signal: AbortSignal.timeout(8000)
      });
      if (!wr.ok) throw new Error("firestore patch missing_lyrics " + wr.status);
      res.status(200).json({ ok: true, id, status });
      return;
    }

    if (action === "update_issue") {
      const id = String(body.id || "").trim();
      const status = String(body.status || "resolved").trim();
      const adminNote = String(body.adminNote || "").trim().slice(0, 500);
      if (!id || !/^[A-Za-z0-9_-]{1,128}$/.test(id)) {
        res.status(400).json({ error: "bad_id" });
        return;
      }
      if (!["open", "in_progress", "resolved", "closed"].includes(status)) {
        res.status(400).json({ error: "bad_status" });
        return;
      }
      const updatedAt = new Date().toISOString();
      const wr = await fetch(FS + "/issue_reports/" + encodeURIComponent(id) + "?updateMask.fieldPaths=status&updateMask.fieldPaths=adminNote&updateMask.fieldPaths=updatedAt", {
        method: "PATCH",
        headers,
        body: JSON.stringify({
          fields: {
            status: fsStr(status, 24),
            adminNote: fsStr(adminNote, 500),
            updatedAt: fsStr(updatedAt, 64)
          }
        }),
        signal: AbortSignal.timeout(8000)
      });
      if (!wr.ok) throw new Error("firestore patch issue_reports " + wr.status);
      res.status(200).json({ ok: true, id, status });
      return;
    }

    res.status(400).json({ error: "bad_action" });
  } catch (error) {
    res.status(502).json({ error: "server_error" });
  }
};
