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

import android.os.Bundle

/**
 * Loader for carrier dependent configuration values
 *
 * S7b L3.3: Java -> Kotlin faithful port. Constants live in the companion object (Kotlin
 * callers use the interface name directly; const keeps the Java static-field shape).
 * Key strings and default values are byte-for-byte identical to the Java original -
 * the readers in MmsConfig / BugleCarrierConfigValuesLoader / :core:mms-protocol are the judges.
 */
interface CarrierConfigValuesLoader {
    /**
     * Get the carrier config values in a bundle
     *
     * @param subId the associated subscription ID for the carrier configuration
     * @return a bundle of all the values
     */
    fun get(subId: Int): Bundle

    // Configuration keys and default values

    companion object {
    /**
    * Get the carrier config values in a bundle
    *
    * @param subId the associated subscription ID for the carrier configuration
    * @return a bundle of all the values
    */
    /** Boolean value: if MMS is enabled */
    @JvmField val CONFIG_ENABLED_MMS: String = "enabledMMS"
    @JvmField val CONFIG_ENABLED_MMS_DEFAULT = true
    /**
    * Boolean value: if transaction ID should be appended to
    * the download URL of a single segment WAP push message
    */
    @JvmField val CONFIG_ENABLED_TRANS_ID: String = "enabledTransID"
    @JvmField val CONFIG_ENABLED_TRANS_ID_DEFAULT = false
    /**
    * Boolean value: if acknowledge or notify response to a download
    * should be sent to the WAP push message's download URL
    */
    @JvmField val CONFIG_ENABLED_NOTIFY_WAP_MMSC: String = "enabledNotifyWapMMSC"
    @JvmField val CONFIG_ENABLED_NOTIFY_WAP_MMSC_DEFAULT = false
    /**
    * Boolean value: if phone number alias can be used
    */
    @JvmField val CONFIG_ALIAS_ENABLED: String = "aliasEnabled"
    @JvmField val CONFIG_ALIAS_ENABLED_DEFAULT = false
    /**
    * Boolean value: if audio is allowed in attachment
    */
    @JvmField val CONFIG_ALLOW_ATTACH_AUDIO: String = "allowAttachAudio"
    @JvmField val CONFIG_ALLOW_ATTACH_AUDIO_DEFAULT = true
    /**
    * Boolean value: if true, long sms messages are always sent as multi-part sms
    * messages, with no checked limit on the number of segments. If false, then
    * as soon as the user types a message longer than a single segment (i.e. 140 chars),
    * the message will turn into and be sent as an mms message or separate,
    * independent SMS messages (dependent on CONFIG_SEND_MULTIPART_SMS_AS_SEPARATE_MESSAGES flag).
    * This feature exists for carriers that don't support multi-part sms.
    */
    @JvmField val CONFIG_ENABLE_MULTIPART_SMS: String = "enableMultipartSMS"
    @JvmField val CONFIG_ENABLE_MULTIPART_SMS_DEFAULT = true
    /**
    * Boolean value: if SMS delivery report is supported
    */
    @JvmField val CONFIG_ENABLE_SMS_DELIVERY_REPORTS: String = "enableSMSDeliveryReports"
    @JvmField val CONFIG_ENABLE_SMS_DELIVERY_REPORTS_DEFAULT = true
    /**
    * Boolean value: if group MMS is supported
    */
    @JvmField val CONFIG_ENABLE_GROUP_MMS: String = "enableGroupMms"
    @JvmField val CONFIG_ENABLE_GROUP_MMS_DEFAULT = true
    /**
    * Boolean value: if the content_disposition field of an MMS part should be parsed
    * Check wap-230-wsp-20010705-a.pdf, chapter 8.4.2.21. Most carriers support it except some.
    */
    @JvmField val CONFIG_SUPPORT_MMS_CONTENT_DISPOSITION: String = "supportMmsContentDisposition"
    @JvmField val CONFIG_SUPPORT_MMS_CONTENT_DISPOSITION_DEFAULT = true
    /**
    * Boolean value: if the sms app should support a link to the system settings
    * where amber alerts are configured.
    */
    @JvmField val CONFIG_CELL_BROADCAST_APP_LINKS: String = "config_cellBroadcastAppLinks"
    @JvmField val CONFIG_CELL_BROADCAST_APP_LINKS_DEFAULT = true
    /**
    * Boolean value: if multipart SMS should be sent as separate SMS messages
    */
    @JvmField val CONFIG_SEND_MULTIPART_SMS_AS_SEPARATE_MESSAGES: String = "sendMultipartSmsAsSeparateMessages"
    @JvmField val CONFIG_SEND_MULTIPART_SMS_AS_SEPARATE_MESSAGES_DEFAULT = false
    /**
    * Boolean value: if MMS read report is supported
    */
    @JvmField val CONFIG_ENABLE_MMS_READ_REPORTS: String = "enableMMSReadReports"
    @JvmField val CONFIG_ENABLE_MMS_READ_REPORTS_DEFAULT = false
    /**
    * Boolean value: if MMS delivery report is supported
    */
    @JvmField val CONFIG_ENABLE_MMS_DELIVERY_REPORTS: String = "enableMMSDeliveryReports"
    @JvmField val CONFIG_ENABLE_MMS_DELIVERY_REPORTS_DEFAULT = false
    /**
    * Boolean value: if "charset" value is supported in the "Content-Type" HTTP header
    */
    @JvmField val CONFIG_SUPPORT_HTTP_CHARSET_HEADER: String = "supportHttpCharsetHeader"
    @JvmField val CONFIG_SUPPORT_HTTP_CHARSET_HEADER_DEFAULT = false
    /**
    * Integer value: maximal MMS message size in bytes
    */
    @JvmField val CONFIG_MAX_MESSAGE_SIZE: String = "maxMessageSize"
    @JvmField val CONFIG_MAX_MESSAGE_SIZE_DEFAULT = 300 * 1024
    /**
    * Integer value: maximal MMS image height in pixels
    */
    @JvmField val CONFIG_MAX_IMAGE_HEIGHT: String = "maxImageHeight"
    @JvmField val CONFIG_MAX_IMAGE_HEIGHT_DEFAULT = 480
    /**
    * Integer value: maximal MMS image width in pixels
    */
    @JvmField val CONFIG_MAX_IMAGE_WIDTH: String = "maxImageWidth"
    @JvmField val CONFIG_MAX_IMAGE_WIDTH_DEFAULT = 640
    /**
    * Integer value: limit on recipient list of an MMS message
    */
    @JvmField val CONFIG_RECIPIENT_LIMIT: String = "recipientLimit"
    @JvmField val CONFIG_RECIPIENT_LIMIT_DEFAULT = Integer.MAX_VALUE
    /**
    * Integer value: HTTP socket timeout in milliseconds for MMS
    */
    @JvmField val CONFIG_HTTP_SOCKET_TIMEOUT: String = "httpSocketTimeout"
    @JvmField val CONFIG_HTTP_SOCKET_TIMEOUT_DEFAULT = 60 * 1000
    /**
    * Integer value: minimal number of characters of an alias
    */
    @JvmField val CONFIG_ALIAS_MIN_CHARS: String = "aliasMinChars"
    @JvmField val CONFIG_ALIAS_MIN_CHARS_DEFAULT = 2
    /**
    * Integer value: maximal number of characters of an alias
    */
    @JvmField val CONFIG_ALIAS_MAX_CHARS: String = "aliasMaxChars"
    @JvmField val CONFIG_ALIAS_MAX_CHARS_DEFAULT = 48
    /**
    * Integer value: the threshold of number of SMS parts when an multipart SMS will be
    * converted into an MMS, e.g. if this is "4", when an multipart SMS message has 5
    * parts, then it will be sent as MMS message instead. "-1" indicates no such conversion
    * can happen.
    */
    @JvmField val CONFIG_SMS_TO_MMS_TEXT_THRESHOLD: String = "smsToMmsTextThreshold"
    @JvmField val CONFIG_SMS_TO_MMS_TEXT_THRESHOLD_DEFAULT = -1
    /**
    * Integer value: the threshold of SMS length when it will be converted into an MMS.
    * "-1" indicates no such conversion can happen.
    */
    @JvmField val CONFIG_SMS_TO_MMS_TEXT_LENGTH_THRESHOLD: String = "smsToMmsTextLengthThreshold"
    @JvmField val CONFIG_SMS_TO_MMS_TEXT_LENGTH_THRESHOLD_DEFAULT = -1
    /**
    * Integer value: maximal length in bytes of SMS message
    */
    @JvmField val CONFIG_MAX_MESSAGE_TEXT_SIZE: String = "maxMessageTextSize"
    @JvmField val CONFIG_MAX_MESSAGE_TEXT_SIZE_DEFAULT = -1
    /**
    * Integer value: maximum number of characters allowed for mms subject
    */
    @JvmField val CONFIG_MAX_SUBJECT_LENGTH: String = "maxSubjectLength"
    @JvmField val CONFIG_MAX_SUBJECT_LENGTH_DEFAULT = 40
    /**
    * String value: name for the user agent profile HTTP header
    */
    @JvmField val CONFIG_UA_PROF_TAG_NAME: String = "uaProfTagName"
    @JvmField val CONFIG_UA_PROF_TAG_NAME_DEFAULT: String = "x-wap-profile"
    /**
    * String value: additional HTTP headers for MMS HTTP requests.
    * The format is
    * header_1:header_value_1|header_2:header_value_2|...
    * Each value can contain macros.
    */
    @JvmField val CONFIG_HTTP_PARAMS: String = "httpParams"
    @JvmField val CONFIG_HTTP_PARAMS_DEFAULT: String? = null
    /**
    * String value: number of email gateway
    */
    @JvmField val CONFIG_EMAIL_GATEWAY_NUMBER: String = "emailGatewayNumber"
    @JvmField val CONFIG_EMAIL_GATEWAY_NUMBER_DEFAULT: String? = null
    /**
    * String value: suffix for the NAI HTTP header value, e.g. ":pcs"
    * (NAI is used as authentication in HTTP headers for some carriers)
    */
    @JvmField val CONFIG_NAI_SUFFIX: String = "naiSuffix"
    @JvmField val CONFIG_NAI_SUFFIX_DEFAULT: String? = null
    /**
    * String value: Url for user agent profile
    */
    @JvmField val CONFIG_UA_PROF_URL: String = "uaProfUrl"
    @JvmField val CONFIG_UA_PROF_URL_DEFAULT: String? = null
    /**
    * String value: user agent
    */
    @JvmField val CONFIG_USER_AGENT: String = "userAgent"
    @JvmField val CONFIG_USER_AGENT_DEFAULT: String? = null
    }
}
