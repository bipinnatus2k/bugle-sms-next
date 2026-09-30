// :core:mms-protocol (phase-4 Z1): PDU 门面 + MmsTransport 双轨 + MmsConfig 迁移。
// Android library via the messaging.android.library convention (compileSdk /
// minSdk / Java 17 / lint single-sourced there), Kotlin via kotlin-android,
// DI via the messaging.hilt convention (same shape as :core:data, Y1 precedent).
//
// PDU 资产策略(票面申报,phase-4.md):mmslib(Java)的 PduComposer/PduParser/
// PduPersister 与 android.support.v7.mms.pdu 包**原样保留为资产**,本模块以 Kotlin
// 门面(PduFacade)包之。资产源文件**原地保留在 legacy src/ 树**(src/** 零改动红线),
// 通过下方 sourceSets.srcDirs 指入编译 —— 因此 :app 侧必须把同一批文件从自己的
// sourceSet 排除(见 :app/build.gradle.kts 的 Z1 excludes),否则全仓 duplicate class。
//   * 纳入本模块:src/android/support/v7/mms/pdu/**(自包含,仅依赖 android.* +
//     androidx.collection)+ src/com/android/messaging/mmslib/pdu/PduComposer.java
//     (自包含,仅依赖 v7 pdu + androidx.collection);
//   * 不纳入:mmslib/pdu/PduPersister.java —— 它 import com.android.messaging 的
//     Assert/LogUtil/UriUtil/MmsSmsUtils(应用工具),整体搬迁是级联依赖,票面未授权;
//     PDU 落库经由 PduFacade.persistToTelephony 的 PduPersisterBridge 接缝,Z2 在
//     :app 装配侧接 mmslib PduPersister(见 z1-report 集成清单)。
plugins {
    id("messaging.android.library")
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    id("messaging.hilt")
}

android {
    namespace = "dev.bipinnatus.messaging.core.mmsprotocol"

    // Match the Java 17 target declared by the convention (same explicit setting
    // as :core:data/:app — without it the Kotlin plugin defaults to the running
    // JDK and breaks the JVM-target consistency check).
    kotlinOptions {
        jvmTarget = JavaVersion.VERSION_17.toString()
    }

    sourceSets {
        getByName("main") {
            // PDU 资产零改动编译(见文件头)。mmslib/pdu 目录内的 PduPersister.java 依赖
            // :app 工具类,不纳入 —— 见下方 compile-task 级 exclude(v7 pdu 目录内无同名
            // 文件;AGP 8.13 的 AndroidSourceDirectorySet 不带 pattern filter,只能在
            // compile task 上排除)。
            java.srcDirs(
                "../../src/android/support/v7/mms/pdu",
                "../../src/com/android/messaging/mmslib/pdu",
            )
        }
    }

    // Robolectric tests (Z1: PduFacade roundtrip / PlatformMmsTransport /
    // MmsConfigStore). Config mirrors :core:data's testOptions (in-repo
    // precedent): JVM args keep Robolectric's temp dir / user.home / android-all
    // cache on D: (this machine's C: drive is full).
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                test.maxHeapSize = "2g"
                test.jvmArgs(
                    "-Djava.io.tmpdir=D:/Android/gradle-home/tmp",
                    "-Duser.home=D:/Android/gradle-home/test-user-home",
                    "-Drobolectric.dependency.dir=D:/Android/gradle-home/robolectric-deps",
                )
            }
        }
    }
}

// Z1:mmslib/pdu/PduPersister.java 不入本模块(依赖 :app 工具类,见文件头与 sourceSets
// 注记);编译任务级排除,仅纳入同目录的 PduComposer.java。
tasks.withType<org.gradle.api.tasks.compile.JavaCompile>().configureEach {
    exclude("PduPersister.java")
}
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    exclude("PduPersister.java")
}

// Z1:测试栈(mockwebserver3)传递依赖 `okhttp` 在 Android 工程选中 okhttp-android
// 变体(minCompileSdk=37,与冻结的 compileSdk 36 冲突,见 libs.versions.toml 注记);
// 统一替换为同版本 JVM 变体 okhttp-jvm。
configurations.all {
    resolutionStrategy.dependencySubstitution {
        substitute(module("com.squareup.okhttp3:okhttp-android"))
            .using(module("com.squareup.okhttp3:okhttp-jvm:${libs.versions.okhttp.get()}"))
            .because("okhttp-android requires compileSdk 37; repo compileSdk frozen at 36")
    }
}

dependencies {
    // MmsTransport 接口面(domain 只留接口,本模块出实现)对消费方(Z2 引擎、:app)
    // 可见 —— api 与 :core:data 对 domain 的用法一致。
    api(project(":core:domain"))

    // PDU 资产 Java 的 androidx.collection.SimpleArrayMap / @NonNull;
    // androidx-core 供 ContextCompat.registerReceiver(回执接收器 + carrier config 失效)。
    implementation(libs.androidx.collection)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.core)

    // 自建 HTTP 兜底(ADR-0003:OkHttp 双轨)。用 okhttp-jvm(同 5.5.0 版本线的 JVM
    // 变体):`okhttp` 坐标在 Android 工程选中 okhttp-android 变体,要求 compileSdk 37,
    // 与 repo 冻结的 36 冲突(详见 libs.versions.toml 注记)。
    implementation(libs.okhttp.jvm)
    implementation(libs.kotlinx.coroutines)

    // 传输模式手动开关(mms_transport_mode)持久化;键登记见 TransportModeStore。
    implementation(libs.androidx.datastore.preferences)

    // ##LINE1NOCOUNTRYCODE## 宏(PhoneNumberHelper.java:39-54 端口依赖)。
    implementation(libs.libphonenumber)

    // ---- Z1 test stack (versions single-sourced in the catalog) ----
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    // HttpMmsTransport 全流程测试(MockWebServer)。catalog 无 mockwebserver 条目,
    // 本票追加(票面预授权:"catalog 若无 okhttp mockwebserver 条目则追加注明");
    // OkHttp 5.x 起 mockwebserver 更名为 mockwebserver3,与 okhttp 同一 version.ref。
    testImplementation(libs.okhttp.mockwebserver)
}
