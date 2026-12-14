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
package dev.bipinnatus.messaging.core.analysis

import dev.bipinnatus.messaging.core.domain.MessageTag

/**
 * 异步内容归类分类器(T5,u15):FBS 14 类词面计分,取最高类为第一标签。
 *
 * 设计(票面 §3.6:「模型可大、可批量、可失败(失败=tags 空)」):
 *  - **词面起步**:每类一组关键词(与 [SpamRulesEngine] 词表亲和但独立维护——
 *    分类轴 ≠ 拦截轴,词表各自演进);多类命中时按命中数降序、并列取枚举序;
 *  - **无命中 = null**:正常消息/验证码不臆造类别(返回 null,调用方不写 tags);
 *  - **纯函数**:无 IO、无异常出口;空正文恒 null。
 */
class MessageTagClassifier :
    dev.bipinnatus.messaging.core.domain.MessageTagClassifier {

    /**
     * 对 [body] 分类。返回按分降序的标签列表(第一标签 = 主类);无命中 = null。
     */
    override fun classify(body: String): List<MessageTag>? {
        if (body.isBlank()) return null
        val scored = MessageTag.entries.mapNotNull { tag ->
            val hits = KEYWORDS.getValue(tag).count { it in body }
            if (hits > 0) tag to hits else null
        }
        if (scored.isEmpty()) return null
        return scored
            .sortedWith(compareByDescending<Pair<MessageTag, Int>> { it.second }.thenBy { it.first.ordinal })
            .map { it.first }
    }

    private companion object {
        /** FBS 14 类词面(每类 4-8 词;与 SpamRulesEngine 拦截词表同源语汇、独立维护)。 */
        val KEYWORDS: Map<MessageTag, List<String>> = mapOf(
            MessageTag.AD_LOAN to listOf("贷款", "放款", "下款", "无抵押", "抵押", "黑户", "秒批", "套现"),
            MessageTag.AD_NETWORK_SERVICE to listOf("宽带", "流量包", "资费", "4G", "5G", "月包", "套餐", "光纤"),
            MessageTag.AD_OTHER to listOf("回T退订", "退订回T", "点击链接", "详情点击", "免费领取", "立即下载"),
            MessageTag.AD_REAL_ESTATE to listOf("楼盘", "开盘", "售楼", "看房", "特价房", "学区房", "首付", "认筹"),
            MessageTag.AD_RETAIL to listOf("促销", "优惠券", "满减", "秒杀", "清仓", "折扣", "限时", "双11"),
            MessageTag.FR_FINANCIAL to listOf("信用卡", "提额", "分期", "理财", "基金", "股票推荐", "配资", "垫还"),
            MessageTag.FR_OTHER to listOf("中奖", "兑奖", "幸运用户", "恭喜您", "领取奖金", "回拨领取"),
            MessageTag.FR_PHISHING_BANK to listOf("尾号", "账户异常", "冻结账户", "登录验证", "网银", "安全验证"),
            MessageTag.FR_PHISHING_OTHER to listOf("系统维护", "账号异常", "密码过期", "实名认证", "身份验证", "更新信息"),
            MessageTag.IL_ESCORT_SERVICE to listOf("上门服务", "同城约会", "外围", "特殊服务", "陪聊", "少妇"),
            MessageTag.IL_FAKE_ID_AND_INVOICE to listOf("代开", "发票", "办证", "刻章", "学历证书", "假证件", "税点"),
            MessageTag.IL_GAMBLING to listOf("博彩", "百家乐", "六合彩", "时时彩", "幸运飞艇", "澳门赌场", "押注", "下注"),
            MessageTag.IL_POLITICAL_PROPAGANDA to listOf("集会", "游行", "抗议", "声讨", "揭露", "内幕消息"),
            MessageTag.OTHER to listOf("兼职", "刷单", "点赞任务", "打字员", "返现", "高薪招聘"),
        )
    }
}
