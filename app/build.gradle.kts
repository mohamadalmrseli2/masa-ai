plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.masaai.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.masaai.app"
        minSdk = 28
        targetSdk = 35
        versionCode = 6
        versionName = "1.4.0"

        ndk {
            abiFilters += "arm64-v8a"
        }

        val officialCommit = providers.environmentVariable("LLAMA_OFFICIAL_SHA").orElse("local-dev").get()
        val doryCommit = providers.environmentVariable("LLAMA_DORY_SHA").orElse("local-dev").get()
        val doryMode = providers.environmentVariable("LLAMA_DORY_MODE").orElse("pr-32766").get()
        buildConfigField("String", "LLAMA_OFFICIAL_SHA", "\"$officialCommit\"")
        buildConfigField("String", "LLAMA_DORY_SHA", "\"$doryCommit\"")
        buildConfigField("String", "LLAMA_DORY_MODE", "\"$doryMode\"")
        buildConfigField("boolean", "HEAP_RAM_TEST", "false")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            // Required so Android extracts executables into nativeLibraryDir with execute permissions.
            useLegacyPackaging = true
            // Never strip Qualcomm QNN / Hexagon DSP skel libraries or embedded executables (stripping alters skel checksums & Bun payloads).
            keepDebugSymbols += "**/libQnn*.so"
            keepDebugSymbols += "**/libggml-htp-*.so"
            keepDebugSymbols += "**/libggml-vulkan.so"
            keepDebugSymbols += "**/libstable_diffusion_core.so"
            keepDebugSymbols += "**/libdit_engine.so"
            keepDebugSymbols += "**/libmasa_sd_cli.so"
            keepDebugSymbols += "**/libtplconv.so"
            keepDebugSymbols += "**/libcomponentconv.so"
            keepDebugSymbols += "**/libzstdpatch.so"
            keepDebugSymbols += "**/libqnncontextgen.so"
            keepDebugSymbols += "**/libulexec.so"
            keepDebugSymbols += "**/libgraphrec_record.so"
            keepDebugSymbols += "**/libcompiler_heap.so"
            keepDebugSymbols += "**/libmasa_llama_*.so"
            keepDebugSymbols += "**/libmasa_opencode.so"
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
