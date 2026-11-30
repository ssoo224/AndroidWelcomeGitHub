const admin = require('firebase-admin');
const nodemailer = require('nodemailer');
const crypto = require('crypto');

if (!admin.apps.length) {
  admin.initializeApp({
    credential: admin.credential.cert(JSON.parse(process.env.FIREBASE_SERVICE_ACCOUNT)),
  });
}

const db = admin.firestore();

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

module.exports = { admin, db, mailer, crypto, normEmail, docId, hashCode, PURPOSES, emailHtml, readBody };
