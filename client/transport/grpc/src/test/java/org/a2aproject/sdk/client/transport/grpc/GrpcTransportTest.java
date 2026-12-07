package org.a2aproject.sdk.client.transport.grpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.ServerServiceDefinition;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientRoutingInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.PayloadAndHeaders;
import org.a2aproject.sdk.grpc.A2AServiceGrpc;
import org.a2aproject.sdk.grpc.GetTaskPushNotificationConfigRequest;
import org.a2aproject.sdk.grpc.StreamResponse;
import org.a2aproject.sdk.grpc.SubscribeToTaskRequest;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.GetTaskPushNotificationConfigParams;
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
    void providerPassesConfiguredDestinationToRouter() throws Exception {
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
        assertEquals(endpoint.url(), destination.get());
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
