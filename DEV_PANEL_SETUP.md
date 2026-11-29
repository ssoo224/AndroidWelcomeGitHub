# لوحة المطور: الإحصائيات والإذاعة

## قواعد Firestore المطلوبة
أضف داخل `match /databases/{database}/documents`، واستبدل UID1 وUID2 بمعرّفَي حسابيك الحقيقيين
(تجدهما في لوحة المطور نفسها: صف «UID»). الاعتماد على UID أضمن من اسم المستخدم.

```
function isDev() {
  return request.auth != null && request.auth.uid in ['UID1', 'UID2'];
}
match /broadcasts/{id} {
  allow read: if request.auth != null;
  allow create, delete: if isDev();
  allow update: if false;
}
```

الإحصائيات تقرأ `users` (عدّ فقط)؛ إن كانت قواعدك تمنع القائمة على `users` يظهر «تعذّر الجلب».

## كيف تعمل
- **عدد المستخدمين**: aggregate count على `users`.
- **النشطون الآن**: `online == true` ونبضة `lastSeen` أحدث من 45 ثانية.
- **آخر أسبوع**: `lastSeen` أحدث من 7 أيام. من لم يفتح التطبيق منذ إضافة ميزة الحضور لا يُحتسب.
- **الإذاعة**: وثيقة في `broadcasts`. خدمة الإشعارات (`MessageListenerService`) تستمع لآخر وثيقة وتُظهر إشعاراً لمن لديه الخدمة تعمل.
  أول تشغيل لا يُشعَر بإذاعات قديمة. من أُغلقت خدمته تماماً يستلم آخر إذاعة فقط عند عودتها.
