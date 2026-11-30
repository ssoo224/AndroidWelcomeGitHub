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

## يوزر ثلاثي + التوثيق + استثناءات المستخدمين
- حسابا المطوّر (حسب الإيميل في `DevAccess`) يضعان يوزراً من **3 أحرف** (إنجليزي/أرقام/_)، وغيرهما 5 فأكثر.
- **لوحة المطوّر ← «استثناءات المستخدمين»**: اكتب يوزر المستخدم (أو الصق UID لمن ليس له يوزر) واضغط «بحث»، ثم فعّل أيّاً من:
  - **السماح بيوزر ثلاثي** → الحقل `allowShortUsername` في وثيقة المستخدم.
  - **علامة التوثيق** → الحقل `isVerified` (منفصل تماماً عن الأول).
  تحت البحث قائمة «المستثنون حالياً» تُظهر كل من لديه أحدهما مع إمكانية الإلغاء. سحب الاستثناء لا يغيّر يوزر المستخدم الحالي.
- تظهر **شارة التوثيق الذهبية** بجانب الاسم في: الملف الشخصي، الدردشة، البحث، والمجموعات. المستخدم الموثَّق تظهر له الشارة عند فتح التطبيق/تحديث ملفه.
- التحقق في التطبيق فقط؛ لفرضه من الخادم وحماية الحقلين من التعديل الذاتي، ضع في قواعد Firestore داخل `match /users/{uid}` (ادمجها مع قواعدك الحالية):

```
function isDevEmail() {
  return request.auth.token.email in ['hamodeygame45@gmail.com', 'anldheb429@gmail.com'];
}
// المستخدم يعدّل ملفه: لا يلمس حقلَي الاستثناء، واليوزر 5+ إلا للمطوّر أو من مُنح الاستثناء
allow update: if request.auth.uid == uid
  && !request.resource.data.diff(resource.data).affectedKeys().hasAny(['isVerified', 'allowShortUsername'])
  && (!('username' in request.resource.data)
      || request.resource.data.username.size() >= 5
      || isDevEmail()
      || resource.data.get('allowShortUsername', false) == true);
// المطوّر يمنح/يسحب الاستثناءات من أي مستخدم (هذين الحقلين فقط)
allow update: if request.auth != null && isDevEmail()
  && request.resource.data.diff(resource.data).affectedKeys().hasOnly(['isVerified', 'allowShortUsername']);
```
