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
      // حذف ناعم: نحتفظ بوثيقة المستخدم كعلامة مرجعية حتى تبقى الرسائل القديمة
      // مرتبطة بالـ UID نفسه، لكن من دون أي بيانات شخصية أو صورة.
      const userRef = db.collection('users').doc(uid);
      const userSnap = await userRef.get();
      if (userSnap.exists) {
        await userRef.set({
          deleted: true,
          deletedAt: Date.now(),
          name: 'حساب محذوف',
          displayName: 'حساب محذوف',
          username: '',
          email: admin.firestore.FieldValue.delete(),
          bio: '',
          photo: '',
          avatarUrl: '',
          cover: '',
          gov: '',
          governorate: '',
          isVerified: false,
          online: false,
          hideAvatar: true,
          hideLastSeen: true,
          lastSeen: 0
        });

        // تنظيف البيانات الخاصة والصور/الجلسات الفرعية فقط؛ لا نلمس chats أو messages.
        for (const sub of ['private', 'sessions', 'photos']) {
          try { await db.recursiveDelete(userRef.collection(sub)); }
          catch (e) { console.error('delete user subcollection ' + sub, e); }
        }
      }

      // إلغاء توكنات الإشعارات ومعلومات الجهاز حتى لا تصل إشعارات للحساب المحذوف.
      try {
        const tokens = await db.collection('pushTokens').where('uid', '==', uid).get();
        if (!tokens.empty) {
          const batch = db.batch();
          tokens.forEach(doc => batch.delete(doc.ref));
          await batch.commit();
        }
      } catch (e) { console.error('delete push tokens', e); }
      try { await db.collection('userDevices').doc(uid).delete(); } catch (e) { /* قد لا يوجد */ }

      // تعطيل تسجيل الدخول نهائياً. لا نحذف وثيقة users حتى تتعرف المحادثات القديمة على الحساب المحذوف.
      try { await admin.auth().revokeRefreshTokens(uid); } catch (e) { /* قد لا توجد جلسات */ }
      try { await admin.auth().deleteUser(uid); }
      catch (e) { if (e.code !== 'auth/user-not-found') throw e; }
    }
    // login: لا شيء إضافي، نجاح الكود هو التأكيد

    await ref.delete();
    return res.status(200).json({ ok: true });
  } catch (e) {
    console.error(e);
    return res.status(500).json({ error: 'حدث خطأ، حاول مرة أخرى' });
  }
};
