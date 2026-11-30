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
const docId = (email) => crypto.createHash('sha256').update(email).digest('hex');
const hashCode = (email, code) =>
  crypto.createHash('sha256').update(email + ':' + code + ':' + (process.env.CODE_SECRET || '')).digest('hex');

module.exports = { admin, db, mailer, crypto, normEmail, docId, hashCode };
