# AppForge

تطبيق Android يحوّل وصفك (عربي/إنجليزي) إلى مواصفة JSON منظمة، يعاينها ويتيح
تعديلها، ثم يبنيها في السحابة ويسلّمك APK موقّعًا قابلًا للتثبيت مع رمز QR.

## كيف يعمل
1. **صِف أو اختر قالبًا** (مفكرة/متجر/حجوزات/تعليمي — القوالب تعمل دون إنترنت).
2. **عاين وعدّل**: معاينة حقيقية لشاشات المواصفة، محرر للنصوص والألوان والترتيب،
   وكل حفظ إصدار جديد غير مدمّر يمكن الرجوع إليه.
3. **ابنِ**: يُرسل الطلب إلى الخادم الوسيط الذي يولّد الكود من قوالب مُتحقَّق
   منها ويبنيه في CI ويوقّعه، ثم تتابع الحالة وتنزّل APK أو تمسح QR.

التطبيق لا يبني على الهاتف ولا يحمل أي مفتاح API؛ مفاتيح الذكاء الاصطناعي
والتوقيع على الخادم/CI فقط.

## المتطلبات
- Android 8.0 (API 26) فأحدث للتشغيل.
- للبناء: JDK 17 وAndroid SDK (platform 37) — أو Android Studio حديث.

## البناء على جهاز عادي
```bash
# توقيع الإصدار من متغيرات البيئة فقط (لا أسرار في الكود):
export APPFORGE_KEYSTORE_PATH=/path/to/release.keystore
export APPFORGE_KEYSTORE_PASSWORD=...
export APPFORGE_KEY_ALIAS=...
export APPFORGE_KEY_PASSWORD=...

./gradlew assembleRelease   # APK موقّع في app/build/outputs/apk/release/
./gradlew test              # اختبارات الوحدة (35 اختبارًا)
./gradlew assembleDebugAndroidTest  # تجميع اختبارات واجهة Compose (3)
python3 -m unittest discover -s spec-engine/tests  # محرك المواصفة (27)
./gradlew lint              # فحص Lint
```
دون متغيرات التوقيع يبني `assembleDebug` عاديًا، و`assembleRelease` ينتج APK
غير موقّع.

> ملاحظة: `gradle-wrapper.jar` و`gradlew` يُولَّدان بأمر
> `gradle wrapper --gradle-version 9.6.0` على أي جهاز فيه Gradle، أو تلقائيًا
> في CI (المرحلة 6). موجود `gradle/wrapper/gradle-wrapper.properties` بإصدار 9.6.0.

## الخادم الوسيط
ميزتا «الوصف بالمحادثة» و«البناء السحابي» تحتاجان خادمًا وسيطًا يطبّق العقد في
`docs/02-architecture.md` §5 (`POST /v1/spec/generate`، `/v1/spec/refine`،
`/v1/builds`، `GET /v1/builds/{id}`). اضبط عنوانه في **الإعدادات ← الخادم
الوسيط**. دونه تعمل القوالب والمعاينة والمحرر والإصدارات محليًا بالكامل، وتظهر
حالة خطأ عربية صريحة عند طلب التوليد أو البناء — لا نجاح وهمي.

## البنية
- `app/` — تطبيق Android (Kotlin + Compose + Material 3 + Hilt + Room + Retrofit).
  حزم `feature/*` و`core/*` في المرحلة 2 ممثلة كحزم داخل وحدة واحدة في هذه
  المرحلة (تبسيط موثق في `docs/05-code.md`).
- `spec-engine/` — مخطط AppSpec ومحرك CI (Python) + وحدة Kotlin/JVM للتحقق
  داخل التطبيق بنفس القواعد.
- `docs/` — وثائق المراحل 1–7 والقرارات والقيود.
- `generated/` — مخرجات توليد/بناء تجريبية (ليست مصدرًا).

## حدود صريحة (v1)
- نطاق التطبيقات المولّدة: شاشات قائمة/نموذج وبيانات محلية؛ لا ألعاب ولا دفع.
- لا نشر مباشر على Google Play؛ التوقيع بمفتاح مُدار في CI للتثبيت التجريبي.
- نصوص الواجهة عربية؛ تبديل اللغة يغيّر الاتجاه (RTL/LTR) في هذه النسخة.
