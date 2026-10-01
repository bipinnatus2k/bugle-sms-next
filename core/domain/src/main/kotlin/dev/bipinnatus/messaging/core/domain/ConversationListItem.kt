package dev.bipinnatus.messaging.core.domain

/**
 * 会话列表项(ConversationListItem):会话列表 UI 的行模型(phase-5 U1 新增)。
 *
 * **为什么不是扩展 [Conversation]**:[Conversation] 是 X3 的会话聚合最小面(8 列),被
 * 消息流/草稿读路径共用;而列表行需要 `conversation_list_view` 投影的**全部 27 列**语义
 * (草稿片段/草稿预览/错误徽标/发件人前缀/参与者元数据…),字段膨胀会污染聚合的读面。
 * 旧码同一分层:列表绑定 [ConversationListItemData] 而非 `ConversationData`
 * (`src/com/android/messaging/datamodel/data/ConversationListItemData.java`,下称
 * ConversationListItemData.java)。本类即它的领域化:每个属性对应旧 bind 的一列
 * (行号逐条标注),派生属性复刻旧 getter。
 *
 * **取值约定(与旧 cursor 绑定逐条对齐)**:可空列按旧 `cursor.getXxx` 的 NULL 兜底
 * (getInt→0 / getLong→0 / getString→null);布尔列 = `getInt(...) == 1`。
 */
data class ConversationListItem(
    /** 会话标识。旧 `mConversationId`(bind :78)/ 列 `conversations._id`。 */
    val id: String,
    /** 会话显示名(旧 `mName`,bind :79)/ 列 `name`(1:1 会话由 upsert 时算好落库)。 */
    val name: String? = null,
    /** 会话头像地址串(旧 `mIcon`,bind :80)/ 列 `icon`。 */
    val icon: String? = null,
    /** 最新一条消息摘要(旧 `mSnippetText`,bind :81)/ 列 `snippet_text`。 */
    val snippetText: String? = null,
    /** 列表排序时刻(毫秒)。旧 `mTimestamp`(bind :82)/ 列 `sort_timestamp`。 */
    val timestamp: Long = 0L,
    /** 最新消息已读位(旧 `mIsRead`,bind :83)/ 列 `read`(视图对 messages 的 JOIN 投影)。 */
    val isRead: Boolean = false,
    /** 最新消息附件预览地址(旧 `mPreviewUri`,bind :84-85,空串视作 null)/ 列 `preview_uri`。 */
    val previewUri: String? = null,
    /** 预览附件 MIME(旧 `mPreviewContentType`,bind :86)。 */
    val previewContentType: String? = null,
    /** 1:1 会话对方联系人 id,群聊为 -1。旧 `mParticipantContactId`(bind :87,cursor.getLong 的
     *  NULL→0 兜底照旧)/ 列 `participant_contact_id`。 */
    val participantContactId: Long = 0L,
    /** 对方联系人 lookup key(旧 `mParticipantLookupKey`,bind :88)。"非空 = 已在通讯录"。 */
    val participantLookupKey: String? = null,
    /** 1:1 会话对方的规范号码,群聊为 null(旧 `mOtherParticipantNormalizedDestination`,bind :89-90)。 */
    val otherParticipantNormalizedDestination: String? = null,
    /** 会话当前订阅身份(旧 `mSelfId`,bind :91)/ 列 `current_self_id`。 */
    val selfId: String? = null,
    /** 参与者数(不含 self)。旧 `mParticipantCount`(bind :92)。 */
    val participantCount: Int = 0,
    /** 摘要是否含邮箱地址(旧 `mIncludeEmailAddress`,bind :93)。 */
    val includeEmailAddress: Boolean = false,
    /** 最新消息的 bugle 状态原值(旧 `mMessageStatus`,bind :94)。派生判定见 [isFailed]。 */
    val messageStatus: Int = 0,
    /** 最新消息的 telephony 原始状态(旧 `mMessageRawTelephonyStatus`,bind :95)。 */
    val messageRawTelephonyStatus: Int = 0,
    /** 是否有未发送草稿(旧 `mShowDraft`,bind :97)。为真时列表以草稿内容替换摘要/预览
     *  (旧 ConversationListItemView.java:97-106/237-238 的取数分支)。 */
    val showDraft: Boolean = false,
    /** 草稿附件预览地址(旧 `mDraftPreviewUri`,bind :98-100)。 */
    val draftPreviewUri: String? = null,
    /** 草稿附件 MIME(旧 `mDraftPreviewContentType`,bind :101)。 */
    val draftPreviewContentType: String? = null,
    /** 草稿片段(旧 `mDraftSnippetText`,bind :102)。 */
    val draftSnippetText: String? = null,
    /** 草稿彩信主题(旧 `mDraftSubject`,bind :103)。 */
    val draftSubject: String? = null,
    /** 是否已归档(旧 `mIsArchived`,bind :112)。 */
    val archived: Boolean = false,
    /** 最新消息彩信主题(旧 `mSubject`,bind :113)。 */
    val subject: String? = null,
    /** 摘要发件人名字(旧 `mSnippetSenderFirstName`,bind :114)。 */
    val snippetSenderFirstName: String? = null,
    /** 摘要发件人显示号码(旧 `mSnippetSenderDisplayDestination`,bind :115-116)。 */
    val snippetSenderDisplayDestination: String? = null,
    /** 是否企业会话(旧 `mIsEnterprise`,bind :117)。 */
    val isEnterprise: Boolean = false,
) {

    /**
     * 是否群聊。旧判定:`participantCount > 1`(getIsGroup,ConversationListItemData.java:188-191,
     * 注释明言 count 不含 self,故">1 才是群")。
     */
    val isGroup: Boolean
        get() = participantCount > 1

    /**
     * 摘要发件人显示名:优先名,退号码。旧 getSnippetSenderName
     * (ConversationListItemData.java:251-256,TextUtils.isEmpty 判定)。
     */
    val snippetSenderName: String?
        get() = snippetSenderFirstName?.takeIf { it.isNotEmpty() }
            ?: snippetSenderDisplayDestination

    /**
     * 最新消息是否失败态(列表错误徽标)。旧 getIsFailedStatus
     * (ConversationListItemData.java:197-202):OUTGOING_FAILED(8)/
     * OUTGOING_FAILED_EMERGENCY_NUMBER(9)/ INCOMING_DOWNLOAD_FAILED(106)/
     * INCOMING_EXPIRED_OR_NOT_AVAILABLE(107) 恰好四态——与 [MessageState.isFailed] 同一
     * 集合,经 [MessageState.fromLegacyValue] 反查;0(UNKNOWN)与未知值 → false(旧码
     * 的常量比较对未知值同为 false,等价)。
     */
    val isFailed: Boolean
        get() = MessageState.fromLegacyValue(messageStatus)?.isFailed == true

    /**
     * 列表展示用的摘要/主题文本:有草稿取草稿侧,否则取最新消息侧。分支语义 =
     * 旧 ConversationListItemView.java:237-238(subjectText 取值)与 :97-106(预览取值),
     * UX 允许 M3 重设计,取数语义照旧。
     */
    val displaySnippet: String?
        get() = if (showDraft) {
            draftSnippetText
        } else {
            snippetText
        }
}
