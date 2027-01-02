
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.jarvis.ai"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.jarvis.ai"
        minSdk = 26
        targetSdk = 35
        versionCode = providers.gradleProperty("jarvisVersionCode").orElse("1001").get().toInt()
        versionName = providers.gradleProperty("jarvisVersionName").orElse("2.0.0").get()

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Room schema export: commits the v2 schema JSON so future
        // migrations are explicit and reviewable (JarvisDatabase v2).
        ksp {
            arg("room.schemaLocation", "$projectDir/schemas")
        }

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        create("release") {
            val keystoreFile = file("keystore/jarvis-lifetime.jks")
            if (keystoreFile.exists()) {
                val storePass = System.getenv("JARVIS_STORE_PASSWORD")
                val keyPass = System.getenv("JARVIS_KEY_PASSWORD")
                require(!storePass.isNullOrBlank()) { "JARVIS_STORE_PASSWORD secret is missing" }
                require(!keyPass.isNullOrBlank()) { "JARVIS_KEY_PASSWORD secret is missing" }

                storeFile = keystoreFile
                storePassword = storePass
                keyAlias = "jarvis_key"
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true

            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )

            signingConfig = signingConfigs.getByName("release")
        }

        debug {
            applicationIdSuffix = ".debug"
            isDebuggable = true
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
        // Required for the Shizuku privileged user-service AIDL
        // (IJarvisPrivilegedService), same as the official Shizuku demo.
        aidl = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-service:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")

    // Jetpack Compose
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // Room Database
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Encrypted Storage
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // R8 Fix: Google Tink missing annotation classes
    implementation("com.google.errorprone:error_prone_annotations:2.28.0")

    // Networking & HTML Parsing for Gemini API & Research
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Official Shizuku SDK (optional privileged local backend).
    // Version 13.1.5 = latest published to Maven Central (verified against
    // repo1.maven.org metadata + official Shizuku-API README changelog);
    // the Shizuku *app* release number (13.6.x) is a different artifact.
    // See com.jarvis.ai.shizuku + docs/SHIZUKU_SETUP.md.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("org.jsoup:jsoup:1.18.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    implementation(files("libs/sherpa-onnx-2.0.4.aar"))

    // Unit Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("androidx.room:room-testing:2.6.1")
    // Real SQLite on the JVM for migration/isolation unit tests (test-only).
    testImplementation("org.xerial:sqlite-jdbc:3.45.3.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")

    // Instrumented migration test (MigrationTestHelper, needs an emulator/device to run)
    androidTestImplementation("androidx.room:room-testing:2.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")

    // Debug Tools
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

