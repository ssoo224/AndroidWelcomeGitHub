const { admin, db, readBody, getIp, ipBan, emailBan, untilText, isDevToken, wipeAccount, DEV_EMAILS } = require('./_lib');

const contact = () => process.env.SUPPORT_EMAIL || process.env.GMAIL_USER || DEV_EMAILS[0] || '';

// بوابة التطبيق: يستدعيها عند الفتح (بتوكن إن كان مسجّلاً). تتحقق من حظر الـIP والإيميل،
// وتسجّل IP الجهاز ومعلوماته (يراها المطوّر فقط عبر /api/admin).
// عند أي خطأ في السيرفر نردّ ok (لا نحظر أحداً بالغلط).
module.exports = async (req, res) => {
  if (req.method !== 'POST') return res.status(405).json({ error: 'غير مسموح' });
  try {
    const b = await readBody(req);
    const ip = getIp(req);

    let decoded = null;
    if (b.idToken) {
      try { decoded = await admin.auth().verifyIdToken(String(b.idToken)); } catch (e) { decoded = null; }
    }
    const dev = decoded ? isDevToken(decoded) : false;

    // 1) حظر الـIP (المطوّر مستثنى حتى لا يُقفل على نفسه)
    if (!dev) {
      const ib = await ipBan(ip);
      if (ib) {
        return res.status(200).json({ banned: true, kind: 'ip', until: ib.until, untilText: untilText(ib.until), ip, contact: contact() });
      }
    }
    if (!decoded) return res.status(200).json({ ok: true });

    // 2) هل الحساب ما زال موجوداً؟ (حُذف بحظر الإيميل مثلاً) -> يُسجَّل خروجه من التطبيق
    let user;
    try {
      user = await admin.auth().getUser(decoded.uid);
    } catch (e) {
      if (e.code === 'auth/user-not-found') return res.status(200).json({ signedOut: true });
      throw e;
    }

    // 3) حظر الإيميل: يُحذف الحساب إن بقي
    if (!dev) {
      const eb = await emailBan(user.email);
      if (eb) {
        await wipeAccount(user.uid);
        return res.status(200).json({ banned: true, kind: 'email', until: eb.until, untilText: untilText(eb.until), signedOut: true, contact: contact() });
      }
    }

    // 4) تسجيل آخر IP والجهاز (آخر 10 عناوين مختلفة)
    const now = Date.now();
    const ref = db.collection('userDevices').doc(user.uid);
    const snap = await ref.get();
    let ips = (snap.exists && snap.get('ips')) || [];
    ips = ips.filter((x) => x && x.ip !== ip);
    ips.unshift({ ip, at: now });
    ips = ips.slice(0, 10);
    const dv = b.device && typeof b.device === 'object' ? b.device : {};
    const clean = {};
    ['model', 'brand', 'android', 'sdk', 'app', 'lang', 'net'].forEach((k) => { if (dv[k] != null) clean[k] = String(dv[k]).slice(0, 80); });
    await ref.set({ lastIp: ip, lastSeen: now, ips, device: clean }, { merge: true });

    return res.status(200).json({ ok: true });
  } catch (e) {
    console.error('gate', e);
    return res.status(200).json({ ok: true });
  }
};
