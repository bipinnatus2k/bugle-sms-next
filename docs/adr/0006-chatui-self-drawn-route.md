# 0006 - chatui 组件自绘路线:m3 收窄为基础件白名单

状态: 已接受 (2026-10-25,随 chatui 规格重新规划 R1 裁定;立案票
docs/tickets/chatui-spec-replan.md)

## 背景

两条用户裁定理由:

1. **m3 现成组件搭不出 Stream 的设计**。规格若只映射到 m3 高层组件,交付必然
   "与 stream 差太多"——规格 ③ 首轮交付即为实例(m3 DropdownMenu 浮层被整节翻案,
   ③-r2 进一步裁定 DropdownMenu 路线整体作废:浮层设计靠它实现不了,且未考虑
   气泡共享元素动画)。
2. **material3 正向 m3 expressive(m3e)迁移**,组件的代码逻辑与设计都在变动。
   压在 m3 组件上的视觉会随 BOM 升级漂移;自绘 + 令牌是本仓可控的稳定层。

与 ADR-0005 的关系:ADR-0005 管"怎么合法地参照"(净室门),本 ADR 管"参照来之后
用什么技术路线画"(自绘,m3 收窄)。

## 决定

- **chatui 组件及其组装面一律自绘**,参照 Stream 的 layout 结构与布局原理(经
  ADR-0005 净室门与 2026-10-25 修订:结构/原理/数值属事实,可读可记;表达禁复制)。
- **m3 白名单(允许直接引用)**:
  - 主题面:`MaterialTheme` / `colorScheme` / `typography` / `LocalContentColor`;
  - 基础件:`Text`、`Icon`、`Surface`(2026-10-25 Q6 裁定入列)。
- **禁直用、自绘样式**:IconButton / TextButton / FilledIconButton / OutlinedIconButton
  ——用基础交互件(`clickable` / `interactionSource`)+ Modifier 按设计定制形状与状态层。
- **拒绝(不得新增使用,存量纳入替换路线)**:TextField / OutlinedTextField(改
  `BasicTextField` + 自绘容器)、DropdownMenu / DropdownMenuItem(自绘浮层)、
  Scaffold、TopAppBar、AlertDialog、TabRow、Switch、RadioButton、FilterChip、
  ModalBottomSheet、Snackbar 家族等一切承载设计的 m3 组件。屏级骨架的替换排期后置、
  另票登记;替换完成前其 m3e 漂移风险自担并如实登记。
- **规格文体三层**(实现方唯一任务来源):layout 结构(层级树/容器选择/约束与测量
  策略)+ 原理(绘制次序/手势与状态机映射/动画相位)+ 视觉数值(尺寸/色/圆角/
  曲线,每格带 provenance)。

## 考虑过的替代方案

- **继续用 m3 组件 + 主题覆写逼近 Stream 设计** —— 否决。m3 组件的内部布局/动画
  结构不可注入,覆写只能到 color/shape 层,布局层面的差异无法表达;且 m3e 迁移期
  行为漂移不可控。
- **全自绘含屏级骨架一步到位** —— 否决(排期层面)。屏级骨架(Scaffold/顶栏/对话框)
  不是 Stream 还原对象,替换收益低;方向已定(拒绝 m3),执行分批。

## 后果

- 自绘件需自行承担 m3 免费提供的面:无障碍语义、触觉反馈、最小触达目标、涟漪/状态层
  ——每个自绘组件的规格必须显式覆盖这些,实现方不得省略。
- chatui 面与 BOM 升级解耦(令牌在 `:core:designsystem` 单点);屏级骨架替换前,
  m3 升级需逐项核对 Scaffold/TopAppBar/AlertDialog 行为差异,登记在升级票。
- 泛化既有裁定:AGENTS.md Gotcha 8(行自实现 SubcomposeLayout)、Gotcha 11
  (DropdownMenu 无锚点 API)从"单点事实"升格为本路线的实例。
- 交付门新增:chatui 与组装面 grep 门——白名单外 m3 符号新增零命中
  (`androidx.compose.material3.` 的 import 白名单校验,随规格 ① 契约测试扩充)。
