plugins {
    id("com.android.application")
}

android {
    namespace = "com.android.messaging"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.bipinnatus.messaging"
        minSdk = 26
        targetSdk = 36
        versionCode = 10001040
        versionName = "1.0.001"
    }

    // AOSP layout: source lives at the repo root, not in src/main/. All paths
    // are relative to :app's default projectDir (app/), hence the "../" prefix.
    sourceSets {
        getByName("main") {
            manifest.srcFile("../AndroidManifest.xml")
            java.srcDirs("../src")
            res.srcDirs("../res")
            assets.srcDirs("../assets")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
}

dependencies {
    implementation("androidx.activity:activity:1.13.0")
    implementation("androidx.annotation:annotation:1.11.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.collection:collection:1.6.0")
    // 1.19.x requires compileSdk >= 37 + AGP >= 9.1; revisit in Phase 0b scaffold.
    implementation("androidx.core:core:1.18.0")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("androidx.fragment:fragment:1.9.1")
    implementation("androidx.media:media:1.8.0")
    implementation("androidx.palette:palette:1.0.0")
    implementation("androidx.preference:preference:1.2.1")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.viewpager:viewpager:1.1.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("com.google.guava:guava:33.7.2-android")
    implementation("com.google.code.findbugs:jsr305:3.0.2")
    implementation("com.googlecode.libphonenumber:libphonenumber:8.13.55")
    implementation(project(":vendor:vcard"))
    implementation(project(":vendor:chips"))
    implementation(project(":vendor:photoviewer"))
}
