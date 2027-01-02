# سجل التقدم — Masa Ai

## المرحلة الحالية
**المرحلة 1++ (v1.4.0): استوديو الفيديو المحلي متعدد النماذج (FastWan2.2 NPU + stable-diffusion.cpp GGUF) + إصلاح دخول OpenCode التلقائي + ترقية Local Dream (الأبعاد + Img2Img + 9 Schedulers) + تحسين Vulkan/OpenCL + استكمال الشات بعد رفع السياق + إصلاح معاينة الكود + إصدار APK مباشر في GitHub Releases**

---

## ما تم
### المراحل السابقة (v1.0 – v1.3.0)
- محركا `llama.cpp` الرسمي (`CPU` / `Vulkan` / `OpenCL` / `Hexagon`) و`Dory PR #32766` (`CPU`) داخل الـAPK.
- شات كامل بـStreaming، تمرير تلقائي ذكي، Markdown وتلوين كود، الاستكمال الحرفي، Foreground Service، حفظ `prompt cache`، تلخيص السياق، سيرفر OpenAI محلي، حارس الحرارة والبطارية، ونسخ احتياطي ZIP.
- دمج **Local Dream v3.0.0-alpha.10** + **NPU Forge v1.0.14** + **OpenCode v2.7.0** + محرك **MoE** + 12 ثيماً متنوعاً.

### إضافات وإصلاحات v1.4.0
- **استوديو الفيديو المحلي متعدد النماذج (`VideoGenEngine` + `Mp4FrameMuxer` + `VideoGenScreen`):**
  - **محرك Hexagon NPU السريع (`libdit_engine.so` + `assets/ditlibs`):** تشغيل **FastWan2.2 TI2V 5B** (نص→فيديو وصورة→فيديو في 3 خطوات) + دعم نماذج صور DiT الحديثة (`Z-Image`، `FLUX.2 Klein`، `Anima DiT`).
  - **محرك GGUF الشامل (`libmasa_sd_cli.so` من `leejet/stable-diffusion.cpp` مع Vulkan GPU + CPU):** تشغيل **Wan 2.1 T2V 1.3B (GGUF ~1.2 GB)**، **LTX-Video 2B 0.9.8 Distilled / LTX-2.3 (GGUF)**، و**Wan 2.2 TI2V 5B (GGUF)** مع ترميز H.264 MP4 عبر Android `MediaCodec`/`MediaMuxer`، مشغّل مدمج، وحفظ مباشر إلى `Movies/MasaAi`.
  - دعم الاستيراد بحزمة `.zip` أو بملفات منفصلة (`DiT` + `VAE` + `Text Encoder`).
- **إصلاح شاشة الإقران في OpenCode (`OpenCodeEngine` + `OpenCodeScreen`):**
  - توليد كلمة مرور حتمية (`OPENCODE_SERVER_PASSWORD`) وتنفيذ إقران تلقائي عبر `POST /api/pair` → `GET /auth/connect/<code>` + تهيئة مساحة العمل عبر `/api/location` وحقن كوكي الجلسة `opencode_session_<port>` في `CookieManager` + رد تلقائي لـ `HttpAuthHandler` لفتح واجهة البرمجة مباشرةً دون طلب رابط إقران.
- **ترقية Local Dream (`LocalDreamEngine` + `LocalDreamModels` + `LocalDreamScreen`):**
  - إصلاح تغيير الأبعاد بشكل كامل (دعم aspect-ratio padding على SDXL/Anima بـ 11 نسبة عرض، دعم `.patch` + قص ذكي لـ SD 1.5 NPU، وأبعاد حرة لـ DiT وCPU).
  - تفعيل **صورة إلى صورة (Img2Img)** (إزالة `--no_img2img`، اختيار صورة من المعرض أو إعادة استخدام آخر صورة مولّدة، ومؤشر `Denoise Strength`).
  - إضافة جميع الـ **9 Schedulers الحديثة** المدعومة أصلياً (`DPM++ 2M`, `DPM++ 2M Karras`, `DPM++ 2M SDE`, `DPM++ 2M SDE Karras`, `Euler A`, `Euler A Karras`, `Euler`, `Euler Karras`, `LCM`).
- **تحسين GPU (`LlamaServerEngine`):**
  - ضبط أعلام أداء **Vulkan Adreno 750** (`GGML_VK_FORCE_MMVQ=1`، `GGML_VK_SUBALLOCATION_BLOCK_SIZE=256`، `GGML_VK_MAX_NODES_PER_SUBMIT=64`، `-fa on`، `-b 512 -ub 256`، و`KV Q8_0` تلقائياً للنماذج الكبيرة).
  - تفعيل `GGML_OPENCL_SPLIT_PROGRAMS=1` و`GGML_OPENCL_ADRENO_XMEM_GEMM=0` و`-b 256 -ub 128` وتفريغ جزئي متدرج في **OpenCL** لتفادي `code=137` و`err=-6`.
- **استكمال المحادثة بعد زيادة السياق (`LlmEngine` + `LlamaServerEngine` + `MasaViewModel` + `ChatScreen`):**
  - رصد `finish_reason == "length"` وتعليم الرسالة كـ `INTERRUPTED` مع استخدام إعدادات السياق الجديدة فوراً عند الاستكمال، وإظهار زر **«أكمل»** دائماً بجانب «إعادة توليد» على آخر رد للمساعد.
- **إصلاح معاينة الكود (`CodePreviewDialog`):**
  - ضبط `ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)` وإعدادات العرض داخل الحوار لعرض معاينة HTML/CSS/JS/SVG بملء المساحة.
- **تقليص الحجم وإصدار `.apk` مباشر في GitHub Releases (`build-apk.yml`):**
  - حذف قوالب `template_sdxl_swap` غير المستخدمة ومعماريات QNN القديمة (`V68`/`V69`/`V85`) ليصبح حجم APK النهائي **379.5 MB** رغم إضافة محركي الفيديو الجديدين، ورفعه مباشرةً كـ `.apk` في GitHub Release `v1.4.0` بدون الحاجة لفك ضغط ZIP.

## ما بقي
- [x] التحقق من نجاح بناء APK `MasaAi-v1.4.0-debug.apk` على GitHub Actions (التشغيل [#53219388687](https://github.com/mohamadalmrseli2/masa-ai/actions/runs/53219388687)) ورفعه مباشرة إلى Release `v1.4.0`.
- [ ] تجربة v1.4.0 على OnePlus 12 (OpenCode التلقائي، Local Dream Img2Img والأبعاد والـ Schedulers، استوديو الفيديو، Vulkan/OpenCL، استكمال الشات، ومعاينة الكود).
