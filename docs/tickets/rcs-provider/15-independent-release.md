# 15: Provider 独立发布 + 契约兼容矩阵

**阶段**:P5 · **主模块**:构建 / CI / 文档

**要建成的行为**:RCS Provider 能作为独立 APK 单独升级、单独下载,主应用不必同版本发;旧 Provider
配新主应用、新 Provider 配旧主应用两个方向都有明确结论(可用 / 降级 / 拒绑)。

**Blocked by**:09

**Status**: ready-for-agent

## 验收标准

- [ ] Provider 有独立 `versionCode` / `versionName`,与主应用解耦;两 APK 第一版同签名(用户裁定
      见索引页),签名配置可替换。
- [ ] CI 产出两个 APK(可下载工件);release 变体走 R8,keep 规则生效,布局冻结值在混淆后仍一致。
- [ ] 兼容矩阵实测:N-1 契约的四格——旧 Provider + 新主应用、新 Provider + 旧主应用、同版本、
      破坏性差异(应拒绑);每格给出行为与降级说明。
- [ ] 文档:安装/预装说明、特权权限清单、无 Provider 机器的行为、Provider 卸载后历史保留的承诺。
- [ ] 主应用侧发布门禁:无 RCS 特权权限、无 RCS 原生库、无 provisioning 凭据(三条 grep 门禁
      固化到 CI)。
