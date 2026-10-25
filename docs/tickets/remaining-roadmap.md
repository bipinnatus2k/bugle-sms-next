# 剩余工作路线图(S6 → 稳定期)(2026-10-03)

依据 2026-10-02/03 全量审计(两轮代码探索 + 三处手动核实)与本轮拍板(Q1-Q9 答案),
非严格线性——三条轨道相互独立,可按真机可用性交错推进。

## 依赖图

```
轨道A(数据,核心正确性)   S6 数据收口 ─────────────────┐
轨道B(UI 附件,功能回补)   U4 附件选择器移植 ───────────┼──→ S7b 删除+Kotlin化 ──→ 稳定期门槛
轨道C(UI 前置+偏好)       S7a 前置翻转+偏好迁移 ───────┘         │
                                                            ├─→ R8 开启(应用稳定后)
S8 打磨条目池(互不依赖,随时插队)────────────────────────┘
ISSUE-001:开放,不阻塞任何票(等真机复现 + D1 诊断;3 天年龄上限缓解 2026-10-04 起
手动禁用,见 open-issues.md)
```

- **S7b 的三个硬前置**:S6(旧栈活跃写路径清零)、U4(mediapicker 遗留可删)、S7a(屏全翻转 + 偏好迁完)。
- **推荐推进序**:S6 → S7a → S7b 为主线(数据正确性优先),U4 任意窗口插入,S8 见缝插针。
- **稳定期门槛**(用户拍板,均不排在删除票内):真机日常长跑无回归 →
  ① R8/minify 开启(混淆面回归清单另立);
  ② schema 终局 = 既定"**务实清理**"(保留 Room 映射的 5 表形态,删死列/触发器/视图 +
  Provider 残余,落 ADR-0005 记录重设计取消)——2026-10-03 拍板后置至稳定期;
  ③ **P8 微调票**(既定约定):用户在 IDE 将 PDU Java 转 Kotlin 之后,由本仓跟进编译
  修正与小重构。

## 追加轨道(2026-10-06 架构评审立案)

- **S9 写路径收口**(✅ 2026-10-06 完成,docs/tickets/s9-write-paths.md):S6 只收口了
  sync/接收/参与者/送达报告;发送/草稿/删除/重发/重下载/会话创建六族 31 调用点已全部
  经 SyncConversationOrchestrator/RoomMessageRepository/RoomConversationRepository 直写
  (ConversationOpsDirect/MessagingOpsDirect 两直连体删除),ADR-0001 写路径绞杀收官。
  范围外遗留:会话列表写族(归档/删除/已读/聚焦/拉黑,LegacyConversationOperations)
  仍委托 :app,另案——已由 S12 收口(见下)。
- **S10 TODO 全景清账**(docs/tickets/s10-todo-sweep.md,2026-10-07 立案,同日 T10.1-T10.7
  实施完成:1abe916a / 41504150 / 253aae22 / 7794e4f6 / 4cd522f8 / 81592c44 / 7f6577d9;
  s8-polish #2/#10-13/#18/#19 同步销账):全仓 55 处
  TODO 注释五类盘点后拍板(grilling Q1-Q15)。实施:A 类 8 项(paging 家族 + ChipTextField
  + 多选菜单对照 + SwipeToDismissBox,即 s8-polish #2/#10-13/#18/#19 的实施载体)+
  C 类 Y3 FGS 最小收口。登记:B 类 W2 存疑点 3 项用户拍板先不做(TODO 原样保留,
  不排期);- **S11 发送链可靠性 + 通知语义重整**(docs/tickets/s11-send-reliability-notifications.md,
  2026-10-07 立案,同日 T11.1-T11.6 实施完成:30a166cf / e8aa465b / c08d0f02 / bb58ba52 / 4ebb69ad;
  s8 #8 环形日志同步销账):发送回执 manifest 化(进程死亡丢回执)+ 无线电
  恢复扳机 + 非默认短信应用回归 legacy 禁发 + D1 环形日志(s8 #8 销账载体)+ 通知存活
  语义 seen→read(用户给定规格:进会话/手动已读才清);解锁前"显示数字"登记 open-issues
  待取证。Q1 结构性修复+环形日志 / Q2 禁发 / Q3 用户规格,已拍板。
- **S12 legacy db 残余收口**(docs/tickets/s12-legacy-db-closeout.md,2026-10-08 立案并
  实施完成:8e13e078 / f14516bc / 64937779):A 会话列表写族(归档/删除/已读/聚焦/拉黑)
  Room 直写(编排器写族段 + markThreadRead 补 MMS 腿 + 渠道删除归 notifier + UiReads 缝
  +2,LegacyConversationOperations 缝退役)+ B MMS 接收缝 DB 半边下沉(MmsPlaceholderWriter
  承接占位事务/失败收尾,LegacyMmsOperations 收窄为 telephony/媒体/UI 面)+ C 设置页残余
  (rawQuery→ConversationDao 直读,刷新走 ParticipantRefreshAccess)。ADR-0001 绞杀收官:
  生产代码对 bugle_db 的 legacy 触点仅剩通知栈读库面(用户拍板 S11 之后收尾)+ src/
  基建本体(终局清理);src/ParticipantRefresh 至此零外部调用者(死线随终局)。
D 类 ~34 处 legacy AOSP TODO 下一会话另票逐条审修;Y3 豁免面增强(Q12-b:
  ①排水协程持续持有 WorkManager expedited worker 的豁免上下文——当前
  tryStartForeground 已按窗口缺失降级兜底,功能不缺、属加固面;②QueuePokeWorker
  的 expedited 策略复核)遗留;E 类散文/资源注释不动。
- **hygiene-boundaries**(docs/tickets/hygiene-boundaries.md)::core:common 死模块、
  跨 feature 依赖、widgets 越层、构建脚本收口、平台构建四件套删除。
- **上帝类拆分(登记不排期,稳定期候选)**:RoomSyncService(1058 行)+
  SyncConversationOrchestrator(2174 行,2026-10-25 复测;S12 A 族写段落位后增长)——承接
  s6 票:356"S7 拆分"一句(各票未承接,转正);SendQueueEngine(864 行,2026-10-25 复测);
  TelephonySmsGateway 胖接口(15 方法)。
- **Nav3 宿主形态开放问题**:浏览型 9 页(已全部 Compose 化)是否收编 Nav3,
  归 ADR-0004 修订后的开放问题,可与 S8 池 #3(Nav3 升级)同窗评估。

## 追加轨道(2026-10-25 全票审计 + 用户五项判定后立案)

- **S13 legacy db + datamodel 迁移终局**(docs/tickets/s13-legacy-datamodel-final.md,
  推进裁定 Q8=A:分窗——①叶子批立即、②通知栈读库面紧随(前置已满足)、③④⑤ 排后,
  每窗独立提交 + 全绿 + 真机冒烟):用户点名 BoundCursorLoader/CursorQueryData/
  datamodel/binding/ContactUtil "等"未登记残余;全量盘点(73 kt)后按依赖方向分五
  阶段(叶子批→通知栈读库面→Factory 缝→P8→视图 SQL 纯 Room 化),终态 = src/ 清零 +
  生产 bugle_db 触点清零;D 类 TODO 随文件消亡部分自动销账。
- **S14 :app DI/桥接层规整**(docs/tickets/s14-di-bridge-hygiene.md):Access 分流
  (ConversationAccess 四职能拆解)+ 4 个 VM 迁 @HiltViewModel/hiltViewModel(c0d8bfb2
  已证组合内可用;EntryPoint 保留给 receiver/service 引导面(Q9 裁定:按内部函数职能拆散,落点自定,原 Access 文件删除——含 core ConversationUiAccess,不做更名)+ AGENTS.md 三处文档同步("Hilt only :app"失实/K2 限制过时/槽位
  示例过期)。
- **S15 Compose 规范修正**(docs/tickets/s15-compose-conformance.md):按 Google 官方
  compose-agent/jetpack-compose-audit skills 重审,四类目 7/7/8/8(源推断);15 项发现
  入票(selectedMessages remember 化、GalleryTab 分页状态上提、ConfirmBar 守卫与高度
  算式错位、裸 dp 清扫、死代码块等);Q10 裁定两批:批1(非 ③-r2 文件)立即,批2 等新 ③ 规格交付后同窗。
- **chatui 规格重新规划**(docs/tickets/chatui-spec-replan.md):③⑤⑦ 规格共性缺口
  (无视觉真相源/净室边界未定义重述粒度/手改无合法化通道)。R1 技术路线 + grilling
  Q1-Q6 全部落位(2026-10-25):自绘为准,m3 白名单 = theme/color/typography +
  Text/Icon/Surface,IconButton 家族禁直用改 Modifier 定制,其余 m3 拒绝(屏级骨架
  纳入替换路线后置另票);参照树 = stream-chat-android-develop/stream-chat-android-compose
  仅设计方可读;0c263698 删除重写;⑤ 仅 4ff2fb01 需申报;ADR-0005 修订 + ADR-0006 新立;
  **③-r2 现稿作废冻结重排**(DropdownMenu 浮层实现不了 + 未考虑气泡共享元素动画),
  探针读数保留作新规格数值层素材。实施序见票内 DAG:ADR 起草/S13①/S15 批1/S14
  非冲突部分可先跑;新 ③ 规格交付后串 S15 批2 + T14.3/T15.8 + ⑤ 回写 + composer 自绘。
- **审计账目回写池**(2026-10-25 全票审计发现,纯文档回写;已派后台子代理执行中,不占主线):s8-polish
  #14-#17 已实现未销(按票面重做会撞车);s4 反馈五"3 天年龄上限生效"与现状(注释
  禁用,ISSUE-001)失同步;phase-5 缺实施回写;u4"feature 直依 mediapicker"表述已被
  7e9b1929 回摆;s7b 未登记 :core:mmslib 抽取;上帝类行数已就地更正(见上)。

## 本轮拍板记录(2026-10-03)

| 决策点 | 结论 |
|---|---|
| S6 范围 | 宽数据收口:Sync + 接收落库事务自持(auto-switch Self 下沉 domain)+ ParticipantRefresh(含 SIM 热插拔)+ 送达报告消费接入引擎(推翻 PlatformSmsTransport.kt:110 "归删除票"旧计划) |
| Sync 基线 | 特征测试先行,逐条语义等价移植,不简化;D1 增 sync 展示 |
| S7 完成定义 | **零 Java 收官**(BugleApplication/receivers/UIIntents/偏好栈全 Kotlin 化,src/ 与 :legacy、vendor 全删) |
| 偏好迁移 | S7a 内 BuglePrefs 三件套 → DataStore(含首启一次性迁移、每卡);通知铃声维持渠道制不回退 |
| 附件选择器 | **推翻"随删除票删 mediapicker"原计划**:样式+功能忠实移植(用户:短信发图仍有人/地区在用);相机+录音补齐(Q6=a) |
| 欠账处理 | 不设独立清理票,触碰相邻文件顺手清,S7b 删除评审兜底;ISSUE-001 维持开放 |
| S8 | 条目池制,非线性,随时插队 |
| R8 / schema | 双双后置至应用稳定(用户:太着急) |
