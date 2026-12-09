# 12 — ADR-0006 合规:自绘改写 vs 移植包豁免(烤问)

Type: grilling
Status: resolved
Blocked by: 08

## Question

参照页面主体大量使用 m3 高层组件:`Scaffold`、`TopAppBar`、`AlertDialog`、`DropdownMenu`、
`Snackbar`、`OutlinedTextField`、`TextButton`/`IconButton`、`Linear/CircularProgressIndicator`。
本仓 ADR-0006 明令新设计面组件必须自绘(白名单仅 `MaterialTheme/colorScheme/typography/Text/Icon/Surface`),
骨架替换被列为"later ticket"。1:1 复制 = 直接违反 ADR-0006。请裁定:

- **A(推荐)** 混合合规:骨架沿用本仓既有自绘;顶栏按参照布局**自绘**;对话框/浮层复用
  本仓 `MessagingOverlay` 令牌;snackbar/进度指示自绘;其余内容照搬。工作量 ≈3 人日(08 票已估)。
- **B** 移植包整体豁免 ADR-0006,允许 m3 组件 —— 最快、最忠实,但两套设计语言并存,
  且为后续新代码开了破口。
- **C** 全量自绘重写参照的顶栏/对话框/snackbar —— 最纯,但工作量与失真风险最大。

附带:若选 A,参照顶栏 772 行里有多少是 m3 语义(菜单/图标)可以保留、多少必须重画,
由 08 票的共享组件落位表决定。

## Answer

**用户裁定(2026-12-09):「全部按他们的设计,包括其中的其他 ui 组件。上游代码能复用的
直接复用」→ 选项 B:移植包整体豁免 ADR-0006。**

- 会话页及其所有子组件(顶栏、选择态顶栏、对话框、Snackbar、进度指示等)按上游代码搬,
  允许使用 m3 高层组件(`Scaffold`/`TopAppBar`/`AlertDialog`/`DropdownMenu`/`Snackbar`/
  `OutlinedTextField` 等)。理由:避免重造轮子导致与原效果差距过大。
- 豁免的**范围限定**:`feature/conversation` 内新移植的子包(`screen/`、`messages/`、
  `metadata/`、`links/`、`attachment/` 及移植的 `ui/common` 组件)。
  `:core:chatui` 既有组件与**新增**的通用组件仍守 ADR-0006(自绘)。
- ADR 动作:新增 ADR 记录本裁定(移植包豁免 + 范围边界 + 理由);ADR-0006 正文加一行
  例外指针,防止后续误读为"全仓可弃自绘"。
- detekt:移植包按需加 baseline/豁免,但不得掩盖既有模块的新违例。
- 与 08 票的关系:08 的"ADR-0006 需自绘改写 ≈3 人日"预算随之取消;
  令牌提取(11 票)仍是必做项,因为字段值是视觉保真的来源,与用不用 m3 组件正交。

**唯一保留的规则**:跨 feature 不得直接依赖(hygiene T2.2)—— 移植包内部化到
`:feature:conversation`,不与其它 feature 互引。
