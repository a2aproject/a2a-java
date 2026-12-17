package org.a2aproject.sdk.compat03.client.transport.rest;

import static org.a2aproject.sdk.util.Assert.checkNotNullParam;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageOrBuilder;
import com.google.protobuf.util.JsonFormat;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.client.http.A2AHttpClientConfiguration;
import org.a2aproject.sdk.client.http.A2AHttpClientFactory.ClientSelection;
import org.a2aproject.sdk.client.http.A2AHttpClientFactory;
import org.a2aproject.sdk.client.http.A2AHttpResponse;
import org.a2aproject.sdk.client.http.HttpEndpoint;
import org.a2aproject.sdk.client.http.HttpStreamLifecycle;
import org.a2aproject.sdk.compat03.client.http.A2ACardResolver_v0_3;
import org.a2aproject.sdk.compat03.client.transport.rest.sse.RestSSEEventListener_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.ClientTransport_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.ClientCallContext_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.ClientCallInterceptor_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.PayloadAndHeaders_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.auth.AuthInterceptor_v0_3;
import org.a2aproject.sdk.compat03.grpc.CancelTaskRequest;
import org.a2aproject.sdk.compat03.grpc.CancelTaskRequestOrBuilder;
import org.a2aproject.sdk.compat03.grpc.CreateTaskPushNotificationConfigRequest;
import org.a2aproject.sdk.compat03.grpc.CreateTaskPushNotificationConfigRequestOrBuilder;
import org.a2aproject.sdk.compat03.grpc.DeleteTaskPushNotificationConfigRequest;
import org.a2aproject.sdk.compat03.grpc.DeleteTaskPushNotificationConfigRequestOrBuilder;
import org.a2aproject.sdk.compat03.grpc.GetAgentCardRequest;
import org.a2aproject.sdk.compat03.grpc.GetAgentCardRequestOrBuilder;
import org.a2aproject.sdk.compat03.grpc.GetTaskPushNotificationConfigRequest;
import org.a2aproject.sdk.compat03.grpc.GetTaskPushNotificationConfigRequestOrBuilder;
import org.a2aproject.sdk.compat03.grpc.GetTaskRequest;
import org.a2aproject.sdk.compat03.grpc.GetTaskRequestOrBuilder;
import org.a2aproject.sdk.compat03.grpc.ListTaskPushNotificationConfigRequest;
import org.a2aproject.sdk.compat03.grpc.ListTaskPushNotificationConfigRequestOrBuilder;
import org.a2aproject.sdk.compat03.grpc.ListTaskPushNotificationConfigResponse;
import org.a2aproject.sdk.compat03.grpc.SendMessageRequest;
import org.a2aproject.sdk.compat03.grpc.SendMessageResponse;
import org.a2aproject.sdk.compat03.grpc.Task;
import org.a2aproject.sdk.compat03.grpc.TaskPushNotificationConfig;
import org.a2aproject.sdk.compat03.grpc.TaskSubscriptionRequest;
import org.a2aproject.sdk.compat03.grpc.TaskSubscriptionRequestOrBuilder;
import org.a2aproject.sdk.compat03.grpc.utils.ProtoJsonUtils_v0_3;
import org.a2aproject.sdk.compat03.grpc.utils.ProtoUtils_v0_3;
import org.a2aproject.sdk.compat03.json.JsonProcessingException_v0_3;
import org.a2aproject.sdk.compat03.json.JsonUtil_v0_3;
import org.a2aproject.sdk.compat03.spec.A2AClientError_v0_3;
import org.a2aproject.sdk.compat03.spec.A2AClientException_v0_3;
import org.a2aproject.sdk.compat03.spec.AgentCard_v0_3;
import org.a2aproject.sdk.compat03.spec.CancelTaskRequest_v0_3;
import org.a2aproject.sdk.compat03.spec.DeleteTaskPushNotificationConfigParams_v0_3;
import org.a2aproject.sdk.compat03.spec.DeleteTaskPushNotificationConfigRequest_v0_3;
import org.a2aproject.sdk.compat03.spec.EventKind_v0_3;
import org.a2aproject.sdk.compat03.spec.GetAuthenticatedExtendedCardRequest_v0_3;
import org.a2aproject.sdk.compat03.spec.GetTaskPushNotificationConfigParams_v0_3;
import org.a2aproject.sdk.compat03.spec.GetTaskPushNotificationConfigRequest_v0_3;
import org.a2aproject.sdk.compat03.spec.GetTaskRequest_v0_3;
import org.a2aproject.sdk.compat03.spec.InvalidParamsError_v0_3;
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
import org.a2aproject.sdk.grpc.utils.ProtoJsonUtils;
import org.a2aproject.sdk.util.Assert;
import org.a2aproject.sdk.util.InterceptorPayloads;
import org.jspecify.annotations.Nullable;

public class RestTransport_v0_3 implements ClientTransport_v0_3, AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(RestTransport_v0_3.class.getName());
    private static final String PUSH_CONFIG_COLLECTION = "pushNotificationConfigs";
    private final A2AHttpClient httpClient;
    private final String agentUrl;
    private @Nullable final List<ClientCallInterceptor_v0_3> interceptors;
    private AgentCard_v0_3 agentCard;
    private boolean needsExtendedCard = false;

    private final HttpStreamLifecycle streams;

    public RestTransport_v0_3(AgentCard_v0_3 agentCard) {
        this(null, agentCard, agentCard.url(), null);
    }

    public RestTransport_v0_3(@Nullable A2AHttpClient httpClient, AgentCard_v0_3 agentCard,
                              String agentUrl, @Nullable List<ClientCallInterceptor_v0_3> interceptors) {
        this(httpClient, agentCard, agentUrl, interceptors,
                () -> A2AHttpClientFactory.createWithOwnership(A2AHttpClientConfiguration.DEFAULT));
    }

    RestTransport_v0_3(@Nullable A2AHttpClient httpClient, AgentCard_v0_3 agentCard, String agentUrl,
            @Nullable List<ClientCallInterceptor_v0_3> interceptors, Supplier<ClientSelection> defaultClientFactory) {
        this.agentUrl = HttpEndpoint.normalizeRest(agentUrl);
        var selected = httpClient == null ? defaultClientFactory.get() : new ClientSelection(httpClient, false);
        this.httpClient = selected.client();
        this.streams = new HttpStreamLifecycle(selected);
        this.agentCard = agentCard;
        this.interceptors = interceptors == null ? null : List.copyOf(interceptors);
    }

    @Override
    public EventKind_v0_3 sendMessage(MessageSendParams_v0_3 messageSendParams, @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("messageSendParams", messageSendParams);
        org.a2aproject.sdk.compat03.grpc.SendMessageRequest.Builder builder = org.a2aproject.sdk.compat03.grpc.SendMessageRequest.newBuilder(ProtoUtils_v0_3.ToProto.sendMessageRequest(messageSendParams));
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(SendMessageRequest_v0_3.METHOD, builder, agentCard, context);
        try {
            String httpResponseBody = sendPostRequest(agentUrl + "/v1/message:send", payloadAndHeaders);
            org.a2aproject.sdk.compat03.grpc.SendMessageResponse.Builder responseBuilder = org.a2aproject.sdk.compat03.grpc.SendMessageResponse.newBuilder();
            JsonFormat.parser().merge(httpResponseBody, responseBuilder);
            if (responseBuilder.hasMsg()) {
                return ProtoUtils_v0_3.FromProto.message(responseBuilder.getMsg());
            }
            if (responseBuilder.hasTask()) {
                return ProtoUtils_v0_3.FromProto.task(responseBuilder.getTask());
            }
            throw new A2AClientException_v0_3("Failed to send message, wrong response:" + httpResponseBody);
        } catch (A2AClientException_v0_3 e) {
            throw e;
        } catch (IOException | InterruptedException | JsonProcessingException_v0_3 e) {
            throw new A2AClientException_v0_3("Failed to send message: " + e, e);
        }
    }

    @Override
    public void sendMessageStreaming(MessageSendParams_v0_3 messageSendParams, Consumer<StreamingEventKind_v0_3> eventConsumer, Consumer<Throwable> errorConsumer, @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("request", messageSendParams);
        checkNotNullParam("eventConsumer", eventConsumer);
        checkNotNullParam("messageSendParams", messageSendParams);
        org.a2aproject.sdk.compat03.grpc.SendMessageRequest.Builder builder = org.a2aproject.sdk.compat03.grpc.SendMessageRequest.newBuilder(ProtoUtils_v0_3.ToProto.sendMessageRequest(messageSendParams));
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(SendStreamingMessageRequest_v0_3.METHOD,
                builder, agentCard, context);
        AtomicReference<CompletableFuture<Void>> ref = new AtomicReference<>();
        RestSSEEventListener_v0_3 sseEventListener = new RestSSEEventListener_v0_3(eventConsumer, errorConsumer);
        try {
            A2AHttpClient.PostBuilder postBuilder = createPostBuilder(agentUrl + "/v1/message:stream", payloadAndHeaders);
            CompletableFuture<Void> streamFuture = postBuilder.postAsyncSSE(
                    event -> sseEventListener.onMessage(event.data(), ref.get()),
                    throwable -> sseEventListener.onError(throwable, ref.get()),
                    () -> {
                        // Signal normal stream completion to error handler (null error means success)
                        sseEventListener.onComplete();
                    });
            streams.track(streamFuture, sseEventListener::onCancel);
            if (streamFuture != null) {
                ref.set(streamFuture);
            }
            sseEventListener.onStreamFuturePublished(streamFuture);
        } catch (IOException e) {
            throw new A2AClientException_v0_3("Failed to send streaming message request: " + e, e);
        } catch (InterruptedException e) {
            throw new A2AClientException_v0_3("Send streaming message request timed out: " + e, e);
        } catch (JsonProcessingException_v0_3 e) {
            throw new A2AClientException_v0_3("Failed to process JSON for streaming message request: " + e, e);
        }
    }

    @Override
    public Task_v0_3 getTask(TaskQueryParams_v0_3 taskQueryParams, @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("taskQueryParams", taskQueryParams);
        org.a2aproject.sdk.compat03.grpc.GetTaskRequest.Builder builder = org.a2aproject.sdk.compat03.grpc.GetTaskRequest.newBuilder();
        builder.setName(taskName(taskQueryParams.id()));
        builder.setHistoryLength(taskQueryParams.historyLength());
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(GetTaskRequest_v0_3.METHOD, builder,
                agentCard, context);
        try {
            org.a2aproject.sdk.compat03.grpc.GetTaskRequestOrBuilder effective = InterceptorPayloads.cast(payloadAndHeaders.getPayload(), org.a2aproject.sdk.compat03.grpc.GetTaskRequestOrBuilder.class);
            String url = taskUrl(effective.getName());
            if (effective.getHistoryLength() > 0) {
                url += "?historyLength=" + effective.getHistoryLength();
            }
            A2AHttpClient.GetBuilder getBuilder = httpClient.createGet().url(url);
            for (Map.Entry<String, String> entry : payloadAndHeaders.getHeaders().entrySet()) {
                getBuilder.addHeader(entry.getKey(), entry.getValue());
            }
            A2AHttpResponse response = getBuilder.get();
            if (!response.success()) {
                throw RestErrorMapper_v0_3.mapRestError(response);
            }
            String httpResponseBody = response.body();
            org.a2aproject.sdk.compat03.grpc.Task.Builder responseBuilder = org.a2aproject.sdk.compat03.grpc.Task.newBuilder();
            JsonFormat.parser().merge(httpResponseBody, responseBuilder);
            return ProtoUtils_v0_3.FromProto.task(responseBuilder);
        } catch (A2AClientException_v0_3 e) {
            throw e;
        } catch (IOException | InterruptedException e) {
            throw new A2AClientException_v0_3("Failed to get task: " + e, e);
        }
    }

    @Override
    public Task_v0_3 cancelTask(TaskIdParams_v0_3 taskIdParams, @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("taskIdParams", taskIdParams);
        org.a2aproject.sdk.compat03.grpc.CancelTaskRequest.Builder builder = org.a2aproject.sdk.compat03.grpc.CancelTaskRequest.newBuilder();
        builder.setName(taskName(taskIdParams.id()));
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(CancelTaskRequest_v0_3.METHOD, builder,
                agentCard, context);
        try {
            org.a2aproject.sdk.compat03.grpc.CancelTaskRequestOrBuilder effective = InterceptorPayloads.cast(payloadAndHeaders.getPayload(), org.a2aproject.sdk.compat03.grpc.CancelTaskRequestOrBuilder.class);
            String httpResponseBody = sendPostRequest(taskUrl(effective.getName()) + ":cancel", payloadAndHeaders);
            org.a2aproject.sdk.compat03.grpc.Task.Builder responseBuilder = org.a2aproject.sdk.compat03.grpc.Task.newBuilder();
            JsonFormat.parser().merge(httpResponseBody, responseBuilder);
            return ProtoUtils_v0_3.FromProto.task(responseBuilder);
        } catch (A2AClientException_v0_3 e) {
            throw e;
        } catch (IOException | InterruptedException | JsonProcessingException_v0_3 e) {
            throw new A2AClientException_v0_3("Failed to cancel task: " + e, e);
        }
    }

    @Override
    public TaskPushNotificationConfig_v0_3 setTaskPushNotificationConfiguration(TaskPushNotificationConfig_v0_3 request, @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("request", request);
        String parent = taskName(request.taskId());
        org.a2aproject.sdk.compat03.grpc.CreateTaskPushNotificationConfigRequest.Builder builder = org.a2aproject.sdk.compat03.grpc.CreateTaskPushNotificationConfigRequest.newBuilder();
        builder.setConfig(ProtoUtils_v0_3.ToProto.taskPushNotificationConfig(request))
                .setParent(parent);
        if (request.pushNotificationConfig().id() != null) {
            builder.setConfigId(request.pushNotificationConfig().id());
        }
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(SetTaskPushNotificationConfigRequest_v0_3.METHOD, builder, agentCard, context);
        try {
            org.a2aproject.sdk.compat03.grpc.CreateTaskPushNotificationConfigRequestOrBuilder effective = InterceptorPayloads.cast(payloadAndHeaders.getPayload(), org.a2aproject.sdk.compat03.grpc.CreateTaskPushNotificationConfigRequestOrBuilder.class);
            var wireRequest = effective instanceof org.a2aproject.sdk.compat03.grpc.CreateTaskPushNotificationConfigRequest message
                    ? message.toBuilder() : ((org.a2aproject.sdk.compat03.grpc.CreateTaskPushNotificationConfigRequest.Builder) effective).clone();
            String taskId = taskIdFromName(wireRequest.getParent());
            wireRequest.setParent(taskName(taskId));
            alignPushConfigurationName(wireRequest);
            String httpResponseBody = sendPostRequest(taskUrlFromId(taskId) + "/" + PUSH_CONFIG_COLLECTION,
                    new PayloadAndHeaders_v0_3(wireRequest.build(), payloadAndHeaders.getHeaders()));
            org.a2aproject.sdk.compat03.grpc.TaskPushNotificationConfig.Builder responseBuilder = org.a2aproject.sdk.compat03.grpc.TaskPushNotificationConfig.newBuilder();
            JsonFormat.parser().merge(httpResponseBody, responseBuilder);
            return ProtoUtils_v0_3.FromProto.taskPushNotificationConfig(responseBuilder);
        } catch (A2AClientException_v0_3 e) {
            throw e;
        } catch (IOException | InterruptedException | JsonProcessingException_v0_3 e) {
            throw new A2AClientException_v0_3("Failed to set task push notification config: " + e, e);
        }
    }

    @Override
    public TaskPushNotificationConfig_v0_3 getTaskPushNotificationConfiguration(GetTaskPushNotificationConfigParams_v0_3 request, @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("request", request);
        // When configId is not specified, use taskId as the default configId
        String configId = request.pushNotificationConfigId();
        if (configId == null || configId.isEmpty()) {
            configId = request.id();
        }
        org.a2aproject.sdk.compat03.grpc.GetTaskPushNotificationConfigRequest.Builder builder = org.a2aproject.sdk.compat03.grpc.GetTaskPushNotificationConfigRequest.newBuilder();
        builder.setName(pushNotificationConfigName(request.id(), configId));
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(GetTaskPushNotificationConfigRequest_v0_3.METHOD, builder,
                agentCard, context);
        try {
            org.a2aproject.sdk.compat03.grpc.GetTaskPushNotificationConfigRequestOrBuilder effective = InterceptorPayloads.cast(payloadAndHeaders.getPayload(), org.a2aproject.sdk.compat03.grpc.GetTaskPushNotificationConfigRequestOrBuilder.class);
            String url = configUrl(effective.getName());
            A2AHttpClient.GetBuilder getBuilder = httpClient.createGet().url(url);
            for (Map.Entry<String, String> entry : payloadAndHeaders.getHeaders().entrySet()) {
                getBuilder.addHeader(entry.getKey(), entry.getValue());
            }
            A2AHttpResponse response = getBuilder.get();
            if (!response.success()) {
                throw RestErrorMapper_v0_3.mapRestError(response);
            }
            String httpResponseBody = response.body();
            org.a2aproject.sdk.compat03.grpc.TaskPushNotificationConfig.Builder responseBuilder = org.a2aproject.sdk.compat03.grpc.TaskPushNotificationConfig.newBuilder();
            JsonFormat.parser().merge(httpResponseBody, responseBuilder);
            return ProtoUtils_v0_3.FromProto.taskPushNotificationConfig(responseBuilder);
        } catch (A2AClientException_v0_3 e) {
            throw e;
        } catch (IOException | InterruptedException e) {
            throw new A2AClientException_v0_3("Failed to get push notifications: " + e, e);
        }
    }

    @Override
    public List<TaskPushNotificationConfig_v0_3> listTaskPushNotificationConfigurations(ListTaskPushNotificationConfigParams_v0_3 request, @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("request", request);
        org.a2aproject.sdk.compat03.grpc.ListTaskPushNotificationConfigRequest.Builder builder = org.a2aproject.sdk.compat03.grpc.ListTaskPushNotificationConfigRequest.newBuilder();
        builder.setParent(taskName(request.id()));
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(ListTaskPushNotificationConfigRequest_v0_3.METHOD, builder,
                agentCard, context);
        try {
            org.a2aproject.sdk.compat03.grpc.ListTaskPushNotificationConfigRequestOrBuilder effective = InterceptorPayloads.cast(payloadAndHeaders.getPayload(), org.a2aproject.sdk.compat03.grpc.ListTaskPushNotificationConfigRequestOrBuilder.class);
            String url = taskUrl(effective.getParent()) + "/" + PUSH_CONFIG_COLLECTION;
            if (effective.getPageSize() != 0) {
                url += "?pageSize=" + effective.getPageSize();
            }
            if (!effective.getPageToken().isEmpty()) {
                url += (effective.getPageSize() != 0 ? "&" : "?") + "pageToken="
                        + URLEncoder.encode(effective.getPageToken(), StandardCharsets.UTF_8);
            }
            A2AHttpClient.GetBuilder getBuilder = httpClient.createGet().url(url);
            for (Map.Entry<String, String> entry : payloadAndHeaders.getHeaders().entrySet()) {
                getBuilder.addHeader(entry.getKey(), entry.getValue());
            }
            A2AHttpResponse response = getBuilder.get();
            if (!response.success()) {
                throw RestErrorMapper_v0_3.mapRestError(response);
            }
            String httpResponseBody = response.body();
            org.a2aproject.sdk.compat03.grpc.ListTaskPushNotificationConfigResponse.Builder responseBuilder = org.a2aproject.sdk.compat03.grpc.ListTaskPushNotificationConfigResponse.newBuilder();
            JsonFormat.parser().merge(httpResponseBody, responseBuilder);
            return ProtoUtils_v0_3.FromProto.listTaskPushNotificationConfigParams(responseBuilder);
        } catch (A2AClientException_v0_3 e) {
            throw e;
        } catch (IOException | InterruptedException e) {
            throw new A2AClientException_v0_3("Failed to list push notifications: " + e, e);
        }
    }

    @Override
    public void deleteTaskPushNotificationConfigurations(DeleteTaskPushNotificationConfigParams_v0_3 request, @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("request", request);
        org.a2aproject.sdk.compat03.grpc.DeleteTaskPushNotificationConfigRequest.Builder builder = org.a2aproject.sdk.compat03.grpc.DeleteTaskPushNotificationConfigRequest.newBuilder()
                .setName(pushNotificationConfigName(request.id(), request.pushNotificationConfigId()));
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(DeleteTaskPushNotificationConfigRequest_v0_3.METHOD, builder,
                agentCard, context);
        try {
            org.a2aproject.sdk.compat03.grpc.DeleteTaskPushNotificationConfigRequestOrBuilder effective = InterceptorPayloads.cast(payloadAndHeaders.getPayload(), org.a2aproject.sdk.compat03.grpc.DeleteTaskPushNotificationConfigRequestOrBuilder.class);
            String url = configUrl(effective.getName());
            A2AHttpClient.DeleteBuilder deleteBuilder = httpClient.createDelete().url(url);
            for (Map.Entry<String, String> entry : payloadAndHeaders.getHeaders().entrySet()) {
                deleteBuilder.addHeader(entry.getKey(), entry.getValue());
            }
            A2AHttpResponse response = deleteBuilder.delete();
            if (!response.success()) {
                throw RestErrorMapper_v0_3.mapRestError(response);
            }
        } catch (A2AClientException_v0_3 e) {
            throw e;
        } catch (IOException | InterruptedException e) {
            throw new A2AClientException_v0_3("Failed to delete push notification config: " + e, e);
        }
    }

    @Override
    public void resubscribe(TaskIdParams_v0_3 request, Consumer<StreamingEventKind_v0_3> eventConsumer,
                            Consumer<Throwable> errorConsumer, @Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        checkNotNullParam("request", request);
        org.a2aproject.sdk.compat03.grpc.TaskSubscriptionRequest.Builder builder = org.a2aproject.sdk.compat03.grpc.TaskSubscriptionRequest.newBuilder();
        builder.setName(taskName(request.id()));
        PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(TaskResubscriptionRequest_v0_3.METHOD, builder,
                agentCard, context);
        AtomicReference<CompletableFuture<Void>> ref = new AtomicReference<>();
        RestSSEEventListener_v0_3 sseEventListener = new RestSSEEventListener_v0_3(eventConsumer, errorConsumer);
        try {
            org.a2aproject.sdk.compat03.grpc.TaskSubscriptionRequestOrBuilder effective = InterceptorPayloads.cast(payloadAndHeaders.getPayload(), org.a2aproject.sdk.compat03.grpc.TaskSubscriptionRequestOrBuilder.class);
            String url = taskUrl(effective.getName()) + ":subscribe";
            A2AHttpClient.PostBuilder postBuilder = createPostBuilder(url, payloadAndHeaders);
            CompletableFuture<Void> streamFuture = postBuilder.postAsyncSSE(
                    event -> sseEventListener.onMessage(event.data(), ref.get()),
                    throwable -> sseEventListener.onError(throwable, ref.get()),
                    () -> {
                        // Signal normal stream completion to error handler (null error means success)
                        sseEventListener.onComplete();
                    });
            streams.track(streamFuture, sseEventListener::onCancel);
            if (streamFuture != null) {
                ref.set(streamFuture);
            }
            sseEventListener.onStreamFuturePublished(streamFuture);
        } catch (IOException e) {
            throw new A2AClientException_v0_3("Failed to send streaming message request: " + e, e);
        } catch (InterruptedException e) {
            throw new A2AClientException_v0_3("Send streaming message request timed out: " + e, e);
        } catch (JsonProcessingException_v0_3 e) {
            throw new A2AClientException_v0_3("Failed to process JSON for streaming message request: " + e, e);
        }
    }

    @Override
    public AgentCard_v0_3 getAgentCard(@Nullable ClientCallContext_v0_3 context) throws A2AClientException_v0_3 {
        A2ACardResolver_v0_3 resolver;
        try {
            if (agentCard == null) {
                resolver = new A2ACardResolver_v0_3(httpClient, agentUrl, null, getHttpHeaders(context));
                agentCard = resolver.getAgentCard();
                needsExtendedCard = agentCard.supportsAuthenticatedExtendedCard();
            }
            if (!needsExtendedCard) {
                return agentCard;
            }
            org.a2aproject.sdk.compat03.grpc.GetAgentCardRequestOrBuilder builder = org.a2aproject.sdk.compat03.grpc.GetAgentCardRequest.newBuilder();
            PayloadAndHeaders_v0_3 payloadAndHeaders = applyInterceptors(GetAuthenticatedExtendedCardRequest_v0_3.METHOD, builder,
                    agentCard, context);
            String url = agentUrl + String.format("/v1/card");
            A2AHttpClient.GetBuilder getBuilder = httpClient.createGet().url(url);
            for (Map.Entry<String, String> entry : payloadAndHeaders.getHeaders().entrySet()) {
                getBuilder.addHeader(entry.getKey(), entry.getValue());
            }
            A2AHttpResponse response = getBuilder.get();
            if (!response.success()) {
                throw RestErrorMapper_v0_3.mapRestError(response);
            }
            String httpResponseBody = response.body();
            agentCard = JsonUtil_v0_3.fromJson(httpResponseBody, AgentCard_v0_3.class);
            needsExtendedCard = false;
            return agentCard;
        } catch (IOException | InterruptedException | JsonProcessingException_v0_3 e) {
            throw new A2AClientException_v0_3("Failed to get authenticated extended agent card: " + e, e);
        } catch (A2AClientError_v0_3 e) {
            throw new A2AClientException_v0_3("Failed to get agent card: " + e, e);
        }
    }

    /**
     * Cancels active streams and releases the HTTP client created by this transport, if closeable.
     * Each interrupted stream receives a cancellation error through its terminal callback.
     * Subsequent close calls have no effect.
     */
    @Override
    public void close() {
        streams.close();
    }

    /** Converts a raw interceptor-visible task name into a URL with an encoded task ID. */
    private String taskUrl(String name) {
        return taskUrlFromId(taskIdFromName(name));
    }

    private String taskUrlFromId(String taskId) {
        return agentUrl + "/v1/tasks/" + pathSegment("taskId", taskId);
    }

    /** Builds a raw task resource name for interceptors; URL encoding happens when sending. */
    private static String taskName(String taskId) {
        checkResourceId("taskId", taskId);
        return "tasks/" + taskId;
    }

    private static String pushNotificationConfigName(String taskId, String configId) {
        checkResourceId("configId", configId);
        return taskName(taskId) + "/" + PUSH_CONFIG_COLLECTION + "/" + configId;
    }

    private String configUrl(String name) {
        String[] segments = configNameSegments(name);
        if (segments.length != 4) {
            throw invalidResource("Expected a push notification configuration resource name");
        }
        return taskUrlFromId(segments[1]) + "/" + PUSH_CONFIG_COLLECTION + "/" + pathSegment("configId", segments[3]);
    }

    private static void alignPushConfigurationName(org.a2aproject.sdk.compat03.grpc.CreateTaskPushNotificationConfigRequest.Builder request) {
        if (!request.hasConfig()) {
            return;
        }
        String configId = request.getConfigId();
        // The explicit configId takes precedence over the ID embedded in the name.
        if (configId.isBlank()) {
            String name = request.getConfig().getName();
            if (name.isBlank()) {
                return;
            }
            String[] segments = configNameSegments(name);
            configId = segments.length == 4 ? segments[3] : "";
        }
        String collectionName = request.getParent() + "/" + PUSH_CONFIG_COLLECTION;
        request.getConfigBuilder().setName(configId.isBlank() ? collectionName : collectionName + "/" + configId);
    }

    private static String taskIdFromName(String name) {
        String[] segments = resourceSegments(name);
        if (segments.length != 2) {
            throw invalidResource("Invalid task resource name");
        }
        return segments[1];
    }

    private static String[] configNameSegments(String name) {
        String[] segments = resourceSegments(name);
        if (segments.length < 3 || segments.length > 4 || !PUSH_CONFIG_COLLECTION.equals(segments[2])) {
            throw invalidResource("Expected a push notification configuration resource name");
        }
        return segments;
    }

    private static String[] resourceSegments(String name) {
        String relativeName = name.startsWith("/") ? name.substring(1) : name;
        String[] segments = relativeName.split("/", -1);
        if (segments.length < 2 || !"tasks".equals(segments[0])) {
            throw invalidResource("Invalid task resource name");
        }
        return segments;
    }

    private static String pathSegment(String field, String value) {
        try {
            return HttpEndpoint.pathSegment(field, value);
        } catch (IllegalArgumentException e) {
            throw invalidResource(e.getMessage() != null ? e.getMessage() : "Invalid resource identifier");
        }
    }

    private static void checkResourceId(String field, String value) {
        try {
            Assert.checkResourceId(field, value);
        } catch (IllegalArgumentException e) {
            throw invalidResource(e.getMessage() != null ? e.getMessage() : "Invalid resource identifier");
        }
    }

    private static A2AClientException_v0_3 invalidResource(String message) {
        return new A2AClientException_v0_3(message, new InvalidParamsError_v0_3(message));
    }

    private PayloadAndHeaders_v0_3 applyInterceptors(String methodName, MessageOrBuilder payload,
                                                     AgentCard_v0_3 agentCard, @Nullable ClientCallContext_v0_3 clientCallContext) {
        PayloadAndHeaders_v0_3 payloadAndHeaders = new PayloadAndHeaders_v0_3(payload, getHttpHeaders(clientCallContext));
        if (interceptors != null && !interceptors.isEmpty()) {
            for (ClientCallInterceptor_v0_3 interceptor : interceptors) {
                String destination = interceptor instanceof AuthInterceptor_v0_3 auth
                        ? auth.httpCredentialDestination(agentUrl) : agentUrl;
                payloadAndHeaders = interceptor.intercept(destination, methodName, payloadAndHeaders.getPayload(),
                        payloadAndHeaders.getHeaders(), agentCard, clientCallContext);
            }
            payloadAndHeaders = new PayloadAndHeaders_v0_3(payloadAndHeaders.getPayload(), payloadAndHeaders.getHeaders());
            for (ClientCallInterceptor_v0_3 interceptor : interceptors) {
                if (interceptor instanceof AuthInterceptor_v0_3 auth) {
                    auth.requireHttpAuthority(agentUrl, payloadAndHeaders.getHeaders());
                }
            }
        }
        return payloadAndHeaders;
    }

    private String sendPostRequest(String url, PayloadAndHeaders_v0_3 payloadAndHeaders) throws IOException, InterruptedException, JsonProcessingException_v0_3 {
        MessageOrBuilder payload = InterceptorPayloads.castNullable(payloadAndHeaders.getPayload(), MessageOrBuilder.class);
        String body = payload != null ? ProtoJsonUtils.toJson(JsonFormat.printer(), payload) : "";
        if (LOGGER.isLoggable(Level.FINE)) {
            LOGGER.fine(body);
        }
        A2AHttpClient.PostBuilder builder = buildPost(url, payloadAndHeaders, body);
        A2AHttpResponse response = builder.post();
        if (!response.success()) {
            if (LOGGER.isLoggable(Level.FINE)) {
                LOGGER.fine("Error on POST processing " + body);
            }
            throw RestErrorMapper_v0_3.mapRestError(response);
        }
        return response.body();
    }

    private A2AHttpClient.PostBuilder createPostBuilder(String url, PayloadAndHeaders_v0_3 payloadAndHeaders) throws JsonProcessingException_v0_3, InvalidProtocolBufferException {
        String body = ProtoJsonUtils_v0_3.toJson(JsonFormat.printer(), InterceptorPayloads.castNullable(payloadAndHeaders.getPayload(), MessageOrBuilder.class));
        if (LOGGER.isLoggable(Level.FINE)) {
            LOGGER.fine(body);
        }
        return buildPost(url, payloadAndHeaders, body);
    }

    private A2AHttpClient.PostBuilder buildPost(String url, PayloadAndHeaders_v0_3 payloadAndHeaders, String body) throws JsonProcessingException_v0_3 {
        A2AHttpClient.PostBuilder postBuilder = httpClient.createPost()
                .url(url)
                .addHeader("Content-Type", "application/json")
                .body(body);

        for (Map.Entry<String, String> entry : payloadAndHeaders.getHeaders().entrySet()) {
            postBuilder.addHeader(entry.getKey(), entry.getValue());
        }
        return postBuilder;
    }

    private Map<String, String> getHttpHeaders(@Nullable ClientCallContext_v0_3 context) {
        return context != null ? context.getHeaders() : Collections.emptyMap();
    }
}
