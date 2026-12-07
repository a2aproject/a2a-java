package org.a2aproject.sdk.compat03.client.transport.grpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Message;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.ServerServiceDefinition;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.ServerCalls;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.ClientCallContext_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.ClientCallInterceptor_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.PayloadAndHeaders_v0_3;
import org.a2aproject.sdk.compat03.grpc.A2AServiceGrpc;
import org.a2aproject.sdk.compat03.grpc.SendMessageRequest;
import org.a2aproject.sdk.compat03.spec.A2AClientException_v0_3;
import org.a2aproject.sdk.compat03.spec.AgentCapabilities_v0_3;
import org.a2aproject.sdk.compat03.spec.AgentCard_v0_3;
import org.a2aproject.sdk.compat03.spec.DeleteTaskPushNotificationConfigParams_v0_3;
import org.a2aproject.sdk.compat03.spec.GetTaskPushNotificationConfigParams_v0_3;
import org.a2aproject.sdk.compat03.spec.ListTaskPushNotificationConfigParams_v0_3;
import org.a2aproject.sdk.compat03.spec.MessageSendParams_v0_3;
import org.a2aproject.sdk.compat03.spec.Message_v0_3;
import org.a2aproject.sdk.compat03.spec.PushNotificationConfig_v0_3;
import org.a2aproject.sdk.compat03.spec.TaskIdParams_v0_3;
import org.a2aproject.sdk.compat03.spec.TaskPushNotificationConfig_v0_3;
import org.a2aproject.sdk.compat03.spec.TaskQueryParams_v0_3;
import org.a2aproject.sdk.compat03.spec.TextPart_v0_3;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
class GrpcTransport_v0_3_Test {
    private static final String ORIGINAL = "original";
    private static final String CHANGED = "changed";
    private static final Metadata.Key<String> PROBE = Metadata.Key.of("x-probe", Metadata.ASCII_STRING_MARSHALLER);
    private static final AgentCard_v0_3 CARD = new AgentCard_v0_3.Builder()
            .name("agent").description("agent").url("http://localhost").version("1")
            .capabilities(new AgentCapabilities_v0_3.Builder().build())
            .defaultInputModes(List.of("text")).defaultOutputModes(List.of("text")).skills(List.of()).build();

    private final LinkedBlockingQueue<Message> requests = new LinkedBlockingQueue<>();
    private final AtomicReference<String> header = new AtomicReference<>();
    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void setUp() throws Exception {
        ServerServiceDefinition.Builder service = ServerServiceDefinition.builder(A2AServiceGrpc.SERVICE_NAME);
        add(service, A2AServiceGrpc.getSendMessageMethod());
        add(service, A2AServiceGrpc.getSendStreamingMessageMethod());
        add(service, A2AServiceGrpc.getGetTaskMethod());
        add(service, A2AServiceGrpc.getCancelTaskMethod());
        add(service, A2AServiceGrpc.getCreateTaskPushNotificationConfigMethod());
        add(service, A2AServiceGrpc.getGetTaskPushNotificationConfigMethod());
        add(service, A2AServiceGrpc.getListTaskPushNotificationConfigMethod());
        add(service, A2AServiceGrpc.getDeleteTaskPushNotificationConfigMethod());
        add(service, A2AServiceGrpc.getTaskSubscriptionMethod());
        ServerInterceptor captureHeaders = new ServerInterceptor() {
            @Override
            public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call,
                    Metadata headers, ServerCallHandler<ReqT, RespT> next) {
                header.set(headers.get(PROBE));
                return next.startCall(call, headers);
            }
        };
        String serverName = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(serverName).directExecutor()
                .addService(ServerInterceptors.intercept(service.build(), captureHeaders)).build().start();
        channel = InProcessChannelBuilder.forName(serverName).directExecutor().build();
    }

    private <ReqT extends Message, RespT> void add(ServerServiceDefinition.Builder service,
            MethodDescriptor<ReqT, RespT> method) {
        if (method.getType() == MethodDescriptor.MethodType.SERVER_STREAMING) {
            service.addMethod(method, ServerCalls.asyncServerStreamingCall((request, observer) -> {
                requests.add(request);
                observer.onError(Status.UNAVAILABLE.asRuntimeException());
            }));
        } else {
            service.addMethod(method, ServerCalls.asyncUnaryCall((request, observer) -> {
                requests.add(request);
                observer.onError(Status.UNAVAILABLE.asRuntimeException());
            }));
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
    }

    @Test
    void replacementsAndHeadersReachEveryRpc() throws Exception {
        for (boolean builderReplacement : List.of(false, true)) {
            List<String> methods = new ArrayList<>();
            ClientCallInterceptor_v0_3 interceptor = new ClientCallInterceptor_v0_3() {
                @Override
                public PayloadAndHeaders_v0_3 intercept(String method, Object payload, Map<String, String> headers,
                        AgentCard_v0_3 card, @Nullable ClientCallContext_v0_3 context) {
                    methods.add(method);
                    Message.Builder replacement = ((Message) payload).toBuilder();
                    if (payload instanceof SendMessageRequest) {
                        SendMessageRequest.Builder send = (SendMessageRequest.Builder) replacement;
                        send.setRequest(send.getRequest().toBuilder().setMessageId(CHANGED));
                    } else {
                        FieldDescriptor field = replacement.getDescriptorForType().findFieldByName("name");
                        if (field == null) {
                            field = replacement.getDescriptorForType().findFieldByName("parent");
                        }
                        replacement.setField(field, "tasks/" + CHANGED);
                    }
                    Map<String, String> updated = new HashMap<>(headers);
                    updated.put("x-probe", "intercepted");
                    return new PayloadAndHeaders_v0_3(builderReplacement ? replacement : replacement.build(), updated);
                }
            };
            GrpcTransport_v0_3 transport = new GrpcTransport_v0_3(channel, CARD, List.of(interceptor));
            Message_v0_3 message = new Message_v0_3.Builder().role(Message_v0_3.Role.USER)
                    .parts(List.of(new TextPart_v0_3("hello"))).messageId(ORIGINAL).build();
            MessageSendParams_v0_3 send = new MessageSendParams_v0_3.Builder().message(message).build();
            TaskPushNotificationConfig_v0_3 config = new TaskPushNotificationConfig_v0_3(ORIGINAL,
                    new PushNotificationConfig_v0_3.Builder().url("https://example.com").build());

            assertThrows(A2AClientException_v0_3.class, () -> transport.sendMessage(send, null));
            assertReceived(SendMessageRequest.class, CHANGED);
            transport.sendMessageStreaming(send, event -> {}, error -> {}, null);
            assertReceived(SendMessageRequest.class, CHANGED);
            assertThrows(A2AClientException_v0_3.class, () -> transport.getTask(new TaskQueryParams_v0_3(ORIGINAL), null));
            assertReceived(org.a2aproject.sdk.compat03.grpc.GetTaskRequest.class, "tasks/" + CHANGED);
            assertThrows(A2AClientException_v0_3.class, () -> transport.cancelTask(new TaskIdParams_v0_3(ORIGINAL), null));
            assertReceived(org.a2aproject.sdk.compat03.grpc.CancelTaskRequest.class, "tasks/" + CHANGED);
            assertThrows(A2AClientException_v0_3.class, () -> transport.setTaskPushNotificationConfiguration(config, null));
            assertReceived(org.a2aproject.sdk.compat03.grpc.CreateTaskPushNotificationConfigRequest.class, "tasks/" + CHANGED);
            assertThrows(A2AClientException_v0_3.class, () -> transport.getTaskPushNotificationConfiguration(
                    new GetTaskPushNotificationConfigParams_v0_3(ORIGINAL, "config"), null));
            assertReceived(org.a2aproject.sdk.compat03.grpc.GetTaskPushNotificationConfigRequest.class, "tasks/" + CHANGED);
            assertThrows(A2AClientException_v0_3.class, () -> transport.listTaskPushNotificationConfigurations(
                    new ListTaskPushNotificationConfigParams_v0_3(ORIGINAL), null));
            assertReceived(org.a2aproject.sdk.compat03.grpc.ListTaskPushNotificationConfigRequest.class, "tasks/" + CHANGED);
            assertThrows(A2AClientException_v0_3.class, () -> transport.deleteTaskPushNotificationConfigurations(
                    new DeleteTaskPushNotificationConfigParams_v0_3(ORIGINAL, "config"), null));
            assertReceived(org.a2aproject.sdk.compat03.grpc.DeleteTaskPushNotificationConfigRequest.class, "tasks/" + CHANGED);
            transport.resubscribe(new TaskIdParams_v0_3(ORIGINAL), event -> {}, error -> {}, null);
            assertReceived(org.a2aproject.sdk.compat03.grpc.TaskSubscriptionRequest.class, "tasks/" + CHANGED);
            assertEquals(9, methods.size());
        }
    }

    private void assertReceived(Class<? extends Message> type, String expected) throws InterruptedException {
        Message request = requests.poll(5, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals(type, request.getClass());
        if (request instanceof SendMessageRequest send) {
            assertEquals(expected, send.getRequest().getMessageId());
        } else {
            FieldDescriptor field = request.getDescriptorForType().findFieldByName("name");
            if (field == null) {
                field = request.getDescriptorForType().findFieldByName("parent");
            }
            assertEquals(expected, request.getField(field));
        }
        assertEquals("intercepted", header.get());
    }

    @Test
    void invalidReplacementIsRejectedBeforeSending() {
        for (Object replacement : List.of("wrong type", org.a2aproject.sdk.compat03.grpc.CancelTaskRequest.newBuilder())) {
            ClientCallInterceptor_v0_3 interceptor = new ClientCallInterceptor_v0_3() {
                @Override
                public PayloadAndHeaders_v0_3 intercept(String method, Object payload, Map<String, String> headers,
                        AgentCard_v0_3 card, @Nullable ClientCallContext_v0_3 context) {
                    return new PayloadAndHeaders_v0_3(replacement, headers);
                }
            };
            GrpcTransport_v0_3 transport = new GrpcTransport_v0_3(channel, CARD, List.of(interceptor));
            assertThrows(IllegalArgumentException.class, () -> transport.getTask(new TaskQueryParams_v0_3(ORIGINAL), null));
            assertNull(requests.poll());
        }
        ClientCallInterceptor_v0_3 nullPayload = new ClientCallInterceptor_v0_3() {
            @Override
            public PayloadAndHeaders_v0_3 intercept(String method, Object payload, Map<String, String> headers,
                    AgentCard_v0_3 card, @Nullable ClientCallContext_v0_3 context) {
                return new PayloadAndHeaders_v0_3(null, headers);
            }
        };
        GrpcTransport_v0_3 transport = new GrpcTransport_v0_3(channel, CARD, List.of(nullPayload));
        assertThrows(IllegalArgumentException.class, () -> transport.getTask(new TaskQueryParams_v0_3(ORIGINAL), null));
        assertNull(requests.poll());
    }

    @Test
    void originalRequestIsSentWithoutInterceptors() throws Exception {
        GrpcTransport_v0_3 transport = new GrpcTransport_v0_3(channel, CARD, null);
        assertThrows(A2AClientException_v0_3.class, () -> transport.getTask(new TaskQueryParams_v0_3(ORIGINAL), null));
        Message request = requests.poll(5, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals("tasks/" + ORIGINAL, ((org.a2aproject.sdk.compat03.grpc.GetTaskRequest) request).getName());
        assertNull(header.get());
    }
}
