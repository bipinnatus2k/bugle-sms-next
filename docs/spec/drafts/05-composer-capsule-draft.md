# 规格 ⑤(草案):composer 胶囊输入框(OutlinedTextField → BasicTextField 自绘)

> **状态:已裁定生效(2026-10-25 grilling Q12-Q18;批2 实施载体,⑤ 原票其余裁定照旧);
> 2026-10-26 真机反馈修订 R1-R4 见 §9(与正文冲突处以 §9 为准)**
> 写票日期 2026-10-25。写票人 = 设计方 A。本草案按 `drafts/00-template.md` 三层文体成文,
> 覆盖 ⑤ 既有票(`05-composer-and-attachment-panel.md`)的**一个切片**:composer 输入区
> 的自绘改造(ADR-0006 点名踩线项)。⑤ 原票的三态接缝、chips 常驻、SIM 可见性规则、
> 资源串与门禁 **全部照旧生效**,本草案不改它们的任何裁定。
> 依据:chatui-spec-replan 票 R1 现状差距表(OutlinedTextField 必须自绘)、
> ADR-0006(m3 白名单)、ADR-0005 修订 2026-10-25。
> 键盘可见性联动按 Q1-B 的「平台 API 样板工具」类别处理(§4)。

---

## 0. 争议格清单(2026-10-25 全部落定,grilling Q12-Q18;全部按建议生效)

| # | 争议格 | 选项 | 裁定 | 影响面 |
|---|---|---|---|---|
| C1 | 胶囊圆角:参照实测 24dp(输入最小高 48dp = 正胶囊)vs 现网 m3 输入框默认小圆角 | A 24dp B 其他档 | **A**(「胶囊」形态的定义就是它) | §2.3、令牌、T1 |
| C2 | 焦点态:参照的胶囊描边**恒定不变**(聚焦不换色不加粗)vs m3 输入框的焦点高亮 | A 照参照(无焦点态)B 自绘焦点态(描边换主色) | **A**(先照参照;焦点态是可见增强,产品要再开一格) | §2.2、§2.3 |
| C3 | 发送键显隐:参照状态机(冷却→保存→发送→录音→**不显示**)+ 切换淡入淡出 vs 现网恒显 + enabled 切换 | A 照参照状态机(无录音档)B 维持恒显 | **A**(显隐腿 7d02824e 已落地;本格补过渡动画与状态机形状;录音档不在本仓范围) | §3.2、T2 |
| C4 | 附件键显隐与形变:参照 = 不可发/录音/命令态**整键隐藏**;面板开时图标旋转 225°(加号变叉) | A 照参照(隐藏 + 旋转)B 只做旋转不做隐藏 C 维持现网恒显 | **A** | §3.2 |
| C5 | 输入最大行数:参照 5 vs 现网令牌 4 | A 5 B 4 | **B**(现网 `MessagingComposer.maxLines = 4` 是 `current-code` 档;改 5 是视觉重批,不在自绘改造内) | §2.3、令牌 |
| C6 | 胶囊背景:参照 = 表面色填充 + 1dp 常描边 vs 现网 m3 输入框(无填充、描边随态) | A 照参照(填充 + 描边) | **A** | §2.3 |
| C7 | 账号位(account slot,⑤ D6 本仓自定):参照**没有**这个槽 | A 维持 ⑤ D6(最左账号位)B 挪到 trailing | **A**(⑤ 已裁定,不推翻) | §2.1 |

---

## 1. 范围

**是什么**:

1. `ChatComposerBar` 的输入框从 m3 输入框组件改为 **BasicTextField + 自绘容器/边框/
   焦点态**(ADR-0006 点名踩线项的落地形状)。
2. 发送键、附件键的**自绘样式**(IconButton 家族禁直用 → 基础交互件 + Modifier)与
   显隐状态机。
3. 键盘可见性状态的**行为契约**(Q1-B 类别:平台 API 样板工具,行为级重述 + 申报)
   与附件面板的互斥联动。
4. 账号位槽的自绘样式(⑤ D6 的视觉层)。

**不是什么**:面板三态、chips 行、SIM 判定、发送链路、草稿语义(⑤ 原票原样);
录音输入(参照有,本仓无此产品语义);建议列表(@提及/命令;本仓无)。

---

## 2. 组件:胶囊输入区

### 2.1 ① layout 结构

```
输入区外壳(Row;满宽;水平/垂直内缩;子项底对齐)
 ├─ [可选] 账号位(最左;文本形态可点件;标签有最大宽——⑤ D6;C7)
 ├─ 胶囊(权重 1;自绘容器,见下)
 │   ├─ 容器层:描边(1dp 常量)→ 裁角(24dp)→ 背景(表面色)→ 内边距(水平 16 / 垂直 8)
 │   └─ 文本行(BasicTextField;decoration 盒):
 │       ├─ [空态] 占位文本(单行省略;禁发态换禁发文案——⑤ D13 语义)
 │       └─ 正文(风格 = 正文档 + 主文本色;光标 = 主色)
 ├─ [可选] 发送键(48dp 槽,内缩 8dp → 视觉 32dp 圆;主色实心;C3 状态机)
 └─ [外部] 附件键(现网在最左;参照在最左 = 账号位之前的 leading 槽——
     本仓排列 = 账号位 → 附件键?→ 胶囊 → 发送键;**附件键与账号位同占 leading 槽**
     的先后顺序为待实测 §4 PT-N6,两个都不可见时 leading 槽整体不组合)
```

- 建议列表槽位(参照在胶囊**上方**有可折叠建议区,最大高 176dp/208dp 两档)
  在本仓**不存在**,登记 §5 不做。
- 胶囊的 decoration 盒内边距:起 16 / 上 12 / 下 12 / 终 16(参照读数);胶囊容器
  自身的 8dp 垂直内缩与之**叠加**(容器 8dp 是描边内呼吸,decoration 12dp 是文本
  行距)——两层各司其职,不要合并成一层。
- 键盘/面板占位:`.imePadding()` 挂在容纳 chips+面板+composer 的容器上(⑤ D14,
  一处挂)。

### 2.2 ② 原理

- **绘制次序**:描边 → 裁角 → 背景 → 占位/正文。占位与正文**同盒叠放**
  (decoration 盒 `CenterStart` 对齐),不是二选一分支——空态时正文为零尺寸,
  占位自然可见。
- **焦点态**(C2 建议 A):无焦点驱动变化;描边/背景恒定。输入可用性由
  `enabled` 表达(⑤ 落地纪要第 6 条:禁发态输入框灰掉,形参无默认值)。
- **发送键状态机**(C3 建议 A,无录音档):
  ```
  冷却中(>0)→ 冷却指示(占 48dp 槽,不响应)
  编辑态     → 保存键(内容合法才 enabled)
  内容合法(文本非空白 或 有待发附件)且可发 → 发送键
  其余       → 不组合(槽位消失,胶囊右侧自然收拢)
  ```
  档间切换用**交叉淡化**(参照切换语义;时长 `待实测` §4 PT-N7,参照未量出数字)。
  批2 读数:无数 → 按死法预告用 foundation 1.12.1 `AnimatedVisibility`/`AnimatedContent`
  **平台默认切换**,登记 `us(平台默认)`,未自定义时长/曲线。
  「内容合法」的判据与现网 D9 同式(文本非空白 || 有附件;组件不自看文本,
  由调用点传 `sendEnabled`——**接口不变**,状态机只是把「不可用」从「灰」改成「不显示」,
  这是 C3 的行为变更面)。
- **附件键显隐**(C4 建议 A):不可发 / 面板命令互斥态 → 整键不组合
  (`AnimatedContent` 淡出);面板开着时图标旋转 225°(加号 → 叉的观感),
  旋转角进令牌(§2.3)。面板互斥的另一半:**键盘弹出 → 收面板**(§4 行为契约)。
- **发送键/账号位的回调稳定性**:键的显隐是组合级状态,不新增 effect 面;
  ⑤ 现有的回调契约(onSend/onTextChange/enabled/sendEnabled)一个不改。

### 2.3 ③ 视觉数值表

**几何**

| 项 | 参照值 | 现网值 | 采纳 | provenance |
|---|---|---|---|---|
| 胶囊圆角 | 24dp | (m3 输入框默认,小圆角) | 24dp(C1) | `stream-measured` / `m3-default` |
| 胶囊描边 | 1dp 常量 | m3 焦点相关 | 1dp 常量(C2/C6) | `stream-measured` |
| 胶囊容器垂直内缩 | 8dp | — | 照 | `stream-measured` |
| 胶囊容器水平内缩 | 16dp | — | 照 | `stream-measured` |
| decoration 内边距 | 起 16 / 终 16 / 上 12 / 下 12 | — | 照 | `stream-measured` |
| 输入最小高 | 48dp | (组件自算) | 照 | `stream-measured` |
| 输入最大行数 | 5 | 4(`MessagingComposer.maxLines`) | 4(C5 建议 B) | 参照 `stream-measured`;现网 `current-code` |
| 外壳水平/底部内缩 | 16dp / 16dp | 8dp(`MessagingComposer.horizontalPadding`) | **维持现网 8dp**(改 16 是视觉重批,登记) | 参照 `stream-measured`;现网 `current-code` |
| 外壳顶部内缩 | 16dp(固定式)/ 0(浮动式) | 同外壳 | 待裁(本仓无浮动式;顶部内缩与现网 8dp 外壳的差已在 §5 登记为视觉重批,不另开争议格) | `stream-measured` |
| 发送键槽 | 48dp(内缩 8dp → 视觉 32dp) | IconButton 48dp | 照参照(48 槽 + 8 内缩) | `stream-measured`;现网 `current-code` |
| 附件键 | 48dp 圆 + 1dp 描边 + 右侧 8dp | IconButton(隐式) | 照参照 | `stream-measured` |
| 附件键旋转角 | 225° | — | 照(C4) | `stream-measured` |
| 账号位标签最大宽 | (参照无此槽) | 96dp(`MessagingComposer.accountLabelMaxWidth`) | 维持现网 | `us`/`current-code` |
| 账号位与胶囊间距 | — | `MessagingComposer.gap`(4dp) | 维持现网 | `current-code` |

**色彩**(角色映射 `us`)

| 项 | 参照语义 | 本仓映射 |
|---|---|---|
| 胶囊背景 | 表面默认档 | `surface`(或 `surfaceContainerLow`;与页面底错一档,生效稿按主题实测定)。批2 落 `surfaceContainerLow`(页面底 = `surface`,错一档取它) |
| 胶囊描边 | 默认描边色(比发丝档深半档) | `outlineVariant` |
| 正文 | 主文本色 | `onSurface` |
| 占位 | 占位文本专用档(比次级更浅) | `onSurfaceVariant`(或 `outline`;待主题实测定,§4 PT-N8)。批2 按 `onSurfaceVariant` 落,真机复核 |
| 光标 | 强调主色 | `primary` |
| 发送键容器 | 强调主色实心 | `primary` |
| 发送键图标 | 主色上的内容色 | `onPrimary` |
| 附件键容器 | 高一档表面色 | `surfaceContainerHigh` |
| 附件键图标 | 次级按钮文本色 | `onSurfaceVariant` |
| 冷却/禁用 | 禁用文本/禁用描边专用档 | `onSurface` @ 38% 透明(m3 禁用口径)或 `outline`;待实测定。批2 落 `onSurface` @ 38%(m3 禁用口径),描边维持 `outlineVariant` 常量(C2"恒定"延伸),真机复核 |

**字型**

| 项 | 参照 | 本仓 |
|---|---|---|
| 正文风格 | 正文档(随内容方向) | `bodyMedium` + 文本方向随内容(参照语义:`TextDirection.Content`;登记待实测 PT-N9) |
| 占位 | 同正文档 | `bodyMedium` |

### 2.4 无障碍语义与最小触达

1. 语义合并:胶囊不合并后代(占位与正文是两片语义,空态只有占位);
   发送/附件/账号位各自独立可点节点。
2. 朗读面:占位在空态朗读(现网 m3 输入框语义的等价面:BasicTextField 需自挂
   `contentDescription`/占位语义——待实测 PT-N10:空态占位是否自动进语义);
   发送键带朗读文案形参(⑤ §16-1 的 `sendLabel` 照旧);附件键带开/合两种
   状态描述(参照语义:状态描述区分面板开合)。
3. 最小触达:发送键视觉 32dp 但**槽位 48dp**、命中面 = 槽(参照语义:视觉小一圈,
   触达不吃亏);附件键 48dp 圆本身达标;账号位文本最小高 48dp 命中(现网
   TextButton 48dp 等价面,自绘后由 Modifier 保)。
4. 触觉:无(参照 composer 无长按触觉面)。

### 2.5 测试锚

- T-05-1 几何:胶囊最小高 48dp;圆角档锁进 `DesignTokenContractTest`
  (新令牌,见 §3)。
- T-05-2 状态机(C3):空输入 + 无附件 → 发送键**不存在**(`assertDoesNotExist`);
  输入文本 → 存在;再清空 → 消失。`enabled = false` → 输入不可编辑(⑤ T2b 照旧)。
- T-05-3 附件键(C4):面板开(状态驱动,一次 `setContent`)→ 图标旋转 225°
  (旋转有无测试脸待实测:graphicsLayer 旋转在 Robolectric 无像素差,§4 PT-N11;
  无脸则只锁显隐。批2 PT-N11 读数:**有像素脸**——`@GraphicsMode(NATIVE)` 下旋转前后
  位图逐像素不同(`waitForIdle` 后捕获,涟漪已收敛),已锁位图差 + 语义 `selected`
  状态位,旋转角取值锁进 `DesignTokenContractTest`);不可发 → 键不存在。
- T-05-4 账号位:⑤ T4/T5 照旧(不存在 / 存在可点)。
- T-05-5 互斥:键盘可见状态翻真 → 面板收(纯函数 + 状态驱动;Robolectric 无软键盘,
  行为面用注入状态测,真机复核条款)。
- 手法纪律照 README(一次 setContent、状态驱动、手势打满宽节点)。

---

## 3. 令牌面(`:core:designsystem`)

| 令牌 | 值 | provenance | 证据 |
|---|---|---|---|
| `MessagingComposer.capsuleCorner`(新) | 24dp | `stream-measured` | §2.3 |
| `MessagingComposer.capsuleStroke`(新) | 1dp | `stream-measured` | §2.3 |
| `MessagingComposer.capsulePaddingH/V`(新) | 16dp / 8dp | `stream-measured` | §2.3 |
| `MessagingComposer.textPaddingH/V`(新) | 16dp / 12dp | `stream-measured` | §2.3 |
| `MessagingComposer.inputMinHeight`(新) | 48dp | `stream-measured` | §2.3 |
| `MessagingComposer.actionSlot`(新) | 48dp(键槽,含 8dp 内缩) | `stream-measured` | §2.3 |
| `MessagingComposer.attachIconRotation`(新) | 225.0f(度,Float) | `stream-measured` | §2.3 |
| `MessagingComposer.maxLines` | 4(不变) | `current-code` | ⑤ §8.1 |
| `MessagingComposer.horizontalPadding/verticalPadding/gap` | 8/8/4(不变,登记与参照 16 的差) | `current-code` | ⑤ §8.1 |

全部进 `DesignTokenContractTest` 取值锁(关系式锁不住取值,⑦-r4 C-22)。

---

## 4. 键盘可见性联动(平台 API 样板工具,申报类别)

**申报**:本条按 ADR-0005 修订 2026-10-25 第 1 条(「平台 API 样板工具」)处理:
读参照实现 → 行为级重述 + 申报;实现表达(逐行/命名/注释)禁复制。
现网 `IsKeyboardVisibleAsState.kt`(净室违规件)按 Q1-B 删除后**按本节重写**。

**行为契约**(数字为 `stream-measured`):

1. 产出单一布尔状态:「软键盘可见」。判据 = 窗口可见显示区与根视图高之差
   超过**根高的 15%** 阈值(参照实测阈值 0.15;该常量随重写落地为本仓命名,
   provenance `stream-measured`)。
2. 驱动 = 根视图全局布局监听(平台 API 样板;不用 Compose 的 IME insets 只读路径——
   参照明示后者在部分 OEM 上读错,行为级理由照录)。
3. 订阅生命周期与组合绑定(进组合挂、离组合卸)。
4. **联动一(C3/C4 连带)**:键盘可见 → 附件面板收起(参照行为:键盘一弹,
   面板让位)。方向单向:面板开不关键盘(键盘由输入框焦点驱动)。
5. **联动二(⑦-r5 同族语义,登记不落地)**:无。
6. IME 动画进行中的判定(参照另有一只「IME 动画中」状态:insets 动画源与目标
   不相等即动画中;OEM 不派发 insets 动画时恒为否并静默退化)——本仓**无消费者**,
   不重写、只登记 §5。

**门禁**:重写件落地后,净室门(宽 pathspec)零命中 + 本节申报锚在 commit message
与规格 `## Inspiration (clean-room)` 双落。

---

## 5. 登记后续 / 待实测清单

**不做**:录音输入档(C3 状态机的 record 档)、@提及/命令建议列表(参照在胶囊上方,
最大高 176/208dp,`stream-measured` 记档)、浮动式 composer 外观(参照有第二形态:
无整条表面、按键带投影)、外壳 16dp 内缩与顶部内缩(与现网 8dp 的差 = 视觉重批)。

**待实测**(批2 落地读数已逐条回填;带真机复核的条目仍开放):

| # | 问题 | 死法预告 | 批2 读数(2026-10-25) |
|---|---|---|---|
| PT-N6 | 账号位与附件键同占 leading 槽的排列顺序与间距 | 双键并排时 48dp×2 挤压胶囊权重 | 320dp 测试壳无挤压:账号位(文本 32 + 尾距 4 = 36)+ 附件键 48 + 右距 8 + 发送键 48 并排,胶囊仍 164dp;顺序按草案树面(账号位最左,C7)未动。窄屏真机复核开放 |
| PT-N7 | 交叉淡化的时长(参照未量出数字) | 无数 → 用平台默认切换动画并登记 `us` | `us(平台默认)`:`AnimatedVisibility`/`AnimatedContent`(foundation 1.12.1)默认进出,未自定义时长/曲线 |
| PT-N8 | 占位色档在两套主题下的对比度 | 过浅 → 换 `outline` | 按 `onSurfaceVariant` 落;Robolectric 无对比度测量面,真机复核开放 |
| PT-N9 | 文本方向随内容的写法在本工具链的可测面 | 无脸 → 真机复核条款 | `TextDirection.Content` 已落地;RTL 占位组合不崩、typing 正常(轻探);无方向断言脸,真机复核开放 |
| PT-N10 | 空态占位是否自动进 BasicTextField 语义 | 否 → 手挂占位语义 | **是**:占位经合并语义进了文本字段节点(字段 `Text = [占位]`、`EditableText = ''`,merged/unmerged 树各 1 节点)——不手挂,m3 等价面自然成立 |
| PT-N11 | 旋转 225° 的测试脸 | 无像素差 → 只锁显隐,旋转记「真机复核」 | **有像素脸**:`@GraphicsMode(NATIVE)` 下点击翻转面板请求态后位图逐像素不同(waitForIdle 后捕获,涟漪已收敛);T-05-3 锁位图差 + `selected` 位,旋转角取值锁进契约测试 |
| PT-N13 | 键盘互斥的注入测试缝(T-05-5 的行为面) | `rememberKeyboardVisibleState()` 无注入参,feature 侧零测试面 → 注入缝(状态源参数化)+ 注入态测试**另窗登记**;组件侧 `selected` 位已锁,真机复核条款 | 组件内 `panelRequested` 的"拖拽收起后叉观感保留"限界已登记(实现方 KDoc;D5 接口约束下的合法形状) |

---

## 6. 门禁草案

- G-05-1 `ChatComposerBar.kt` 零 m3 输入框/按钮家族符号(ADR-0006;锚 =
  输入框组件名 + 按钮组件名的 import 形态零命中,白名单符号除外)。
- G-05-2 组件内零裸 dp / 零中文字面量 / 零图标 import(⑤ G1/G3/G4 延续)。
- G-05-3 零新增依赖(键盘监听是平台 API;⑤ G5 延续)。
- G-05-4 净室宽 pathspec 零命中(README 约定)。

---

## 7. 白名单

| # | 变更 | 性质 |
|---|---|---|
| W-05-1 | 输入框 m3 组件 → BasicTextField 自绘胶囊(24dp 圆角、填充 + 常描边、无焦点态) | 视觉 + 代码(C1/C2/C6) |
| W-05-2 | 发送键从恒显改状态机(空态不组合);附件键增隐藏态与 225° 旋转 | 交互(C3/C4) |
| W-05-3 | 键盘可见性状态重写并申报;键盘弹 → 面板收 | 行为(Q1-B + 联动) |
| W-05-4 | 键盘/按钮家族自绘后命中面 = 48dp 槽 | a11y(§2.4) |

---

## 8. ⑤ 手改四笔登记(2026-10-25 审计回写;chatui-spec-replan 产出物 #4)

用户在 ⑤ 交付后直接改码的四笔(规格零回写——本节补账):

| 提交 | 内容 | 现归属 |
|---|---|---|
| `7d02824e` | composer 胶囊输入框 + 发送钮随文本显隐 + 账号位移 trailingIcon | 胶囊形态与显隐已由本草案 C1/C3 重新成文并实现(批2);trailingIcon 形态被 ⑤ D6(账号位最左)取代——**未参照 Stream,无净室义务** |
| `4ff2fb01` | 面板 AnimatedVisibility 入场 + 键盘/面板互斥 + 待发 chips 行停用 | **参照过 Stream 源(Q3 裁定),按 ADR-0005 修订类别申报**:AnimatedVisibility 入场与键盘弹出收面板(§4 联动一)为行为级重述,实现表达为本仓自写;chips 停用 = 推翻 ⑤ D4/W2"chips 常驻",MediaPickerPanel 的 chips 面归 u4 票 |
| `54d6a52c` | mediapicker 面板去圆角/手柄/阴影 + 确认条常驻 | 归 u4-mediapicker 票面(s15 T15.3 已清其死代码并修高度算式);**未参照 Stream,无净室义务** |
| `3599af6c` | 气泡浮层正文按 body != null 渲染(空串也画) | 归 03 草案预览面(§4.1 气泡原语复用);**未参照 Stream,无净室义务** |

---

## 9. 真机反馈修订(2026-10-26,用户)

用户真机冒烟(A 流 composer + 面板)四条反馈,按"真机反馈 = 设计权威"生效。被推翻的
裁定**不回改正文**,统一登记于此;正文与本节冲突处以本节为准。

| # | 反馈 | 修订 | 推翻/波及的裁定 |
|---|---|---|---|
| R1 | 输入区外壳子项(键/胶囊)垂直没对齐居中 | 外壳 `Row` 由"底对齐"改 `Alignment.CenterVertically`(键与胶囊同轴心)。legacy 等价面:`compose_message_view.xml` 的 attach 键 `layout_gravity="center_vertical"` / 正文 `layout_gravity="center"`——参照本来就是居中排 | §2.1「子项底对齐」一行 |
| R2 | + 键(附件键)无法关闭面板 | **接口修订**:`ChatComposerBar` 增 `panelExpanded: Boolean` 形参(真实面板态,由调用点传);`onAttach` 语义改「切换请求」(面板开→调用点收,关→展开;判向在持有 expansion 的 ConversationScreen);**删除组件内 `panelRequested` 假面板态**及其 KDoc 已知限界——"拖拽收起后叉态残留"随之消失,图标旋转跟随真实 `panelExpanded` | ⑤ 原票 D5(onAttach=单向开)、05-C4 的"组件内面板请求态"半边(§5 PT-N13 行的组件内登记一并作废;§4 联动一"键盘弹→收面板"行为不变,只是不再需要组件侧镜像复位) |
| R3 | SIM 选择器 = legacy 形态,胶囊内尾部按钮 | 移除 leading 账号位(`ChatComposerAccount` 退役),改**胶囊内部尾部按钮**(正文右侧):显示当前 SIM 指示(标签,取词仍走 ⑤ D8 的 `selectedAccountLabel`/`accountSlotLabel`),点击弹出**锚定按钮上方的小卡选择器**;数据 = 「自动」+ 各 self 订阅(`selectSubId` 既有写面,零新增);可见门仍 = `>= 2`(D8 一字不改);48dp 命中照 §2.4-3。**legacy 考古**(本仓自有历史,lineage-23.2,可直接对照结构):触发 = 发送位 `SimIconView` 可点件(`compose_message_view.xml` 的 `self_send_icon`);呈现 = `SimSelectorView`——composer 上方的内联列表浮层(全宽渐变面 + 底部锚定 ListView + 上滑动画),"点选择列表外任意处关闭"(`onFinishInflate` 的外点 dismiss),项 = 名 + 详情 + 卡图标。本仓按行为重述为锚定小卡(③ 浮层动作卡的 Surface 形状语言:overlayCard/高一档表面色/投影/发丝描边/48dp 项命中)+ focusable `Popup`。**复审几何更正(2026-10-26)**:`TopEnd` 的原生算术 = 卡**顶**贴按钮顶、向下展开(会盖住 composer)——要"卡底贴按钮顶"须 `BottomEnd` 对齐 + 锚高负偏移(TL_y = anchorTop − popupH),已按此落地;外点即收 = legacy 行为)。选择器开态**归组件**(原 D7 页面级归属针对的是 m3 DropdownMenu 覆盖层;胶囊内按钮自持弹层,无"滚回来重开"面) | 05-C7(A 维持 ⑤ D6)、⑤ D6(最左账号位 + DropdownMenu 覆盖层)、⑤ D7 的覆盖层开态页面级归属(仅选择器开态这一半边移入组件) |
| R4 | 附件选中即时入框,取消面板确认 | (a) `MediaPickerPanel`:ConfirmBar 整块删除、`onConfirm` 出面板面(签名 8→7);半屏高度算式回退(不再含 `confirmBarHeight` 档;令牌本体留 `:core:designsystem` 不回删);录音「附加后关面板」(u4 差异 7)改走 `onDismiss` 通道,语义不变。(b) `ChatComposerBar`:增 `attachments`/`onRemoveAttachment`/`removeAttachmentLabel` + 两枚图标形参,胶囊内正文上方横滚**附件块**(缩略图/类型图标面 + 块角移除 ×,× 走既有 `removeAttachment(uri)` 链);待发 chips 行维持死亡(4ff2fb01,不复活)。(c) `MediaPickerPanelSlot` 7→6 参(onConfirm 移除),`:app` 绑定 + ConversationScreen 调用点 + 相关测试同步 | 54d6a52c"确认条常驻"(随 R4 退役);S15 T15.3 的恒含确认条算式 |

**新令牌登记**(`us`,2026-10-26 自定标,全部进 `DesignTokenContractTest` 取值锁):
`MessagingComposer.attachmentBlockSize = 40dp`(块边长)、`attachmentBadgeSize = 20dp`(× 命中,ChatChipRow × 同档先例)、`attachmentBadgeIconSize = 12dp`(× 视觉)、`attachmentTypeIconSize = 20dp`(类型图标)。

**新形参登记**(R1-R4 落地后的接口真相):

- `ChatComposerBar(text, onTextChange, onSend, onAttach, panelExpanded, enabled, sendEnabled, placeholder, attachLabel, sendLabel, attachIcon, sendIcon, attachments, onRemoveAttachment, removeAttachmentLabel, attachmentRemoveIcon, attachmentTypeIcon, modifier, sims = emptyList(), selectedSimLabel = null, onSimSelect = {})`;
  新数据形状 `ChatComposerAttachment(id, imageUri, label)`、`ChatComposerSim(id, label)`(均在 `:core:chatui`;`ChatComposerAccount` 删除)。
- `MediaPickerPanel(selected, onSelect, onUnselect, onDismiss, expansion, onExpansionChange, modifier, …)`;
  `MediaPickerPanelSlot(selected, onSelect, onUnselect, onDismiss, expansion, onExpansionChange)`(6 参)。
- 测试锚增补:T-05-1 的外壳对齐改为居中轴心锁(R1);T-05-3 的旋转驱动源改 `panelExpanded`(R2);R3 锁 = 无 sims 不组合 / 点击弹卡 / 选中回调 + 关卡;R4 锁 = 空集不组合 / × 按 id 回调 / 面板无确认条节点。

---

## Inspiration (clean-room)

本票借鉴的是**行为与结构事实**:输入区是一条常驻的栏,核心是一个胶囊形输入框——
恒定的细描边、表面色填充、大圆角,聚焦时不变形不变色;左右各一粒圆形动作键,
发送键只在有内容可发时出现(编辑态是保存键,冷却期是倒计时),出现与消失带交叉
淡化;附件键在面板展开时把加号旋成叉。软键盘弹出时附件面板让位;键盘可见性由
「窗口可见区与根高之差超过根高 15%」判得,监听随组合生灭。输入正文随内容方向
排版,占位文案单行省略。以上数字(`stream-measured` 各格)来自对参照实现的逐项
实测;实现全部落在本仓已解析的 foundation 公开 API(基础文本输入件 + 基础交互件
+ Modifier)与自绘件上;未复制、未移植、未改名引用上游参照实现的任何源码、类名、
函数名、资源名、字符串字面量或包名。
