const { admin, db, crypto, normEmail, docId, hashCode, PURPOSES, readBody, DEV_EMAILS, getIp, ipBan, emailBan, untilText } = require('./_lib');

const MAX_ATTEMPTS = 5;

module.exports = async (req, res) => {
  if (req.method !== 'POST') return res.status(405).json({ error: 'غير مسموح' });
  try {
    const b = await readBody(req);
    const purpose = String(b.purpose || 'signup');
    if (!PURPOSES[purpose]) return res.status(400).json({ error: 'طلب غير صالح' });

    const code = String(b.code || '').trim();
    if (code.length !== 6) return res.status(400).json({ error: 'الكود غير صحيح' });

    let email, uid;
    if (purpose === 'login' || purpose === 'delete') {
      let decoded;
      try {
        decoded = await admin.auth().verifyIdToken(String(b.idToken || ''));
      } catch (e) {
        return res.status(401).json({ error: 'انتهت الجلسة، حاول مرة أخرى' });
      }
      email = normEmail(decoded.email);
      uid = decoded.uid;
    } else {
      email = normEmail(b.email);
    }
    if (!email) return res.status(400).json({ error: 'الكود غير صحيح' });

    if (!DEV_EMAILS.includes(email)) {
      const eb = await emailBan(email);
      if (eb) return res.status(403).json({ error: 'هذا البريد الإلكتروني محظور ' + untilText(eb.until), banned: true, until: eb.until });
      const ib = await ipBan(getIp(req));
      if (ib) return res.status(403).json({ error: 'أنت محظور من استخدام التطبيق (حظر IP) ' + untilText(ib.until), banned: true, until: ib.until });
    }

    const password = String(b.password || '');
    const newPassword = String(b.newPassword || '');
    const name = String(b.name || '').trim().slice(0, 60);
    if (purpose === 'signup' && password.length < 6) return res.status(400).json({ error: 'كلمة المرور 6 أحرف على الأقل' });
    if (purpose === 'reset' && newPassword.length < 6) return res.status(400).json({ error: 'كلمة المرور 6 أحرف على الأقل' });

    const ref = db.collection('emailCodes').doc(docId(purpose, email));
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

    const a = Buffer.from(hashCode(purpose, email, code));
    const c = Buffer.from(d.codeHash);
    if (a.length !== c.length || !crypto.timingSafeEqual(a, c)) {
      await ref.update({ attempts: admin.firestore.FieldValue.increment(1) });
      return res.status(400).json({ error: 'الكود غير صحيح' });
    }

    // الكود صحيح: ننفّذ الإجراء حسب الغرض
    if (purpose === 'signup') {
      try {
        await admin.auth().createUser({ email, password, displayName: name || undefined, emailVerified: true });
      } catch (e) {
        if (e.code === 'auth/email-already-exists') return res.status(409).json({ error: 'هذا البريد مسجّل مسبقاً' });
        throw e;
      }
    } else if (purpose === 'reset') {
      let user;
      try {
        user = await admin.auth().getUserByEmail(email);
      } catch (e) {
        return res.status(404).json({ error: 'هذا البريد غير مسجّل' });
      }
      await admin.auth().updateUser(user.uid, { password: newPassword });
    } else if (purpose === 'delete') {
      // نحذف وثيقة المستخدم وكل ما تحتها (صور، جلسات...) فيتحرر اسم المستخدم، ثم حساب الدخول فيتحرر الإيميل
      await db.recursiveDelete(db.collection('users').doc(uid));
      await admin.auth().deleteUser(uid);
    }
    // login: لا شيء إضافي، نجاح الكود هو التأكيد

    await ref.delete();
    return res.status(200).json({ ok: true });
  } catch (e) {
    console.error(e);
    return res.status(500).json({ error: 'حدث خطأ، حاول مرة أخرى' });
  }
};
