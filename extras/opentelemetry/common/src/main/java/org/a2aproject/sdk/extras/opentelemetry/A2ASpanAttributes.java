package org.a2aproject.sdk.extras.opentelemetry;

import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_MESSAGE_ID;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_TASK_ID;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_TASK_STATE;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_TENANT;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_CONVERSATION_ID;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanBuilder;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.spec.A2AError;
import org.a2aproject.sdk.spec.CancelTaskParams;
import org.a2aproject.sdk.spec.DeleteTaskPushNotificationConfigParams;
import org.a2aproject.sdk.spec.GetExtendedAgentCardParams;
import org.a2aproject.sdk.spec.GetTaskPushNotificationConfigParams;
import org.a2aproject.sdk.spec.ListTaskPushNotificationConfigsParams;
import org.a2aproject.sdk.spec.ListTasksParams;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskIdParams;
import org.a2aproject.sdk.spec.TaskPushNotificationConfig;
import org.a2aproject.sdk.spec.TaskQueryParams;
import org.jspecify.annotations.Nullable;

/** A2A semantic attributes available at the client transport and request-handler layers. */
public final class A2ASpanAttributes {
    private A2ASpanAttributes() {}

    public static void request(SpanBuilder builder, Object request, boolean deferIdentifiers) {
        @Nullable String taskId = null;
        @Nullable String tenant = null;
        @Nullable String conversationId = null;
        if (request instanceof MessageSendParams params) {
            Message message = params.message();
            if (message != null) {
                if (message.messageId() != null) {
                    builder.setAttribute(A2A_MESSAGE_ID, message.messageId());
                }
                taskId = message.taskId();
                conversationId = message.contextId();
            }
            tenant = params.tenant();
        } else if (request instanceof TaskQueryParams params) {
            taskId = params.id();
            tenant = params.tenant();
        } else if (request instanceof CancelTaskParams params) {
            taskId = params.id();
            tenant = params.tenant();
        } else if (request instanceof TaskIdParams params) {
            taskId = params.id();
            tenant = params.tenant();
        } else if (request instanceof TaskPushNotificationConfig params) {
            taskId = params.taskId();
            tenant = params.tenant();
        } else if (request instanceof GetTaskPushNotificationConfigParams params) {
            taskId = params.taskId();
            tenant = params.tenant();
        } else if (request instanceof DeleteTaskPushNotificationConfigParams params) {
            taskId = params.taskId();
            tenant = params.tenant();
        } else if (request instanceof ListTaskPushNotificationConfigsParams params) {
            taskId = params.id();
            tenant = params.tenant();
        } else if (request instanceof ListTasksParams params) {
            conversationId = params.contextId();
            tenant = params.tenant();
        } else if (request instanceof GetExtendedAgentCardParams params) {
            tenant = params.tenant();
        }
        if (!deferIdentifiers && taskId != null) {
            builder.setAttribute(A2A_TASK_ID, taskId);
        }
        if (!deferIdentifiers && conversationId != null) {
            builder.setAttribute(GENAI_CONVERSATION_ID, conversationId);
        }
        if (tenant != null) {
            builder.setAttribute(A2A_TENANT, tenant);
        }
    }

    public static void response(Span span, Object request, @Nullable Object response) {
        @Nullable String requestTask = null;
        @Nullable String requestConversation = null;
        if (request instanceof MessageSendParams params && params.message() != null) {
            requestTask = params.message().taskId();
            requestConversation = params.message().contextId();
        } else if (request instanceof TaskQueryParams params) {
            requestTask = params.id();
        } else if (request instanceof CancelTaskParams params) {
            requestTask = params.id();
        } else if (request instanceof TaskPushNotificationConfig params) {
            requestTask = params.taskId();
        } else if (request instanceof GetTaskPushNotificationConfigParams params) {
            requestTask = params.taskId();
        }
        @Nullable String responseTask = null;
        @Nullable String responseConversation = null;
        if (response instanceof Task task) {
            responseTask = task.id();
            responseConversation = task.contextId();
            if (task.status() != null && task.status().state() != null) {
                span.setAttribute(A2A_TASK_STATE, task.status().state().name());
            }
        } else if (response instanceof Message message) {
            responseTask = message.taskId();
            responseConversation = message.contextId();
        } else if (response instanceof TaskPushNotificationConfig config) {
            responseTask = config.taskId();
        }
        @Nullable String task = singleValue(requestTask, responseTask);
        @Nullable String conversation = singleValue(requestConversation, responseConversation);
        if (task != null) {
            span.setAttribute(A2A_TASK_ID, task);
        }
        if (conversation != null) {
            span.setAttribute(GENAI_CONVERSATION_ID, conversation);
        }
    }

    private static @Nullable String singleValue(@Nullable String first, @Nullable String second) {
        if (first == null) {
            return second;
        }
        return second == null || first.equals(second) ? first : null;
    }

    public static void listResponse(Span span, ListTasksParams request, @Nullable List<Task> tasks) {
        A2AStreamAttributes attributes = new A2AStreamAttributes(request);
        if (tasks != null) {
            for (Task task : tasks) {
                attributes.observe(task);
            }
        }
        attributes.apply(span);
    }

    public static String errorType(Throwable error) {
        if (error instanceof A2AError a2aError) {
            return a2aError.getCode().toString();
        }
        if (error instanceof A2AClientException) {
            Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
            for (Throwable cause = error.getCause(); cause != null && visited.add(cause); cause = cause.getCause()) {
                if (cause instanceof A2AError a2aError) {
                    return a2aError.getCode().toString();
                }
            }
        }
        return error.getClass().getName();
    }
}
