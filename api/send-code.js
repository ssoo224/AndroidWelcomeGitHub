const { admin, db, mailer, crypto, normEmail, docId, hashCode, PURPOSES, emailHtml, readBody, DEV_EMAILS, getIp, ipBan, emailBan, untilText } = require('./_lib');

const COOLDOWN_MS = 60 * 1000;
const TTL_MS = 10 * 60 * 1000;

module.exports = async (req, res) => {
  if (req.method !== 'POST') return res.status(405).json({ error: 'غير مسموح' });
  try {
    const b = await readBody(req);
    const purpose = String(b.purpose || 'signup');
    if (!PURPOSES[purpose]) return res.status(400).json({ error: 'طلب غير صالح' });

    let email;
    if (purpose === 'login' || purpose === 'delete') {
      // الدخول والحذف: الإيميل يُؤخذ من توكن المستخدم نفسه (لا يُصدَّق ما يرسله التطبيق)
      let decoded;
      try {
        decoded = await admin.auth().verifyIdToken(String(b.idToken || ''));
      } catch (e) {
        return res.status(401).json({ error: 'انتهت الجلسة، حاول مرة أخرى' });
      }
      email = normEmail(decoded.email);
      if (!email) return res.status(400).json({ error: 'لا يوجد بريد لهذا الحساب' });
    } else {
      email = normEmail(b.email);
      if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
        return res.status(400).json({ error: 'البريد الإلكتروني غير صالح [v2 ' + purpose + ']' });
      }
      let exists = true;
      try {
        await admin.auth().getUserByEmail(email);
      } catch (e) {
        if (e.code === 'auth/user-not-found') exists = false;
        else throw e;
      }
      if (purpose === 'signup' && exists) return res.status(409).json({ error: 'هذا البريد مسجّل مسبقاً' });
      if (purpose === 'reset' && !exists) return res.status(404).json({ error: 'هذا البريد غير مسجّل' });
    }

    // حظر الإيميل (بمدة) وحظر الـIP: لا تسجيل ولا دخول ولا استعادة (المطوّرون مستثنون)
    if (!DEV_EMAILS.includes(email)) {
      const eb = await emailBan(email);
      if (eb) return res.status(403).json({ error: 'هذا البريد الإلكتروني محظور ' + untilText(eb.until), banned: true, until: eb.until });
      const ib = await ipBan(getIp(req));
      if (ib) return res.status(403).json({ error: 'أنت محظور من استخدام التطبيق (حظر IP) ' + untilText(ib.until), banned: true, until: ib.until });
    }

    const ref = db.collection('emailCodes').doc(docId(purpose, email));
    const snap = await ref.get();
    const now = Date.now();
    if (snap.exists && now - (snap.get('sentAt') || 0) < COOLDOWN_MS) {
      return res.status(429).json({ error: 'انتظر دقيقة قبل طلب كود جديد' });
    }

    const code = String(crypto.randomInt(100000, 1000000));
    await ref.set({ codeHash: hashCode(purpose, email, code), expiresAt: now + TTL_MS, attempts: 0, sentAt: now });

    const P = PURPOSES[purpose];
    await mailer.sendMail({
      from: `"Babylon Chat" <${process.env.GMAIL_USER}>`,
      to: email,
      subject: `${P.icon} ${P.title}`,
      html: emailHtml(purpose, code),
    });

    return res.status(200).json({ ok: true });
  } catch (e) {
    console.error(e);
    return res.status(500).json({ error: 'تعذّر إرسال الكود، حاول لاحقاً' });
  }
};
