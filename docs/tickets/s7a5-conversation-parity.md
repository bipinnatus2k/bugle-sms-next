# S7a.5 票面:会话屏 parity 批次(S7b 删除前最后一批 parity,2026-10-04)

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
