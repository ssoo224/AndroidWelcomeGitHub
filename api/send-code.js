const { admin, db, mailer, crypto, normEmail, docId, hashCode } = require('./_lib');

const COOLDOWN_MS = 60 * 1000;
const TTL_MS = 10 * 60 * 1000;

module.exports = async (req, res) => {
  if (req.method !== 'POST') return res.status(405).json({ error: 'غير مسموح' });
  try {
    const email = normEmail((req.body || {}).email);
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
      return res.status(400).json({ error: 'البريد الإلكتروني غير صالح' });
    }

    // البريد مسجّل مسبقاً؟
    try {
      await admin.auth().getUserByEmail(email);
      return res.status(409).json({ error: 'هذا البريد مسجّل مسبقاً' });
    } catch (e) {
      if (e.code !== 'auth/user-not-found') throw e;
    }

    const ref = db.collection('emailCodes').doc(docId(email));
    const snap = await ref.get();
    const now = Date.now();
    if (snap.exists && now - (snap.get('sentAt') || 0) < COOLDOWN_MS) {
      return res.status(429).json({ error: 'انتظر دقيقة قبل طلب كود جديد' });
    }

    const code = String(crypto.randomInt(100000, 1000000));
    await ref.set({ codeHash: hashCode(email, code), expiresAt: now + TTL_MS, attempts: 0, sentAt: now });

    await mailer.sendMail({
      from: `"بابل" <${process.env.GMAIL_USER}>`,
      to: email,
      subject: 'كود التحقق - بابل',
      html: `<div dir="rtl" style="font-family:Arial,sans-serif;text-align:center;padding:24px">
        <h2>كود التحقق من بريدك</h2>
        <div style="font-size:36px;letter-spacing:8px;font-weight:bold;margin:20px 0">${code}</div>
        <p>صالح لمدة 10 دقائق. إذا لم تطلبه تجاهل هذه الرسالة.</p></div>`,
    });

    return res.status(200).json({ ok: true });
  } catch (e) {
    console.error(e);
    return res.status(500).json({ error: 'تعذّر إرسال الكود، حاول لاحقاً' });
  }
};
