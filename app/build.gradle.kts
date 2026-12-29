plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val releaseSigning = listOf(
    "NIPPERFM_KEYSTORE",
    "NIPPERFM_STORE_PASSWORD",
    "NIPPERFM_KEY_ALIAS",
    "NIPPERFM_KEY_PASSWORD",
).associateWith { providers.environmentVariable(it).orNull }
val hasReleaseSigning = releaseSigning.values.any { it != null }
if (hasReleaseSigning) {
    require(releaseSigning.values.all { !it.isNullOrBlank() }) {
        "Set all four NIPPERFM signing environment variables."
    }
}

// Base64 Play licensing public key for the play flavor's "Nipper Fan" badge purchases.
// Pass with -PNIPPERFM_PLAY_BILLING_PUBLIC_KEY=... or set it in ~/.gradle/gradle.properties.
val playBillingKey = providers.gradleProperty("NIPPERFM_PLAY_BILLING_PUBLIC_KEY").orElse("").get().trim()
require(playBillingKey.matches(Regex("[A-Za-z0-9+/=]*"))) {
    "NIPPERFM_PLAY_BILLING_PUBLIC_KEY must be the Base64 Play licensing public key."
}

android {
    namespace = "app.openradio"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.nipperfm"
        minSdk = 26
        targetSdk = 36
        versionCode = 18
        versionName = "0.10.5"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Both distributions share all features, including Google Cast. They differ only in how
    // listeners can support the project.
    flavorDimensions += "distribution"
    productFlavors {
        // GitHub releases: Buy Me a Coffee support prompt and About link. No Play Billing.
        create("github") {
            dimension = "distribution"
            isDefault = true
            buildConfigField("boolean", "SUPPORT_PROMPT_ENABLED", "true")
            buildConfigField("boolean", "SUPPORTER_BADGE_ENABLED", "false")
        }
        // Google Play Store: one-time "Nipper Fan" badge through Play Billing. No external support links.
        create("play") {
            dimension = "distribution"
            buildConfigField("boolean", "SUPPORT_PROMPT_ENABLED", "false")
            buildConfigField("boolean", "SUPPORTER_BADGE_ENABLED", "true")
            buildConfigField("String", "PLAY_BILLING_PUBLIC_KEY", "\"$playBillingKey\"")
        }
    }

    if (hasReleaseSigning) {
        signingConfigs.create("distribution") {
            storeFile = rootProject.file(releaseSigning.getValue("NIPPERFM_KEYSTORE")!!)
            storePassword = releaseSigning.getValue("NIPPERFM_STORE_PASSWORD")
            keyAlias = releaseSigning.getValue("NIPPERFM_KEY_ALIAS")
            keyPassword = releaseSigning.getValue("NIPPERFM_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("distribution")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        // The adaptive-icon folder needs a version qualifier for aapt even though minSdk is 26.
        disable += "ObsoleteSdkInt"
        // RemoteViews app widgets use framework android.widget.ImageButton, not AppCompatImageView.
        disable += "UseAppTint"
    }
}

ksp {
    arg("room.generateKotlin", "true")
}

// SleepSoundCatalogTest reads the files from src/main at runtime, not from the test classpath.
val sleepCatalogInputs = files("src/main/assets/sleep_sounds.json", fileTree("src/main/res/raw") {
    include("sleep_*.ogg")
})
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    inputs.files(sleepCatalogInputs).withPathSensitivity(org.gradle.api.tasks.PathSensitivity.RELATIVE)
}

// A Play Store build without the billing key would show the badge as unavailable to everyone.
tasks.configureEach {
    if (name == "assemblePlayRelease" || name == "bundlePlayRelease") {
        val hasKey = playBillingKey.isNotEmpty()
        doFirst {
            check(hasKey) {
                "Set NIPPERFM_PLAY_BILLING_PUBLIC_KEY to build a Play Store release."
            }
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.extended)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.session)
    implementation(libs.media3.ui.compose)
    implementation(libs.media3.ui.compose.material3)
    implementation(libs.media3.cast)
    "playImplementation"(libs.play.billing)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.prof18.rssparser)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.guava)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    implementation(libs.androidx.car.app)

    debugImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.work.testing)
    androidTestImplementation(libs.room.testing)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
