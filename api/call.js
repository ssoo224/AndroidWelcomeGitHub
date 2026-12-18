const { admin, db, cached, readBody, tokensOf, sendPush, crypto, getIp, ipBan, isDevToken } = require('./_lib');
const { RtcTokenBuilder, RtcRole } = require('agora-token');

const RING_MS = 45 * 1000;
const GRACE_MS = 15 * 1000;
const TOKEN_TTL_S = 2 * 60 * 60;

const fail = (res, code, error, extra) => res.status(code).json(Object.assign({ error }, extra || {}));

// بيانات الدخول لقناة Agora (المتصل uid=1، المستقبِل uid=2)
function creds(channel, uid) {
  const appId = process.env.AGORA_APP_ID;
  const cert = process.env.AGORA_APP_CERTIFICATE;
  if (!appId || !cert) throw new Error('AGORA env missing');
  const token = RtcTokenBuilder.buildTokenWithUid(appId, cert, channel, uid, RtcRole.PUBLISHER, TOKEN_TTL_S, TOKEN_TTL_S);
  return { appId, channel, token, uid };
}
async function nameOf(uid) {
  return cached('nm:' + uid, 600000, async () => {
    const d = await db.collection('users').doc(uid).get();
    return String(d.get('name') || d.get('username') || '').trim().slice(0, 60);
  });
}

async function nameOf(uid) {
  const d = await db.collection('users').doc(uid).get();
  return String(d.get('name') || d.get('username') || '').trim().slice(0, 60);
}

async function pushTo(uid, data) {
  const toks = await tokensOf([uid]);
  if (toks.length) await sendPush(toks, data);
  return toks.length;
}

// سجل المكالمة كرسالة داخل المحادثة (نوع call) ليراها الطرفان: مرفوضة / فائتة / تم الرد عليها.
// لا نلمس مستند المحادثة (آخر رسالة) كي لا يتولّد إشعار رسالة مكرر.
async function logCall(c, callId, status, durationSec) {
  try {
    const chatId = [c.from, c.to].sort().join('_');
    const labels = { answered: 'مكالمة صوتية', declined: 'مكالمة مرفوضة', cancelled: 'مكالمة ملغاة', missed: 'مكالمة فائتة' };
    await db.collection('chats').doc(chatId).collection('messages').doc('call_' + callId).set({
      type: 'call',
      callStatus: status,
      duration: durationSec || 0,
      callId,
      sender: c.from,
      text: '📞 ' + (labels[status] || 'مكالمة'),
      timestamp: Date.now(),
      read: status === 'answered' || status === 'declined',   // الفائتة تبقى غير مقروءة حتى يفتح المحادثة
    });
  } catch (e) {
    console.error('logCall', e);
  }
}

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
    const uid = decoded.uid;
    const action = String(b.action || '');
    const now = Date.now();

    // ---------- بدء مكالمة ----------
    if (action === 'start') {
      if (!isDevToken(decoded)) {
        const ib = await ipBan(getIp(req));
        if (ib) return fail(res, 403, 'أنت محظور من استخدام التطبيق');
      }
      const to = String(b.to || '');
      if (!to || to === uid) return fail(res, 400, 'طلب غير صالح');

      const cool = db.collection('pushState').doc('callcool_' + uid);
      const cs = await cool.get();
      if (cs.exists && now - (cs.get('at') || 0) < 3000) return fail(res, 429, 'انتظر قليلاً قبل الاتصال مرة ثانية');
      await cool.set({ at: now });

      const tu = await db.collection('users').doc(to).get();
      if (!tu.exists) return fail(res, 404, 'المستخدم غير موجود');

      // مشغول: عنده رنّة جارية الآن
      const ringing = await db.collection('calls')
  .where('to', '==', to)
  .where('status', '==', 'ringing')
  .where('createdAt', '>', now - (RING_MS + GRACE_MS))
  .limit(1)
  .get();

      const busy = ringing.docs.some((d) => now - (d.get('createdAt') || 0) < RING_MS + GRACE_MS);
      if (busy) return res.status(200).json({ ok: true, busy: true });

      const blocked = (await db.collection('users').doc(to).collection('blocks').doc(uid).get()).exists;
      const toks = blocked ? [] : await tokensOf([to]);
      if (!blocked && !toks.length) return res.status(200).json({ ok: true, unavailable: true });

      const callId = crypto.randomBytes(8).toString('hex');
      await db.collection('calls').doc(callId).set({
        from: uid, to, status: blocked ? 'blocked' : 'ringing', createdAt: now,
      });
      if (!blocked) {
        const name = await nameOf(uid);
        const rs = await sendPush(toks, { type: 'call', callId, fromUid: uid, to, name, ts: String(now) });
        if (rs.ok === 0) {   // لم يصل الإشعار لأي جهاز: لا نخلي المتصل ينتظر رنّة لن تصل
          await db.collection('calls').doc(callId).update({ status: 'failed' });
          return res.status(200).json({ ok: true, unavailable: true, err: rs.err });
        }
      }
      // إن كان حاظراً: يرنّ عند المتصل بلا إشعار ثم يُغلق بـ«لم يُجب» (لا نكشف الحظر)
      return res.status(200).json(Object.assign({ ok: true, callId }, creds(callId, 1)));
    }

    // ---------- باقي الإجراءات تحتاج callId ----------
    const callId = String(b.callId || '');
    if (!/^[0-9a-f]{16}$/.test(callId)) return fail(res, 400, 'طلب غير صالح');
    const ref = db.collection('calls').doc(callId);
    const snap = await ref.get();
    if (!snap.exists) return fail(res, 404, 'المكالمة غير موجودة');
    const c = snap.data();
    if (c.from !== uid && c.to !== uid) return fail(res, 403, 'غير مسموح');
    const other = c.from === uid ? c.to : c.from;

    if (action === 'accept') {
      if (c.to !== uid) return fail(res, 403, 'غير مسموح');
      if (c.status !== 'ringing' || now - (c.createdAt || 0) > RING_MS + GRACE_MS) return fail(res, 410, 'انتهت المكالمة');
      await ref.update({ status: 'active', answeredAt: now });
      return res.status(200).json(Object.assign({ ok: true }, creds(callId, 2)));
    }

    if (action === 'decline') {
      if (c.to !== uid) return fail(res, 403, 'غير مسموح');
      if (c.status === 'ringing') {
        await ref.update({ status: 'declined', endedAt: now });
        await pushTo(c.from, { type: 'call_end', callId, to: c.from, reason: 'declined', ts: String(now) });
        await logCall(c, callId, 'declined', 0);
      }
      return res.status(200).json({ ok: true });
    }

    if (action === 'cancel') {
      if (c.from !== uid) return fail(res, 403, 'غير مسموح');
      if (c.status === 'ringing') {
        const missed = String(b.reason || '') === 'timeout';
        await ref.update({ status: missed ? 'missed' : 'cancelled', endedAt: now });
        await logCall(c, callId, missed ? 'missed' : 'cancelled', 0);
        const name = await nameOf(uid);
        await pushTo(c.to, { type: 'call_end', callId, to: c.to, fromUid: uid, name, reason: missed ? 'missed' : 'cancelled', ts: String(now) });
      }
      return res.status(200).json({ ok: true });
    }

    if (action === 'end') {
      if (c.status === 'active' || c.status === 'ringing') {
        await ref.update({ status: 'ended', endedAt: now });
        const dur = c.status === 'active' && c.answeredAt ? Math.round((now - c.answeredAt) / 1000) : 0;
        await logCall(c, callId, c.status === 'active' ? 'answered' : 'cancelled', dur);
        await pushTo(other, { type: 'call_end', callId, to: other, reason: 'ended', ts: String(now) });
      }
      return res.status(200).json({ ok: true });
    }

    return fail(res, 400, 'طلب غير صالح');
  } catch (e) {
    console.error(e);
    return fail(res, 500, 'حدث خطأ', { detail: String((e && e.message) || e).slice(0, 160) });
  }
};
