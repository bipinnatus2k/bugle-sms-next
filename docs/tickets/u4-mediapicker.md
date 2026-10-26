# U4 票面:附件选择器移植(mediapicker,2026-10-03)

用户拍板:**推翻 phase-7 原计划"ui/mediapicker 随删除票删除"**——样式与功能忠实移植
(短信发图片仍有人/地区在用;相机+录音补齐 = Q6 选项 a)。前置依赖:无,与 S6/S7a 并行;
**是 S7b 删除 `ui/mediapicker`+`ui/attachmentchooser` 的前置**。

## 相机与录音形态(2026-10-03 用户拍板;勘误:此前一度被误写为"应用内全屏、不跳系统相机",
## 与用户原话矛盾,已按原话改正)
- 相机 = **应用内 CameraX 预览为默认 + 扩展按钮拉起系统相机页的双模**:CameraX 预览
  view 上设扩展按钮,点击经 `TakePicture`/`CaptureVideo`(ActivityResult 契约)拉起
  **系统相机页面**拍摄;拍摄完成返回 → 产出入待发附件集 → 退出系统相机、回到面板。
  目的:部分系统下第三方应用相机拍摄效果差(夜景/HDR 等 OEM 处理管线仅在系统相机内
  生效),必须由系统相机执行拍摄才能解决。
- 录音 = 应用内 `AudioRecord` + 声波可视化(移植 legacy SoundLevels 语义),非系统录音器。

## 任务分解

**MP1 模块与面板骨架**
新 `:feature:mediapicker`;`MediaPickerScreen`:底部面板 ↔ 拖拽全屏切换(仿 legacy
`MediaPickerPanel` 手势语义),类型页签 = 图库/相机/录音/文档(image/video/audio/doc;
vcard 走文档口,不做专用 chooser);选中集与确认条;类型开关由会话屏传入。

**MP2 图库选择器**
MediaStore 查询(Paging 3 分页)+ Coil 缩略图;多选上限接 MmsConfig
(`recipientLimit`/附件数上限同源 legacy);视频时长/体积预检复用 legacy 阈值语义。

**MP3 相机选择器(双模)**
- 默认:面板内 **CameraX 预览** + 拍照/录像——实现用官方 Compose 封装
  **`androidx.camera:camera-compose`**(`CameraXViewfinder`,用户拍板;2026-10 核实该
  构件 1.6.2 stable 与 catalog 现钉的 CameraX 1.6.2 同线,新增 `camera-compose` alias
  同 `version.ref` 引用即可,**不引 1.7.0-alpha**);产出写入 `MediaScratchFileProvider`
  体系(与 `PendingAttachmentData` 等价物链路一致);权限被拒态 UI(复用设计系统空态)。
- 扩展按钮:预注册输出 Uri(scratch provider + `grantUriPermission`)→
  `TakePicture`/`CaptureVideo` 契约拉起系统相机页;返回后按契约结果把产出接入同一条
  附件链。两模式产出 contentType/尺寸语义一致,下游无差别。
- 工程注意:系统相机在前台期间本 Activity 可能被杀——扩展按钮状态经 ViewModel/
  SavedState 恢复,返回后 CameraX 绑定重建;契约失败/用户放弃时不产生附件、面板原样。

**MP4 录音选择器**
`AudioRecord` 采集 + 实时声波(移植 `SoundLevels` 振幅可视化)+ 试听/重录;
产出 audio/3gpp(或 aac,按 legacy contentType)附件入待发集。

**对接**:会话屏"附件"入口从 Photo Picker/OpenDocument 切到本面板(替换
`ConversationScreen.kt:79` 的 U4-lite 临时面);待发附件预览沿用 S3a 附件聚合链。

## 刻意差异(工单申报)
无 location chooser(legacy 虽有位标志,无实现面);联系人 chooser 不做(选人已有专屏)。

## 验收
`:feature:mediapicker` Compose 测试(面板态机/多选上限/权限态/系统相机契约返回链)+
对接测试(选中→待发集→发送链);全仓绿。
**真机清单**:四类附件各发一条(含跨运营商 MMS 尺寸压线用例);面板拖拽/页签;
**扩展按钮拉起系统相机拍照/录像 → 返回后附件入待发集、CameraX 预览恢复;连续两次
进出不崩不丢(含系统相机前台期间进程被杀的恢复路径)**;录音波形与试听;拒权后的
引导文案;深色主题。

## 完成回写(2026-10-04,MP1-MP4 + 对接全部落地)

### 交付面
- `:feature:mediapicker`(新模块,messaging.android.library + compose,无 DI 面):
  `MediaPickerPanel`(MP1 面板态机:半屏 215dp+页签条 ↔ 全屏、fling 收档纯函数
  `resolveFlingExpansion`、页签 图库/相机/录音/文档、选中集确认条)+ `GalleryTabContent`
  (MP2)+ `CameraTabContent`(MP3 双模)+ `RecordAudioTabContent`(MP4)+ `DocumentTabContent`
  (OpenDocument 多选,vcard 走此口)。产物落点 = `MediaScratchFiles`(androidx
  FileProvider,cache/mediascratchspace,清单注册 grantUriPermissions,authority
  `dev.bipinnatus.messaging.mediapicker.scratch`)。
- 对接:`:feature:conversation` 新增对 mediapicker 的依赖;"附件"按钮 → 面板开合
  (U4-lite 的 PickVisualMedia/OpenDocument 启动器已删,文档口并入面板);选中即
  `addAttachment`、取消 `removeAttachment`、确认/收起回输入区。OutgoingAttachment 链
  零改动(attachments combine 链、send() 原样)。
  > **更正(2026-10-25 审计)**:上句「`:feature:conversation` 新增对 mediapicker 的
  > 依赖」已不成立——提交 7e9b1929 改回 **:app slot 聚合模式**:feature/conversation/
  > build.gradle.kts 现无 mediapicker 依赖,消费点 = app 侧 ConversationAccess.kt 的
  > mediaPickerPanel 槽位实现(Slot 类型 `MediaPickerPanelSlot` 在 :feature:conversation
  > 定义、:app 注入 `MediaPickerPanel`),与 AGENTS.md 跨 feature 依赖禁令一致。
  > 原句保留作历史,不回改。
- 测试:mediapicker 43(Selection 9 / Expansion 7 / 录音态机 9 / Scratch 3 / 面板
  Compose 10 / 相机契约链 Compose 5)+ 会话屏对接冒烟 4;全仓 `gradlew test` 全绿。

### 相机双模落地细节(票面三要点的实现面)
- 应用内模:`androidx.camera:camera-compose` 1.6.2 stable(与 catalog 现钉 CameraX
  同线;另追加同线 `camera-video` 供 Recorder/VideoCapture,票面"camera-compose 同
  版本"裁决的直接推论)。`CameraXViewfinder` 吃 `SurfaceRequest`(Preview
  setSurfaceProvider 直供);拍照模绑 Preview+ImageCapture、录像模 Preview+VideoCapture
  (模式切换重绑,避开三用例并绑的设备兼容面);录像经 Recorder.prepareRecording(context,
  FileOutputOptions)+ withAudioEnabled,Finalize 成功才产附件。
- 扩展模:`TakePicture`/`CaptureVideo` 契约,输出 uri 预登记 scratch(先建空文件,
  legacy ensureFileExists 同语义)再拉起系统相机页;契约自带 grantUriPermission 授写;
  result=true 按预登记 uri 接附件链 contentType(image/jpeg / video/mp4),false 不产
  附件且 pending 清空。`systemVideo` 先要 RECORD_AUDIO(legacy take_video 分支 1:1)。
- 进程被杀恢复:pendingCapture(isPhoto+uri)走 `rememberSaveable(listSaver)`,契约
  回调按恢复值判定而非闭包捕获(合同回调只携带 boolean);返回后 CameraX 绑定经
  LaunchedEffect(权限/模式)重建,DisposableEffect 卸载即 unbind。进程死亡回放路径
  本体在真机清单(见下)。

### 刻意差异(本轮新增,工单申报)
1. **录音器 = MediaRecorder 而非票面 "AudioRecord"**:legacy LevelTrackingMediaRecorder
   即 MediaRecorder(MIC/THREE_GPP/AMR_NB,maxFileSize=上限×0.8,100ms 振幅轮询),
   3gpp 编码与尺寸截断由其承载;AudioRecord 只产 PCM、需自编码,偏离 legacy 阈值语义,
   故按 legacy 收编(MediaRecorder + getMaxAmplitude 轮询),音频类型 audio/3gpp 不变。
2. **多选上限来源**:MmsConfigStore 无附件数上限键 → 用 legacy 同源常量
   `MMS_ATTACHMENT_LIMIT_DEFAULT = 10`(BugleGservicesKeys.java:109,
   DraftMessageData.getAttachmentLimit 唯一来源);视频上限 = 旧
   `MmsUtils.MAX_VIDEO_ATTACHMENT_COUNT = 1`,但**时机前移**——旧为发送前检查
   (CheckDraftForSendTask),本面板在选择时即拦截(阈值同源)。
3. **视频时长/体积预检不做**:legacy fork 图库走系统 Photo Picker,无 pick 时长/体积门;
   体积超限旧也在发送链(getIsMessageOverLimit)——属现代发送链职责,不在此预检。
   视频行仅展示时长角标。
4. **图库为应用内 MediaStore 网格**(票面 MP2,与 legacy fork 的"系统 Photo Picker"
   形态不同)→ 需 READ_MEDIA_IMAGES/VIDEO(33+)/READ_EXTERNAL_STORAGE(≤32)权限,
   缺权态 = legacy missing_permission_view 同位 + 进页签自动请求(legacy chooser
   选中即请求语义)。分页 = Images+Video 双查询归并 + 游标行走增页(票面 "Paging 3"
   薄化为仓内增量分页,UX 同;LIMIT 经行走承载,API 26+ 全线可用)。
5. **面板手势简化**:拖拽仅在顶部把手 + 页签条生效(旧全面板拦截 + chooser
   canSwipeDown/isHandlingTouch 互操作不做);高度纯两档 + 动画(旧无级拖高、
   500ms touch-recapture 窗口不做);fling 方向比 |dy/dx|>1.1 由垂直 draggable 天然
   承载;页签记忆用 rememberSaveable(旧落 prefs 的跨会话记忆不做)。
6. **scratch uri 形状**:content://…mediapicker.scratch/mediascratchspace/<名>.<ext>
   (androidx FileProvider)vs 旧数字 id 形状;getUriForFile 在 Windows 测试环境
   (tmpdir 前斜杠重定向)下 canonical 前缀匹配必败,故 uri 手工构造(与
   SimplePathStrategy 对根下文件的产出逐字一致,openFile/grant 同路径,注释在
   MediaScratchFiles)。发送链按 uri 读取,零感知。
7. **录音增段**:录完先进**试听/重录**预览段再显式附加(legacy 录完立即附加并关
   面板;用户拍板补试听/重录);附加后面板关闭(legacy dispatchItemsSelected(
   dismiss=true) 同效)。相机产出两模都**留在面板**(legacy 系统相机视频会关面板,
   用户拍板"拍完回到面板"覆盖)。系统相机视频 contentType 固定 video/mp4(个别
   OEM 产 3gpp 的情形待真机清单覆盖)。
8. **录音 maxFileSize 不接 MmsConfig**(legacy 传 getConversationSelfSubId 的
   maxMessageSize×0.8;状态机留 maxSizeBytes 注入缝,当前传 null)——超限拦截按
   差异 3 归发送链。
9. **文档 contentType** = provider 报告值(旧 DocumentImagePicker 走 ImageUtils
   魔数嗅探);无类型回退 application/octet-stream(U4-lite 行为延续)。
10. 无起点声效(legacy R.raw.audio_initiate/audio_end 为 :app 资源,feature 模块
    不可反向依赖;toast 错误面用系统 Toast 平替 UiUtils.showToastAtBottom)。

### 真机清单草稿(增补)
票面原有项全保留,追加:
- 图库:MediaStore 双查询混排(图+视频)顺序、增量翻页触底续载、视频角标时长;
- 双模一致性:同一场景应用内拍 vs 系统相机拍,两条附件链产出 contentType/尺寸语义
  一致、发送均成功;
- 横屏面板强制全屏 + 下滑即收;
- 录音过短(<300ms)丢弃 + 提示加粗;maxFileSize 截断路径(当前无上限注入,观察
  长录音);
- 进程被杀:系统相机前台期间 `adb shell am kill` 后返回,面板/待发集/契约回执恢复;
- Windows 文件锁注意:全量 test 前 `gradlew --stop` + 删 app/build/intermediates
  (本轮 R.jar 锁复现一次,同既有坑)。

### 未尽事项
- 会话屏附件 chips 行在面板打开期间被面板替位(legacy 输入切换语义),若要在面板内
  常显已选缩略条属后续打磨;
- S7b 删除 `ui/mediapicker` + `ui/attachmentchooser` 的前置已满足(现代面无对 legacy
  mediapicker 的任何引用);
- CameraX 录像的画质/方向(EXIF/旋转)未做定制(默认后摄、默认画质),真机清单
  回归后按需补 QualitySelector/目标旋转。

### 真机反馈修订(2026-10-26,onConfirm 移除)
用户真机冒烟 R4(⑤草案 §9):**确认条退役,`onConfirm` 出面板面**(`MediaPickerPanel`
签名 8→7、`MediaPickerPanelSlot` 7→6)——选择即时回调 `onSelect` 入 VM 待发集,展示归
会话页 composer 附件块;收面 = 附件键切换请求(ConversationScreen 判向,⑤草案 §9 R2)/
返回/拖拽。半屏高度算式回退(不再含 `confirmBarHeight` 档,令牌本体保留);本票差异 7 的
「录音附加后面板关闭」语义不变,关闭通道从 onConfirm 改走 onDismiss。
