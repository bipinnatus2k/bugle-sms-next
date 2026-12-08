package dev.bipinnatus.messaging.core.rcs.contract;

import dev.bipinnatus.messaging.core.rcs.contract.IRcsProviderCallback;
import dev.bipinnatus.messaging.core.rcs.contract.RcsOutgoingMessage;
import dev.bipinnatus.messaging.core.rcs.contract.RcsProviderCaps;
import dev.bipinnatus.messaging.core.rcs.contract.RcsSendResult;
import dev.bipinnatus.messaging.core.rcs.contract.RcsSubInfo;

interface IRcsProvider {
    int getContractVersion();
    String getContractLayout();
    RcsProviderCaps getProviderCaps();
    String attach(IRcsProviderCallback callback, int desiredContractVersion);
    void detach(String token);
    void startForSub(String token, in RcsSubInfo info);
    void stopForSub(String token, int subId);
    int canServeSub(String token, in RcsSubInfo info);
    RcsSendResult sendText(String token, in RcsOutgoingMessage message);
    void ackInboundMessages(String token, in String[] messageIds);
    // ---- v2 appends (ticket 06 provisioning) ----
    RcsSendResult submitOtp(String token, int subId, String otp);
    RcsSendResult submitTosConsent(String token, int subId, String tosId, boolean accepted);
}
