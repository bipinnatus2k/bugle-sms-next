# S7a.5 票面:会话屏 parity 批次(S7b 删除前最后一批 parity,2026-10-04)

> **完成回写(2026-10-04)**:P-A/P-B/P-C+D 三 commits(9c9f9112 / 5fdc1fdc /
> 28b0a4b1),全仓单测绿。执行中的发现与偏差:
>
> 1. **票据前提修正 ×2**(读旧码后):legacy **没有日期分隔行**(无 Today/Yesterday
>    资源、无分隔逻辑,分组只有一分钟聚簇)——P-D 按用户 TODO 为新增功能实现,派生
>    `deriveConversationRows` 纯函数,格式按票面(今天/昨天/地区短日期),最旧一组也带
>    头部分隔;时间行**入向出向都取 received_timestamp**(旧
>    getFormattedReceivedTimeStamp 是唯一取数,票面"出向用 sent_timestamp"不成立,
>    出向行的 received_timestamp 即本机发出时刻)。
> 2. **P-A**:打电话按票面裁决走 ACTION_DIAL(旧为 ACTION_CALL + 紧急号拦截,DIAL 不
>    直接呼出故无拦截需求);可拨门槛 = FEATURE_TELEPHONY + sendDestination 电话号
>    形态(旧 isPhoneNumber 的字符集代理,评审补齐);加联系人直接起 INSERT_OR_EDIT
>    意图(旧有 AddContactsConfirmationDialog 确认层,未迁);加联系人门槛 = contactId
>    == null(旧 lookupKey 为空的投影等价);归档后/删除后关屏按旧 closeConversation
>    语义;原顶栏的 设置/已归档会话/屏蔽的联系人 是列表屏入口,回归
>    ConversationListScreen(该屏本就有)。
> 3. **P-B 形态改版(用户裁决 2026-10-04,覆盖票面 ModalBottomSheet 裁决)**:BottomSheet
>    长按菜单与系统长按复制冲突且无法支持多选 → 改为**选择模式顶栏**(列表屏
>    SelectionTopBar 同款;即旧单消息 ActionMode 的语义,ConversationFragment.java
>    :270-362):长按进选/点击翻选,顶栏 = Close + 计数 + 分享/复制图标 + 溢出
>    (转发/保存/详情/重发/下载,可见性同旧 prepare)+ 删除图标(任意选中集,
>    多选批量删除 = 逐条入队);单条动作仅恰好选中一条时可见;选择模式下不套
>    SelectionContainer(点文本归翻选手势);选中描边 = ConversationListEntry 同款。
>    原八项可见性条件不变(对照 ConversationFragment.java:278-290,保存放宽已申报)。
> 4. **P-B 其余**:可见性对照
>    ConversationFragment.java:278-290(除已申报的保存放宽);保存附件 = 消息级长按
>    无部件粒度,放宽为"有附件即显示"(旧为长按命中的部件非空),保存全部附件,Q+
>    MediaStore RELATIVE_PATH 复刻 SaveAttachmentTask,**pre-Q(minSdk 26-28)计失败
>    toast**(现代清单不再申请 WRITE_EXTERNAL_STORAGE,偏差申报);转发走 :app 桥组装
>    legacy MessageData 草稿形态(createForwardedMessage 同构),"Fwd: "主题前缀随
>    mms 主题列缺失暂缺(偏差);详情对话框 = 类型/来自/收件人(入向含所用 self)/
>    发送(入向原始)/发送-接收/SIM(多卡)行,旧对话框的彩信主题/优先级/大小三行随
>    数据面未建暂缺(偏差);SIM 名缺失省行(旧按槽位号兜底,本侧无槽位列)。
> 8. **P-C 聚簇**(评审补齐):时间行/卡号行沿用旧的分钟聚簇抑制
>    (getCanClusterWithNextMessage,ConversationMessageData.java:142-165)——同发件人/
>    同方向/同卡且相差 ≤1 分钟时只在簇的最新一条显示。
> 8. **P-D 格式**:"M月d日"以 DateUtils 本地化短日期呈现(zh="10月4日"、en="Oct 4"),
>    非手写 SimpleDateFormat(保其它 locale);今天/昨天走资源串。
> 8. **测试工程注意**:Robolectric 手势级长按会踩两个原生图形坑(选择容器放大镜
>    PlatformMagnifier.dismiss NPE;涟漪层重绘矢量 DrawCache→Bitmap.createBitmap
>    null NPE,均以探针测试实证)——长按交互测试一律走
>    `performSemanticsAction(SemanticsActions.OnLongClick)`(combinedClickable 自带
>    该语义动作),测试侧另以空 Indication 关涟漪兜底。未测的平台粘合(申报):
>    分享/转发/加联系人的意图实发、MediaStore 成功路径——设备评审材料。
> 8. **用户并发手改(需求)**:ConversationRows.dayOf 的 SDK 分支防护
>    (LocalDate.ofInstant 是 API 34+,minSdk 26),作者 = 用户,原样入库。

来源 = 用户代码标注(S7a device-review 提交 a06b3c35 的 #14-#17)+ 用户裁决
(TooManyParticipants → Snackbar,已在本票开工时落地并单独提交)。
**顺序裁决**:本批次先于 S7b 删除执行(趁 parity 裁判测试与 legacy 参照在位)。

## 权威锚点(已读定,行号即旧码)

- **会话级顶栏菜单** = res/menu/conversation_menu.xml:
  打电话(action_call)/ 添加联系人(action_add_contact)/ People & options(已有入口)/
  归档(action_archive)/ 取消归档(action_unarchive,按当前态二选一显示)/ 删除会话(action_delete)。
- **消息长按菜单** = res/menu/conversation_fragment_select_menu.xml(旧为单消息 ActionMode):
  分享(share_message)/ 转发(forward_message)/ 保存附件(save_attachment)/
  复制文本(copy_text)/ 查看详情(details)/ 重发(action_send,失败态)/
  下载(action_download,彩信手动下载)/ 删除消息(action_delete_message)。

## 任务分解

**P-A 顶栏菜单补全**(ConversationScreen DropdownMenu 重排为 legacy 集合):
- People & options / 归档↔取消归档 / 删除会话:走既有委托缝
  (LegacyConversationOperations.archive/delete 已有;归档态需要 VM 暴露当前会话
  archived —— 查 ConversationRepository observe 面,缺则加);
- 打电话 / 添加联系人:需要对端号码(参与者 normalized/display)——ConversationViewModel
  需暴露对端地址(参与者查询已有 observeConversationParticipants 类面,C4 加过);
  打电话 = ACTION_DIAL;添加联系人 = ContactsContract 插入意图(带号码);
  两项若无现成数据面,随数据面补齐一并做,不许硬编码号码。

**P-B 消息长按菜单**(MessageBubble combinedClickable 长按 → 底部动作条或对话框形态,
M3 无 ActionMode 等价物,取 ModalBottomSheet 承载菜单项):
- 复制文本:ClipboardManager(仅 text 非空时可用);
- 分享:ACTION_SEND text/plain(message.text);
- 转发:UIIntents 转发入口(ConversationPickerScreen 已有 Forward 形态,S3b);
- 删除消息:走委托缝(查 LegacyMessagingOperations 有无 deleteMessage;无则加,
  旧锚 DeleteMessageAction.deleteMessage(messageId));
- 重发:失败态显示;走 ResendMessageAction 委托缝(ConversationData.resendMessage 旧锚
  :615,查 Modern 侧 ResendMessage 通道,无则加缝);
- 下载:彩信手动下载态显示;RedownloadMmsAction 委托缝(ConversationData:609 旧锚);
- 保存附件:有附件时显示;经 MediaUtil 保存到 Downloads(旧锚 MessagePartCenter/
  ConversationFragment saveAttachment —— 实现前先读旧码定锚);
- 查看详情:旧为 MessageDetailsDialog(legacy);新做 Compose 对话框,内容对照旧
  对话框字段(类型/来自/收件人/发送时间/大小/状态)。

**P-C 气泡元信息行**(MessageBubble 尾部 //TODO「发送时间、卡号」):
- 时间:received_timestamp(入向)/sent_timestamp(出向)按 legacy 格式
  (ConversationMessageView 的时间行,读旧码取格式串);
- 卡号:多卡会话才显示(selfSubs.size >= 2 时);数据面:Message.selfId → 参与者 →
  subscription_name/颜色;若 dao 无该连接,按 s3a 的 combine 模式补
  (participants join messages.self_id)。

**P-D 居中时间分组**(ConversationScreen items //TODO):
- 相邻消息跨日时插入居中分隔行(格式对照旧 ConversationMessageView 的日期分隔,
  读旧码取串:今天/昨天/M月d日);reverseLayout 下倒序相邻比较;
- 实现形态:派生列表 List<ConversationRow>(Message | Separator)替换直接 items。

**P-E Snackbar(已完成)**:TooManyParticipants → picker Scaffold SnackbarHost
(用户裁决 2026-10-04;Toast 分支删除)。

## 纪律
- 裁判:ConversationScreen 既有 Compose/VM 测试零改全绿;新增交互补测试;
- legacy src/** 仍只读;新动作一律走委托缝(S7b 单点删除);
- 完成后票据回写 + 分 commits(P-A、P-B、P-C+D)+ 全仓绿。
