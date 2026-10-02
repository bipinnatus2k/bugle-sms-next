# S8 条目池:打磨项(非线性,随时插队,2026-10-03)

条目间互不依赖;标注了与主线票的天然汇合点。每条动手前先在本文件销账。

| # | 条目 | 来源 | 汇合点/备注 |
|---|---|---|---|
| 1 | widget 打磨:深色主题变体、LARGE/MEDIUM/SMALL 尺寸档、列表"更多会话"尾行+头部点击回列表、预览图 | s5-widgets.md:22-24 | 无依赖 |
| 2 | 会话列表滑动删除手势(归档) | s1-settings.md:33 | 无依赖 |
| 3 | Nav3 升 1.2 稳定线 + `lifecycle-viewmodel-navigation3` per-entry VM 作用域(修多选态残留) | ConversationListEntries.kt:38-45 登记欠账 | Nav3 已 1.2.0 stable(2026-09 核实);需同步核对 catalog 其余升版空间 |
| 4 | 通知 deleteIntent 接线(失败通知删除动作) | s4-notifications.md:21-24 四差异之一 | 无依赖 |
| 5 | VCard 详情"添加到联系人" | s3b-entry-flips.md:16 | 无依赖 |
| 6 | UIIntents 现代化收口 | s4 真机反馈二 | 与 S7b L3 自然汇合,可提前设计 |
| 7 | 企业(ENTERPRISE)联系人目录支持 | s2-contactpicker.md:18 | 按需求反馈决定做不做 |
| 8 | D1 增量:环形日志、MMS PDU 注入、时间偏移、ADB 广播驱动 | d1-debug.md:36-38 | 环形日志对 ISSUE-001 定位有用,可提前 |
| 9 | **ISSUE-001**:失败通知可观察守卫根因 | open-issues.md | 不排期:等真机复现 → D1 诊断定位树两腿排查;缓解已上线 |

设备依赖项(ISSUE-001、widget 真机项)随真机反馈插队,不等票序。
