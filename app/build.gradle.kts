plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.marionette"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.marionette"
        minSdk = 29
        targetSdk = 37
        versionCode = 13
        versionName = "1.9.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    ndkVersion = "28.2.13676358"

    signingConfigs {
        providers.gradleProperty("marionette.keystore").orNull?.let { keystore ->
            create("release") {
                storeFile = file(keystore)
                storePassword = providers.gradleProperty("marionette.keystorePassword").get()
                keyAlias = providers.gradleProperty("marionette.keyAlias").get()
                keyPassword = providers.gradleProperty("marionette.keyPassword").get()
            }
        }
    }

    val lab = providers.gradleProperty("marionette.lab").orNull == "true"

    sourceSets {
        getByName("debug").assets.directories.add("src/lab/assets")
        if (lab) getByName("release").assets.directories.add("src/lab/assets")
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            ndk { abiFilters += "x86_64" }
            buildConfigField("boolean", "LAB", "true")
        }
        release {
            buildConfigField("boolean", "LAB", lab.toString())
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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

    androidResources {
        noCompress += "onnx"
        generateLocaleConfig = true
        localeFilters += listOf("en", "es")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.onnxruntime.android)
    implementation(libs.jna) { artifact { type = "aar" } }
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.car.app)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3.expressive)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.markdown.renderer.m3)
    implementation(libs.mlkit.genai.speech)
    implementation(libs.media3.common)
    implementation(libs.mlkit.genai.prompt)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.tink.android)
    implementation(libs.play.services.location)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
