package com.freesia.system.audit.api;

import com.freesia.common.audit.LoginAudit;

/** Synchronously commit login and logout in a separate transaction before exposing credentials. */
public interface LoginAudits {
    void recordIndependently(LoginAudit fact);
}
