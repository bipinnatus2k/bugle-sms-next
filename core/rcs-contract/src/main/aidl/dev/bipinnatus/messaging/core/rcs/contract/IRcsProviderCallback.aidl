package dev.bipinnatus.messaging.core.rcs.contract;

import dev.bipinnatus.messaging.core.rcs.contract.RcsIncomingMessage;

oneway interface IRcsProviderCallback {
    void onRegistrationStateChanged(int subId, int state, String reason);
    void onProvisioningStateChanged(int subId, int state);
    void onIncomingMessage(in RcsIncomingMessage message);
    void onMessageStatus(String messageId, int status, String reason);
    void onOtpRequired(int subId);
    // ---- v2 append (ticket 06 provisioning) ----
    void onTosRequired(int subId, String tosId);
}
