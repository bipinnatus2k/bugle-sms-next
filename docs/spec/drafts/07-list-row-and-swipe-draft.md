# 规格 ⑦(草案):列表行 + reveal-in-place 侧滑(三层化补齐)

> **状态:已裁定生效(2026-10-25 grilling Q19;六格全部维持现网,清单由"默认"转"已裁定")**
> 写票日期 2026-10-25。写票人 = 设计方 A。本草案按 `drafts/00-template.md` 三层文体成文,
> **只做一件事**:把 ⑦ 主票与 ⑦-r2…r5 已裁定的设计(reveal-then-tap、SubcomposeLayout 行、
> 受控揭示、跨行互斥、滚动互斥)重排进「① layout 结构 / ② 原理 / ③ 视觉数值」三层,
> 数值表补 provenance 档。**不推翻任何已定设计**:凡参照实测与本仓裁定不一致的格子,
> 双值并列登记,采纳现网值,差异进争议格清单供用户裁(默认不动)。
> 已裁定事实的出处按 ⑦ 原票节号引用(D16–D25、T6–T27、G1–G18、W10–W15)。
> 依据:ADR-0005 修订 2026-10-25(`stream-measured` 入档)、ADR-0006(自绘路线——
> ⑦-r2 的行自实现是该路线的先例实例)。

---

## 0. 争议格清单(全部「登记不推翻」性质;**2026-10-25 用户裁定:六格全部维持现网**)

> 裁定记录:参照侧数值/机制作为结构事实留档于各格"参照实测"列,不生效;与现网的差异
> 属「另一种等价实现」,无互换收益,推翻任一格都意味着重算已锁的不变式与实测红证。

| # | 争议格 | 参照实测 | 现网裁定 | 建议 | 影响面 |
|---|---|---|---|---|---|
| C1 | 揭示锚点 | 动作条**实测宽度**为锚(自适应:锚 = 关闭位 0 / 打开位 −动作条宽) | 固定 96dp(`MessagingSwipe.revealLimit`,令牌 + 三条不变式锁) | **维持现网**(固定档是 T9/C-22 锁住的契约;自适应要重算不变式) | §3.3 |
| C2 | 动作格宽 | 80dp/格 | 48dp(`actionCell`,`revealLimit == 2 × actionCell`) | **维持现网** | §3.3 |
| C3 | 跨行互斥机制 | 组件内注册表(按 id 登记/注销;一行开 → 其余开着的动画收回) | Screen 受控(`revealed: Pair<id, 方向>?` + `drop(1)` + 写回按 id 过滤,D17/D23/D24,双行锁实测) | **维持现网**(我们的形状有实测红证闭环;注册表是另一种实现,无互换收益) | §3.2 |
| C4 | 侧滑容器高 | 侧滑外盒按**内容固有高**(`IntrinsicSize.Min` 系)撑背景层 | `matchParentSize()`(兄弟对齐,§3.12/T15 实测锁) | **维持现网**;固有高系作为「待实测 PT-N1」登记(它与我们的教训不冲突,是另一种等价解) | §3.1 |
| C5 | 行选中视觉 | 选中 = 实底色;**聚焦 = 2dp 描边**(聚焦态我们不存在) | 选中 = `surfaceVariant` 实底色(D11/T13) | **维持现网**;聚焦描边登记 §5 不做 | §2.3 |
| C6 | 行点击反馈 | 明确传了涟漪(组合层涟漪配置) | 旧调用点的无反馈写法已删,观感未实测(W5 登记) | **维持现网**;W5 继续挂账 | §2.2 |

---

## 1. 范围

**是什么**:⑦ 既有裁定的三层重排 + provenance 补档 + 参照对照登记。
**不是什么**:不改交互模型、不改令牌数值、不改测试锚(T6–T27/G1–G18 原样)、
不新增交付面;长按浮层(⑦ 的 Screen 级 sheet)不在本草案(⑦ §8.4 已定形,
与 ③ 草案的全屏浮层**不合并**——⑦ §13.2 R-4 的不抽公共组件裁定继续有效)。

---

## 2. 组件一:列表行(`ChatListRow`)

### 2.1 ① layout 结构(⑦-r2 D15 的三层化)

```
行(自定义三段测量布局;ui 公开 API 的子组合布局原语,非 m3 行组件)
 ├─ 槽:leading(头像叠层;调 AvatarStack,尺寸档 = list)
 ├─ 槽:body(标题在上、摘要在下的一列;列内无 spacing,摘要行数由调用点定)
 ├─ 槽:trailing-测量遍(子组合一次,取尾列宽 + 期望高)
 └─ 槽:trailing-终遍(固定成 inner 高,贴上下内缩;同一内容第二个 slotId 再子组合一次)
```

约束与测量策略(⑦ §16.3 逐字语义,重述):

1. `inner = max(leading 高, body 高, 尾列期望高, minHeight − 2×verticalPadding)`,0 兜底;
2. 行高 = `inner + 2×verticalPadding`,再夹进父约束的 min/max;
3. leading 与 body 在 `inner` 内垂直居中;trailing **固定 `inner` 高**——
   这是「时间戳置顶 + 徽标置底」能成立的前提(m3 行给尾列的是宽松高,摊不开,
   ⑦ §16.1 实测红样);
4. body 可用宽 = 行宽 − 左右内缩 − leading 宽 − 尾列宽 − 两条 slotGap
   (所以尾列必须先量一次——同一 `Measurable` 量两次抛异常,⑦ §3.13,
   这是子组合布局 + 双 slotId 的存在理由);
5. 尾列每次测量被组合两遍(代价记账,⑦ §16.4);
6. 底色走 `Modifier.background` 挂行自身 modifier 链(行自实现后没有 m3 Surface
   遮挡层,G11 翻转的语义)。

### 2.2 ② 原理(⑦ 主票 D1/D11 + ⑦-r5 的三层化)

- **绘制次序**:底色(background,链上位)→ 内容(四槽)→ 无覆盖层。
  修饰符链 = `background → combinedClickable → semantics`(⑦ §16.4 逐字序)。
- **指针栈**:行上至多一个指针输入来源(`combinedClickable` 独占;叠第二个选择器
  吃长按,⑦ §3.1 2×2 探针证死)。`clicksEnabled`(⑦-r5)单向驱动它的
  `enabled`:滚动中单击与长按都不回调(⑦ §19.2;M-5 实测侧滑层禁用时横拖会
  派发成点击,所以滚动期两层同关是唯一解)。
- **选中态**:`selected` 形参单向驱动两处——语义 `selected`(`this.` 限定,编译要求)
  与底色;两处同源(I-2)。`Role.Button` 不改(⑦ §5.2)。
- **手势面**(测试):点击/长按打 `conversation_list_item_*` 满宽节点;
  滑动/揭示打 `conversation_list_reveal_*`(⑦-r4 C-19 的分工,行坐在会偏移的那层里)。

### 2.3 ③ 视觉数值表

**几何(现网契约,`current-code`/`us` 混档)**

| 项 | 值 | provenance | 证据 |
|---|---|---|---|
| 行水平内缩 | 16dp | `us`(⑦-r2 裁定「水平 16」) | `MessagingRow.horizontalPadding` |
| 行垂直内缩 | 12dp | `us`(同上「垂直 12」) | `MessagingRow.verticalPadding` |
| 行最小高 | 64dp | `us`(同上;44dp 头像行实测 68dp) | `MessagingRow.minHeight` |
| 槽间距 | 16dp | `m3-default`(1.4.0 行组件的 leading 尾/尾起内缩,换实现前的观感) | `MessagingRow.slotGap` |
| 失败徽标 | 18dp | `current-code` | `MessagingRowBadge.failureIcon` |
| 未读点外圈/环/芯 | 10dp / 2dp / 8dp | `current-code` | `MessagingRowBadge.*` |
| 摘要行数 | 已读 1 / 未读 2 | `us`(⑦-r2 裁定维持现网) | 调用点 |
| 摘要与标题间距 | 列内无 arrangement,靠既有调用点形状 | `current-code` | ⑦ §8.1 内容不改 |
| 列表页头像档 | 44dp(既有调用点) | `current-code` | `MessagingAvatarSize.list` |

**参照对照(`stream-measured`,双值并列,C5/C6 登记用)**

| 项 | 参照值 | 与现网的差 |
|---|---|---|
| 列表页头像 | 48dp,四周内缩 16dp(内容高 80dp) | 头像大 4dp、内缩大 4dp;**维持现网** |
| 标题/预览间距 | 4dp(列级 spacing) | 现网由调用点形状承担;维持 |
| 组内行距 | 2dp(标题与预览行间) | 同上 |
| 选中态 | 实底色(工具选中档) | 现网 `surfaceVariant`,同语义 → C5 |
| 聚焦态 | 2dp 描边 | 现网无聚焦语义;不做 → C5 |
| 圆角 | 行裁 12dp(选中底色随裁角) | 现网行不裁角(全宽底色);**差异登记** |
| 标题字档 | 小标题档 | 现网调用点既有字档,不改 |
| 时间戳字档 | 说明档 + 三级文本色 | 现网 labelSmall + onSurfaceVariant,同语义 |

### 2.4 无障碍语义与最小触达

照 ⑦ 主票 §5.2/§5.3 的既有结论,三层化重述:

1. 语义:行合并后代;`selected` 上收可读(③-r2 PT-B6 同族事实);tag 查询带
   `useUnmergedTree`。
2. 朗读:role = Button(非复选框,⑦ §5.2);点击/长按标签由调用点串给
   (⑦-r3 交付的 `openLabel`/`optionsLabel` 形参面)。
3. 触达:行高 ≥ 64dp(`minHeight`);内部子槽无独立点击面(整行一个指针栈)。
4. 触觉:无(行面无长按触觉;参照同)。

### 2.5 测试锚

T1–T5、T13、T16–T18、T19(⑦ §10.1 + §16.5 + §19.4)原样;令牌锁
`row geometry scale is 16 12 64 16` + badge 档取值锁照旧。**无新增**。

---

## 3. 组件二:reveal-in-place 侧滑(`ChatSwipeToReveal`)

### 3.1 ① layout 结构(⑦ §17.3 的三层化)

```
容器(Box;满宽)
 ├─ 揭示层(画在内容层之下;单动作 = 满条一块;双动作 = Row 两格,
 │   尺寸 = matchParentSize()(BoxScope 成员,不可 import——⑦ §3.12)
 │   或 双格 Row 两只 width(actionCell) 格;判据 = state.targetValue,
 │   拖拽途中就露出(⑦ §3.6-4);阈值以内的小幅拖拽不画(阈值门的连带后果,⑦ §3.10-3/R-6))
 ├─ 内容层(被拖走的那层;修饰符链序 = offset 在前、anchoredDraggable 在后
 │   ——D22/§3.14 实测:反序时拖拽层自身满宽停在原位,让出的那一条的触摸全被吃掉)
 └─ shield 层(只在停稳开启时存在,画在最上;matchParentSize + 按开启侧扣掉
     revealLimit 的 padding + anchoredDraggable(反划能关/换边)+ clickable(点正文只收回)
     ——⑦ §3.15/D19;两层命中区不相交,坑 9 的例外条件)
```

### 3.2 ② 原理(⑦-r3/r4/r5 的三层化)

- **状态机**:`AnchoredDraggableState`,锚 = 静置 0 / 两侧 ±revealLimit;
  阈值判定挂 `confirmValueChange`(读实时位移;`positionalThreshold` 两入口实测是死的,
  只能收紧不能放松 ⇒ 不变式 `threshold >= revealLimit/2`,⑦ §3.10)。
  `remember(limitPx, thresholdPx)` 带 key(density 变化重锚,⑦-r3 C-3)。
- **驻留(reveal-then-tap,D16)**:落位后**没有任何东西**把行收回;执行挂在
  **动作格自己的 onClick**。收回四路:点动作格 / 点正文(shield)/ 反手一划 /
  Screen 换清 `revealed`。
- **受控互斥(D17/D23/D24)**:组件收 `revealed`/`onRevealedChange`(无默认值);
  推流 `snapshotFlow → drop(1) → distinctUntilChanged → collect`(首帧不报,T27);
  拉流 Effect 按 `revealed` 动画到位。调用点写回按**行 id 过滤**(无条件写会
  两行同关,⑦ §18 双行锁红证);调用点自己的整屏收回(多选态/滚动开始)才
  **无条件写 null**(D25,两条路不许混)。
- **滚动互斥(⑦-r5,D25/W15)**:`scrolling = listState.isScrollInProgress`;
  `suppressReveal = selectionMode || scrolling` 一只 Effect 无条件清 `revealed`;
  `swipeable = !suppressReveal`;`clicksEnabled = !scrolling`。
  测试手势必须**多跳拖拽**(单跳 `isScrollInProgress` 无帧可观察,M-7)。
- **门闩教训**:程序驱动的开合**不需要**给阈值门开例外(库把门问两处,
  收敛后那次读到锚点值;加闩与不加读数相同 = 空转机器,不写,⑦-r3 C-13)。
- **嵌套点击纪律**:附件类子槽显式转传长按(③ D6 同族;气泡的教训,行面同理适用)。

### 3.3 ③ 视觉数值表

**现网契约(`current-code`/`us`)**

| 项 | 值 | provenance | 证据 |
|---|---|---|---|
| 揭示上限(revealLimit) | 96dp | `us`(⑦ 令牌算术:24+24+余量;`revealLimit > threshold >= revealLimit/2` 且 `>= backgroundPadding+iconSize` 且 `== 2×actionCell`) | `MessagingSwipe.revealLimit` |
| 触发阈值(threshold) | 56dp | `current-code` + `m3-default`(本仓行为可测,① R12 闭合) | `MessagingSwipe.threshold` |
| 背景内缩(backgroundPadding) | 24dp | `current-code` | `MessagingSwipe.backgroundPadding` |
| 动作图标(iconSize) | 24dp | `m3-default` | `MessagingSwipe.iconSize` |
| 双动作格宽(actionCell) | 48dp | `us`(= revealLimit/2;= 24 + 2×12 最小宽) | `MessagingSwipe.actionCell` |
| 图标命中列(测试采样/打点) | 距行缘 36dp(= 24 + 24/2) | `us`(T23/C-12 实测更正) | ⑦ §17.4 |
| 单动作外观 | 底色满条 + 图标按 24dp 内缩(D20:维持) | `us` | ⑦ §17.6 |
| 双动作外观 | 两格各 48dp、图标各自居中 | `us` | W13 |
| 删除侧底色 | `colorScheme.error` | `us`(D10) | ⑦ §4 D10 |
| 归档侧底色 | `colorScheme.secondaryContainer` | `us`(D11 同源) | ⑦ §6.2 |
| 换边行程 | 从当前锚点起算 `revealLimit + threshold`(152dp),只拖阈值 = 关回去 | `us`(C-11 实测更正) | ⑦ §17.4 T22 |

**参照对照(`stream-measured`,双值并列,C1/C2/C3/C4 登记用)**

| 项 | 参照值 | 与现网的差 |
|---|---|---|
| 揭示锚 | 关闭 0 / 打开 −动作条实测宽(自适应) | 现网固定 96dp → C1 |
| 动作格 | 80dp 宽 × 整高,图标 24dp 居中,格独立 clickable | 现网 48dp 格 → C2 |
| 动作色档 | 主强调档 / 表面档 / 破坏档(三个具名风格) | 现网两色 + error,同语义面 |
| 互斥机制 | 组件内注册表:id 登记/注销;一行开 → 其余收回;整列表关闭口 | 现网 Screen 受控 → C3 |
| 容器高 | 外盒按内容固有高撑满背景层;内容层不透明底色盖住关闭态的动作 | 现网 matchParentSize + 揭示层判据画 → C4 |
| 拖拽实现 | 同族锚定拖拽原语 + offset 先行(与 D22 同构!) | 一致(参照侧也把偏移放在拖拽之前——D22 的独立旁证) |
| RTL | 侧滑层不翻向(裸像素);滑回复层另有 RTL 分支 | 现网 R-3 不做 RTL,同位 |
| 阈值 | 未量出参照的触发阈值数字(其锚自适应,阈值行为不可比) | 现网 56dp 有行为锁 T8;维持 |

### 3.4 无障碍语义与最小触达

1. 语义:揭示格节点有 `OnClick`(⑦ §3.14 第 1 轮实测,合并/未合并两树都过);
   shield 只挂 `clickable`,揭示态**长按无接收者**(W12/T21b 钉死,浮层入口
   只有静置态长按一条)。
2. 朗读:动作格 `contentDescription` 由调用点点名(归档侧随模式变串、删除侧固定串,
   ⑦ §17.5 补充 2);**CD 是朗读面不是命中面**——语义合并把命中面并给整格,
   `performClick()` 会打在 shield 上(C-10 实测),测试按坐标打 36dp 列。
3. 触达:动作格 48dp 宽 × 行高(≥64dp)达标;单动作整条 96dp 可点但边缘 24dp
   死区(R-10 登记:`background→padding→clickable` 链序的推导,未实测;维持登记,
   修复属视觉 + 命中区裁定)。
4. 触觉:无(⑦ 未裁触觉;参照同;登记 §5)。

### 3.5 测试锚

T6–T12、T15–T27(⑦ §17.4 + §18.4 + §19.4)原样,期望序列按 ⑦ §18.3 的
`drop(1)` 后版本;组件级 T27 + feature 级双行锁的双向红证照 ⑦ §18.4。
**无新增锚**;C1–C4 若被用户翻案,受影响的锚逐条列出:C1 → T9(不变式)/T15/T23;
C2 → T9/T20;C3 → T25/T27 + 双行锁;C4 → T15。

---

## 4. 待实测清单

| # | 问题 | 死法预告 |
|---|---|---|
| PT-N1 | `IntrinsicSize.Min` 系容器高在本仓行形状下与 `matchParentSize` 是否等价(登记 C4 的旁证面,不落地) | 不等价也不改(现网有锁) |
| PT-N2 | 行点击反馈的观感(W5 挂账:删除无反馈写法后,涟漪是否可见/形状) | 无脸 → 真机复核 |
| PT-N3 | 单动作 24dp 边缘死区(R-10)的实测 | 死区实锤 → 修复属另票 |
| PT-N4 | 回收期揭示态(⑦ §13.2 R-7):滚出再滚回是否重开(D23 后机制已变,仍无实测) | 两选一前先量 |

---

## 5. 登记后续(⑦ §13.2 沿袭 + 参照对照新增)

- RTL 镜像(R-3)、单动作边缘死区(R-10)、净室门 G8 的厂牌字样盲区(R-11)、
  upstream 死锚族(R-12)、聚焦描边(C5)、行裁角(§2.3 参照对照)——
  全部维持「不做」,用户点名再裁。

---

## Inspiration (clean-room)

本票借鉴的是**行为与结构事实**:列表行是一块整幅可点面,头像、两行文本、
时间与徽标各居其位,选中给实底色;行可以在水平方向被拉开一条,背后的动作
从边缘露出来——拉开后**停住**,动作要**点**才执行,点正文或反向一划就合上;
同一时刻至多一行开着;列表滚动开始时,开着的那行立刻合上、滚动中的行不吃点击。
背景动作格是整高色块、图标垂直居中;拖拽层带着视觉一起走,命中区跟着偏移走
(参照侧同样把偏移放在拖拽之前)。参照的锚点取动作条实测宽、动作格 80dp、
跨行互斥靠组件内登记表——这些与本仓已锁的固定档/受控形状不同,已按
「双值并列、维持现网」登记进争议格清单。所有参照数字(`stream-measured` 各格)
来自对参照实现的逐项实测;未复制、未移植、未改名引用上游参照实现的任何源码、
类名、函数名、资源名、字符串字面量或包名。
