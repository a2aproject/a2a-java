package org.a2aproject.sdk.client.transport.spi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.PayloadAndHeaders;
import org.a2aproject.sdk.client.transport.spi.interceptors.auth.AuthInterceptor;
import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.spec.AgentCard;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PostRedirectPolicyTest {
    private final Logger logger = Logger.getLogger(PostRedirectPolicy.class.getName());
    private final List<LogRecord> records = new CopyOnWriteArrayList<>();
    private final Handler handler = new Handler() {
        @Override
        public void publish(LogRecord logRecord) {
            records.add(logRecord);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };
    private @Nullable Level previousLevel;

    @BeforeEach
    void captureLogs() {
        previousLevel = logger.getLevel();
        logger.setLevel(Level.ALL);
        handler.setLevel(Level.ALL);
        logger.addHandler(handler);
    }

    @AfterEach
    void releaseLogs() {
        logger.removeHandler(handler);
        logger.setLevel(previousLevel);
    }

    @Test
    void disabledPolicyNeverAllowsAndNeverLogs() {
        PostRedirectPolicy policy = new PostRedirectPolicy(false);

        assertFalse(policy.allows(request(Map.of())));
        assertFalse(policy.allows(request(Map.of("Authorization", "Bearer token"))));
        assertTrue(records.isEmpty());
    }

    @Test
    void requestWithoutHeadersIsAllowed() {
        assertTrue(new PostRedirectPolicy(true).allows(request(Map.of())));
        assertTrue(records.isEmpty());
    }

    @Test
    void managedAuthenticationDisablesRedirectsAndWarnsOnceWhenBound() {
        PostRedirectPolicy base = new PostRedirectPolicy(true, Set.of("Authorization"));
        AuthInterceptor authentication = new AuthInterceptor((destination, scheme, context) -> null) {};
        PostRedirectPolicy bound = base.withInterceptors(List.of(authentication));
        PayloadAndHeaders allowlisted = request(Map.of("Authorization", "Bearer example-token"));

        assertEquals(1, records.size());
        assertEquals(Level.WARNING, records.get(0).getLevel());
        assertEquals("Requested POST redirects disabled by SDK-managed authentication", records.get(0).getMessage());
        assertFalse(bound.allows(allowlisted));
        assertFalse(bound.allows(request(Map.of())));
        assertSame(bound, bound.withInterceptors(List.of(authentication)));
        assertEquals(1, records.size());
    }

    @Test
    void ordinaryInterceptorsRetainTheHeaderPolicy() {
        PostRedirectPolicy base = new PostRedirectPolicy(true, Set.of("X-Custom"));
        PostRedirectPolicy bound = base.withInterceptors(List.of(new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String method, Object payload, Map<String, String> headers,
                    @Nullable AgentCard card, @Nullable ClientCallContext context, @Nullable String tenant) {
                return new PayloadAndHeaders(payload, headers);
            }
        }));

        assertTrue(base.withInterceptors(null).allows(request(Map.of())));
        assertTrue(bound.allows(request(Map.of("X-Custom", "value"))));
        assertFalse(bound.allows(request(Map.of("X-Other", "value"))));
        assertFalse(new PostRedirectPolicy(false).withInterceptors(List.of()).allows(request(Map.of())));
    }

    @Test
    void allowlistedHeadersMatchIgnoringCase() {
        PostRedirectPolicy policy = new PostRedirectPolicy(true);

        assertTrue(policy.allows(request(Map.of("a2a-extensions", "ext", "X-REQUEST-ID", "id"))));
        assertTrue(policy.allows(request(Map.of("TraceParent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01",
                "tracestate", "vendor=value", "Baggage", "key=value"))));
        assertTrue(policy.allows(request(Map.of("Accept", "application/json", "accept-encoding", "gzip",
                "Accept-Language", "fr", "Cache-Control", "no-cache", "Content-Type", "application/json",
                "User-Agent", "agent/1.0", "A2A-Version", "1.0"))));
        assertTrue(records.isEmpty());
    }

    @Test
    void additionalHeadersExtendTheDefaults() {
        PostRedirectPolicy policy = new PostRedirectPolicy(true, Set.of("X-Tenant-Hint"));

        assertTrue(policy.allows(request(Map.of("x-tenant-hint", "a", "A2A-Extensions", "ext"))));
        assertFalse(policy.allows(request(Map.of("X-Tenant-Hint", "a", "Authorization", "Bearer token"))));
        assertFalse(new PostRedirectPolicy(true).allows(request(Map.of("X-Tenant-Hint", "a"))));
    }

    @Test
    void allowingCredentialHeadersLogsOnceWhenRedirectsArePermitted() {
        PostRedirectPolicy policy = new PostRedirectPolicy(true, Set.of("X-Tenant-Hint", "authorization", "Cookie"))
                .withInterceptors(List.of());
        PayloadAndHeaders redirectable = request(Map.of("Authorization", "Bearer example-token"));

        assertTrue(records.isEmpty());
        assertTrue(policy.allows(redirectable));
        assertTrue(policy.allows(redirectable));

        assertEquals(1, records.size());
        assertEquals(Level.WARNING, records.get(0).getLevel());
        assertEquals("Credential headers allowed on POST redirects: authorization, cookie", records.get(0).getMessage());

        records.clear();
        AuthInterceptor authentication = new AuthInterceptor((destination, scheme, context) -> null);
        assertFalse(new PostRedirectPolicy(false, Set.of("Authorization"))
                .withInterceptors(List.of(authentication)).allows(redirectable));
        assertTrue(new PostRedirectPolicy(true, Set.of("X-Tenant-Hint")).allows(request(Map.of())));
        assertTrue(records.isEmpty());
    }

    @Test
    void explainsSuppressedRedirects() {
        PostRedirectPolicy policy = new PostRedirectPolicy(true);
        A2AClientException failure = new A2AClientException("Request failed with HTTP 307", new IllegalStateException());
        PayloadAndHeaders blocked = request(Map.of("Authorization", "Bearer token"));

        A2AClientException explained = policy.explain(failure, 307, blocked);

        assertEquals("Request failed with HTTP 307 (redirect not followed because of request headers Authorization)",
                explained.getMessage());
        assertSame(failure.getCause(), explained.getCause());
        assertSame(failure, policy.explain(failure, 500, blocked));
        assertSame(failure, policy.explain(failure, 307, request(Map.of("X-Request-Id", "id"))));
        assertSame(failure, new PostRedirectPolicy(false).explain(failure, 307, blocked));
    }

    @Test
    void warnsOnceThenLogsAtFine() {
        PostRedirectPolicy policy = new PostRedirectPolicy(true);
        PayloadAndHeaders blocked = request(Map.of("X-Custom", "private-value", "Authorization", "Bearer token"));

        assertFalse(policy.allows(blocked));
        assertFalse(policy.allows(blocked));
        assertFalse(policy.allows(blocked));

        assertEquals(List.of(Level.WARNING, Level.FINE, Level.FINE), records.stream().map(LogRecord::getLevel).toList());
        for (LogRecord logRecord : records) {
            assertEquals("Requested POST redirects disabled by request headers Authorization, X-Custom",
                    logRecord.getMessage());
        }
    }

    @Test
    void invalidHeaderNameCharactersAreReplacedInLog() {
        assertFalse(new PostRedirectPolicy(true).allows(request(Map.of("X-Bad\r\nName: injected", "value"))));

        assertEquals(1, records.size());
        assertEquals("Requested POST redirects disabled by request headers X-Bad??Name??injected",
                records.get(0).getMessage());
    }

    private static PayloadAndHeaders request(Map<String, String> headers) {
        return new PayloadAndHeaders(new Object(), headers);
    }
}
