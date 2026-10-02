# Messaging(短信/彩信应用)

一个 Android 短信/彩信应用(源起 AOSP Bugle)的领域通用语言。迁移重构期间,所有新代码的命名以本词汇表为准。

## Language

### 核心模型

**Conversation(会话)**:
与一个或多个参与者之间的消息线程,是列表与消息流的组织单元。
_Avoid_: 线程、聊天室、Thread(代码层保留 threadId 仅指 Telephony Provider 的线程标识)

**Message(消息)**:
一条已收或待收/已发或待发的短信或彩信记录。
_Avoid_: 短信、SMS(协议细节词)、气泡

**Message State(消息状态)**:
一条消息在其生命周期(草稿→发送中→已发送→已送达/失败;接收方向含彩信下载各阶段)中所处的位置。
_Avoid_: 状态码、status

**Part(部件)**:
消息的组成单元:一段文本,或一个附件(图片/视频/音频/名片)。一条消息可含多个部件。
_Avoid_: Attachment(仅限 UI 层口语)、媒体项

**Participant(参与者)**:
会话中的一个对话方:联系人、陌生号码,或本机自己。
_Avoid_: 成员、收件人(收件人是发送时指定的参与者子集)

**Self(自身参与者)**:
本机某个订阅在会话中对应的参与者行,携带该会话使用的订阅身份。
_Avoid_: 我、本机账号、自己

**Self Auto-switch(自动切换 Self)**:
当收发上下文表明会话应使用另一条订阅(如对方号码归属另一张卡)时,把会话绑定的 Self 自动切换过去的内置行为。
_Avoid_: 自动选卡、SIM 切换

**Subscription(订阅,subId)**:
一张可用 SIM 卡在系统中的身份标识;本应用内一切收发、配置、偏好都按订阅区分。
_Avoid_: SIM 卡(口语可用,代码中统一 Subscription/subId)、双卡

**Draft(草稿)**:
正在编辑、尚未提交发送的消息内容,按会话归属暂存。
_Avoid_: 未发送消息

### 收发与协议

**Default SMS App(默认短信应用)**:
被系统指定为唯一可写 Telephony Provider 的应用角色;本应用必须时刻承担该角色才能正常收发。
_Avoid_: 系统短信、默认应用

**Telephony Provider**:
系统提供的标准短信/彩信存储(content://sms、content://mms),是跨应用互操作的法定数据源。
_Avoid_: 系统数据库、framework 库

**Pending Message(待处理消息)**:
已提交但尚未完成的发送或彩信下载,排入按订阅区分的待处理队列等待调度。
_Avoid_: Outbox、发件箱、挂起消息

**Sync(同步)**:
本应用存储与 Telephony Provider 之间消息记录的对账过程,保证两边一致。
_Avoid_: 备份、导入

**Delivery Report(送达报告)**:
网络回传的"接收方已收到短信"凭据,用于把消息状态推进到已送达。
_Avoid_: 回执、报告

**MMS Notification(彩信通知)**:
一条告知"有彩信待取"的通知 PDU;据此自动或手动下载真正的彩信内容。
_Avoid_: 通知(泛指系统通知时除外)、推送

**Class 0 Message(Class 0 短信)**:
不落库、弹窗即时展示、由用户保存或丢弃(或超时丢弃)的特殊级短信。
_Avoid_: 闪信(口语可用)

**Quick Reply(快捷回复)**:
不经界面、无二次确认直接代用户发出短信的系统能力(通知回复、拨号盘拒接短信等入口)。
_Avoid_: Respond-via-message、快速回复

**Carrier Config(运营商配置)**:
按订阅加载的彩信参数集(最大消息尺寸、UA、MMSC 地址等),决定彩信收发的行为边界。
_Avoid_: MMS 设置、APN(APN 仅指接入点本身)
