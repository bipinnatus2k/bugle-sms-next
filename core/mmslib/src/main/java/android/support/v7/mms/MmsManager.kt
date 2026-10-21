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

package android.support.v7.mms

/**
 * The public interface of MMS library
 *
 * S7b L3a 任务C 收缩:本类活面只剩 [DEFAULT_SUB_ID] 常量(ParticipantData.
 * DEFAULT_SELF_SUB_ID 的来源)。sendMultimediaMessage/downloadMultimediaMessage
 * (平台 SmsManager 直发路径,PlatformMmsTransport 逐语句移植)、三个 loader 注册行
 * (setCarrierConfigValuesLoader/setApnSettingsLoader/setUserAgentInfoLoader,
 * BugleApplication.initMmsLib 于 L3a B2 删)与 getConfigOverrides/computeOverrides
 * 全链的调用方均已为零,随 Utils/ApnSettingsLoader 一并删除;UA/configOverrides 的
 * 在岗实现见 :core:mms-protocol(LegacyMmsModule.computeOverridesLocked 移植 +
 * PlatformMmsTransport 的平台等价物),configOverrides 常量面在
 * CarrierConfigValuesLoader/UserAgentInfoLoader(仍在岗,见各自文件)。
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移。
 */
class MmsManager {
    companion object {
        /**
         * Default subscription ID
         */
        const val DEFAULT_SUB_ID = -1
    }
}
