import java.net.URI
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.nikashlabs.kothika"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.nikashlabs.kothika"
        minSdk = 26
        targetSdk = 37
        versionCode = 2
        versionName = "0.2.0"

        ndk {
            // 64-bit ARM phones, plus x86_64 for the emulator.
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    // whisper.cpp, for on-device transcription.
    ndkVersion = "29.0.14206865"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    packaging {
        // Extract native libraries to disk: ggml picks its best CPU variant by scanning that folder.
        jniLibs.useLegacyPackaging = true
        // A different speech engine that ships with whisper.cpp; Kothika doesn't use it.
        jniLibs.excludes += "**/libparakeet.so"
    }

    androidResources {
        // Models are copied out of the APK once; storing them uncompressed makes that fast.
        noCompress += "bin"
    }

    // Release signing comes from keystore.properties (git-ignored). Without it, release builds are unsigned.
    val keystoreFile = rootProject.file("keystore.properties")
    val releaseSigning = if (keystoreFile.exists()) {
        val props = Properties().apply { keystoreFile.inputStream().use(::load) }
        signingConfigs.create("release") {
            storeFile = file(props.getProperty("storeFile"))
            storePassword = props.getProperty("storePassword")
            keyAlias = props.getProperty("keyAlias")
            keyPassword = props.getProperty("keyPassword")
        }
    } else null

    buildTypes {
        release {
            signingConfig = releaseSigning
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        // Release-optimised, but debug-signed: installs over a debug build without losing data.
        create("preview") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true // version name on the info screen
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.work.runtime.ktx)
}

// Speech models are too big for git, so the build downloads them once (checksum-verified) into
// models/ (git-ignored) and packs them into the app's assets.
abstract class FetchModels : DefaultTask() {
    /** File name to "url sha256". */
    @get:Input abstract val models: MapProperty<String, String>
    @get:Internal abstract val cacheDir: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun fetch() {
        val out = outputDir.get().asFile.resolve("models").apply { mkdirs() }
        val cache = cacheDir.get().asFile.apply { mkdirs() }
        for ((name, spec) in models.get()) {
            val (url, sha256) = spec.split(" ")
            val cached = cache.resolve(name)
            if (!cached.exists() || cached.sha256() != sha256) {
                logger.lifecycle("Downloading $name")
                val tmp = cache.resolve("$name.part")
                URI(url).toURL().openStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
                check(tmp.sha256() == sha256) { "Checksum mismatch for $name" }
                tmp.renameTo(cached)
            }
            cached.copyTo(out.resolve(name), overwrite = true)
        }
    }

    private fun File.sha256(): String = MessageDigest.getInstance("SHA-256").let { md ->
        inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }
}

val fetchModels = tasks.register<FetchModels>("fetchModels") {
    models.put(
        "ggml-base.en-q5_1.bin",
        "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.en-q5_1.bin " +
            "4baf70dd0d7c4247ba2b81fafd9c01005ac77c2f9ef064e00dcf195d0e2fdd2f",
    )
    models.put(
        "ggml-tiny-q5_1.bin", // multilingual, for telling English from Bengali
        "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny-q5_1.bin " +
            "818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7",
    )
    models.put(
        "ggml-silero-v6.2.0.bin",
        "https://huggingface.co/ggml-org/whisper-vad/resolve/main/ggml-silero-v6.2.0.bin " +
            "2aa269b785eeb53a82983a20501ddf7c1d9c48e33ab63a41391ac6c9f7fb6987",
    )
    cacheDir.set(rootProject.layout.projectDirectory.dir("models"))
    outputDir.set(layout.buildDirectory.dir("generated/models"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(fetchModels, FetchModels::outputDir)
    }
}
