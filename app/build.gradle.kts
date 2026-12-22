import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

fun property(name: String) = providers.gradleProperty(name).get()
val modelAssets = rootProject.file("speechmodel/src/main/assets")

android {
    namespace = "dev.notune.transcribe"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "dev.notune.transcribe"
        minSdk = 26
        targetSdk = 36
        versionCode = property("app.versionCode").toInt()
        versionName = property("app.versionName")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_shared")
                targets += "offlinevoice"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    flavorDimensions += "edition"
    productFlavors {
        // Google Play: the model is an asset pack next to the app.
        create("play") {
            dimension = "edition"
            buildConfigField("boolean", "INCLUDES_MODEL", "true")
        }
        // One APK with everything, for GitHub releases.
        create("complete") {
            dimension = "edition"
            buildConfigField("boolean", "INCLUDES_MODEL", "true")
        }
        // No model: the user downloads one in the browser and imports it.
        create("fdroid") {
            dimension = "edition"
            buildConfigField("boolean", "INCLUDES_MODEL", "false")
        }
    }
    assetPacks += ":speechmodel"
    // Google Play would leave out all languages that the phone does not use, but Android lets
    // people choose another one for this app, and the app cannot load it later.
    bundle.language.enableSplit = false
    sourceSets.getByName("complete").assets.srcDir(modelAssets)

    androidResources {
        noCompress += "gguf"
        generateLocaleConfig = true
    }

    // CI passes the keystore in; without it release builds stay unsigned.
    val keystore = providers.environmentVariable("KEYSTORE_FILE").orNull
    if (keystore != null) {
        signingConfigs.create("release") {
            storeFile = file(keystore)
            storePassword = providers.environmentVariable("STORE_PASS").get()
            keyAlias = providers.environmentVariable("KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("KEY_PASS").get()
        }
    }
    buildTypes {
        // Next to the released app on the same phone.
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            ndk.debugSymbolLevel = "SYMBOL_TABLE"
            vcsInfo.include = false  // the same APK from the same source, wherever it is built
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources.excludes += listOf("META-INF/*.version", "META-INF/**/LICENSE*", "kotlin/**", "DebugProbesKt.bin")
    }
    // Keeps the APK identical between builds (F-Droid checks this).
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    lint {
        disable += listOf("ObsoleteSdkInt", "GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
        warningsAsErrors = false
        abortOnError = true
    }
    testOptions.unitTests.isReturnDefaultValues = true
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

// A Complete build without its model would only fail on the phone.
val checkModel = tasks.register("checkModel") {
    val model = modelAssets.resolve("model/included.gguf")
    doLast {
        check(model.isFile) { "The speech model is missing. Run tools/fetch_model.sh first." }
    }
}
tasks.matching { it.name.matches(Regex("(merge|package)(Play|Complete).*Assets")) }.configureEach { dependsOn(checkModel) }

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.compose)
    implementation(libs.savedstate)
    implementation(libs.coroutines)
    debugImplementation(libs.compose.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.ext)
    androidTestImplementation(libs.uiautomator)
}
