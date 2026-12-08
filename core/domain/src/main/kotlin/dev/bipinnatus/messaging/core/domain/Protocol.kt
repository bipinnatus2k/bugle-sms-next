package dev.bipinnatus.messaging.core.domain

/**
 * 消息承载协议:短信(SMS)、彩信(MMS)、彩信通知(MMS_PUSH_NOTIFICATION,告知"有彩信待取"
 * 的 WAP Push 通知 PDU)与 RCS。
 *
 * 与旧常量 `MessageData.PROTOCOL_*` 1:1 对应,数值即旧库 `messages` 表 `message_protocol` 列
 * 的取值;旧码以**字面量**写入(本模块禁止任何 Android 依赖),来源:
 * `src/com/android/messaging/datamodel/data/MessageData.java` 115-118 行。
 */
private const val LEGACY_RCS = 3

enum class Protocol(val legacyValue: Int) {
    /** 短信。旧 `PROTOCOL_SMS = 0`(MessageData.java:116)。 */
    SMS(0),

    /** 彩信。旧 `PROTOCOL_MMS = 1`(MessageData.java:117)。 */
    MMS(1),

    /** 彩信 WAP Push 通知。旧 `PROTOCOL_MMS_PUSH_NOTIFICATION = 2`(MessageData.java:118)。 */
    MMS_PUSH_NOTIFICATION(2),

    /**
     * RCS(u12)。旧库没有该协议;取下一个自由旧码 **3**(`LEGACY_RCS`),沿用"数值即
     * `message_protocol` 列值"的 1:1 惯例(旧读取方看到 3 只会当作未知协议,与草稿 -1
     * 同类的容错面)。
     */
    RCS(LEGACY_RCS),
    ;

    /**
     * 旧库 `messages.message_protocol` / 旧常量 `MessageData.PROTOCOL_*` 的数值(1:1,恒等映射)。
     */
    fun toLegacyValue(): Int = legacyValue

    companion object {
        /**
         * 按旧码反查协议。未知值返回 null,不抛异常。
         *
         * 注意:旧实现另有 `PROTOCOL_UNKNOWN = -1`(MessageData.java:115),草稿即以该值入库
         * (MessageData.java:219 createDraftMessage);-1 不属于本枚举,反查返回 null。
         */
        fun fromLegacyValue(legacyValue: Int): Protocol? =
            entries.firstOrNull { it.legacyValue == legacyValue }
    }
}
