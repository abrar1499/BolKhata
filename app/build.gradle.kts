import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    // Reads app/google-services.json (the Firebase project "Smart Expense").
    id("com.google.gms.google-services")
}

// The release number: CI sets APP_VERSION to the last published release + 1, so releases go 295, 296, ...
// and the app shows the same "1.N" as the release page and the update pop-up.
val buildNumber = (System.getenv("APP_VERSION") ?: System.getenv("GITHUB_RUN_NUMBER"))?.toIntOrNull() ?: 1

android {
    namespace = "com.bolkhata.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.bolkhata.app"
        minSdk = 24
        // Google Play needs new releases to target Android 16 (API 36).
        targetSdk = 36
        versionCode = buildNumber
        versionName = "1.$buildNumber"
        // The Play Store build updates through Play, so it has no self-updater (see the "play" build type).
        buildConfigField("boolean", "PLAY", "false")
        // The owner's Groq key from the GROQ_KEY repository secret (CI only), so people without a key of their own get Groq.
        buildConfigField("String", "GROQ_KEY", "\"" + (System.getenv("GROQ_KEY") ?: "").trim() + "\"")
        // The token of the shared brain repository only, from the BRAIN_TOKEN repository secret (CI only), written backwards
        // in Base64 so it is not plain in the app (see Brain.unhide). Blank: only a phone with its own token adds lessons.
        buildConfigField("String", "BRAIN_TOKEN", "\"" + Base64.getEncoder().encodeToString((System.getenv("BRAIN_TOKEN") ?: "").trim().reversed().toByteArray()) + "\"")
        // The owner's Claude key for everyone without a key of their own, from the ANTHROPIC_API_KEY repository secret (CI
        // only), hidden like BRAIN_TOKEN. The owner keeps only a small balance on it. Blank: no built-in AI.
        buildConfigField("String", "CLAUDE_KEY", "\"" + Base64.getEncoder().encodeToString((System.getenv("CLAUDE_KEY") ?: "").trim().reversed().toByteArray()) + "\"")
        ndk {
            // Real phones only: the x86 copies of the OCR library are for PC emulators and added ~23 MB.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        create("fixed") {
            storeFile = file("bolkhata.jks")
            storePassword = "bolkhata123"
            keyAlias = "bolkhata"
            keyPassword = "bolkhata123"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("fixed")
        }
        release {
            // Shrunk and optimised: the app starts and scrolls much faster than the debug build.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("fixed")
        }
        // The Google Play bundle (gradle bundlePlay): the release build without the self-updater.
        create("play") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            // com.bolkhata.app is taken on Google Play, so the Play listing uses its own id; the APK keeps com.bolkhata.app.
            applicationIdSuffix = ".play"
            buildConfigField("boolean", "PLAY", "true")
            // No built-in key in the Play bundle: anything inside it can be read out.
            buildConfigField("String", "GROQ_KEY", "\"\"")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources {
            // Post-quantum crypto tables pulled in with BouncyCastle (via pdfbox); PDF reading never uses them.
            excludes += "org/bouncycastle/pqc/**"
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests {
            // Needed by the screenshot tests, which render real screens with Robolectric.
            isIncludeAndroidResources = true
        }
    }
}

// Screenshot tests run only on request (gradle ... -Pscreenshots), so normal builds stay fast.
tasks.withType<Test>().configureEach {
    if (project.hasProperty("screenshots")) systemProperty("roborazzi.test.record", "true")
    else exclude("**/screenshots/**")
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(bom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Reads the text inside PDF statements on the phone, so most statements need no AI.
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // Bundled Latin OCR model: text recognition works without a network request at runtime.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // Other languages: a message is turned into English on the phone, and the language of a message is told (see Lingo).
    implementation("com.google.mlkit:translate:17.0.3")
    // Sign in with Google and sync to the person's own Google Drive (hidden app folder).
    implementation("com.google.android.gms:play-services-auth:21.4.0")
    // Quiet ads (see Ads.kt): native cards and a banner from Google AdMob.
    implementation("com.google.android.gms:play-services-ads:23.6.0")
    // Blur under the Chat's band (what scrolls under it shows frosted), Android 12+.
    implementation("dev.chrisbanes.haze:haze:1.0.2")
    // Premium (no ads, smart assistant with no limits) is sold through Google Play subscriptions.
    implementation("com.android.billingclient:billing:8.0.0")
    // Google's consent form for ads where the law asks for it (Europe, UK).
    implementation("com.google.android.ump:user-messaging-platform:3.1.0")
    // Firebase Analytics: "first_entry" tells Google Ads which installs really use the app (see Track.kt).
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-analytics")
    // Google Play's own review card, asked once after some use (see Track.kt).
    implementation("com.google.android.play:review:2.0.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    testImplementation("junit:junit:4.13.2")
    // Real org.json for unit tests; the Android stub throws "not mocked".
    testImplementation("org.json:json:20240303")
    // Screenshot tests: render real Compose screens on the JVM and save them as PNG files.
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.26.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.26.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
