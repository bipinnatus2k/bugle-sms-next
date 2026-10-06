package dev.bipinnatus.messaging.core.data.participant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.telephony.SubscriptionInfo
import android.util.Log
import androidx.core.content.ContextCompat
import dev.bipinnatus.messaging.core.data.sync.SyncParticipant
import dev.bipinnatus.messaging.core.data.sync.SyncPhoneCodec

/**
 * 参与者行级刷新(S6/C4 切片;S6/C5 扩批量面)。语义权威 =
 * `src/com/android/messaging/datamodel/ParticipantRefresh.java`(下称 Refresh.java)的
 * 单参与者刷新:
 *  - [refreshParticipant] = Refresh.java:387-406(self → self profile,否则联系人匹配);
 *  - [refreshFromSelfProfile] = Refresh.java:411-451(telephony 号码 +
 *    SubscriptionInfo 槽位/色/名 + CP2 self profile 三段,段序照旧);
 *  - [refreshFromContacts] = Refresh.java:453-555(CP2 PhoneLookup/EmailLookup 匹配 →
 *    姓名/头像/contact_id/lookup_key/联系地址,无匹配 → CONTACT_ID_NOT_FOUND)。
 *
 * **为什么接收链需要它(W1c 惊讶点 1 的等价承接)**:接收落库时 self 参与者的
 * sim_slot_id/号码由 SubscriptionInfo 在插入前回填(旧 getOrCreateParticipantInTransaction
 * → refreshParticipant),"auto-switch 是否发生"由"系统能否报出该订阅"决定——接收面特征
 * 测试(ReceiveSmsMessageActionCharacterizationTest #2/#3)锁定该耦合。
 *
 * 联系人读取走 CP2 公共 API(ContactsContract;PhoneLookup/EmailLookup/Profile/
 * StructuredName,查询形态 = ContactUtil 同款 URI/投影,行号随方法标注)。权限缺失按旧
 * ContactUtil 语义 = 空查询 → 无匹配分支(Refresh.java:481-491)。
 *
 * 纯只读外部源(telephony/CP2/prefs),**不写库**——落库由编排器的 get-or-create 以
 * [SyncParticipant.toContentValues] 承担;行更新(批量刷新)由
 * [ParticipantRefreshService] 承担(C5 批量面)。
 */
class ParticipantRefresher(
    private val context: Context,
    /** 号码规范化/展示格式化(与编排器同一实例,SIM 国别源一致)。 */
    private val codec: SyncPhoneCodec,
    /** 订阅信息源(旧 PhoneUtils.getActiveSubscriptionInfo,PhoneUtils.java:320-335;异常吞掉返回 null)。 */
    private val subscriptionInfoForSub: (Int) -> SubscriptionInfo?,
) {

    /** 刷新模式(旧 ParticipantRefresh.REFRESH_MODE_*,:66-79)。 */
    object RefreshMode {
        /** 全量(含已解析参与者;应用启动/联系人变更后)。 */
        const val FULL: Int = 0

        /** 增量(仅未解析参与者)。 */
        const val INCREMENTAL: Int = 1

        /** 仅 self(订阅/设置变更)。 */
        const val SELF_ONLY: Int = 2
    }

    /**
     * 刷新一个参与者(旧 Refresh.java:387-406 的 1:1):self → 先 self profile 段,命中
     * CP2 profile 即完(profile 优先);否则(或非 self)走联系人匹配。返回刷新后的行
     * (未变 = 原对象)。
     */
    fun refreshParticipant(participant: SyncParticipant): SyncParticipant {
        var updated = participant
        if (participant.isSelf) {
            val (refreshed, selfProfileExists) = refreshFromSelfProfile(updated)
            updated = refreshed
            if (selfProfileExists) {
                // If a self-profile exists, it takes precedence over Contacts data.(旧 :394-397)
                return updated
            }
            // Fall-through and try to update based on Contacts data(旧 :401-404)。
        }
        return refreshFromContacts(updated)
    }

    /**
     * self 刷新段(旧 Refresh.java:411-451)。三段顺序照旧:
     *  1. 号码(ParticipantData.updatePhoneNumberForSelfIfChanged :387-400):canonical
     *     for self(用户设置覆盖优先,否则 SubscriptionInfo 号码;无订阅 = 空串,旧
     *     PhoneUtils.getCanonicalForSelf :528-540 的 IllegalStateException 腿)有变 →
     *     normalized/send/display 全换;
     *  2. 订阅信息(ParticipantData.updateSubscriptionInfoForSelfIfChanged :402-426):
     *     slot/color/name 有变 → 换;订阅消失且行仍活跃 → 复位为 INVALID;
     *  3. CP2 self profile(Refresh.java:429-443):命中 → contactId/姓名/头像/lookupKey
     *     全换并返回 EXISTS(联系人匹配段跳过)。
     */
    private fun refreshFromSelfProfile(participant: SyncParticipant): Pair<SyncParticipant, Boolean> {
        var updated = participant
        // 1) 号码段(ParticipantData.java:387-400)。
        val phoneNumber = canonicalForSelf(participant.subId)
        // 防御腿(S6 真机反馈):订阅信息暂不可得时 canonicalForSelf 为空串——不得把既有
        // 非空号码刷成空(旧码因 PhoneUtils.get 的订阅归一化不会走到此面;登记为行为增强)。
        if (phoneNumber.isNotEmpty() || updated.normalizedDestination.isNullOrEmpty()) {
            if (phoneNumber != updated.normalizedDestination) {
                updated = updated.copy(
                    sendDestination = phoneNumber,
                    normalizedDestination = phoneNumber,
                    // isEmailAddress 恒 false(self 壳;ParticipantData.java:394-396)。
                    displayDestination = codec.formatForDisplay(phoneNumber),
                )
            }
        }

        // 2) 订阅信息段(ParticipantData.java:402-426)。订阅查询按有效订阅归一——
        // 旧码经 PhoneUtils.get(subId)(-1 解析为系统默认 SMS 订阅,PhoneUtils.java:193-198),
        // 原样传 -1 会让 getActiveSubscriptionInfo(-1)=null → canonicalForSelf 返回空串,
        // self 行号码被清空(S6 真机反馈的参与者丢号根因)。
        val subscriptionInfo = subscriptionInfoForSub(codec.effectiveSubId(updated.subId))
        if (subscriptionInfo == null) {
            // The subscription is inactive. Check if the participant is still active.(:405-412)
            if (updated.isActiveSubscription()) {
                updated = updated.copy(
                    slotId = SyncParticipant.INVALID_SLOT_ID,
                    subscriptionColor = SUBSCRIPTION_COLOR_TRANSPARENT,
                    subscriptionName = "",
                )
            }
        } else {
            val slotId = subscriptionInfo.simSlotIndex
            val color = subscriptionInfo.iconTint
            val name = subscriptionInfo.displayName?.toString() ?: ""
            if (updated.slotId != slotId ||
                updated.subscriptionColor != color ||
                updated.subscriptionName != name
            ) {
                updated = updated.copy(
                    slotId = slotId,
                    subscriptionColor = color,
                    subscriptionName = name,
                )
            }
        }

        // 3) CP2 self profile 段(Refresh.java:429-443)。异常吞掉(log)后按 changed 返回。
        try {
            if (hasReadContactsPermission()) {
                context.contentResolver.query(
                    ContactsContract.Profile.CONTENT_URI,
                    SELF_PROFILE_PROJECTION,
                    null, null, null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val selfContactId = cursor.getLong(INDEX_SELF_CONTACT_ID)
                        val fullName = cursor.getString(INDEX_SELF_DISPLAY_NAME)
                        updated = updated.copy(
                            contactId = selfContactId,
                            fullName = fullName,
                            firstName = lookupFirstName(selfContactId),
                            profilePhotoUri = cursor.getString(INDEX_SELF_PHOTO_URI),
                            lookupKey = cursor.getString(INDEX_SELF_LOOKUP_KEY),
                        )
                        return updated to true // SELF_PROFILE_EXISTS
                    }
                }
            }
        } catch (exception: Exception) {
            // It's possible for contact query to fail...(旧 :444-449)
            Log.e(TAG, "Participant refresh: failed to refresh participant. exception=$exception")
        }
        return updated to false
    }

    /**
     * 联系人匹配段(旧 Refresh.java:453-555):normalized 地址 → CP2 Lookup(邮箱按
     * isEmailAddress 分流,ContactUtil.lookupDestination :243-250)→ 首个或与现 contactId
     * 一致的匹配行 → 与现值逐项比较,有变才换;无匹配行 → CONTACT_ID_NOT_FOUND + 姓名清空。
     * 查询异常吞掉(log)返回原行(旧 :518-524)。
     */
    private fun refreshFromContacts(participant: SyncParticipant): SyncParticipant {
        val normalizedDestination = participant.normalizedDestination
        val currentContactId = participant.contactId

        // The normalized destination can be "" for the self id...(旧 :471-476)
        if (normalizedDestination.isNullOrEmpty()) {
            return participant
        }

        var matchingContactId = CONTACT_ID_NOT_FOUND_SENTINEL
        var matchingDisplayName: String? = null
        var matchingFirstName: String? = null
        var matchingPhotoUri: String? = null
        var matchingLookupKey: String? = null
        var matchingDestination: String? = null

        try {
            if (!hasReadContactsPermission()) {
                // 旧 lookupDestination 无权限 → 空查询 → 无匹配分支。
                return participantWithoutMatch(participant)
            }
            val cursor = context.contentResolver.query(
                lookupUriFor(normalizedDestination),
                LOOKUP_PROJECTION,
                null, null, null,
            )
            if (cursor == null || cursor.count == 0) {
                cursor?.close()
                // If there is no match, mark the participant as contact not found.(旧 :481-491)
                return participantWithoutMatch(participant)
            }
            cursor.use {
                while (it.moveToNext()) {
                    val contactId = it.getLong(INDEX_LOOKUP_CONTACT_ID)
                    // Pick either the first contact or the contact with same id(旧 :498)。
                    if (matchingContactId == CONTACT_ID_NOT_FOUND_SENTINEL ||
                        currentContactId == contactId
                    ) {
                        matchingContactId = contactId
                        matchingDisplayName = it.getString(INDEX_LOOKUP_DISPLAY_NAME)
                        matchingFirstName = lookupFirstName(contactId)
                        matchingPhotoUri = it.getString(INDEX_LOOKUP_PHOTO_URI)
                        matchingLookupKey = it.getString(INDEX_LOOKUP_KEY)
                        matchingDestination = it.getString(INDEX_LOOKUP_DESTINATION)
                    }
                    // There is no need to try other contacts...(旧 :511-516)
                    if (currentContactId < 0 || currentContactId == contactId) {
                        break
                    }
                }
            }
        } catch (exception: Exception) {
            // It's possible for contact query to fail...(旧 :518-524)
            Log.e(TAG, "Participant refresh: failed to refresh participant. exception=$exception")
            return participant
        }

        // Update participant only if something changed.(旧 :530-552)
        val isContactIdChanged = matchingContactId != currentContactId
        val isDisplayNameChanged = matchingDisplayName != participant.fullName
        val isFirstNameChanged = matchingFirstName != participant.firstName
        val isPhotoUrlChanged = matchingPhotoUri != participant.profilePhotoUri
        val isDestinationChanged = matchingDestination != participant.contactDestination
        if (isContactIdChanged || isDisplayNameChanged || isFirstNameChanged ||
            isPhotoUrlChanged || isDestinationChanged
        ) {
            return participant.copy(
                contactId = matchingContactId,
                fullName = matchingDisplayName,
                firstName = matchingFirstName,
                profilePhotoUri = matchingPhotoUri,
                lookupKey = matchingLookupKey,
                contactDestination = matchingDestination,
                // Update the send destination to the new one entered by user in Contacts.
                sendDestination = if (isDestinationChanged) matchingDestination
                else participant.sendDestination,
            )
        }
        return participant
    }

    /** 无匹配分支(旧 Refresh.java:481-491):contactId = NOT_FOUND(-2)+ 姓名清空。 */
    private fun participantWithoutMatch(participant: SyncParticipant): SyncParticipant {
        if (participant.contactId != CONTACT_ID_NOT_FOUND) {
            return participant.copy(
                contactId = CONTACT_ID_NOT_FOUND,
                fullName = null,
                firstName = null,
                profilePhotoUri = null,
                lookupKey = null,
            )
        }
        return participant
    }

    /**
     * self 本机号码(旧 PhoneUtils.getCanonicalForSelf(true),PhoneUtils.java:528-540 +
     * getSelfRawNumber :160-177):用户 per-sub 设置(buglesub_<subId> 文件的
     * buglesub_mms_phone_number 键,legacy BugleSubscriptionPrefs.java:39-40 + constants.xml:40)
     * 优先;否则 SubscriptionInfo.getNumber();订阅缺席 = 空串(IllegalStateException 腿)。
     * 再按 SIM 国别规范化(canonicalBySimLocale)。
     */
    private fun canonicalForSelf(subId: Int): String {
        val raw = try {
            context.getSharedPreferences(
                LEGACY_PER_SUB_PREFS_PREFIX + subId, Context.MODE_PRIVATE,
            ).getString(LEGACY_SELF_NUMBER_PREF_KEY, null)
                ?.takeIf { it.isNotEmpty() }
                ?: subscriptionInfoForSub(codec.effectiveSubId(subId))?.number
                // 无订阅:旧 getSelfRawNumber 抛 IllegalStateException → getCanonicalForSelf
                // 吞掉返回 ""(PhoneUtils.java:531-535)。
                ?: ""
        } catch (_: Exception) {
            ""
        }
        return if (raw.isEmpty()) "" else codec.canonicalBySimLocale(raw, subId)
    }

    /**
     * 本机号码集(旧 PhoneUtils.getNormalizedSelfNumbers,PhoneUtils.kt:286-292):
     * 活动订阅逐卡 [canonicalForSelf](per-sub 覆盖偏好优先 + SubscriptionInfo 号码,
     * SIM 国别规范化);S9/T3.1 发送链 sanitize 的 self 剔除源。订阅信息不可达 = 空集。
     */
    internal fun normalizedSelfNumbers(): Set<String> {
        val subIds = try {
            context.getSystemService(android.telephony.SubscriptionManager::class.java)
                ?.activeSubscriptionInfoList.orEmpty().map { it.subscriptionId }
        } catch (_: SecurityException) {
            emptyList()
        }
        return subIds.mapNotNull { subId ->
            canonicalForSelf(subId).takeIf { it.isNotEmpty() }
        }.toSet()
    }

    /**
     * 联系人 primary 名的 given name(旧 ContactUtil.lookupFirstName :434-446):企业
     * contactId 返回 null;StructName 查询(CONTacts/<id>/data,MIMETYPE 过滤 + 主显示名
     * 相等联接,ContactUtil.java:397-425)取 GIVEN_NAME。
     */
    private fun lookupFirstName(contactId: Long): String? {
        if (ContactsContract.Contacts.isEnterpriseContactId(contactId)) {
            return null
        }
        return try {
            if (!hasReadContactsPermission()) return null
            val uri = ContactsContract.Contacts.CONTENT_URI.buildUpon()
                .appendPath(contactId.toString())
                .appendPath(ContactsContract.Contacts.Data.CONTENT_DIRECTORY)
                .build()
            val displayNameColumn = ContactsContract.Contacts.DISPLAY_NAME_PRIMARY
            val displayNameValue = ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME
            context.contentResolver.query(
                uri,
                STRUCTURED_NAME_PROJECTION,
                // primaryOnly(旧 :413-422):MIMETYPE=? AND DISPLAY_NAME_PRIMARY=DISPLAY_NAME。
                "${ContactsContract.Data.MIMETYPE}=? AND $displayNameColumn=$displayNameValue",
                arrayOf(ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE),
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(INDEX_STRUCTURED_GIVEN_NAME) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    /** 匹配查询的 URI(旧 ContactUtil.lookupDestination :243-250:邮箱/电话分流)。 */
    private fun lookupUriFor(destination: String): Uri =
        if (SyncPhoneCodec.isEmailAddress(destination)) {
            // 旧 getEmailContentLookupUri = Email.ENTERPRISE_CONTENT_LOOKUP_URI(:389-393)。
            ContactsContract.CommonDataKinds.Email.ENTERPRISE_CONTENT_LOOKUP_URI.buildUpon()
                .appendPath(destination)
                .appendQueryParameter(
                    ContactsContract.DIRECTORY_PARAM_KEY,
                    ContactsContract.Directory.DEFAULT.toString(),
                )
                .build()
        } else {
            // 旧 getPhoneLookupUri = PhoneLookup.ENTERPRISE_CONTENT_FILTER_URI(:326-330)。
            ContactsContract.PhoneLookup.ENTERPRISE_CONTENT_FILTER_URI.buildUpon()
                .appendPath(destination)
                .build()
        }

    private fun hasReadContactsPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    companion object {
        private const val TAG = "ParticipantRefresher"

        /** legacy per-subscription SharedPreferences 文件前缀(BuglePrefs.java:37)。 */
        const val LEGACY_PER_SUB_PREFS_PREFIX = "buglesub_"

        /** self 号码覆盖键(constants.xml:40,mms_phone_number_pref_key 的字面量)。 */
        const val LEGACY_SELF_NUMBER_PREF_KEY = "buglesub_mms_phone_number"

        /** 订阅色透明(ParticipantData.java:214/280 的 Color.TRANSPARENT)。 */
        const val SUBSCRIPTION_COLOR_TRANSPARENT = 0

        /** PARTICIPANT_CONTACT_ID_NOT_FOUND(ParticipantData.java:61)。 */
        const val CONTACT_ID_NOT_FOUND: Long = -2L

        /** 匹配哨兵:旧 matchingContactId 初值 -1(Refresh.java:463;与 NOT_FOUND -2 相区分)。 */
        private const val CONTACT_ID_NOT_FOUND_SENTINEL: Long = -1L

        /** 旧 ContactUtil.SelfQuery.PROJECTION(ContactUtil.java:147-152)。 */
        private val SELF_PROFILE_PROJECTION = arrayOf(
            ContactsContract.Profile._ID,
            ContactsContract.Profile.DISPLAY_NAME_PRIMARY,
            ContactsContract.Profile.PHOTO_THUMBNAIL_URI,
            ContactsContract.Profile.LOOKUP_KEY,
        )
        private const val INDEX_SELF_CONTACT_ID = 0
        private const val INDEX_SELF_DISPLAY_NAME = 1
        private const val INDEX_SELF_PHOTO_URI = 2
        private const val INDEX_SELF_LOOKUP_KEY = 3

        /**
         * Lookup 查询投影(旧 ContactUtil.PhoneLookupQuery.PROJECTION :96-110;邮箱查询的
         * EmailQuery.PROJECTION :128-138 前七列同位——Refresh.java 恒按 INDEX_CONTACT_ID 等
         * 固定位读,两查询共用)。
         */
        private val LOOKUP_PROJECTION = arrayOf(
            ContactsContract.PhoneLookup._ID,
            ContactsContract.PhoneLookup.DISPLAY_NAME,
            ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI,
            ContactsContract.PhoneLookup.NUMBER,
            ContactsContract.PhoneLookup.TYPE,
            ContactsContract.PhoneLookup.LABEL,
            ContactsContract.PhoneLookup.LOOKUP_KEY,
        )
        private const val INDEX_LOOKUP_CONTACT_ID = 0
        private const val INDEX_LOOKUP_DISPLAY_NAME = 1
        private const val INDEX_LOOKUP_PHOTO_URI = 2
        private const val INDEX_LOOKUP_DESTINATION = 3
        private const val INDEX_LOOKUP_KEY = 6

        /** 旧 ContactUtil.StructuredNameQuery.PROJECTION(ContactUtil.java:159-166)。 */
        private val STRUCTURED_NAME_PROJECTION = arrayOf(
            ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME,
            ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME,
            ContactsContract.CommonDataKinds.StructuredName.PREFIX,
            ContactsContract.CommonDataKinds.StructuredName.MIDDLE_NAME,
            ContactsContract.CommonDataKinds.StructuredName.SUFFIX,
        )
        private const val INDEX_STRUCTURED_GIVEN_NAME = 1
    }
}
