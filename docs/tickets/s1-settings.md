# S1 票面:U5 设置页 Compose 翻转 + MMS 传输手动开关(2026-10-02)

## 范围
三块设置屏内容 Compose 化,入口面不动(ADR-0004:设置页保持 Activity,由 UIIntents 拉起;AppNavHost.kt:40-41 注释同款纪律):

| 屏 | 宿主(不变) | 内容 |
|---|---|---|
| hub(多卡) | `SettingsActivity` | `SettingsHubScreen`:常规行 + 订阅行(旧 SettingsData.java:197-225 排布语义) |
| 通用 | `ApplicationSettingsActivity` | `GeneralSettingsScreen`:默认短信应用/发送音/通知/滑动删除 + **彩信传输三选**(AUTO/PLATFORM/HTTP,ADR-0003 手动开关落地)+ topLevel 时"高级"行 |
| 每卡 | `PerSubscriptionSettingsActivity` | `PerSubscriptionSettingsScreen`:群发彩信(对话框)、本卡号码(对话框)、自动检索、漫游检索、送达报告;运营商门 + 非默认应用禁用,全部保留 |

## 零漂移锚点
- 每卡开关写旧 `BuglePrefs.getSubscriptionPrefs(subId)` 同键(`group_mms_pref_key` 等)——发送/下载链路读同一份存储;:app `LegacySettingsRepositoryPrefsTest` 四条往返测试守卫键名。
- 群发彩信对话框 = 旧 `GroupMmsSettingDialog` 语义;号码 canonical-等值-清除 = 旧 `PhoneNumberPreference.setText`;号码变更后 `ParticipantRefresh.refreshSelfParticipants()`。
- hub 行数据 = participants 查询 `sub_id <> -2`(旧 SettingsData.java:141-146 loader 语义)。
- 传输模式持久化 = `TransportModeStore`(phase-4 Z1 预留的"设置面入口"),经 `:core:domain` 的 `MmsTransportPreference` 枚举隔离(feature 只见域契约)。

## src/ 豁免申报(legacy Java 最小编辑,U1 先例)
- `SettingsActivity.java`:onCreate 多卡分支换 ComposeView(旧 SettingsFragment 注释保留);单卡重定向不变。
- `ApplicationSettingsActivity.java`:onCreate 换 ComposeView;title/topLevel 逻辑移入桥(`SettingsAccess.kt`,topLevel=设置/否则=常规设置)。
- `PerSubscriptionSettingsActivity.java`:onCreate 换 ComposeView;subId/title extras 读取原样。
- 三个 Activity 的 ActionBar 隐藏(桥内 `hideSupportActionBar`),Compose TopAppBar 接管;返回 = finish。

## 新模块
`:feature:settings`(骨架照 :feature:conversation;无 Nav3/serialization——不走返回栈);字符串自有(values + values-zh-rCN),S7 删 :legacy 时与旧 res 脱钩。

## 测试
- `:feature:settings` 8 条(hub 排布/通用刷新与乐观更新/每卡映射与委托 + 三屏 Robolectric 冒烟,视口外行用 performScrollToNode)。
- `:app` 4 条偏好零漂移往返(@Config application=CharacterizationTestApplication——首版漏写导致真 BugleApplication 抢注 Factory,已修,教训入记忆)。
- 全仓 `gradlew test` 全绿(零既有断言改动)。

## 遗留
- LicenseActivity 仍 legacy(S3 批量翻转);滑动删除的 Compose 列表手势未实现(仅偏好存在,挂 U1 打磨)。
