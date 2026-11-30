const { admin, db, crypto, normEmail, docId, hashCode } = require('./_lib');

const MAX_ATTEMPTS = 5;

module.exports = async (req, res) => {
  if (req.method !== 'POST') return res.status(405).json({ error: 'غير مسموح' });
  try {
    const b = req.body || {};
    const email = normEmail(b.email);
    const code = String(b.code || '').trim();
    const password = String(b.password || '');
    const name = String(b.name || '').trim().slice(0, 60);

    if (!email || code.length !== 6) return res.status(400).json({ error: 'الكود غير صحيح' });
    if (password.length < 6) return res.status(400).json({ error: 'كلمة المرور 6 أحرف على الأقل' });

    const ref = db.collection('emailCodes').doc(docId(email));
    const snap = await ref.get();
    if (!snap.exists) return res.status(400).json({ error: 'اطلب كوداً جديداً' });

    const d = snap.data();
    if (Date.now() > d.expiresAt) {
      await ref.delete();
      return res.status(400).json({ error: 'انتهت صلاحية الكود، اطلب كوداً جديداً' });
    }
    if ((d.attempts || 0) >= MAX_ATTEMPTS) {
      await ref.delete();
      return res.status(429).json({ error: 'محاولات كثيرة، اطلب كوداً جديداً' });
    }

    const a = Buffer.from(hashCode(email, code));
    const c = Buffer.from(d.codeHash);
    if (a.length !== c.length || !crypto.timingSafeEqual(a, c)) {
      await ref.update({ attempts: admin.firestore.FieldValue.increment(1) });
      return res.status(400).json({ error: 'الكود غير صحيح' });
    }

    // الكود صحيح: ننشئ الحساب من السيرفر والبريد موثّق
    try {
      await admin.auth().createUser({ email, password, displayName: name || undefined, emailVerified: true });
    } catch (e) {
      if (e.code === 'auth/email-already-exists') return res.status(409).json({ error: 'هذا البريد مسجّل مسبقاً' });
      throw e;
    }
    await ref.delete();
    return res.status(200).json({ ok: true });
  } catch (e) {
    console.error(e);
    return res.status(500).json({ error: 'حدث خطأ، حاول مرة أخرى' });
  }
};
