/*
 * Copyright (C) 2026 The Android Open Source Project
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

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.android.messaging.R
import com.android.messaging.util.NotificationImages
import com.android.messaging.ui.UIIntents
import com.android.messaging.ui.conversation.ConversationActivity
import com.android.messaging.ui.conversationlist.ConversationListActivity
import com.android.messaging.util.UriUtil
import dagger.Module
import dagger.Binds
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.bipinnatus.messaging.core.data.debug.RingLog
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.data.dao.NotificationDao
import dev.bipinnatus.messaging.core.data.di.ConversationUiReadAccess
import dev.bipinnatus.messaging.core.data.mapping.concatenatedPartsToText
import dev.bipinnatus.messaging.core.domain.MessagingNotifier
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [MessagingNotifier] 实现(S4):消息/失败通知的唯一现代来源(锚点见域契约 KDoc)。
 * 渠道沿用旧 id;聚合 = 单会话 MessagingStyle / 多会话 + 汇总;快捷回复复用旧
 * PendingIntent 助手;聚焦会话抑制;失败通知用旧 tag/声音/WHERE。Wear 分束不迁移。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class MessagingNotifierModule {

    @Binds
    @Singleton
    abstract fun messagingNotifier(impl: MessagingNotifierImpl): MessagingNotifier
}

@Singleton
class MessagingNotifierImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: NotificationDao,
    /**
     * S13③:DataModel 焦点/可观察读(dataModelOrNull try/catch 降级)改注入缝——生产 =
     * 图内单例(LegacyConversationUiBridgeImpl → ConversationFocusState);测试环境
     * (无 Hilt)直接构造时必须补 fake,且 fake 语义须 = 旧 dataModelOrNull()==null 的
     * "无抑制"(isFocused/isNewMessageObservable 恒 false),否则测试与生产的抑制行为
     * 劈叉(MessagingNotifierImplTest.kt:52 构造点随改)。
     */
    private val conversationUiReads: ConversationUiReadAccess.ConversationUiReads,
) : MessagingNotifier {

    override suspend fun updateMessages(silent: Boolean, conversationId: String?) =
        withContext(Dispatchers.Default) {
            ensureChannel()
            // S11 复审补遗 ②:超 3 天的未读不进通知行集(陈年导入不弹;常量同源
            // NotificationDao.NOTIFICATION_MAX_AGE_MS)。
            val rows = dao.unreadMessages(
                cutoffMillis = System.currentTimeMillis() -
                    dev.bipinnatus.messaging.core.data.dao.NOTIFICATION_MAX_AGE_MS,
            )
                .filter { conversationId == null || it.conversationId.toString() == conversationId }
            fun isFocused(convId: Long): Boolean =
                conversationUiReads.isFocusedConversation(convId.toString())
            val convInfos = dao.conversationNames(rows.map { it.conversationId }.distinct())
                .associate { it.id to it }

            if (conversationId == null) {
                // 全量重建:先清掉全部消息通知(汇总/残留),再按当前未读重发。
                cancelAllMessageNotifications()
            } else {
                NotificationManagerCompat.from(context)
                    .cancel(MESSAGES_TAG, convIdFor(conversationId))
            }

            RingLog.log(
                "NOTIFY",
                "rebuild silent=$silent conv=${conversationId ?: "*"} unread=${rows.size}",
            )
            val byConversation = rows.groupBy { it.conversationId }
            byConversation.forEach { (convId, messages) ->
                val suppressed = isFocused(convId)
                // S11/T11.5 复审裁决(用户规格,会话粒度 = MessagingStyle 单通知的平台
                // 提醒粒度;3 天时效已下沉到 unreadMessages 查询,行集内必有新鲜行):
                // 有任一未示(seen=0)消息 → 响铃渠道;全部已示(列表已见过)→ 静默渠道
                // (shade 原位更新,不响铃不横幅——O+ 上 setDefaults 被忽略,静默必须走
                // 渠道,真机残余"还是会重复弹"正是这一点)。
                val hasAlertable = hasAlertableMessage(messages)
                postConversationNotification(
                    convId, messages, convInfos[convId],
                    silent = silent || suppressed || !hasAlertable,
                )
                RingLog.log(
                    "NOTIFY",
                    "conv=$convId rows=${messages.size} " +
                        "alertable=$hasAlertable silent=${silent || suppressed || !hasAlertable}",
                )
            }
            if (byConversation.size > 1) {
                postSummaryNotification(rows.size)
            } else {
                NotificationManagerCompat.from(context).cancel(MESSAGES_TAG, SUMMARY_ID)
            }
        }

    override suspend fun updateErrors(silent: Boolean) = withContext(Dispatchers.Default) {
        ensureChannel()
        var rows = dao.failedMessages()
        // S4 主动增强(工单申报):陈年失败(>3 天)不再系统通知——应用内红色标注仍在。
        // **当前由用户(自用)手动禁用(2026-10-04)**:排查 ISSUE-001 守卫绕过期间需要
        // 看到任意年龄的失败通知;恢复 = 取消下面两行注释。
//        val ageCutoff = System.currentTimeMillis() - FAILURE_NOTIFY_MAX_AGE_MS
//        rows = rows.filter { it.receivedTimestamp >= ageCutoff }
        // 旧守卫(MessageNotificationState.java:1123):可观察会话(列表停在最新或
        // 会话聚焦)不发失败系统通知——列表/会话内已有红色失败标注。
        // S13③:DataModel 的 try/catch 降级读点退役,改注入的 ConversationUiReads。
        rows = rows.filterNot {
            conversationUiReads.isNewMessageObservable(it.conversationId.toString())
        }
        if (rows.isEmpty()) {
            NotificationManagerCompat.from(context).cancel(ERROR_TAG, ERROR_ID)
            return@withContext
        }
        // 旧失败通知文案:发送失败/下载失败分开计数(FailedMessageNotificationState 语义)。
        val sendFailures = rows.count { it.isSendFailure }
        val downloadFailures = rows.size - sendFailures
        val builder = NotificationCompat.Builder(context, MESSAGES_CHANNEL_ID)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setSmallIcon(R.drawable.ic_failed_light)
            .setAutoCancel(true)
            .setWhen(rows.maxOf { it.receivedTimestamp })
        // 旧复数格式 = "%d 条信息 in %d 个对话"(消息数, 会话数两个参数;
        // MessageNotificationState.java:1183-1185 同序传参),只传一个会
        // MissingFormatArgumentException 崩溃(真机反馈)。
        val failedConversationCount = rows.map { it.conversationId }.distinct().size
        if (sendFailures > 0 && downloadFailures == 0) {
            builder.setContentTitle(
                context.resources.getQuantityString(
                    R.plurals.notification_send_failures,
                    sendFailures, sendFailures, failedConversationCount,
                ),
            )
        } else if (downloadFailures > 0 && sendFailures == 0) {
            builder.setContentTitle(
                context.resources.getQuantityString(
                    R.plurals.notification_download_failures,
                    downloadFailures, downloadFailures, failedConversationCount,
                ),
            )
        } else {
            builder.setContentTitle(
                context.getString(R.string.notification_send_failures_line1_plural),
            )
        }
        val conversations = rows.map { it.conversationId }.distinct()
        val names = dao.conversationNames(conversations).associate { it.id to it.name }
        if (conversations.size == 1) {
            // 单会话失败(真机反馈升级):标题带类型,正文 = 会话名 + 失败摘要,
            // 点击直达该会话(旧 :1148-1151 的 destinationIntent 语义)。
            val convId = conversations.single()
            val name = names[convId] ?: convId.toString()
            val snippet = rows.lastOrNull()?.textParts
                ?.let { concatenatedPartsToText(it) }
                .orEmpty()
            val isSend = sendFailures > 0
            builder.setContentTitle(
                context.getString(
                    if (isSend) R.string.notification_send_failures_line1_singular
                    else R.string.notification_download_failures_line1_singular,
                ),
            )
            builder.setContentText("[$name] $snippet")
            builder.setContentIntent(
                PendingIntent.getActivity(
                    context,
                    (convId % (Int.MAX_VALUE - 1)).toInt(),
                    Intent(
                        context,
                        ConversationActivity::class.java,
                    )
                        .putExtra(
                            UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID,
                            convId.toString(),
                        )
                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        } else {
            // 多会话失败:逐会话行(名 ×条数 + 首条摘要),点击回列表。
            val style = NotificationCompat.InboxStyle()
            rows.groupBy { it.conversationId }.entries.take(5).forEach { (convId, failed) ->
                val name = names[convId] ?: convId.toString()
                val snippet = failed.lastOrNull()?.textParts
                    ?.let {
                        concatenatedPartsToText(it)
                    }
                    .orEmpty()
                    .take(20)
                style.addLine("[$name ×${failed.size}] $snippet")
            }
            builder.setStyle(style)
            builder.setContentIntent(
                PendingIntent.getActivity(
                    context,
                    ERROR_LIST_REQUEST,
                    Intent(
                        context,
                        ConversationListActivity::
                        class.java,
                    ).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }
        if (!silent) {
            builder.setSound(UriUtil.getUriForResourceId(context, R.raw.message_failure))
        }
        NotificationManagerCompat.from(context).notify(ERROR_TAG, ERROR_ID, builder.build())
    }

    override suspend fun refreshAfterMarkRead(conversationId: String) {
        NotificationManagerCompat.from(context).cancel(MESSAGES_TAG, convIdFor(conversationId))
        updateMessages(silent = true)
    }

    override suspend fun refreshAfterMarkAllSeen() {
        // S11/T11.5:列表进入 = seen(SEEN=1),**不清通知**——通知存活锚 = read
        // (NotificationDao unreadMessages 的 read=0 条件),seen 迁移只触发一次静默
        // 重建(重建自然保留 read=0 的行,旧 cancelAll 与用户规格相悖)。
        updateMessages(silent = true)
    }

    override suspend fun deleteConversationChannel(conversationId: String) =
        withContext(Dispatchers.Default) {
            // 旧 NotificationsUtil.deleteNotificationChannel(NotificationsUtil.kt:60-64)的
            // 等价面:渠道 id = conversationId 原样(创建点 PeopleAndOptionsActivity 同约定);
            // 渠道不存在时平台 no-op。
            NotificationManagerCompat.from(context).deleteNotificationChannel(conversationId)
        }

    // ---- 内部 ----

    private fun convIdFor(conversationId: String): Int =
        conversationId.toIntOrNull() ?: 0

    /**
     * 会话 icon → 通知 largeIcon 位图(2026-10-08 头像修复):content:// 照片经 Coil
     * 解码,legacy tile 协议串走字母瓦片渲染(尺寸 = 系统通知 largeIcon 规格,圆裁同旧
     * BugleNotifications)。runCatching 收口:装载失败降级为无头像,不影响通知本体。
     * internal 供测试裁判加载链路——`notification.largeIcon` 字段在 Robolectric 下不可
     * 观测(plain/inbox/messaging 全丢,2026-10-09 实测;compat setLargeIcon 为标准 API,
     * 可见性以真机为准)。
     */
    internal fun loadConversationAvatar(context: Context, icon: String?): android.graphics.Bitmap? =
        icon?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching {
                NotificationImages.loadAvatarBlocking(
                    context,
                    android.net.Uri.parse(raw),
                    context.resources.getDimensionPixelSize(
                        android.R.dimen.notification_large_icon_width,
                    ),
                    context.resources.getDimensionPixelSize(
                        android.R.dimen.notification_large_icon_height,
                    ),
                    cropToCircle = true,
                )
            }.getOrNull()
        }

    private fun cancelAllMessageNotifications() {
        val manager = NotificationManagerCompat.from(context)
        manager.cancel(MESSAGES_TAG, SUMMARY_ID)
        manager.activeNotifications
            .filter { it.tag == MESSAGES_TAG }
            .forEach { manager.cancel(it.tag, it.id) }
    }

    private fun postConversationNotification(
        convId: Long,
        messages: List<dev.bipinnatus.messaging.core.data.dao.UnreadNotificationRow>,
        conversation: dev.bipinnatus.messaging.core.data.dao.ConversationNameRow?,
        silent: Boolean,
    ) {
        val name = conversation?.name ?: convId.toString()
        // S11/T11.5 复审裁决 ③:通知头部时间 = 最新一条的**接收时间**( MessagingStyle
        // 展开面的逐条时间本来就取 receivedTimestamp;缺省 when = 通知构建时刻,重发
        // 即漂移——真机批注"通知上显示的时间应是短信接收时间")。
        // rows 新→旧;MessagingStyle 按时间正序展示。
        val ordered = messages.asReversed().take(MAX_MESSAGES)
        val latest = messages.first()
        val style = NotificationCompat.MessagingStyle(name)
        ordered.forEach { row ->
            style.addMessage(
                NotificationCompat.MessagingStyle.Message(
                    displayText(row),
                    row.receivedTimestamp,
                    row.senderFirstName ?: row.senderFullName ?: name,
                ),
            )
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            (convId % (Int.MAX_VALUE - 1)).toInt(),
            Intent(context, ConversationActivity::class.java)
                .putExtra(UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID, convId.toString())
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // 通知头像(2026-10-08 头像修复;旧 BugleNotifications 的 mParticipantAvatarsUris
        // → NotificationImages.loadAvatarBlocking 头像位,Modern 通知器此前缺失该 leg):
        // content:// 照片走 Coil 解码(allowHardware(false),可入通知/圆裁),legacy tile
        // 协议串走字母瓦片渲染,失败/缺省回退默认人像;圆裁 cropToCircle 同旧。
        val largeIconBitmap = loadConversationAvatar(context, conversation?.icon)
        val builder = NotificationCompat.Builder(
            context,
            // 静默重发(全部已示/suppressed/调用方 silent)走无声渠道;新消息走响铃渠道。
            if (silent) MESSAGES_CHANNEL_SILENT_ID else MESSAGES_CHANNEL_ID,
        )
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentTitle(name)
            .setSmallIcon(R.drawable.ic_sms_light)
            .setStyle(style)
            .setWhen(latest.receivedTimestamp)
            .setShowWhen(true)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
        if (largeIconBitmap != null) {
            builder.setLargeIcon(largeIconBitmap)
        }
            // S11/T11.5:setOnlyAlertOnce 移除——用户规格"每条短信都强提醒"(旧行为
            // 同会话第二条起静默,真机批注"有的有有的没有")。
        if (!silent) {
            builder.setDefaults(Notification.DEFAULT_ALL)
        }
        // 通知「下载」动作回归(旧 BugleNotifications.addDownloadMmsAction):最新未读行
        // 为 101(待手动下载彩信)时挂 Download;intent 契约逐字保留(receiver 消费分支
        // 在岗,状态门/次用户门由仓储层负责)。106 失败汇总通知不挂(旧实现亦无)。
        if (latest.isManualDownloadNeeded) {
            val redownloadIntent =
                Intent(context, com.android.messaging.receiver.NotificationReceiver::class.java)
                    .setAction(
                        com.android.messaging.receiver.NotificationReceiver
                            .ACTION_MANUAL_REDOWNLOAD_MMS,
                    )
                    // data 保证跨消息 PendingIntent 唯一(requestCode 固定 0,同旧)。
                    .setData(android.net.Uri.parse("bugle-message://" + latest.messageId))
                    .putExtra(
                        com.android.messaging.receiver.NotificationReceiver
                            .EXTRA_REDOWNLOAD_MESSAGE_ID,
                        latest.messageId.toString(),
                    )
            val downloadPendingIntent = PendingIntent.getBroadcast(
                context,
                0, // request code, data uri 已保证唯一(旧注释)
                redownloadIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_file_download_light,
                    context.getString(R.string.notification_download_mms),
                    downloadPendingIntent,
                ).build(),
            )
        }
        // 快捷回复(旧 UIIntents.getPendingIntentForSendingMessageToConversation,
        // RemoteInputEntrypointActivity 零漂移)。Factory 未就绪环境(独立测试)跳过。
        try {
            val replyLabel = context.getString(
                if (latest.isManualDownloadNeeded) R.string.notification_reply_via_mms
                else R.string.notification_reply_via_sms,
            )
            val remoteInput = RemoteInput.Builder(Intent.EXTRA_TEXT)
                .setLabel(context.getString(R.string.notification_reply_prompt))
                .build()
            val replyPendingIntent = UIIntents.get()
                .getPendingIntentForSendingMessageToConversation(
                    context, convId.toString(), null /* selfId extra 可空,服务端解析 */,
                    false /* requiresMms:发送时按内容定 */,
                    (convId % (Int.MAX_VALUE - 1)).toInt(),
                )
            builder.addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_wear_reply, replyLabel, replyPendingIntent,
                ).addRemoteInput(remoteInput).build(),
            )
        } catch (_: Exception) {
            // 通知本体已可发,无回复动作降级。
        }
        // u9 T3:最新行带验证码 → 「复制验证码」动作(SmsCodeCopyReceiver 承载;
        // 折叠态动作 = 快捷回复 + 本条,展示无压力)。动作意图带整条 code——通知即
        // 自包含,receiver 不回库(通知数据源就是行集快照)。
        latest.verificationCode?.let { code ->
            val copyIntent = Intent(context, com.android.messaging.receiver.SmsCodeCopyReceiver::class.java)
                .setAction(com.android.messaging.receiver.SmsCodeCopyReceiver.ACTION_COPY_SMS_CODE)
                .putExtra(com.android.messaging.receiver.SmsCodeCopyReceiver.EXTRA_CODE, code)
                .putExtra(
                    com.android.messaging.receiver.SmsCodeCopyReceiver.EXTRA_CONVERSATION_ID,
                    convId.toString(),
                )
            // 请求码与 content/reply 的 convId 取模族错开(同族 requestCode 不同类型
            // 意图在 FLAG_UPDATE_CURRENT 下的覆写面隔离开)。
            val copyPendingIntent = PendingIntent.getBroadcast(
                context,
                (convId % (Int.MAX_VALUE - 1)).toInt() + CODE_COPY_REQUEST_OFFSET,
                copyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_content_copy,
                    context.getString(R.string.notification_copy_code),
                    copyPendingIntent,
                ).build(),
            )
        }
        NotificationManagerCompat.from(context)
            .notify(MESSAGES_TAG, convId.toInt(), builder.build())
    }


    private fun displayText(
        row: dev.bipinnatus.messaging.core.data.dao.UnreadNotificationRow,
    ): String {
        if (row.isManualDownloadNeeded) {
            return context.getString(R.string.message_status_download)
        }
        return row.textParts?.let { concatenatedPartsToText(it) }
            ?: context.getString(R.string.multimedia_message)
    }

    private fun postSummaryNotification(total: Int) {
        // S11 复审(用户规格"频繁弹 n条新消息"):汇总是被动计数器,**永不强提醒**——
        // 恒走静默渠道(响铃语义属于单会话的内容通知;旧实现挂 HIGH 渠道,每次全量
        // 重建重发即横幅+响铃)。
        val builder = NotificationCompat.Builder(context, MESSAGES_CHANNEL_SILENT_ID)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(
                context.resources.getQuantityString(
                    R.plurals.notification_new_messages, total, total,
                ),
            )
            .setSmallIcon(R.drawable.ic_sms_multi_light)
            .setAutoCancel(true)
            .setGroup(MESSAGES_GROUP)
            .setGroupSummary(true)
        NotificationManagerCompat.from(context).notify(MESSAGES_TAG, SUMMARY_ID, builder.build())
    }

    private fun ensureChannel() {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        // 双渠道(S11 复审补遗 ①,O+ 承载):O+ 上 setDefaults 被忽略,响铃/横幅由渠道
        // 决定——响铃渠道照旧(IMPORTANCE_HIGH 默认声);静默渠道 DEFAULT 无声(不横幅
        // 不响铃,shade 内原位更新,通知本体照常可见)。
        manager.createNotificationChannel(
            NotificationChannel(
                MESSAGES_CHANNEL_ID,
                context.getString(R.string.app_name),
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
        val silent = NotificationChannel(
            MESSAGES_CHANNEL_SILENT_ID,
            context.getString(R.string.app_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply { setSound(null, null) }
        manager.createNotificationChannel(silent)
    }

    companion object {
        const val MESSAGES_CHANNEL_ID = "messaging_channel" // 旧 NotificationsUtil.DEFAULT_CHANNEL_ID

        /** 静默重发渠道(S11 复审补遗 ①:O+ 静默必须走渠道;setDefaults 无效)。 */
        const val MESSAGES_CHANNEL_SILENT_ID = "messaging_channel_silent"
        const val MESSAGES_TAG = ":sms:" // 旧 tag(BugleNotifications)
        const val ERROR_TAG = ":error:" // 旧 tag
        const val ERROR_ID = 1
        const val SUMMARY_ID = 2
        const val MESSAGES_GROUP = "sms"
        const val ERROR_LIST_REQUEST = 4

        /** u9:复制验证码动作的 PendingIntent 请求码偏移(与 convId 取模族错开)。 */
        const val CODE_COPY_REQUEST_OFFSET = 5

        /** 陈年失败不再系统通知的年龄上限(用户裁定;legacy 无此机制)。 */
        const val FAILURE_NOTIFY_MAX_AGE_MS = 3L * 24 * 60 * 60 * 1000
        const val MAX_MESSAGES = 8
    }
}

/**
 * 提醒门纯函数(S11/T11.5 复审裁决 ①②,可单测):会话内存在任一"未示(seen=0)且
 * 3 天内收到"的消息 → 强提醒。O+ 通道化后响铃由渠道承载,defaults 不可观测——门逻辑
 * 在本函数,posting 测试只断言在场性与时间戳。
 */
internal fun hasAlertableMessage(
    rows: List<dev.bipinnatus.messaging.core.data.dao.UnreadNotificationRow>,
): Boolean = rows.any { !it.seen }
