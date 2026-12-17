package org.a2aproject.sdk.client.transport.grpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.grpc.Channel;
import io.grpc.ChannelCredentials;
import io.grpc.ServerCredentials;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.grpc.Attributes;
import io.grpc.CallCredentials;
import io.grpc.ClientInterceptors;
import io.grpc.Grpc;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.SecurityLevel;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.ServerServiceDefinition;
import io.grpc.Status;
import io.grpc.TlsChannelCredentials;
import io.grpc.TlsServerCredentials;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.netty.shaded.io.netty.handler.ssl.util.SelfSignedCertificate;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;
import org.a2aproject.sdk.client.transport.grpc.binding.GrpcTargetBinding;
import org.a2aproject.sdk.client.transport.grpc.internal.A2ACallCredentials;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientRoutingInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.PayloadAndHeaders;
import org.a2aproject.sdk.client.transport.spi.interceptors.auth.AuthInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.auth.CredentialService;
import org.a2aproject.sdk.client.transport.spi.interceptors.auth.InMemoryContextCredentialService;
import org.a2aproject.sdk.grpc.A2AServiceGrpc;
import org.a2aproject.sdk.grpc.GetTaskPushNotificationConfigRequest;
import org.a2aproject.sdk.grpc.StreamResponse;
import org.a2aproject.sdk.grpc.SubscribeToTaskRequest;
import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.spec.APIKeySecurityScheme;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.GetTaskPushNotificationConfigParams;
import org.a2aproject.sdk.spec.HTTPAuthSecurityScheme;
import org.a2aproject.sdk.spec.MutualTLSSecurityScheme;
import org.a2aproject.sdk.spec.SecurityRequirement;
import org.a2aproject.sdk.spec.SecurityScheme;
import org.a2aproject.sdk.spec.TaskIdParams;
import org.a2aproject.sdk.spec.TaskPushNotificationConfig;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Timeout(5)
class GrpcTransportTest {

    private static final String TASK_ID = "task-1";
    private static final String CALLBACK_URL = "https://example.com/callback";
    private static final AgentCard CARD = AgentCard.builder()
            .name("Test Agent")
            .description("Agent for gRPC transport tests")
            .version("1.0.0")
            .supportedInterfaces(List.of(new AgentInterface("GRPC", "http://localhost")))
            .capabilities(AgentCapabilities.builder().pushNotifications(true).build())
            .defaultInputModes(List.of("text"))
            .defaultOutputModes(List.of("text"))
            .skills(List.of())
            .build();

    private final AtomicReference<GetTaskPushNotificationConfigRequest> receivedRequest = new AtomicReference<>();
    private final AtomicReference<org.a2aproject.sdk.grpc.TaskPushNotificationConfig> receivedCreateRequest =
            new AtomicReference<>();
    private final AtomicReference<SubscribeToTaskRequest> receivedSubscription = new AtomicReference<>();
    private final AtomicReference<String> receivedHeader = new AtomicReference<>();
    private final AtomicReference<List<String>> receivedAuthorization = new AtomicReference<>();
    private Server server;
    private ManagedChannel channel;

    @Test
    void interceptorReplacementReachesGrpcServer() throws Exception {
        var interceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String method, Object payload,
                    Map<String, String> headers, AgentCard card,
                    ClientCallContext context, @Nullable String tenant) {
                var request = (GetTaskPushNotificationConfigRequest.Builder) payload;
                return new PayloadAndHeaders(
                        request.setTaskId("changed").build(), headers);
            }
        };
        var transport = new GrpcTransport(channel, CARD, null, List.of(interceptor));
        transport.getTaskPushNotificationConfiguration(new GetTaskPushNotificationConfigParams(TASK_ID, "config"), null);
        assertEquals("changed", receivedRequest.get().getTaskId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void interceptorBuilderIsSupportedAndNullPayloadIsRejected(boolean useNull) throws Exception {
        var interceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String method, Object payload,
                    Map<String, String> headers, AgentCard card,
                    ClientCallContext context, @Nullable String tenant) {
                var request = (GetTaskPushNotificationConfigRequest.Builder) payload;
                return new PayloadAndHeaders(
                        useNull ? null : request.setTaskId("builder"), headers);
            }
        };
        var transport = new GrpcTransport(channel, CARD, null, List.of(interceptor));
        if (useNull) {
            assertThrows(IllegalArgumentException.class, () ->
                    transport.getTaskPushNotificationConfiguration(new GetTaskPushNotificationConfigParams(TASK_ID, "config"), null));
        } else {
            transport.getTaskPushNotificationConfiguration(new GetTaskPushNotificationConfigParams(TASK_ID, "config"), null);
            assertEquals("builder", receivedRequest.get().getTaskId());
        }
    }

    @Test
    void interceptorRejectsPayloadOfWrongType() {
        var interceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String method, Object payload,
                    Map<String, String> headers, AgentCard card,
                    ClientCallContext context, @Nullable String tenant) {
                return new PayloadAndHeaders("wrong", headers);
            }
        };
        var transport = new GrpcTransport(channel, CARD, null, List.of(interceptor));
        assertThrows(IllegalArgumentException.class, () ->
                transport.getTaskPushNotificationConfiguration(new GetTaskPushNotificationConfigParams(TASK_ID, "config"), null));
        assertNull(receivedRequest.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void streamUsesInterceptorPayloadAndHeaders(boolean useNull) throws Exception {
        var interceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String method, Object payload,
                    Map<String, String> headers, AgentCard card,
                    ClientCallContext context, @Nullable String tenant) {
                var request = (SubscribeToTaskRequest.Builder) payload;
                assertEquals("new-tenant", tenant);
                var updated = new HashMap<>(headers);
                updated.put("x-test", "header-value");
                return new PayloadAndHeaders(
                        useNull ? null : request.setId("changed").build(), updated);
            }
        };
        var router = new ClientRoutingInterceptor() {
            @Override
            public String routeTenant(@Nullable String destination, String method, @Nullable String tenant,
                    @Nullable AgentCard card, @Nullable ClientCallContext context) {
                assertEquals(channel.authority(), destination);
                return "new-tenant";
            }
        };
        var transport = new GrpcTransport(channel, CARD, "default-tenant", List.of(interceptor, router));
        if (useNull) {
            assertThrows(IllegalArgumentException.class, () ->
                    transport.subscribeToTask(new TaskIdParams(TASK_ID), event -> {}, error -> {}, null));
        } else {
            transport.subscribeToTask(new TaskIdParams(TASK_ID), event -> {}, error -> {}, null);
            assertEquals("changed", receivedSubscription.get().getId());
            assertEquals("new-tenant", receivedSubscription.get().getTenant());
            assertEquals("header-value", receivedHeader.get());
        }
    }

    @Test
    void providerPassesChannelAuthorityToRouter() throws Exception {
        var destination = new AtomicReference<String>();
        var router = new ClientRoutingInterceptor() {
            @Override
            public @Nullable String routeTenant(@Nullable String url, String method, @Nullable String tenant,
                    @Nullable AgentCard card, @Nullable ClientCallContext context) {
                destination.set(url);
                return tenant;
            }
        };
        var config = new GrpcTransportConfigBuilder().channelFactory(url -> channel).addInterceptor(router).build();
        var endpoint = new AgentInterface("GRPC", "https://agent.example:443", "default-tenant");
        var transport = new GrpcTransportProvider().create(config, CARD, endpoint);
        transport.getTaskPushNotificationConfiguration(new GetTaskPushNotificationConfigParams(TASK_ID, "config"), null);
        assertEquals(channel.authority(), destination.get());
    }

    @Test
    void ordinaryInterceptorCannotReplaceRoutedTenant() {
        var interceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String method, Object payload, Map<String, String> headers,
                    @Nullable AgentCard card, @Nullable ClientCallContext context, @Nullable String tenant) {
                var request = (GetTaskPushNotificationConfigRequest.Builder) payload;
                return new PayloadAndHeaders(request.setTenant("different-tenant"), headers);
            }
        };
        var transport = new GrpcTransport(channel, CARD, "default-tenant", List.of(interceptor));

        assertThrows(IllegalArgumentException.class, () -> transport.getTaskPushNotificationConfiguration(
                new GetTaskPushNotificationConfigParams(TASK_ID, "config"), null));
        assertNull(receivedRequest.get());
    }

    @Test
    void rejectsUnboundOrConflictingAuthenticationConfiguration() {
        CredentialService service = (destination, scheme, context) -> "token";
        assertThrows(IllegalStateException.class, () -> new GrpcTransportConfigBuilder()
                .channelFactory(target -> channel).credentialService(service).build());
        assertThrows(IllegalStateException.class, () -> new GrpcTransportConfigBuilder()
                .channelFactory(target -> channel)
                .channelBindingFactory(target -> new GrpcTargetBinding(channel, "agent", channel.authority())).build());
        assertThrows(IllegalStateException.class, () -> new GrpcTransportConfigBuilder()
                .channelBindingFactory(target -> new GrpcTargetBinding(channel, "agent", channel.authority()))
                .credentialService(service).addInterceptor(new AuthInterceptor(service)).build());
    }

    @Test
    void rejectsUnboundAndDuplicateInterceptors() {
        AuthInterceptor auth = new AuthInterceptor((destination, scheme, context) -> "token");
        assertThrows(IllegalArgumentException.class,
                () -> new GrpcTransport(channel, CARD, null, List.of(auth)));
        GrpcTargetBinding binding = new GrpcTargetBinding(channel, "agent", channel.authority());
        assertThrows(IllegalArgumentException.class,
                () -> GrpcTransport.withBinding(binding, CARD, null, List.of(auth, auth)));
    }

    @Test
    void customInterceptorReceivesTrustedRecipient() throws Exception {
        AtomicReference<String> observed = new AtomicReference<String>();
        ClientCallInterceptor interceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String method, Object payload, Map<String, String> headers,
                    AgentCard card, ClientCallContext context, String tenant) {
                throw new AssertionError("destination-aware overload must be used");
            }

            @Override
            public PayloadAndHeaders intercept(String destination, String method, Object payload,
                    Map<String, String> headers, AgentCard card, ClientCallContext context, String tenant) {
                observed.set(destination);
                return new PayloadAndHeaders(payload, headers);
            }
        };
        GrpcTargetBinding binding = new GrpcTargetBinding(channel, "trusted-agent", channel.authority());
        GrpcTransport transport = GrpcTransport.withBinding(binding, CARD, null, List.of(interceptor));
        transport.getTaskPushNotificationConfiguration(new GetTaskPushNotificationConfigParams(TASK_ID), null);
        assertEquals("trusted-agent", observed.get());
    }

    @Test
    void channelFactoryIsOptionalForBindingOnlyConfiguration() {
        GrpcTransportConfig bound = new GrpcTransportConfigBuilder()
                .channelBindingFactory(target -> new GrpcTargetBinding(channel, "agent", channel.authority()))
                .build();
        assertTrue(bound.getChannelFactory().isEmpty());
        GrpcTransportConfig plain = new GrpcTransportConfigBuilder().channelFactory(target -> channel).build();
        assertEquals(channel, plain.getChannelFactory().orElseThrow().apply("target"));
    }

    @Test
    void rejectsUnknownChannelBinding() {
        GrpcTransportConfig config = new GrpcTransportConfigBuilder().channelBindingFactory(target -> null).build();
        assertThrows(A2AClientException.class, () -> new GrpcTransportProvider()
                .create(config, CARD, new AgentInterface("GRPC", "http://unknown")));
    }

    private AgentCard authenticatedCard() {
        return AgentCard.builder()
                .name("Test Agent").description("Agent for gRPC transport tests").version("1.0.0")
                .supportedInterfaces(List.of(new AgentInterface("GRPC", "http://localhost")))
                .capabilities(AgentCapabilities.builder().pushNotifications(true).build())
                .defaultInputModes(List.of("text")).defaultOutputModes(List.of("text")).skills(List.of())
                .securityRequirements(List.of(SecurityRequirement.builder().scheme("bearer", List.of()).build()))
                .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme(null, "bearer", "Bearer")))
                .build();
    }

    @Test
    void credentialsAreIsolatedByEffectiveTenant() throws Exception {
        InMemoryContextCredentialService store = new InMemoryContextCredentialService();
        store.setTenantCredential("agent", "tenant-a", "session", "bearer", "token-a");
        store.setTenantCredential("agent", "tenant-b", "session", "bearer", "token-b");
        store.setCredential("agent", "session", "bearer", "unscoped-token");
        GrpcTransport transport = GrpcTransport.withInsecureBinding(new GrpcTargetBinding(channel, "agent", channel.authority()),
                authenticatedCard(), "tenant-a", List.of(new AuthInterceptor(store)));
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", "session"), Map.of());
        transport.getTaskPushNotificationConfiguration(new GetTaskPushNotificationConfigParams(TASK_ID), context);
        assertEquals(List.of("Bearer token-a"), receivedAuthorization.get());
        transport.getTaskPushNotificationConfiguration(new GetTaskPushNotificationConfigParams(TASK_ID, null, "tenant-b"), context);
        assertEquals(List.of("Bearer token-b"), receivedAuthorization.get());
        ClientCallContext stale = new ClientCallContext(context.getState(), Map.of("Authorization", "Bearer stale"));
        assertNotNull(transport.getTaskPushNotificationConfiguration(
                new GetTaskPushNotificationConfigParams(TASK_ID, null, "tenant-c"), stale));
        assertEquals(List.of(), receivedAuthorization.get());
    }

    @Test
    void preservesExternallySuppliedApiKeyAlongsideSdkCredentials() throws Exception {
        AgentCard card = AgentCard.builder(authenticatedCard())
                .securityRequirements(List.of(SecurityRequirement.builder()
                        .scheme("bearer", List.of()).scheme("externalKey", List.of()).build()))
                .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme(null, "bearer", null),
                        "externalKey", new APIKeySecurityScheme(APIKeySecurityScheme.Location.HEADER, "X-Test", null)))
                .build();
        InMemoryContextCredentialService store = new InMemoryContextCredentialService();
        store.setTenantCredential("agent", "tenant-a", "session", "bearer", "token-a");
        AuthInterceptor auth = new AuthInterceptor(AuthInterceptor.builder(store).additionalApiKeyHeaders(Set.of("X-Test"))) {
            @Override
            public PayloadAndHeaders intercept(@Nullable String destination, @Nullable String tenant, String method,
                    Object payload, Map<String, String> headers, @Nullable AgentCard card,
                    @Nullable ClientCallContext context) {
                throw new AssertionError("gRPC must resolve credentials through CallCredentials");
            }

            @Override
            protected boolean isSatisfiedExternally(String name, SecurityScheme scheme,
                    @Nullable ClientCallContext context, @Nullable String tenant) {
                return "externalKey".equals(name) && "tenant-a".equals(tenant) && context != null
                        && "session".equals(context.getState().get("sessionId"));
            }
        };
        GrpcTransport transport = GrpcTransport.withInsecureBinding(new GrpcTargetBinding(channel, "agent", channel.authority()),
                card, "tenant-a", List.of(auth));
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", "session"),
                Map.of("X-Test", "application-key", "Authorization", "Bearer stale"));

        transport.getTaskPushNotificationConfiguration(new GetTaskPushNotificationConfigParams(TASK_ID), context);

        assertEquals("application-key", receivedHeader.get());
        assertEquals(List.of("Bearer token-a"), receivedAuthorization.get());
    }

    @Test
    void streamingCredentialsUseTheRoutedTenant() throws Exception {
        InMemoryContextCredentialService store = new InMemoryContextCredentialService();
        store.setTenantCredential("agent", "tenant-a", "session", "bearer", "token-a");
        store.setTenantCredential("agent", "tenant-b", "session", "bearer", "token-b");
        store.setCredential("agent", "session", "bearer", "unscoped-token");
        ClientRoutingInterceptor router = new ClientRoutingInterceptor() {
            @Override
            public @Nullable String routeTenant(String destination, String method, String tenant, AgentCard card,
                    ClientCallContext context) {
                assertEquals("agent", destination);
                return "tenant-a".equals(tenant) ? "tenant-b" : null;
            }
        };
        GrpcTransport transport = GrpcTransport.withInsecureBinding(new GrpcTargetBinding(channel, "agent", channel.authority()),
                authenticatedCard(), "tenant-a", List.of(new AuthInterceptor(store), router));
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", "session"), Map.of());

        CountDownLatch completed = new CountDownLatch(1);
        transport.subscribeToTask(new TaskIdParams(TASK_ID), event -> {}, error -> completed.countDown(), context);
        assertTrue(completed.await(2, TimeUnit.SECONDS));
        assertEquals("tenant-b", receivedSubscription.get().getTenant());
        assertEquals(List.of("Bearer token-b"), receivedAuthorization.get());

        transport.getTaskPushNotificationConfiguration(new GetTaskPushNotificationConfigParams(TASK_ID, null, "tenant-b"),
                context);
        assertEquals("", receivedRequest.get().getTenant());
        assertEquals(List.of("Bearer unscoped-token"), receivedAuthorization.get());
    }

    @Test
    void rejectsMismatchedAuthorityBeforeLookingUpCredentials() {
        AtomicInteger lookups = new AtomicInteger();
        GrpcTargetBinding binding = new GrpcTargetBinding(channel, "agent-a", "wrong-authority");
        GrpcTransport transport = GrpcTransport.withInsecureBinding(binding, authenticatedCard(), null,
                List.of(credentialsForAgentA(lookups)));

        assertThrows(A2AClientException.class, () -> transport.getTaskPushNotificationConfiguration(
                new GetTaskPushNotificationConfigParams(TASK_ID), null));
        assertEquals(0, lookups.get());
    }

    @Test
    void rejectsPlaintextBeforeLookingUpCredentials() throws Exception {
        AtomicInteger lookups = new AtomicInteger();
        Server plaintextServer = ServerBuilder.forPort(0).addService(testService()).build().start();
        ManagedChannel plaintextChannel = ManagedChannelBuilder.forAddress("localhost", plaintextServer.getPort())
                .usePlaintext().build();
        try {
            GrpcTargetBinding binding = new GrpcTargetBinding(plaintextChannel, "agent-a", plaintextChannel.authority());
            GrpcTransport transport = GrpcTransport.withBinding(binding, authenticatedCard(), null,
                    List.of(credentialsForAgentA(lookups)));
            assertThrows(A2AClientException.class, () -> transport.getTaskPushNotificationConfiguration(
                    new GetTaskPushNotificationConfigParams(TASK_ID), null));
            assertEquals(0, lookups.get());
        } finally {
            plaintextChannel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
            plaintextServer.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sendsOneManagedAuthorizationHeader(boolean suppliedStaleHeader) throws A2AClientException {
        AtomicInteger lookups = new AtomicInteger();
        GrpcTargetBinding binding = new GrpcTargetBinding(channel, "agent-a", channel.authority());
        GrpcTransport transport = GrpcTransport.withInsecureBinding(binding, authenticatedCard(), null,
                List.of(credentialsForAgentA(lookups)));
        ClientCallContext context = suppliedStaleHeader
                ? new ClientCallContext(Map.of(), Map.of("Authorization", "Bearer stale")) : null;

        assertNotNull(transport.getTaskPushNotificationConfiguration(new GetTaskPushNotificationConfigParams(TASK_ID), context));
        assertEquals(1, lookups.get());
        assertEquals(List.of("Bearer token-a"), receivedAuthorization.get());
    }

    @Test
    void sendsManagedCredentialsForStreamingCalls() throws Exception {
        AtomicInteger lookups = new AtomicInteger();
        GrpcTargetBinding binding = new GrpcTargetBinding(channel, "agent-a", channel.authority());
        GrpcTransport transport = GrpcTransport.withInsecureBinding(binding, authenticatedCard(), null,
                List.of(credentialsForAgentA(lookups)));

        CountDownLatch completed = new CountDownLatch(1);
        transport.subscribeToTask(new TaskIdParams(TASK_ID), event -> {}, error -> completed.countDown(), null);
        assertTrue(completed.await(2, TimeUnit.SECONDS));
        assertEquals(1, lookups.get());
        assertEquals(List.of("Bearer token-a"), receivedAuthorization.get());
    }

    @Test
    void doesNotReuseCredentialsAcrossRecipientsInTheSameSession() throws Exception {
        AtomicInteger lookups = new AtomicInteger();
        AuthInterceptor auth = credentialsForAgentA(lookups);
        GrpcTransport allowed = GrpcTransport.withInsecureBinding(new GrpcTargetBinding(channel, "agent-a", channel.authority()),
                authenticatedCard(), null, List.of(auth));
        GetTaskPushNotificationConfigParams params = new GetTaskPushNotificationConfigParams(TASK_ID);
        String serverName = InProcessServerBuilder.generateName();
        AtomicInteger agentBCalls = new AtomicInteger();
        AtomicReference<String> agentBAuthorization = new AtomicReference<>();
        Server agentBServer = InProcessServerBuilder.forName(serverName).directExecutor()
                .addService(ServerInterceptors.intercept(new A2AServiceGrpc.A2AServiceImplBase() {}, new ServerInterceptor() {
                    @Override
                    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call,
                            Metadata headers, ServerCallHandler<ReqT, RespT> next) {
                        agentBCalls.incrementAndGet();
                        agentBAuthorization.set(headers.get(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER)));
                        return next.startCall(call, headers);
                    }
                })).build().start();
        ManagedChannel agentBChannel = InProcessChannelBuilder.forName(serverName).directExecutor().build();
        try {
            ClientCallContext session = new ClientCallContext(Map.of("sessionId", "shared"), Map.of());
            assertNotNull(allowed.getTaskPushNotificationConfiguration(params, session));

            GrpcTransport agentB = GrpcTransport.withInsecureBinding(new GrpcTargetBinding(agentBChannel, "agent-b", agentBChannel.authority()),
                    authenticatedCard(), null, List.of(auth));
            assertThrows(A2AClientException.class, () -> agentB.getTaskPushNotificationConfiguration(params, session));

            assertEquals(2, lookups.get());
            assertEquals(List.of("Bearer token-a"), receivedAuthorization.get());
            assertEquals(1, agentBCalls.get());
            assertNull(agentBAuthorization.get());
        } finally {
            agentBChannel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
            agentBServer.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    private static AuthInterceptor credentialsForAgentA(AtomicInteger lookups) {
        return new AuthInterceptor((destination, scheme, context) -> {
            lookups.incrementAndGet();
            return "agent-a".equals(destination) ? "token-a" : null;
        });
    }

    @Test
    void sendsBoundCredentialsOverTls() throws Exception {
        SelfSignedCertificate certificate = new SelfSignedCertificate("localhost");
        try {
            ServerCredentials serverCredentials = TlsServerCredentials.newBuilder()
                    .keyManager(certificate.certificate(), certificate.privateKey()).build();
            ChannelCredentials channelCredentials = TlsChannelCredentials.newBuilder().trustManager(certificate.certificate()).build();
            Server tlsServer = Grpc.newServerBuilderForPort(0, serverCredentials).addService(testService()).build().start();
            ManagedChannel tlsChannel = Grpc.newChannelBuilderForAddress("localhost", tlsServer.getPort(), channelCredentials).build();
            try {
                AgentInterface target = new AgentInterface("GRPC", "localhost:" + tlsServer.getPort());
                GrpcTransportConfig config = new GrpcTransportConfigBuilder()
                        .channelBindingFactory(endpoint -> new GrpcTargetBinding(tlsChannel, "agent-a", target.url()))
                        .credentialService((destination, scheme, context) -> "agent-a".equals(destination) ? "tls-token" : null)
                        .build();
                GrpcTransport transport = new GrpcTransportProvider().create(config, authenticatedCard(), target);

                assertNotNull(transport.getTaskPushNotificationConfiguration(
                        new GetTaskPushNotificationConfigParams(TASK_ID), null));
                assertEquals(List.of("Bearer tls-token"), receivedAuthorization.get());
            } finally {
                tlsChannel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
                tlsServer.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
            }
        } finally {
            certificate.delete();
        }
    }

    @Test
    void combinesDeclaredMutualTlsAndSdkCredentials() throws Exception {
        AgentCard card = AgentCard.builder(authenticatedCard())
                .securityRequirements(List.of(SecurityRequirement.builder()
                        .scheme("bearer", List.of()).scheme("mtls", List.of()).build()))
                .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme(null, "bearer", "Bearer"),
                        "mtls", new MutualTLSSecurityScheme(null))).build();
        AuthInterceptor auth = AuthInterceptor.withMutualTls((destination, scheme, context) ->
                scheme.equals("bearer") ? "token" : null);
        GrpcTransport transport = GrpcTransport.withInsecureBinding(new GrpcTargetBinding(channel, "agent", channel.authority()),
                card, null, List.of(auth));
        assertNotNull(transport.getTaskPushNotificationConfiguration(new GetTaskPushNotificationConfigParams(TASK_ID), null));
        assertEquals(List.of("Bearer token"), receivedAuthorization.get());
    }

    @Test
    void supportsApplicationManagedAuthentication() throws Exception {
        Metadata metadata = new Metadata();
        metadata.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer channel-token");
        Channel channelWithAuthentication = ClientInterceptors.intercept(channel,
                MetadataUtils.newAttachHeadersInterceptor(metadata));
        GrpcTransportConfigBuilder builder = new GrpcTransportConfigBuilder().channelFactory(target -> channelWithAuthentication);
        GrpcTransport transport = new GrpcTransportProvider().create(builder.build(), authenticatedCard(),
                new AgentInterface("GRPC", "localhost"));

        assertNotNull(transport.getTaskPushNotificationConfiguration(
                new GetTaskPushNotificationConfigParams(TASK_ID), null));
        assertEquals(List.of("Bearer channel-token"), receivedAuthorization.get());
        assertThrows(IllegalStateException.class, () -> builder
                .applicationManagedAuthentication(true).channelBindingFactory(target -> new GrpcTargetBinding(channel, "agent", channel.authority()))
                .credentialService((destination, scheme, context) -> "token")
                .build());
    }

    @Test
    void allowsAnonymousCallsWithoutLookingUpCredentialsOverPlaintext() throws Exception {
        Server plaintextServer = ServerBuilder.forPort(0).addService(testService()).build().start();
        ManagedChannel plaintextChannel = ManagedChannelBuilder.forAddress("localhost", plaintextServer.getPort()).usePlaintext().build();
        try {
            AgentCard card = AgentCard.builder(authenticatedCard())
                    .securityRequirements(List.of(SecurityRequirement.builder().scheme("bearer", List.of()).build(),
                            new SecurityRequirement(Map.of())))
                    .build();
            AtomicInteger lookups = new AtomicInteger();
            AuthInterceptor auth = new AuthInterceptor((destination, scheme, context) -> {
                lookups.incrementAndGet();
                return "token";
            });
            GrpcTargetBinding binding = new GrpcTargetBinding(plaintextChannel, "agent-a", plaintextChannel.authority());
            GrpcTransport anonymousTransport = GrpcTransport.withBinding(binding, card, null, List.of(auth));
            GrpcTransport publicTransport = GrpcTransport.withBinding(binding, CARD, null, List.of(auth));
            GetTaskPushNotificationConfigParams params = new GetTaskPushNotificationConfigParams(TASK_ID);

            assertNotNull(anonymousTransport.getTaskPushNotificationConfiguration(params, null));
            assertEquals(List.of(), receivedAuthorization.get());
            assertNotNull(publicTransport.getTaskPushNotificationConfiguration(params, null));
            assertEquals(List.of(), receivedAuthorization.get());
            assertEquals(0, lookups.get());
        } finally {
            plaintextChannel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
            plaintextServer.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void requiredAuthenticationWithoutSdkCredentialsReachesChannel() throws Exception {
        GrpcTransport transport = new GrpcTransport(channel, authenticatedCard());
        assertNotNull(transport.getTaskPushNotificationConfiguration(
                new GetTaskPushNotificationConfigParams(TASK_ID), null));
        assertNotNull(receivedRequest.get());
        assertEquals(List.of(), receivedAuthorization.get());
    }

    @Test
    void snapshotsSessionBeforeCredentialLookup() throws Exception {
        HashMap<String,Object> state = new HashMap<String, Object>();
        state.put("sessionId", "original");
        ClientCallContext context = new ClientCallContext(state, Map.of());
        CountDownLatch lookupStarted = new CountDownLatch(1);
        CountDownLatch releaseLookup = new CountDownLatch(1);
        AtomicReference<Object> seenSession = new AtomicReference<Object>();
        AuthInterceptor auth = new AuthInterceptor((destination, scheme, snapshot) -> {
            lookupStarted.countDown();
            try {
                if (!releaseLookup.await(2, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("lookup timed out");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            seenSession.set(snapshot.getState().get("sessionId"));
            return "token";
        });
        GrpcTransport transport = GrpcTransport.withInsecureBinding(new GrpcTargetBinding(channel, "agent-a", channel.authority()),
                authenticatedCard(), null, List.of(auth));
        CompletableFuture<TaskPushNotificationConfig> result = CompletableFuture.supplyAsync(() -> transport.getTaskPushNotificationConfiguration(
                new GetTaskPushNotificationConfigParams(TASK_ID), context));
        try {
            assertTrue(lookupStarted.await(2, TimeUnit.SECONDS));
            state.put("sessionId", "changed");
        } finally {
            releaseLookup.countDown();
        }
        assertNotNull(result.get(2, TimeUnit.SECONDS));
        assertEquals("original", seenSession.get());
    }

    @Test
    void sanitizesLookupFailures() {
        Status status = applyFailingCredentials(Runnable::run);
        assertEquals(Status.Code.UNAUTHENTICATED, status.getCode());
        assertEquals("Credential lookup failed", status.getDescription());
        assertNull(status.getCause());
    }

    @Test
    void reportsRejectedCredentialExecution() {
        Status status = applyFailingCredentials(task -> {
            throw new RejectedExecutionException();
        });
        assertEquals(Status.Code.UNAVAILABLE, status.getCode());
    }

    private Status applyFailingCredentials(Executor executor) {
        AuthInterceptor auth = new AuthInterceptor((destination, scheme, context) -> {
            throw new IllegalStateException("sensitive-sentinel");
        });
        GrpcTargetBinding binding = new GrpcTargetBinding(channel, "agent-a", channel.authority());
        AgentCard card = authenticatedCard();
        A2ACallCredentials credentials = new A2ACallCredentials(binding, false, false, Set.of(),
                recipient -> auth.resolveCredentials(recipient, card, null), new AtomicBoolean());
        CallCredentials.RequestInfo info = new CallCredentials.RequestInfo() {
            @Override
            public MethodDescriptor<?, ?> getMethodDescriptor() {
                return A2AServiceGrpc.getServiceDescriptor().getMethods().iterator().next();
            }

            @Override
            public SecurityLevel getSecurityLevel() {
                return SecurityLevel.PRIVACY_AND_INTEGRITY;
            }

            @Override
            public String getAuthority() {
                return channel.authority();
            }

            @Override
            public Attributes getTransportAttrs() {
                return Attributes.EMPTY;
            }
        };
        AtomicReference<Status> result = new AtomicReference<Status>();
        AtomicInteger calls = new AtomicInteger();
        CallCredentials.MetadataApplier applier = new CallCredentials.MetadataApplier() {
            @Override
            public void apply(Metadata headers) {
                calls.incrementAndGet();
            }

            @Override
            public void fail(Status status) {
                calls.incrementAndGet();
                result.set(status);
            }
        };

        credentials.applyRequestMetadata(info, executor, applier);
        assertEquals(1, calls.get());
        return result.get();
    }

    @BeforeEach
    void setUp() throws Exception {
        String serverName = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(serverName)
                .directExecutor()
                .addService(testService())
                .build()
                .start();
        channel = InProcessChannelBuilder.forName(serverName).directExecutor().build();
    }

    private ServerServiceDefinition testService() {
        return ServerInterceptors.intercept(new A2AServiceGrpc.A2AServiceImplBase() {
            @Override
            public void getTaskPushNotificationConfig(GetTaskPushNotificationConfigRequest request,
                    StreamObserver<org.a2aproject.sdk.grpc.TaskPushNotificationConfig> responseObserver) {
                receivedRequest.set(request);
                responseObserver.onNext(org.a2aproject.sdk.grpc.TaskPushNotificationConfig.newBuilder()
                        .setTaskId(request.getTaskId())
                        .setId(request.getId().isEmpty() ? request.getTaskId() : request.getId())
                        .setUrl(CALLBACK_URL)
                        .build());
                responseObserver.onCompleted();
            }
            @Override
            public void createTaskPushNotificationConfig(
                    org.a2aproject.sdk.grpc.TaskPushNotificationConfig request,
                    StreamObserver<org.a2aproject.sdk.grpc.TaskPushNotificationConfig> responseObserver) {
                receivedCreateRequest.set(request);
                responseObserver.onNext(org.a2aproject.sdk.grpc.TaskPushNotificationConfig.newBuilder(request)
                        .setUrl(CALLBACK_URL)
                        .build());
                responseObserver.onCompleted();
            }
            @Override
            public void subscribeToTask(SubscribeToTaskRequest request,
                    StreamObserver<StreamResponse> responseObserver) {
                receivedSubscription.set(request);
                responseObserver.onCompleted();
            }
        }, new ServerInterceptor() {
            @Override
            public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call,
                    Metadata headers, ServerCallHandler<ReqT, RespT> next) {
                var values = headers.getAll(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER));
                List<String> captured = new ArrayList<>();
                if (values != null) {
                    values.forEach(captured::add);
                }
                receivedAuthorization.set(captured);
                receivedHeader.set(headers.get(Metadata.Key.of("x-test", Metadata.ASCII_STRING_MARSHALLER)));
                return next.startCall(call, headers);
            }
        });
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
    }

    @Test
    void testGetPushNotificationConfigWithOmittedId() throws Exception {
        assertGetPushNotificationConfig(new GetTaskPushNotificationConfigParams(TASK_ID), null, "", "");
    }

    @Test
    void testGetPushNotificationConfigWithOmittedIdViaBuilder() throws Exception {
        assertGetPushNotificationConfig(GetTaskPushNotificationConfigParams.builder().taskId(TASK_ID).build(),
                null, "", "");
    }

    @Test
    void testGetPushNotificationConfigWithEmptyId() throws Exception {
        assertGetPushNotificationConfig(new GetTaskPushNotificationConfigParams(TASK_ID, ""), null, "", "");
    }

    @Test
    void testGetPushNotificationConfigWithExplicitIdAndDefaultTenant() throws Exception {
        assertGetPushNotificationConfig(new GetTaskPushNotificationConfigParams(TASK_ID, "config-1"),
                "/default-tenant/", "config-1", "default-tenant");
    }

    @Test
    void testGetPushNotificationConfigWithOmittedIdAndRequestTenant() throws Exception {
        assertGetPushNotificationConfig(new GetTaskPushNotificationConfigParams(TASK_ID, null, "/request-tenant/"),
                "default-tenant", "", "request-tenant");
    }

    @Test
    void testGetPushNotificationConfigWithUnscopedRequestTenant() throws Exception {
        assertGetPushNotificationConfig(new GetTaskPushNotificationConfigParams(TASK_ID, null, "/"),
                "default-tenant", "", "");
    }

    private void assertGetPushNotificationConfig(GetTaskPushNotificationConfigParams params,
            @Nullable String defaultTenant, String expectedId, String expectedTenant) throws Exception {
        GrpcTransport transport = new GrpcTransport(channel, CARD, defaultTenant, null);
        TaskPushNotificationConfig result = transport.getTaskPushNotificationConfiguration(params, null);

        GetTaskPushNotificationConfigRequest request = receivedRequest.get();
        assertNotNull(request);
        assertEquals(TASK_ID, request.getTaskId());
        assertEquals(expectedId, request.getId());
        assertEquals(expectedTenant, request.getTenant());
        assertEquals(expectedId.isEmpty() ? TASK_ID : expectedId, result.id());
        assertEquals(TASK_ID, result.taskId());
        assertEquals(CALLBACK_URL, result.url());
    }

    @Test
    void testCreatePushNotificationConfigUsesDefaultTenant() throws Exception {
        assertCreatePushNotificationConfig(
                TaskPushNotificationConfig.builder().taskId(TASK_ID).url(CALLBACK_URL).build(),
                "default-tenant", "default-tenant");
    }

    @Test
    void testCreatePushNotificationConfigPrefersRequestTenant() throws Exception {
        assertCreatePushNotificationConfig(
                TaskPushNotificationConfig.builder().taskId(TASK_ID).url(CALLBACK_URL).tenant("request-tenant").build(),
                "default-tenant", "request-tenant");
    }

    private void assertCreatePushNotificationConfig(TaskPushNotificationConfig config,
            @Nullable String defaultTenant, String expectedTenant) throws Exception {
        GrpcTransport transport = new GrpcTransport(channel, CARD, defaultTenant, null);
        TaskPushNotificationConfig result = transport.createTaskPushNotificationConfiguration(config, null);

        org.a2aproject.sdk.grpc.TaskPushNotificationConfig request = receivedCreateRequest.get();
        assertNotNull(request);
        assertEquals(TASK_ID, request.getTaskId());
        assertEquals(expectedTenant, request.getTenant());
        assertEquals(CALLBACK_URL, result.url());
    }
}
