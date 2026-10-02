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
