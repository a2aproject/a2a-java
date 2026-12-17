package org.a2aproject.sdk.compat03.client.transport.grpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import io.grpc.Status;
import io.grpc.TlsChannelCredentials;
import io.grpc.TlsServerCredentials;
import io.grpc.netty.shaded.io.netty.handler.ssl.util.SelfSignedCertificate;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;
import org.a2aproject.sdk.client.transport.grpc.binding.GrpcTargetBinding;
import org.a2aproject.sdk.client.transport.grpc.internal.A2ACallCredentials;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.ClientCallContext_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.ClientCallInterceptor_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.PayloadAndHeaders_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.auth.AuthInterceptor_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.auth.CredentialService_v0_3;
import org.a2aproject.sdk.compat03.grpc.A2AServiceGrpc;
import org.a2aproject.sdk.compat03.grpc.StreamResponse;
import org.a2aproject.sdk.compat03.grpc.TaskSubscriptionRequest;
import org.a2aproject.sdk.compat03.spec.A2AClientException_v0_3;
import org.a2aproject.sdk.compat03.spec.APIKeySecurityScheme_v0_3;
import org.a2aproject.sdk.compat03.spec.AgentCapabilities_v0_3;
import org.a2aproject.sdk.compat03.spec.AgentCard_v0_3;
import org.a2aproject.sdk.compat03.spec.HTTPAuthSecurityScheme_v0_3;
import org.a2aproject.sdk.compat03.spec.SecurityScheme_v0_3;
import org.a2aproject.sdk.compat03.spec.TaskIdParams_v0_3;
import org.a2aproject.sdk.compat03.spec.TaskQueryParams_v0_3;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class GrpcAuthentication_v0_3_Test {
    @Test
    void sendsInterceptedPayloadAndCredentialsOverTls() throws Exception {
        AtomicReference<String> resource = new AtomicReference<String>();
        AtomicReference<String> authorization = new AtomicReference<String>();
        SelfSignedCertificate certificate = new SelfSignedCertificate("localhost");
        try {
            ServerCredentials serverCredentials = TlsServerCredentials.newBuilder()
                    .keyManager(certificate.certificate(), certificate.privateKey()).build();
            ChannelCredentials channelCredentials = TlsChannelCredentials.newBuilder().trustManager(certificate.certificate()).build();
            A2AServiceGrpc.A2AServiceImplBase service = new A2AServiceGrpc.A2AServiceImplBase() {
                @Override
                public void taskSubscription(TaskSubscriptionRequest request,
                        StreamObserver<StreamResponse> observer) {
                    resource.set(request.getName());
                    observer.onCompleted();
                }
            };
            ServerInterceptor interceptor = new ServerInterceptor() {
                @Override
                public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call,
                        Metadata headers, ServerCallHandler<ReqT, RespT> next) {
                    authorization.set(headers.get(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER)));
                    return next.startCall(call, headers);
                }
            };
            Server server = Grpc.newServerBuilderForPort(0, serverCredentials)
                    .addService(ServerInterceptors.intercept(service, interceptor)).build().start();
            ManagedChannel channel = Grpc.newChannelBuilderForAddress("localhost", server.getPort(), channelCredentials).build();
            try {
                AgentCard_v0_3 card = new AgentCard_v0_3.Builder().name("agent").description("agent").url("localhost")
                        .version("1").capabilities(new AgentCapabilities_v0_3.Builder().build())
                        .defaultInputModes(List.of("text")).defaultOutputModes(List.of("text")).skills(List.of())
                        .security(List.of(Map.of("bearer", List.of())))
                        .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme_v0_3(null, "bearer", "Bearer")))
                        .build();
                AuthInterceptor_v0_3 auth = new AuthInterceptor_v0_3((destination, scheme, context) -> "token");
                ClientCallInterceptor_v0_3 rewrite = new ClientCallInterceptor_v0_3() {
                    @Override
                    public PayloadAndHeaders_v0_3 intercept(String method, Object payload, Map<String, String> headers,
                            AgentCard_v0_3 card, @Nullable ClientCallContext_v0_3 context) {
                        TaskSubscriptionRequest request = (TaskSubscriptionRequest) payload;
                        return new PayloadAndHeaders_v0_3(request.toBuilder().setName("tasks/changed"), headers);
                    }
                };
                GrpcTransport_v0_3 transport = GrpcTransport_v0_3.withBinding(
                        new GrpcTargetBinding(channel, "agent", channel.authority()), card, List.of(auth, rewrite));
                CountDownLatch completed = new CountDownLatch(1);
                transport.resubscribe(new TaskIdParams_v0_3("task-1"), event -> {}, error -> completed.countDown(), null);
                assertTrue(completed.await(5, TimeUnit.SECONDS));
                assertEquals("tasks/changed", resource.get());
                assertEquals("Bearer token", authorization.get());
            } finally {
                channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
                server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
            }
        } finally {
            certificate.delete();
        }
    }

    @Nested
    class PlaintextAuthentication {
        private static final TaskQueryParams_v0_3 PARAMS = new TaskQueryParams_v0_3("task-1");

        private final AtomicReference<List<String>> authorization = new AtomicReference<>();
        private final AtomicReference<String> apiKey = new AtomicReference<>();
        private final AtomicInteger lookups = new AtomicInteger();
        private final CredentialService_v0_3 service = (destination, scheme, context) -> {
            lookups.incrementAndGet();
            return "agent-a".equals(destination) ? "token-a" : null;
        };
        private final AuthInterceptor_v0_3 auth = new AuthInterceptor_v0_3(service);

        private Server server;
        private ManagedChannel channel;
        private AgentCard_v0_3 card;
        private GrpcTargetBinding binding;

        @BeforeEach
        void startServer() throws Exception {
            server = ServerBuilder.forPort(0).addService(ServerInterceptors.intercept(
                    new A2AServiceGrpc.A2AServiceImplBase() {
                        @Override
                        public void taskSubscription(TaskSubscriptionRequest request,
                                StreamObserver<StreamResponse> responseObserver) {
                            responseObserver.onCompleted();
                        }
                    }, new ServerInterceptor() {
                        @Override
                        public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call,
                                Metadata headers, ServerCallHandler<ReqT, RespT> next) {
                            Iterable<String> values = headers.getAll(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER));
                            List<String> captured = new ArrayList<>();
                            if (values != null) {
                                values.forEach(captured::add);
                            }
                            authorization.set(captured);
                            apiKey.set(headers.get(Metadata.Key.of("x-test", Metadata.ASCII_STRING_MARSHALLER)));
                            return next.startCall(call, headers);
                        }
                    })).build().start();
            channel = ManagedChannelBuilder.forAddress("localhost", server.getPort()).usePlaintext().build();
            card = new AgentCard_v0_3.Builder().name("agent").description("agent").url("localhost")
                    .version("1").capabilities(new AgentCapabilities_v0_3.Builder().build())
                    .defaultInputModes(List.of("text")).defaultOutputModes(List.of("text")).skills(List.of())
                    .security(List.of(Map.of("bearer", List.of())))
                    .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme_v0_3(null, "bearer", "Bearer")))
                    .build();
            binding = new GrpcTargetBinding(channel, "agent-a", channel.authority());
        }

        @AfterEach
        void stopServer() throws InterruptedException {
            channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
            server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }

        @Test
        void exposesPlainFactoryOnlyForChannelConfigurations() {
            GrpcTransportConfig_v0_3 bindingOnlyConfig = new GrpcTransportConfigBuilder_v0_3()
                    .channelBindingFactory(target -> new GrpcTargetBinding(channel, "agent-a", channel.authority()))
                    .build();
            assertTrue(bindingOnlyConfig.getChannelFactory().isEmpty());
            GrpcTransportConfig_v0_3 factoryConfig = new GrpcTransportConfigBuilder_v0_3().channelFactory(target -> channel).build();
            assertEquals(channel, factoryConfig.getChannelFactory().orElseThrow().apply("target"));
        }

        @Test
        void rejectsUnboundOrConflictingAuthenticationSources() {
            assertThrows(IllegalArgumentException.class,
                    () -> new GrpcTransport_v0_3(channel, card, List.of(auth)));
            assertThrows(IllegalArgumentException.class,
                    () -> GrpcTransport_v0_3.withBinding(binding, card, List.of(auth, auth)));
            assertThrows(IllegalStateException.class, () -> new GrpcTransportConfigBuilder_v0_3()
                    .channelFactory(target -> channel).credentialService(service).build());
            assertThrows(IllegalStateException.class, () -> new GrpcTransportConfigBuilder_v0_3()
                    .channelBindingFactory(target -> new GrpcTargetBinding(channel, "agent-a", channel.authority()))
                    .credentialService(service).addInterceptor(auth).build());
        }

        @Test
        void passesRecipientToDestinationAwareInterceptors() throws Exception {
            AtomicReference<String> observedDestination = new AtomicReference<String>();
            ClientCallInterceptor_v0_3 interceptor = new ClientCallInterceptor_v0_3() {
                @Override
                public PayloadAndHeaders_v0_3 intercept(String method, Object payload, Map<String, String> headers,
                        AgentCard_v0_3 agentCard, ClientCallContext_v0_3 context) {
                    throw new AssertionError("destination-aware overload must be used");
                }

                @Override
                public PayloadAndHeaders_v0_3 intercept(String destination, String method, Object payload,
                        Map<String, String> headers, AgentCard_v0_3 agentCard, ClientCallContext_v0_3 context) {
                    observedDestination.set(destination);
                    return new PayloadAndHeaders_v0_3(payload, headers);
                }
            };
            GrpcTransport_v0_3 interceptorTransport = GrpcTransport_v0_3.withBinding(binding, card, List.of(interceptor));
            assertThrows(A2AClientException_v0_3.class,
                    () -> interceptorTransport.getTask(PARAMS, null));
            assertEquals("agent-a", observedDestination.get());

            GrpcTransport_v0_3 direct = new GrpcTransport_v0_3(channel, card, List.of(interceptor));
            assertThrows(A2AClientException_v0_3.class, () -> direct.getTask(PARAMS, null));
            assertEquals(channel.authority(), observedDestination.get());

            GrpcTransportConfig_v0_3 config = new GrpcTransportConfigBuilder_v0_3()
                    .channelFactory(target -> channel).addInterceptor(interceptor).build();
            GrpcTransport_v0_3 provided = new GrpcTransportProvider_v0_3().create(config, card, "different-target");
            assertThrows(A2AClientException_v0_3.class, () -> provided.getTask(PARAMS, null));
            assertEquals(channel.authority(), observedDestination.get());
        }

        @Test
        void rejectsMismatchedAuthorityBeforeLookingUpCredentials() {
            GrpcTransport_v0_3 wrongAuthority = GrpcTransport_v0_3.withInsecureBinding(new GrpcTargetBinding(channel, "agent-a", "wrong"),
                    card, List.of(auth));
            assertThrows(A2AClientException_v0_3.class, () -> wrongAuthority.getTask(PARAMS, null));
            assertEquals(0, lookups.get());
        }

        @Test
        void rejectsPlaintextBeforeLookingUpCredentials() {
            GrpcTransport_v0_3 insecure = GrpcTransport_v0_3.withBinding(binding,
                    card, List.of(auth));
            assertThrows(A2AClientException_v0_3.class, () -> insecure.getTask(PARAMS, null));
            assertEquals(0, lookups.get());
        }

        @Test
        void callsUnprovisionedRecipientWithoutManagedCredentials() {
            GrpcTransport_v0_3 otherRecipient = GrpcTransport_v0_3.withInsecureBinding(new GrpcTargetBinding(channel, "agent-b", channel.authority()),
                    card, List.of(auth));
            ClientCallContext_v0_3 stale = new ClientCallContext_v0_3(Map.of(), Map.of("Authorization", "Bearer stale"));
            assertThrows(A2AClientException_v0_3.class, () -> otherRecipient.getTask(PARAMS, stale));
            assertEquals(1, lookups.get());
            assertEquals(List.of(), authorization.get());
        }

        @Test
        void replacesStaleAuthorizationOnStreamingCalls() throws Exception {
            GrpcTransport_v0_3 allowed = GrpcTransport_v0_3.withInsecureBinding(binding, card, List.of(auth));
            CountDownLatch completed = new CountDownLatch(1);
            allowed.resubscribe(new TaskIdParams_v0_3("task-1"), event -> {}, error -> completed.countDown(),
                    new ClientCallContext_v0_3(Map.of(), Map.of("Authorization", "Bearer stale")));
            assertTrue(completed.await(2, TimeUnit.SECONDS));
            assertEquals(1, lookups.get());
            assertEquals(List.of("Bearer token-a"), authorization.get());
        }

        @Test
        void preservesExternallySuppliedApiKeyAlongsideSdkCredentials() throws Exception {
            AgentCard_v0_3 mixedCard = new AgentCard_v0_3.Builder(card)
                    .security(List.of(Map.of("bearer", List.of(), "externalKey", List.of())))
                    .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme_v0_3(null, "bearer", null),
                            "externalKey", new APIKeySecurityScheme_v0_3("header", "X-Test", null)))
                    .build();
            AuthInterceptor_v0_3 mixedAuth = new AuthInterceptor_v0_3(
                    AuthInterceptor_v0_3.builder(service).additionalApiKeyHeaders(Set.of("X-Test"))) {
                @Override
                public PayloadAndHeaders_v0_3 intercept(@Nullable String destination, String method, Object payload,
                        Map<String, String> headers, @Nullable AgentCard_v0_3 card,
                        @Nullable ClientCallContext_v0_3 context) {
                    throw new AssertionError("gRPC must resolve credentials through CallCredentials");
                }

                @Override
                protected boolean isSatisfiedExternally(String name, SecurityScheme_v0_3 scheme,
                        @Nullable ClientCallContext_v0_3 context) {
                    return "externalKey".equals(name) && context != null
                            && "session".equals(context.getState().get("sessionId"));
                }
            };
            GrpcTransport_v0_3 transport = GrpcTransport_v0_3.withInsecureBinding(binding, mixedCard, List.of(mixedAuth));
            ClientCallContext_v0_3 context = new ClientCallContext_v0_3(Map.of("sessionId", "session"),
                    Map.of("X-Test", "application-key", "Authorization", "Bearer stale"));
            CountDownLatch completed = new CountDownLatch(1);

            transport.resubscribe(new TaskIdParams_v0_3("task-1"), event -> {}, error -> completed.countDown(), context);

            assertTrue(completed.await(2, TimeUnit.SECONDS));
            assertEquals("application-key", apiKey.get());
            assertEquals(List.of("Bearer token-a"), authorization.get());
            assertEquals(1, lookups.get());
        }

        @Test
        void allowsAnonymousAlternativeWithoutCredentialLookup() throws Exception {
            AgentCard_v0_3 anonymousCard = new AgentCard_v0_3.Builder(card)
                    .security(List.of(Map.of("bearer", List.of()), Map.of()))
                    .build();
            GrpcTransport_v0_3 anonymousTransport = GrpcTransport_v0_3.withBinding(binding, anonymousCard, List.of(auth));
            CountDownLatch anonymousCompleted = new CountDownLatch(1);
            anonymousTransport.resubscribe(new TaskIdParams_v0_3("task-1"), event -> {},
                    error -> anonymousCompleted.countDown(), null);
            assertTrue(anonymousCompleted.await(2, TimeUnit.SECONDS));
            assertEquals(0, lookups.get());
            assertEquals(List.of(), authorization.get());
        }

        @Test
        void preservesChannelManagedAuthentication() throws Exception {
            Metadata channelMetadata = new Metadata();
            channelMetadata.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer channel-token");
            Channel applicationChannel = ClientInterceptors.intercept(channel, MetadataUtils.newAttachHeadersInterceptor(channelMetadata));
            GrpcTransportConfig_v0_3 config = new GrpcTransportConfigBuilder_v0_3()
                    .channelFactory(target -> applicationChannel)
                    .build();
            GrpcTransport_v0_3 applicationTransport = new GrpcTransportProvider_v0_3().create(config, card, "localhost");
            CountDownLatch applicationCompleted = new CountDownLatch(1);
            applicationTransport.resubscribe(new TaskIdParams_v0_3("task-1"), event -> {},
                    error -> applicationCompleted.countDown(), null);
            assertTrue(applicationCompleted.await(2, TimeUnit.SECONDS));
            assertEquals(List.of("Bearer channel-token"), authorization.get());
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
            AuthInterceptor_v0_3 throwingAuth = new AuthInterceptor_v0_3((destination, scheme, context) -> {
                throw new IllegalStateException("sensitive-sentinel");
            });
            A2ACallCredentials credentials = new A2ACallCredentials(binding, false, false, Set.of(),
                    recipient -> throwingAuth.resolveCredentials(recipient, card, null), new AtomicBoolean());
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
            AtomicReference<Status> status = new AtomicReference<Status>();
            AtomicInteger completions = new AtomicInteger();
            CallCredentials.MetadataApplier applier = new CallCredentials.MetadataApplier() {
                @Override
                public void apply(Metadata headers) {
                    completions.incrementAndGet();
                }

                @Override
                public void fail(Status failure) {
                    completions.incrementAndGet();
                    status.set(failure);
                }
            };
            credentials.applyRequestMetadata(info, executor, applier);
            assertEquals(1, completions.get());
            return status.get();
        }

        @Test
        void snapshotsSessionBeforeCredentialLookup() throws Exception {
            HashMap<String,Object> state = new HashMap<String, Object>();
            state.put("sessionId", "original");
            ClientCallContext_v0_3 context = new ClientCallContext_v0_3(state, Map.of());
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            AtomicReference<Object> observed = new AtomicReference<Object>();
            AuthInterceptor_v0_3 delayedAuth = new AuthInterceptor_v0_3((destination, scheme, snapshot) -> {
                started.countDown();
                try {
                    if (!release.await(2, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("lookup timed out");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                observed.set(snapshot.getState().get("sessionId"));
                return "token";
            });
            GrpcTransport_v0_3 delayed = GrpcTransport_v0_3.withInsecureBinding(new GrpcTargetBinding(channel, "agent-a", channel.authority()),
                    card, List.of(delayedAuth));
            CompletableFuture<Void> result = CompletableFuture.runAsync(() -> assertThrows(A2AClientException_v0_3.class,
                    () -> delayed.getTask(PARAMS, context)));
            try {
                assertTrue(started.await(2, TimeUnit.SECONDS));
                state.put("sessionId", "changed");
            } finally {
                release.countDown();
            }
            result.get(2, TimeUnit.SECONDS);
            assertEquals("original", observed.get());
        }
    }
}
