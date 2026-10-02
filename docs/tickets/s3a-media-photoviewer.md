# S3a 票面:会话内媒体展示 + Compose 全屏照片查看(2026-10-02)

S3 拆两刀:S3a = 媒体展示 + 照片查看器(本票);S3b = Share/转发/Class0/快捷回复/WidgetPick/VCard(下票)。

## 会话内媒体(S3a ①)
- 域:`Message.attachments: List<MessageAttachment(uri, contentType)>`(parts 表非文本部件;默认空,既有构造零破坏)。
- DAO:`observeAttachmentPartRows` 逐行返回(message_id/uri/content_type,JOIN messages 剔除草稿 status=3,同消息流过滤 :770-772);**不做 group_concat 聚合**——uri 含 "|" 等字符,引号转义不安全,归组上移仓库层。
- 仓库:`observeMessages` = combine(消息行流, 附件行流) 按 message_id 归组 copy 进 Message(任一表变化重放;VM/屏零改动消费)。
- 屏:气泡内图片附件渲染缩略图(Coil,圆角 200×240 上限,点击回调);非图片附件显示类型 chip 可点。回调 `onOpenAttachment(uri, contentType)` 出参到 :app 桥。

## 照片查看器(S3a ②,替换 vendor photoviewer 的现代面)
- `:feature:photoviewer`:`PhotoViewerScreen` = Coil AsyncImage + transformable 捏合缩放(1-6x)/双指平移/双击 2.5x 复位,scrim 背景 + 返回。
- `BuglePhotoViewActivity` 内容翻转(src/ 豁免):extends AppCompatActivity + ComposeView,manifest/主题不变;extra 兼容双键——新桥传 `UI_INTENT_EXTRA_ATTACHMENT_URI`,旧 widget 入口 vendor builder 的 `initial_photo_uri` 也认(单张展示该 uri)。
- :app `PhotoViewerAccess.openAttachment`:图片 → BuglePhotoViewActivity;视频/其他 → 系统 ACTION_VIEW(旧 launchFullScreenVideoViewer 同语义)。
- **与旧 vendor 查看器的刻意差异**:无多图横滑分页(按被点附件单张打开)、无进底缩放动画。

## 测试
- `messageStream_aggregatesNonTextParts_asAttachments_andExcludesDrafts`(:core:data,含草稿附件排除)。
- 全仓 `gradlew test` 全绿(8m39s,零既有断言改动);APK 38.1MB。

## 列名备注(坑)
parts 表实际列名 = `uri`(PartEntity @ColumnInfo;legacy 常量 CONTENT_URI 的字面值),messages 状态列 = `message_status`——SQL 里写 content_uri/status 会被 Room 校验直接拒。
