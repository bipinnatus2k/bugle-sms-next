/*
 * Copyright (C) 2015 The Android Open Source Project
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
package com.android.messaging.datamodel

import android.content.Context
import android.database.sqlite.SQLiteDatabase

import com.android.messaging.Factory
import com.android.messaging.util.Assert
import com.android.messaging.util.LogUtil

/**
 * S7b L3.3: Java -> Kotlin 忠实搬移(升级路径自 Y1 起不可达,契约保留)。
 */
class DatabaseUpgradeHelper {
    fun doOnUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        Assert.isTrue(newVersion >= oldVersion)
        if (oldVersion == newVersion) {
            return
        }

        LogUtil.i(TAG, "Database upgrade started from version $oldVersion to $newVersion")
        try {
            doUpgradeWithExceptions(db, oldVersion, newVersion)
            LogUtil.i(TAG, "Finished database upgrade")
        } catch (ex: Exception) {
            LogUtil.e(TAG, "Failed to perform db upgrade from version " +
                    oldVersion + " to version " + newVersion, ex)
            DatabaseHelper.rebuildTables(db)
        }
    }

    @Throws(Exception::class)
    fun doUpgradeWithExceptions(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        var currentVersion = oldVersion
        if (currentVersion < 2) {
            currentVersion = upgradeToVersion2(db)
        }
        // Rebuild all the views
        val context: Context = Factory.get().applicationContext
        DatabaseHelper.dropAllViews(db)
        DatabaseHelper.rebuildAllViews(DatabaseWrapper(context, db))
        // Finally, check if we have arrived at the final version.
        checkAndUpdateVersionAtReleaseEnd(currentVersion, Integer.MAX_VALUE, newVersion)
    }

    private fun upgradeToVersion2(db: SQLiteDatabase): Int {
        db.execSQL("ALTER TABLE " + DatabaseHelper.CONVERSATIONS_TABLE + " ADD COLUMN " +
                DatabaseHelper.ConversationColumns.IS_ENTERPRISE + " INT DEFAULT(0)")
        LogUtil.i(TAG, "Ugraded database to version 2")
        return 2
    }

    /**
     * Checks db version correctness at the end of each milestone release. If target database
     * version lies beyond the version range that the current release may handle, we snap the
     * current version to the end of the release, so that we may go on to the next release' upgrade
     * path. Otherwise, if target version is within reach of the current release, but we are not
     * at the target version, then throw an exception to force a table rebuild.
     */
    @Throws(Exception::class)
    private fun checkAndUpdateVersionAtReleaseEnd(currentVersion: Int,
        maxVersionForRelease: Int, targetVersion: Int): Int {
        if (maxVersionForRelease < targetVersion) {
            // Target version is beyond the current release. Snap to max version for the
            // current release so we can go on to the upgrade path for the next release.
            return maxVersionForRelease
        }

        // If we are here, this means the current release' upgrade handler should upgrade to
        // target version...
        if (currentVersion != targetVersion) {
            // No more upgrade handlers. So we can't possibly upgrade to the final version.
            throw Exception("Missing upgrade handler from version " +
                    currentVersion + " to version " + targetVersion)
        }
        // Upgrade succeeded.
        return targetVersion
    }

    fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        DatabaseHelper.rebuildTables(db)
        LogUtil.e(TAG, "Database downgrade requested for version " +
                oldVersion + " version " + newVersion + ", forcing db rebuild!")
    }

    companion object {
        private val TAG = LogUtil.BUGLE_DATABASE_TAG
    }
}
