package org.a2aproject.sdk.extras.opentelemetry.client;

import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_KIND;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_NOTIFICATION_SUBSCRIPTION;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_OPERATION_REQUEST;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_OPERATION_RESPONSE;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_TASK_REQUEST;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_TASK_RESPONSE;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_TASK_STREAM_END;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_TASK_SUBSCRIPTION;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_KIND_COMPLETE;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_KIND_CREATED;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_KIND_DELETED;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_KIND_ERROR;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_KIND_REQUESTED;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_KIND_SUCCESS;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_LOG_DIRECTION_INBOUND;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_LOG_DIRECTION_OUTBOUND;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_METHOD_NAME;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.ERROR_TYPE;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.EXTRACT_REQUEST_SYS_PROPERTY;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.EXTRACT_RESPONSE_SYS_PROPERTY;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_CLIENT_OPERATION_DURATION;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_CONFIG_ID;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_CONTEXT_ID;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_EXTENSIONS;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_MESSAGE_ID;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_OPERATION_NAME;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_PARTS_NUMBER;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_REQUEST;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_RESPONSE;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_ROLE;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_STREAMING_EVENT;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_TASK_ID;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.STREAMING_END_SUFFIX;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.STREAMING_EVENT_SUFFIX;

import io.opentelemetry.api.metrics.DoubleHistogram;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanBuilder;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.a2aproject.sdk.client.transport.spi.ClientTransport;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.extras.opentelemetry.A2ASpanAttributes;
import org.a2aproject.sdk.extras.opentelemetry.A2AStreamAttributes;
import org.a2aproject.sdk.extras.opentelemetry.ProtocolEventKind;
import org.a2aproject.sdk.extras.opentelemetry.ProtocolLogEmitter;
import org.a2aproject.sdk.extras.opentelemetry.StreamingEventAttributes;
import org.a2aproject.sdk.jsonrpc.common.wrappers.ListTasksResult;
import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.spec.A2AMethods;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.CancelTaskParams;
import org.a2aproject.sdk.spec.DeleteTaskPushNotificationConfigParams;
import org.a2aproject.sdk.spec.EventKind;
import org.a2aproject.sdk.spec.GetExtendedAgentCardParams;
import org.a2aproject.sdk.spec.GetTaskPushNotificationConfigParams;
import org.a2aproject.sdk.spec.ListTaskPushNotificationConfigsParams;
import org.a2aproject.sdk.spec.ListTaskPushNotificationConfigsResult;
import org.a2aproject.sdk.spec.ListTasksParams;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.StreamingEventKind;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskIdParams;
import org.a2aproject.sdk.spec.TaskPushNotificationConfig;
import org.a2aproject.sdk.spec.TaskQueryParams;
import org.jspecify.annotations.Nullable;

public class OpenTelemetryClientTransport implements ClientTransport {

    private final Tracer tracer;
    private final ClientTransport delegate;
    @Nullable private final DoubleHistogram operationDurationHistogram;
    @Nullable private final ProtocolLogEmitter protocolLogEmitter;

    public OpenTelemetryClientTransport(ClientTransport delegate, Tracer tracer) {
        this(delegate, tracer, null);
    }

    /**
     * @param meter optional meter for recording {@code gen_ai.client.operation.duration}; null disables metrics
     */
    public OpenTelemetryClientTransport(ClientTransport delegate, Tracer tracer, @Nullable Meter meter) {
        this(delegate, tracer, meter, null);
    }

    /**
     * Creates an instrumented transport with optional metrics and protocol logging.
     *
     * @param delegate transport to instrument
     * @param tracer tracer used for client spans
     * @param meter optional meter for operation duration metrics
     * @param protocolLogEmitter optional protocol log emitter
     */
    public OpenTelemetryClientTransport(ClientTransport delegate, Tracer tracer, @Nullable Meter meter,
            @Nullable ProtocolLogEmitter protocolLogEmitter) {
        this.delegate = delegate;
        this.tracer = tracer;
        this.protocolLogEmitter = protocolLogEmitter;
        this.operationDurationHistogram = meter == null ? null
                : meter.histogramBuilder(GENAI_CLIENT_OPERATION_DURATION)
                        .setUnit("s")
                        .setDescription("Duration of A2A client operations")
                        .build();
    }

    private boolean extractRequest() {
        return Boolean.getBoolean(EXTRACT_REQUEST_SYS_PROPERTY);
    }

    private boolean extractResponse() {
        return Boolean.getBoolean(EXTRACT_RESPONSE_SYS_PROPERTY);
    }

    @Override
    public EventKind sendMessage(MessageSendParams request, @Nullable ClientCallContext context) throws A2AClientException {
        ClientCallContext clientContext = createContext(context);
        long startNanos = System.nanoTime();
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.SEND_MESSAGE_METHOD).setSpanKind(SpanKind.CLIENT);
        spanBuilder.setAttribute(GENAI_OPERATION_NAME, A2AMethods.SEND_MESSAGE_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.SEND_MESSAGE_METHOD);
        if (request.message() != null) {
            if (request.message().taskId() != null) {
                spanBuilder.setAttribute(GENAI_TASK_ID, request.message().taskId());
            }
            if (request.message().contextId() != null) {
                spanBuilder.setAttribute(GENAI_CONTEXT_ID, request.message().contextId());
            }
            if (request.message().messageId() != null) {
                spanBuilder.setAttribute(GENAI_MESSAGE_ID, request.message().messageId());
            }
            if (request.message().role() != null) {
                spanBuilder.setAttribute(GENAI_ROLE, request.message().role().name());
            }
            if (request.message().extensions() != null && !request.message().extensions().isEmpty()) {
                spanBuilder.setAttribute(GENAI_EXTENSIONS, String.join(",", request.message().extensions()));
            }
            spanBuilder.setAttribute(GENAI_PARTS_NUMBER, request.message().parts().size());
        }
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, request.toString());
        }
        A2ASpanAttributes.request(spanBuilder, request, true);
        Span span = spanBuilder.startSpan();
        boolean success = false;
        try (Scope scope = span.makeCurrent()) {
            logProtocolEvent(A2A_EVENT_TASK_REQUEST, A2AMethods.SEND_MESSAGE_METHOD,
                    A2A_LOG_DIRECTION_OUTBOUND, null, request);
            EventKind result = delegate.sendMessage(request, clientContext);
            A2ASpanAttributes.response(span, request, result);
            if (result != null && protocolLogEmitter != null) {
                protocolLogEmitter.emitResponse(A2A_EVENT_TASK_RESPONSE, A2AMethods.SEND_MESSAGE_METHOD,
                        A2A_LOG_DIRECTION_INBOUND, result);
            }
            if (result != null && extractResponse()) {
                span.setAttribute(GENAI_RESPONSE, result.toString());
            }
            success = true;
            return result;
        } catch (Exception ex) {
            A2ASpanAttributes.response(span, request, null);
            recordProtocolFailure(span, A2A_EVENT_TASK_RESPONSE, A2AMethods.SEND_MESSAGE_METHOD, request, ex);
            throw ex;
        } finally {
            span.end();
            recordOperationDuration(startNanos, A2AMethods.SEND_MESSAGE_METHOD, success);
        }
    }

    @Override
    public void sendMessageStreaming(MessageSendParams request, Consumer<StreamingEventKind> eventConsumer,
            Consumer<Throwable> errorConsumer, @Nullable ClientCallContext context) throws A2AClientException {
        ClientCallContext clientContext = createContext(context);
        long startNanos = System.nanoTime();
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.SEND_STREAMING_MESSAGE_METHOD).setSpanKind(SpanKind.CLIENT);
        spanBuilder.setAttribute(GENAI_OPERATION_NAME, A2AMethods.SEND_STREAMING_MESSAGE_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.SEND_STREAMING_MESSAGE_METHOD);
        if (request.message() != null) {
            if (request.message().taskId() != null) {
                spanBuilder.setAttribute(GENAI_TASK_ID, request.message().taskId());
            }
            if (request.message().contextId() != null) {
                spanBuilder.setAttribute(GENAI_CONTEXT_ID, request.message().contextId());
            }
            if (request.message().messageId() != null) {
                spanBuilder.setAttribute(GENAI_MESSAGE_ID, request.message().messageId());
            }
            if (request.message().role() != null) {
                spanBuilder.setAttribute(GENAI_ROLE, request.message().role().name());
            }
            if (request.message().extensions() != null && !request.message().extensions().isEmpty()) {
                spanBuilder.setAttribute(GENAI_EXTENSIONS, String.join(",", request.message().extensions()));
            }
            spanBuilder.setAttribute(GENAI_PARTS_NUMBER, request.message().parts().size());
        }
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, request.toString());
        }
        AtomicBoolean terminated = new AtomicBoolean(false);
        A2AStreamAttributes streamAttributes = new A2AStreamAttributes(request);
        A2ASpanAttributes.request(spanBuilder, request, true);
        Span span = spanBuilder.startSpan();
        try (Scope scope = span.makeCurrent()) {
            logProtocolEvent(A2A_EVENT_TASK_REQUEST, A2AMethods.SEND_STREAMING_MESSAGE_METHOD,
                    A2A_LOG_DIRECTION_OUTBOUND, null, request);
            Context streamingContext = Context.current();
            delegate.sendMessageStreaming(
                    request,
                    new OpenTelemetryEventConsumer(A2AMethods.SEND_STREAMING_MESSAGE_METHOD + STREAMING_EVENT_SUFFIX,
                            eventConsumer, tracer, streamingContext, span.getSpanContext(), streamAttributes, protocolLogEmitter,
                            A2AMethods.SEND_STREAMING_MESSAGE_METHOD),
                    new OpenTelemetryTerminalConsumer(errorConsumer,
                            new TerminalConsumerConfig(A2AMethods.SEND_STREAMING_MESSAGE_METHOD + STREAMING_END_SUFFIX,
                                    tracer, startNanos, A2AMethods.SEND_STREAMING_MESSAGE_METHOD,
                                    operationDurationHistogram, terminated, streamingContext, span, streamAttributes, protocolLogEmitter)),
                    clientContext
            );
        } catch (Exception ex) {
            if (terminated.compareAndSet(false, true)) {
                recordProtocolFailure(span, A2A_EVENT_TASK_STREAM_END, A2AMethods.SEND_STREAMING_MESSAGE_METHOD, request, ex);
                streamAttributes.apply(span);
                span.end();
                recordOperationDuration(startNanos, A2AMethods.SEND_STREAMING_MESSAGE_METHOD, false);
            }
            throw ex;
        }
    }

    @Override
    public Task getTask(TaskQueryParams request, @Nullable ClientCallContext context) throws A2AClientException {
        ClientCallContext clientContext = createContext(context);
        long startNanos = System.nanoTime();
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.GET_TASK_METHOD).setSpanKind(SpanKind.CLIENT);
        spanBuilder.setAttribute(GENAI_OPERATION_NAME, A2AMethods.GET_TASK_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.GET_TASK_METHOD);
        if (request.id() != null) {
            spanBuilder.setAttribute(GENAI_TASK_ID, request.id());
        }
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, request.toString());
        }
        A2ASpanAttributes.request(spanBuilder, request, true);
        Span span = spanBuilder.startSpan();
        boolean success = false;
        try (Scope scope = span.makeCurrent()) {
            logProtocolMetadata(A2A_EVENT_TASK_REQUEST, A2AMethods.GET_TASK_METHOD,
                    A2A_LOG_DIRECTION_OUTBOUND, null, request);
            Task result = delegate.getTask(request, clientContext);
            A2ASpanAttributes.response(span, request, result);
            if (result != null && extractResponse()) {
                span.setAttribute(GENAI_RESPONSE, result.toString());
            }
            success = true;
            logProtocolMetadata(A2A_EVENT_TASK_RESPONSE, A2AMethods.GET_TASK_METHOD,
                    A2A_LOG_DIRECTION_INBOUND, ProtocolEventKind.TASK, result);
            return result;
        } catch (Exception ex) {
            A2ASpanAttributes.response(span, request, null);
            recordProtocolFailure(span, A2A_EVENT_TASK_RESPONSE, A2AMethods.GET_TASK_METHOD, request, ex);
            throw ex;
        } finally {
            span.end();
            recordOperationDuration(startNanos, A2AMethods.GET_TASK_METHOD, success);
        }
    }

    @Override
    public Task cancelTask(CancelTaskParams request, @Nullable ClientCallContext context) throws A2AClientException {
        ClientCallContext clientContext = createContext(context);
        long startNanos = System.nanoTime();
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.CANCEL_TASK_METHOD).setSpanKind(SpanKind.CLIENT);
        spanBuilder.setAttribute(GENAI_OPERATION_NAME, A2AMethods.CANCEL_TASK_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.CANCEL_TASK_METHOD);
        if (request.id() != null) {
            spanBuilder.setAttribute(GENAI_TASK_ID, request.id());
        }
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, request.toString());
        }
        A2ASpanAttributes.request(spanBuilder, request, true);
        Span span = spanBuilder.startSpan();
        boolean success = false;
        try (Scope scope = span.makeCurrent()) {
            logProtocolMetadata(A2A_EVENT_TASK_REQUEST, A2AMethods.CANCEL_TASK_METHOD,
                    A2A_LOG_DIRECTION_OUTBOUND, null, request);
            Task result = delegate.cancelTask(request, clientContext);
            A2ASpanAttributes.response(span, request, result);
            if (result != null && extractResponse()) {
                span.setAttribute(GENAI_RESPONSE, result.toString());
            }
            success = true;
            logProtocolMetadata(A2A_EVENT_TASK_RESPONSE, A2AMethods.CANCEL_TASK_METHOD,
                    A2A_LOG_DIRECTION_INBOUND, ProtocolEventKind.TASK, result);
            return result;
        } catch (Exception ex) {
            A2ASpanAttributes.response(span, request, null);
            recordProtocolFailure(span, A2A_EVENT_TASK_RESPONSE, A2AMethods.CANCEL_TASK_METHOD, request, ex);
            throw ex;
        } finally {
            span.end();
            recordOperationDuration(startNanos, A2AMethods.CANCEL_TASK_METHOD, success);
        }
    }

    @Override
    public ListTasksResult listTasks(ListTasksParams request, @Nullable ClientCallContext context) throws A2AClientException {
        ClientCallContext clientContext = createContext(context);
        long startNanos = System.nanoTime();
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.LIST_TASK_METHOD).setSpanKind(SpanKind.CLIENT);
        spanBuilder.setAttribute(GENAI_OPERATION_NAME, A2AMethods.LIST_TASK_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.LIST_TASK_METHOD);
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, request.toString());
        }
        if (request.contextId() != null) {
            spanBuilder.setAttribute(GENAI_CONTEXT_ID, request.contextId());
        }
        A2ASpanAttributes.request(spanBuilder, request, true);
        Span span = spanBuilder.startSpan();
        boolean success = false;
        try (Scope scope = span.makeCurrent()) {
            logProtocolMetadata(A2A_EVENT_TASK_REQUEST, A2AMethods.LIST_TASK_METHOD,
                    A2A_LOG_DIRECTION_OUTBOUND, null, request);
            ListTasksResult result = delegate.listTasks(request, clientContext);
            A2ASpanAttributes.listResponse(span, request, result != null ? result.tasks() : null);
            if (result != null && extractResponse()) {
                span.setAttribute(GENAI_RESPONSE, result.toString());
            }
            success = true;
            ProtocolLogEmitter logEmitter = protocolLogEmitter;
            if (logEmitter != null && result != null) {
                logEmitter.emitTaskListResponse(A2A_LOG_DIRECTION_INBOUND, request, result.tasks().size());
            }
            return result;
        } catch (Exception ex) {
            A2ASpanAttributes.listResponse(span, request, null);
            recordProtocolFailure(span, A2A_EVENT_TASK_RESPONSE, A2AMethods.LIST_TASK_METHOD, request, ex);
            throw ex;
        } finally {
            span.end();
            recordOperationDuration(startNanos, A2AMethods.LIST_TASK_METHOD, success);
        }
    }

    @Override
    public TaskPushNotificationConfig createTaskPushNotificationConfiguration(TaskPushNotificationConfig request,
            @Nullable ClientCallContext context) throws A2AClientException {
        ClientCallContext clientContext = createContext(context);
        long startNanos = System.nanoTime();
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD).setSpanKind(SpanKind.CLIENT);
        spanBuilder.setAttribute(GENAI_OPERATION_NAME, A2AMethods.SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);
        if (request.taskId() != null) {
            spanBuilder.setAttribute(GENAI_TASK_ID, request.taskId());
        }
        if (request.id() != null) {
            spanBuilder.setAttribute(GENAI_CONFIG_ID, request.id());
        }
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, request.toString());
        }
        A2ASpanAttributes.request(spanBuilder, request, true);
        Span span = spanBuilder.startSpan();
        boolean success = false;
        try (Scope scope = span.makeCurrent()) {
            logProtocolMetadata(A2A_EVENT_NOTIFICATION_SUBSCRIPTION, A2AMethods.SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
                    A2A_LOG_DIRECTION_OUTBOUND, A2A_KIND_REQUESTED, request);
            TaskPushNotificationConfig result = delegate.createTaskPushNotificationConfiguration(request, clientContext);
            A2ASpanAttributes.response(span, request, result);
            if (result != null && extractResponse()) {
                span.setAttribute(GENAI_RESPONSE, result.toString());
            }
            success = true;
            logProtocolMetadata(A2A_EVENT_NOTIFICATION_SUBSCRIPTION, A2AMethods.SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
                    A2A_LOG_DIRECTION_INBOUND, A2A_KIND_CREATED, result);
            return result;
        } catch (Exception ex) {
            A2ASpanAttributes.response(span, request, null);
            recordProtocolFailure(span, A2A_EVENT_NOTIFICATION_SUBSCRIPTION, A2AMethods.SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, request, ex);
            throw ex;
        } finally {
            span.end();
            recordOperationDuration(startNanos, A2AMethods.SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, success);
        }
    }

    @Override
    public TaskPushNotificationConfig getTaskPushNotificationConfiguration(GetTaskPushNotificationConfigParams request,
            @Nullable ClientCallContext context) throws A2AClientException {
        ClientCallContext clientContext = createContext(context);
        long startNanos = System.nanoTime();
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD).setSpanKind(SpanKind.CLIENT);
        spanBuilder.setAttribute(GENAI_OPERATION_NAME, A2AMethods.GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);
        if (request.taskId() != null) {
            spanBuilder.setAttribute(GENAI_TASK_ID, request.taskId());
        }
        if (request.id() != null) {
            spanBuilder.setAttribute(GENAI_CONFIG_ID, request.id());
        }
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, request.toString());
        }
        A2ASpanAttributes.request(spanBuilder, request, true);
        Span span = spanBuilder.startSpan();
        boolean success = false;
        try (Scope scope = span.makeCurrent()) {
            logProtocolMetadata(A2A_EVENT_OPERATION_REQUEST, A2AMethods.GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
                    A2A_LOG_DIRECTION_OUTBOUND, null, request);
            TaskPushNotificationConfig result = delegate.getTaskPushNotificationConfiguration(request, clientContext);
            A2ASpanAttributes.response(span, request, result);
            if (result != null && extractResponse()) {
                span.setAttribute(GENAI_RESPONSE, result.toString());
            }
            success = true;
            logProtocolMetadata(A2A_EVENT_OPERATION_RESPONSE, A2AMethods.GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
                    A2A_LOG_DIRECTION_INBOUND, A2A_KIND_SUCCESS, result);
            return result;
        } catch (Exception ex) {
            A2ASpanAttributes.response(span, request, null);
            recordProtocolFailure(span, A2A_EVENT_OPERATION_RESPONSE, A2AMethods.GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, request, ex);
            throw ex;
        } finally {
            span.end();
            recordOperationDuration(startNanos, A2AMethods.GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, success);
        }
    }

    @Override
    public ListTaskPushNotificationConfigsResult listTaskPushNotificationConfigurations(ListTaskPushNotificationConfigsParams request,
            @Nullable ClientCallContext context) throws A2AClientException {
        ClientCallContext clientContext = createContext(context);
        long startNanos = System.nanoTime();
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD).setSpanKind(SpanKind.CLIENT);
        spanBuilder.setAttribute(GENAI_OPERATION_NAME, A2AMethods.LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, request.toString());
        }
        if (request.id() != null) {
            spanBuilder.setAttribute(GENAI_TASK_ID, request.id());
        }
        A2ASpanAttributes.request(spanBuilder, request, false);
        Span span = spanBuilder.startSpan();
        boolean success = false;
        try (Scope scope = span.makeCurrent()) {
            logProtocolMetadata(A2A_EVENT_OPERATION_REQUEST, A2AMethods.LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
                    A2A_LOG_DIRECTION_OUTBOUND, null, request);
            ListTaskPushNotificationConfigsResult result = delegate.listTaskPushNotificationConfigurations(request, clientContext);
            if (result != null && extractResponse()) {
                String responseValue = result.configs().stream()
                        .map(TaskPushNotificationConfig::toString)
                        .collect(Collectors.joining(","));
                span.setAttribute(GENAI_RESPONSE, responseValue);
            }
            success = true;
            logProtocolMetadata(A2A_EVENT_OPERATION_RESPONSE, A2AMethods.LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
                    A2A_LOG_DIRECTION_INBOUND, A2A_KIND_SUCCESS, request);
            return result;
        } catch (Exception ex) {
            recordProtocolFailure(span, A2A_EVENT_OPERATION_RESPONSE, A2AMethods.LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, request, ex);
            throw ex;
        } finally {
            span.end();
            recordOperationDuration(startNanos, A2AMethods.LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, success);
        }
    }

    @Override
    public void deleteTaskPushNotificationConfigurations(DeleteTaskPushNotificationConfigParams request,
            @Nullable ClientCallContext context) throws A2AClientException {
        ClientCallContext clientContext = createContext(context);
        long startNanos = System.nanoTime();
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD).setSpanKind(SpanKind.CLIENT);
        spanBuilder.setAttribute(GENAI_OPERATION_NAME, A2AMethods.DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, request.toString());
        }
        if (request.taskId() != null) {
            spanBuilder.setAttribute(GENAI_TASK_ID, request.taskId());
        }
        if (request.id() != null) {
            spanBuilder.setAttribute(GENAI_CONFIG_ID, request.id());
        }
        A2ASpanAttributes.request(spanBuilder, request, false);
        Span span = spanBuilder.startSpan();
        boolean success = false;
        try (Scope scope = span.makeCurrent()) {
            logProtocolMetadata(A2A_EVENT_NOTIFICATION_SUBSCRIPTION, A2AMethods.DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
                    A2A_LOG_DIRECTION_OUTBOUND, A2A_KIND_REQUESTED, request);
            delegate.deleteTaskPushNotificationConfigurations(request, clientContext);
            logProtocolMetadata(A2A_EVENT_NOTIFICATION_SUBSCRIPTION, A2AMethods.DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
                    A2A_LOG_DIRECTION_INBOUND, A2A_KIND_DELETED, request);

            success = true;
        } catch (Exception ex) {
            recordProtocolFailure(span, A2A_EVENT_NOTIFICATION_SUBSCRIPTION, A2AMethods.DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, request, ex);
            throw ex;
        } finally {
            span.end();
            recordOperationDuration(startNanos, A2AMethods.DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, success);
        }
    }

    @Override
    public void subscribeToTask(TaskIdParams request, Consumer<StreamingEventKind> eventConsumer,
            Consumer<Throwable> errorConsumer, @Nullable ClientCallContext context) throws A2AClientException {
        ClientCallContext clientContext = createContext(context);
        long startNanos = System.nanoTime();
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.SUBSCRIBE_TO_TASK_METHOD).setSpanKind(SpanKind.CLIENT);
        spanBuilder.setAttribute(GENAI_OPERATION_NAME, A2AMethods.SUBSCRIBE_TO_TASK_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.SUBSCRIBE_TO_TASK_METHOD);
        if (request.id() != null) {
            spanBuilder.setAttribute(GENAI_TASK_ID, request.id());
        }
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, request.toString());
        }
        AtomicBoolean terminated = new AtomicBoolean(false);
        A2AStreamAttributes streamAttributes = new A2AStreamAttributes(request);
        A2ASpanAttributes.request(spanBuilder, request, true);
        Span span = spanBuilder.startSpan();
        try (Scope scope = span.makeCurrent()) {
            logProtocolEvent(A2A_EVENT_TASK_SUBSCRIPTION, A2AMethods.SUBSCRIBE_TO_TASK_METHOD,
                    A2A_LOG_DIRECTION_OUTBOUND, null, request);
            Context streamingContext = Context.current();
            delegate.subscribeToTask(
                    request,
                    new OpenTelemetryEventConsumer(A2AMethods.SUBSCRIBE_TO_TASK_METHOD + STREAMING_EVENT_SUFFIX,
                            eventConsumer, tracer, streamingContext, span.getSpanContext(), streamAttributes, protocolLogEmitter,
                            A2AMethods.SUBSCRIBE_TO_TASK_METHOD),
                    new OpenTelemetryTerminalConsumer(errorConsumer,
                            new TerminalConsumerConfig(A2AMethods.SUBSCRIBE_TO_TASK_METHOD + STREAMING_END_SUFFIX,
                                    tracer, startNanos, A2AMethods.SUBSCRIBE_TO_TASK_METHOD,
                                    operationDurationHistogram, terminated, streamingContext, span, streamAttributes, protocolLogEmitter)),
                    clientContext
            );
        } catch (Exception ex) {
            if (terminated.compareAndSet(false, true)) {
                recordProtocolFailure(span, A2A_EVENT_TASK_STREAM_END, A2AMethods.SUBSCRIBE_TO_TASK_METHOD, request, ex);
                streamAttributes.apply(span);
                span.end();
                recordOperationDuration(startNanos, A2AMethods.SUBSCRIBE_TO_TASK_METHOD, false);
            }
            throw ex;
        }
    }

    @Override
    public AgentCard getExtendedAgentCard(GetExtendedAgentCardParams params, @Nullable ClientCallContext context) throws A2AClientException {
        ClientCallContext clientContext = createContext(context);
        long startNanos = System.nanoTime();
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.GET_EXTENDED_AGENT_CARD_METHOD).setSpanKind(SpanKind.CLIENT);
        spanBuilder.setAttribute(GENAI_OPERATION_NAME, A2AMethods.GET_EXTENDED_AGENT_CARD_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.GET_EXTENDED_AGENT_CARD_METHOD);
        A2ASpanAttributes.request(spanBuilder, params, false);
        Span span = spanBuilder.startSpan();
        boolean success = false;
        try (Scope scope = span.makeCurrent()) {
            logProtocolMetadata(A2A_EVENT_OPERATION_REQUEST, A2AMethods.GET_EXTENDED_AGENT_CARD_METHOD,
                    A2A_LOG_DIRECTION_OUTBOUND, null, params);
            AgentCard result = delegate.getExtendedAgentCard(params, clientContext);
            if (result != null && extractResponse()) {
                span.setAttribute(GENAI_RESPONSE, result.toString());
            }
            success = true;
            logProtocolMetadata(A2A_EVENT_OPERATION_RESPONSE, A2AMethods.GET_EXTENDED_AGENT_CARD_METHOD,
                    A2A_LOG_DIRECTION_INBOUND, A2A_KIND_SUCCESS, params);
            return result;
        } catch (Exception ex) {
            recordProtocolFailure(span, A2A_EVENT_OPERATION_RESPONSE, A2AMethods.GET_EXTENDED_AGENT_CARD_METHOD, params, ex);
            throw ex;
        } finally {
            span.end();
            recordOperationDuration(startNanos, A2AMethods.GET_EXTENDED_AGENT_CARD_METHOD, success);
        }
    }

    private void recordOperationDuration(long startNanos, String operationName, boolean success) {
        StreamingEventAttributes.recordDuration(operationDurationHistogram, startNanos, operationName, success);
    }

    private void logProtocolEvent(String event, String operation, String direction, @Nullable ProtocolEventKind kind, Object payload) {
        if (protocolLogEmitter != null) {
            protocolLogEmitter.emit(event, operation, direction, kind, payload);
        }
    }

    private void logProtocolMetadata(String event, String operation, String direction, @Nullable ProtocolEventKind kind,
            @Nullable Object attributesSource) {
        if (protocolLogEmitter != null) {
            protocolLogEmitter.emitMetadata(event, operation, direction, kind, attributesSource);
        }
    }

    private void recordProtocolFailure(Span span, String event, String operation, Object request, Throwable error) {
        String errorType = A2ASpanAttributes.errorType(error);
        span.setAttribute(ERROR_TYPE, errorType);
        span.setStatus(StatusCode.ERROR, error.getMessage());
        ProtocolLogEmitter logEmitter = protocolLogEmitter;
        if (logEmitter != null) {
            try (Scope scope = span.makeCurrent()) {
                logEmitter.emitFailure(event, operation, A2A_LOG_DIRECTION_INBOUND, errorType, request);
            }
        }
    }

    private ClientCallContext createContext(@Nullable ClientCallContext context) {
        if (context == null) {
            return new ClientCallContext(Map.of(), new HashMap<>());
        }
        return new ClientCallContext(context.getState(), new HashMap<>(context.getHeaders()));
    }

    @Override
    public void close() {
        delegate.close();
    }

    private static class OpenTelemetryEventConsumer implements Consumer<StreamingEventKind> {

        private final Consumer<StreamingEventKind> delegate;
        private final Tracer tracer;
        private final String name;
        private final Context context;
        private final SpanContext requestSpanContext;
        private final A2AStreamAttributes streamAttributes;
        private final @Nullable ProtocolLogEmitter emitter;
        private final String operation;

        OpenTelemetryEventConsumer(String name, Consumer<StreamingEventKind> delegate,
                Tracer tracer, Context context, SpanContext requestSpanContext, A2AStreamAttributes streamAttributes,
                @Nullable ProtocolLogEmitter emitter, String operation) {
            this.delegate = delegate;
            this.tracer = tracer;
            this.name = name;
            this.context = context;
            this.requestSpanContext = requestSpanContext;
            this.streamAttributes = streamAttributes;
            this.emitter = emitter;
            this.operation = operation;
        }

        @Override
        public void accept(StreamingEventKind t) {
            streamAttributes.observe(t);
            ProtocolEventKind eventKind = ProtocolEventKind.fromProtocolKind(t.kind());
            SpanBuilder builder = tracer.spanBuilder(name)
                    .setSpanKind(SpanKind.CLIENT)
                    .setAttribute(A2A_EVENT_KIND, eventKind.value())
                    .setAttribute(GENAI_STREAMING_EVENT, eventKind.value());
            StreamingEventAttributes.apply(builder, t);
            Span eventSpan = builder.setNoParent().addLink(requestSpanContext).startSpan();
            try (Scope ignored = context.with(eventSpan).makeCurrent()) {
                if (emitter != null) {
                    emitter.emit(ProtocolLogEmitter.streamingEventName(t), operation, A2A_LOG_DIRECTION_INBOUND, eventKind, t);
                }
                delegate.accept(t);

            } catch (RuntimeException | Error e) {
                eventSpan.recordException(e);
                eventSpan.setStatus(StatusCode.ERROR);
                throw e;
            } finally {
                eventSpan.end();
            }
        }
    }

    private record TerminalConsumerConfig(String name, Tracer tracer, long startNanos,
            String operationName, @Nullable DoubleHistogram operationDurationHistogram,
            AtomicBoolean terminated, Context context, Span requestSpan, A2AStreamAttributes streamAttributes,
            @Nullable ProtocolLogEmitter emitter) {}

    private static class OpenTelemetryTerminalConsumer implements Consumer<Throwable> {

        private final Consumer<Throwable> delegate;
        private final TerminalConsumerConfig config;

        OpenTelemetryTerminalConsumer(Consumer<Throwable> delegate, TerminalConsumerConfig config) {
            this.delegate = delegate;
            this.config = config;
        }

        @Override
        public void accept(@Nullable Throwable t) {
            if (!config.terminated().compareAndSet(false, true)) {
                return;
            }
            Span closingSpan = config.tracer().spanBuilder(config.name())
                    .setSpanKind(SpanKind.CLIENT)
                    .setAttribute(A2A_EVENT_KIND, (t == null ? A2A_KIND_COMPLETE : A2A_KIND_ERROR).value())
                    .setNoParent()
                    .addLink(config.requestSpan().getSpanContext())
                    .startSpan();
            try (Scope ignored = config.context().with(closingSpan).makeCurrent()) {
                ProtocolLogEmitter emitter = config.emitter();
                if (t == null) {
                    if (emitter != null) {
                        emitter.emit(A2A_EVENT_TASK_STREAM_END, config.operationName(), A2A_LOG_DIRECTION_INBOUND,
                                A2A_KIND_COMPLETE);
                    }
                } else {
                    String errorType = A2ASpanAttributes.errorType(t);
                    config.requestSpan().setAttribute(ERROR_TYPE, errorType);
                    config.requestSpan().setStatus(StatusCode.ERROR, t.getMessage());
                    closingSpan.setAttribute(ERROR_TYPE, errorType);
                    closingSpan.setStatus(StatusCode.ERROR, t.getMessage());
                    if (emitter != null) {
                        emitter.emitFailure(A2A_EVENT_TASK_STREAM_END, config.operationName(), A2A_LOG_DIRECTION_INBOUND,
                                errorType, null);
                    }
                }
                delegate.accept(t);
            } finally {
                closingSpan.end();
                config.streamAttributes().apply(config.requestSpan());
                config.requestSpan().end();
                StreamingEventAttributes.recordDuration(config.operationDurationHistogram(),
                        config.startNanos(), config.operationName(), t == null);
            }
        }
    }
}
