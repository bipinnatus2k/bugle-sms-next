package dev.bipinnatus.messaging.core.mmsprotocol.config

/**
 * Carrier config 键与默认值的完整收编(phase-4 Z1)。逐条镜像
 * android.support.v7.mms.CarrierConfigValuesLoader 的常量面(CarrierConfigValuesLoader.java:36-208)
 * —— 键名/类型/默认值零漂移;旧接口位于 :app 源集(:core:mms-protocol 不可依赖),
 * 故按"资产收编"形式移植,键名字符串与默认值逐行对照原文件。
 *
 * 类型约定与旧 BugleCarrierConfigValuesLoader.KEY_TYPE_* 一致(int/bool/string,
 * BugleCarrierConfigValuesLoader.java:42-44),供 ApnsXmlProcessor 解析 mms_config.xml
 * 的标签名使用。
 */
object MmsConfigKeys {
    // ---- key types (BugleCarrierConfigValuesLoader.java:42-44) ----
    const val KEY_TYPE_INT: String = "int"
    const val KEY_TYPE_BOOL: String = "bool"
    const val KEY_TYPE_STRING: String = "string"

    /** Boolean value: if MMS is enabled (:36-38). */
    const val CONFIG_ENABLED_MMS: String = "enabledMMS"
    const val CONFIG_ENABLED_MMS_DEFAULT: Boolean = true

    /** Boolean: append transaction id to download URL of single segment WAP push (:39-44). */
    const val CONFIG_ENABLED_TRANS_ID: String = "enabledTransID"
    const val CONFIG_ENABLED_TRANS_ID_DEFAULT: Boolean = false

    /** Boolean: send notify response / acknowledge to the WAP push download URL (:45-50). */
    const val CONFIG_ENABLED_NOTIFY_WAP_MMSC: String = "enabledNotifyWapMMSC"
    const val CONFIG_ENABLED_NOTIFY_WAP_MMSC_DEFAULT: Boolean = false

    /** Boolean: phone number alias enabled (:51-55). */
    const val CONFIG_ALIAS_ENABLED: String = "aliasEnabled"
    const val CONFIG_ALIAS_ENABLED_DEFAULT: Boolean = false

    /** Boolean: audio allowed in attachment (:56-60). */
    const val CONFIG_ALLOW_ATTACH_AUDIO: String = "allowAttachAudio"
    const val CONFIG_ALLOW_ATTACH_AUDIO_DEFAULT: Boolean = true

    /** Boolean: long SMS always sent as multi-part (:61-69). */
    const val CONFIG_ENABLE_MULTIPART_SMS: String = "enableMultipartSMS"
    const val CONFIG_ENABLE_MULTIPART_SMS_DEFAULT: Boolean = true

    /** Boolean: SMS delivery report supported (:70-75). */
    const val CONFIG_ENABLE_SMS_DELIVERY_REPORTS: String = "enableSMSDeliveryReports"
    const val CONFIG_ENABLE_SMS_DELIVERY_REPORTS_DEFAULT: Boolean = true

    /** Boolean: group MMS supported (:76-80). */
    const val CONFIG_ENABLE_GROUP_MMS: String = "enableGroupMms"
    const val CONFIG_ENABLE_GROUP_MMS_DEFAULT: Boolean = true

    /** Boolean: parse content_disposition field of MMS part (:81-87). */
    const val CONFIG_SUPPORT_MMS_CONTENT_DISPOSITION: String = "supportMmsContentDisposition"
    const val CONFIG_SUPPORT_MMS_CONTENT_DISPOSITION_DEFAULT: Boolean = true

    /** Boolean: cell broadcast settings link (:88-93). */
    const val CONFIG_CELL_BROADCAST_APP_LINKS: String = "config_cellBroadcastAppLinks"
    const val CONFIG_CELL_BROADCAST_APP_LINKS_DEFAULT: Boolean = true

    /** Boolean: multipart SMS sent as separate messages (:94-99). */
    const val CONFIG_SEND_MULTIPART_SMS_AS_SEPARATE_MESSAGES: String =
        "sendMultipartSmsAsSeparateMessages"
    const val CONFIG_SEND_MULTIPART_SMS_AS_SEPARATE_MESSAGES_DEFAULT: Boolean = false

    /** Boolean: MMS read report supported (:100-104). */
    const val CONFIG_ENABLE_MMS_READ_REPORTS: String = "enableMMSReadReports"
    const val CONFIG_ENABLE_MMS_READ_REPORTS_DEFAULT: Boolean = false

    /** Boolean: MMS delivery report supported (:105-109). */
    const val CONFIG_ENABLE_MMS_DELIVERY_REPORTS: String = "enableMMSDeliveryReports"
    const val CONFIG_ENABLE_MMS_DELIVERY_REPORTS_DEFAULT: Boolean = false

    /** Boolean: "charset" in Content-Type HTTP header (:110-114). */
    const val CONFIG_SUPPORT_HTTP_CHARSET_HEADER: String = "supportHttpCharsetHeader"
    const val CONFIG_SUPPORT_HTTP_CHARSET_HEADER_DEFAULT: Boolean = false

    /** Int: maximal MMS message size in bytes (:115-119). */
    const val CONFIG_MAX_MESSAGE_SIZE: String = "maxMessageSize"
    const val CONFIG_MAX_MESSAGE_SIZE_DEFAULT: Int = 300 * 1024

    /** Int: maximal MMS image height in pixels (:120-124). */
    const val CONFIG_MAX_IMAGE_HEIGHT: String = "maxImageHeight"
    const val CONFIG_MAX_IMAGE_HEIGHT_DEFAULT: Int = 480

    /** Int: maximal MMS image width in pixels (:125-129). */
    const val CONFIG_MAX_IMAGE_WIDTH: String = "maxImageWidth"
    const val CONFIG_MAX_IMAGE_WIDTH_DEFAULT: Int = 640

    /** Int: recipient list limit (:130-134). */
    const val CONFIG_RECIPIENT_LIMIT: String = "recipientLimit"
    const val CONFIG_RECIPIENT_LIMIT_DEFAULT: Int = Int.MAX_VALUE

    /** Int: HTTP socket timeout in ms (:135-139). */
    const val CONFIG_HTTP_SOCKET_TIMEOUT: String = "httpSocketTimeout"
    const val CONFIG_HTTP_SOCKET_TIMEOUT_DEFAULT: Int = 60 * 1000

    /** Int: alias min chars (:140-144). */
    const val CONFIG_ALIAS_MIN_CHARS: String = "aliasMinChars"
    const val CONFIG_ALIAS_MIN_CHARS_DEFAULT: Int = 2

    /** Int: alias max chars (:145-149). */
    const val CONFIG_ALIAS_MAX_CHARS: String = "aliasMaxChars"
    const val CONFIG_ALIAS_MAX_CHARS_DEFAULT: Int = 48

    /** Int: SMS-part-count threshold for MMS conversion (:150-157). */
    const val CONFIG_SMS_TO_MMS_TEXT_THRESHOLD: String = "smsToMmsTextThreshold"
    const val CONFIG_SMS_TO_MMS_TEXT_THRESHOLD_DEFAULT: Int = -1

    /** Int: SMS-length threshold for MMS conversion (:158-164). */
    const val CONFIG_SMS_TO_MMS_TEXT_LENGTH_THRESHOLD: String = "smsToMmsTextLengthThreshold"
    const val CONFIG_SMS_TO_MMS_TEXT_LENGTH_THRESHOLD_DEFAULT: Int = -1

    /** Int: maximal SMS text length in bytes (:165-169). */
    const val CONFIG_MAX_MESSAGE_TEXT_SIZE: String = "maxMessageTextSize"
    const val CONFIG_MAX_MESSAGE_TEXT_SIZE_DEFAULT: Int = -1

    /** Int: max subject length (:170-174). */
    const val CONFIG_MAX_SUBJECT_LENGTH: String = "maxSubjectLength"
    const val CONFIG_MAX_SUBJECT_LENGTH_DEFAULT: Int = 40

    /** String: UA profile header name (:175-179). */
    const val CONFIG_UA_PROF_TAG_NAME: String = "uaProfTagName"
    const val CONFIG_UA_PROF_TAG_NAME_DEFAULT: String = "x-wap-profile"

    /** String: extra HTTP headers "h1:v1|h2:v2|...", values may contain macros (:180-187). */
    const val CONFIG_HTTP_PARAMS: String = "httpParams"
    val CONFIG_HTTP_PARAMS_DEFAULT: String? = null

    /** String: email gateway number (:188-192). */
    const val CONFIG_EMAIL_GATEWAY_NUMBER: String = "emailGatewayNumber"
    val CONFIG_EMAIL_GATEWAY_NUMBER_DEFAULT: String? = null

    /** String: NAI header suffix, e.g. ":pcs" (:193-198). */
    const val CONFIG_NAI_SUFFIX: String = "naiSuffix"
    val CONFIG_NAI_SUFFIX_DEFAULT: String? = null

    /** String: UA profile URL (:199-203). */
    const val CONFIG_UA_PROF_URL: String = "uaProfUrl"
    val CONFIG_UA_PROF_URL_DEFAULT: String? = null

    /** String: user agent (:204-208). */
    const val CONFIG_USER_AGENT: String = "userAgent"
    val CONFIG_USER_AGENT_DEFAULT: String? = null
}
