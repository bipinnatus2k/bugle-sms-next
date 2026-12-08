# 10: HTTP 文件传输(出向 + 入向)

**阶段**:P4 · **主模块**:`:core:rcs-contract`(追加)、`:rcs-provider`、`:core:data`

**要建成的行为**:用户在 RCS 会话里发一张图,对端收到并能打开;对端发来一张图,主应用能下载并在
会话里点开(photoviewer)。跨进程不搬运大块字节。

**Blocked by**:09

**Status**: ready-for-agent

## 验收标准

- [ ] 契约**追加**文件消息面(出向文件、入向文件、进度/结果回调),文件一律走
      `ParcelFileDescriptor` 或 URI grant,禁止 `byte[]` 大对象;有门禁/评审项。
- [ ] 出向:附件 → Provider `upload_file`(上游支持 HTTP FT)→ 对端收到;失败可重试。
- [ ] 入向:收到文件消息 → Provider `download_file` 到主应用可读位置 → 落成 `Part` 附件 →
      会话里可点开(复用 photoviewer)。
- [ ] FD/URI 生命周期:传输结束关闭;主应用死亡不留泄漏;Provider 只授予必要 URI。
- [ ] 进度可观察(可选但建议):上传/下载进度事件不阻塞会话 UI。
- [ ] 真机验证:图片收发 + 大文件失败路径(超时/断网)+ 多订阅。
