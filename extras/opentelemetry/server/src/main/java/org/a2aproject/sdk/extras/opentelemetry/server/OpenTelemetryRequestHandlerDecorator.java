package org.a2aproject.sdk.extras.opentelemetry.server;

import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_KIND;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_NOTIFICATION_SUBSCRIPTION;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_OPERATION_REQUEST;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_OPERATION_RESPONSE;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_TASK_REQUEST;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_TASK_RESPONSE;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_TASK_STREAM_END;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_TASK_SUBSCRIPTION;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_KIND_CANCEL;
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
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_CONFIG_ID;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_CONTEXT_ID;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_EXTENSIONS;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_MESSAGE_ID;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_OPERATION_NAME;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_PARTS_NUMBER;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_PROTOCOL_VERSION;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_REQUEST;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_RESPONSE;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_ROLE;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_STREAMING_DURATION;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_STREAMING_EVENT;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_TASK_ID;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_TRANSPORT;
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
import jakarta.annotation.Priority;
import jakarta.decorator.Decorator;
import jakarta.decorator.Delegate;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.util.Map;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.a2aproject.sdk.extras.opentelemetry.A2ASpanAttributes;
import org.a2aproject.sdk.extras.opentelemetry.ProtocolEventKind;
import org.a2aproject.sdk.extras.opentelemetry.ProtocolLogEmitter;
import org.a2aproject.sdk.extras.opentelemetry.StreamingEventAttributes;
import org.a2aproject.sdk.jsonrpc.common.wrappers.ListTasksResult;
import org.a2aproject.sdk.server.ServerCallContext;
import org.a2aproject.sdk.server.auth.TaskOperation;
import org.a2aproject.sdk.server.requesthandlers.RequestHandler;
import org.a2aproject.sdk.spec.A2AError;
import org.a2aproject.sdk.spec.A2AMethods;
import org.a2aproject.sdk.spec.CancelTaskParams;
import org.a2aproject.sdk.spec.DeleteTaskPushNotificationConfigParams;
import org.a2aproject.sdk.spec.EventKind;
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
import org.a2aproject.sdk.spec.TransportProtocol;
import org.jspecify.annotations.Nullable;

/**
 * OpenTelemetry CDI Decorator for {@link RequestHandler}.
 * <p>
 * This decorator adds distributed tracing to A2A server request handlers.
 * It creates spans for each request handler method invocation, capturing:
 * <ul>
 * <li>Request parameters as span attributes</li>
 * <li>Response data as span attributes</li>
 * <li>Errors and exceptions with proper status codes</li>
 * <li>Timing information for performance monitoring</li>
 * <li>Streaming operation duration via {@code gen_ai.agent.a2a.streaming.duration} histogram</li>
 * </ul>
 * <p>
 * To enable this decorator, add it to your beans.xml:
 * <pre>{@code
 * <decorators>
 *     <class>org.a2aproject.sdk.extras.opentelemetry.server.OpenTelemetryRequestHandlerDecorator</class>
 * </decorators>
 * }</pre>
 */
@Decorator
@Priority(100)
public abstract class OpenTelemetryRequestHandlerDecorator implements RequestHandler {

    @Inject
    @Delegate
    @Any
    private RequestHandler delegate;

    @Inject
    private Tracer tracer;

    @Inject
    private Instance<Meter> meterInstance;

    @Inject
    private Instance<ProtocolLogEmitter> protocolLogEmitterInstance;

    /**
     * Memoized supplier for the optional protocol log emitter.
     * {@code null} until first call to {@link #emitter()} (CDI path); set directly by test constructors.
     */
    @Nullable
    private volatile Supplier<@Nullable ProtocolLogEmitter> emitterSupplier;

    @Nullable
    private volatile DoubleHistogram streamingDurationHistogram;

    /**
     * Default constructor for CDI.
     */
    public OpenTelemetryRequestHandlerDecorator() {
    }

    /**
     * Constructor for testing without metrics.
     *
     * @param delegate the delegate request handler
     * @param tracer the tracer to use
     */
    public OpenTelemetryRequestHandlerDecorator(RequestHandler delegate, Tracer tracer) {
        this(delegate, tracer, null);
    }

    /**
     * Constructor for testing with metrics.
     *
     * @param delegate the delegate request handler
     * @param tracer the tracer to use
     * @param meter optional meter for streaming duration histogram; null disables metrics
     */
    public OpenTelemetryRequestHandlerDecorator(RequestHandler delegate, Tracer tracer, @Nullable Meter meter) {
        this(delegate, tracer, meter, null);
    }

    /**
     * Constructor for testing with metrics and protocol logging.
     *
     * @param delegate request handler to instrument
     * @param tracer tracer used for server spans
     * @param meter optional meter for streaming duration metrics
     * @param protocolLogEmitter optional protocol log emitter
     */
    public OpenTelemetryRequestHandlerDecorator(RequestHandler delegate, Tracer tracer, @Nullable Meter meter,
            @Nullable ProtocolLogEmitter protocolLogEmitter) {
        this.delegate = delegate;
        this.tracer = tracer;
        this.emitterSupplier = () -> protocolLogEmitter;
        this.streamingDurationHistogram = buildStreamingDurationHistogram(meter);
    }

    @Nullable
    private ProtocolLogEmitter emitter() {
        Supplier<@Nullable ProtocolLogEmitter> s = emitterSupplier;
        if (s == null) {
            synchronized (this) {
                if ((s = emitterSupplier) == null) {
                    emitterSupplier = s = ProtocolLogEmitters.lazy(protocolLogEmitterInstance);
                }
            }
        }
        return s.get();
    }

    /** Logs a protocol event with payload capture enabled. */
    private void logProtocolEvent(String event, String operation, String direction, @Nullable ProtocolEventKind kind,
            @Nullable Object payload) {
        ProtocolLogEmitter emitter = emitter();
        if (emitter != null) {
            emitter.emit(event, operation, direction, kind, payload);
        }
    }

    /** Logs a protocol event with only metadata (no payload capture). */
    private void logProtocolMetadata(String event, String operation, String direction, @Nullable ProtocolEventKind kind,
            @Nullable Object payload) {
        ProtocolLogEmitter emitter = emitter();
        if (emitter != null) {
            emitter.emitMetadata(event, operation, direction, kind, payload);
        }
    }

    @Nullable
    private DoubleHistogram streamingDurationHistogram() {
        if (streamingDurationHistogram == null && meterInstance != null && meterInstance.isResolvable()) {
            synchronized (this) {
                if (streamingDurationHistogram == null) {
                    streamingDurationHistogram = buildStreamingDurationHistogram(meterInstance.get());
                }
            }
        }
        return streamingDurationHistogram;
    }

    @Nullable
    private static DoubleHistogram buildStreamingDurationHistogram(@Nullable Meter meter) {
        if (meter == null) {
            return null;
        }
        return meter.histogramBuilder(GENAI_STREAMING_DURATION)
                .setUnit("s")
                .setDescription("Duration of A2A streaming operations from initiation to last event")
                .build();
    }

    @Override
    public Task onGetTask(TaskQueryParams params, ServerCallContext context) throws A2AError {
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.GET_TASK_METHOD)
                .setSpanKind(SpanKind.SERVER)
                .setAttribute(GENAI_OPERATION_NAME, A2AMethods.GET_TASK_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.GET_TASK_METHOD);

        if (params.id() != null) {
            spanBuilder.setAttribute(GENAI_TASK_ID, params.id());
        }
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, params.toString());
        }

        A2ASpanAttributes.request(spanBuilder, params, true);
        applyTransportAttributes(spanBuilder, context);
        Span span = spanBuilder.startSpan();

        try (Scope scope = span.makeCurrent()) {
            logProtocolMetadata(A2A_EVENT_TASK_REQUEST, A2AMethods.GET_TASK_METHOD,
                    A2A_LOG_DIRECTION_INBOUND, null, params);
            Task result = delegate.onGetTask(params, context);
            A2ASpanAttributes.response(span, params, result);

            if (result != null && extractResponse()) {
                span.setAttribute(GENAI_RESPONSE, result.toString());
            }

            logProtocolMetadata(A2A_EVENT_TASK_RESPONSE, A2AMethods.GET_TASK_METHOD,
                    A2A_LOG_DIRECTION_OUTBOUND, ProtocolEventKind.TASK, result);
            return result;
        } catch (RuntimeException error) {
            A2ASpanAttributes.response(span, params, null);
            recordProtocolFailure(span, A2A_EVENT_TASK_RESPONSE, A2AMethods.GET_TASK_METHOD, params, error);
            throw error;
        } finally {
            span.end();
        }
    }

    @Override
    public ListTasksResult onListTasks(ListTasksParams params, ServerCallContext context) throws A2AError {
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.LIST_TASK_METHOD)
                .setSpanKind(SpanKind.SERVER)
                .setAttribute(GENAI_OPERATION_NAME, A2AMethods.LIST_TASK_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.LIST_TASK_METHOD);

        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, params.toString());
        }
        if (params.contextId() != null) {
            spanBuilder.setAttribute(GENAI_CONTEXT_ID, params.contextId());
        }
        A2ASpanAttributes.request(spanBuilder, params, true);
        applyTransportAttributes(spanBuilder, context);
        Span span = spanBuilder.startSpan();

        try (Scope scope = span.makeCurrent()) {
            logProtocolMetadata(A2A_EVENT_TASK_REQUEST, A2AMethods.LIST_TASK_METHOD,
                    A2A_LOG_DIRECTION_INBOUND, null, params);
            ListTasksResult result = delegate.onListTasks(params, context);
            A2ASpanAttributes.listResponse(span, params, result != null ? result.tasks() : null);

            if (result != null && extractResponse()) {
                span.setAttribute(GENAI_RESPONSE, result.toString());
            }

            ProtocolLogEmitter logEmitter = emitter();
            if (logEmitter != null && result != null) {
                logEmitter.emitTaskListResponse(A2A_LOG_DIRECTION_OUTBOUND, params, result.tasks().size());
            }
            return result;
        } catch (RuntimeException error) {
            A2ASpanAttributes.listResponse(span, params, null);
            recordProtocolFailure(span, A2A_EVENT_TASK_RESPONSE, A2AMethods.LIST_TASK_METHOD, params, error);
            throw error;
        } finally {
            span.end();
        }
    }

    @Override
    public Task onCancelTask(CancelTaskParams params, ServerCallContext context) throws A2AError {
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.CANCEL_TASK_METHOD)
                .setSpanKind(SpanKind.SERVER)
                .setAttribute(GENAI_OPERATION_NAME, A2AMethods.CANCEL_TASK_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.CANCEL_TASK_METHOD);

        if (params.id() != null) {
            spanBuilder.setAttribute(GENAI_TASK_ID, params.id());
        }
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, params.toString());
        }

        A2ASpanAttributes.request(spanBuilder, params, true);
        applyTransportAttributes(spanBuilder, context);
        Span span = spanBuilder.startSpan();

        try (Scope scope = span.makeCurrent()) {
            logProtocolMetadata(A2A_EVENT_TASK_REQUEST, A2AMethods.CANCEL_TASK_METHOD,
                    A2A_LOG_DIRECTION_INBOUND, null, params);
            Task result = delegate.onCancelTask(params, context);
            A2ASpanAttributes.response(span, params, result);

            if (result != null && extractResponse()) {
                span.setAttribute(GENAI_RESPONSE, result.toString());
            }

            logProtocolMetadata(A2A_EVENT_TASK_RESPONSE, A2AMethods.CANCEL_TASK_METHOD,
                    A2A_LOG_DIRECTION_OUTBOUND, ProtocolEventKind.TASK, result);
            return result;
        } catch (RuntimeException error) {
            A2ASpanAttributes.response(span, params, null);
            recordProtocolFailure(span, A2A_EVENT_TASK_RESPONSE, A2AMethods.CANCEL_TASK_METHOD, params, error);
            throw error;
        } finally {
            span.end();
        }
    }

    @Override
    public EventKind onMessageSend(MessageSendParams params, ServerCallContext context) throws A2AError {
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.SEND_MESSAGE_METHOD)
                .setSpanKind(SpanKind.SERVER)
                .setAttribute(GENAI_OPERATION_NAME, A2AMethods.SEND_MESSAGE_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.SEND_MESSAGE_METHOD);

        if (params.message() != null) {
            if (params.message().taskId() != null) {
                spanBuilder.setAttribute(GENAI_TASK_ID, params.message().taskId());
            }
            if (params.message().contextId() != null) {
                spanBuilder.setAttribute(GENAI_CONTEXT_ID, params.message().contextId());
            }
            if (params.message().messageId() != null) {
                spanBuilder.setAttribute(GENAI_MESSAGE_ID, params.message().messageId());
            }
            if (params.message().role() != null) {
                spanBuilder.setAttribute(GENAI_ROLE, params.message().role().name());
            }
            if (params.message().extensions() != null && !params.message().extensions().isEmpty()) {
                spanBuilder.setAttribute(GENAI_EXTENSIONS, String.join(",", params.message().extensions()));
            }
            spanBuilder.setAttribute(GENAI_PARTS_NUMBER, params.message().parts().size());
        }
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, params.toString());
        }

        A2ASpanAttributes.request(spanBuilder, params, true);
        applyTransportAttributes(spanBuilder, context);
        Span span = spanBuilder.startSpan();

        try (Scope scope = span.makeCurrent()) {
            logProtocolEvent(A2A_EVENT_TASK_REQUEST, A2AMethods.SEND_MESSAGE_METHOD,
                    A2A_LOG_DIRECTION_INBOUND, null, params);
            EventKind result = delegate.onMessageSend(params, context);
            A2ASpanAttributes.response(span, params, result);

            ProtocolLogEmitter emitter = emitter();
            if (result != null && emitter != null) {
                emitter.emitResponse(A2A_EVENT_TASK_RESPONSE, A2AMethods.SEND_MESSAGE_METHOD,
                        A2A_LOG_DIRECTION_OUTBOUND, result);
            }

            if (result != null && extractResponse()) {
                span.setAttribute(GENAI_RESPONSE, result.toString());
            }

            return result;
        } catch (RuntimeException error) {
            A2ASpanAttributes.response(span, params, null);
            recordProtocolFailure(span, A2A_EVENT_TASK_RESPONSE, A2AMethods.SEND_MESSAGE_METHOD, params, error);
            throw error;
        } finally {
            span.end();
        }
    }

    @Override
    public Flow.Publisher<StreamingEventKind> onMessageSendStream(MessageSendParams params, ServerCallContext context) throws A2AError {
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.SEND_STREAMING_MESSAGE_METHOD)
                .setSpanKind(SpanKind.SERVER)
                .setAttribute(GENAI_OPERATION_NAME, A2AMethods.SEND_STREAMING_MESSAGE_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.SEND_STREAMING_MESSAGE_METHOD);

        if (params.message() != null) {
            if (params.message().taskId() != null) {
                spanBuilder.setAttribute(GENAI_TASK_ID, params.message().taskId());
            }
            if (params.message().contextId() != null) {
                spanBuilder.setAttribute(GENAI_CONTEXT_ID, params.message().contextId());
            }
            if (params.message().messageId() != null) {
                spanBuilder.setAttribute(GENAI_MESSAGE_ID, params.message().messageId());
            }
            if (params.message().role() != null) {
                spanBuilder.setAttribute(GENAI_ROLE, params.message().role().name());
            }
            if (params.message().extensions() != null && !params.message().extensions().isEmpty()) {
                spanBuilder.setAttribute(GENAI_EXTENSIONS, String.join(",", params.message().extensions()));
            }
            spanBuilder.setAttribute(GENAI_PARTS_NUMBER, params.message().parts().size());
        }
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, params.toString());
        }

        A2ASpanAttributes.request(spanBuilder, params, false);
        applyTransportAttributes(spanBuilder, context);
        Span span = spanBuilder.startSpan();
        long startNanos = System.nanoTime();

        try (Scope scope = span.makeCurrent()) {
            logProtocolEvent(A2A_EVENT_TASK_REQUEST, A2AMethods.SEND_STREAMING_MESSAGE_METHOD,
                    A2A_LOG_DIRECTION_INBOUND, null, params);
            Flow.Publisher<StreamingEventKind> result = delegate.onMessageSendStream(params, context);

            if (extractResponse()) {
                span.setAttribute(GENAI_RESPONSE, "Stream publisher created");
            }

            return new OpenTelemetryStreamPublisher(result,
                    new StreamingSpanConfig(tracer, A2AMethods.SEND_STREAMING_MESSAGE_METHOD,
                            streamingDurationHistogram(), startNanos, Context.current(), span.getSpanContext(), emitter()));
        } catch (RuntimeException error) {
            StreamingEventAttributes.recordDuration(streamingDurationHistogram(),
                    startNanos, A2AMethods.SEND_STREAMING_MESSAGE_METHOD, false);
            recordProtocolFailure(span, A2A_EVENT_TASK_STREAM_END, A2AMethods.SEND_STREAMING_MESSAGE_METHOD, params, error);
            throw error;
        } finally {
            span.end();
        }
    }

    @Override
    public TaskPushNotificationConfig onCreateTaskPushNotificationConfig(TaskPushNotificationConfig params, ServerCallContext context) throws A2AError {
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD)
                .setSpanKind(SpanKind.SERVER)
                .setAttribute(GENAI_OPERATION_NAME, A2AMethods.SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);

        if (params.taskId() != null) {
            spanBuilder.setAttribute(GENAI_TASK_ID, params.taskId());
        }
        if (params.id() != null) {
            spanBuilder.setAttribute(GENAI_CONFIG_ID, params.id());
        }
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, params.toString());
        }

        A2ASpanAttributes.request(spanBuilder, params, true);
        applyTransportAttributes(spanBuilder, context);
        Span span = spanBuilder.startSpan();

        try (Scope scope = span.makeCurrent()) {
            logProtocolMetadata(A2A_EVENT_NOTIFICATION_SUBSCRIPTION,
                    A2AMethods.SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, A2A_LOG_DIRECTION_INBOUND,
                    A2A_KIND_REQUESTED, params);
            TaskPushNotificationConfig result = delegate.onCreateTaskPushNotificationConfig(params, context);
            A2ASpanAttributes.response(span, params, result);

            if (result != null && extractResponse()) {
                span.setAttribute(GENAI_RESPONSE, result.toString());
            }

            logProtocolMetadata(A2A_EVENT_NOTIFICATION_SUBSCRIPTION,
                    A2AMethods.SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, A2A_LOG_DIRECTION_OUTBOUND,
                    A2A_KIND_CREATED, result);
            return result;
        } catch (RuntimeException error) {
            A2ASpanAttributes.response(span, params, null);
            recordProtocolFailure(span, A2A_EVENT_NOTIFICATION_SUBSCRIPTION, A2AMethods.SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, params, error);
            throw error;
        } finally {
            span.end();
        }
    }

    @Override
    public TaskPushNotificationConfig onGetTaskPushNotificationConfig(GetTaskPushNotificationConfigParams params, ServerCallContext context) throws A2AError {
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD)
                .setSpanKind(SpanKind.SERVER)
                .setAttribute(GENAI_OPERATION_NAME, A2AMethods.GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);

        if (params.taskId() != null) {
            spanBuilder.setAttribute(GENAI_TASK_ID, params.taskId());
        }
        if (params.id() != null) {
            spanBuilder.setAttribute(GENAI_CONFIG_ID, params.id());
        }
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, params.toString());
        }

        A2ASpanAttributes.request(spanBuilder, params, true);
        applyTransportAttributes(spanBuilder, context);
        Span span = spanBuilder.startSpan();

        try (Scope scope = span.makeCurrent()) {
            logProtocolMetadata(A2A_EVENT_OPERATION_REQUEST, A2AMethods.GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
                    A2A_LOG_DIRECTION_INBOUND, null, params);
            TaskPushNotificationConfig result = delegate.onGetTaskPushNotificationConfig(params, context);
            A2ASpanAttributes.response(span, params, result);

            if (result != null && extractResponse()) {
                span.setAttribute(GENAI_RESPONSE, result.toString());
            }

            logProtocolMetadata(A2A_EVENT_OPERATION_RESPONSE, A2AMethods.GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
                    A2A_LOG_DIRECTION_OUTBOUND, A2A_KIND_SUCCESS, result);
            return result;
        } catch (RuntimeException error) {
            A2ASpanAttributes.response(span, params, null);
            recordProtocolFailure(span, A2A_EVENT_OPERATION_RESPONSE, A2AMethods.GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, params, error);
            throw error;
        } finally {
            span.end();
        }
    }

    @Override
    public Flow.Publisher<StreamingEventKind> onSubscribeToTask(TaskIdParams params, ServerCallContext context) throws A2AError {
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.SUBSCRIBE_TO_TASK_METHOD)
                .setSpanKind(SpanKind.SERVER)
                .setAttribute(GENAI_OPERATION_NAME, A2AMethods.SUBSCRIBE_TO_TASK_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.SUBSCRIBE_TO_TASK_METHOD);

        if (params.id() != null) {
            spanBuilder.setAttribute(GENAI_TASK_ID, params.id());
        }
        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, params.toString());
        }

        A2ASpanAttributes.request(spanBuilder, params, false);
        applyTransportAttributes(spanBuilder, context);
        Span span = spanBuilder.startSpan();
        long startNanos = System.nanoTime();

        try (Scope scope = span.makeCurrent()) {
            logProtocolEvent(A2A_EVENT_TASK_SUBSCRIPTION, A2AMethods.SUBSCRIBE_TO_TASK_METHOD,
                    A2A_LOG_DIRECTION_INBOUND, null, params);
            Flow.Publisher<StreamingEventKind> result = delegate.onSubscribeToTask(params, context);

            if (extractResponse()) {
                span.setAttribute(GENAI_RESPONSE, "Stream publisher created");
            }

            return new OpenTelemetryStreamPublisher(result,
                    new StreamingSpanConfig(tracer, A2AMethods.SUBSCRIBE_TO_TASK_METHOD,
                            streamingDurationHistogram(), startNanos, Context.current(), span.getSpanContext(), emitter()));
        } catch (RuntimeException error) {
            StreamingEventAttributes.recordDuration(streamingDurationHistogram(),
                    startNanos, A2AMethods.SUBSCRIBE_TO_TASK_METHOD, false);
            recordProtocolFailure(span, A2A_EVENT_TASK_STREAM_END, A2AMethods.SUBSCRIBE_TO_TASK_METHOD, params, error);
            throw error;
        } finally {
            span.end();
        }
    }

    @Override
    public ListTaskPushNotificationConfigsResult onListTaskPushNotificationConfigs(ListTaskPushNotificationConfigsParams params, ServerCallContext context) throws A2AError {
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD)
                .setSpanKind(SpanKind.SERVER)
                .setAttribute(GENAI_OPERATION_NAME, A2AMethods.LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);

        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, params.toString());
        }
        if (params.id() != null) {
            spanBuilder.setAttribute(GENAI_TASK_ID, params.id());
        }

        A2ASpanAttributes.request(spanBuilder, params, false);
        applyTransportAttributes(spanBuilder, context);
        Span span = spanBuilder.startSpan();

        try (Scope scope = span.makeCurrent()) {
            logProtocolMetadata(A2A_EVENT_OPERATION_REQUEST, A2AMethods.LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
                    A2A_LOG_DIRECTION_INBOUND, null, params);
            ListTaskPushNotificationConfigsResult result = delegate.onListTaskPushNotificationConfigs(params, context);

            if (result != null && extractResponse()) {
                span.setAttribute(GENAI_RESPONSE, result.toString());
            }

            logProtocolMetadata(A2A_EVENT_OPERATION_RESPONSE, A2AMethods.LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
                    A2A_LOG_DIRECTION_OUTBOUND, A2A_KIND_SUCCESS, params);
            return result;
        } catch (RuntimeException error) {
            recordProtocolFailure(span, A2A_EVENT_OPERATION_RESPONSE, A2AMethods.LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, params, error);
            throw error;
        } finally {
            span.end();
        }
    }

    @Override
    public void onDeleteTaskPushNotificationConfig(DeleteTaskPushNotificationConfigParams params, ServerCallContext context) throws A2AError {
        SpanBuilder spanBuilder = tracer.spanBuilder(A2AMethods.DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD)
                .setSpanKind(SpanKind.SERVER)
                .setAttribute(GENAI_OPERATION_NAME, A2AMethods.DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);
        spanBuilder.setAttribute(A2A_METHOD_NAME, A2AMethods.DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);

        if (extractRequest()) {
            spanBuilder.setAttribute(GENAI_REQUEST, params.toString());
        }
        if (params.taskId() != null) {
            spanBuilder.setAttribute(GENAI_TASK_ID, params.taskId());
        }
        A2ASpanAttributes.request(spanBuilder, params, false);
        applyTransportAttributes(spanBuilder, context);
        Span span = spanBuilder.startSpan();
        try (Scope scope = span.makeCurrent()) {
            logProtocolMetadata(A2A_EVENT_NOTIFICATION_SUBSCRIPTION,
                    A2AMethods.DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, A2A_LOG_DIRECTION_INBOUND,
                    A2A_KIND_REQUESTED, params);
            delegate.onDeleteTaskPushNotificationConfig(params, context);
            logProtocolMetadata(A2A_EVENT_NOTIFICATION_SUBSCRIPTION,
                    A2AMethods.DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
                    A2A_LOG_DIRECTION_OUTBOUND, A2A_KIND_DELETED, params);

        } catch (RuntimeException error) {
            recordProtocolFailure(span, A2A_EVENT_NOTIFICATION_SUBSCRIPTION, A2AMethods.DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, params, error);
            throw error;
        } finally {
            span.end();
        }
    }

    @Override
    public void authorizeTaskAccess(@Nullable String requestedTaskId, ServerCallContext context,
            TaskOperation operation) throws A2AError {
        delegate.authorizeTaskAccess(requestedTaskId, context, operation);
    }

    private void recordProtocolFailure(Span span, String event, String operation, Object request, Throwable error) {
        String errorType = A2ASpanAttributes.errorType(error);
        span.setAttribute(ERROR_TYPE, errorType);
        span.setStatus(StatusCode.ERROR, error.getMessage());
        ProtocolLogEmitter logEmitter = emitter();
        if (logEmitter != null) {
            try (Scope scope = span.makeCurrent()) {
                logEmitter.emitFailure(event, operation, A2A_LOG_DIRECTION_OUTBOUND, errorType, request);
            }
        }
    }

    private boolean extractRequest() {
        return Boolean.getBoolean(EXTRACT_REQUEST_SYS_PROPERTY);
    }

    private boolean extractResponse() {
        return Boolean.getBoolean(EXTRACT_RESPONSE_SYS_PROPERTY);
    }

    private static void applyTransportAttributes(SpanBuilder spanBuilder, ServerCallContext context) {
        Map<String, Object> state = context.getState();
        Object transport = state.get(ServerCallContext.TRANSPORT_KEY);
        if (transport instanceof TransportProtocol tp) {
            spanBuilder.setAttribute(GENAI_TRANSPORT, tp.asString());
        }
        String version = context.getRequestedProtocolVersion();
        if (version != null) {
            spanBuilder.setAttribute(GENAI_PROTOCOL_VERSION, version);
        }
    }

    private record StreamingSpanConfig(Tracer tracer, String spanName,
            @Nullable DoubleHistogram streamingDurationHistogram, long startNanos, Context context, SpanContext requestSpanContext,
            @Nullable ProtocolLogEmitter emitter) {}

    private static class OpenTelemetryStreamPublisher implements Flow.Publisher<StreamingEventKind> {

        private final Flow.Publisher<StreamingEventKind> delegate;
        private final StreamingSpanConfig config;

        OpenTelemetryStreamPublisher(Flow.Publisher<StreamingEventKind> delegate, StreamingSpanConfig config) {
            this.delegate = delegate;
            this.config = config;
        }

        @Override
        public void subscribe(Flow.Subscriber<? super StreamingEventKind> subscriber) {
            delegate.subscribe(new OpenTelemetryStreamSubscriber(subscriber, config));
        }
    }

    private static class OpenTelemetryStreamSubscriber implements Flow.Subscriber<StreamingEventKind> {

        private static final Logger LOGGER = Logger.getLogger(OpenTelemetryStreamSubscriber.class.getName());

        private final Flow.Subscriber<? super StreamingEventKind> delegate;
        private final StreamingSpanConfig config;
        private final AtomicBoolean terminated = new AtomicBoolean(false);

        OpenTelemetryStreamSubscriber(Flow.Subscriber<? super StreamingEventKind> delegate, StreamingSpanConfig config) {
            this.delegate = delegate;
            this.config = config;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            delegate.onSubscribe(new Flow.Subscription() {
                @Override
                public void request(long n) {
                    subscription.request(n);
                }

                @Override
                public void cancel() {
                    if (terminated.compareAndSet(false, true)) {
                        recordStreamingDuration(true);
                        Span closingSpan = config.tracer().spanBuilder(config.spanName() + STREAMING_END_SUFFIX)
                                .setSpanKind(SpanKind.SERVER)
                                .setAttribute(A2A_EVENT_KIND, A2A_KIND_CANCEL.value())
                                .setNoParent()
                                .addLink(config.requestSpanContext())
                                .startSpan();
                        try (Scope ignored = config.context().with(closingSpan).makeCurrent()) {
                            logEvent(A2A_EVENT_TASK_STREAM_END, A2A_KIND_CANCEL, null);

                        } finally {
                            closingSpan.end();
                        }
                    }
                    subscription.cancel();
                }
            });
        }

        @Override
        public void onNext(StreamingEventKind item) {
            ProtocolEventKind eventKind = ProtocolEventKind.fromProtocolKind(item.kind());
            SpanBuilder builder = config.tracer().spanBuilder(config.spanName() + STREAMING_EVENT_SUFFIX)
                    .setSpanKind(SpanKind.SERVER)
                    .setAttribute(A2A_EVENT_KIND, eventKind.value())
                    .setAttribute(GENAI_STREAMING_EVENT, eventKind.value());
            StreamingEventAttributes.apply(builder, item);
            Span span = builder.setNoParent().addLink(config.requestSpanContext()).startSpan();
            try (Scope ignored = config.context().with(span).makeCurrent()) {
                logEvent(ProtocolLogEmitter.streamingEventName(item), eventKind, item);
                delegate.onNext(item);

            } catch (Throwable t) {
                span.recordException(t);
                span.setStatus(StatusCode.ERROR);
                throw t;
            } finally {
                span.end();
            }
        }

        @Override
        public void onError(Throwable throwable) {
            if (!terminated.compareAndSet(false, true)) {
                LOGGER.warning("onError() received after stream termination (publisher protocol violation); ignoring: " + throwable);
                return;
            }
            recordStreamingDuration(false);
            Span closingSpan = config.tracer().spanBuilder(config.spanName() + STREAMING_END_SUFFIX)
                    .setSpanKind(SpanKind.SERVER)
                    .setAttribute(A2A_EVENT_KIND, A2A_KIND_ERROR.value())
                    .setNoParent()
                    .addLink(config.requestSpanContext())
                    .startSpan();
            try (Scope ignored = config.context().with(closingSpan).makeCurrent()) {
                String errorType = A2ASpanAttributes.errorType(throwable);
                closingSpan.setAttribute(ERROR_TYPE, errorType);
                closingSpan.setStatus(StatusCode.ERROR, throwable.getMessage());
                ProtocolLogEmitter emitter = config.emitter();
                if (emitter != null) {
                    emitter.emitFailure(A2A_EVENT_TASK_STREAM_END, config.spanName(), A2A_LOG_DIRECTION_OUTBOUND,
                            errorType, null);
                }
                delegate.onError(throwable);
            } catch (Throwable t) {
                closingSpan.recordException(t);
                throw t;
            } finally {
                closingSpan.end();
            }
        }

        @Override
        public void onComplete() {
            if (!terminated.compareAndSet(false, true)) {
                return;
            }
            recordStreamingDuration(true);
            Span closingSpan = config.tracer().spanBuilder(config.spanName() + STREAMING_END_SUFFIX)
                    .setSpanKind(SpanKind.SERVER)
                    .setAttribute(A2A_EVENT_KIND, A2A_KIND_COMPLETE.value())
                    .setNoParent()
                    .addLink(config.requestSpanContext())
                    .startSpan();
            try (Scope ignored = config.context().with(closingSpan).makeCurrent()) {
                logEvent(A2A_EVENT_TASK_STREAM_END, A2A_KIND_COMPLETE, null);
                delegate.onComplete();

            } catch (Throwable t) {
                closingSpan.recordException(t);
                closingSpan.setStatus(StatusCode.ERROR);
                throw t;
            } finally {
                closingSpan.end();
            }
        }

        private void recordStreamingDuration(boolean success) {
            StreamingEventAttributes.recordDuration(config.streamingDurationHistogram(),
                    config.startNanos(), config.spanName(), success);
        }

        private void logEvent(String event, ProtocolEventKind kind, @Nullable Object payload) {
            if (config.emitter() != null) {
                config.emitter().emit(event, config.spanName(), A2A_LOG_DIRECTION_OUTBOUND, kind, payload);
            }
        }
    }
}
