package org.a2aproject.sdk.extras.opentelemetry;

import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_TASK_ID;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.A2A_TASK_STATE;
import static org.a2aproject.sdk.extras.opentelemetry.A2AObservabilityNames.GENAI_CONVERSATION_ID;

import io.opentelemetry.api.trace.Span;
import org.a2aproject.sdk.spec.ListTasksParams;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.StreamingEventKind;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskArtifactUpdateEvent;
import org.a2aproject.sdk.spec.TaskIdParams;
import org.a2aproject.sdk.spec.TaskStatusUpdateEvent;
import org.jspecify.annotations.Nullable;

/** Tracks single-valued attributes across a streaming operation. */
public final class A2AStreamAttributes {
    private final Value taskId = new Value();
    private final Value contextId = new Value();
    private final Value state = new Value();

    public A2AStreamAttributes(Object request) {
        if (request instanceof MessageSendParams params && params.message() != null) {
            taskId.add(params.message().taskId());
            contextId.add(params.message().contextId());
        } else if (request instanceof TaskIdParams params) {
            taskId.add(params.id());
        } else if (request instanceof ListTasksParams params) {
            contextId.add(params.contextId());
        }
    }

    public synchronized void observe(StreamingEventKind event) {
        if (event instanceof Task task) {
            taskId.add(task.id());
            contextId.add(task.contextId());
            state.add(task.status().state().name());
        } else if (event instanceof TaskStatusUpdateEvent update) {
            taskId.add(update.taskId());
            contextId.add(update.contextId());
            state.add(update.status().state().name());
        } else if (event instanceof TaskArtifactUpdateEvent update) {
            taskId.add(update.taskId());
            contextId.add(update.contextId());
        } else if (event instanceof Message message) {
            taskId.add(message.taskId());
            contextId.add(message.contextId());
        }
    }

    public synchronized void apply(Span span) {
        taskId.apply(span, A2A_TASK_ID);
        contextId.apply(span, GENAI_CONVERSATION_ID);
        state.apply(span, A2A_TASK_STATE);
    }

    private static final class Value {
        private @Nullable String value;
        private boolean multiple;

        void add(@Nullable String candidate) {
            if (candidate == null || multiple) {
                return;
            }
            if (value == null) {
                value = candidate;
            } else if (!value.equals(candidate)) {
                multiple = true;
            }
        }

        void apply(Span span, String name) {
            if (!multiple && value != null) {
                span.setAttribute(name, value);
            }
        }
    }
}
