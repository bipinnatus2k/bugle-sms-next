plugins {
    alias(libs.plugins.android.application)
    // Kotlin (Android) for the upcoming Kotlin migration of :app.
    alias(libs.plugins.kotlin.android)
    // messaging.hilt convention (build-logic) applies the Hilt + KSP plugins and
    // adds the hilt-android / hilt-android-compiler dependency pair.
    id("messaging.hilt")
}

android {
    namespace = "com.android.messaging"
    // NOTE: compileSdk/minSdk/Java 17/lint are single-sourced in the
    // messaging.android.library convention plugin, which cannot apply to an
    // application module. :app repeats them here until a
    // messaging.android.application convention is introduced (later ticket).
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

    // Match the Java target before the first .kt lands here; without this the
    // Kotlin plugin defaults to the running JDK (23) and breaks the JVM-target
    // consistency check against the Java 17 sources.
    kotlinOptions {
        jvmTarget = JavaVersion.VERSION_17.toString()
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    // W1a: Robolectric characterization tests (src/test only, src/** untouched).
    // Robolectric needs the merged app resources to resolve R.string.database_version
    // (DatabaseHelper DB version) and the notification dimens.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                // Robolectric is memory hungry while instrumenting android-all.
                test.maxHeapSize = "2g"
                // This machine's C: drive is full; keep the test JVM's temp dir AND
                // user.home (Robolectric caches the android-all jars under ~/.m2)
                // on D:. Harmless on machines with free disk space.
                test.jvmArgs(
                    "-Djava.io.tmpdir=D:/Android/gradle-home/tmp",
                    "-Duser.home=D:/Android/gradle-home/test-user-home",
                    "-Drobolectric.dependency.dir=D:/Android/gradle-home/robolectric-deps"
                )
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
}

dependencies {
    implementation(libs.androidx.activity)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.collection)
    // 1.19.x requires compileSdk >= 37 + AGP >= 9.1; keep 1.18.0 while this
    // repo targets compileSdk 36 (reason also recorded in libs.versions.toml).
    implementation(libs.androidx.core)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.media)
    implementation(libs.androidx.palette)
    implementation(libs.androidx.preference)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.viewpager)
    implementation(libs.material)
    implementation(libs.guava)
    implementation(libs.jsr305)
    implementation(libs.libphonenumber)
    // hilt-android / hilt-android-compiler come from the messaging.hilt convention.
    implementation(project(":vendor:vcard"))
    implementation(project(":vendor:chips"))
    implementation(project(":vendor:photoviewer"))

    // ---- X2: :core:data goes PRODUCTION (ownership handover, ticket-declared) ----
    // Room (BugleDatabase) becomes the sole opener/creator of bugle_db; BugleApplication
    // bootstraps it and hands the raw connection to LegacyDatabaseBridge, which the legacy
    // DatabaseHelper/DatabaseWrapper pair consumes. X1 had this as test-only.
    implementation(project(":core:data"))

    // ---- W1a: Robolectric characterization-test stack (test source set only) ----
    // All versions single-sourced in gradle/libs.versions.toml [test stack].
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)

    // ---- X1: :core:data is visible to TEST sources only (ticket-declared exemption) ----
    // SchemaParityTest opens legacy bugle_db and the Room mapping side by side; production
    // :app code must NOT reach :core:data until the X2 ownership bridge lands.
    testImplementation(project(":core:data"))
    // Parity-test-only: :core:data scopes Room to `implementation` (no leak), so the test
    // source set needs the Room/SupportSQLiteDatabase types explicitly to drive the Room side.
    testImplementation(libs.androidx.room.runtime)
}
