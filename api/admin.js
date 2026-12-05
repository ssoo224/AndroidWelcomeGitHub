const { admin, db, readBody, getIp, ipKey, emailKey, normEmail, isDevToken, ipBan, emailBan, untilText, wipeAccount, DEV_EMAILS } = require('./_lib');

const IP_RE = /^[0-9a-fA-F:.]{3,45}$/;
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const banUntil = (days) => { const d = Number(days) || 0; return d > 0 ? Date.now() + d * 86400000 : 0; };
const fail = (res, code, error, extra) => res.status(code).json(Object.assign({ error }, extra || {}));

// أوامر المطوّر فقط: معلومات مستخدم، حظر/رفع حظر IP، حظر/رفع حظر إيميل (مع حذف حسابه)، قائمة المحظورين.
module.exports = async (req, res) => {
  if (req.method !== 'POST') return fail(res, 405, 'غير مسموح');
  try {
    const b = await readBody(req);
    let decoded;
    try {
      decoded = await admin.auth().verifyIdToken(String(b.idToken || ''));
    } catch (e) {
      return fail(res, 401, 'انتهت الجلسة، سجّل الدخول من جديد');
    }
    if (!isDevToken(decoded)) {
      const needUid = !String(process.env.DEV_UIDS || '').trim() && decoded.email_verified !== true;
      return fail(res, 403, 'غير مصرّح', needUid ? { detail: 'ضع UID حسابك في متغير DEV_UIDS بـVercel' } : {});
    }
    const action = String(b.action || '');

    // ---------- معلومات مستخدم ----------
    if (action === 'userInfo') {
      const uid = String(b.uid || '');
      if (!uid) return fail(res, 400, 'طلب غير صالح');
      let u;
      try { u = await admin.auth().getUser(uid); } catch (e) { return fail(res, 404, 'المستخدم غير موجود'); }
      const [ud, dv] = await Promise.all([db.collection('users').doc(uid).get(), db.collection('userDevices').doc(uid).get()]);
      const lastIp = dv.exists ? (dv.get('lastIp') || '') : '';
      const ib = lastIp ? await ipBan(lastIp) : null;
      const eb = u.email ? await emailBan(u.email) : null;
      return res.status(200).json({
        ok: true,
        info: {
          uid, email: u.email || '', emailVerified: !!u.emailVerified, disabled: !!u.disabled,
          created: u.metadata.creationTime || '', lastSignIn: u.metadata.lastSignInTime || '',
          name: ud.exists ? (ud.get('name') || '') : '', username: ud.exists ? (ud.get('username') || '') : '',
          lastIp, lastSeen: dv.exists ? (dv.get('lastSeen') || 0) : 0,
          ips: dv.exists ? (dv.get('ips') || []) : [], device: dv.exists ? (dv.get('device') || {}) : {},
          ipBanned: !!ib, emailBanned: !!eb,
        },
      });
    }

    // ---------- حظر IP ----------
    if (action === 'banIp') {
      const ip = String(b.ip || '').trim();
      if (!IP_RE.test(ip) || !(ip.includes('.') || ip.includes(':'))) return fail(res, 400, 'عنوان IP غير صالح');
      if (ip === getIp(req)) return fail(res, 400, 'هذا هو IP الحالي الخاص بك، لا يمكن حظره');
      const until = banUntil(b.days);
      await db.collection('bannedIps').doc(ipKey(ip)).set({
        ip, until, reason: String(b.reason || '').slice(0, 200), by: decoded.uid, createdAt: Date.now(),
      });
      return res.status(200).json({ ok: true, until, untilText: untilText(until) });
    }
    if (action === 'unbanIp') {
      const ip = String(b.ip || '').trim();
      if (!ip) return fail(res, 400, 'طلب غير صالح');
      await db.collection('bannedIps').doc(ipKey(ip)).delete();
      return res.status(200).json({ ok: true });
    }

    // ---------- حظر إيميل (يحذف الحساب إن وُجد) ----------
    if (action === 'banEmail') {
      const email = normEmail(b.email);
      if (!EMAIL_RE.test(email)) return fail(res, 400, 'البريد الإلكتروني غير صالح');
      if (DEV_EMAILS.includes(email)) return fail(res, 400, 'لا يمكن حظر بريد مطوّر');
      const until = banUntil(b.days);
      await db.collection('bannedEmails').doc(emailKey(email)).set({
        email, until, reason: String(b.reason || '').slice(0, 200), by: decoded.uid, createdAt: Date.now(),
      });
      let deleted = false;
      try {
        const u = await admin.auth().getUserByEmail(email);
        await wipeAccount(u.uid);
        deleted = true;
      } catch (e) {
        if (e.code !== 'auth/user-not-found') throw e;
      }
      return res.status(200).json({ ok: true, until, untilText: untilText(until), deleted });
    }
    if (action === 'unbanEmail') {
      const email = normEmail(b.email);
      if (!email) return fail(res, 400, 'طلب غير صالح');
      await db.collection('bannedEmails').doc(emailKey(email)).delete();
      return res.status(200).json({ ok: true });
    }

    // ---------- قائمة المحظورين (ننظّف المنتهية) ----------
    if (action === 'listBans') {
      const now = Date.now();
      const [ips, ems] = await Promise.all([
        db.collection('bannedIps').orderBy('createdAt', 'desc').limit(200).get(),
        db.collection('bannedEmails').orderBy('createdAt', 'desc').limit(200).get(),
      ]);
      const pick = (snap, key) => {
        const out = [];
        const stale = [];
        snap.forEach((d) => {
          const until = d.get('until') || 0;
          if (until && until < now) { stale.push(d.ref); return; }
          out.push({ [key]: d.get(key), until, untilText: untilText(until), reason: d.get('reason') || '', createdAt: d.get('createdAt') || 0 });
        });
        return { out, stale };
      };
      const a = pick(ips, 'ip');
      const e = pick(ems, 'email');
      const stale = a.stale.concat(e.stale);
      if (stale.length) { const wb = db.batch(); stale.forEach((r) => wb.delete(r)); await wb.commit(); }
      return res.status(200).json({ ok: true, ips: a.out, emails: e.out });
    }

    return fail(res, 400, 'طلب غير صالح');
  } catch (e) {
    console.error('admin', e);
    return fail(res, 500, 'حدث خطأ', { detail: String((e && e.message) || e).slice(0, 160) });
  }
};
