package org.a2aproject.sdk.client.transport.grpc;

import static org.a2aproject.sdk.spec.A2AMethods.CANCEL_TASK_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.GET_EXTENDED_AGENT_CARD_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.GET_TASK_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.LIST_TASK_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.SEND_MESSAGE_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.SEND_STREAMING_MESSAGE_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.SUBSCRIBE_TO_TASK_METHOD;
import static org.a2aproject.sdk.util.Assert.checkNotNullParam;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.a2aproject.sdk.client.transport.grpc.binding.GrpcTargetBinding;
import org.a2aproject.sdk.client.transport.grpc.internal.A2ACallCredentials;
import org.a2aproject.sdk.client.transport.grpc.internal.GrpcStubMetadata;
import org.a2aproject.sdk.client.transport.spi.ClientTransport;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientRequestInterceptors;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientRequestInterceptors.RoutedRequest;
import org.a2aproject.sdk.client.transport.spi.interceptors.auth.AuthInterceptor;
import org.a2aproject.sdk.common.A2AHeaders;
import org.a2aproject.sdk.grpc.A2AServiceGrpc;
import org.a2aproject.sdk.grpc.A2AServiceGrpc.A2AServiceBlockingV2Stub;
import org.a2aproject.sdk.grpc.A2AServiceGrpc.A2AServiceStub;
import org.a2aproject.sdk.grpc.GetExtendedAgentCardRequest;
import org.a2aproject.sdk.grpc.utils.ProtoUtils.FromProto;
import org.a2aproject.sdk.grpc.utils.ProtoUtils.ToProto;
import org.a2aproject.sdk.grpc.utils.RequestTenant;
import org.a2aproject.sdk.jsonrpc.common.wrappers.ListTasksResult;
import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.CancelTaskParams;
import org.a2aproject.sdk.spec.DeleteTaskPushNotificationConfigParams;
import org.a2aproject.sdk.spec.EventKind;
import org.a2aproject.sdk.spec.GetExtendedAgentCardParams;
import org.a2aproject.sdk.spec.GetTaskPushNotificationConfigParams;
import org.a2aproject.sdk.spec.ListTaskPushNotificationConfigsParams;
import org.a2aproject.sdk.spec.ListTaskPushNotificationConfigsResult;
import org.a2aproject.sdk.spec.ListTasksParams;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.SecurityRequirement;
import org.a2aproject.sdk.spec.StreamingEventKind;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskIdParams;
import org.a2aproject.sdk.spec.TaskPushNotificationConfig;
import org.a2aproject.sdk.spec.TaskQueryParams;
import org.a2aproject.sdk.spec.util.Utils;
import org.a2aproject.sdk.util.InterceptorPayloads;
import com.google.protobuf.Message;
import com.google.protobuf.Timestamp;
import io.grpc.Channel;
import io.grpc.Metadata;
import io.grpc.StatusException;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.AbstractStub;
import io.grpc.stub.StreamObserver;
import org.jspecify.annotations.Nullable;

public class GrpcTransport implements ClientTransport {

    private static final Metadata.Key<String> EXTENSIONS_KEY = Metadata.Key.of(
            A2AHeaders.A2A_EXTENSIONS.toLowerCase(),
            Metadata.ASCII_STRING_MARSHALLER);
    private static final Metadata.Key<String> VERSION_KEY = Metadata.Key.of(
            A2AHeaders.A2A_VERSION.toLowerCase(),
            Metadata.ASCII_STRING_MARSHALLER);
    private final A2AServiceBlockingV2Stub blockingStub;
    private final A2AServiceStub asyncStub;
    private final @Nullable List<ClientCallInterceptor> interceptors;
    private final AgentCard agentCard;
    private final String agentTenant;
    private final @Nullable String destination;
    private final @Nullable GrpcTargetBinding targetBinding;
    private final boolean allowInsecureAuthentication;
    private final @Nullable AuthInterceptor authentication;
    private final AtomicBoolean warnedAboutUnsatisfiedRequirements = new AtomicBoolean();
    private final GrpcStreamLifecycle streams = new GrpcStreamLifecycle();

    public GrpcTransport(Channel channel, AgentCard agentCard) {
        this(channel, agentCard, "", null);
    }

    public GrpcTransport(Channel channel, AgentCard agentCard, @Nullable String agentTenant, @Nullable List<ClientCallInterceptor> interceptors) {
        this(channel, null, agentCard, agentTenant, interceptors, false);
    }

    /** Use SDK credentials over a secure bound channel.
     * @param binding trusted channel and recipient
     * @param agentCard agent card
     * @param agentTenant default tenant, if present
     * @param interceptors request interceptors, if present
     * @return the configured transport
     */
    public static GrpcTransport withBinding(GrpcTargetBinding binding, AgentCard agentCard, @Nullable String agentTenant,
            @Nullable List<ClientCallInterceptor> interceptors) {
        return new GrpcTransport(binding.channel(), binding, agentCard, agentTenant, interceptors, false);
    }

    /** Allow SDK credentials over an insecure bound channel in controlled environments.
     * @param binding trusted channel and recipient
     * @param agentCard agent card
     * @param agentTenant default tenant, if present
     * @param interceptors request interceptors, if present
     * @return the configured transport
     */
    public static GrpcTransport withInsecureBinding(GrpcTargetBinding binding, AgentCard agentCard, @Nullable String agentTenant,
            @Nullable List<ClientCallInterceptor> interceptors) {
        return new GrpcTransport(binding.channel(), binding, agentCard, agentTenant, interceptors, true);
    }

    private GrpcTransport(Channel channel, @Nullable GrpcTargetBinding binding, AgentCard agentCard, @Nullable String agentTenant,
            @Nullable List<ClientCallInterceptor> interceptors, boolean allowInsecureAuthentication) {
        this(channel, binding, agentCard, agentTenant, interceptors,
                allowInsecureAuthentication, binding == null ? (channel == null ? null : channel.authority()) : binding.trustedRecipient());
    }

    private GrpcTransport(Channel channel, @Nullable GrpcTargetBinding binding, AgentCard agentCard, @Nullable String agentTenant,
            @Nullable List<ClientCallInterceptor> interceptors, boolean allowInsecureAuthentication,
            @Nullable String destination) {
        checkNotNullParam("channel", channel);
        checkNotNullParam("agentCard", agentCard);
        this.destination = destination;
        this.asyncStub = A2AServiceGrpc.newStub(channel);
        this.blockingStub = A2AServiceGrpc.newBlockingV2Stub(channel);
        this.agentCard = agentCard;
        this.agentTenant = Utils.defaultIfNull(Utils.canonicalizeTenant(agentTenant), "");
        this.targetBinding = binding;
        this.allowInsecureAuthentication = allowInsecureAuthentication;
        List<AuthInterceptor> auth = interceptors == null ? List.of() : interceptors.stream()
                .filter(AuthInterceptor.class::isInstance).map(AuthInterceptor.class::cast).toList();
        if (binding == null && !auth.isEmpty()) {
            throw new IllegalArgumentException("gRPC authentication requires a trusted channel binding");
        }
        if (auth.size() > 1) {
            throw new IllegalArgumentException("Only one gRPC AuthInterceptor is supported");
        }
        this.authentication = auth.isEmpty() ? null : auth.get(0);
        this.interceptors = interceptors == null ? null : interceptors.stream()
                .filter(interceptor -> !(interceptor instanceof AuthInterceptor)).toList();
    }

    private @Nullable A2ACallCredentials credentials(@Nullable ClientCallContext context, @Nullable String tenant) {
        List<SecurityRequirement> requirements = agentCard.securityRequirements();
        if (authentication == null || targetBinding == null || requirements == null || requirements.isEmpty()) {
            return null;
        }
        boolean anonymousAllowed = requirements.stream()
                .anyMatch(requirement -> requirement != null && requirement.schemes().isEmpty());
        ClientCallContext snapshot = context == null ? null
                : new ClientCallContext(A2ACallCredentials.snapshotSessionState(context.getState()), Map.of());
        return new A2ACallCredentials(targetBinding, allowInsecureAuthentication, anonymousAllowed,
                authentication.sdkManagedHeaderNames(agentCard, snapshot, tenant),
                recipient -> authentication.resolveCredentials(recipient, tenant, agentCard, snapshot),
                warnedAboutUnsatisfiedRequirements);
    }

    @Override
    public EventKind sendMessage(MessageSendParams request, @Nullable ClientCallContext context) throws A2AClientException {
        checkNotNullParam("request", request);
        org.a2aproject.sdk.grpc.SendMessageRequest sendMessageRequest = ToProto.sendMessageRequest(request);
        RoutedRequest call = applyInterceptors(SEND_MESSAGE_METHOD, sendMessageRequest,
                request.tenant(), context);

        try {
            A2AServiceBlockingV2Stub stubWithMetadata = createStubWithMetadata(blockingStub, context, call);
            org.a2aproject.sdk.grpc.SendMessageResponse response = stubWithMetadata.sendMessage(
                    InterceptorPayloads.buildAndCast(call.payloadAndHeaders().getPayload(), org.a2aproject.sdk.grpc.SendMessageRequest.class, Message.Builder.class, Message.Builder::build));
            if (response.hasMessage()) {
                return FromProto.message(response.getMessage());
            } else if (response.hasTask()) {
                return FromProto.task(response.getTask());
            } else {
                throw new A2AClientException("Server response did not contain a message or task");
            }
        } catch (StatusRuntimeException | StatusException e) {
            throw GrpcErrorMapper.mapGrpcError(e, "Failed to send message: ");
        }
    }

    @Override
    public void sendMessageStreaming(MessageSendParams request, Consumer<StreamingEventKind> eventConsumer,
            Consumer<Throwable> errorConsumer, @Nullable ClientCallContext context) throws A2AClientException {
        checkNotNullParam("request", request);
        checkNotNullParam("eventConsumer", eventConsumer);
        org.a2aproject.sdk.grpc.SendMessageRequest grpcRequest = ToProto.sendMessageRequest(request);
        RoutedRequest call = applyInterceptors(SEND_STREAMING_MESSAGE_METHOD,
                grpcRequest, request.tenant(), context);
        StreamObserver<org.a2aproject.sdk.grpc.StreamResponse> streamObserver = new EventStreamObserver(eventConsumer, errorConsumer);

        try {
            A2AServiceStub stubWithMetadata = createStubWithMetadata(asyncStub, context, call);
            org.a2aproject.sdk.grpc.SendMessageRequest effective =
                    InterceptorPayloads.buildAndCast(call.payloadAndHeaders().getPayload(), org.a2aproject.sdk.grpc.SendMessageRequest.class, Message.Builder.class, Message.Builder::build);
            streams.start(streamObserver, observer -> stubWithMetadata.sendStreamingMessage(effective, observer));
        } catch (StatusRuntimeException e) {
            throw GrpcErrorMapper.mapGrpcError(e, "Failed to send streaming message request: ");
        }
    }

    @Override
    public Task getTask(TaskQueryParams request, @Nullable ClientCallContext context) throws A2AClientException {
        checkNotNullParam("request", request);
        org.a2aproject.sdk.grpc.GetTaskRequest.Builder requestBuilder = org.a2aproject.sdk.grpc.GetTaskRequest.newBuilder();
        requestBuilder.setId(request.id());
        if (request.historyLength() != null) {
            requestBuilder.setHistoryLength(request.historyLength());
        }
        org.a2aproject.sdk.grpc.GetTaskRequest getTaskRequest = requestBuilder.build();
        RoutedRequest call = applyInterceptors(GET_TASK_METHOD, getTaskRequest,
                request.tenant(), context);

        try {
            A2AServiceBlockingV2Stub stubWithMetadata = createStubWithMetadata(blockingStub, context, call);
            return FromProto.task(stubWithMetadata.getTask(
                    InterceptorPayloads.buildAndCast(call.payloadAndHeaders().getPayload(), org.a2aproject.sdk.grpc.GetTaskRequest.class, Message.Builder.class, Message.Builder::build)));
        } catch (StatusRuntimeException | StatusException e) {
            throw GrpcErrorMapper.mapGrpcError(e, "Failed to get task: ");
        }
    }

    @Override
    public Task cancelTask(CancelTaskParams request, @Nullable ClientCallContext context) throws A2AClientException {
        checkNotNullParam("request", request);

        org.a2aproject.sdk.grpc.CancelTaskRequest cancelTaskRequest = org.a2aproject.sdk.grpc.CancelTaskRequest.newBuilder()
                .setId(request.id())
                .build();
        RoutedRequest call = applyInterceptors(CANCEL_TASK_METHOD, cancelTaskRequest, request.tenant(), context);

        try {
            A2AServiceBlockingV2Stub stubWithMetadata = createStubWithMetadata(blockingStub, context, call);
            return FromProto.task(stubWithMetadata.cancelTask(
                    InterceptorPayloads.buildAndCast(call.payloadAndHeaders().getPayload(), org.a2aproject.sdk.grpc.CancelTaskRequest.class, Message.Builder.class, Message.Builder::build)));
        } catch (StatusRuntimeException | StatusException e) {
            throw GrpcErrorMapper.mapGrpcError(e, "Failed to cancel task: ");
        }
    }

    @Override
    public ListTasksResult listTasks(ListTasksParams request, @Nullable ClientCallContext context) throws A2AClientException {
        checkNotNullParam("request", request);

        org.a2aproject.sdk.grpc.ListTasksRequest.Builder requestBuilder = org.a2aproject.sdk.grpc.ListTasksRequest.newBuilder();
        if (request.contextId() != null) {
            requestBuilder.setContextId(request.contextId());
        }
        if (request.status() != null) {
            requestBuilder.setStatus(ToProto.taskState(request.status()));
        }
        if (request.pageSize() != null) {
            requestBuilder.setPageSize(request.pageSize());
        }
        if (request.pageToken() != null) {
            requestBuilder.setPageToken(request.pageToken());
        }
        if (request.historyLength() != null) {
            requestBuilder.setHistoryLength(request.historyLength());
        }
        if (request.statusTimestampAfter() != null) {
            requestBuilder.setStatusTimestampAfter(
                    Timestamp.newBuilder()
                            .setSeconds(request.statusTimestampAfter().getEpochSecond())
                            .setNanos(request.statusTimestampAfter().getNano())
                            .build());
        }
        if (request.includeArtifacts() != null) {
            requestBuilder.setIncludeArtifacts(request.includeArtifacts());
        }
        org.a2aproject.sdk.grpc.ListTasksRequest listTasksRequest = requestBuilder.build();
        RoutedRequest call = applyInterceptors(LIST_TASK_METHOD, listTasksRequest, request.tenant(), context);

        try {
            A2AServiceBlockingV2Stub stubWithMetadata = createStubWithMetadata(blockingStub, context, call);
            org.a2aproject.sdk.grpc.ListTasksResponse grpcResponse = stubWithMetadata.listTasks(
                    InterceptorPayloads.buildAndCast(call.payloadAndHeaders().getPayload(), org.a2aproject.sdk.grpc.ListTasksRequest.class, Message.Builder.class, Message.Builder::build));

            return new ListTasksResult(
                    grpcResponse.getTasksList().stream()
                            .map(FromProto::task)
                            .collect(Collectors.toList()),
                    grpcResponse.getTotalSize(),
                    grpcResponse.getTasksCount(),
                    grpcResponse.getNextPageToken().isEmpty() ? null : grpcResponse.getNextPageToken()
            );
        } catch (StatusRuntimeException | StatusException e) {
            throw GrpcErrorMapper.mapGrpcError(e, "Failed to list tasks: ");
        }
    }

    @Override
    public TaskPushNotificationConfig createTaskPushNotificationConfiguration(TaskPushNotificationConfig request,
            @Nullable ClientCallContext context) throws A2AClientException {
        checkNotNullParam("request", request);

        org.a2aproject.sdk.grpc.TaskPushNotificationConfig grpcRequest = ToProto.taskPushNotificationConfig(request);
        RoutedRequest call = applyInterceptors(SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, grpcRequest, request.tenant(), context);

        try {
            A2AServiceBlockingV2Stub stubWithMetadata = createStubWithMetadata(blockingStub, context, call);
            return FromProto.taskPushNotificationConfig(stubWithMetadata.createTaskPushNotificationConfig(
                    InterceptorPayloads.buildAndCast(call.payloadAndHeaders().getPayload(), org.a2aproject.sdk.grpc.TaskPushNotificationConfig.class, Message.Builder.class, Message.Builder::build)));
        } catch (StatusRuntimeException | StatusException e) {
            throw GrpcErrorMapper.mapGrpcError(e, "Failed to create task push notification config: ");
        }
    }

    @Override
    public TaskPushNotificationConfig getTaskPushNotificationConfiguration(GetTaskPushNotificationConfigParams request,
            @Nullable ClientCallContext context) throws A2AClientException {
        checkNotNullParam("request", request);
        checkNotNullParam("taskId", request.taskId());
        String configId = request.id();

        org.a2aproject.sdk.grpc.GetTaskPushNotificationConfigRequest grpcRequest = org.a2aproject.sdk.grpc.GetTaskPushNotificationConfigRequest.newBuilder()
                .setTaskId(request.taskId())
                .setId(configId == null ? "" : configId)
                .build();
        RoutedRequest call = applyInterceptors(GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, grpcRequest, request.tenant(), context);

        try {
            A2AServiceBlockingV2Stub stubWithMetadata = createStubWithMetadata(blockingStub, context, call);
            return FromProto.taskPushNotificationConfig(stubWithMetadata.getTaskPushNotificationConfig(
                    InterceptorPayloads.buildAndCast(call.payloadAndHeaders().getPayload(), org.a2aproject.sdk.grpc.GetTaskPushNotificationConfigRequest.class, Message.Builder.class, Message.Builder::build)));
        } catch (StatusRuntimeException | StatusException e) {
            throw GrpcErrorMapper.mapGrpcError(e, "Failed to get task push notification config: ");
        }
    }

    @Override
    public ListTaskPushNotificationConfigsResult listTaskPushNotificationConfigurations(
            ListTaskPushNotificationConfigsParams request,
            @Nullable ClientCallContext context) throws A2AClientException {
        checkNotNullParam("request", request);

        org.a2aproject.sdk.grpc.ListTaskPushNotificationConfigsRequest grpcRequest = org.a2aproject.sdk.grpc.ListTaskPushNotificationConfigsRequest.newBuilder()
                .setTaskId(request.id())
                .setPageSize(request.pageSize())
                .setPageToken(request.pageToken())
                .build();
        RoutedRequest call = applyInterceptors(LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
                grpcRequest, request.tenant(), context);

        try {
            A2AServiceBlockingV2Stub stubWithMetadata = createStubWithMetadata(blockingStub, context, call);
            org.a2aproject.sdk.grpc.ListTaskPushNotificationConfigsResponse grpcResponse = stubWithMetadata.listTaskPushNotificationConfigs(
                    InterceptorPayloads.buildAndCast(call.payloadAndHeaders().getPayload(), org.a2aproject.sdk.grpc.ListTaskPushNotificationConfigsRequest.class, Message.Builder.class, Message.Builder::build));
            return FromProto.listTaskPushNotificationConfigsResult(grpcResponse);
        } catch (StatusRuntimeException | StatusException e) {
            throw GrpcErrorMapper.mapGrpcError(e, "Failed to list task push notification configs: ");
        }
    }

    @Override
    public void deleteTaskPushNotificationConfigurations(DeleteTaskPushNotificationConfigParams request,
            @Nullable ClientCallContext context) throws A2AClientException {
        checkNotNullParam("request", request);

        org.a2aproject.sdk.grpc.DeleteTaskPushNotificationConfigRequest grpcRequest = org.a2aproject.sdk.grpc.DeleteTaskPushNotificationConfigRequest.newBuilder()
                .setTaskId(request.taskId())
                .setId(request.id())
                .build();
        RoutedRequest call = applyInterceptors(DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, grpcRequest, request.tenant(), context);

        try {
            A2AServiceBlockingV2Stub stubWithMetadata = createStubWithMetadata(blockingStub, context, call);
            stubWithMetadata.deleteTaskPushNotificationConfig(
                    InterceptorPayloads.buildAndCast(call.payloadAndHeaders().getPayload(), org.a2aproject.sdk.grpc.DeleteTaskPushNotificationConfigRequest.class, Message.Builder.class, Message.Builder::build));
        } catch (StatusRuntimeException | StatusException e) {
            throw GrpcErrorMapper.mapGrpcError(e, "Failed to delete task push notification config: ");
        }
    }

    @Override
    public void subscribeToTask(TaskIdParams request, Consumer<StreamingEventKind> eventConsumer,
            Consumer<Throwable> errorConsumer, @Nullable ClientCallContext context) throws A2AClientException {
        checkNotNullParam("request", request);
        checkNotNullParam("eventConsumer", eventConsumer);

        org.a2aproject.sdk.grpc.SubscribeToTaskRequest grpcRequest = org.a2aproject.sdk.grpc.SubscribeToTaskRequest.newBuilder()
                .setId(request.id())
                .build();
        RoutedRequest call = applyInterceptors(SUBSCRIBE_TO_TASK_METHOD, grpcRequest, request.tenant(), context);

        StreamObserver<org.a2aproject.sdk.grpc.StreamResponse> streamObserver = new EventStreamObserver(eventConsumer, errorConsumer);

        try {
            A2AServiceStub stubWithMetadata = createStubWithMetadata(asyncStub, context, call);
            org.a2aproject.sdk.grpc.SubscribeToTaskRequest effective =
                    InterceptorPayloads.buildAndCast(call.payloadAndHeaders().getPayload(), org.a2aproject.sdk.grpc.SubscribeToTaskRequest.class, Message.Builder.class, Message.Builder::build);
            streams.start(streamObserver, observer -> stubWithMetadata.subscribeToTask(effective, observer));
        } catch (StatusRuntimeException e) {
            throw GrpcErrorMapper.mapGrpcError(e, "Failed to subscribe to task: ");
        }
    }

    @Override
    public AgentCard getExtendedAgentCard(GetExtendedAgentCardParams params, @Nullable ClientCallContext context) throws A2AClientException {
        GetExtendedAgentCardRequest request = GetExtendedAgentCardRequest.newBuilder()
                .build();
        RoutedRequest call = applyInterceptors(GET_EXTENDED_AGENT_CARD_METHOD, request, params.tenant(), context);

        try {
            A2AServiceBlockingV2Stub stubWithMetadata = createStubWithMetadata(blockingStub, context, call);
            org.a2aproject.sdk.grpc.AgentCard response = stubWithMetadata.getExtendedAgentCard(
                    InterceptorPayloads.buildAndCast(call.payloadAndHeaders().getPayload(), GetExtendedAgentCardRequest.class, Message.Builder.class, Message.Builder::build));

            return FromProto.agentCard(response);
        } catch (StatusRuntimeException | StatusException e) {
            throw GrpcErrorMapper.mapGrpcError(e, "Failed to get extended agent card: ");
        }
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

    private <S extends AbstractStub<S>> S createStubWithMetadata(S stub, @Nullable ClientCallContext context,
            RoutedRequest call) {
        A2ACallCredentials callCredentials = credentials(context, call.tenant());
        Metadata metadata = new Metadata();
        metadata.put(VERSION_KEY, AgentInterface.CURRENT_PROTOCOL_VERSION);
        if (context != null && context.getHeaders() != null) {
            for (Map.Entry<String, String> header : context.getHeaders().entrySet()) {
                String value = header.getValue();
                if (value != null) {
                    if (A2AHeaders.A2A_VERSION.equalsIgnoreCase(header.getKey())) {
                        metadata.put(VERSION_KEY, value);
                    } else if (A2AHeaders.A2A_EXTENSIONS.equalsIgnoreCase(header.getKey())) {
                        metadata.put(EXTENSIONS_KEY, value);
                    }
                }
            }
        }
        return GrpcStubMetadata.attach(stub, metadata, call.payloadAndHeaders().getHeaders(),
                callCredentials == null ? Set.of() : callCredentials.sdkManagedHeaderNames(), callCredentials);
    }

    private RoutedRequest applyInterceptors(String methodName, Message payload, @Nullable String requestTenant, @Nullable ClientCallContext context) {
        return ClientRequestInterceptors.apply(ClientRequestInterceptors.Request.builder(methodName, payload.toBuilder(),
                RequestTenant::setOnBuilder, RequestTenant::canonicalizeUnchanged)
                .interceptors(interceptors).destination(destination).requestTenant(requestTenant).defaultTenant(agentTenant)
                .headers(context == null ? null : context.getHeaders()).agentCard(agentCard).context(context).build());
    }

}
