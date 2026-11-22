# 规格 ③(草案):气泡 + 长按操作浮层 + 共享元素过渡

> **状态:已裁定生效(2026-10-25 grilling Q1-Q11;替代 ③-r2 的实施载体,批2 开工依据)**
> 写票日期 2026-10-25。写票人 = 设计方 A。本草案按 `drafts/00-template.md` 的三层文体成文,
> 取代 ③ 现稿(含 §16 ③-r2)的**形态裁定**;③ §3 的实测事实与 §8.1/§16.2 的手势矩阵
> **继续有效**,本草案只重画「长什么样、怎么过渡」,不改手势归口与数据契约。
> 依据:chatui-spec-replan 票 Q5(③-r2 作废:浮层用 m3 下拉菜单实现不了,须设计气泡
> 共享元素动画)、ADR-0006(自绘路线 + m3 白名单)、ADR-0005 修订 2026-10-25
> (结构/原理/数值属事实可读可记;`stream-measured` 入 provenance 档)。
> 10 个未跟踪探针(Scratch*)的读数全部收进本草案 §8;探针文件交付时删净。

---

## 0. 争议格清单(2026-10-25 全部落定;未标注者按建议生效)

| # | 争议格 | 选项 | 裁定 | 影响面 |
|---|---|---|---|---|
| C1 | 气泡圆角基线:参照实测 20dp(尾角 0dp)vs 现网令牌 12dp(聚簇 4dp) | A 换 20/0(照参照)B 保留 12/4 C 折中(16/0) | **B**(Isolated 档像素不变是 I-5 锁住的既有契约;换档是全列表视觉重批) | §4.3 几何组、T5/T8、令牌 |
| C2 | 聚簇角语义:参照 = **只有组内最新一条**带尾角(其余全圆);现网 = 四档双缘收紧 | A 照参照(尾角只在最新一条)B 保留四档 | **A**;生效语义 = 基线 12dp + 最新一条尾角 0,4dp 双缘收紧档退役(T5 重写) | §4.1 层级树、§4.2 状态、T5 重写 |
| C3 | 气泡宽度上限:参照固定 264dp vs 现网 `screenWidthDp × 0.78` | A 固定 264dp B 保留 0.78 比例 C 比例但上限另设 | **B**(比例在分屏/平板自洽;264dp 在大屏太窄) | §4.3、T6 |
| C4 | 入向头像:参照 32dp、底对齐、仅组内末条显示、出向不显示 | A 本票落地(需 ②b 投影配合)B 维持 R-2 待裁 | **B**(维持 ③ §13.2 R-2 登记,不在本票顺手做) | §4.1 头像槽 |
| C5 | 浮层形态:参照 = 全屏覆盖窗(压暗 + 可选背景模糊)+ **整条消息预览**居中 + 动作卡在下 | A 照参照(含消息预览)B 只做动作卡(无预览,现网范围) | **A**(Q5 点名的「差太多」主要就是预览 + 过渡;无预览则共享元素动画没有落点) | §5 全节、§6 动画 |
| C6 | 共享元素过渡的实现:Compose `SharedTransitionLayout`(票面点名)vs 参照同款的手动位移插值 | A SharedTransitionLayout B 手动 graphicsLayer 插值 | **A**(票面点名 + BOM 2026.09 已稳定;B 作为 A 不可行时的退路留档,见 §5.2 PT-N3) | §6 |
| C7 | 动画数字 | A 照搬参照 B 本仓自定 | **裁定 = 参照值整体调慢 ~1.2×**(用户:稍慢一档,规避逐值照搬,真机有偏差再调)——具体值见 §5.3,provenance `us(调自 stream-measured)` | §6.3、§5.3 |
| C8 | 动作卡外观:参照圆角 8dp + 1.2dp 发丝描边 + 4dp 投影 + 项最小 250×40dp vs 现网 ③-r2 令牌 14dp/3dp/6dp(无描边、项高未定) | A 换参照组 B 保留 ③-r2 组 | **A**(现网组是探针渲染参数不是设计裁定) | §5.3、令牌面 |
| C9 | 背景模糊(API 31+ 的窗口后模糊,参照开了) | A 要 B 不要(只压暗) | **B**(模糊在本仓主题下观感未验,先压暗;留 A 为开关位) | §5.3 窗口组 |
| C10 | 浮层状态所有权:现网 D5 行局部 vs 参照全屏窗级(长按快照 + Dialog) | A 行局部状态 + 全屏窗内容 B 全屏窗级状态 | **A**(D5 的实测理由——外点 dismiss 不可测、行回收自灭——不因形态改变而失效;快照矩形由行在上报时携带) | §5.2 状态 |
| C11 | 反应(reactions)头部:参照浮层顶部有一排表情反应 | A 本票不做(动作卡 + 预览即可)B 做反应排 | **A**(反应面是独立产品裁,不在 ③ 范围;层级树留槽位) | §5.1 |

---

## 1. 范围

**是什么**:会话页气泡与长按操作浮层的视觉与形态重画,三层成文。

1. **气泡本体**(`:core:chatui` 既有原语,重写视觉层):聚簇形状、宽度上限、
   内边距、方向色、失败/待发状态行、emoji-only 形态。
2. **长按操作浮层**(`:core:chatui` 新形态):全屏覆盖窗 + 消息预览 + 动作卡;
   长按锚点快照;点外关闭;自绘(不用 m3 下拉菜单,不用裸弹窗内不可点的形态)。
3. **共享元素过渡**(Q5 点名缺口):气泡 → 浮层预览的进出场动画,含中断行为。

**不是什么**:

- 不动手势矩阵(③ §8.1 + §16.7.5 增补行照旧:整行命中、长按弹浮层、多选翻选、
  附件槽显式转传长按)。
- 不动选中态(③-r2 D18 四分支底色/文字/描边照旧)。
- 不动顶栏动作集的唯一真相、不动 SIM/meta 规则、不动数据面与 VM。
- 不做反应排(C11 建议 A)、不做引用回复气泡(独立票)。

---

## 2. 现状与差距(三层画像对照)

| 面 | 现网(current-code) | 参照实测(stream-measured) | 差距定性 |
|---|---|---|---|
| 气泡圆角 | 全部 12dp;聚簇尾侧 4dp | 全部 20dp;组内**最新一条**的一个底角 0dp | 形状语言不同 → C1/C2 |
| 宽度上限 | 屏宽 × 0.78 | 固定 264dp | → C3 |
| 气泡内边距 | `MessagingSpacing.s` 8dp(单值) | 内容区上下 8dp;正文左右 12dp;分区间距 8dp;组内行距 2dp | 参照按分区给了细粒度 |
| 浮层 | m3 下拉菜单(Q5 作废);③-r2 卡片化是渲染参数 | 全屏覆盖窗:压暗 0.7、消息预览居中、动作卡在下、点外关闭 | 形态重画 → C5 |
| 过渡 | 无(浮层瞬现) | 气泡从原位滑到浮层中心(250ms),预览/动作卡附随淡入 | Q5 缺口 → §6 |
| 锚点数据 | 无(浮层挂在气泡自己的组合位置) | 长按时记录该行**窗口坐标矩形**快照,浮层按快照定位与插值 | §5.2 |

---

## 3. 组件一:气泡

### 3.1 ① layout 结构

层级树(出向为例;入向镜像):

```
行容器(满宽 Box,手势层住这里——③-r2 D17 照旧)
 ├─ 气泡本体(Surface,宽度 wrap + 上限;命中区不含行空白)
 │   └─ 内容列(Column,水平对齐 = 方向派生)
 │       ├─ [可选] 图片附件位(裁角缩略,上限见 §3.3)
 │       ├─ [可选] 非图片附件行(标签文本)
 │       ├─ 正文文本(方向随内容;左右 12dp)
 │       ├─ [可选] 状态行(失败/待发;右对齐)
 │       ├─ ~~[可选] meta 行(时间 + 卡号;右对齐;聚簇抑制规则照旧 D7)~~(R7 推翻,→ §11:外置)
 │       └─ 底部垫高(隔离/组末 4dp;组内 2dp)
 └─ [可选] 头像槽(入向、组末;32dp 圆盘,底对齐——C4 建议 B 时本票不落地)
```

约束与测量策略:

- 行容器 `fillMaxWidth`,气泡 wrap 内容宽,`widthIn(max = 上限)` 挂在气泡本体
  (③ D13 的半边不变:上限是气泡的,不是整行的)。
- 手势层在满宽容器、`selected` 语义留气泡本体(③-r2 D17 的实测结论原样生效;
  tag 查询一律 `useUnmergedTree = true`,PT-B9)。
- 内容列**无** `verticalArrangement`:子项间隙由各自的垫高表达(③ §5.2 既有决定,
  避免双算);参照同构(参照也用「分区自带间距 + 底部垫高」,不用列级 spacing)。
- 聚簇形状(C2 建议 A 落地后):形状由「组内位置 + 方向」派生——组首与组中全圆;
  **组末(最新)一条**在对齐侧的**底角**收到 0,其余三角保持基线圆角。
  枚举仍可沿用现网四档,但派生式改为:只有 `Bottom`(最新)档出尾角,
  `Top`/`Middle` 不再收紧任何角。此改动使 `showsMeta` 与「收紧」脱钩:
  meta 抑制规则(与更新一条同簇则隐藏)**独立保留**(③ D7 的可见性规则不动,
  只是它不再等于「下缘收紧」)。

### 3.2 ② 原理

- **绘制次序**:底色(方向色)→ 内容列 → 选中描边(`Surface` 的 `border` 形参,
  ③ D9/h7 结论:单一形状真相)→ [失败] 顶部对齐侧的错误角标(参照把失败角标画在
  气泡右上/左上外缘,叠加在气泡之上;我们现网画在内容列里——本票维持现网,登记差)。
- **手势与状态**:照 ③ §8.1 真值表 + §16.7.5 增补行,一个字不改;长按回调整入口
  在行容器;haptic 在**回调入口**发一次(参照在行入口发长按触觉,叶子节点不重复发
  ——本票照此收口:触觉只发一次,由调用点的长按归口承担,进 §10 待实测)。
- **emoji-only**:参照对「纯 emoji 消息」**不画气泡**(裸 emoji 直接铺在行里)。
  本票建议照做(→ 并入 C2 的裁定面;不裁则维持现网「永远画气泡」)。
- **高亮/聚焦底色**:参照对「焦点/置顶」消息有一层可淡出的底色(淡出 2000ms)。
  本票**不做**(无此产品语义,登记 §9)。

### 3.3 ③ 视觉数值表

**几何**

| 项 | 值 | provenance | 证据 |
|---|---|---|---|
| 气泡基线圆角(参照) | 20dp | `stream-measured` | §3.1 形状自述;参照档位表第 7 档 |
| 现网令牌(不变则沿用) | 12dp | `current-code` | `MessagingCorner.bubble`(锚:`ChatBubble.kt` 使用点) |
| 聚簇尾角(参照) | 0dp(直角) | `stream-measured` | §3.1:「组末一条对齐侧底角为 0」 |
| 现网聚簇(不变则沿用) | 4dp | `current-code` | `MessagingCorner.bubbleClustered` |
| 宽度上限(参照) | 264dp 固定 | `stream-measured` | §3.1「气泡 wrap + 上限」 |
| 现网上限 | 屏宽 × 0.78 | `current-code` | `MessagingBubble.maxWidthFraction` |
| 内容区上下边距(参照) | 8dp | `stream-measured` | §3.1 内容列自述 |
| 正文左右边距(参照) | 12dp | `stream-measured` | §3.1 正文自述 |
| 分区间距(参照) | 8dp(引用 messageSection 顶距) | `stream-measured` | §3.1 分区自述 |
| 组内行距(参照) | 2dp;组外 8dp | `stream-measured` | §3.1 组位置自述(同簇相邻行上下各 2dp,组首顶 8dp、组末底 8dp) |
| 现网气泡内边距 | 8dp 单值 | `current-code` | `MessagingSpacing.s` |
| 底部垫高(参照) | 组末/隔离 4dp;组内 2dp | `stream-measured` | §3.1 底部垫高自述 |
| 图片附件上限 | 200×240dp | `current-code` | `MessagingBubble.attachmentMaxWidth/Height`(原 `ConversationScreen.kt` 字面量) |
| 附件裁角 | 8dp(图片)/ 6dp(非图片行) | `current-code` | `MessagingShapes.attachment` / `thumbnail` |
| 选中描边宽 | 2dp | `current-code` | `MessagingBubble.selectionStroke` |
| emoji-only 字号 | 64sp | `stream-measured` | §3.2(纯 emoji/少量 emoji 消息的专用字号) |

**色彩**(映射到本仓 `colorScheme` 角色;映射本身 = `us`)

| 项 | 参照语义(`stream-measured`) | 本仓映射(`us`,现网即此) | 
|---|---|---|
| 出向气泡底 | 品牌强调色的浅阶(同色系容器) | `primaryContainer`(选中:`primary`,③-r2 D18) |
| 出向正文 | 同色系深阶 | `onPrimaryContainer`(选中 `onPrimary`) |
| 入向气泡底 | 中性表面阶(与页面底同族、略深/略浅一档) | `surfaceVariant`(选中 `secondaryContainer`) |
| 入向正文 | 主文本色 | `onSurfaceVariant`(选中 `onSecondaryContainer`) |
| 时间戳/meta | 三级文本色 | `onSurfaceVariant` |
| 失败/错误角标 | 错误强调色 | `error` |

### 3.4 无障碍语义与最小触达

1. 语义合并:气泡本体合并后代(现网 `combinedClickable` 自带);tag/`selected` 的
   两棵树行为按 ③-r2 PT-B6/B9 照旧;正文与 meta 的叶子位置断言必须取 unmerged
   (③ 交付期事实,merged 塌成同矩形)。
2. 朗读面:方向与发件人——参照把「谁发的」作为朗读前缀挂在正文/首个附件上,
   恰好念一次(有正文挂正文、无正文挂首个附件)。本票登记为待实测项(§10),
   本票内先保证现状不退化:`contentDescription` 全部由调用点资源串给(③ D16)。
3. 最小触达:气泡本体是内容 wrap,无独立最小触达要求(它不是按钮);
   头像可点时按 `MessagingAvatarSize` 档 + 调用点补偿(C4 未落地则无此面)。
4. 触觉:长按一次,入口发(§3.2),变异面进 §10。

### 3.5 测试锚

- T5(聚簇像素)按 C1/C2 裁定结果重写:采样点仍是「尾角内缩 2dp」算术
  (③ §3.8 的窗口推导照用),期望色随新形状换。
- T6(宽度上限)不变式:`widthIn(max = …)` 仍在气泡本体;若 C3 采 A,期望值换 264dp。
- T8(派生真值表)按 C2 重写:若采 A,`Top/Middle` 不再收紧任何角,
  meta 抑制与角解耦的断言(「`Top` 档角不收紧但 meta 仍隐藏」)**新增**。
- 令牌锁:凡 C1/C3 换档,`DesignTokenContractTest` 的取值锁同步改(关系式 + 取值两条)。

---

## 4. 组件二:长按操作浮层

### 4.1 ① layout 结构

```
覆盖窗(全屏 Dialog 窗体;窗面压暗;点窗外 = 关闭——整窗面就是「外」)
 └─ 全屏列(Column;~~垂直居中~~(R5 推翻,→ §11);水平对齐 = 消息方向;四周 8dp;系统栏避让)
     ├─ [槽位,本票不实现] 反应排(→ C11;参照在预览上方)
     ├─ 消息预览(复用气泡三层原语;预览态:~~页脚关闭~~(R7 推翻,→ §11:外置说明件照画)、
     │   聚簇位置按被长按那条的快照;
     │   ~~两侧内缩按方向:入向起点侧 56dp / 出向终点侧 16dp~~(R12 推翻,→ §11.6:
     │   横向 = 整栈方向侧边对齐锚快照同侧边);预览自身可纵向滚动——
     │   内容高于视口时在预览框内滚,不撑破浮层;预览上盖一层透明点击面 = 点它也关闭;
     │   正文包 SelectionContainer(R6,→ §11))
     └─ 动作卡(Surface:圆角 8dp;背景 = 高一档的表面色;投影 4dp;发丝描边 1.2dp)
         └─ 动作项 × N(行;最小 250×40dp;宽 = intrinsic min;图标 + 文本 + 尾图标槽)
             └─ [项间] 分隔线(可选;左右满宽、上下 4dp)
```

- 动作项文本 `weight(1f)`,卡宽由**最长项**决定(intrinsic min 宽)。
- 系统文本选择菜单项(③-r2 D21/D23 的自绘 provider 产物)在动作卡内**正文之下、
  动作之上**就地渲染——该契约随浮层形态迁移:正文进预览后,选择菜单渲染在
  **预览正文所在的作用域**(provider 作用面仍只圈正文,D23 不变)。
  ⚠ 这一条与 ③-r2 的「同一个下拉窗口内共存」实测(PT-T1)形状不同:新形态里
  选择菜单是否随预览进全屏窗、locals 是否穿透 Dialog,是**待实测**(§10 PT-N1)。
- 预览**不复用列表行组件**:它没有手势、没有选中态、没有 meta 聚簇推导以外的状态;
  只复用气泡三层原语 + 附件/文本内容。正文的"按 body != null 渲染(空串也画)"既定
  行为(`3599af6c`,⑤ 手改登记见 05 草案 §8)由预览的气泡原语继承。

### 4.2 ② 原理

- **锚点快照**:长按归口在打开浮层**之前**记录该行的窗口坐标矩形
  (布局回调挂行容器,长按时取 `positionInWindow` 快照;随打开事件一起上交)。
  快照是**值**不是状态:浮层开着期间列表滚动不追随(参照同语义;预览是复制品,
  不与原行联动)。回收期行为(浮层开着、行滚走)由全屏窗天然免疫——窗在,预览在。
- **状态所有权**(C10 建议 A):`expanded` 等价物仍由**行**持有(③ D5 的实测理由
  不变);快照矩形与被选消息 id 作为**打开事件载荷**交给浮层宿主(会话页顶层挂
  全屏窗,窗内容 = 载荷渲染)。行回收 → 状态与窗同灭。
- **关闭路径**(三条,都要有):点窗外(整窗面静默点击面,无涟漪)、点动作项
  (动作自己关闭)、系统返回(Dialog 窗体自带)。点**预览**也关闭(参照语义,
  预览上的透明点击面)。出窗动画播完才回调关闭(§6.3 中断条款)。
- **绘制次序**:窗压暗层(窗体属性)→ 全屏列 → 预览 → 动作卡(z序天然由组合序,
  预览 `zIndex(-1)` 语义 = 允许反应排将来叠上来,本票无反应排则等价于普通序)。

### 4.3 ③ 视觉数值表

**窗口**

| 项 | 值 | provenance | 证据 |
|---|---|---|---|
| 窗面压暗 | 0.7 | `stream-measured`(C7 建议 A) | §4.2 |
| 背景模糊半径 | 50px(平台 API 31+;C9 建议 B = 先关) | `stream-measured` | §4.1 |
| 窗体动画 | 平台窗动画关闭,全部由组合层承担 | `stream-measured` | §4.2(出窗时序必须由我们播完) |
| 全屏列四周内缩 | 8dp | `stream-measured` | §4.1 |
| 系统栏避让 | 有(窗口内容避开状态栏/导航栏) | `stream-measured` | §4.1 |

**预览**

| 项 | 值 | provenance | 证据 |
|---|---|---|---|
| 入向预览起点侧内缩 | 56dp | `stream-measured` | §4.1(给反应排留位的呼吸距) |
| 出向预览终点侧内缩 | 16dp | `stream-measured` | §4.1 |
| 预览与动作卡间距 | 8dp | `stream-measured` | §4.1 |
| 预览页脚 | 关闭 | `structure:stream` | §4.1 |

**动作卡与动作项**

| 项 | 参照值 | 现网值 | 采纳建议 | provenance |
|---|---|---|---|---|
| 卡圆角 | 8dp | 14dp(`MessagingOverlay.cardCorner`) | 参照(C8) | 参照 `stream-measured`;现网 `current-code` |
| 卡背景 | 高一档表面色 | `surfaceContainerHigh` | 同(角色一致,档名不变) | 参照 `stream-measured`(亮色 = 白底、压暗层之上浮起);现网 `current-code` |
| 卡投影 | 4dp | 6dp | 参照(C8) | 同上 |
| 卡描边 | 1.2dp 发丝(次级描边色) | 无 | 参照(C8) | 参照 `stream-measured`;色映射 `us` |
| 项最小宽 | 250dp | 未定 | 参照 | `stream-measured` |
| 项最小高 | 40dp | 未定 | 参照;触达另算 | `stream-measured` |
| 项水平内缩 | 12dp | `MessagingSpacing.s` | 参照 | 参照 `stream-measured`;现网 `current-code` |
| 项内图标-文本间距 | 8dp | — | 参照 | `stream-measured` |
| 项文本 | 强调正文档 | `bodyMedium` | 映射 `us`(参照档名不入仓) | — |
| 项图标 | 默认图标档(24dp) | 18dp(`MessagingOverlay.iconSize`) | 参照 24dp(C8 连带) | 参照 `stream-measured` / m3 默认;现网 `current-code` |
| 项色:常规 | 文本主色 / 图标次级色 | — | 映射 `us` | `stream-measured` 语义 |
| 项色:破坏性 | 错误强调色(文本+图标同色) | — | 同 | `stream-measured` 语义;映射 `us` |
| 项色:禁用 | 禁用文本色(同色) | — | 同 | `stream-measured` 语义;映射 `us` |
| 分隔线 | 左右满宽、上下 4dp、次级描边色 | — | 参照 | `stream-measured`;映射 `us` |

### 4.4 无障碍语义与最小触达

1. 窗面挂 **paneTitle**(参照语义:浮层是一个可朗读的面,标题 = 动作菜单语义;
   具体串由调用点资源给)。
2. 动作项:整行可点;朗读 = 图标 contentDescription(可空)+ 文本;
   破坏性动作在朗读里带破坏性提示(stateDescription,串由调用点给)。
3. 最小触达:项高视觉 40dp < 48dp 档——**触达补偿**:项的最小高度维持 40dp 观感、
   可点命中面扩到 48dp(命中区与视觉分离,Modifier 层表达;待实测 §10 PT-N2:
   40dp 行 + 命中补偿在合并语义下的查询面)。
4. 点外面无涟漪(静默关闭);预览上的透明点击面**不进语义树**(避免「可点的消息」
   误朗读)。

### 4.5 测试锚(含探针读数落点)

- 动作卡像素脸:PT-S4/S6/S7a/S7b 的结论迁移——显式容器色有像素脸
  (整层命中数 ≥ 1000 的阈值,离 6683 与 0 两头都远);tag 挂卡层、
  采样避开文本叶子(PT-S6:`unmerged` 文本中心是字形色)。
- 几何脸:PT-S3(带图标项的标签左缘比无图标项右移)→ 换 24dp 档后读数重测。
- 点外关闭:参照形态下点外 = 全窗面真实触摸,**可测**(与 m3 下拉的不可测相反
  ——那是 ③ §3.3 b4/b5 的旧事实,随形态作废);T「点窗外 → onDismiss 恰好一次」新增,
  用绝对坐标打全窗面边缘(`onRoot()` + 坐标,PT-R1 的手法)。
- 预览内容脸:预览里的正文节点可命中(PT-T1 的 `bodyStillFindable` 半边);
  ~~页脚不出现(新锁)~~(R7 推翻,→ §11:预览说明件与列表行同款,计数变两份)。
- 状态机脸:PT-A6 的「不关不收、关了才收、关后项集归空」三条 + PT-T1 的
  同窗共存照搬(provider 契约不因形态变;§10 PT-N1 只影响 provider 的**作用域**)。

---

## 5. 共享元素过渡设计(Q5 缺口的正面回答)

### 5.1 ① 边界(什么参与共享)

- **共享对**:列表里的**气泡本体**(§3.1 的 Surface)↔ 浮层里的**消息预览气泡**
  (§4.1)。键 = 消息 id(唯一、稳定、与数据同源)。
- **作用域**:`SharedTransitionLayout` 挂在会话页根(包住消息列表 + 浮层宿主);
  列表侧气泡标 `sharedElement`(键 + 可见作用域 = 浮层关闭态),浮层侧预览标
  `sharedElement`(同键、作用域 = 浮层开启态)。两侧**同时只有一个**在组合里:
  开浮层时预览进组合、原气泡仍在列表组合中——用「作用域互斥」表达
  (`isTransitionActive` 或以浮层开启布尔作 scope key;实现细节在生效稿定形,
  本草案钉死的是边界与键)。
- **不参与共享**:meta 行、状态行、选中描边(预览无选中)、动作卡与反应排
  (它们走附随动画,§5.2)、头像(预览内头像直接随气泡走,不单独建键)。

### 5.2 ② 相位与驱动

参照的语义(行为级重述,数字见 §5.3):

1. **进入**:两条并行轨——
   - **位移轨**:预览气泡从「快照矩形」滑到「浮层内实测位置」。水平分量按方向
     取边:入向对**左缘**插值、出向对**右缘**插值(哪侧贴边就对哪侧,视觉上
     气泡「从原位滑过来」而不是斜穿);垂直分量 = 原顶到目标顶 + 滚动补偿
     (浮层开着时列表若滚动,快照与实位的差被补偿进插值——参照用滚动偏移修正)。
   - **附随轨**:动作卡(以及将来的反应排)淡入 + 纵向滑入(自上/自下各一档)。
2. **退出**:附随轨先收(短),位移轨后收(与进入同长、延迟一拍)——「卡片先走,
   气泡归位」。
3. **中断**:关闭在动画进行中被再次触发时,**单飞**:第一次触发的出场动画播完
   才回调关闭(不可取消上下文里播),后续触发被吞(参照有单次闸;闸的语义 =
   「出窗动画期间窗还在,只是不再响应」)。进窗动画无中断面(进窗期间不响应
   点外 = 同一扇闸)。
4. **SharedTransitionLayout 实现(C6 裁定 A)**:位移轨由共享元素边界 + 进入/退出
   过渡 spec 承担(`SharedTransitionLayout` + 两侧 `sharedElement` 同键,
   过渡 spec = §5.3 的时长/曲线);附随轨用浮层内的 `AnimatedVisibility`
   (淡入 + 偏移,数字同 §5.3);窗压暗淡入淡出挂在窗体属性或窗面背景色动画上
   (实现选其一,生效稿定)。**退路(C6-B)**:若共享边界在 Dialog 窗体上
   不可达(SharedTransitionLayout 与 Dialog 是两个渲染树——**待实测 §10 PT-N3**),
   退回参照同款手动插值:预览在 graphicsLayer 上按快照→实测位移插值,
   数字与相位完全同 §5.3。PT-N3 先行,选型依读数,不双实现。

### 5.3 ③ 动画数值表(2026-10-25 裁定:整体调慢 ~1.2×,provenance `us`;参照原值保留可溯)

| 项 | 裁定值 | provenance | 参照原值(stream-measured) |
|---|---|---|---|
| 位移动画时长 | **300ms** | `us`(调自参照 ×1.2;真机偏差再调) | 250ms |
| 位移曲线 | 快出慢入标准曲线 | `stream-measured`(曲线族,非逐值) | 平台标准缓动族 |
| 附随淡入时长 | **180ms** | `us`(×1.2) | 150ms |
| 附随延迟(进) | **150ms** | `us`(×1.2) | 120ms |
| 附随淡出时长 | **120ms** | `us`(×1.2) | 100ms |
| 位移退场延迟 | **80ms** | `us`(×1.2) | 60ms |
| 附随滑入偏移 | 上下各 24dp | `stream-measured`(距离量,未调) | 24dp |
| 压暗淡入 | 未实测(随窗体出现) | `待实测` | —(PT-N4) |

---

## 6. 探针读数汇总(10 个 Scratch 文件 → 数值层素材)

> 读数原文逐条见 ③ §16.2–§16.6(已落盘);本节按三层归位,标「已入格」的表示
> 上文表格已引用。探针交付时删净,门禁防回归。

| 探针 | 读数(要点) | 归位 |
|---|---|---|
| ScratchRowHit(PT-B1/B2/B3) | 手势上提满宽容器后:行空白单击/长按送达 `[row-tap]/[row-long]`;现网空白零回调;子节点点击仍优先 | 已入 §3.1/手势矩阵(③-r2 D17 证据) |
| ScratchRowHit(PT-B4/B5) | `Surface` 的 `contentColor` 形参可编译可渲染;现网选中只描边不改底色(`inside(h-5)=surfaceVariant`) | ③-r2 D18 证据(本票不改选中态) |
| ScratchGestureHoist(PT-B6/B7/B9/B10) | tag 不上收、`selected` 上收;unmerged 捕获仍是气泡尺寸;长按文本/空侧坐标可达父级手势层 | §3.1/§3.4、测试手法 |
| ScratchOverlayStyle(PT-S1/S2) | 下拉卡片四形参 + 项图标形参在;11 只角色色齐解 | §4.3 色彩组的角色存在性前提 |
| ScratchOverlayCard(PT-S3/S4/S5/S6/S7a/S7b) | 图标项标签右移 48dp;卡色像素可采样;文本叶子中心是字形色;显式卡色整层命中 6683 vs 默认 0 | §4.5 测试锚 |
| ScratchTextToolbar(PT-A1…A7) | 长按选中外必炸(magnifier);新菜单路径默认开;旧工具条无加项钩子;两 local 默认 null;自绘 provider 全契约绿 | §4.5 provider 契约(③-r2 D21/D22 证据) |
| ScratchContextMenuDefault(PT-D1…D4) | flag 默认 true;工具条方法面无 item;状态枚举两档 | 同上 |
| ScratchInlineContextMenu(PT-T1/T2) | 系统项与浮层项同窗共存可派发;框架图标 id 解不动(只画标签) | §4.1 选择菜单位、§4.5 |
| ScratchNativeSelection(PT-C1) | NATIVE 图形模式也救不了长按选中路 | §4.5(真机复核面) |
| ScratchOverlayIconSet(PT-F1) | 7 只浮层图标名在 feature 侧全解析 | ③-r2 D20 证据(图标仍由调用方传) |
| ScratchRowHitScreen(PT-R1/R2) | 真实会话页绝对坐标打法可信;现网空白侧零回调(现网反证) | 测试手法 + ③-r2 D17 产品面 |

---

## 7. 门禁草案(意图清单;生效稿定形命令)

- G-03-1 白名单外 m3 符号零命中(ADR-0006;pathspec 圈本票两个交付文件)。
- G-03-2 裸 `Popup` 不回归(③ G10 的形态半边随 Q5 作废,新写法:全屏窗体类
  符号白名单内;具体锚生效稿定)。
- G-03-3 净室宽 pathspec 零命中(README 约定)。
- G-03-4 浮层/气泡文件零裸 dp、零 `android.*` import(③ G12 延续;窗体压暗/模糊
  是平台常量,走令牌注释申报)。
- G-03-5 探针删净(`Scratch*` 类名零命中)。

---

## 8. 白名单(超出即超纲)

| # | 变更 | 性质 |
|---|---|---|
| W-03-1 | 气泡圆角/聚簇语义按 C1/C2 换档(或维持) | 视觉(裁定后 T5/T8 重写) |
| W-03-2 | 浮层从 m3 下拉改为全屏覆盖窗 + 预览 + 动作卡 | 交互 + 视觉(Q5) |
| W-03-3 | 新增共享元素过渡(进出场 + 中断单飞) | 交互(Q5) |
| W-03-4 | 点外关闭成为**可测**契约(旧不可测事实作废) | 测试面 |
| W-03-5 | 动作卡外观换参照组(圆角 8dp、描边 1.2dp、投影 4dp、图标 24dp、项 250×40) | 视觉(C8) |
| W-03-6 | emoji-only 不画气泡(随 C2) | 视觉(待裁) |

---

## 9. 登记后续

- 反应排(C11-B)、引用回复气泡、失败角标外置(§3.2)、高亮淡出底色(§3.2)、
  长按 haptic 入口化(§3.2/§10)、`createComposeRule` v1→v2(③ §13.2 R-7 沿袭)。

## 10. 待实测清单(落地前先量,读数回填;2026-10-25 实现方探针已回填,探针文件删净)

| # | 问题 | 读数(2026-10-25 落地前探针,`:core:chatui` Robolectric sdk34 NATIVE) |
|---|---|---|
| PT-N1 | 全屏窗体里 locals(文本选择菜单两只 provider)是否穿透 Dialog 组合树 | **穿透**:根组合 `CompositionLocalProvider` 提供的自定义 local,Dialog 内容里读到原值(`inside=passed-from-root`)。→ provider 作用域将来可挂屏根;本票不实施 provider(登记 §9) |
| PT-N2 | 40dp 视觉行 + 48dp 命中补偿的语义/查询面 | 48 命中容器 + 40 视觉行(内容居中):合并语义把补偿面并给**可点容器**(merged 文本节点 bounds = 48 档;视觉 40 档只在 unmerged 树,tag 不上收)。48 面上 4dp 带(视觉外)真实触摸**命中**。→ 命中补偿用「48 命中容器 + 40 视觉内容居中」表达,tag 查询一律 unmerged |
| PT-N3 | `SharedTransitionLayout` 与 Dialog 窗体是否同渲染树可用 | **不可用**:Dialog 侧挂 `sharedElement` 在 lookahead 放置期抛 `IllegalArgumentException: layouts are not part of the same hierarchy`(`findCommonAncestor`→`localLookaheadPositionOf`)→ **采 C6-B 手动插值退路**。机制补读:`onGloballyPositioned` 放在 `graphicsLayer` **之前**的观测点不含层位移(读数 0,0,60,30,translationX=100 未计入)→ 插值量测点放层前;另实测 Dialog 全窗面绝对坐标真实触摸可命中(`dimBounds=(0,0,320,470)`,边(1,1)触摸命中) |
| PT-N4 | 窗面压暗的淡入是否需要自绘动画 | **需要自绘**:compose Dialog 窗体自带平台压暗 `dimAmount=0.6` + `FLAG_DIM_BEHIND` + 平台窗动画(`windowAnimations=16974591`),与裁定(0.7 压暗、平台窗动画关、淡入组合层承担)不符 → 组合内清零窗体属性(`windowAnimations=0`、`dimAmount=0`),压暗 0.7 自绘、淡入淡出同位移动画轨(300ms/80+300ms,`us`) |
| PT-N5 | 长按 haptic 在 Robolectric 的观测面 | 组合内 `LocalHapticFeedback` 发出的触觉在 `ShadowView.lastHapticFeedbackPerformed` **读不到**(-1),而直接 `View.performHapticFeedback` 可读(=0)→ compose 触觉路径在 Robolectric 无观测面,**真机复核条款**;本票现有触觉行为不动(无触觉代码) |
| PT-N12 | 预览"透明点击面"的实现形态(草案 §4.1 原文 = 兄弟层覆盖) | **实现裁定:点击面与滚动共栖同一节点**(`pointerInput` 挂滚动容器;兄弟层会盖住滚动手势)。§4.1 的"上盖一层"措辞以此为准修订;语义面结论不变(点击面不进语义树) |

---

## 11. 真机反馈修订(2026-10-26,用户)

> 用户真机冒烟后五条反馈(R5–R9)。本节为这些面的**生效裁定**;正文被推翻的句子以
> 删除线留档(§3.1 层级树 meta 行、§4.1「垂直居中」与「页脚关闭」、§4.5「页脚不出现」),
> 不回改。③ §3/§8 的实测事实与手势矩阵不受影响;§10 探针读数照旧有效。

### 11.1 逐条裁定

| # | 反馈 | 裁定(替代语义) | 落点 |
|---|---|---|---|
| R5 | 浮层应贴近**原始气泡位置**,按归属方向对齐——不是屏幕中心 | §4.1 的「全屏列垂直居中」推翻:预览 + 动作卡的摆放以**锚点快照矩形**为基准。垂直:预览顶 = 快照顶,越界在窗内 clamp;水平:按消息方向对齐同侧——出向贴右缘内缩 16dp、入向贴左缘内缩 56dp(**沿用 §4.3 两侧内缩语义**)。动作卡贴预览下方(间距 8dp),底越界 = **整体上移** clamp(下界 = 窗底 − 窗 margin − 整栈高)。C6-B 位移插值的**目标位**随之 = 该锚定位置,不再插到屏中心;插值算式(方向取边 + 顶到顶)不变 | `ChatBubbleActionOverlay`(锚定摆放纯函数 `anchoredOverlayOffsetY` 有独立单测) |
| R6 | 预览正文可长按**自由选择文本** | 预览正文包 `SelectionContainer`(自绘选择)。**只在预览侧**——列表行正文留裸(③ D1:选择容器在场时长按到不了指针栈),D1/D14 不翻;系统菜单 provider 面(③-r2 D21/D23)仍是登记后续(§9)。已知坑:Robolectric 长按选择触发 magnifier 原生炸(§6 PT-A1…A7)——测试走语义面,真机复核见 §11.4 | `BubbleMessageSections(selectableBody)`(仅预览传 true;容器挂 tag 作观测脸——foundation 1.12.1 的 SelectionContainer 不往语义树写 SetSelection,源码核对) |
| R7 | meta(时间 + SIM)**移出气泡**,外部底部小字;两类气泡(列表/预览)样式必须一致 | S7a.5 P-C「气泡元信息行画在气泡尾部」推翻:`ChatBubble`/`ChatBubbleCore` 不再渲染 meta 区段,调用点经 **footer 槽**在气泡**下方**渲染外部小字说明件;列表行与浮层预览**共用同一个自绘小件**(样式一致由同源保证),方向对齐(出向贴右、入向贴左)由槽宿主承担。聚簇抑制规则(D7:与更新一条同簇则整段隐藏)**语义保留**,判断仍在调用点(`cluster.showsMeta`);meta 在满宽手势层内——整行命中矩阵(③ §8.1)一格不丢。「页脚关闭/页脚不出现」两句随 R7 作废 | `ChatBubble(footer)` / `ChatBubbleCore(footer)` / 浮层 `previewFooter`;`BubbleMetaCaption`(feature 侧共用件) |
| R8 | 选中态要**改底色**(现状只描边) | ③-r2 D18 落地(§16.1 原文,现状从未实装——本条把缺口补上):四分支**显式 `when`**,全部走 `colorScheme` 角色——出向:container `primaryContainer`→选中 `primary`、文字 `onPrimaryContainer`→`onPrimary`;入向:`surfaceVariant`→`secondaryContainer`、`onSurfaceVariant`→`onSecondaryContainer`。描边**保留**(D18 = 底色 + 文字 + 描边**三处**,非底色取代描边):出向描边改 `onPrimary`、入向仍 `primary`(D18 ③ 原文逐字)。未选中两档零漂移 | `ChatBubbleCore` 色彩解析(像素脸:`(w/2,h-5)` 底色、`(w/2,h-2)` 描边带、字形扫描,照 ③ §16.3 PT-B5 算术) |
| R9 | 选中一条时按返回 = **先清选中**,再按才退出 | 会话页挂 `BackHandler(enabled = 选择态) { 清选中 }`;非选择态返回照旧(系统 → Activity 桥)。选择态顶栏的 Close 钮本就是「清选」语义,两处一致,不改 | `ConversationScreen`(BackHandler)+ 测试经宿主 dispatcher 派发真实返回 |

### 11.2 被推翻裁定清单

| 被推翻 | 原裁定 | 推翻者 |
|---|---|---|
| §4.1「全屏列垂直居中」 | 本草案 §4.1/§5.2 的浮层内容列居中语义(含 C5 采纳的参照「消息预览居中」形态) | R5(锚定摆放) |
| S7a.5 P-C「气泡元信息行」(meta 画在气泡尾部/内容列内) | `docs/tickets/s7a5-conversation-parity.md` P-C | R7(外置说明件) |
| 「选中只描边」现状(③ §16.3 PT-B5 实测 `inside(h-5)=surfaceVariant`) | ③-r2 D18 写了裁定但从未实装;③ §6 探针表「现网选中只描边不改底色」作为**历史读数**仍真 | R8(补实装;§6 读数不改) |
| 预览「页脚关闭」 | 本草案 §4.1/§4.5 | R7(预览说明件照画) |
| §4.3 浮层两侧内缩 56/16dp(R5 水平内缩句、2026-11-19 卡同档内缩的**实现**) | 参照「入向带 avatar 占位」列表几何的 stream-measured 量;本仓列表无 avatar、气泡贴 8dp 边,内缩把宽气泡浮层重心推过中线到另一侧 | R12(横向 = 锚快照方向边对齐 + 窗内 clamp;卡与预览**可见边对齐**裁定不变,实现改 Column 方向对齐) |

### 11.3 新增 `us` 数值登记

| 项 | 值 | provenance | 说明 |
|---|---|---|---|
| 外置说明件字号/色 | `labelSmall` + `onSurfaceVariant` | `us`(沿用原 meta 行档位,位置外置、档位不动) | R7 |
| 说明件与气泡间距 | 说明件自带 `padding(top)` = 4dp | `us` | R7:**复审更正**——垫高档是气泡**内部**呼吸(bottomLift 在内容列尾),不构成外部间距;外部间距由说明件自带上 padding 单源承担(4dp 恒定);聚簇行内 2dp 垫高差属气泡内面,与说明件无关 |
| 锚定 clamp 边界 | 窗 margin = `MessagingOverlay.windowMargin`(8dp) | `us` | R5:§4.3「全屏列四周内缩 8dp」在锚定形态下收窄为**水平内缩 + 垂直 clamp 边界**两用;两侧内缩 56/16 沿用 §4.3 原档 |
| 无锚点回退 | anchor == null 时垂直居中(旧语义) | `us` | R5:降级路径(测试/stub 调用形状),产品路径恒有快照 |
| 选择容器 tag | `message_preview_selection_container` | `us` | R6:观测脸(非视觉) |

### 11.4 真机复核条款(本票遗留)

| 面 | 缘由 |
|---|---|
| 锚点坐标系 | 快照矩形 = **应用窗口**坐标(`boundsInWindow`),浮层是独立 Dialog 窗——两窗原点差(状态栏等)在真机上的表现需复核;若预览垂直位置整体偏移一个状态栏高,修法 = 浮层侧用 `LocalView.getLocationOnScreen` 做原点换算(Robolectric 两窗同原点,测试测不出) |
| R6 选择手势 | `SelectionContainer` 在预览内的真机长按选择(拖拽把手、系统菜单)——Robolectric magnifier 炸点(③ §6)只允许语义面覆盖 |
| R9 返回手势 | BackHandler 经 dispatcher 的真实返回已在 Robolectric 派发;真机复核 = 系统手势导航(预测性返回)下「先清选、再退出」的表现 |
| R7 说明件间距 | 聚簇行 2dp vs 组末/隔离 4dp 的垫高档差在说明件下的观感(§11.3 登记) |

### 11.5 真机反馈修订(2026-11-20,用户):浮层与气泡各在一边(R11)

> 用户真机反馈:长按后的悬浮气泡与动作菜单样式正确,但总是偏到对话气泡的**另一侧**;
> JVM 截图测试(LTR)正常。怀疑反向布局(`reverseLayout`)——排除:reverseLayout 只翻
> 纵轴,水平镜像只能来自两窗的布局方向不一致。

**机制(探针实测 + Compose ui 1.12.1 源码核对)**:`Dialog` 读调用侧
`LocalLayoutDirection.current` 交 `DialogWrapper.setLayoutDirection()`(设窗体 View 方向),
但 Dialog 组合的 `LocalLayoutDirection` 取自窗内 `AndroidComposeView.layoutDirection`
(`ProvideCommonCompositionLocals`:`LocalLayoutDirection provides owner.layoutDirection`)——
初值 = 窗体 context 的 locale 方向,此后**只**由 View 级 `onRtlPropertiesChanged` 回调链更新
(`AbstractComposeView` 向子 View 急转)。回调链不触发时窗内停在 locale 默认方向:探针实测
(调用侧注入 RTL、locale 仍 LTR)气泡镜像到左(0–38dp),Dialog 内读 `Ltr`、浮层留在右
(258–296dp)——恰是「偏到另一侧」;LTR 对照组同侧正常。ar-rSA locale 探针另实测:
Robolectric 的视图 RTL 解析链不跑(callerConfig=1 而 callerLocal=Ltr),**locale qualifiers
量不到这条链**,RTL 须经 `CompositionLocalProvider` 注入。

**裁定**:浮层窗布局方向**显式继承**调用侧读数——`ChatBubbleActionOverlay` 函数头读
`LocalLayoutDirection.current`,Dialog 内整面视觉(压暗层 + `OverlayContent`)包
`CompositionLocalProvider(LocalLayoutDirection provides callerLayoutDirection)`,不依赖
View 解析链。LTR 零漂移(截图三轨 verify 全绿);RTL 四格(出/入 × LTR/RTL)由
`ChatBubbleActionOverlayDirectionTest` 锁(边脸:气泡中心在应在侧 + 预览/卡的方向侧边在
气泡侧 + 两件该边重合;中心脸对 320dp 窄窗上 250dp 宽的卡恒假,故锁边不锁中心)。两个临时
探针(OverlayDirectionProbeTest / OverlayRtlLocaleProbeTest)量完删净,读数收本节。

**连带源头修(detekt gate)**:`OverlayContent` 的方向内缩与位移插值抽
`overlayDirectionInset` / `overlayPreviewTranslation`(internal 纯函数,与
`anchoredOverlayOffsetY` 同族;CyclomaticComplexMethod 17→≤14);Paparazzi still life 复用
同一内缩单源(LongMethod 源头修)。`ChatSwipeToRevealTest` LargeClass(HEAD 即 889 行、
阈 600,此前藏于增量缓存)入 baseline 吸收。

### 11.6 真机反馈修订(2026-11-20,用户简体中文 LTR 截图):浮层重心偏到另一侧(R12)

> 用户真机截图(简中 LTR,长入向消息):列表气泡左缘 8dp;浮层预览与动作卡左缘 64dp
> (= 窗 margin 8 + 入向内缩 56)。气泡宽(撑到 `maxWidthFraction` 0.78 屏宽)时预览重心
> 204dp 越过 180dp 中线落右半、卡重心 189dp 同样越线——即「悬浮气泡和菜单偏到对话气泡
> 的另一边」。JVM 截图轨此前「正常」是因为金标准图本身按错误内缩绘制。R11(Dialog 方向
> 继承)与本条是**两个独立机制**:本例 LTR,R11 不触发;R11 修复保留作结构保证。

**根因**:§4.3 的 56/16dp 内缩是参照实现「入向带 avatar 占 56dp」列表几何的实测
(token KDoc 自注:参照给反应排留的呼吸距);本仓列表**无 avatar**,气泡贴
`contentPadding = MessagingSpacing.s`(8dp)= 浮层 `windowMargin` 同档边——内缩前提不成立,
宽气泡下把浮层整体推离气泡原边、重心过中线。

**裁定**:固定内缩退役。横向 = 整栈**方向侧边**(出向 End / 入向 Start,物理左右随布局方向)
对齐**锚快照同侧边**(= 气泡原边;行容器满宽,其方向边即气泡贴边),窗内 clamp
(`anchoredOverlayOffsetX`,与 `anchoredOverlayOffsetY` 同族纯函数);anchor 缺席 = 贴窗
margin 边降级。卡与预览**可见边对齐**裁定(2026-11-19)不变,实现改由 Column
`horizontalAlignment` 方向派生 + 锚定 offset 承担。token `previewStartInset` /
`previewEndInset` 与契约断言同删;**C11 反应排将来落地时其几何另裁**,不得复活本内缩。

**回归锁**:`ChatBubbleActionOverlayDirectionTest` 六格(窄/宽 × 出/入 × LTR/RTL;中心脸 =
预览/卡重心与气泡重心同侧 + 边脸 = 预览方向边与气泡该边重合、卡与预览该边重合;宽文案
撑到宽度上限复现真机截图,修复前 6/6 红);`ChatBubbleActionOverlayTest` 两横向格改锁锚边
(anchor.left=40 / anchor.right=280 直读)。三轨金标准图重录(record→verify 全绿)。

---

## Inspiration (clean-room)

本票借鉴的是**行为与结构事实**:长按一条消息,弹出一张贴着该消息的全屏覆盖层——
背景压暗,原消息被「复制」一份居中展示(页脚收起、可滚动),其下是一张圆角小卡,
卡里一列「图标 + 文字」的动作;点卡片外任何地方关闭;打开时消息从它在列表里的
原位滑到浮层中心,动作卡稍迟淡入;关闭时卡片先走、消息归位。气泡本体是四角大
圆角、组内最新一条在对齐侧带一个直角「尾巴」;纯 emoji 消息没有气泡;同簇消息
之间行距收紧。以上每一条数字(`stream-measured` 各格)来自对参照实现的逐项实测,
实现全部落在本仓已解析的 foundation/ui 公开 API 与自绘件上;未复制、未移植、
未改名引用上游参照实现的任何源码、类名、函数名、资源名、字符串字面量或包名。
