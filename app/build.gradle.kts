plugins {
    // messaging.android.application convention (build-logic) applies
    // com.android.application and single-sources compileSdk / minSdk / Java 17 /
    // lint / Kotlin JVM target / Robolectric testOptions (hygiene T2.4, closing
    // the phase-0b "later ticket" note that used to sit below).
    id("messaging.android.application")
    alias(libs.plugins.kotlin.compose)
    // Kotlin (Android) for the upcoming Kotlin migration of :app.

    // messaging.hilt convention (build-logic) applies the Hilt + KSP plugins and
    // adds the hilt-android / hilt-android-compiler dependency pair.
    id("messaging.hilt")
    id("kotlin-parcelize")
    // 覆盖率度量与门禁(CI-only;:app 只测非 UI 包,见 build-logic/messaging.coverage)。
    id("messaging.coverage")
}

android {
    namespace = "com.android.messaging"
    // compileSdk / minSdk / Java 17 / lint / Kotlin JVM target / Robolectric
    // testOptions are single-sourced in the messaging.android.application
    // convention (hygiene T2.4).

    defaultConfig {
        applicationId = "dev.bipinnatus.messaging"
        targetSdk = 37
        versionCode = 10001040
        versionName = "1.0.001"
    }

    // AOSP layout: source lives at the repo root, not in src/main/. All paths
    // are relative to :app's default projectDir (app/), hence the "../" prefix.
    sourceSets {
        getByName("main") {
            manifest.srcFile("../AndroidManifest.xml")
            java.srcDirs("../src")
            // AGP 9 built-in Kotlin: the Kotlin source set defaults to
            // src/main/java + src/main/kotlin and does NOT follow extra
            // java.srcDirs, so the repo-root AOSP source tree must be declared
            // for Kotlin explicitly as well (otherwise every com.android.messaging.*
            // class defined under ../src is invisible to :app's Kotlin compilation).
            kotlin.srcDirs("../src")
            res.srcDirs("../res")
            assets.srcDirs("../assets")
        }
    }

    lint {
        // :app-only throttle (abortOnError lives in the application convention).
        checkReleaseBuilds = false
    }

    // Static analysis (ticket static-analysis-detekt-ktlint): detekt 的默认源判定只看
    // 模块内 src/main|test/{java,kotlin},不走上面 android.sourceSets 的 AOSP 布局
    // 注入 —— 根 src/ 树(39 个 .kt,编进 :app 的 legacy 面)必须在此显式补进分析源,
    // 否则 check gate 对它失明(baseline 生成与 gate 同用普通 detekt 任务,一处补源两边生效)。
    detekt {
        source.setFrom(
            files(
                "src/main/kotlin",
                "src/main/java",
                "src/test/kotlin",
                "src/test/java",
                rootProject.file("src"),
            )
        )
    }

    // U1 起 :app 自有 Kotlin Compose 文件(AppNavHost/ConversationAccess 桥)——
    // 缺 compose 编译器插件时 @Composable lambda 保持 Function0,运行期
    // ComposeView.setContent 找不到对应成员(真机 NoSuchMethodError,已实证)。
    buildFeatures {
        compose = true
        // D1:调试工具入口的 debug 门(BuildConfig.DEBUG)。
        buildConfig = true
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
    // S3b:VCard 附件详情解析(ez-vcard;vendor vcard 库的现代替换面)。
    implementation(libs.ezvcard)
    // S7b:datamodel.media 解码管线(26 文件)删除后,通知头像/大图附件的同步位图装载
    // 由 Coil 承载(util/NotificationImages 门面;纯 Bitmap 面,无需 coil-compose)。
    // feature 模块的 coil 为 implementation 不透传,:app 须显式声明。
    implementation(libs.coil3)
    // hilt-android / hilt-android-compiler come from the messaging.hilt convention.

    // ---- X2: :core:data goes PRODUCTION (ownership handover, ticket-declared) ----
    // Room (BugleDatabase) becomes the sole opener/creator of bugle_db; BugleApplication
    // bootstraps it and hands the raw connection to LegacyDatabaseBridge, which the legacy
    // DatabaseHelper/DatabaseWrapper pair consumes. X1 had this as test-only.
    implementation(project(":core:data"))

    // ---- u12: RCS Provider 客户端面 ----
    // 接口在 :core:domain(RcsClient);本模块把 :core:rcs 的实现与 Hilt 绑定带进图,
    // feature 模块只注入 domain 接口(与 :core:analysis 同一聚合方式)。
    implementation(project(":core:rcs"))

    // ---- u9: SMS 内容分析(接收门禁规则包)----
    // SmsContentAnalyzer 的图绑定在 :core:analysis 自带的 AnalysisModule;:app 作为
    // 聚合层带上它,Dagger 全图(:core:data DataModule 的 receiveSmsUseCase 注入)才能
    // 解析到绑定——:core:data 只依赖契约类型(:core:domain),不依赖实现模块。
    implementation(project(":core:analysis"))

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
    // hygiene T2.2:附件面板缝装配 —— :app 聚合层把 :feature:mediapicker 面板注入
    // 会话屏(feature 间互不依赖的代价:两端的映射活在宿主)。
    implementation(project(":feature:mediapicker"))
    // U7 (message search): Nav3 搜索目的地 + 复合检索面(SearchRepository 绑定在 :core:data)。
    implementation(project(":feature:search"))
    // u9 T4:垃圾箱 Nav3 目的地(SpamboxRepository 绑定在 :core:data DataModule)。
    implementation(project(":feature:spambox"))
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
