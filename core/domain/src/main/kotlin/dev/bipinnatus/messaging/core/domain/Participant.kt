package dev.bipinnatus.messaging.core.domain

/**
 * 参与者(Participant):会话中的一个对话方——联系人、陌生号码,或本机自己(Self)。
 *
 * Phase 1 骨架:字段取自旧 `ParticipantData`
 * (`src/com/android/messaging/datamodel/data/ParticipantData.java`,下称 ParticipantData.java)
 * 的内存字段(108-123 行)与 `participants` 表列(DatabaseHelper.ParticipantColumns,
 * 列名以 KDoc 标注)。sim_slot_id、send/contact_destination、first_name、profile_photo_uri、
 * lookup_key、subscription_color/name、is_email_address 等留待后续票按需补充。
 *
 * @property id                   参与者标识。旧 `mParticipantId`(ParticipantData.java:108)/
 *                                列 `participants._id`。
 * @property normalizedDestination 规范化地址(E.164 形态,屏蔽/匹配一律用它)。
 *                                旧 `mNormalizedDestination`(:111)/ 列 `normalized_destination`。
 * @property displayDestination   展示用地址。旧 `mDisplayDestination`(:113)/ 列 `display_destination`。
 * @property contactId            关联的联系人记录标识;null 表示尚未解析或无联系人。
 *                                旧 `mContactId`(:118)/ 列 `contact_id`;旧哨兵
 *                                PARTICIPANT_CONTACT_ID_NOT_RESOLVED = -1、NOT_FOUND = -2
 *                                (ParticipantData.java:60-61,isContactIdResolved :507-509),
 *                                此处以 null 统一表达,见迁移报告存疑点。
 * @property fullName             联系人全名。旧 `mFullName`(:115)/ 列 `full_name`。
 * @property subscriptionId       订阅标识(subId;见 CONTEXT.md"Subscription"):自身参与者为对应
 *                                SIM 的 subId,非自身参与者无订阅。旧 `mSubId`(:109)/ 列 `sub_id`;
 *                                旧以哨兵值区分(OTHER_THAN_SELF_SUB_ID = DEFAULT_SELF_SUB_ID - 1,
 *                                ParticipantData.java:51-54,isSelf :499-501),本骨架保留原始 Int,
 *                                见迁移报告存疑点。
 * @property blocked              是否被屏蔽。旧 `mBlocked`(:123,mBlocked 判定 :511-513)/
 *                                列 `blocked`(0/1)。
 * @property sendDestination      发送用地址(格式化号码)。旧 `mSendDestination`(:112)/
 *                                列 `send_destination`(S7a P3/P4 参与者行补齐:行展示名/
 *                                号码的取数锚 ParticipantListItemData.java:46-52)。
 * @property profilePhotoUri      联系人照片 URI。旧 `mProfilePhotoUri`(:110)/
 *                                列 `profile_photo_uri`(参与者行头像;S7a P4)。
 * @property subscriptionName     订阅显示名(self 行;ParticipantRefresh 从
 *                                SubscriptionInfo.displayName 写入 participants
 *                                .subscription_name;S7a.5 P-C 气泡卡号/详情 SIM 行)。
 */
data class Participant(
    val id: String,
    val normalizedDestination: String,
    val displayDestination: String? = null,
    val contactId: Long? = null,
    val fullName: String? = null,
    val subscriptionId: Int,
    val blocked: Boolean = false,
    val sendDestination: String? = null,
    val profilePhotoUri: String? = null,
    val subscriptionName: String? = null,
)
