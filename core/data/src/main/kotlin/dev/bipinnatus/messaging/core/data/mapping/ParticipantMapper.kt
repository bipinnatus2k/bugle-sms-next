package dev.bipinnatus.messaging.core.data.mapping

import dev.bipinnatus.messaging.core.data.entity.ParticipantEntity
import dev.bipinnatus.messaging.core.domain.Participant

/**
 * ParticipantEntity(participants 行)↔ core/domain [Participant] 的映射(phase-2 X1)。
 *
 * W2 存疑点 8:subscriptionId 保留原始 Int(非自身 = -2 哨兵),原样透传,不做 Self 判定;
 * 存疑点 7:contactId 哨兵(-1 未解析 / -2 未找到)→ null,写侧还原为 -1(与 DEFAULT(-1)
 * 同值;-1/-2 的区分在领域 null 中不可表达,恢复时统一取"未解析",登记于 x1-report)。
 */
private const val CONTACT_ID_NOT_RESOLVED: Long = -1L

/** 参与者行 → [Participant];normalized_destination 为空或行 id/订阅不可解析时返回 null(领域非空约束,不猜值)。 */
fun ParticipantEntity.toParticipant(): Participant? {
    val rowId = id.toString().toLongOrNull() ?: return null
    val normalized = normalizedDestination ?: return null
    val subId = subId ?: return null

    return Participant(
        id = rowId.toString(),
        normalizedDestination = normalized,
        displayDestination = displayDestination,
        // W2 存疑点 7:-1/-2 哨兵 → null(读侧)。
        contactId = contactId?.takeUnless { it < 0 },
        fullName = fullName,
        // W2 存疑点 8:原始 Int 透传(哨兵语义留给 Self 票)。
        subscriptionId = subId,
        blocked = blocked == 1,
        // S7a P3/P4:参与者行(头像/名/号码)补齐的列,读侧原样透传。
        sendDestination = sendDestination,
        profilePhotoUri = profilePhotoUri,
        // S7a.5 P-C:订阅显示名(self 行),读侧原样透传。
        subscriptionName = subscriptionName,
    )
}

/** [Participant] → participants 行(写入用);id 不可解析返回 null。 */
fun Participant.toParticipantEntity(): ParticipantEntity? {
    val rowId = id.toLongOrNull() ?: return null

    return ParticipantEntity(
        id = rowId,
        normalizedDestination = normalizedDestination,
        displayDestination = displayDestination,
        // W2 存疑点 7:null → -1(未解析)哨兵还原(写侧;旧列 DEFAULT( -1 ))。
        // 已知损失:-2(未找到)与 -1(未解析)在领域里同为 null,还原统一取 -1。
        contactId = contactId ?: CONTACT_ID_NOT_RESOLVED,
        fullName = fullName,
        // W2 存疑点 8:原始 Int 透传(哨兵语义留给 Self 票)。
        subId = subscriptionId,
        blocked = if (blocked) 1 else 0,
        // S7a P3/P4:参与者行补齐列,写侧原样透传。
        sendDestination = sendDestination,
        profilePhotoUri = profilePhotoUri,
        // S7a.5 P-C:订阅显示名,写侧原样透传。
        subscriptionName = subscriptionName,
    )
}
