import java.math.BigDecimal
import org.gradle.testing.jacoco.plugins.JacocoTaskExtension
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification
import org.gradle.testing.jacoco.tasks.JacocoReport
import org.gradle.testing.jacoco.tasks.JacocoReportBase

// Coverage measurement + optional gate for the gated modules only
// (:core:domain / :core:data / :core:mms-protocol / :core:analysis / :app).
//
// Shape mirrors GrapheneOS Messaging's buildSrc/messaging.jacoco.gradle.kts:
//  * a precompiled script plugin, never an `apply(from = ...)` file — AGP 9 lint
//    dies on applied script files ("findFirCompiledSymbol only works on compiled
//    declarations");
//  * per-module `jacocoUnitTestReport` + `jacocoUnitTestVerification`, with the
//    thresholds parameterised (-PunitTestMinCoverage / -PunitTestMinBranchCoverage,
//    percent 0..100, default 0 = advisory);
//  * INSTRUCTION + BRANCH counters (not line);
//  * feature/Compose modules, :core:mmslib and generated code stay outside the
//    gate — the whole-module class trees of gated modules are measured, but
//    :app whitelists only its non-UI packages.
//
// The gate is CI-only by user ruling (2026-12-04): `check` / `test` never depend
// on `jacocoUnitTestVerification`.
plugins {
    id("jacoco")
}

private val isAndroidApplication = plugins.hasPlugin("com.android.application")
private val isAndroidLibrary = plugins.hasPlugin("com.android.library")
private val isAndroid = isAndroidApplication || isAndroidLibrary
private val isAppModule = project.path == ":app"

// AGP only writes an execution data file when the debug build type enables unit
// test coverage. The DSL interface (not the legacy extension class) keeps this
// working for both application and library modules under AGP 9.
if (isAndroidLibrary) {
    extensions.configure<com.android.build.api.dsl.LibraryExtension> {
        buildTypes.getByName("debug").enableUnitTestCoverage = true
    }
}
if (isAndroidApplication) {
    extensions.configure<com.android.build.api.dsl.ApplicationExtension> {
        buildTypes.getByName("debug").enableUnitTestCoverage = true
    }
}

// Robolectric runs on the JVM with classes the agent cannot see a location for;
// includeNoLocationClasses/isIncludeNoLocationClasses is the documented fix.
tasks.withType<Test>().configureEach {
    extensions.configure<JacocoTaskExtension> {
        isIncludeNoLocationClasses = true
        excludes = listOf("jdk.internal.*")
    }
}

private val reportTaskName = "jacocoUnitTestReport"
private val verificationTaskName = "jacocoUnitTestVerification"
private val unitTestTaskName = if (isAndroid) "testDebugUnitTest" else "test"
private val executionDataPattern = if (isAndroid) {
    "outputs/unit_test_code_coverage/debugUnitTest/testDebugUnitTest.exec"
} else {
    "jacoco/test.exec"
}

// :app keeps the AOSP layout (sources at the repo root) plus module-local
// Kotlin sources (datamodel/receiver/util ports live in app/src/main/kotlin).
private val appSourceDirs = files(file("../src"), file("src/main/java"), file("src/main/kotlin"))
private val appIncludes = listOf(
    "**/com/android/messaging/datamodel/**",
    "**/com/android/messaging/receiver/**",
    "**/com/android/messaging/sms/**",
    "**/com/android/messaging/util/**",
)
private val sourceDirs = if (isAppModule) appSourceDirs else files("src/main/java", "src/main/kotlin")

// NOTE the `measured*` names: a script val called `includes`/`excludes` inside
// the `fileTree { }` lambda silently resolves to ConfigurableFileTree's own
// (empty) properties, making the whole whitelist/exclusion set a no-op.
private val measuredIncludes = if (isAppModule) appIncludes else listOf("**/*.class")

private val measuredExcludes = buildList {
    add("**/R.class")
    add("**/R$*.class")
    add("**/BuildConfig.class")
    // Hilt/KSP generated graph glue.
    add("**/*_Factory.class")
    add("**/*_HiltModules.class")
    add("**/*_HiltModules$*.class")
    add("**/Hilt_*.class")
    add("**/hilt_aggregated_deps/**")
    // Kotlin synthetic lambda classes (0..9, and nested forms) — same set as
    // GrapheneOS's getGeneratedSyntheticClassPatterns(). `\$` is a literal
    // dollar; without it `$index` interpolates the Int and the pattern becomes
    // `**/*0.class` (over-broad and not what was intended).
    for (index in 0..9) {
        add("**/*\$$index.class")
        add("**/*\$?\$$index.class")
        add("**/*\$??\$$index.class")
    }
}

private fun coverageClassDirectories() = if (isAndroid) {
    files(
        fileTree("build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes") {
            include(measuredIncludes)
            exclude(measuredExcludes)
        },
        fileTree("build/intermediates/javac/debug/compileDebugJavaWithJavac/classes") {
            include(measuredIncludes)
            exclude(measuredExcludes)
        },
    )
} else {
    files(
        fileTree("build/classes/kotlin/main") {
            include(measuredIncludes)
            exclude(measuredExcludes)
        },
        fileTree("build/classes/java/main") {
            include(measuredIncludes)
            exclude(measuredExcludes)
        },
    )
}

private fun coverageExecutionData() = fileTree(layout.buildDirectory) {
    include(executionDataPattern)
}

private fun JacocoReportBase.configureCoverageInputs() {
    classDirectories.setFrom(coverageClassDirectories())
    sourceDirectories.setFrom(sourceDirs)
    executionData.setFrom(coverageExecutionData())
}

private fun percentOrDefault(raw: String?, label: String): BigDecimal {
    val percent = raw?.toBigDecimalOrNull()
    check(percent == null || (percent >= BigDecimal.ZERO && percent <= BigDecimal("100"))) {
        "Coverage $label must be a percentage in 0..100: $raw"
    }
    return percent ?: BigDecimal.ZERO
}

private fun minimumCoverage(cliPropertyName: String, fileKey: String): BigDecimal {
    val cliPercent = percentOrDefault(project.findProperty(cliPropertyName)?.toString(), "-P$cliPropertyName")

    // Per-module floor: measured baseline - 2 percentage points (rounded down to
    // 0.1), ratcheted upward by hand. Kept next to the module so raising it is a
    // reviewable diff and a single global -P threshold cannot unfairly gate five
    // very different modules.
    val thresholdsFile = project.file("coverage-thresholds.properties")
    val filePercent = if (thresholdsFile.isFile) {
        val property = java.util.Properties().apply { thresholdsFile.inputStream().use { load(it) } }
            .getProperty(fileKey)
            ?.trim()
        percentOrDefault(property, "'$fileKey' in ${thresholdsFile.path}")
    } else {
        BigDecimal.ZERO
    }

    val percent = maxOf(cliPercent, filePercent)
    return percent.divide(BigDecimal("100"))
}

val coverageReport = tasks.register<JacocoReport>(reportTaskName) {
    group = "Reporting"
    description = "Generate the JaCoCo unit-test coverage report."
    dependsOn(unitTestTaskName)
    configureCoverageInputs()
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

val coverageVerification = tasks.register<JacocoCoverageVerification>(verificationTaskName) {
    group = "Verification"
    description = "Verify unit-test coverage against -PunitTestMinCoverage / -PunitTestMinBranchCoverage."
    dependsOn(coverageReport)
    configureCoverageInputs()
    violationRules {
        rule {
            element = "BUNDLE"
            limit {
                counter = "INSTRUCTION"
                value = "COVEREDRATIO"
                minimum = minimumCoverage("unitTestMinCoverage", "instruction")
            }
            limit {
                counter = "BRANCH"
                value = "COVEREDRATIO"
                minimum = minimumCoverage("unitTestMinBranchCoverage", "branch")
            }
        }
    }
}

// The root aggregate (registered in the root build script) discovers gated
// modules through this convention instead of a hardcoded project list.
rootProject.tasks.named(verificationTaskName) {
    dependsOn(coverageVerification)
}
