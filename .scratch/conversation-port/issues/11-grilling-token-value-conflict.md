# 11 — 既有 chatui 令牌改值 vs 页面独立令牌(烤问)

Type: grilling
Status: resolved
Blocked by: 08

## Question

参照的视觉参数与本仓既有 `:core:chatui` 令牌冲突:

| 项 | 参照 | 本仓现状 | 受影响面 |
|---|---|---|---|
| 气泡圆角(孤立/聚簇) | 24 / 6 dp | `MessagingCorner.bubble` 12 / `bubbleClustered` 4 | `DesignTokenContractTest` + 既有气泡金标准 |
| 气泡头像 | 32 dp | `MessagingAvatarSize.bubble` 28 | 同上 |
| 入向气泡容器 | `surfaceContainerHigh` | `surfaceVariant` | 已上线气泡外观 |
| 入向选中 | `primary/onPrimary` | `secondaryContainer/onSecondaryContainer` | 选中态外观 |

`ChatBubble` 的真实消费方目前就是会话页(将被整页替换),另有 chatui 预览/测试与截图金标准。
请裁定:

- **A(推荐)** 全局改本仓令牌 + 视觉角色,重录 chatui 截图金标准 —— 一套令牌、一次改版;
  反正会话页是唯一真实消费方。
- **B** 页面独立令牌族(如 `MessagingConversationBubble*`),保住既有 chatui 外观,
  两套值长期并存。
- **C** 令牌不动,给 `ChatBubble` 加 `corner`/`containerColor` 覆盖参数,由会话页传入参照值。

## Answer

**用户裁定(2026-12-09):视觉按上游** → 选 **A**,但收敛为最小改动路径:

1. **会话页视觉唯一来源 = 上游值**。气泡圆角 24/6、气泡头像 32、入向容器
   `surfaceContainerHigh`、入向选中 `primary/onPrimary` 全部按上游。
2. **实现方式(重要,减少对已上线 chatui 的冲击)**:因为裁定同时要求
   「上游代码能复用的直接复用」,会话页的**气泡由上游 `ConversationMessageBubble`
   自带绘制**,不再走 `:core:chatui` 的 `ChatBubble`。于是:
   - `MessagingCorner.bubble` / `bubbleClustered` / `MessagingAvatarSize.bubble`
     **不需要改值**(`ChatBubble` 的消费方随之只剩 `:core:chatui` 自身展示与旧代码,
     旧代码在 P7 删除后这些令牌自然不再被会话页消费)。
   - 上游的 261/107 处裸 dp **按 08 票提取为 `MessagingConversation*` 新令牌族**
     ——这是本仓规则要求的唯一形式改造(值不变、像素不变),不构成"重造轮子"。
3. 若 P0/P2 期间发现上游气泡与 `ChatBubble` 混用更有性价比,再回到「改值 + 重录金标准」
   路线;默认不走。
4. 截图金标准:会话页 P7 后新增截图轨票;`ChatBubble` 既有金标准**不需要重录**(值未变)。
