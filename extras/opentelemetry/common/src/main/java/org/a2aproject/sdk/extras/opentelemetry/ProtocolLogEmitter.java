package org.a2aproject.sdk.extras.opentelemetry;

import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_AUTHORIZATION;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_NOTIFICATION_DELIVERY_ATTEMPT;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_TASK_ARTIFACT;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_TASK_EVENT;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_TASK_RESPONSE;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_EVENT_TASK_STATE_CHANGE;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_KIND_ALLOW;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_KIND_DENY;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_KIND_ERROR;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_KIND_FAILURE;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_KIND_SUCCESS;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_LOG_DIRECTION_INBOUND;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_LOG_DIRECTION_OUTBOUND;

import io.opentelemetry.api.logs.LogRecordBuilder;
import io.opentelemetry.api.logs.Logger;
import io.opentelemetry.api.logs.Severity;
import io.opentelemetry.context.Context;
import java.util.Set;
import org.a2aproject.sdk.spec.A2AMethods;
import org.a2aproject.sdk.spec.CancelTaskParams;
import org.a2aproject.sdk.spec.DeleteTaskPushNotificationConfigParams;
import org.a2aproject.sdk.spec.EventKind;
import org.a2aproject.sdk.spec.GetExtendedAgentCardParams;
import org.a2aproject.sdk.spec.GetTaskPushNotificationConfigParams;
import org.a2aproject.sdk.spec.ListTaskPushNotificationConfigsParams;
import org.a2aproject.sdk.spec.ListTasksParams;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.StreamingEventKind;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskArtifactUpdateEvent;
import org.a2aproject.sdk.spec.TaskIdParams;
import org.a2aproject.sdk.spec.TaskPushNotificationConfig;
import org.a2aproject.sdk.spec.TaskQueryParams;
import org.a2aproject.sdk.spec.TaskStatusUpdateEvent;
import org.a2aproject.sdk.util.Assert;
import org.jspecify.annotations.Nullable;

/** Emits protocol events with optional, sanitized payloads. */
public final class ProtocolLogEmitter {
    private static final Set<String> A2A_METHODS = Set.of(
            A2AMethods.SEND_MESSAGE_METHOD, A2AMethods.SEND_STREAMING_MESSAGE_METHOD,
            A2AMethods.GET_TASK_METHOD, A2AMethods.LIST_TASK_METHOD, A2AMethods.CANCEL_TASK_METHOD,
            A2AMethods.SUBSCRIBE_TO_TASK_METHOD, A2AMethods.SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
            A2AMethods.GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, A2AMethods.LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
            A2AMethods.DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, A2AMethods.GET_EXTENDED_AGENT_CARD_METHOD);
    private final Logger logger;
    private final @Nullable ProtocolPayloadFormatter payloadFormatter;
    private final ProtocolLogSeverityPolicy severityPolicy;

    /** Creates a metadata-only emitter using the default per-event severity policy. */
    public ProtocolLogEmitter(Logger logger) {
        this(logger, null);
    }

    /** Pass a formatter to opt in to payload capture. */
    public ProtocolLogEmitter(Logger logger, @Nullable ProtocolPayloadFormatter payloadFormatter) {
        this(logger, payloadFormatter, ProtocolLogSeverityPolicy::defaultSeverity);
    }

    /**
     * Creates an emitter at the requested severity.
     *
     * @param logger OpenTelemetry logger used to emit records
     * @param payloadFormatter optional formatter that enables sanitized payload capture
     * @param severity emitted record severity
     */
    public ProtocolLogEmitter(
            Logger logger, @Nullable ProtocolPayloadFormatter payloadFormatter, Severity severity) {
        this(logger, payloadFormatter, fixedSeverity(severity));
    }

    /** Creates an emitter that selects severity separately for each event. */
    public static ProtocolLogEmitter withSeverityPolicy(Logger logger,
            @Nullable ProtocolPayloadFormatter payloadFormatter, ProtocolLogSeverityPolicy severityPolicy) {
        return new ProtocolLogEmitter(logger, payloadFormatter, severityPolicy);
    }

    private ProtocolLogEmitter(Logger logger, @Nullable ProtocolPayloadFormatter payloadFormatter,
            ProtocolLogSeverityPolicy severityPolicy) {
        this.logger = Assert.checkNotNullParam("logger", logger);
        this.payloadFormatter = payloadFormatter;
        this.severityPolicy = Assert.checkNotNullParam("severityPolicy", severityPolicy);
    }

    private static ProtocolLogSeverityPolicy fixedSeverity(Severity severity) {
        Severity checked = Assert.checkNotNullParam("severity", severity);
        return (event, operation, direction, kind) -> checked;
    }

    /** Returns the protocol log event name for a streaming event. */
    public static String streamingEventName(StreamingEventKind event) {
        if (event instanceof TaskStatusUpdateEvent) {
            return A2A_EVENT_TASK_STATE_CHANGE;
        }
        if (event instanceof TaskArtifactUpdateEvent) {
            return A2A_EVENT_TASK_ARTIFACT;
        }
        return A2A_EVENT_TASK_EVENT;
    }

    /** Emits a metadata-only protocol event. Observability never affects the protocol operation. */
    public void emit(String event, String operation, String direction, @Nullable ProtocolEventKind kind) {
        emit(event, operation, direction, kind, null);
    }

    /** Emits a protocol event and captures its payload when a formatter is configured. */
    public void emit(
            String event,
            String operation,
            String direction,
            @Nullable ProtocolEventKind kind,
            @Nullable Object payload) {
        emit(event, operation, direction, kind, payload, payload, ExtraAttributes.NONE);
    }

    /** Emits metadata derived from {@code attributesSource} without capturing it as the log body. */
    public void emitMetadata(
            String event,
            String operation,
            String direction,
            @Nullable ProtocolEventKind kind,
            @Nullable Object attributesSource) {
        emit(event, operation, direction, kind, attributesSource, null, ExtraAttributes.NONE);
    }

    /** Emits a failed operation or stream outcome with a stable error type and no payload. */
    public void emitFailure(String event, String operation, String direction, String errorType,
            @Nullable Object attributesSource) {
        emit(event, operation, direction, A2A_KIND_ERROR, attributesSource, null,
                new ExtraAttributes(null, null, errorType, null, null));
    }

    /** Emits the size of the returned page without logging its tasks or continuation token. */
    public void emitTaskListResponse(String direction, ListTasksParams request, int taskCount) {
        emitMetadata(A2A_EVENT_TASK_RESPONSE, A2AMethods.LIST_TASK_METHOD, direction, A2A_KIND_SUCCESS,
                new TaskListPage(request, taskCount));
    }

    /** Emits a response while containing failures from custom {@link EventKind#kind()} implementations. */
    public void emitResponse(String event, String operation, String direction, EventKind response) {
        try {
            emit(event, operation, direction, ProtocolEventKind.fromProtocolKind(response.kind()), response);
        } catch (RuntimeException ignored) {
            // Logging is best effort and must not interfere with protocol execution.
        }
    }

    /** Emits an individual notification outcome without exposing its destination or credentials. */
    public void emitNotificationDelivery(
            @Nullable String taskId, @Nullable String configId, boolean success) {
        emit(
                A2A_EVENT_NOTIFICATION_DELIVERY_ATTEMPT,
                "SendPushNotification",
                A2A_LOG_DIRECTION_OUTBOUND,
                success ? A2A_KIND_SUCCESS : A2A_KIND_FAILURE,
                null,
                null,
                new ExtraAttributes(taskId, configId, null, null, null));
    }

    /**
     * Emits an authorization decision as a server-side audit record.
     *
     * @param operation operation whose access was checked
     * @param taskId task the check applied to, or null when the operation is not task-scoped
     * @param errorType stable error classification, or null when access was granted
     */
    public void emitAuthorization(
            String operation, @Nullable String taskId, @Nullable String errorType) {
        emitAuthorization(operation, taskId, errorType, null);
    }

    /** Emits a permission decision and identifies the check that produced it. */
    public void emitAuthorization(String operation, @Nullable String taskId, @Nullable String errorType,
            @Nullable String check) {
        emit(
                A2A_EVENT_AUTHORIZATION,
                operation,
                A2A_LOG_DIRECTION_INBOUND,
                errorType == null ? A2A_KIND_ALLOW : A2A_KIND_DENY,
                null,
                null,
                new ExtraAttributes(taskId, null, errorType, null, check));
    }

    /** Emits the selected protocol binding without exposing its address. */
    public void emitNegotiation(String binding) {
        emit(A2AObservabilityNames.A2A_EVENT_NEGOTIATION, "SelectTransport", A2A_LOG_DIRECTION_OUTBOUND,
                ProtocolEventKind.SELECTED, null, null, new ExtraAttributes(null, null, null, binding, null));
    }

    private void emit(
            String event,
            String operation,
            String direction,
            @Nullable ProtocolEventKind kind,
            @Nullable Object attributesSource,
            @Nullable Object payload,
            ExtraAttributes extra) {
        try {
            Severity severity = Assert.checkNotNullParam("severity", severityPolicy.severity(event, operation, direction, kind));
            Context context = Context.current();
            if (!logger.isEnabled(severity, context)) {
                return;
            }
            LogRecordBuilder record =
                    logger.logRecordBuilder()
                            .setContext(context)
                            .setSeverity(severity)
                            .setSeverityText(severity.name())
                            .setEventName(event)
                            .setAttribute(A2AObservabilityNames.A2A_OPERATION_NAME, operation)
                            .setAttribute(A2AObservabilityNames.A2A_LOG_DIRECTION, direction);
            if (kind != null) {
                record.setAttribute(A2AObservabilityNames.A2A_EVENT_KIND, kind.value());
            }
            if (A2A_METHODS.contains(operation)) {
                record.setAttribute(A2AObservabilityNames.A2A_METHOD_NAME, operation);
            }
            addProtocolAttributes(record, attributesSource);
            put(record, A2AObservabilityNames.A2A_TASK_ID, extra.taskId());
            put(record, A2AObservabilityNames.A2A_NOTIFICATION_ID, extra.configId());
            put(record, A2AObservabilityNames.ERROR_TYPE, extra.errorType());
            put(record, A2AObservabilityNames.A2A_PROTOCOL_BINDING, extra.protocolBinding());
            put(record, A2AObservabilityNames.A2A_AUTHORIZATION_CHECK, extra.authorizationCheck());
            if (payloadFormatter != null && payload != null) {
                try {
                    ProtocolPayloadFormatter.Result formatted = payloadFormatter.format(payload);
                    record.setBody(formatted.text())
                            .setAttribute(
                                    A2AObservabilityNames.A2A_PAYLOAD_TRUNCATED,
                                    formatted.truncated());
                    if (formatted.projectedBytes() >= 0) {
                        record.setAttribute(
                                A2AObservabilityNames.A2A_PAYLOAD_PROJECTED_SIZE,
                                formatted.projectedBytes());
                    }
                } catch (RuntimeException ignored) {
                    record.setAttribute(A2AObservabilityNames.A2A_PAYLOAD_OMITTED, true);
                }
            }
            record.emit();
        } catch (RuntimeException ignored) {
            // Logging is best effort and must not interfere with protocol execution.
        }
    }

    private static void addProtocolAttributes(LogRecordBuilder record, @Nullable Object payload) {
        if (payload instanceof MessageSendParams params) {
            put(record, A2AObservabilityNames.A2A_TENANT, params.tenant());
            addProtocolAttributes(record, params.message());
        } else if (payload instanceof Message message) {
            put(record, A2AObservabilityNames.A2A_MESSAGE_ID, message.messageId());
            put(record, A2AObservabilityNames.A2A_TASK_ID, message.taskId());
            put(record, A2AObservabilityNames.A2A_CONTEXT_ID, message.contextId());
            put(record, A2AObservabilityNames.GENAI_CONVERSATION_ID, message.contextId());
        } else if (payload instanceof Task task) {
            put(record, A2AObservabilityNames.A2A_TASK_ID, task.id());
            put(record, A2AObservabilityNames.A2A_CONTEXT_ID, task.contextId());
            put(record, A2AObservabilityNames.GENAI_CONVERSATION_ID, task.contextId());
            put(record, A2AObservabilityNames.A2A_TASK_STATE, task.status().state().name());
        } else if (payload instanceof TaskStatusUpdateEvent status) {
            put(record, A2AObservabilityNames.A2A_TASK_ID, status.taskId());
            put(record, A2AObservabilityNames.A2A_CONTEXT_ID, status.contextId());
            put(record, A2AObservabilityNames.GENAI_CONVERSATION_ID, status.contextId());
            put(record, A2AObservabilityNames.A2A_TASK_STATE, status.status().state().name());
        } else if (payload instanceof TaskArtifactUpdateEvent artifact) {
            put(record, A2AObservabilityNames.A2A_TASK_ID, artifact.taskId());
            put(record, A2AObservabilityNames.A2A_CONTEXT_ID, artifact.contextId());
            put(record, A2AObservabilityNames.GENAI_CONVERSATION_ID, artifact.contextId());
            put(record, A2AObservabilityNames.A2A_ARTIFACT_ID, artifact.artifact().artifactId());
        } else if (payload instanceof TaskIdParams params) {
            addTaskRequestAttributes(record, params.id(), params.tenant());
        } else if (payload instanceof TaskQueryParams params) {
            addTaskRequestAttributes(record, params.id(), params.tenant());
        } else if (payload instanceof CancelTaskParams params) {
            addTaskRequestAttributes(record, params.id(), params.tenant());
        } else if (payload instanceof ListTasksParams params) {
            put(record, A2AObservabilityNames.GENAI_CONVERSATION_ID, params.contextId());
            put(record, A2AObservabilityNames.A2A_TENANT, params.tenant());
        } else if (payload instanceof TaskListPage page) {
            addProtocolAttributes(record, page.request());
            record.setAttribute(A2AObservabilityNames.A2A_TASK_LIST_COUNT, (long) page.taskCount());
        } else if (payload instanceof TaskPushNotificationConfig config) {
            addTaskRequestAttributes(record, config.taskId(), config.tenant());
            put(record, A2AObservabilityNames.A2A_NOTIFICATION_ID, config.id());
        } else if (payload instanceof GetTaskPushNotificationConfigParams params) {
            addTaskRequestAttributes(record, params.taskId(), params.tenant());
            put(record, A2AObservabilityNames.A2A_NOTIFICATION_ID, params.id());
        } else if (payload instanceof ListTaskPushNotificationConfigsParams params) {
            addTaskRequestAttributes(record, params.id(), params.tenant());
        } else if (payload instanceof DeleteTaskPushNotificationConfigParams params) {
            addTaskRequestAttributes(record, params.taskId(), params.tenant());
            put(record, A2AObservabilityNames.A2A_NOTIFICATION_ID, params.id());
        } else if (payload instanceof GetExtendedAgentCardParams params) {
            put(record, A2AObservabilityNames.A2A_TENANT, params.tenant());
        }
    }

    private static void addTaskRequestAttributes(LogRecordBuilder record, @Nullable String taskId, @Nullable String tenant) {
        put(record, A2AObservabilityNames.A2A_TASK_ID, taskId);
        put(record, A2AObservabilityNames.A2A_TENANT, tenant);
    }

    private static void put(LogRecordBuilder record, String key, @Nullable String value) {
        if (value != null) {
            record.setAttribute(key, value);
        }
    }

    /** Attributes that cannot be derived from a payload. Each is omitted when null. */
    private record ExtraAttributes(
            @Nullable String taskId, @Nullable String configId, @Nullable String errorType,
            @Nullable String protocolBinding, @Nullable String authorizationCheck) {
        private static final ExtraAttributes NONE = new ExtraAttributes(null, null, null, null, null);
    }

    private record TaskListPage(ListTasksParams request, int taskCount) {}
}
