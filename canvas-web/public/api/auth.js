const { guard } = require("./_guard");
const { verifyAdminPassword, registerAdminSession } = require("./_maintenance");

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

module.exports = async (req, res) => {
  res.setHeader("Cache-Control", "no-store");
  // Edge rate limit + global Firestore 5-fail/15-min lockout in verifyAdminPassword
  if (!guard(req, res, "auth", 10, 5 * 60 * 1000)) return;
  if (req.method !== "POST") {
    res.status(405).json({ error: "method_not_allowed" });
    return;
  }
  if (!process.env.SESSION_SECRET || !process.env.FIREBASE_SERVICE_ACCOUNT) {
    res.status(503).json({ error: "not_configured" });
    return;
  }

  let body = req.body;
  if (typeof body === "string") {
    try { body = JSON.parse(body); } catch (err) { body = null; }
  }
  if (!body || typeof body !== "object") {
    res.status(400).json({ error: "bad_json" });
    return;
  }

  if (body.action !== "password") {
    res.status(400).json({ error: "bad_action" });
    return;
  }

  const check = await verifyAdminPassword(body.password);
  if (check.unavailable) {
    res.status(503).json({ error: "auth_store_unavailable" });
    return;
  }
  if (check.locked) {
    res.setHeader("Retry-After", String(check.retryAfterSec || 900));
    res.status(429).json({
      error: "account_locked",
      retryAfterSec: check.retryAfterSec || 900
    });
    return;
  }
  if (!check.configured) {
    res.status(503).json({ error: "admin_password_not_set" });
    return;
  }
  if (!check.ok) {
    await sleep(350);
    res.status(401).json({
      error: "invalid_password",
      attemptsRemaining: check.attemptsRemaining
    });
    return;
  }

  const { token, exp, sid } = await registerAdminSession(req, check.tokenVersion, false);
  res.status(200).json({ token, exp, sid, user: { id: "admin", name: "Admin" } });
};
