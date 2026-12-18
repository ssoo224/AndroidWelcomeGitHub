const admin = require('firebase-admin');
const nodemailer = require('nodemailer');
const crypto = require('crypto');

if (!admin.apps.length) {
  admin.initializeApp({
    credential: admin.credential.cert(JSON.parse(process.env.FIREBASE_SERVICE_ACCOUNT)),
  });
}

const db = admin.firestore();

const _c = new Map();
async function cached(key, ttlMs, fn) {
  const h = _c.get(key);
  if (h && h.exp > Date.now()) return h.v;
  const v = await fn();
  if (_c.size > 500) _c.clear();
  _c.set(key, { v, exp: Date.now() + ttlMs });
  return v;
}

const mailer = nodemailer.createTransport({
  service: 'gmail',
  auth: { user: process.env.GMAIL_USER, pass: process.env.GMAIL_APP_PASSWORD },
});

const normEmail = (e) => String(e || '').trim().toLowerCase();
const docId = (purpose, email) => crypto.createHash('sha256').update(purpose + '|' + email).digest('hex');
const hashCode = (purpose, email, code) =>
  crypto.createHash('sha256').update(purpose + ':' + email + ':' + code + ':' + (process.env.CODE_SECRET || '')).digest('hex');

// نص كل رسالة حسب الغرض
const PURPOSES = {
  signup: {
    icon: '🔐',
    title: 'رمز إنشاء الحساب في Babylon Chat',
    action: 'تكمل إنشاء حسابك',
    warn: 'إذا لم تكن أنت من أراد إنشاء حساب فتجاهل هذه الرسالة.',
  },
  login: {
    icon: '🔐',
    title: 'رمز الدخول إلى Babylon Chat',
    action: 'تكمل تسجيل الدخول',
    warn: 'إذا لم تكن أنت من أردت تسجيل الدخول فقم بتغيير الباسوورد فورًا.',
  },
  reset: {
    icon: '🔑',
    title: 'رمز إعادة تعيين كلمة المرور',
    action: 'تعيّن كلمة مرور جديدة',
    warn: 'إذا لم تكن أنت من طلب ذلك فتجاهل هذه الرسالة وتأكد من أمان حسابك.',
  },
  delete: {
    icon: '⚠️',
    title: 'رمز حذف حسابك من Babylon Chat',
    action: 'تؤكد حذف حسابك نهائياً. بعد الحذف لا يمكن استرجاع الحساب أو بياناتك',
    warn: 'إذا لم تكن أنت من طلب حذف الحساب فلا تعطِ الرمز لأحد وقم بتغيير الباسوورد فورًا.',
  },
};

function emailHtml(purpose, code) {
  const P = PURPOSES[purpose];
  return `<div dir="rtl" style="background:#f4f5f9;padding:24px 12px;font-family:Arial,'Segoe UI',Tahoma,sans-serif">
  <div style="max-width:520px;margin:0 auto;background:#ffffff;border:1px solid #e5e5ea;border-radius:24px;padding:30px 26px;text-align:right">
    <h2 style="margin:0 0 22px;font-size:26px;line-height:1.4;color:#B8860B">${P.icon} ${P.title}</h2>
    <p style="margin:0 0 14px;font-size:18px;font-weight:bold;color:#111">هلا بيك! 👋</p>
    <p style="margin:0 0 18px;font-size:16px;line-height:1.9;color:#222">هذا رمز التحقق حتى ${P.action}. صالح لمدة 10 دقائق:</p>
    <div style="background:#FAF5E6;border-radius:16px;padding:20px 8px;text-align:center;direction:ltr">
      <span style="font-size:44px;font-weight:500;letter-spacing:14px;color:#111;font-family:Arial,sans-serif">${code}</span>
    </div>
    <p style="margin:22px 0 0;font-size:15px;line-height:1.9;color:#B3261E">لا تعطي هذا الرمز لأي أحد، حتى لو ادّعى إنه من فريق Babylon Chat. ${P.warn}</p>
    <hr style="border:none;border-top:1px solid #e6e6e6;margin:22px 0 16px">
    <p style="margin:0 0 6px;font-size:16px;color:#222">تحياتنا،</p>
    <p style="margin:0;font-size:17px;color:#B8860B">💛 فريق Babylon Chat</p>
  </div>
</div>`;
}

// قراءة جسم الطلب مهما كان شكله (object / نص / Buffer / stream)
async function readBody(req) {
  let b = req.body;
  if (Buffer.isBuffer(b)) b = b.toString('utf8');
  if (typeof b === 'string') {
    try { return JSON.parse(b) || {}; } catch (e) { return {}; }
  }
  if (b && typeof b === 'object') return b;
  try {
    const chunks = [];
    for await (const ch of req) chunks.push(ch);
    return JSON.parse(Buffer.concat(chunks).toString('utf8') || '{}') || {};
  } catch (e) {
    return {};
  }
}

// المطورون (نفس DevAccess.java في التطبيق): وحدهم يرسلون الإذاعات
const DEV_EMAILS = (process.env.DEV_EMAILS || 'hamodeygame45@gmail.com,anldheb429@gmail.com')
  .split(',').map((e) => e.trim().toLowerCase()).filter(Boolean);

// توكنات إشعارات (FCM) لمجموعة مستخدمين: pushTokens/{hash} = { uid, token }
async function tokensOf(uids) {
  if (uids.length === 1) return cached('tok:' + uids[0], 120000, () => tokensOfRaw(uids));
  return tokensOfRaw(uids);
}
async function tokensOfRaw(uids) {
  const out = [];
  for (let i = 0; i < uids.length; i += 30) {
    const snap = await db.collection('pushTokens').where('uid', 'in', uids.slice(i, i + 30)).get();
    snap.forEach((d) => out.push({ id: d.id, token: d.get('token'), uid: d.get('uid') }));
  }
  return out;
}

// إرسال رسالة بيانات (data-only) بأولوية عالية، وتنظيف التوكنات الميتة. يعيد { ok, fail, err }
async function sendPush(tokenDocs, data) {
  const stale = [];
  let ok = 0, fail = 0, err = '';
  for (let i = 0; i < tokenDocs.length; i += 500) {
    const part = tokenDocs.slice(i, i + 500);
    const r = await admin.messaging().sendEachForMulticast({
      tokens: part.map((t) => t.token),
      data,
      android: { priority: 'high', ttl: 60 * 60 * 1000 },
    });
    ok += r.successCount;
    fail += r.failureCount;
    r.responses.forEach((x, k) => {
      if (x.success) return;
      const c = x.error && x.error.code;
      if (!err) err = String(c || '') + ' ' + String((x.error && x.error.message) || '').slice(0, 120);
      if (c === 'messaging/registration-token-not-registered' || c === 'messaging/invalid-registration-token') {
        stale.push(part[k].id);
      }
    });
  }
  if (stale.length) {
    const wb = db.batch();
    stale.forEach((id) => wb.delete(db.collection('pushTokens').doc(id)));
    await wb.commit();
  }
  return { ok, fail, err: err.trim() };
}

// ---------------------------------------------------------------- الحظر (IP / إيميل)
// IP الحقيقي للمستخدم: Vercel يكتب x-forwarded-for بنفسه (لا يُلحق به ما يرسله العميل)
const getIp = (req) => {
  const h = req.headers || {};
  const raw = h['x-vercel-forwarded-for'] || h['x-forwarded-for'] || h['x-real-ip'] || (req.socket && req.socket.remoteAddress) || '';
  return String(raw).split(',')[0].trim().replace(/^::ffff:/, '');
};
const ipKey = (ip) => String(ip || '').replace(/[^0-9a-fA-F:.]/g, '_').slice(0, 64);
const emailKey = (e) => crypto.createHash('sha256').update(normEmail(e)).digest('hex');
const untilText = (until) => (until ? 'حتى ' + new Date(until).toISOString().slice(0, 10) : 'بشكل دائم');

// يعيد { until, reason } إن كان محظوراً الآن، وإلا null (الحظر المنتهي يُهمل)
const ipBan = (ip) => (ip ? cached('ip:' + ipKey(ip), 60000, () => ipBanRaw(ip)) : null);
async function ipBanRaw(ip) {
  if (!ip) return null;
  const d = await db.collection('bannedIps').doc(ipKey(ip)).get();
  if (!d.exists) return null;
  const until = d.get('until') || 0;
  if (until && until < Date.now()) return null;
  return { until, reason: d.get('reason') || '' };
}
const emailBan = (email) => (email ? cached('em:' + emailKey(email), 60000, () => emailBanRaw(email)) : null);
async function emailBanRaw(email) {
  if (!email) return null;
  const d = await db.collection('bannedEmails').doc(emailKey(email)).get();
  if (!d.exists) return null;
  const until = d.get('until') || 0;
  if (until && until < Date.now()) return null;
  return { until, reason: d.get('reason') || '' };
}

// هل صاحب التوكن مطوّر؟ إن وُضع DEV_UIDS في Vercel فالتحقق بالـUID حصراً (الأقوى)،
// وإلا يُشترط أن يكون إيميله ضمن القائمة وموثّقاً (يمنع من يسجّل إيميل مطوّر بدون ملكيته).
function isDevToken(decoded) {
  if (!decoded) return false;
  const uids = String(process.env.DEV_UIDS || '').split(',').map((x) => x.trim()).filter(Boolean);
  if (uids.length) return uids.includes(decoded.uid);
  return DEV_EMAILS.includes(normEmail(decoded.email)) && decoded.email_verified === true;
}

// حذف حساب بالكامل: الجلسات، بيانات Firestore (فيتحرر اسم المستخدم)، توكنات الإشعارات، ثم حساب الدخول (فيتحرر الإيميل)
async function wipeAccount(uid) {
  try { await admin.auth().revokeRefreshTokens(uid); } catch (e) { /* قد لا يوجد */ }
  try { await db.recursiveDelete(db.collection('users').doc(uid)); } catch (e) { console.error('wipe users', e); }
  try {
    const t = await db.collection('pushTokens').where('uid', '==', uid).get();
    if (!t.empty) { const wb = db.batch(); t.forEach((d) => wb.delete(d.ref)); await wb.commit(); }
  } catch (e) { console.error('wipe tokens', e); }
  try { await db.collection('userDevices').doc(uid).delete(); } catch (e) { /* لا شيء */ }
  try { await admin.auth().deleteUser(uid); } catch (e) { if (e.code !== 'auth/user-not-found') throw e; }
}

module.exports = { admin, db, cached, mailer, crypto, normEmail, docId, hashCode, PURPOSES, emailHtml, readBody, DEV_EMAILS, tokensOf, sendPush,
  getIp, ipKey, emailKey, untilText, ipBan, emailBan, isDevToken, wipeAccount };
