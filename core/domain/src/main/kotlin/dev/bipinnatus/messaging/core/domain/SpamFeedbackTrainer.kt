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
package dev.bipinnatus.messaging.core.domain

/**
 * 垃圾判定反馈训练缝(u11):误报/漏报修正事件(垃圾箱翻案/会话标垃圾)回流为
 * 在线模型的训练样本。实现 = :core:analysis 的模型单例(:core:data 经域接口消费,
 * 依赖方向 :core:data → :core:domain 不变)。
 *
 * 语义:train 是**单步在线更新**(SGD),不阻塞门禁(翻案/标垃圾动作自身的
 * 事务**之外**调用——事务内做文件持久化会拖长锁窗;事务成功后才训练,回滚
 * 不产生幽灵样本);实现须失败安全——训练异常不得影响消息落库/通知(调用方
 * catch 兜底)。返回值 = 更新后的训练计数(观测面:仓库层据此落 RingLog
 * MODEL 行,票面 §3)。
 */
fun interface SpamFeedbackTrainer {

    /**
     * 以 [body] 为特征、[isSpam] 为标签做一次在线更新;返回更新后的
     * trainedCount(冷启动挡板可见——计数 < 贡献门槛时模型不产出分数)。
     */
    fun train(body: String, isSpam: Boolean): Int
}

/**
 * 自适应模型的**字节持久化缝**(u11):模型状态由 :core:analysis 自行序列化/
 * 反序列化(域面只搬运字节,不知道权重细节);实现 = :core:data filesDir 文件。
 *
 * 失败语义:load 返回 null(缺文件/损坏)= 空模型重来;save 异常由实现内 catch
 * (持久化失败不影响内存模型继续工作,只丢跨进程恢复)。
 */
interface AdaptiveModelStore {

    /** 读取持久化的模型字节;无文件/读取失败 = null。 */
    fun load(): ByteArray?

    /** 覆写持久化的模型字节。 */
    fun save(bytes: ByteArray)
}
