import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.time.Duration
import java.time.Instant
import java.util.Properties

buildscript {
    dependencies {
        classpath(libs.android.gradlePlugin)
        classpath(libs.kotlin.gradlePlugin)
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
val marsLinkSource: String = localProperties.getProperty("marsLink.dir")
    ?: error("local.properties needs marsLink.dir: the mars-link source folder")
val marsLinkLibs = "$projectDir/build/mars-link-jni"

val appVersion = Properties().apply { rootProject.file("version.properties").inputStream().use { load(it) } }
val versionEpoch: Instant = Instant.parse("2026-01-01T00:00:00Z")
val buildMinute = Duration.between(versionEpoch, Instant.now()).toMinutes().toInt()

val signingDir = File(
    providers.gradleProperty("marsLink.signing").orNull
        ?: System.getenv("MARS_LINK_SIGNING")
        ?: "${System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotEmpty() } ?: "${System.getProperty("user.home")}/.config"}/mars-link/signing"
)
val releaseKey = File(signingDir, "release.jks")
val releasePassword = File(signingDir, "release.pass")

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}

android {
    namespace = "org.kde.kdeconnect_tp"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.marslinux.link"
        minSdk = 30
        targetSdk = 37
        versionCode = 1
        versionName = appVersion.getProperty("versionName")
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
    buildFeatures {
        viewBinding = true
        compose = true
        buildConfig = true
    }

    ndkVersion = "30.0.16248370"

    sourceSets.getByName("main") {
        jniLibs.directories += marsLinkLibs
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    androidResources {
        localeFilters += "en"
    }

    packaging {
        resources {
            merges += listOf("META-INF/DEPENDENCIES", "META-INF/LICENSE", "META-INF/LICENSE.md", "META-INF/NOTICE")
        }
    }
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (releaseKey.isFile && releasePassword.isFile) {
            create("release") {
                val password = releasePassword.readText().trim()
                storeFile = releaseKey
                storePassword = password
                keyAlias = "mars-link"
                keyPassword = password
            }
        }
    }
    buildTypes {
        getByName("debug") {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
        }
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

ksp {
    arg("com.albertvaka.classindexksp.annotations", "org.kde.kdeconnect.plugins.PluginFactory.LoadablePlugin")
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.outputs.forEach { it.versionCode.set(buildMinute) }
    }
    onVariants { variant ->
        // When the "Generate Signed APK/Bundle" wizard is used, copy the source map to the output directory
        val variantName = variant.name
        val capitalized = variantName.replaceFirstChar { it.uppercase() }
        // The 'android.injected.apk.location' property is only set when using the wizard
        val apkLocation = providers.gradleProperty("android.injected.apk.location")
        // Plain task with doLast (no declared outputs) so we don't clash with AGP tasks that also write into the
        // destination folder (e.g. createReleaseApkListingFileRedirect writing output-metadata.json).
        val mappingFile = layout.buildDirectory.file("outputs/mapping/$variantName/mapping.txt")
        val nativeSymbolsFile = layout.buildDirectory.file("outputs/native-debug-symbols/$variantName/native-debug-symbols.zip")
        val destDir = apkLocation.map { File(it, variantName) }
        val copyExtras = tasks.register("copySigningExtraOutputs$capitalized") {
            description = "Copies R8 mapping.txt and native-debug-symbols.zip next to the signed $variantName APK/bundle."
            onlyIf { apkLocation.isPresent }
            doLast {
                val dest = destDir.get().apply { mkdirs() }
                val mapping = mappingFile.get().asFile
                if (mapping.exists()) mapping.copyTo(File(dest, "mapping.txt"), overwrite = true)
                val symbols = nativeSymbolsFile.get().asFile
                if (symbols.exists()) symbols.copyTo(File(dest, "native-debug-symbols.zip"), overwrite = true)
            }
        }
        tasks.matching { it.name == "assemble$capitalized" || it.name == "bundle$capitalized" }
            .configureEach { finalizedBy(copyExtras) }
    }
}

dependencies {
    // Compose
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.media)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx) // For ViewModel
    implementation(libs.androidx.lifecycle.process) // For ProcessLifecycleOwner
    implementation(libs.google.android.material)
    implementation(libs.coil.core) //For loading and caching album art
    implementation(libs.coil.network.okhttp)

    ksp(libs.classindexksp)

    implementation(libs.zxing.android.embedded)

    // Kotlin
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.jsonassert)
    testImplementation(libs.robolectric) {
        exclude(group = "org.robolectric", module = "nativeruntime-dist-compat")
    }
    testImplementation(libs.androidx.junit)
}

val buildMarsLink = tasks.register<Exec>("buildMarsLink") {
    workingDir = file(marsLinkSource)
    environment("CARGO_TARGET_DIR", "${System.getProperty("user.home")}/.cache/mars/link-android-target")
    commandLine("cargo", "ndk", "-t", "arm64-v8a", "--platform", "30", "-o", marsLinkLibs, "build", "--release", "-p", "mars-link-android")
    doFirst {
        environment("ANDROID_NDK_HOME", androidComponents.sdkComponents.ndkDirectory.get().asFile.path)
    }
}

tasks.named("preBuild") {
    dependsOn(buildMarsLink)
}

tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    doFirst {
        if (!releaseKey.isFile || !releasePassword.isFile) {
            throw GradleException(
                "No mars-link release key: $releaseKey and $releasePassword are needed. " +
                    "Set marsLink.signing (a Gradle property) or MARS_LINK_SIGNING to the folder that holds them."
            )
        }
    }
}
