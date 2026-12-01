const { admin, db, crypto, readBody } = require('./_lib');

const tid = (t) => crypto.createHash('sha256').update(t).digest('hex');

// تسجيل/إزالة توكن إشعارات الجهاز (FCM)
module.exports = async (req, res) => {
  if (req.method !== 'POST') return res.status(405).json({ error: 'غير مسموح' });
  try {
    const b = await readBody(req);
    const token = String(b.token || '');
    if (token.length < 20 || token.length > 600) return res.status(400).json({ error: 'توكن غير صالح' });
    const ref = db.collection('pushTokens').doc(tid(token));

    if (b.action === 'remove') {
      // التوكن سرّ لا يعرفه إلا الجهاز نفسه، فيكفي لإزالته عند تسجيل الخروج
      await ref.delete();
      return res.status(200).json({ ok: true });
    }

    let decoded;
    try {
      decoded = await admin.auth().verifyIdToken(String(b.idToken || ''));
    } catch (e) {
      return res.status(401).json({ error: 'انتهت الجلسة' });
    }
    // يُستبدل أي ربط سابق لنفس الجهاز بحساب آخر
    await ref.set({ uid: decoded.uid, token, createdAt: Date.now() });
    return res.status(200).json({ ok: true });
  } catch (e) {
    console.error(e);
    return res.status(500).json({ error: 'حدث خطأ' });
  }
};
