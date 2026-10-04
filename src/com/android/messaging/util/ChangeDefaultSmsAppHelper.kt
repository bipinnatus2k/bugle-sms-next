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

import android.app.Activity
import com.android.messaging.R

/**
 * S7b L3a 死面删除:warnOfMissingActionConditions/promptToChangeDefaultSmsApp/
 * ChangeSmsAppSettingRunnable 整体删除——全仓零调用方(旧 Compose 面的发送前
 * "设为默认短信应用?"拦截链随 L1 死亡;其唯一 ImeUtil.hideSoftInput 消费点随之消失,
 * ImeUtil 与 ImeDetectFrameLayout 同批清算)。保留面 = 改变默认短信应用结果回调
 * (SettingsAccess/ApplicationSettingsFragment launcher 两消费方)与
 * REQUEST_SET_DEFAULT_SMS_APP 常量。
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(handleChangeDefaultSmsResult 的通用 toast
 * 分支原样;runAfterMadeDefault 恒 null 的 Assert 守卫保留)。
 */
class ChangeDefaultSmsAppHelper {
    fun handleChangeDefaultSmsResult(
        requestCode: Int,
        resultCode: Int,
        runAfterMadeDefault: Runnable?
    ) {
        Assert.isTrue(runAfterMadeDefault == null)

        if (requestCode == REQUEST_SET_DEFAULT_SMS_APP) {
            if (resultCode == Activity.RESULT_OK) {
                // 旧 promptToChangeDefaultSmsApp 死面删除后 mRunAfterMadeDefault 恒为 null,
                // 走通用 toast 分支(旧代码的 null 容忍路径原样保留)。
                UiUtils.showToast(R.string.toast_after_setting_default_sms_app)
            }
        }
    }

    companion object {
        const val REQUEST_SET_DEFAULT_SMS_APP = 1
    }
}
