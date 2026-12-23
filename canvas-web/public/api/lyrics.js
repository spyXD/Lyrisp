const crypto = require("crypto");
const { guard } = require("./_guard");
const { googleToken } = require("./_maintenance");

const PROJECT_ID = "zennith-app-d24c6";
const FS = "https://firestore.googleapis.com/v1/projects/" + PROJECT_ID + "/databases/(default)/documents";
const VIDEO_ID_RE = /^[A-Za-z0-9_-]{4,64}$/;
const LANG_RE = /^[A-Za-z-]{2,12}$/;

function signReview(videoId) {
  if (!process.env.SESSION_SECRET) return "";
  return crypto
    .createHmac("sha256", process.env.SESSION_SECRET)
    .update("lyrics-review:" + videoId)
    .digest("base64url");
}

function verifySig(videoId, sig) {
  if (!process.env.SESSION_SECRET || !sig) return false;
  const want = Buffer.from(signReview(videoId));
  const got = Buffer.from(String(sig));
  return got.length === want.length && crypto.timingSafeEqual(got, want);
}

function escapeHtml(text) {
  return String(text == null ? "" : text)
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function fsStr(val, maxLen = 24000) {
  return { stringValue: String(val == null ? "" : val).slice(0, maxLen) };
}

function readStr(fields, key, fallback = "") {
  const f = fields && fields[key];
  return f && f.stringValue !== undefined ? String(f.stringValue) : fallback;
}

function parseBody(req) {
  if (req.body && typeof req.body === "object") return req.body;
  if (typeof req.body === "string" && req.body.trim()) {
    const raw = req.body.trim();
    if (raw.startsWith("{")) {
      try {
        return JSON.parse(raw);
      } catch (err) {
        return null;
      }
    }
    const params = new URLSearchParams(raw);
    const out = {};
    for (const [k, v] of params.entries()) out[k] = v;
    return out;
  }
  return null;
}

function getParam(req, url, key, fallback = "") {
  const q = req.query && typeof req.query === "object" ? req.query : {};
  if (q[key] !== undefined) return String(q[key]);
  const v = url.searchParams.get(key);
  return v !== null ? String(v) : fallback;
}

const CANONICAL_HOST = "zennith-pc-public-two.vercel.app";

async function notifyReviewers(videoId, title, artist, lang, sig) {
  if (!sig || !process.env.DISCORD_WEBHOOK_URL) return;
  const reviewUrl =
    "https://" + CANONICAL_HOST + "/api/lyrics?review=1&videoId=" +
    encodeURIComponent(videoId) + "&sig=" + encodeURIComponent(sig);
  const msg =
    "New Lyrisp AI Lyrics Draft (" + lang + ")\n" +
    "Song: " + (title || videoId) + (artist ? " - " + artist : "") + "\n" +
    "Review & Approve: " + reviewUrl;

  try {
    await fetch(process.env.DISCORD_WEBHOOK_URL, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ content: msg }),
      signal: AbortSignal.timeout(3000)
    });
  } catch (err) {}
}

function renderReviewHtml(videoId, sig, doc) {
  return (
    "<!doctype html><html><head><meta charset='utf-8'>" +
    "<meta name='viewport' content='width=device-width,initial-scale=1'>" +
    "<title>Lyrisp Lyrics Review - " + escapeHtml(doc.title || videoId) + "</title>" +
    "<style>body{font-family:system-ui,sans-serif;background:#111318;color:#f3f4f6;max-width:860px;margin:24px auto;padding:0 16px}" +
    "textarea{width:100%;min-height:420px;background:#1a1d24;color:#e5e7eb;border:1px solid #374151;border-radius:8px;padding:12px;font-family:monospace;font-size:13px}" +
    "button{margin-top:12px;padding:10px 20px;background:#fa243c;color:#fff;border:none;border-radius:8px;font-weight:600;cursor:pointer}" +
    ".meta{color:#9ca3af;margin-bottom:12px}</style></head><body>" +
    "<h2>Lyrisp HITL Lyrics Review</h2>" +
    "<div class='meta'><b>" + escapeHtml(doc.title || videoId) + "</b> — " + escapeHtml(doc.artist || "Unknown") +
    " · Status: <b>" + escapeHtml(doc.status) + "</b> · Lang: " + escapeHtml(doc.targetLang) + "</div>" +
    "<form method='POST' action='/api/lyrics?action=approve&videoId=" +
    encodeURIComponent(videoId) + "&sig=" + encodeURIComponent(sig) + "'>" +
    "<textarea name='linesJson'>" + escapeHtml(doc.linesJson) + "</textarea>" +
    "<br><button type='submit'>Approve &amp; Publish</button>" +
    "</form></body></html>"
  );
}

module.exports = async (req, res) => {
  res.setHeader("Cache-Control", "no-store");
  if (!guard(req, res, "lyrics", 60, 60 * 1000)) return;
  if (req.method !== "GET" && req.method !== "POST") {
    res.status(405).json({ error: "method_not_allowed" });
    return;
  }
  if (!process.env.FIREBASE_SERVICE_ACCOUNT) {
    res.status(503).json({ error: "not_configured" });
    return;
  }

  const url = new URL(String(req.url || "/"), "http://localhost");
  const token = await googleToken();
  const headers = { Authorization: "Bearer " + token, "Content-Type": "application/json" };

  if (req.method === "GET") {
    if (getParam(req, url, "slang") === "1") {
      try {
        const slangRes = await fetch(FS + "/config/slang_dict", {
          headers: { Authorization: "Bearer " + token },
          signal: AbortSignal.timeout(8000)
        });
        if (slangRes.status === 404) {
          res.status(200).json({ found: false });
          return;
        }
        if (!slangRes.ok) throw new Error("firestore get slang " + slangRes.status);
        const sf = (await slangRes.json()).fields || {};
        const decodeMap = (jsonKey, mapKey) => {
          const raw = readStr(sf, jsonKey);
          if (raw) {
            try {
              const p = JSON.parse(raw);
              if (p && typeof p === "object" && !Array.isArray(p)) return p;
            } catch (err) {}
          }
          const mv = sf[mapKey] && sf[mapKey].mapValue && sf[mapKey].mapValue.fields ? sf[mapKey].mapValue.fields : {};
          const out = {};
          for (const [k, v] of Object.entries(mv)) {
            if (v && v.stringValue !== undefined) out[k] = String(v.stringValue);
          }
          return out;
        };
        res.status(200).json({
          found: true,
          hints: decodeMap("hintsJson", "hints"),
          pre_replace: decodeMap("preReplaceJson", "pre_replace"),
          updatedAt: readStr(sf, "updatedAt")
        });
        return;
      } catch (err) {
        res.status(502).json({ error: "server_error" });
        return;
      }
    }

    const videoId = getParam(req, url, "videoId").trim();
    if (!VIDEO_ID_RE.test(videoId)) {
      res.status(400).json({ error: "bad_video_id" });
      return;
    }
    const langRaw = getParam(req, url, "lang", "th").trim().toLowerCase();
    const lang = LANG_RE.test(langRaw) ? langRaw : "th";
    const review = getParam(req, url, "review") === "1";
    const sig = getParam(req, url, "sig").trim();

    if (review && !verifySig(videoId, sig)) {
      res.status(403).json({ error: "bad_sig" });
      return;
    }

    try {
      const got = await fetch(FS + "/songs_lyrics/" + encodeURIComponent(videoId), {
        headers: { Authorization: "Bearer " + token },
        signal: AbortSignal.timeout(8000)
      });
      if (got.status === 404) {
        if (review) {
          res.setHeader("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'");
          res.setHeader("Content-Type", "text/html; charset=utf-8");
          res.status(404).send("<h3>Lyrics draft not found</h3>");
        } else {
          res.status(200).json({ found: false, status: "none" });
        }
        return;
      }
      if (!got.ok) throw new Error("firestore get " + got.status);
      const f = (await got.json()).fields || {};
      const doc = {
        videoId,
        title: readStr(f, "title"),
        artist: readStr(f, "artist"),
        targetLang: readStr(f, "targetLang", "th"),
        status: readStr(f, "status", "pending"),
        linesJson: readStr(f, "linesJson", "{}"),
        provider: readStr(f, "provider"),
        updatedAt: readStr(f, "updatedAt")
      };

      if (review) {
        res.setHeader("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'");
        res.setHeader("Content-Type", "text/html; charset=utf-8");
        res.status(200).send(renderReviewHtml(videoId, sig, doc));
        return;
      }

      if (doc.status !== "approved" || (doc.targetLang && doc.targetLang.toLowerCase() !== lang)) {
        res.status(200).json({ found: false, status: doc.status });
        return;
      }

      let parsed = {};
      try { parsed = JSON.parse(doc.linesJson || "{}"); } catch (err) { parsed = {}; }
      let linesOut = [];
      let thOut = [];
      let pronOut = [];
      if (Array.isArray(parsed)) {
        linesOut = parsed.map((x) => ({ time_ms: Number(x.time_ms || 0), text: String(x.th || x.translated || x.text || "") }));
        thOut = linesOut;
        pronOut = parsed.some((x) => x && x.pron)
          ? parsed.map((x) => ({ time_ms: Number(x.time_ms || 0), text: String(x.pron || "") }))
          : [];
      } else {
        linesOut = Array.isArray(parsed.lines) ? parsed.lines : [];
        thOut = Array.isArray(parsed.th) ? parsed.th : linesOut;
        pronOut = Array.isArray(parsed.pron) ? parsed.pron : [];
      }
      res.status(200).json({
        found: true,
        videoId: doc.videoId,
        title: doc.title,
        artist: doc.artist,
        targetLang: doc.targetLang,
        status: "approved",
        lines: linesOut,
        th: thOut,
        pron: pronOut,
        linesJson: doc.linesJson,
        provider: doc.provider,
        updatedAt: doc.updatedAt
      });
      return;
    } catch (err) {
      res.status(502).json({ error: "server_error" });
      return;
    }
  }

  // POST
  const action = getParam(req, url, "action").trim().toLowerCase();
  const body = parseBody(req) || {};

  if (action === "approve") {
    const videoId = (getParam(req, url, "videoId") || String(body.videoId || "")).trim();
    const sig = (getParam(req, url, "sig") || String(body.sig || "")).trim();
    if (!VIDEO_ID_RE.test(videoId) || !verifySig(videoId, sig)) {
      res.status(403).json({ error: "bad_sig" });
      return;
    }
    const rawLinesJson = typeof body.linesJson === "string"
      ? body.linesJson
      : JSON.stringify({
          lines: Array.isArray(body.lines) ? body.lines : [],
          th: Array.isArray(body.th) ? body.th : [],
          pron: Array.isArray(body.pron) ? body.pron : []
        });
    if (Buffer.byteLength(rawLinesJson, "utf8") > 24000) {
      res.status(413).json({ error: "doc_too_large" });
      return;
    }
    try { JSON.parse(rawLinesJson); } catch (err) {
      res.status(400).json({ error: "bad_lines_json" });
      return;
    }
    try {
      const updatedAt = new Date().toISOString();
      const mask = "updateMask.fieldPaths=linesJson&updateMask.fieldPaths=status&updateMask.fieldPaths=updatedAt";
      const wr = await fetch(FS + "/songs_lyrics/" + encodeURIComponent(videoId) + "?" + mask, {
        method: "PATCH",
        headers,
        body: JSON.stringify({
          fields: {
            linesJson: fsStr(rawLinesJson, 24000),
            status: fsStr("approved", 32),
            updatedAt: fsStr(updatedAt, 64)
          }
        }),
        signal: AbortSignal.timeout(8000)
      });
      if (!wr.ok) throw new Error("firestore approve " + wr.status);
      const accept = String(req.headers.accept || "");
      if (accept.includes("text/html")) {
        res.setHeader("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'");
        res.setHeader("Content-Type", "text/html; charset=utf-8");
        res.status(200).send("<h3>Approved &amp; published for " + escapeHtml(videoId) + "</h3>");
      } else {
        res.status(200).json({ ok: true, videoId, status: "approved" });
      }
      return;
    } catch (err) {
      res.status(502).json({ error: "server_error" });
      return;
    }
  }

  // Save pending AI translation draft (without overwriting approved docs)
  const videoId = String(body.videoId || "").trim();
  if (!VIDEO_ID_RE.test(videoId)) {
    res.status(400).json({ error: "bad_video_id" });
    return;
  }
  const langRaw = String(body.targetLang || "th").trim().toLowerCase();
  const targetLang = LANG_RE.test(langRaw) ? langRaw : "th";
  const linesJson = typeof body.linesJson === "string"
    ? body.linesJson
    : JSON.stringify({
        lines: Array.isArray(body.lines) ? body.lines : [],
        th: Array.isArray(body.th) ? body.th : (Array.isArray(body.lines) ? body.lines : []),
        pron: Array.isArray(body.pron) ? body.pron : []
      });
  if (Buffer.byteLength(linesJson, "utf8") > 24500) {
    res.status(413).json({ error: "doc_too_large" });
    return;
  }
  try { JSON.parse(linesJson); } catch (err) {
    res.status(400).json({ error: "bad_lines_json" });
    return;
  }

  try {
    const existing = await fetch(FS + "/songs_lyrics/" + encodeURIComponent(videoId), {
      headers: { Authorization: "Bearer " + token },
      signal: AbortSignal.timeout(8000)
    });
    if (existing.ok) {
      const ef = (await existing.json()).fields || {};
      if (readStr(ef, "status") === "approved") {
        res.status(200).json({ ok: true, videoId, status: "approved", preserved: true });
        return;
      }
    }

    const title = String(body.title || "").trim().slice(0, 200);
    const artist = String(body.artist || "").trim().slice(0, 160);
    const provider = String(body.provider || "").trim().slice(0, 80);
    const updatedAt = new Date().toISOString();

    const wr = await fetch(FS + "/songs_lyrics/" + encodeURIComponent(videoId), {
      method: "PATCH",
      headers,
      body: JSON.stringify({
        fields: {
          videoId: fsStr(videoId, 64),
          title: fsStr(title, 200),
          artist: fsStr(artist, 160),
          targetLang: fsStr(targetLang, 12),
          status: fsStr("pending", 32),
          linesJson: fsStr(linesJson, 24500),
          provider: fsStr(provider, 80),
          updatedAt: fsStr(updatedAt, 64)
        }
      }),
      signal: AbortSignal.timeout(8000)
    });
    if (!wr.ok) throw new Error("firestore save pending " + wr.status);

    await notifyReviewers(videoId, title, artist, targetLang, signReview(videoId));
    res.status(200).json({ ok: true, videoId, status: "pending" });
  } catch (err) {
    res.status(502).json({ error: "server_error" });
  }
};
