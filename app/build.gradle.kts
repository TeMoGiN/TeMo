plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.temoogin.temo"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.temoogin.temo"
        minSdk = 24
        targetSdk = 34
        versionCode = 39
        versionName = "1.1.36"

        // ytdlp-android ships native binaries for these ABIs.
        // ARM only: covers virtually all Android phones (incl. adel's).
        // x86/x86_64 dropped — they would double the APK's native payload
        // (Python + FFmpeg per ABI) and the packager OOMs on this low-RAM VM.
        ndk {
            // Both ABIs by default. A release can narrow this with -Pabis=arm64-v8a,
            // which is how the published APKs are built: arm64 only, so the download
            // stays around 59 MB instead of the ~103 MB a universal APK weighs.
            val requested = (project.findProperty("abis") as String?)
                ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
            abiFilters += requested ?: listOf("armeabi-v7a", "arm64-v8a")
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxHeapSize = "384m" }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // ytdlp-android needs its native libs (libpython/libffmpeg) stored
    // uncompressed in the APK (it requires android:extractNativeLibs="true").
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // ytdlp-android: yt-dlp + bundled Python 3.8 + FFmpeg, on-device.
    // Group moved to io.github.junkfood02.youtubedl-android; latest is 0.18.1 (Nov 2025).
    val ytdlp = "0.18.1"
    implementation("io.github.junkfood02.youtubedl-android:library:$ytdlp")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:$ytdlp")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
}

dependencies {
    // A render harness: the real Activity drawn to a bitmap, so a screen can be
    // inspected without a device. Not used by the app itself.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
