# 24 — 真机缺陷:点击「Select message」无反应(修复)

Type: task
Status: resolved
Blocked by: —

## Question

真机反馈:长按消息正文 → 文本选择菜单 → 点击「Select message」无任何反应。

## Root cause(2026-12-10)

逐层回归定位:

1. **选择态委托**正常(`ConversationMessageSelectionDelegateTest`:长按进入选择模式、
   模式内 tap 切换、dismiss 清空)。
2. **VM scaffold** 正常(新增用例:委托状态变化 → `scaffoldUiState.selection` 生效)。
3. **壳顶栏** 正常(新增 `PortConversationScreenSelectionTest`:selection 态出现 →
   选择态顶栏渲染)。
4. **文本菜单回调** 正常(新增 `ConversationTextSelectionMenuTest`:无障碍
   「Select message」动作 → `onMessageLongClick`)。
5. **根因 = foundation 1.12.1 平台文本菜单的点击分发**:
   `AndroidTextContextMenuToolbarProvider$TextActionModeCallbackImpl.onActionItemClicked`
   恒 `return false`(javap 实测),自定义项(Select message / Copy / Open)在
   ActionMode 路径下点击**不分发**。参照仓 minSdk 36 走新版悬浮菜单,不受影响;
   本仓 minSdk 26 在较旧 API 上落到 ActionMode 路径。

## Fix

自绘文本选择菜单 provider(仓库 `.zcode/probe-parking/ScratchInlineContextMenuProbeTest`
同方向探针的交付形态):

- `ConversationTextContextMenuProvider`(`TextContextMenuProvider` 实现):
  `showTextContextMenu` 捕获 `TextContextMenuDataProvider` 的项集,挂起到 session close。
- `ConversationTextContextMenuPopup`:`Popup` 在**最后触点**就地渲染项集
  (`TextContextMenuItem` → 可点 `Text`,分隔符 → `HorizontalDivider`),点击直接调
  `item.onClick(session)` —— 不再经平台 ActionMode。
- `ConversationTextSelectionHost` 增可选 `onPointerDown`(Initial pass 记录触点,
  不消费);`PortConversationScreen` 用
  `LocalTextContextMenuToolbarProvider`/`LocalTextContextMenuDropdownProvider`
  装自绘 provider 并渲染 popup。
- 回归锁定:`ConversationTextContextMenuProviderTest`(popup 点击分发)。

## 验证

`:feature:conversation:test`(新增 4 个测试类)、`:app:assembleDebug`、detekt(plain)
见提交;真机复测:长按正文 → Select message → 选择态顶栏出现。

## 备注

- Robolectric 无法用真实长按跑完整链路(SelectionContainer 的 magnifier 在无 Surface
  环境必崩,`@GraphicsMode(NATIVE)` 亦然),故链路按上述四层分解锁定。
- 系统项(Copy/Select all)在自绘 popup 中同样渲染;其 `onClick` 闭包自带行为。
