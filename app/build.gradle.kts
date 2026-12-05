import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// ---------------------------------------------------------------------------
// Version: single source of truth in app/version.properties
// ---------------------------------------------------------------------------
val versionProps = Properties().apply {
    file("version.properties").inputStream().use { load(it) }
}
val appVersionCode = versionProps.getProperty("versionCode").trim().toInt()
val appVersionName = versionProps.getProperty("versionName").trim()

// ---------------------------------------------------------------------------
// Project-local signing. All signing material lives in <root>/signing/ and is
// created/validated by signing/bootstrap.ps1 (called by build-release.bat)
// BEFORE any Gradle task runs. Paths inside *.properties are relative to signing/.
// Secrets are never logged or packaged.
// ---------------------------------------------------------------------------
val signingDir: File = rootProject.file("signing")

class LocalSigning(
    val storeFile: File,
    val storePassword: String,
    val keyAlias: String,
    val keyPassword: String,
    val storeType: String,
)

fun loadLocalSigning(name: String): LocalSigning? {
    val propsFile = File(signingDir, "$name.properties")
    if (!propsFile.isFile) return null
    val p = Properties()
    propsFile.inputStream().use { p.load(it) }
    fun req(key: String): String {
        val v = p.getProperty(key)?.trim()
        if (v.isNullOrEmpty()) throw GradleException("signing/$name.properties is missing '$key'. Restore the complete signing folder.")
        return v
    }
    val storeRel = req("storeFile")
    val unsafe = File(storeRel).isAbsolute || storeRel.contains("..") || storeRel.contains(':') ||
        storeRel.startsWith("/") || storeRel.startsWith("\\") || storeRel.contains('/') || storeRel.contains('\\')
    if (unsafe) throw GradleException("signing/$name.properties: storeFile must be a plain file name inside signing/.")
    val store = File(signingDir, storeRel)
    if (!store.isFile) throw GradleException("signing/$storeRel is missing. Restore the complete signing folder; never generate a new release key for an existing app.")
    return LocalSigning(
        storeFile = store,
        storePassword = req("storePassword"),
        keyAlias = req("keyAlias"),
        keyPassword = p.getProperty("keyPassword")?.trim().takeUnless { it.isNullOrEmpty() } ?: req("storePassword"),
        storeType = p.getProperty("storeType")?.trim().takeUnless { it.isNullOrEmpty() } ?: "PKCS12",
    )
}

val releaseSigning = loadLocalSigning("release")
val debugSigning = loadLocalSigning("debug")

android {
    namespace = "com.vislupus.omnichat"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vislupus.omnichat"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Only the two promised UI languages are packaged (library strings included).
        resourceConfigurations += listOf("en", "bg")
        vectorDrawables { useSupportLibrary = false }
    }

    signingConfigs {
        create("release") {
            releaseSigning?.let {
                storeFile = it.storeFile
                storePassword = it.storePassword
                keyAlias = it.keyAlias
                keyPassword = it.keyPassword
                storeType = it.storeType
            }
        }
        getByName("debug") {
            debugSigning?.let {
                storeFile = it.storeFile
                storePassword = it.storePassword
                keyAlias = it.keyAlias
                keyPassword = it.keyPassword
                storeType = it.storeType
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Never falls back to debug signing: the release config is only valid
            // when signing/release.properties exists (see verifyReleaseSigning).
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-dev"
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/*.kotlin_module",
                "/META-INF/versions/9/previous-compilation-data.bin",
                "DebugProbesKt.bin",
            )
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        warningsAsErrors = false
        // Version-upgrade nags conflict with the deliberately pinned toolchain.
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "OldTargetApi", "NewerVersionAvailable")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Fail clearly (instead of silently using a global keystore) when signing
// material is absent. build-release.bat creates/validates it automatically.
val verifyReleaseSigning = tasks.register("verifyReleaseSigning") {
    doLast {
        if (releaseSigning == null) {
            throw GradleException(
                "Release signing is not initialized. Double-click build-release.bat in the project root; " +
                    "it creates or validates signing/ before Gradle runs.",
            )
        }
    }
}
val verifyDebugSigning = tasks.register("verifyDebugSigning") {
    doLast {
        if (debugSigning == null) {
            throw GradleException(
                "The project-local debug key is missing. Run build-release.bat once (or build-release.bat /dev); " +
                    "it creates signing/debug.p12. OmniChat never uses the global ~/.android debug keystore.",
            )
        }
    }
}
// Hooked to signing/packaging only, so unit tests and lint never depend on key material.
tasks.configureEach {
    when (name) {
        "validateSigningRelease", "packageRelease" -> dependsOn(verifyReleaseSigning)
        "validateSigningDebug", "packageDebug" -> dependsOn(verifyDebugSigning)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
