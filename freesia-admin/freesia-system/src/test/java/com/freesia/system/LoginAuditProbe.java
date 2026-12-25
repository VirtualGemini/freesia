package com.freesia.system;

import com.freesia.common.audit.LoginAudit;
import com.freesia.system.audit.api.LoginAudits;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Pause or reject login at the synchronous audit boundary, before session activation. */
public interface LoginAuditProbe {
    void beforeLogin(LoginAudit fact) throws InterruptedException;

    @TestConfiguration(proxyBeanMethods = false)
    class Configuration {
        @Bean @Primary
        LoginAudits guardedLogins(@Qualifier("recordLoginAudit") LoginAudits delegate, LoginAuditProbe probe) {
            return fact -> {
                try { probe.beforeLogin(fact); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
                delegate.recordIndependently(fact);
            };
        }
    }
}
