# سجل التقدم — Masa Ai

## المرحلة الحالية
**المرحلة 1+ (v1.3.0): Vulkan GPU + محرك نماذج MoE + معاينة الكود الحية في الشات + دمج OpenCode الأصلي + مزامنة Local Dream QAIRT 2.51.0 مع NPU Forge + 12 ثيماً متنوعاً**

---

## ما تم
### المرحلة 1 (الأساس الكامل + إصلاحات v1.1 وv1.2)
- محركا `llama.cpp` الرسمي (`CPU` / `Vulkan` / `OpenCL` / `Hexagon`) و`Dory PR #32766` (`CPU`) داخل الـAPK.
- شات كامل بـStreaming، تمرير تلقائي ذكي بمرساة سفلية، Markdown وتلوين كود، الاستكمال الحرفي، Foreground Service، حفظ `prompt cache`، تلخيص السياق، سيرفر OpenAI محلي، حارس الحرارة والبطارية، ونسخ احتياطي ZIP.
- دمج **Local Dream** + **NPU Forge** لتحويل `.safetensors` وتوليد الصور محلياً على NPU.

### إضافات وإصلاحات v1.3.0
- **خلفية `Vulkan GPU` (`libggml-vulkan.so`):** بناء وتضمين خلفية Vulkan داخل `llama.cpp` الرسمي (مع `Khronos Vulkan-Headers/Hpp v1.4.372`) لإصلاح مشكلة استهلاك الذاكرة و`code=137`/`err=-6` في OpenCL على Adreno 750، مع إضافتها للضبط التلقائي وBenchmark، وتقليل تفريغ OpenCL الجزئي مع ضغط KV تلقائياً عند ضغط الذاكرة.
- **محرك نماذج `MoE` وإدارة الذاكرة (`GgufMetadataParser` + `LlamaServerEngine` + `ModelsScreen`):**
  - كشف تلقائي لنماذج MoE من ترويسة GGUF (`expert_count` و`expert_used_count`) وعرض شارة `MoE`.
  - دعم `--cpu-moe` / `-ot .ffn_.*_exps.=CPU` و`--n-cpu-moe` + `Flash Attention (-fa on)` + ضغط ذاكرة السياق (`KV Cache Q8_0 / Q4_0`) مع تفعيل ذكي تلقائي للنماذج الضخمة.
- **معاينة الكود الحية في المحادثة (`CodePreviewDialog` + `MarkdownRenderer`):**
  - زر **«معاينة حية»** تلقائي فوق أكواد `HTML / CSS / JS / SVG` يفتح معاينة تفاعلية معزولة أوفلاين بملء الشاشة مع دمج تلقائي لملفات CSS/JS المرافقة، شريط أخطاء Console، وزر حفظ كـ`.html`.
- **دمج `OpenCode` الأصلي على Android (`OpenCodeEngine` + `OpenCodeScreen`):**
  - تضمين ثنائي `OpenCode v2.7.0` (نسخة Bionic ARM64 أصلية — `libmasa_opencode.so`) داخل تبويب **«الكود»**، مع ربط تلقائي بنموذج Masa Ai المحلي أوفلاين عبر `opencode.json` + دعم مفاتيح API الخارجية وإدارة مساحات العمل.
- **إصلاح توافق NPU Forge مع Local Dream (`Failed init QNN model: unet`):**
  - ترقية `Local Dream` المدمج في الـAPK إلى `v3.0.0-alpha.10` (`QAIRT 2.51.0`) وتحديث بصمة الاستخراج (`localdream_qnn_v300a10_qairt251`) حتى تتطابق وتتوافق تماماً مع مخرجات `NPU Forge v1.0.14` (`QAIRT 2.50.0`) وجميع حزم ZIP الأقدم.
- **12 ثيماً متنوعاً (`Theme.kt`):**
  - توسيع الثيمات إلى 12 خياراً: 8 ثيمات داكنة ثنائية اللون + 2 ثيم `AMOLED` أسود نقي (`#000000`) + 2 ثيم فاتح مريح للعين (`lightColorScheme`) مع لوحة اختيار قابلة للتمرير السريع.

## ما بقي
- [x] التحقق من نجاح بناء APK `MasaAi-v1.3-debug-apk` على GitHub Actions (التشغيل [#53167673842](https://github.com/mohamadalmrseli2/masa-ai/actions/runs/53167673842)).
- [ ] تجربة v1.3.0 على OnePlus 12 (Vulkan GPU، MoE، معاينة الكود، OpenCode، Local Dream مع مخرجات NPU Forge، والثيمات الـ12).
- [ ] المراحل القادمة (توسيع وكيل HTML والمشاريع).

## الأخطاء والملاحظات
- تم إضافة `libmasa_opencode.so` و`libggml-vulkan.so` إلى `keepDebugSymbols` في `app/build.gradle.kts` لحماية بيانات Bun الملحقة بملف OpenCode ومكتبة Vulkan.


