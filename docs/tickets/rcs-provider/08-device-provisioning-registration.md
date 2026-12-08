# 08: 真机自动配置 + 注册(AKA / 多订阅)

**阶段**:P3 · **主模块**:`:rcs-provider`

**要建成的行为**:在特权预装的 Provider 上,真机走完自动配置(HTTP)与 SIP 注册,主应用设置页
显示"已注册";两个订阅各自独立,一个失败不影响另一个。

**Blocked by**:06, 07

**Status**: ready-for-agent

## 验收标准

- [ ] Provider 以**特权预装**形态取得 AKA 能力(上游用 `getIccAuthentication`,需
      `MODIFY_PHONE_STATE`;见索引页实测事实);安装说明与 ROM 集成所需配置落文档。
- [ ] 真机跑通:启动配置 → (如需)OTP → CONFIGURED → `rcs_client_setup` → `connect` →
      REGISTERED;主应用状态流同步反映。
- [ ] 多订阅:每 sub 独立 client 实例(独立 `subscription_id`、msisdn/imsi、文件根目录),状态互不
      串扰;一卡注册失败另一卡照常。
- [ ] `ProvisioningStore` 持久化自动配置结果/运营商参数/必要 token,重启不重复配置;失效可重跑。
- [ ] 失败面可诊断:HTTP 状态码、OTP 错误、网络错误、TLS 失败分类进 Provider 诊断页。
- [ ] 主应用侧门禁:主应用代码**不出现** `getIccAuthentication`、不读取 IMSI/IMEI/OTP 值、
      不持有 provisioning 凭据(有 grep 门禁)。
- [ ] 真机矩阵记账:运营商 / 机型 / API / 结果。
