# 25 — 真机缺陷二:升级依赖到 compileSdk 37.1 最新线,撤自绘文本菜单(任务)

Type: task
Status: resolved (待真机复测)
Blocked by: —

## Question

真机反馈:自绘文本选择菜单的体验不好,且点击「Select message」仍然没有反应。
用户裁决(2026-12-11):**更新依赖到 37.1 支持的最新版,并同步更新其他依赖。**

## 研究结论

- foundation 1.12.1 与 1.13.1 的 `TextActionModeCallbackImpl.onActionItemClicked` 都恒
  `return false`,但菜单项点击本就靠 `menuItem.setOnMenuItemClickListener` 分发(两版相同),
  `onActionItemClicked` 不是根因(24 票的结论只对了一半)。
- 参照仓 f245ba61(上游本体)用的工具链为 **AGP 9.5.3 / Gradle 9.9.3 / Kotlin 2.5.0 /
  KSP 2.3.15 / Hilt 2.61 / Compose BOM 2026.12.00(ui/foundation 1.13.1, material3 1.5.0)/
  compileSdk 37.1(minorApiLevel = 1)**;上游的文本菜单**零自绘** —— 只有
  `Modifier.appendTextContextMenuComponents {}`(与我们移植层现有代码一致),菜单渲染与
  点击分发全走 foundation 默认 provider。所以正确修复 = **对齐上游工具链,删掉自绘 provider**。
- 上游 androidTest(`ConversationTextSelectionTest.selectingMessageClearsTextSelection`)
  在真机上通过 `AccessibilityNodeInfo.ACTION_CLICK` 直接点平台浮层菜单项,证明该栈上
  「Select message」是可点的。

## 变更

### 工具链(对齐上游)

| 项 | 旧 | 新 |
|---|---|---|
| Gradle wrapper | 9.7.1 | 9.9.3 |
| AGP | 9.4.1 | 9.5.3 |
| Kotlin | 2.4.20 | 2.5.0 |
| KSP | 2.3.12 | 2.3.15 |
| Hilt | 2.60.1 | 2.61 |
| Compose BOM | 2026.09.00 | 2026.12.00 |
| compileSdk | 37.0(`compileSdkMinor = 0`) | 37.1(`compileSdkMinor = 1`) |
| lifecycle | 2.11.0 | 2.11.1 |
| navigation3 | 1.2.0 | 1.2.2 |
| CameraX | 1.6.2 | 1.7.0 |
| DataStore | 1.2.1 | 1.3.0 |
| kotlinx-serialization | 1.7.3 | 1.13.0 |
| OkHttp | 5.5.0 | 5.5.1 |
| Guava | 33.7.2-android | 33.8.0-android |
| libphonenumber | 9.0.41 | 9.0.45 |
| Robolectric | 4.17 | 4.18.1 |
| Roborazzi | 1.79.0 | 1.81.0 |
| detekt | 2.0.0-alpha.6 | 2.0.0-alpha.7 |
| compose-rules(detekt) | 0.6.8 | 0.6.10 |
| palette | 1.0.0 | 1.1.0 |

保持不变(已是当前最新稳定):room 2.8.5 / work 2.12.0 / paging 3.5.3 / glance 1.2.0 /
coil3 3.6.3 / coroutines 1.11.0 / activity 1.13.0 / core 1.19.1 / material 1.14.0 /
hilt-navigation-compose 1.4.0 / paparazzi 2.0.0-alpha05.1 / screenshot-engine 0.0.1-alpha16。

升级 fallout:`androidx.localbroadcastmanager` 不再被传递带入(app 的 `UIIntentsImpl`
直接使用)→ catalog 增显式条目 1.1.0 + `:app` 声明。

### 撤自绘文本菜单(恢复上游原样)

- 删 `ConversationTextContextMenuProvider.kt`(host/provider/popup)及其测试。
- `PortConversationScreen` 移除两个 context-menu provider 的 `CompositionLocalProvider`
  与 popup 渲染。
- `ConversationTextSelectionHost` 移除为 popup 锚点加的 `onPointerDown`(恢复上游签名)。
- 文本菜单唯一入口回到 `ConversationTextSelectionContainer` 的
  `appendTextContextMenuComponents`(上游原样,未做任何改动)。

## 验证

- `:app:assembleDebug` 绿;`:feature:conversation:test` / detekt 待跑(见下)。
- 真机复测:长按正文 → 平台浮层菜单 → Select message → 选择态顶栏出现。
