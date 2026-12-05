plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.looomix.windgap"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.looomix.windgap"
        minSdk = 24
        targetSdk = 35
        versionCode = 17
        versionName = "1.5.0"
    }

    // One APK per ABI plus a universal fallback: a phone downloads 12 MB instead
    // of shipping three copies of libwg-go.so it will never load.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Release is signed with the debug key so a side-loaded APK can be
            // produced without a keystore. A store release needs its own config.
            signingConfig = signingConfigs.getByName("debug")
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

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            // The in-app core is ~60 MB per ABI; stored uncompressed it would
            // triple the download. Compressed means it is unpacked at install.
            useLegacyPackaging = true
            // JNA ships every ABI it ever supported; only the three the app
            // declares are worth the bytes.
            excludes += listOf("lib/x86/**", "lib/mips/**", "lib/mips64/**", "lib/armeabi/**")
        }
    }

    // Barlow lives once in the repository (assets/fonts, next to the desktop
    // build); it is copied into res/font at build time so the TTFs are not
    // committed twice.
    sourceSets.getByName("main").res.srcDir(layout.buildDirectory.dir("brandRes"))
}

val syncBrandFonts = tasks.register<Copy>("syncBrandFonts") {
    from(rootProject.layout.projectDirectory.dir("../assets/fonts"))
    include("Barlow-*.ttf")
    rename { it.lowercase().replace("-", "_") }
    into(layout.buildDirectory.dir("brandRes/font"))
}
tasks.named("preBuild").configure { dependsOn(syncBrandFonts) }

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Official WireGuard tunnel for Android: VpnService plumbing plus the
    // userspace wireguard-go backend, packaged as an AAR with native libs.
    implementation("com.wireguard.android:tunnel:1.0.20230706")

    // mihomo compiled into the app by gomobile (see bridge/README.md). Regenerate
    // with `go run ./bridge/build.go`; the AAR carries one .so per ABI.
    implementation(files("libs/wgbridge.aar"))
    implementation("net.java.dev.jna:jna:5.13.0@aar")

    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.robolectric:robolectric:4.13")
}
