/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.messaging.util

import android.os.Looper

object Assert {
    annotation class RunsOnMainThread
    annotation class DoesNotRunOnMainThread
    annotation class RunsOnAnyThread

    private const val TEST_THREAD_SUBSTRING = "test"

    private var sIsEngBuild = false
    private var sShouldCrash = false

    // The proguard rules will strip this method out on user/userdebug builds.
    // If you change the method signature you MUST edit proguard-release.flags.
    private fun setIfEngBuild() {
        sShouldCrash = true
        sIsEngBuild = true
    }

    // Static initializer block to find out if we're running an eng or
    // release build.
    init {
        setIfEngBuild()
    }

    /**
     * Halt execution if this isn't the case.
     */
    @JvmStatic
    fun isTrue(condition: Boolean) {
        if (!condition) {
            fail("Expected condition to be true", false)
        }
    }

    /**
     * Halt execution if this isn't the case.
     */
    @JvmStatic
    fun isFalse(condition: Boolean) {
        if (condition) {
            fail("Expected condition to be false", false)
        }
    }

    @JvmStatic
    fun equals(expected: Int, actual: Int) {
        if (expected != actual) {
            fail("Expected $expected but got $actual", false)
        }
    }

    @JvmStatic
    fun equals(expected: Long, actual: Long) {
        if (expected != actual) {
            fail("Expected $expected but got $actual", false)
        }
    }

    @JvmStatic
    fun equals(expected: Any?, actual: Any?) {
        if (expected !== actual &&
            (expected == null || actual == null || expected != actual)
        ) {
            fail("Expected $expected but got $actual", false)
        }
    }

    @JvmStatic
    fun inRange(
        `val`: Int, rangeMinInclusive: Int, rangeMaxInclusive: Int
    ) {
        if (`val` < rangeMinInclusive || `val` > rangeMaxInclusive) {
            fail(
                "Expected value in range [$rangeMinInclusive, " +
                    "$rangeMaxInclusive], but was $`val`", false
            )
        }
    }

    @JvmStatic
    fun inRange(
        `val`: Long, rangeMinInclusive: Long, rangeMaxInclusive: Long
    ) {
        if (`val` < rangeMinInclusive || `val` > rangeMaxInclusive) {
            fail(
                "Expected value in range [$rangeMinInclusive, " +
                    "$rangeMaxInclusive], but was $`val`", false
            )
        }
    }

    @JvmStatic
    fun isMainThread() {
        if (Looper.myLooper() != Looper.getMainLooper() &&
            !Thread.currentThread().name.contains(TEST_THREAD_SUBSTRING)
        ) {
            fail("Expected to run on main thread", false)
        }
    }

    @JvmStatic
    fun isNotMainThread() {
        if (Looper.myLooper() == Looper.getMainLooper() &&
            !Thread.currentThread().name.contains(TEST_THREAD_SUBSTRING)
        ) {
            fail("Not expected to run on main thread", false)
        }
    }

    /**
     * Halt execution if the value passed in is not null
     * @param obj The object to check
     */
    @JvmStatic
    fun isNull(obj: Any?) {
        if (obj != null) {
            fail("Expected object to be null", false)
        }
    }

    /**
     * Halt execution if the value passed in is not null
     * @param obj The object to check
     * @param failureMessage message to print when halting execution
     */
    @JvmStatic
    fun isNull(obj: Any?, failureMessage: String) {
        if (obj != null) {
            fail(failureMessage, false)
        }
    }

    /**
     * Halt execution if the value passed in is null
     * @param obj The object to check
     */
    @JvmStatic
    fun notNull(obj: Any?) {
        if (obj == null) {
            fail("Expected value to be non-null", false)
        }
    }

    @JvmStatic
    fun fail(message: String) {
        fail("Assert.fail() called: $message", false)
    }

    private fun fail(message: String, crashRelease: Boolean) {
        LogUtil.e(LogUtil.BUGLE_TAG, message)
        if (crashRelease || sShouldCrash) {
            throw AssertionError(message)
        } else {
            // Find the method whose assertion failed. We're using a depth of 2, because all public
            // Assert methods delegate to this one (see javadoc on getCaller() for details).
            val caller = DebugUtils.getCaller(2)
            // This log message can be de-obfuscated by the Proguard retrace tool, just like a
            // full stack trace from a crash.
            if (caller != null) {
                LogUtil.e(LogUtil.BUGLE_TAG, "\tat $caller")
            }
        }
    }
}
