# AppForge — خط البناء السحابي (المرحلة 6)

**الحالة:** المرحلة 5 معتمدة من المستخدم بتاريخ 2026-12-19.
**النتيجة المختصرة:** خط البناء السحابي مجهّز بالكامل في المستودع المحلي
(workflowان + سكريبتات مساعدة + commit أولي نظيف)، ومُتحقق منه محليًا قدر
الإمكان. **التشغيل الفعلي على GitHub لم يحدث بعد** لأن حساب المستخدم غير
مرتبط ولا يوجد مستودع بعيد؛ أول تشغيل حقيقي هو أول تحقق لبناء Gradle
وLint (المحجوبين في بيئة العمل المحلية كما وُثّق في المرحلتين 4 و5).

## 1. الـ Workflowان

### أ) `.github/workflows/build-appforge.yml` — بناء AppForge نفسه
- **المحفّزات:** push على `main`، أي Pull Request، وتشغيل يدوي.
- **الخطوات:** checkout ← JDK 17 (Temurin) ← Gradle 9.6.0
  (`gradle/actions/setup-gradle`) ← تثبيت Android SDK platform 37 و
  build-tools 37.0.0 ← توليد Gradle wrapper إن غاب `gradlew` ← فك
  keystore من secret (إن وُجد) ←
  `./gradlew test lint assembleRelease assembleDebug bundleRelease` ←
  ملخص Job بالحجم وSHA-256 لكل APK/AAB ← رفع Artifact
  (`appforge-<run>-<sha>`، احتفاظ 30 يومًا) + تقرير Lint (14 يومًا).
- **دون أسرار التوقيع** (مثل PR من fork) تُبنى نسخ release غير موقّعة
  وتُرفع كما هي مع تنبيه في السجل — لا فشل ولا ادعاء توقيع.

### ب) `.github/workflows/build-generated-app.yml` — من المواصفة إلى APK
- **المحفّز:** يدوي (`workflow_dispatch`) بثلاثة مدخلات: `spec_json`
  (مواصفة مضمّنة) أو `spec_path` (ملف في المستودع، الافتراضي مثال
  المفكرة) و`build_name`.
- **الخطوات:** Python 3.12 ← تثبيت `jsonschema==4.26.0` و`segno==1.6.6`
  (إصداران تحققنا من وجودهما فعليًا) ← اختبارات spec-engine (13) ←
  تجهيز المواصفة ← التحقق (Schema + قواعد دلالية) ← التوليد من القوالب
  ← JDK/Gradle/SDK كما أعلاه ← فك keystore ← بناء المشروع المولّد
  (`test lint assembleRelease bundleRelease`) ← توليد QR ← ملخص
  بالحجم وSHA-256 ← Artifact واحد فيه APK + AAB + صورة QR + المواصفة.
- **QR** يشير إلى صفحة تشغيل الـ workflow نفسها حيث يُنزَّل الـ artifact.
  بصراحة: تنزيل Artifacts من GitHub يتطلب تسجيل الدخول، فالرمز لا يعطي
  تنزيلًا مباشرًا مجهولًا؛ التنزيل المباشر يحتاج خادمًا وسيطًا أو Release
  (خارج نطاق هذه المرحلة، ويُحسم مع الخادم الوسيط).

### إصدارات Actions المثبتة (تحققنا منها في 2026-12-19)
`actions/checkout@v7` · `actions/setup-java@v6` ·
`gradle/actions/setup-gradle@v6` · `actions/setup-python@v7` ·
`actions/upload-artifact@v7` — أحدث أجيال رئيسية وقت الكتابة.

### الأمان في الـ workflowين
- `permissions: contents: read` فقط، و`timeout-minutes: 45`، و
  `concurrency` يمنع تزاحم البناءات (إلغاء القديم لبناء التطبيق، وانتظار
  لبناءات التطبيقات المولّدة).
- **لا حقن أوامر:** مدخلات `workflow_dispatch` لا تُقحم أبدًا داخل `run:`؛
  تصل إلى `.github/scripts/prepare_spec.py` عبر `env:` فقط، وهو ينظّف
  `build_name` إلى `[A-Za-z0-9._-]` ويحصر `spec_path` داخل المستودع
  ويرفض JSON غير الصالح. الأسرار تصل عبر `env:` أيضًا، ولا تُطبع.
- keystore يُفك إلى `$RUNNER_TEMP` بصلاحيات 600 ويختفي مع انتهاء التشغيل.

## 2. الأسرار المطلوبة (اختيارية للبناء، إلزامية للتوقيع)
في إعدادات المستودع على GitHub: **Settings ← Secrets and variables ←
Actions ← New repository secret**، أنشئ أربعة أسرار:

| السر | القيمة |
|---|---|
| `APPFORGE_KEYSTORE_BASE64` | ملف keystore مشفّرًا بـ base64 (أمر أدناه) |
| `APPFORGE_KEYSTORE_PASSWORD` | كلمة مرور مخزن المفاتيح |
| `APPFORGE_KEY_ALIAS` | اسم المفتاح (alias) |
| `APPFORGE_KEY_PASSWORD` | كلمة مرور المفتاح |

إنشاء keystore جديد (مرة واحدة، احفظه وكلمات مروره خارج git نهائيًا —
ضياعه يعني عدم القدرة على تحديث التطبيق الموقّع به):
```bash
keytool -genkeypair -v -keystore appforge-release.keystore \
  -alias appforge -keyalg RSA -keysize 2048 -validity 10000
# تحويله إلى base64 لنسخه في السر الأول:
base64 -w0 appforge-release.keystore   # لينكس
base64 -i appforge-release.keystore    # ماك
```
ملفات Gradle في التطبيق والمشروع المولّد تقرأ التوقيع من متغيرات
`APPFORGE_KEYSTORE_PATH/PASSWORD/ALIAS/KEY_PASSWORD` فقط؛ لا مسار ولا
كلمة مرور مكتوبة في أي ملف بالمستودع.

## 3. خطوات الرفع الأولى للمستخدم
المستودع المحلي جاهز بـ commit أولي نظيف على فرع `main`. بعد إنشاء
مستودع فارغ على GitHub (دون README) وربط الحساب:
```bash
cd appforge
git remote add origin https://github.com/<اسم-المستخدم>/<المستودع>.git
git push -u origin main
```
ثم: (1) أضف الأسرار الأربعة أعلاه إن أردت توقيعًا، (2) راقب أول تشغيل
لـ **Build AppForge** من تبويب Actions — هو أول تحقق فعلي لـ
`./gradlew test lint assembleRelease`، (3) جرّب **Build generated app**
يدويًا بالمثال الافتراضي ثم بمواصفتك، ونزّل الـ artifact وامسح QR.

## 4. ما تُحقق منه محليًا فعليًا (هذه البيئة)
- **YAML والبنية:** كلا الملفين يُحلَّلان بنجاح؛ فحص برمجي أكّد
  `permissions` والمهلة والـ concurrency وغياب أي إقحام
  `${{ inputs/secrets }}` داخل أوامر `run:`.
- **محاكاة خطوات spec-engine بنفس أوامر الـ workflow:** الاختبارات
  `Ran 13 tests ... OK`؛ تجهيز المواصفة من المسار الافتراضي ومن JSON
  مضمّن؛ التحقق «مواصفة صالحة»؛ التوليد أنتج مشروعًا من 14 ملفًا؛
  توليد QR فعلي (segno)؛ وملخص الحجم/SHA-256 على APK المرحلة 5 أعاد
  البصمة المعروفة نفسها `2ec52807…`.
- **حالات سلبية للحماية:** مسار `../../etc/passwd` رُفض، واسم بناء
  خبيث (`a; rm -rf / $(id)`) نُظّف إلى `a-rm--rf-id`، وJSON مشوّه رُفض،
  ومواصفة بصلاحية `READ_SMS` رفضها المحقق.
- **فحص أسرار:** grep على كل الملفات المرشحة للرفع — لا تعيينات كلمات
  مرور حرفية، لا مفاتيح خاصة، لا رموز سحابية.
- **نظافة المستودع:** `.gitignore` يستثني `tools/` (2.3GB) و`**/build/`
  و`ci/` و`*.keystore/*.jks/*.p12` و`*.apk/*.aab` و`signing.env`؛
  قائمة الإضافة الفعلية 69 ملفًا (مع هذه الوثيقة) بحجم إجمالي 0.29MB، بلا أي مسار محظور
  (تحققنا بـ `git check-ignore` أيضًا).

## 5. ما لم يتحقق بعد (بصراحة)
- **أي تشغيل على GitHub** — بانتظار ربط حساب المستخدم وإنشاء المستودع
  والرفع. حتى ذلك الحين بناء Gradle وLint وتوليد `gradlew` في CI
  **متوقعة لا مثبتة**؛ أول تشغيل قد يكشف مشاكل توافق (AGP/KSP/Hilt)
  لا تظهر إلا هناك، وتُصلح عندها.
- توقيع release بأسرار حقيقية، وتنزيل Artifact ومسح QR من هاتف.
- الخادم الوسيط غير موجود بعد، فتشغيل `build-generated-app` ما زال
  يدويًا من GitHub لا من داخل التطبيق.

## 6. معايير قبول المرحلة 6
- [x] workflow بناء AppForge: push/PR/يدوي، JDK 17، wrapper 9.6.0،
  test+lint+APK/AAB، توقيع من secrets عند توفرها، Artifact وملخص SHA-256.
- [x] workflow بناء التطبيق المولّد: مدخلات محمية من الحقن، اختبارات
  المحرك، تحقق وتوليد وبناء وتوقيع، Artifact + QR + ملخص.
- [x] تحقق محلي: YAML/بنية، محاكاة خطوات، حالات سلبية، فحص أسرار،
  `.gitignore` سليم.
- [x] مستودع محلي بـ commit أولي نظيف (69 ملفًا، 0.29MB).
- [ ] تشغيل فعلي على GitHub وإنتاج APK قابل للتثبيت من CI — بانتظار
  ربط حساب المستخدم.
- [ ] اعتماد المستخدم قبل المرحلة 7.
