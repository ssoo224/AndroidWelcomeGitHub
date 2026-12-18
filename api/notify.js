const { admin, db, readBody, normEmail, DEV_EMAILS, tokensOf, sendPush } = require('./_lib');

const MAX_AGE_MS = 10 * 60 * 1000;

// يستدعيه تطبيق المرسل بعد إرسال رسالته (أو الإذاعة)، فيدفع السيرفر إشعاراً للمستلمين.
// كل المحتوى يُقرأ من Firestore (لا يُصدَّق ما يرسله التطبيق عدا هوية الطالب).
module.exports = async (req, res) => {
  if (req.method !== 'POST') return res.status(405).json({ error: 'غير مسموح' });
  try {
    const b = await readBody(req);
    let decoded;
    try {
      decoded = await admin.auth().verifyIdToken(String(b.idToken || ''));
    } catch (e) {
      return res.status(401).json({ error: 'انتهت الجلسة' });
    }
    const uid = decoded.uid;

    // ---------- إذاعة المطوّر ----------
    if (b.type === 'bc') {
      if (!DEV_EMAILS.includes(normEmail(decoded.email))) return res.status(403).json({ error: 'غير مسموح' });
      const id = String(b.id || '');
      const bd = await db.collection('broadcasts').doc(id).get();
      if (!bd.exists || bd.get('senderUid') !== uid) return res.status(404).json({ error: 'غير موجودة' });
      const ts = Number(bd.get('ts') || 0);
      if (Date.now() - ts > MAX_AGE_MS) return res.status(200).json({ ok: true, skipped: 'old' });
      try {
        await db.collection('pushState').doc('bc_' + id).create({ at: Date.now() });
      } catch (e) {
        return res.status(200).json({ ok: true, skipped: 'dup' });
      }
      const text = String(bd.get('text') || '').trim().slice(0, 1200);
      if (!text) return res.status(200).json({ ok: true });
      // لكل الأجهزة المسجّلة (ومنها أجهزتك أنت حتى تتأكد أنها وصلت)
      const PAGE = 500;
      let last = null, total = 0;
      const r = { ok: 0, fail: 0, err: '' };
      for (;;) {
        let q = db.collection('pushTokens').orderBy('__name__').select('token', 'uid').limit(PAGE);
        if (last) q = q.startAfter(last);
        const docs = (await q.get()).docs;
        if (!docs.length) break;
        last = docs[docs.length - 1];
        total += docs.length;
        const x = await sendPush(
          docs.map((d) => ({ id: d.id, token: d.get('token'), uid: d.get('uid') })),
          { type: 'bc', text, ts: String(ts) }
        );
        r.ok += x.ok;
        r.fail += x.fail;
        r.err = r.err || x.err;
        if (docs.length < PAGE) break;
      }
      console.log('broadcast', id, { devices: total, ok: r.ok, fail: r.fail, err: r.err });
      return res.status(200).json({ ok: true, devices: total, sent: r.ok, failed: r.fail, err: r.err });
    }

    // ---------- رسالة محادثة ----------
    const chatId = String(b.chatId || '');
    if (!chatId) return res.status(400).json({ error: 'طلب غير صالح' });
    const chatRef = db.collection('chats').doc(chatId);
    // التطبيق يُخبرنا لحظة الإرسال (قبل أن تُؤكَّد الكتابة أحياناً): ننتظر حتى تظهر رسالته في Firestore
    const wantTs = Number(b.ts || 0);
    const tries = wantTs ? 8 : 1;
    let cd = null;
    for (let i = 0; i < tries; i++) {
      cd = await chatRef.get();
      if (!cd.exists) return res.status(404).json({ error: 'غير موجودة' });
      if (!(cd.get('participants') || []).includes(uid)) return res.status(403).json({ error: 'غير مسموح' });
      if (cd.get('lastSender') === uid && Number(cd.get('lastMessageAt') || 0) >= wantTs) break;
      if (i < tries - 1) await new Promise((r) => setTimeout(r, 800));
    }
    const parts = cd.get('participants') || [];
    if (cd.get('type') === 'group') return res.status(200).json({ ok: true, skipped: 'group' });
    if (cd.get('lastSender') !== uid) return res.status(200).json({ ok: true, skipped: 'notlast' });

    const la = Number(cd.get('lastMessageAt') || 0);
    if (!la || Date.now() - la > MAX_AGE_MS) return res.status(200).json({ ok: true, skipped: 'old' });

    // لا نكرّر الإشعار لنفس الرسالة (تطبيقان للمرسل، أو إعادة محاولة)
    const ps = db.collection('pushState').doc(chatId);
    const fresh = await db.runTransaction(async (t) => {
      const s = await t.get(ps);
      if (s.exists && (s.get('at') || 0) >= la) return false;
      t.set(ps, { at: la });
      return true;
    });
    if (!fresh) return res.status(200).json({ ok: true, skipped: 'dup' });

    let text = String(cd.get('lastMessage') || '').trim();
    if (!text) text = 'رسالة جديدة';
    if (text.length > 300) text = text.slice(0, 300) + '…';

    let devices = 0, ok = 0, failed = 0, blockedBy = 0, err = '';
    for (const r of parts.filter((p) => p !== uid)) {
      const blocked = await db.collection('users').doc(r).collection('blocks').doc(uid).get();
      if (blocked.exists) { blockedBy++; continue; }   // المستلم حاظر المرسل
      const toks = await tokensOf([r]);
      devices += toks.length;
      if (!toks.length) continue;
      const rs = await sendPush(toks, { type: 'msg', chatId, fromUid: uid, to: r, text, ts: String(la) });
      ok += rs.ok;
      failed += rs.fail;
      if (!err && rs.err) err = rs.err;
    }
    console.log('chat', chatId, { devices, ok, failed, blockedBy, err });
    return res.status(200).json({ ok: true, devices, sent: ok, failed, blocked: blockedBy, err });
  } catch (e) {
    console.error(e);
    return res.status(500).json({ error: 'حدث خطأ', detail: String((e && e.message) || e).slice(0, 160) });
  }
};
