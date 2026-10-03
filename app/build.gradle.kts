plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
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

    // U1 起 :app 自有 Kotlin Compose 文件(AppNavHost/ConversationAccess 桥)——
    // 缺 compose 编译器插件时 @Composable lambda 保持 Function0,运行期
    // ComposeView.setContent 找不到对应成员(真机 NoSuchMethodError,已实证)。
    buildFeatures {
        compose = true
        // D1:调试工具入口的 debug 门(BuildConfig.DEBUG)。
        buildConfig = true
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

// Z1 (phase-4): PDU 资产(android/support/v7/mms/pdu/** 与 mmslib PduComposer.java)改由
// :core:mms-protocol 编译并经下方模块依赖供给 —— 资产文件原地保留、零改动(见
// core/mms-protocol/build.gradle.kts 文件头);本处编译期排除仅为避免 duplicate class,
// MmsUtils/MmsSender/PduPersister 等既有调用点的 import 无需任何改动。
tasks.withType<org.gradle.api.tasks.compile.JavaCompile>().configureEach {
    exclude("android/support/v7/mms/pdu/**")
    exclude("com/android/messaging/mmslib/pdu/PduComposer.java")
}
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    exclude("android/support/v7/mms/pdu/**")
    exclude("com/android/messaging/mmslib/pdu/PduComposer.java")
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
    // S3b:VCard 附件详情解析(ez-vcard;vendor vcard 库的现代替换面)。
    implementation(libs.ezvcard)
    // hilt-android / hilt-android-compiler come from the messaging.hilt convention.
    implementation(project(":vendor:vcard"))
    implementation(project(":vendor:chips"))
    implementation(project(":vendor:photoviewer"))

    // ---- X2: :core:data goes PRODUCTION (ownership handover, ticket-declared) ----
    // Room (BugleDatabase) becomes the sole opener/creator of bugle_db; BugleApplication
    // bootstraps it and hands the raw connection to LegacyDatabaseBridge, which the legacy
    // DatabaseHelper/DatabaseWrapper pair consumes. X1 had this as test-only.
    implementation(project(":core:data"))

    // ---- U1 (phase-5): flipped conversation list + Nav3 scaffold ----
    // The activity shells stay here (ADR-0004); their content/navigation comes from
    // feature modules. navigation3 runtime+ui (typed NavKey / NavDisplay /
    // rememberNavBackStack) and lifecycle-runtime-compose + hilt-navigation-compose for
    // the host/entry wiring; :core:designsystem provides BugleTheme for AppNavHost.
    implementation(project(":feature:conversationlist"))
    implementation(project(":feature:conversation"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:contactpicker"))
    implementation(project(":feature:photoviewer"))
    implementation(project(":feature:widgets"))
    // :app 桥文件(AppNavHost/ConversationAccess)自身的 Compose 面:BOM + ui/runtime。
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    // S3b:app 内 Compose 屏(ClassZero/VCard 详情桥)用到 M3 组件与图标。
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(project(":core:designsystem"))
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.hilt.navigation.compose)

    // ---- Z1 (phase-4): PDU 资产(v7 pdu 包 + mmslib PduComposer)自本模块供给 ----
    // 资产文件仍位于 ../src 原位(本模块 sourceSets 排除上述路径防 duplicate class);
    // MmsUtils/MmsSender/PduPersister 等的 import 无需任何改动。
    implementation(project(":core:mms-protocol"))

    // ---- W1a: Robolectric characterization-test stack (test source set only) ----
    // All versions single-sourced in gradle/libs.versions.toml [test stack].
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    // S7a P1/P5: Compose smoke tests for the :app-side flipped screens
    // (PermissionCheckScreen / License parse); same stack as :feature:*.
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)

    // ---- :core:data (X2 ownership bridge): production dependency added by the handover;
    // it also covers the test source set (X1's separate testImplementation was redundant).
    // Parity-test-only: :core:data scopes Room to `implementation` (no leak), so the test
    // source set needs the Room/SupportSQLiteDatabase types explicitly to drive the Room side.
    testImplementation(libs.androidx.room.runtime)
}
