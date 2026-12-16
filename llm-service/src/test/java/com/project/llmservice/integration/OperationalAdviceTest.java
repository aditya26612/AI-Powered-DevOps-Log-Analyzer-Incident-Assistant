package com.project.llmservice.integration;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OperationalAdviceTest {
    @Test
    void recognizesExplicitSignals() {
        assertEquals(Advice.CONTENTION, OperationalAdvice.match("ERROR", "SQLSTATE: 55P03").action);
        assertEquals(Advice.NETWORK, OperationalAdvice.match("WARN", "resolver: EAI_AGAIN").action);
        assertEquals(Advice.ACCESS, OperationalAdvice.match("ERROR", "GROUP_AUTHORIZATION_FAILED").action);
        assertEquals(Advice.TRACE, OperationalAdvice.match("ERROR", "HTTP/1.1 503").action);
        assertEquals(Advice.BACKLOG, OperationalAdvice.match("WARN", "consumer lag spiked").action);
        assertEquals(Advice.CAPACITY, OperationalAdvice.match("FATAL", "java.lang.OutOfMemoryError").action);
        assertEquals(Advice.STORAGE, OperationalAdvice.match("ERROR", "write: ENOSPC").action);
        assertEquals(Advice.AUTH, OperationalAdvice.match("WARN", "expired_token").action);
        assertEquals(Advice.CAPACITY, OperationalAdvice.match("WARN", "CPU throttling increased").action);
    }

    @Test
    void defersMixedWeakAndQuotedSignals() {
        for (var line : new String[]{"ENOSPC and NXDOMAIN", "not OOMKilled", "HTTP 503 resolved",
                "historical HTTP 502", "HTTP 5020", "consumer lag decreased", "CPU throttling dropped",
                "payload: 'TOKEN_EXPIRED'", "code 17", "healthy HTTP 200", "NXDOMAIN_SUFFIX"}) {
            assertNull(OperationalAdvice.match("ERROR", line), line);
        }
        assertNull(OperationalAdvice.match("INFO", "HTTP 500"));
        assertNull(OperationalAdvice.match("WARN", null));
    }
}
