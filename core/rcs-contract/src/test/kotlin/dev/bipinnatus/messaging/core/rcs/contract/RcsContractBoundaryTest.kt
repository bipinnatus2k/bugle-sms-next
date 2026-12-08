package dev.bipinnatus.messaging.core.rcs.contract

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Distribution gates for the contract module. These read the module's build files on
 * disk (Gradle's unit-test working directory is the module directory) because neither
 * rule is expressible against compiled classes:
 *
 * - the module must stay free of project dependencies (only android + parcelize), so it
 *   can be consumed by both APKs without dragging a business module across the seam;
 * - the R8 keep rules must stay wired as consumer rules; an unwired file would leave the
 *   layout reflection dead in a minified build.
 */
class RcsContractBoundaryTest {

    @Test
    fun contractModule_hasNoProjectDependencies() {
        val buildFile = File("build.gradle.kts").readText()
        assertTrue(
            "core:rcs-contract must depend only on android + parcelize, but declares " +
                buildFile.substringAfter("dependencies {").substringBeforeLast("}"),
            !buildFile.contains("project("),
        )
    }

    @Test
    fun keepRules_areWiredAsConsumerRulesAndCoverTheWireSurface() {
        val buildFile = File("build.gradle.kts").readText()
        assertTrue(
            "consumerProguardFiles(\"proguard-rules.pro\") missing from defaultConfig",
            buildFile.contains("consumerProguardFiles(\"proguard-rules.pro\")"),
        )

        val rules = File("proguard-rules.pro").readText()
        assertTrue(
            "keep rules must retain the whole contract package",
            rules.contains("-keep class dev.bipinnatus.messaging.core.rcs.contract.**"),
        )
        assertTrue("keep rules must retain TRANSACTION_*", rules.contains("TRANSACTION_*"))
        assertTrue("keep rules must retain Parcelable CREATOR", rules.contains("CREATOR"))
    }
}
