package org.a2aproject.sdk.client.transport.spi.interceptors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.a2aproject.sdk.client.transport.spi.interceptors.auth.AuthInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.auth.CredentialService;
import org.a2aproject.sdk.client.transport.spi.interceptors.auth.InMemoryContextCredentialService;
import org.a2aproject.sdk.grpc.GetTaskRequest;
import org.a2aproject.sdk.grpc.utils.RequestTenant;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.HTTPAuthSecurityScheme;
import org.a2aproject.sdk.spec.SecurityRequirement;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class ClientRequestContextTest {
    @Test
    void routingInterceptorCannotRunAsOrdinaryInterceptor() {
        ClientRoutingInterceptor router = new ClientRoutingInterceptor() {
            @Override
            public @Nullable String routeTenant(@Nullable String destination, String method, @Nullable String tenant,
                    @Nullable AgentCard agent, @Nullable ClientCallContext context) {
                return tenant;
            }
        };
        UnsupportedOperationException error = assertThrows(UnsupportedOperationException.class,
                () -> router.intercept("GetTask", GetTaskRequest.newBuilder(), Map.of(), null, null, "tenant-a"));
        assertEquals("ClientRoutingInterceptor must be invoked through the tenant routing phase", error.getMessage());
    }

    @Test
    void selectsRequestTenantOrFallsBackToInterfaceTenant() {
        assertSelectedTenant(null, "/default/", "default");
        assertSelectedTenant("", "/default/", "default");
        assertSelectedTenant("  ", "/default/", "default");
        assertSelectedTenant("/override/", "default", "override");
        assertSelectedTenant("/", "default", null);
        assertSelectedTenant(null, null, null);
    }

    private static void assertSelectedTenant(@Nullable String requestTenant, @Nullable String defaultTenant,
            @Nullable String expected) {
        ClientRequestInterceptors.RoutedRequest routed = ClientRequestInterceptors.apply(new ClientRequestInterceptors.Request(
                null, null, "GetTask", requestTenant, defaultTenant, GetTaskRequest.newBuilder(),
                RequestTenant::setOnBuilder, RequestTenant::canonicalizeUnchanged, null, null, null));
        assertEquals(expected, routed.tenant());
        assertEquals(expected == null ? "" : expected,
                ((GetTaskRequest.Builder) routed.payloadAndHeaders().getPayload()).getTenant());
    }

    @Test
    void supportsNonProtobufPayloads() {
        ClientCallInterceptor interceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String method, Object payload, Map<String, String> headers,
                    @Nullable AgentCard agent, @Nullable ClientCallContext context, @Nullable String tenant) {
                assertEquals("tenant-a:original", payload);
                return new PayloadAndHeaders(payload + ":intercepted", headers);
            }
        };
        ClientRequestInterceptors.RoutedRequest request = ClientRequestInterceptors.apply(new ClientRequestInterceptors.Request(
                List.of(interceptor), null, "example", "tenant-a", null, "original",
                (payload, tenant) -> tenant + ":" + payload,
                (payload, tenant) -> {
                    assertEquals("tenant-a:original:intercepted", payload);
                    return payload;
                }, null, null, null));
        assertEquals("tenant-a:original:intercepted", request.payloadAndHeaders().getPayload());
    }

    @Test
    void interceptorReceivesOriginalCustomContext() {
        ClientCallContext original = new CustomContext();
        ClientCallInterceptor interceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String method, Object payload, Map<String, String> headers,
                    @Nullable AgentCard agent, @Nullable ClientCallContext context, @Nullable String tenant) {
                assertSame(original, context);
                assertEquals("custom", ((CustomContext) context).customValue());
                assertEquals(Map.of("source", "override"), context.getState());
                return new PayloadAndHeaders(payload, headers);
            }
        };
        ClientRequestInterceptors.apply(new ClientRequestInterceptors.Request(List.of(interceptor), "http://agent", "GetTask", "tenant-a", null,
                GetTaskRequest.newBuilder(), RequestTenant::setOnBuilder, RequestTenant::canonicalizeUnchanged, null, null, original));
    }

    @Test
    void tenantAwareInterceptorReceivesTenantAndOriginalNullContext() {
        AtomicReference<String> receivedTenant = new AtomicReference<>();
        ClientCallInterceptor interceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String method, Object payload, Map<String, String> headers,
                    @Nullable AgentCard agent, @Nullable ClientCallContext context, @Nullable String tenant) {
                assertNull(context);
                receivedTenant.set(tenant);
                return new PayloadAndHeaders(payload, headers);
            }
        };
        ClientRequestInterceptors.apply(new ClientRequestInterceptors.Request(List.of(interceptor), null, "GetTask", "/tenant-a/", null,
                GetTaskRequest.newBuilder(), RequestTenant::setOnBuilder, RequestTenant::canonicalizeUnchanged, null, null, null));
        assertEquals("tenant-a", receivedTenant.get());
    }

    @Test
    void credentialLookupReceivesTenantAndOriginalCustomContext() {
        ClientCallContext context = new CustomContext();
        CredentialService credentials = new CredentialService() {
            @Override
            public @Nullable String getCredential(String destination, String scheme, @Nullable ClientCallContext callContext) {
                throw new AssertionError("Tenant-aware lookup expected");
            }

            @Override
            public @Nullable String getCredential(String destination, @Nullable String tenant, String scheme,
                    @Nullable ClientCallContext callContext) {
                assertSame(context, callContext);
                assertEquals("custom", ((CustomContext) callContext).customValue());
                assertEquals("tenant-a", tenant);
                return "token";
            }
        };
        AgentCard card = AgentCard.builder().name("agent").description("agent").version("1")
                .supportedInterfaces(List.of(new AgentInterface("JSONRPC", "http://agent")))
                .capabilities(AgentCapabilities.builder().build()).defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text")).skills(List.of())
                .securitySchemes(Map.of("auth", new HTTPAuthSecurityScheme(null, "bearer", null)))
                .securityRequirements(List.of(new SecurityRequirement(Map.of("auth", List.of())))).build();
        AtomicBoolean overridden = new AtomicBoolean();
        AuthInterceptor interceptor = new AuthInterceptor(credentials) {
            @Override
            public PayloadAndHeaders intercept(@Nullable String destination, String method, Object payload, Map<String, String> headers,
                    @Nullable AgentCard agent, @Nullable ClientCallContext callContext, @Nullable String tenant) {
                overridden.set(true);
                return super.intercept(destination, method, payload, headers, agent, callContext, tenant);
            }
        };
        ClientRequestInterceptors.RoutedRequest request = ClientRequestInterceptors.apply(new ClientRequestInterceptors.Request(
                List.of(interceptor), "http://agent", "GetTask", "tenant-a", null,
                GetTaskRequest.newBuilder(), RequestTenant::setOnBuilder, RequestTenant::canonicalizeUnchanged, null, card, context));
        assertTrue(overridden.get());
        assertEquals("Bearer token", request.payloadAndHeaders().getHeaders().get("Authorization"));
    }

    @Test
    void passesDistinctTenantsForConcurrentCallsSharingContext() throws Exception {
        ClientCallContext context = new CustomContext();
        CountDownLatch entered = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        ClientCallInterceptor interceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String method, Object payload, Map<String, String> headers,
                    @Nullable AgentCard agent, @Nullable ClientCallContext callContext, @Nullable String tenant) {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("Concurrent calls did not reach the interceptor");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
                assertSame(context, callContext);
                assertEquals(method, tenant);
                return new PayloadAndHeaders(payload, headers);
            }
        };
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = executor.submit(() -> ClientRequestInterceptors.apply(new ClientRequestInterceptors.Request(List.of(interceptor), null,
                    "tenant-a", "tenant-a", null, GetTaskRequest.newBuilder(), RequestTenant::setOnBuilder, RequestTenant::canonicalizeUnchanged, null, null, context)));
            Future<?> second = executor.submit(() -> ClientRequestInterceptors.apply(new ClientRequestInterceptors.Request(List.of(interceptor), null,
                    "tenant-b", "tenant-b", null, GetTaskRequest.newBuilder(), RequestTenant::setOnBuilder, RequestTenant::canonicalizeUnchanged, null, null, context)));
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void inMemoryCredentialsHandleNullAndExistingContexts() {
        InMemoryContextCredentialService credentials = new InMemoryContextCredentialService();
        credentials.setTenantCredential("http://agent", "tenant-a", "session", "scheme", "secret");
        assertNull(credentials.getCredential("http://agent", "tenant-a", "scheme", null));
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", "session"), Map.of());
        assertEquals("secret", credentials.getCredential("http://agent", "tenant-a", "scheme", context));
    }

    private static final class CustomContext extends ClientCallContext {
        private CustomContext() {
            super(Map.of(), Map.of());
        }

        @Override
        public Map<String, Object> getState() {
            return Map.of("source", "override");
        }

        private String customValue() {
            return "custom";
        }
    }
}
