package org.a2aproject.sdk.compat03.client.transport.grpc;

import static org.a2aproject.sdk.util.Assert.checkNotNullParam;

import com.google.protobuf.Message;
import io.grpc.Channel;
import io.grpc.Metadata;
import io.grpc.StatusException;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.AbstractStub;
import io.grpc.stub.StreamObserver;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.a2aproject.sdk.client.transport.grpc.binding.GrpcTargetBinding;
import org.a2aproject.sdk.client.transport.grpc.internal.A2ACallCredentials;
import org.a2aproject.sdk.client.transport.grpc.internal.GrpcStubMetadata;
import org.a2aproject.sdk.compat03.client.transport.spi.ClientTransport_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.ClientCallContext_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.ClientCallInterceptor_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.PayloadAndHeaders_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.auth.AuthInterceptor_v0_3;
import org.a2aproject.sdk.compat03.grpc.A2AServiceGrpc.A2AServiceBlockingV2Stub;
import org.a2aproject.sdk.compat03.grpc.A2AServiceGrpc.A2AServiceStub;
import org.a2aproject.sdk.compat03.grpc.A2AServiceGrpc;
import org.a2aproject.sdk.compat03.grpc.CancelTaskRequest;
import org.a2aproject.sdk.compat03.grpc.CreateTaskPushNotificationConfigRequest;
import org.a2aproject.sdk.compat03.grpc.DeleteTaskPushNotificationConfigRequest;
import org.a2aproject.sdk.compat03.grpc.GetTaskPushNotificationConfigRequest;
import org.a2aproject.sdk.compat03.grpc.GetTaskRequest;
import org.a2aproject.sdk.compat03.grpc.ListTaskPushNotificationConfigRequest;
import org.a2aproject.sdk.compat03.grpc.SendMessageRequest;
import org.a2aproject.sdk.compat03.grpc.SendMessageResponse;
import org.a2aproject.sdk.compat03.grpc.StreamResponse;
import org.a2aproject.sdk.compat03.grpc.TaskSubscriptionRequest;
import org.a2aproject.sdk.compat03.grpc.utils.ProtoUtils_v0_3.FromProto;
import org.a2aproject.sdk.compat03.grpc.utils.ProtoUtils_v0_3.ToProto;
import org.a2aproject.sdk.compat03.spec.A2AClientException_v0_3;
import org.a2aproject.sdk.compat03.spec.AgentCard_v0_3;
import org.a2aproject.sdk.compat03.spec.CancelTaskRequest_v0_3;
import org.a2aproject.sdk.compat03.spec.DeleteTaskPushNotificationConfigParams_v0_3;
import org.a2aproject.sdk.compat03.spec.DeleteTaskPushNotificationConfigRequest_v0_3;
import org.a2aproject.sdk.compat03.spec.EventKind_v0_3;
import org.a2aproject.sdk.compat03.spec.GetTaskPushNotificationConfigParams_v0_3;
import org.a2aproject.sdk.compat03.spec.GetTaskPushNotificationConfigRequest_v0_3;
import org.a2aproject.sdk.compat03.spec.GetTaskRequest_v0_3;
import org.a2aproject.sdk.compat03.spec.ListTaskPushNotificationConfigParams_v0_3;
import org.a2aproject.sdk.compat03.spec.ListTaskPushNotificationConfigRequest_v0_3;
import org.a2aproject.sdk.compat03.spec.MessageSendParams_v0_3;
import org.a2aproject.sdk.compat03.spec.SendMessageRequest_v0_3;
import org.a2aproject.sdk.compat03.spec.SendStreamingMessageRequest_v0_3;
import org.a2aproject.sdk.compat03.spec.SetTaskPushNotificationConfigRequest_v0_3;
import org.a2aproject.sdk.compat03.spec.StreamingEventKind_v0_3;
import org.a2aproject.sdk.compat03.spec.TaskIdParams_v0_3;
import org.a2aproject.sdk.compat03.spec.TaskPushNotificationConfig_v0_3;
import org.a2aproject.sdk.compat03.spec.TaskQueryParams_v0_3;
import org.a2aproject.sdk.compat03.spec.TaskResubscriptionRequest_v0_3;
import org.a2aproject.sdk.compat03.spec.Task_v0_3;
import org.a2aproject.sdk.util.InterceptorPayloads;
import org.jspecify.annotations.Nullable;

public class GrpcTransport_v0_3 implements ClientTransport_v0_3 {

    private static final Metadata.Key<String> EXTENSIONS_KEY = Metadata.Key.of(
            "X-A2A-Extensions",
            Metadata.ASCII_STRING_MARSHALLER);
    private final A2AServiceBlockingV2Stub blockingStub;
    private final A2AServiceStub asyncStub;
    private final @Nullable List<ClientCallInterceptor_v0_3> interceptors;
    private AgentCard_v0_3 agentCard;
    private final @Nullable GrpcTargetBinding targetBinding;
    private final String destination;
    private final boolean allowInsecureAuthentication;
    private final @Nullable AuthInterceptor_v0_3 authentication;
    private final AtomicBoolean warnedAboutUnsatisfiedRequirements = new AtomicBoolean();
    private final GrpcStreamLifecycle_v0_3 streams = new GrpcStreamLifecycle_v0_3();

    public GrpcTransport_v0_3(Channel channel, AgentCard_v0_3 agentCard) {
        this(channel, agentCard, null);
    }

    public GrpcTransport_v0_3(Channel channel, AgentCard_v0_3 agentCard, @Nullable List<ClientCallInterceptor_v0_3> interceptors) {
        this(channel, null, agentCard, interceptors, false);
    }

    /** Use SDK credentials over a secure bound channel.
     * @param binding trusted channel and recipient
     * @param agentCard agent card
     * @param interceptors request interceptors, if present
     * @return the configured transport
     */
    public static GrpcTransport_v0_3 withBinding(GrpcTargetBinding binding, AgentCard_v0_3 agentCard,
            @Nullable List<ClientCallInterceptor_v0_3> interceptors) {
        return new GrpcTransport_v0_3(binding.channel(), binding, agentCard, interceptors, false);
    }

    /** Allow SDK credentials over an insecure bound channel in controlled environments.
     * @param binding trusted channel and recipient
     * @param agentCard agent card
     * @param interceptors request interceptors, if present
     * @return the configured transport
     */
    public static GrpcTransport_v0_3 withInsecureBinding(GrpcTargetBinding binding, AgentCard_v0_3 agentCard,
            @Nullable List<ClientCallInterceptor_v0_3> interceptors) {
        return new GrpcTransport_v0_3(binding.channel(), binding, agentCard, interceptors, true);
    }

    private GrpcTransport_v0_3(Channel channel, @Nullable GrpcTargetBinding binding, AgentCard_v0_3 agentCard,
            @Nullable List<ClientCallInterceptor_v0_3> interceptors, boolean allowInsecureAuthentication) {
        checkNotNullParam("channel", channel);
        checkNotNullParam("agentCard", agentCard);
        this.asyncStub = A2AServiceGrpc.newStub(channel);
        this.blockingStub = A2AServiceGrpc.newBlockingV2Stub(channel);
        this.agentCard = agentCard;
        this.targetBinding = binding;
        this.destination = binding == null ? channel.authority() : binding.trustedRecipient();
        this.allowInsecureAuthentication = allowInsecureAuthentication;
        List<AuthInterceptor_v0_3> auth = interceptors == null ? List.of() : interceptors.stream()
                .filter(AuthInterceptor_v0_3.class::isInstance).map(AuthInterceptor_v0_3.class::cast).toList();
        if (binding == null && !auth.isEmpty()) {
            throw new IllegalArgumentException("gRPC authentication requires a trusted channel binding");
        }
        if (auth.size() > 1) {
            throw new IllegalArgumentException("Only one gRPC AuthInterceptor is supported");
        }
        this.authentication = auth.isEmpty() ? null : auth.get(0);
        this.interceptors = interceptors == null ? null : interceptors.stream()
                .filter(interceptor -> !(interceptor instanceof AuthInterceptor_v0_3)).toList();
    }

    private @Nullable A2ACallCredentials credentials(@Nullable ClientCallContext_v0_3 context) {
        AgentCard_v0_3 card = agentCard;
        List<Map<String, List<String>>> requirements = card.security();
        if (authentication == null || targetBinding == null || requirements == null || requirements.isEmpty()) {
            return null;
        }
        boolean anonymousAllowed = requirements.stream()
                .anyMatch(requirement -> requirement != null && requirement.isEmpty());
        ClientCallContext_v0_3 snapshot = context == null ? null
                : new ClientCallContext_v0_3(A2ACallCredentials.snapshotSessionState(context.getState()), Map.of());
        return new A2ACallCredentials(targetBinding, allowInsecureAuthentication, anonymousAllowed,
                authentication.sdkManagedHeaderNames(card, snapshot),
                recipient -> authentication.resolveCredentials(recipient, card, snapshot),
                warnedAboutUnsatisfiedRequirements);
    }

    @Override
    public EventKind_v0_3 sendMessage(MessageSendParams_v0_3 request, @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("request", request);

        SendMessageRequest sendMessageRequest = createGrpcSendMessageRequest(request);
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(SendMessageRequest_v0_3.METHOD, sendMessageRequest,
                agentCard, context);

        try {
            A2AServiceBlockingV2Stub stubWithMetadata = createStubWithMetadata(blockingStub, context, payloadAndHeaders);
            SendMessageResponse response = stubWithMetadata.sendMessage(InterceptorPayloads.buildAndCast(payloadAndHeaders.getPayload(), SendMessageRequest.class, Message.Builder.class, Message.Builder::build));
            if (response.hasMsg()) {
                return FromProto.message(response.getMsg());
            } else if (response.hasTask()) {
                return FromProto.task(response.getTask());
            } else {
                throw new A2AClientException_v0_3("Server response did not contain a message or task");
            }
        } catch (StatusRuntimeException | StatusException e) {
            throw GrpcErrorMapper_v0_3.mapGrpcError(e, "Failed to send message: ");
        }
    }

    @Override
    public void sendMessageStreaming(MessageSendParams_v0_3 request, Consumer<StreamingEventKind_v0_3> eventConsumer,
                                     Consumer<Throwable> errorConsumer, @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("request", request);
        checkNotNullParam("eventConsumer", eventConsumer);
        SendMessageRequest grpcRequest = createGrpcSendMessageRequest(request);
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(SendStreamingMessageRequest_v0_3.METHOD,
                grpcRequest, agentCard, context);
        StreamObserver<StreamResponse> streamObserver = new EventStreamObserver_v0_3(eventConsumer, errorConsumer);

        try {
            A2AServiceStub stubWithMetadata = createStubWithMetadata(asyncStub, context, payloadAndHeaders);
            SendMessageRequest effective =
                    InterceptorPayloads.buildAndCast(payloadAndHeaders.getPayload(), SendMessageRequest.class, Message.Builder.class, Message.Builder::build);
            streams.start(streamObserver, observer -> stubWithMetadata.sendStreamingMessage(effective, observer));
        } catch (StatusRuntimeException e) {
            throw GrpcErrorMapper_v0_3.mapGrpcError(e, "Failed to send streaming message request: ");
        }
    }

    @Override
    public Task_v0_3 getTask(TaskQueryParams_v0_3 request, @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("request", request);

        GetTaskRequest.Builder requestBuilder = GetTaskRequest.newBuilder();
        requestBuilder.setName("tasks/" + request.id());
        requestBuilder.setHistoryLength(request.historyLength());
        GetTaskRequest getTaskRequest = requestBuilder.build();
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(GetTaskRequest_v0_3.METHOD, getTaskRequest,
                agentCard, context);

        try {
            A2AServiceBlockingV2Stub stubWithMetadata = createStubWithMetadata(blockingStub, context, payloadAndHeaders);
            return FromProto.task(stubWithMetadata.getTask(InterceptorPayloads.buildAndCast(payloadAndHeaders.getPayload(), GetTaskRequest.class, Message.Builder.class, Message.Builder::build)));
        } catch (StatusRuntimeException | StatusException e) {
            throw GrpcErrorMapper_v0_3.mapGrpcError(e, "Failed to get task: ");
        }
    }

    @Override
    public Task_v0_3 cancelTask(TaskIdParams_v0_3 request, @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("request", request);

        CancelTaskRequest cancelTaskRequest = CancelTaskRequest.newBuilder()
                .setName("tasks/" + request.id())
                .build();
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(CancelTaskRequest_v0_3.METHOD, cancelTaskRequest,
                agentCard, context);

        try {
            A2AServiceBlockingV2Stub stubWithMetadata = createStubWithMetadata(blockingStub, context, payloadAndHeaders);
            return FromProto.task(stubWithMetadata.cancelTask(InterceptorPayloads.buildAndCast(payloadAndHeaders.getPayload(), CancelTaskRequest.class, Message.Builder.class, Message.Builder::build)));
        } catch (StatusRuntimeException | StatusException e) {
            throw GrpcErrorMapper_v0_3.mapGrpcError(e, "Failed to cancel task: ");
        }
    }

    @Override
    public TaskPushNotificationConfig_v0_3 setTaskPushNotificationConfiguration(TaskPushNotificationConfig_v0_3 request,
                                                                                @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("request", request);

        String configId = request.pushNotificationConfig().id();
        CreateTaskPushNotificationConfigRequest grpcRequest = CreateTaskPushNotificationConfigRequest.newBuilder()
                .setParent("tasks/" + request.taskId())
                .setConfig(ToProto.taskPushNotificationConfig(request))
                .setConfigId(configId != null ? configId : request.taskId())
                .build();
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(SetTaskPushNotificationConfigRequest_v0_3.METHOD,
                grpcRequest, agentCard, context);

        try {
            A2AServiceBlockingV2Stub stubWithMetadata = createStubWithMetadata(blockingStub, context, payloadAndHeaders);
            return FromProto.taskPushNotificationConfig(stubWithMetadata.createTaskPushNotificationConfig(InterceptorPayloads.buildAndCast(payloadAndHeaders.getPayload(), CreateTaskPushNotificationConfigRequest.class, Message.Builder.class, Message.Builder::build)));
        } catch (StatusRuntimeException | StatusException e) {
            throw GrpcErrorMapper_v0_3.mapGrpcError(e, "Failed to create task push notification config: ");
        }
    }

    @Override
    public TaskPushNotificationConfig_v0_3 getTaskPushNotificationConfiguration(
            GetTaskPushNotificationConfigParams_v0_3 request,
            @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("request", request);

        GetTaskPushNotificationConfigRequest grpcRequest = GetTaskPushNotificationConfigRequest.newBuilder()
                .setName(getTaskPushNotificationConfigName(request))
                .build();
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(GetTaskPushNotificationConfigRequest_v0_3.METHOD,
                grpcRequest, agentCard, context);

        try {
            A2AServiceBlockingV2Stub stubWithMetadata = createStubWithMetadata(blockingStub, context, payloadAndHeaders);
            return FromProto.taskPushNotificationConfig(stubWithMetadata.getTaskPushNotificationConfig(InterceptorPayloads.buildAndCast(payloadAndHeaders.getPayload(), GetTaskPushNotificationConfigRequest.class, Message.Builder.class, Message.Builder::build)));
        } catch (StatusRuntimeException | StatusException e) {
            throw GrpcErrorMapper_v0_3.mapGrpcError(e, "Failed to get task push notification config: ");
        }
    }

    @Override
    public List<TaskPushNotificationConfig_v0_3> listTaskPushNotificationConfigurations(
            ListTaskPushNotificationConfigParams_v0_3 request,
            @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("request", request);

        ListTaskPushNotificationConfigRequest grpcRequest = ListTaskPushNotificationConfigRequest.newBuilder()
                .setParent("tasks/" + request.id())
                .build();
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(ListTaskPushNotificationConfigRequest_v0_3.METHOD,
                grpcRequest, agentCard, context);

        try {
            A2AServiceBlockingV2Stub stubWithMetadata = createStubWithMetadata(blockingStub, context, payloadAndHeaders);
            return stubWithMetadata.listTaskPushNotificationConfig(InterceptorPayloads.buildAndCast(payloadAndHeaders.getPayload(), ListTaskPushNotificationConfigRequest.class, Message.Builder.class, Message.Builder::build)).getConfigsList().stream()
                    .map(FromProto::taskPushNotificationConfig)
                    .collect(Collectors.toList());
        } catch (StatusRuntimeException | StatusException e) {
            throw GrpcErrorMapper_v0_3.mapGrpcError(e, "Failed to list task push notification config: ");
        }
    }

    @Override
    public void deleteTaskPushNotificationConfigurations(DeleteTaskPushNotificationConfigParams_v0_3 request,
                                                         @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("request", request);

        DeleteTaskPushNotificationConfigRequest grpcRequest = DeleteTaskPushNotificationConfigRequest.newBuilder()
                .setName(getTaskPushNotificationConfigName(request.id(), request.pushNotificationConfigId()))
                .build();
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(DeleteTaskPushNotificationConfigRequest_v0_3.METHOD,
                grpcRequest, agentCard, context);

        try {
            A2AServiceBlockingV2Stub stubWithMetadata = createStubWithMetadata(blockingStub, context, payloadAndHeaders);
            stubWithMetadata.deleteTaskPushNotificationConfig(InterceptorPayloads.buildAndCast(payloadAndHeaders.getPayload(), DeleteTaskPushNotificationConfigRequest.class, Message.Builder.class, Message.Builder::build));
        } catch (StatusRuntimeException | StatusException e) {
            throw GrpcErrorMapper_v0_3.mapGrpcError(e, "Failed to delete task push notification config: ");
        }
    }

    @Override
    public void resubscribe(TaskIdParams_v0_3 request, Consumer<StreamingEventKind_v0_3> eventConsumer,
                            Consumer<Throwable> errorConsumer, @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("request", request);
        checkNotNullParam("eventConsumer", eventConsumer);

        TaskSubscriptionRequest grpcRequest = TaskSubscriptionRequest.newBuilder()
                .setName("tasks/" + request.id())
                .build();
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(TaskResubscriptionRequest_v0_3.METHOD,
                grpcRequest, agentCard, context);

        StreamObserver<StreamResponse> streamObserver = new EventStreamObserver_v0_3(eventConsumer, errorConsumer);

        try {
            A2AServiceStub stubWithMetadata = createStubWithMetadata(asyncStub, context, payloadAndHeaders);
            TaskSubscriptionRequest effective =
                    InterceptorPayloads.buildAndCast(payloadAndHeaders.getPayload(), TaskSubscriptionRequest.class, Message.Builder.class, Message.Builder::build);
            streams.start(streamObserver, observer -> stubWithMetadata.taskSubscription(effective, observer));
        } catch (StatusRuntimeException e) {
            throw GrpcErrorMapper_v0_3.mapGrpcError(e, "Failed to resubscribe task push notification config: ");
        }
    }

    @Override
    public AgentCard_v0_3 getAgentCard(@Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        // TODO: Determine how to handle retrieving the authenticated extended agent card
        return agentCard;
    }

    /**
     * Cancels the streaming calls this transport still has open. Each interrupted stream receives
     * a cancellation error through its terminal callback, and a streaming call made afterwards is
     * cancelled without being sent. The channel is left open, because it comes from the channel
     * factory and may be shared: its owner shuts it down. Subsequent close calls have no effect.
     */
    @Override
    public void close() {
        streams.close();
    }

    private SendMessageRequest createGrpcSendMessageRequest(MessageSendParams_v0_3 messageSendParams) {
        SendMessageRequest.Builder builder = SendMessageRequest.newBuilder();
        builder.setRequest(ToProto.message(messageSendParams.message()));
        if (messageSendParams.configuration() != null) {
            builder.setConfiguration(ToProto.messageSendConfiguration(messageSendParams.configuration()));
        }
        if (messageSendParams.metadata() != null) {
            builder.setMetadata(ToProto.struct(messageSendParams.metadata()));
        }
        return builder.build();
    }

    private <S extends AbstractStub<S>> S createStubWithMetadata(S stub, @Nullable ClientCallContext_v0_3 context,
            PayloadAndHeaders_v0_3 payloadAndHeaders) {
        A2ACallCredentials callCredentials = credentials(context);
        Metadata metadata = new Metadata();
        if (context != null && context.getHeaders() != null) {
            String extensions = context.getHeaders().get("X-A2A-Extensions");
            if (extensions != null) {
                metadata.put(EXTENSIONS_KEY, extensions);
            }
        }
        return GrpcStubMetadata.attach(stub, metadata, payloadAndHeaders.getHeaders(),
                callCredentials == null ? Set.of() : callCredentials.sdkManagedHeaderNames(), callCredentials);
    }

    private String getTaskPushNotificationConfigName(GetTaskPushNotificationConfigParams_v0_3 params) {
        return getTaskPushNotificationConfigName(params.id(), params.pushNotificationConfigId());
    }

    private String getTaskPushNotificationConfigName(String taskId, @Nullable String pushNotificationConfigId) {
        StringBuilder name = new StringBuilder();
        name.append("tasks/");
        name.append(taskId);
        if (pushNotificationConfigId != null) {
            name.append("/pushNotificationConfigs/");
            name.append(pushNotificationConfigId);
        }
        //name.append("/pushNotificationConfigs/");
        // Use taskId as default config ID if none provided
        //name.append(pushNotificationConfigId != null ? pushNotificationConfigId : taskId);
        return name.toString();
    }

    private PayloadAndHeaders_v0_3 applyInterceptors(String methodName, Object payload,
                                                     AgentCard_v0_3 agentCard, @Nullable ClientCallContext_v0_3 clientCallContext) {
        PayloadAndHeaders_v0_3 payloadAndHeaders = new PayloadAndHeaders_v0_3(payload,
                clientCallContext != null ? clientCallContext.getHeaders() : null);
        if (interceptors != null && ! interceptors.isEmpty()) {
            for (ClientCallInterceptor_v0_3 interceptor : interceptors) {
                payloadAndHeaders = interceptor.intercept(destination,
                        methodName, payloadAndHeaders.getPayload(),
                        payloadAndHeaders.getHeaders(), agentCard, clientCallContext);
            }
        }
        return payloadAndHeaders;
    }

}
