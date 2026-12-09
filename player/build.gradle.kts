import java.io.File
import java.security.MessageDigest
import java.util.Base64

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "org.michimusic.player"
    compileSdk = 36

    buildFeatures { buildConfig = true }
    defaultConfig {
        minSdk = 31
        buildConfigField("boolean", "WAVE2_EXCLUSIVE_LAB",
            providers.gradleProperty("michiExclusiveLab").map { it.toBooleanStrict() }.orElse(false).get().toString())
        val tier2ProvisionFile = providers.gradleProperty("michiTier2ProvisionFile").orNull
        val tier2ProvisionSha = providers.gradleProperty("michiTier2ProvisionSha256").orNull
        require((tier2ProvisionFile == null) == (tier2ProvisionSha == null)) { "Tier2 provision file and independently reviewed SHA-256 required together" }
        val tier2Provision = tier2ProvisionFile?.let { path ->
            require(!providers.gradleProperty("michiExclusiveLab").map { it.toBooleanStrict() }.orElse(false).get())
            require(!providers.gradleProperty("michiNativeLosslessRoot").isPresent)
            val source = file(path)
            require(source.isFile && source.length() in 1L..4096L)
            val raw = source.readBytes()
            require(raw.size in 1..4096 && raw.all { it.toInt() == 10 || it.toInt() in 32..126 })
            val hash = MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it.toInt() and 255) }
            require(tier2ProvisionSha?.matches(Regex("[0-9a-f]{64}")) == true && hash == tier2ProvisionSha)
            Base64.getEncoder().encodeToString(raw)
        }.orEmpty()
        buildConfigField("String", "WAVE2_TIER2_PROVISION", "\"$tier2Provision\"")
        buildConfigField("String", "WAVE2_TIER2_PROVISION_SHA256", "\"${tier2ProvisionSha.orEmpty()}\"")
        val nativeLosslessRoot = providers.gradleProperty("michiNativeLosslessRoot").orNull
        buildConfigField("boolean", "WAVE2_NATIVE_LOSSLESS", (nativeLosslessRoot != null).toString())
        // Explicit non-distributable combined USB/native-codec qualification. The
        // existing native dependency provenance, precision and debug fences remain.
        val nativeUsbQualification = providers.gradleProperty("michiNativeUsbQualification")
            .map { it.toBooleanStrict() }.orElse(false).get()
        require(!nativeUsbQualification || (nativeLosslessRoot != null &&
            !providers.gradleProperty("michiExclusiveLab").map { it.toBooleanStrict() }.orElse(false).get())) {
            "Native USB qualification requires the native debug codec build, not the legacy exclusive lab"
        }
        buildConfigField("boolean", "WAVE2_NATIVE_USB_QUALIFICATION", nativeUsbQualification.toString())
        val ordinaryUsbOptIn = providers.gradleProperty("michiUsbOrdinaryOptIn")
            .map { it.toBooleanStrict() }.orElse(false).get()
        require(!ordinaryUsbOptIn || (!nativeUsbQualification && tier2ProvisionFile == null &&
            !providers.gradleProperty("michiExclusiveLab").map { it.toBooleanStrict() }.orElse(false).get() &&
            providers.gradleProperty("michiPrecisionSink").map { it.toBooleanStrict() }.orElse(true).get())) {
            "Ordinary USB opt-in requires Precision Sink, no legacy/native qualification lab or Tier2 provision"
        }
        buildConfigField("boolean", "WAVE2_USB_ORDINARY_OPT_IN", ordinaryUsbOptIn.toString())
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        if (nativeLosslessRoot != null) {
            require(!providers.gradleProperty("michiExclusiveLab").map { it.toBooleanStrict() }.orElse(false).get())
            require(providers.gradleProperty("michiPrecisionSink").map { it.toBooleanStrict() }.orElse(true).get())
            require(file(nativeLosslessRoot).resolve("source-provenance.txt").isFile) { "Native lossless provenance missing" }
        }
        externalNativeBuild { cmake {
            cppFlags += "-std=c++17"
            arguments += "-DWAVE2_NATIVE_LOSSLESS_ROOT=${nativeLosslessRoot?.let { file(it).absolutePath }.orEmpty()}"
        } }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    // USBFS/JNI transport candidate: not registered as an active AudioSink.
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":data"))
    implementation(libs.room.runtime)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.common)
    implementation(libs.media3.extractor)

    implementation(libs.guava)

    implementation(libs.coroutines.core)
    implementation(libs.coroutines.android)
    implementation(libs.androidx.core.ktx)

    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.coroutines.test)
    testImplementation("org.robolectric:robolectric:4.12.2")
    testImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}

// Source-pinned precision DSP path by default; stock is an explicit compatibility build.
// Exclusive laboratory routes retain the isolated stock PCM16 contract.
val wave2PrecisionEnabled = providers.gradleProperty("michiPrecisionSink")
    .map { it.toBooleanStrict() }.orElse(
        providers.gradleProperty("michiExclusiveLab").map { !it.toBooleanStrict() }.orElse(true))
val wave2Media3Source = configurations.create("wave2Media3Source") {
    isCanBeResolved = true
    isCanBeConsumed = false
    isTransitive = false
}
if (wave2PrecisionEnabled.get()) {
    dependencies.add(wave2Media3Source.name, "androidx.media3:media3-exoplayer:1.9.0:sources@jar")
}
val wave2Generator = layout.projectDirectory.file("precision-sink/GenerateWave2PrecisionSink.java")
val wave2Generated = layout.buildDirectory.dir("generated/wave2PrecisionSink/java")
val wave2Generate = tasks.register<org.gradle.api.tasks.Exec>("generateWave2PrecisionSink") {
    inputs.file(wave2Generator)
    inputs.property("precision", wave2PrecisionEnabled)
    if (wave2PrecisionEnabled.get()) inputs.files(wave2Media3Source)
    outputs.dir(wave2Generated)
    doFirst {
        val bin = File(System.getProperty("java.home"), "bin")
        val javaExe = File(bin, "java").takeIf { it.isFile } ?: File(bin, "java.exe")
        val args = mutableListOf(javaExe.absolutePath, wave2Generator.asFile.absolutePath,
            wave2Generated.get().asFile.absolutePath, if (wave2PrecisionEnabled.get()) "precision" else "stock")
        if (wave2PrecisionEnabled.get()) args.add(wave2Media3Source.singleFile.absolutePath)
        commandLine(args)
    }
}
// A local codec experiment is not a distributable LGPL-compliance artifact.
androidComponents.beforeVariants(androidComponents.selector().all()) { variant ->
    if (variant.buildType != "debug" && (providers.gradleProperty("michiNativeLosslessRoot").isPresent ||
        providers.gradleProperty("michiTier2ProvisionFile").isPresent ||
        providers.gradleProperty("michiTier2ProvisionSha256").isPresent ||
        providers.gradleProperty("michiNativeUsbQualification").map { it.toBooleanStrict() }.orElse(false).get() ||
        providers.gradleProperty("michiUsbOrdinaryOptIn").map { it.toBooleanStrict() }.orElse(false).get())) variant.enable = false
}
providers.gradleProperty("michiNativeLosslessCorpus").orNull?.let {
    android.sourceSets.getByName("androidTest").assets.srcDir(file(it))
}
android.sourceSets.getByName("main").java.srcDir(wave2Generated)
tasks.named("preBuild").configure { dependsOn(wave2Generate) }
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach { dependsOn(wave2Generate) }
tasks.withType<org.gradle.api.tasks.compile.JavaCompile>().configureEach { dependsOn(wave2Generate) }
