# S5 票面:Glance 双小部件(2026-10-02)

## 范围
新 `:feature:widgets` 模块,Glance 1.2.0(catalog 已备;Coil 3.1.0 同代约束下的稳定线):
- **会话列表小部件** `GlanceConversationListWidget`:前 5 会话(名 + 摘要),行点击
  打开该会话;
- **单会话小部件** `GlanceConversationWidget`:配置 = S3b 已翻转的
  WidgetPickConversationActivity(写 legacy `bugle_widgets` prefs,键
  `conversation_id`+appWidgetId——直读同文件同键,零漂移);展示最近 5 条
  (出站带"我:"前缀),整卡点击打开会话;未配置显示引导文案。

## 机制
- 数据 = ConversationRepository 的 Room Flow(`collectLatest` + 每次发射
  `provideContent`)——legacy/现代任何写库经失效桥重放,widget 实时刷新,
  等价旧 `notifyConversationListChanged` 广播链;
- 点击 = `actionRunCallback` + ActionCallback 显式 ComponentName(字符串引用
  ConversationActivity,extra 与 `UI_INTENT_EXTRA_CONVERSATION_ID` 一致;模块不依赖 :app);
- manifest 新增两个 receiver(exported=false);**与 legacy 提供者并存**(不同
  component 名),桌面会出现两组小部件入口,legacy 组随 S7 删除。

## 刻意差异(工单申报)
- 单布局(旧 LARGE/MEDIUM/SMALL 三档尺寸变体未迁移;resizeMode 自由拉伸);
- 无深色主题变体/预览图(白底基础面,后续打磨);
- 列表小部件无"更多会话"尾行(旧有;点击头部打开列表留待打磨)。

## 验证
全仓 `gradlew test` 全绿(2m23s;Glance 层无单测——数据链复用已测仓库,UI 面靠真机);
APK 41.7MB(+8MB Glance 调试 dex,R8 后回落)。
**真机清单**:桌面长按 → 小部件列表出现两个 Messaging 入口;添加列表小部件 →
显示会话/点击进会话;添加单会话小部件 → 配置页选会话 → 显示消息/点击进入;
收发消息后两个小部件自动刷新(注入短信亦可验证)。

## 真机反馈修复(2026-10-02):列表部件对齐
- **可滚动**:Column+take(5) → Glance LazyColumn(旧 RemoteViews ListView 语义,
  不因部件高度截断;数据面取前 30 行)。
- **头像**:每行 36dp 头像——协程侧解码联系人缩略图为 Bitmap(Glance 1.2 的
  ImageProvider 无 Uri 重载),无图/失败回退首字母色块(与列表屏 ContactAvatar 同语义)。
- 工程坑(记忆):Glance 1.2 items() 无 itemId 形参;cornerRadius/Box 均需显式 import
  (修饰符链上不能全限定);纠缠的字符串补丁果断整文件重写。
