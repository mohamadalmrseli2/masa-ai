# سجل التقدم — Masa Ai

## المرحلة الحالية
**المرحلة 1 — الخطوة (1): Workflow يبني المحركين وAPK فارغاً للتحقق**

---

## ما تم
- إنشاء مستودع GitHub (`mohamadalmrseli2/masa-ai`) ونسخ المواصفات إلى `SPEC.md`.
- تهيئة مشروع Android بـKotlin + Jetpack Compose (`com.masaai.app`, `minSdk 28`, `targetSdk 35`, `arm64-v8a`) بواجهة عربية RTL وثيم داكن متناسق مع شعار **Masa Ai**.
- تجهيز أيقونة التطبيق (`ic_launcher`, `ic_launcher_round`, `ic_launcher_foreground`) وشعار التطبيق الداخلي من الصورة المرفقة.
- تفعيل `useLegacyPackaging = true` و`extractNativeLibs="true"` وتصاريح `<uses-native-library>` لـ`libOpenCL.so` و`libcdsprpc.so` (لدعم Adreno OpenCL وHexagon NPU على OnePlus 12 / Snapdragon 8 Gen 3).
- التحقق من حالة `llama.cpp` PR #32766 (Dory 2.0): لا يزال مفتوحاً (`merged = false`)، لذلك يُبنى كمحرك منفصل `libmasa_llama_dory.so` مع فحص تلقائي لإلغاء الفرع إذا اندمج لاحقاً.
- كتابة GitHub Actions workflow (`.github/workflows/build-apk.yml`) يبني بالتوازي وبالتخزين المؤقت (`actions/cache`):
  - `llama.cpp` الرسمي (`libmasa_llama_official.so` + خلفيات `libggml-cpu.so` و`libggml-opencl.so` و`libggml-hexagon.so` و`libggml-htp-v*.so`).
  - فرع Dory PR #32766 (`libmasa_llama_dory.so` ثابت للـCPU دون تعارض مكتبات).
  - تجميع Debug APK (`MasaAi-step1-debug.apk`) مع التحقق من وجود الثنائيات داخله ورفعه كـArtifact.
- شاشة تحقق أولية تعرض معلومات الجهاز والذاكرة وقائمة المحركات المضمّنة، وتوفر زر فحص مباشر يشغّل `--version` و`--list-devices` داخل عمليات منفصلة.

## ما بقي في المرحلة 1
- [ ] التحقق من نجاح بناء APK عبر GitHub Actions وتجربته على OnePlus 12 (الخطوة 1).
- [ ] الخطوة (2): تشغيل المحرك كخادم `llama-server` منفصل + استيراد نماذج GGUF وmmproj وقراءة قالب المحادثة والقدرات.
- [ ] الخطوة (3): واجهة الشات الكاملة (Streaming، إيقاف، إعادة توليد، تعديل، Markdown وتلوين كود، سجل محادثات، بحث، تصدير، إرفاق ملفات وصور).
- [ ] الخطوة (4): الاستكمال اللحظي للرد المقطوع + Foreground Service + prompt cache + تلخيص السياق.
- [ ] الخطوة (5): السيرفر المحلي المتوافق مع OpenAI على `127.0.0.1` + توليد ونسخ وتجديد المفتاح المحلي.
- [ ] الخطوة (6): الإعدادات لكل نموذج (تشمل Dory loops والتفكير)، الملفات الشخصية، تحذير الذاكرة، benchmark ومقارنة، مراقبة RAM والحرارة وtok/s، حارس الحرارة والبطارية، سجل الأعطال، والنسخ الاحتياطي.

## الأخطاء والملاحظات
- لا توجد أخطاء مسجلة بعد (بانتظار نتيجة أول تشغيل لـGitHub Actions).
