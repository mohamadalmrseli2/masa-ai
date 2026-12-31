# سجل التقدم — Masa Ai

## المرحلة الحالية
**المرحلة 1 (محدثة v1.1.0): إصلاح جميع ملاحظات التجربة الحقيقية + دمج Local Dream (مع استيراد QNN ZIP) + دمج NPU Forge**

---

## ما تم
### المرحلة 1 (الأساس الكامل)
- محركا `llama.cpp` الرسمي (`CPU` / `OpenCL` / `Hexagon`) و`Dory PR #32766` (`CPU`) داخل الـAPK.
- قارئ ترويسة GGUF ثنائي، إعدادات لكل نموذج (شاملة حلقات Dory `1..4` ومستوى التفكير)، ملفات شخصية (`برمجة` / `شات` / `سريع`)، تحذير RAM، ضبط تلقائي لأسرع backend، وBenchmark مع مقارنة.
- شات كامل بـStreaming، Markdown وتلوين كود، إرفاق ملفات وصور، سجل SQLite WAL مع بحث وتصدير، **الاستكمال الحرفي**، Foreground Service، حفظ واستعادة `prompt cache`، وتلخيص السياق.
- السيرفر المحلي المتوافق مع OpenAI على `127.0.0.1` مع مفتاح محلي، ومراقبة RAM/الحرارة/البطارية/`tok/s`، حارس الحرارة والبطارية، سجل الأعطال، والنسخ الاحتياطي ZIP (شاملاً مفتاح توقيع APK).

### إصلاحات التجربة على OnePlus 12 (v1.1.0)
- **لوحة المفاتيح وزر الإرسال:** إخفاء شريط التنقل السفلي أثناء ظهور لوحة المفاتيح مع `consumeWindowInsets` و`imePadding()` في `ChatScreen` لإبقاء مربع الكتابة وزر الإرسال ظاهرين فوق الكيبورد دائماً.
- **Hexagon NPU (`HTP0 out of IOVA space`):** تمرير `--no-host` و`--no-mmap` مع `GGML_HEXAGON_HOSTBUF=0` و`GGML_HEXAGON_DMA64=1` و`GGML_HEXAGON_POWER_MODE=burst`، بالإضافة إلى محاولة تفريغ جزئي تلقائي قبل الرجوع للـCPU.
- **OpenCL Adreno GPU (`code=137` OOM):** تمرير `--no-mmap` و`--no-host` مع `GGML_OPENCL_ADRENO_USE_LARGE_BUFFER=1` + محاولة تفريغ جزئي قبل الرجوع للـCPU، وتعطيل الرجوع الصامت للـCPU أثناء Benchmark حتى لا تُسجّل نتائج CPU مكررة.
- **الرؤية (`mmproj`):** التفريق بين `capabilities.supportsVision` (النموذج يدعم الرؤية ويتطلب `mmproj`) وبين `hasLinkedMmproj` (ملف `mmproj` مربوط فعلياً)، بحيث لا تُرسل صور للمحرك قبل ربط `mmproj`.
- **تعطيل التفكير في جميع الرسائل:** تمرير `--reasoning off --no-reasoning-preserve --reasoning-budget 0` عند التشغيل + إرسال `chat_template_kwargs: {"enable_thinking": false, "thinking": false, "preserve_reasoning": false}` في كل طلب، مع إعادة تحميل تلقائية للمحرك عند تعديل الإعدادات التشغيلية للنموذج المحمّل.

### دمج Local Dream + استيراد حزم QNN `.zip` + دمج NPU Forge
- **Local Dream (`com.masaai.app.imagegen`):** تضمين محرك `libstable_diffusion_core.so` ومكتبات QNN (`assets/qnnlibs/*`) وMNN (`assets/cvtbase/*`) داخل الـAPK عبر GitHub Actions (مع `keepDebugSymbols` لحماية checksum مكتبات DSP).
- **استيراد نماذج الصور بصيغة QNN `.zip`:** فك ضغط آمن (مع إزالة المجلد الخارجي المكرر تلقائياً)، كشف تلقائي للنوع (`sd15npu` / `sdxl` / `sd15cpu` / `sdxlmnn`) ومقاسات `*.patch` و`V_PRED` و`config.json`، توليد صور بـStreaming مع معاينة حية وحفظ في المعرض (`Pictures/MasaAi/`).
- **NPU Forge (`com.masaai.app.npuforge`، MIT License):** دمج محرك التحويل الكامل (`Converter`, `ConvertService`, `CheckpointInfo`, `SdxlVae`, `SpeedLora`, `InpaintDiff`, `OldChip`) وأدوات QAIRT وقوالب الرسوم البيانية داخل الـAPK لتحويل `.safetensors` (SD 1.5 / SDXL + دمج LoRA) إلى حزم QNN `.zip` على الهاتف مباشرة، مع زر إضافة الناتج مباشرة إلى **Local Dream** وتفريغ المحركات الثقيلة تلقائياً لحفظ الذاكرة.

## ما بقي
- [x] التحقق من نجاح بناء APK `MasaAi-v1.1-debug-apk` على GitHub Actions (التشغيل [#52995803466](https://github.com/mohamadalmrseli2/masa-ai/actions/runs/52995803466)).
- [ ] تجربة الإصلاحات الأربعة + Local Dream (QNN `.zip`) + NPU Forge على OnePlus 12.
- [ ] المرحلة 2 (وكيل HTML) والمراحل 3 و4 و5.

## الأخطاء والملاحظات
- تم إضافة قواعد `keepDebugSymbols` لجميع مكتبات `libQnn*.so` و`libggml-htp-*.so` وثنائيات Local Dream وNPU Forge في `app/build.gradle.kts` حتى لا يغيّر AGP checksum مكتبات الـDSP.
- تم التحقق من نجاح البناء المحلي (`./gradlew assembleDebug`).
