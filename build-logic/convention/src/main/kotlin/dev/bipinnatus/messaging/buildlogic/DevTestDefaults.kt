package dev.bipinnatus.messaging.buildlogic

import org.gradle.api.tasks.testing.Test

/**
 * Robolectric unit-test defaults shared by messaging.android.application and
 * messaging.android.library (single-sourced here; the two conventions used to
 * carry verbatim copies).
 *
 * The path overrides are Windows-only on purpose: they keep Robolectric's temp
 * dir / user.home / android-all cache off the (historically full) C: drive, but
 * on Linux CI a non-existent `robolectric.dependency.dir` makes the run fail
 * before the first assertion.
 */
fun configureRobolectricUnitTestDefaults(test: Test) {
    test.maxHeapSize = "2g"
    if (System.getProperty("os.name").lowercase().contains("win")) {
        test.jvmArgs(
            "-Djava.io.tmpdir=D:/Android/gradle-home/tmp",
            "-Duser.home=D:/Android/gradle-home/test-user-home",
            "-Drobolectric.dependency.dir=D:/Android/gradle-home/robolectric-deps",
        )
    }
}
