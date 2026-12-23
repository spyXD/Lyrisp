const crypto = require("crypto");
const { guard } = require("./_guard");
const { googleToken } = require("./_maintenance");

const PROJECT_ID = "zennith-app-d24c6";
const DOCS = "projects/" + PROJECT_ID + "/databases/(default)/documents";
const FS = "https://firestore.googleapis.com/v1/" + DOCS;
const DEVICE_ID_RE = /^[A-Za-z0-9-]{8,64}$/;
const MONTH_RE = /^\d{4}-\d{2}$/;
const YEAR_RE = /^\d{4}$/;

function computeUserHash(deviceId) {
  return crypto.createHash("sha256").update(String(deviceId)).digest("hex").slice(0, 16);
}

function safeMapKey(raw, maxLen = 64) {
  const cleaned = String(raw == null ? "" : raw)
    .replace(/[`.\[\]*~\/\r\n\t]/g, "_")
    .trim()
    .slice(0, maxLen);
  return cleaned || "unknown";
}

function fsFieldSeg(seg) {
  return "`" + String(seg).replace(/`/g, "_") + "`";
}

function cleanTitle(val, maxLen = 120) {
  return String(val == null ? "" : val).replace(/[\r\n\t]+/g, " ").trim().slice(0, maxLen);
}

function fsString(val, maxLen = 256) {
  return { stringValue: String(val == null ? "" : val).trim().slice(0, maxLen) };
}

function fsInt(val) {
  const n = Number(val);
  return { integerValue: String(Number.isFinite(n) ? Math.max(0, Math.round(n)) : 0) };
}

function fsSignedInt(val) {
  const n = Number(val);
  return { integerValue: String(Number.isFinite(n) ? Math.round(n) : 0) };
}

function fsDouble(val) {
  const n = Number(val);
  return { doubleValue: Number.isFinite(n) ? n : 0 };
}

function fsBool(val) {
  return { booleanValue: Boolean(val) };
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

function readMapFields(fields, key) {
  const f = fields && fields[key];
  return f && f.mapValue && f.mapValue.fields ? f.mapValue.fields : {};
}

function readMapArray(fields, key) {
  const f = fields && fields[key];
  const values = f && f.arrayValue && Array.isArray(f.arrayValue.values) ? f.arrayValue.values : [];
  return values.map((v) => (v && v.mapValue && v.mapValue.fields) || {});
}

function clampNum(val, min, max, fallback = 0) {
  const n = Number(val);
  if (!Number.isFinite(n)) return fallback;
  return Math.min(max, Math.max(min, n));
}

function appKeyAuthorized(req) {
  const want = String(process.env.TELEMETRY_APP_KEY || "").trim();
  if (!want) return true;
  const got = String(req.headers["x-zennith-key"] || "").trim();
  const a = Buffer.from(got);
  const b = Buffer.from(want);
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

function parseJsonBody(req) {
  if (req.body && typeof req.body === "object") {
    if (Buffer.byteLength(JSON.stringify(req.body), "utf8") > 64 * 1024) return null;
    return req.body;
  }
  if (typeof req.body === "string" && req.body.trim()) {
    if (Buffer.byteLength(req.body, "utf8") > 64 * 1024) return null;
    try {
      const parsed = JSON.parse(req.body);
      return parsed && typeof parsed === "object" ? parsed : null;
    } catch (err) {
      return null;
    }
  }
  return null;
}

function sanitizeSongs(rawList) {
  const arr = Array.isArray(rawList) ? rawList.slice(0, 25) : [];
  return arr
    .filter((item) => item && typeof item === "object")
    .map((item) => ({
      mapValue: {
        fields: {
          videoId: fsString(item.videoId, 64),
          title: fsString(item.title, 200),
          artist: fsString(item.artist, 160),
          thumbUrl: fsString(item.thumbUrl, 512),
          listenMs: fsInt(item.listenMs),
          plays: fsInt(item.plays)
        }
      }
    }));
}

function sanitizeArtists(rawList) {
  const arr = Array.isArray(rawList) ? rawList.slice(0, 25) : [];
  return arr
    .filter((item) => item && typeof item === "object")
    .map((item) => ({
      mapValue: {
        fields: {
          name: fsString(item.name, 160),
          listenMs: fsInt(item.listenMs),
          plays: fsInt(item.plays)
        }
      }
    }));
}

async function queryByDevice(token, collectionId, deviceId, limit) {
  const res = await fetch(FS + ":runQuery", {
    method: "POST",
    headers: { Authorization: "Bearer " + token, "Content-Type": "application/json" },
    body: JSON.stringify({
      structuredQuery: {
        from: [{ collectionId }],
        where: {
          fieldFilter: {
            field: { fieldPath: "deviceId" },
            op: "EQUAL",
            value: { stringValue: deviceId }
          }
        },
        limit
      }
    }),
    signal: AbortSignal.timeout(8000)
  });
  if (!res.ok) throw new Error("firestore query " + collectionId + " " + res.status);
  const rows = await res.json();
  const out = [];
  for (const row of Array.isArray(rows) ? rows : []) {
    if (row && row.document && row.document.fields) {
      out.push(row.document.fields);
    }
  }
  return out;
}

function mergeRanked(map, key, entry) {
  const cur = map.get(key);
  if (!cur) {
    map.set(key, { ...entry });
  } else {
    cur.listenMs += entry.listenMs;
    cur.plays += entry.plays;
    if (!cur.thumbUrl && entry.thumbUrl) cur.thumbUrl = entry.thumbUrl;
  }
}

function addMapIncrements(transforms, prefix, rawMap, maxEntries = 25) {
  if (!rawMap || typeof rawMap !== "object") return;
  const entries = Object.entries(rawMap).slice(0, maxEntries);
  for (const [k, v] of entries) {
    const val = Number(v);
    if (!Number.isFinite(val) || val <= 0) continue;
    const sk = safeMapKey(k, 64);
    transforms.push({
      fieldPath: prefix + "." + fsFieldSeg(sk),
      increment: fsDouble(Math.round(val * 1000) / 1000)
    });
  }
}

async function handlePost(req, res, token) {
  const body = parseJsonBody(req);
  if (!body) {
    res.status(400).json({ error: "bad_json" });
    return;
  }
  const deviceId = String(body.deviceId || "").trim();
  if (!DEVICE_ID_RE.test(deviceId)) {
    res.status(400).json({ error: "bad_device_id" });
    return;
  }
  const userHash = computeUserHash(deviceId);
  const kind = String(body.kind || "").trim();
  const headers = { Authorization: "Bearer " + token, "Content-Type": "application/json" };

  if (kind === "mix_event") {
    const ratingRaw = body.rating;
    let ratingInt = 0;
    if (typeof ratingRaw === "string") {
      const rl = ratingRaw.trim().toLowerCase();
      ratingInt = rl === "smooth" ? 1 : (rl === "clashing" ? -1 : (Number(rl) || 0));
    } else if (typeof ratingRaw === "number" && Number.isFinite(ratingRaw)) {
      ratingInt = Math.round(ratingRaw);
    }
    ratingInt = Math.round(clampNum(ratingInt, -1, 1, 0));
    const wr = await fetch(FS + "/mix_events", {
      method: "POST",
      headers,
      body: JSON.stringify({
        fields: {
          userHash: fsString(userHash, 32),
          fromTitle: fsString(cleanTitle(body.fromTitle !== undefined ? body.fromTitle : body.from_title, 120), 120),
          toTitle: fsString(cleanTitle(body.toTitle !== undefined ? body.toTitle : body.to_title, 120), 120),
          rating: fsSignedInt(ratingInt),
          skipEarly: fsBool(Boolean(body.skipEarly || body.skip_early)),
          bpmA: fsDouble(clampNum(body.bpmA !== undefined ? body.bpmA : body.bpm_a, 0, 300)),
          bpmB: fsDouble(clampNum(body.bpmB !== undefined ? body.bpmB : body.bpm_b, 0, 300)),
          bpmDiff: fsDouble(clampNum(body.bpmDiff !== undefined ? body.bpmDiff : body.bpm_diff, -300, 300)),
          keyDiff: fsInt(clampNum(body.keyDiff !== undefined ? body.keyDiff : body.key_diff, 0, 12)),
          energyA: fsDouble(clampNum(body.energyA !== undefined ? body.energyA : body.energy_a, 0, 10)),
          energyB: fsDouble(clampNum(body.energyB !== undefined ? body.energyB : body.energy_b, 0, 10)),
          outSec: fsDouble(clampNum(body.outSec !== undefined ? body.outSec : body.out_sec, 0, 3600)),
          outBeat: fsInt(clampNum(body.outBeat !== undefined ? body.outBeat : body.out_beat, 0, 10000)),
          inSec: fsDouble(clampNum(body.inSec !== undefined ? body.inSec : body.in_sec, 0, 3600)),
          inBeat: fsInt(clampNum(body.inBeat !== undefined ? body.inBeat : body.in_beat, 0, 10000)),
          crossfadeSec: fsDouble(clampNum(body.crossfadeSec !== undefined ? body.crossfadeSec : (body.crossfade_sec !== undefined ? body.crossfade_sec : body.durationSec), 0, 120)),
          djMode: fsString(body.djMode || body.dj_mode || "smart", 16),
          style: fsString(body.style || "blend", 16),
          createdAt: { timestampValue: new Date().toISOString() }
        }
      }),
      signal: AbortSignal.timeout(8000)
    });
    if (!wr.ok) throw new Error("firestore mix_event " + wr.status);
    const created = await wr.json();
    const id = created && created.name ? String(created.name).split("/").pop() : "";
    res.status(200).json({ ok: true, kind, id, userHash });
    return;
  }

  if (kind === "listening_increment") {
    const month = String(body.month || "").trim();
    if (!MONTH_RE.test(month)) {
      res.status(400).json({ error: "bad_month" });
      return;
    }
    const transforms = [];
    const totalPlays = clampNum(body.totalPlays !== undefined ? body.totalPlays : (body.total_plays !== undefined ? body.total_plays : body.playCount), 0, 5000);
    if (totalPlays > 0) {
      transforms.push({ fieldPath: "total_plays", increment: fsInt(totalPlays) });
    }
    const totalMinutes = clampNum(
      body.totalMinutes !== undefined
        ? body.totalMinutes
        : (body.total_minutes !== undefined ? body.total_minutes : (Number(body.totalListenMs || 0) / 60000)),
      0,
      50000
    );
    if (totalMinutes > 0) {
      transforms.push({ fieldPath: "total_minutes", increment: fsDouble(Math.round(totalMinutes * 1000) / 1000) });
    }

    addMapIncrements(transforms, "top_songs", body.top_songs || body.songIncrements || (!Array.isArray(body.topSongs) ? body.topSongs : null), 25);
    addMapIncrements(transforms, "top_artists", body.top_artists || body.artistIncrements || (!Array.isArray(body.topArtists) ? body.topArtists : null), 25);
    addMapIncrements(transforms, "top_genres", body.top_genres || body.genreIncrements || (!Array.isArray(body.topGenres) ? body.topGenres : null), 20);

    if (Array.isArray(body.topSongs)) {
      const m = {};
      for (const s of body.topSongs.slice(0, 25)) {
        if (!s || typeof s !== "object") continue;
        const k = safeMapKey(s.videoId || s.title || "unknown", 64);
        const mins = Number(s.minutes !== undefined ? s.minutes : (Number(s.listenMs || 0) / 60000 || Number(s.plays || 0)));
        if (mins > 0) m[k] = (m[k] || 0) + mins;
      }
      addMapIncrements(transforms, "top_songs", m, 25);
    }
    if (Array.isArray(body.topArtists)) {
      const m = {};
      for (const a of body.topArtists.slice(0, 25)) {
        if (!a || typeof a !== "object") continue;
        const k = safeMapKey(a.name || "unknown", 64);
        const mins = Number(a.minutes !== undefined ? a.minutes : (Number(a.listenMs || 0) / 60000 || Number(a.plays || 0)));
        if (mins > 0) m[k] = (m[k] || 0) + mins;
      }
      addMapIncrements(transforms, "top_artists", m, 25);
    }
    if (Array.isArray(body.topGenres)) {
      const m = {};
      for (const g of body.topGenres.slice(0, 20)) {
        if (!g || typeof g !== "object") continue;
        const k = safeMapKey(g.genre || g.name || "Music", 48);
        const mins = Number(g.minutes !== undefined ? g.minutes : (Number(g.listenMs || 0) / 60000 || Number(g.plays || 0)));
        if (mins > 0) m[k] = (m[k] || 0) + mins;
      }
      addMapIncrements(transforms, "top_genres", m, 20);
    }

    const rawHours = body.listening_hours || body.listeningHours;
    if (rawHours && typeof rawHours === "object") {
      const normHours = {};
      for (const [hk, hv] of Object.entries(rawHours)) {
        const hNum = Number(hk);
        if (Number.isInteger(hNum) && hNum >= 0 && hNum <= 23) {
          normHours[String(hNum).padStart(2, "0")] = hv;
        }
      }
      addMapIncrements(transforms, "listening_hours", normHours, 24);
    }

    if (transforms.length === 0) {
      res.status(200).json({ ok: true, kind, month, userHash, skipped: true });
      return;
    }
    transforms.push({ fieldPath: "updatedAt", setToServerValue: "REQUEST_TIME" });

    const docPath = DOCS + "/users/" + userHash + "/monthly_stats/" + month;
    const wr = await fetch(FS + ":commit", {
      method: "POST",
      headers,
      body: JSON.stringify({
        writes: [{ transform: { document: docPath, fieldTransforms: transforms } }]
      }),
      signal: AbortSignal.timeout(8000)
    });
    if (!wr.ok) throw new Error("firestore increment " + wr.status);
    res.status(200).json({ ok: true, kind, month, userHash, transforms: transforms.length });
    return;
  }

  if (kind === "automix_feedback") {
    const ratingRaw = String(body.rating || "").trim().toLowerCase();
    const smooth = ratingRaw ? ratingRaw === "smooth" : Boolean(body.smooth);
    const rating = smooth ? "smooth" : "clashing";
    const createdAt = new Date().toISOString();
    const tsMs = Number(body.ts);
    const clientTs = body.clientTs
      ? String(body.clientTs)
      : (Number.isFinite(tsMs) && tsMs > 0 ? new Date(tsMs).toISOString() : createdAt);
    const wr = await fetch(FS + "/automix_feedback", {
      method: "POST",
      headers,
      body: JSON.stringify({
        fields: {
          deviceId: fsString(deviceId, 64),
          userHash: fsString(userHash, 32),
          seq: fsInt(body.seq),
          fromId: fsString(body.fromId, 128),
          fromTitle: fsString(body.fromTitle, 200),
          toId: fsString(body.toId, 128),
          toTitle: fsString(body.toTitle, 200),
          bpmA: fsDouble(body.bpmA),
          bpmB: fsDouble(body.bpmB),
          djMode: fsString(body.djMode || "smart", 32),
          style: fsString(body.style || "blend", 32),
          durationSec: fsDouble(body.durationSec),
          rating: fsString(rating, 16),
          smooth: fsBool(smooth),
          clientTs: fsString(clientTs, 64),
          createdAt: { timestampValue: createdAt }
        }
      }),
      signal: AbortSignal.timeout(8000)
    });
    if (!wr.ok) throw new Error("firestore create feedback " + wr.status);
    const created = await wr.json();
    const id = created && created.name ? String(created.name).split("/").pop() : "";
    res.status(200).json({ ok: true, kind, id });
    return;
  }

  if (kind === "listening_monthly") {
    const month = String(body.month || "").trim();
    if (!MONTH_RE.test(month)) {
      res.status(400).json({ error: "bad_month" });
      return;
    }
    const year = month.slice(0, 4);
    const docId = deviceId + "_" + month;
    const playCount = body.playCount !== undefined ? body.playCount : body.totalPlays;
    const wr = await fetch(FS + "/listening_stats_monthly/" + encodeURIComponent(docId), {
      method: "PATCH",
      headers,
      body: JSON.stringify({
        fields: {
          deviceId: fsString(deviceId, 64),
          userHash: fsString(userHash, 32),
          month: fsString(month, 16),
          year: fsString(year, 8),
          totalListenMs: fsInt(body.totalListenMs),
          playCount: fsInt(playCount),
          topSongs: { arrayValue: { values: sanitizeSongs(body.topSongs) } },
          topArtists: { arrayValue: { values: sanitizeArtists(body.topArtists) } },
          updatedAt: { timestampValue: new Date().toISOString() }
        }
      }),
      signal: AbortSignal.timeout(8000)
    });
    if (!wr.ok) throw new Error("firestore upsert monthly " + wr.status);
    res.status(200).json({ ok: true, kind, id: docId, month });
    return;
  }

  if (kind === "missing_lyrics") {
    const rawId = String(body.videoId || "").trim();
    const safeId = rawId && /^[A-Za-z0-9_-]{4,64}$/.test(rawId)
      ? rawId
      : crypto.createHash("sha256").update(cleanTitle(body.title, 160) + "|" + cleanTitle(body.artist, 120)).digest("hex").slice(0, 24);
    const title = cleanTitle(body.title, 180);
    const artist = cleanTitle(body.artist, 140);
    if (!title && !rawId) {
      res.status(400).json({ error: "missing_song_info" });
      return;
    }
    const nowIso = new Date().toISOString();
    const wr = await fetch(FS + "/missing_lyrics/" + encodeURIComponent(safeId), {
      method: "PATCH",
      headers,
      body: JSON.stringify({
        fields: {
          videoId: fsString(rawId || safeId, 64),
          title: fsString(title, 180),
          artist: fsString(artist, 140),
          durationSec: fsDouble(body.durationSec),
          reason: fsString(body.reason || "not_found", 32),
          status: fsString("open", 24),
          userHash: fsString(userHash, 32),
          lastReportedAt: { timestampValue: nowIso }
        }
      }),
      signal: AbortSignal.timeout(8000)
    });
    if (!wr.ok) throw new Error("firestore upsert missing_lyrics " + wr.status);
    res.status(200).json({ ok: true, kind, id: safeId });
    return;
  }

  if (kind === "issue_report") {
    const category = String(body.category || "bug").trim().slice(0, 32) || "bug";
    const title = cleanTitle(body.title, 160);
    const message = String(body.message || "").trim().slice(0, 2000);
    if (!message && !title) {
      res.status(400).json({ error: "empty_report" });
      return;
    }
    const nowIso = new Date().toISOString();
    const wr = await fetch(FS + "/issue_reports", {
      method: "POST",
      headers,
      body: JSON.stringify({
        fields: {
          category: fsString(category, 32),
          title: fsString(title || category, 160),
          message: fsString(message, 2000),
          videoId: fsString(body.videoId || "", 64),
          appVersion: fsString(body.appVersion || "0.1", 32),
          os: fsString(body.os || "", 32),
          edition: fsString(body.edition || "", 32),
          userHash: fsString(userHash, 32),
          status: fsString("open", 24),
          adminNote: fsString("", 500),
          createdAt: { timestampValue: nowIso },
          updatedAt: { timestampValue: nowIso }
        }
      }),
      signal: AbortSignal.timeout(8000)
    });
    if (!wr.ok) throw new Error("firestore create issue_report " + wr.status);
    const created = await wr.json();
    const id = created && created.name ? String(created.name).split("/").pop() : "";
    res.status(200).json({ ok: true, kind, id });
    return;
  }

  res.status(400).json({ error: "bad_kind" });
}

async function loadAtomicMonthlyDocs(token, userHash, scope, targetMonth, targetYear) {
  const base = FS + "/users/" + encodeURIComponent(userHash) + "/monthly_stats";
  const headers = { Authorization: "Bearer " + token };
  if (scope === "month") {
    const r = await fetch(base + "/" + encodeURIComponent(targetMonth), { headers, signal: AbortSignal.timeout(8000) });
    if (r.status === 404) return [];
    if (!r.ok) throw new Error("firestore get monthly " + r.status);
    const doc = await r.json();
    return doc && doc.fields ? [{ id: targetMonth, fields: doc.fields }] : [];
  }
  const r = await fetch(base + "?pageSize=120", { headers, signal: AbortSignal.timeout(8000) });
  if (r.status === 404) return [];
  if (!r.ok) throw new Error("firestore list monthly " + r.status);
  const data = await r.json();
  const docs = Array.isArray(data.documents) ? data.documents : [];
  return docs
    .map((d) => ({ id: String(d.name || "").split("/").pop(), fields: d.fields || {} }))
    .filter((d) => {
      if (!MONTH_RE.test(d.id)) return false;
      if (scope === "year") return d.id.startsWith(targetYear + "-");
      return true;
    });
}

async function handleGet(req, res, token) {
  const url = new URL(String(req.url || "/"), "http://localhost");
  const q = req.query && typeof req.query === "object" ? req.query : {};
  const kind = String(q.kind !== undefined ? q.kind : (url.searchParams.get("kind") || "")).trim();

  if (kind === "automix_model") {
    const mr = await fetch(FS + "/ml_models/automix_latest", {
      headers: { Authorization: "Bearer " + token },
      signal: AbortSignal.timeout(8000)
    });
    if (mr.status === 404) {
      res.status(404).json({ found: false });
      return;
    }
    if (!mr.ok) throw new Error("firestore get automix_model " + mr.status);
    const f = (await mr.json()).fields || {};
    const rawJson = readStr(f, "modelJson");
    let model = null;
    if (rawJson) {
      try { model = JSON.parse(rawJson); } catch (err) { model = null; }
    }
    res.status(200).json({ found: true, model: model || f, updatedAt: readStr(f, "updatedAt") });
    return;
  }

  const deviceId = String(q.deviceId !== undefined ? q.deviceId : (url.searchParams.get("deviceId") || "")).trim();
  if (!DEVICE_ID_RE.test(deviceId)) {
    res.status(400).json({ error: "bad_device_id" });
    return;
  }
  const userHash = computeUserHash(deviceId);
  const scope = String(q.scope !== undefined ? q.scope : (url.searchParams.get("scope") || "all")).trim().toLowerCase();
  if (scope !== "month" && scope !== "year" && scope !== "all") {
    res.status(400).json({ error: "bad_scope" });
    return;
  }

  const nowIso = new Date().toISOString();
  const reqMonth = String(q.month !== undefined ? q.month : (url.searchParams.get("month") || "")).trim();
  const reqYear = String(q.year !== undefined ? q.year : (url.searchParams.get("year") || "")).trim();
  const targetMonth = MONTH_RE.test(reqMonth) ? reqMonth : nowIso.slice(0, 7);
  const targetYear = YEAR_RE.test(reqYear) ? reqYear : (MONTH_RE.test(reqMonth) ? reqMonth.slice(0, 4) : nowIso.slice(0, 4));

  const atomicDocs = await loadAtomicMonthlyDocs(token, userHash, scope, targetMonth, targetYear);
  let totalListenMs = 0;
  let playCount = 0;
  const months = [];
  const songMap = new Map();
  const artistMap = new Map();
  const genreMap = new Map();
  const listeningHours = {};

  if (atomicDocs.length > 0) {
    for (const d of atomicDocs) {
      if (!months.includes(d.id)) months.push(d.id);
      const f = d.fields;
      const plays = readNum(f, "total_plays");
      const mins = readNum(f, "total_minutes");
      playCount += plays;
      totalListenMs += Math.round(mins * 60000);

      for (const [sk, sv] of Object.entries(readMapFields(f, "top_songs"))) {
        const val = readNum({ v: sv }, "v");
        mergeRanked(songMap, sk, { videoId: sk, title: sk, artist: "", thumbUrl: null, listenMs: Math.round(val), plays: 0 });
      }
      for (const [ak, av] of Object.entries(readMapFields(f, "top_artists"))) {
        const val = readNum({ v: av }, "v");
        mergeRanked(artistMap, ak, { name: ak, listenMs: Math.round(val), plays: 0 });
      }
      for (const [gk, gv] of Object.entries(readMapFields(f, "top_genres"))) {
        const val = readNum({ v: gv }, "v");
        const cur = genreMap.get(gk) || { genre: gk, listenMs: 0, plays: 0 };
        cur.listenMs += Math.round(val);
        genreMap.set(gk, cur);
      }
      for (const [hk, hv] of Object.entries(readMapFields(f, "listening_hours"))) {
        const val = readNum({ v: hv }, "v");
        listeningHours[hk] = (listeningHours[hk] || 0) + val;
      }
    }
  } else {
    // Fallback to legacy listening_stats_monthly collection
    const monthlyDocs = await queryByDevice(token, "listening_stats_monthly", deviceId, 240);
    for (const f of monthlyDocs) {
      const m = readStr(f, "month");
      const y = readStr(f, "year") || m.slice(0, 4);
      if (scope === "month" && m !== targetMonth) continue;
      if (scope === "year" && y !== targetYear) continue;
      if (m && !months.includes(m)) months.push(m);
      totalListenMs += readNum(f, "totalListenMs");
      playCount += readNum(f, "playCount");
      for (const sf of readMapArray(f, "topSongs")) {
        const videoId = readStr(sf, "videoId");
        const title = readStr(sf, "title");
        const artist = readStr(sf, "artist");
        const key = videoId || (title + "|" + artist);
        if (!key) continue;
        mergeRanked(songMap, key, {
          videoId, title, artist, thumbUrl: readStr(sf, "thumbUrl") || null,
          listenMs: readNum(sf, "listenMs"), plays: readNum(sf, "plays")
        });
      }
      for (const af of readMapArray(f, "topArtists")) {
        const name = readStr(af, "name");
        if (!name) continue;
        mergeRanked(artistMap, name, {
          name, listenMs: readNum(af, "listenMs"), plays: readNum(af, "plays")
        });
      }
    }
  }

  months.sort().reverse();
  const topSongs = [...songMap.values()].sort((a, b) => b.listenMs - a.listenMs).slice(0, 25);
  const topArtists = [...artistMap.values()].sort((a, b) => b.listenMs - a.listenMs).slice(0, 25);
  const topGenres = [...genreMap.values()].sort((a, b) => b.listenMs - a.listenMs).slice(0, 20);
  const periodLabel = scope === "month" ? targetMonth : (scope === "year" ? targetYear : "All-Time");

  res.status(200).json({
    ok: true,
    deviceId,
    userHash,
    scope,
    periodLabel,
    months,
    totalListenMs,
    playCount,
    totalPlays: playCount,
    totalMinutes: Math.round((totalListenMs / 60000) * 100) / 100,
    topSongs,
    topArtists,
    topGenres,
    listeningHours
  });
}

module.exports = async (req, res) => {
  res.setHeader("Cache-Control", "no-store");
  const limit = req.method === "POST" ? 30 : 60;
  if (!guard(req, res, "telemetry_" + req.method, limit, 60 * 1000)) return;
  if (req.method !== "GET" && req.method !== "POST") {
    res.status(405).json({ error: "method_not_allowed" });
    return;
  }
  if (req.method === "POST" && !appKeyAuthorized(req)) {
    res.status(401).json({ error: "unauthorized" });
    return;
  }
  if (!process.env.FIREBASE_SERVICE_ACCOUNT) {
    res.status(503).json({ error: "not_configured" });
    return;
  }
  try {
    const token = await googleToken();
    if (req.method === "POST") {
      await handlePost(req, res, token);
    } else {
      await handleGet(req, res, token);
    }
  } catch (error) {
    res.status(502).json({ error: "server_error" });
  }
};
