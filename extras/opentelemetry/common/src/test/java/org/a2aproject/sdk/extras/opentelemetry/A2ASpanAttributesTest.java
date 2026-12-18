package org.a2aproject.sdk.extras.opentelemetry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanBuilder;
import java.util.List;
import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.spec.A2AError;
import org.a2aproject.sdk.spec.ListTasksParams;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatus;
import org.a2aproject.sdk.spec.TextPart;
import org.junit.jupiter.api.Test;

class A2ASpanAttributesTest {
    @Test
    void recordsRequestAndResponseAttributes() {
        Message message = Message.builder().messageId("message-1").contextId("context-1")
                .role(Message.Role.ROLE_USER).parts(List.of(new TextPart("hello"))).build();
        MessageSendParams request = new MessageSendParams(message, null, null, "tenant-1");
        Task response = Task.builder().id("task-1").contextId("context-1")
                .status(new TaskStatus(TaskState.TASK_STATE_WORKING)).build();
        SpanBuilder builder = mock(SpanBuilder.class);
        Span span = mock(Span.class);

        A2ASpanAttributes.request(builder, request, true);
        A2ASpanAttributes.response(span, request, response);

        verify(builder).setAttribute("a2a.message.id", "message-1");
        verify(builder).setAttribute("a2a.tenant", "tenant-1");
        verify(span).setAttribute("a2a.task.id", "task-1");
        verify(span).setAttribute("a2a.task.state", "TASK_STATE_WORKING");
        verify(span).setAttribute("gen_ai.conversation.id", "context-1");
    }

    @Test
    void omitsIdentifiersWhenRequestAndResponseDisagree() {
        Message message = Message.builder().messageId("message-1").taskId("task-1").contextId("context-1")
                .role(Message.Role.ROLE_USER).parts(List.of(new TextPart("hello"))).build();
        MessageSendParams request = new MessageSendParams(message, null, null, null);
        Task response = Task.builder().id("task-2").contextId("context-2")
                .status(new TaskStatus(TaskState.TASK_STATE_COMPLETED)).build();
        SpanBuilder builder = mock(SpanBuilder.class);
        Span span = mock(Span.class);

        A2ASpanAttributes.request(builder, request, true);
        A2ASpanAttributes.response(span, request, response);

        verify(builder, never()).setAttribute(eq("a2a.task.id"), anyString());
        verify(span, never()).setAttribute(eq("a2a.task.id"), anyString());
        verify(span, never()).setAttribute(eq("gen_ai.conversation.id"), anyString());
    }

    @Test
    void usesStableErrorCodeOrExceptionClass() {
        assertEquals("-32001", A2ASpanAttributes.errorType(new A2AError(-32001, "details vary", null)));
        A2AClientException wrapper = new A2AClientException(new A2AClientException(new A2AError(-32001, "details vary", null)));
        assertEquals("-32001", A2ASpanAttributes.errorType(wrapper));
        assertEquals(A2AClientException.class.getName(),
                A2ASpanAttributes.errorType(new A2AClientException(new IllegalStateException("details vary"))));
        assertEquals(IllegalStateException.class.getName(), A2ASpanAttributes.errorType(new IllegalStateException("details vary")));
    }

    @Test
    void streamingOmitsFieldsWithMultipleValues() {
        Message message = Message.builder().messageId("message-1").taskId("task-1").contextId("context-1")
                .role(Message.Role.ROLE_USER).parts(List.of(new TextPart("hello"))).build();
        A2AStreamAttributes attributes = new A2AStreamAttributes(new MessageSendParams(message, null, null, null));
        attributes.observe(Task.builder().id("task-1").contextId("context-1")
                .status(new TaskStatus(TaskState.TASK_STATE_WORKING)).build());
        attributes.observe(Task.builder().id("task-1").contextId("context-1")
                .status(new TaskStatus(TaskState.TASK_STATE_COMPLETED)).build());
        Span span = mock(Span.class);

        attributes.apply(span);

        verify(span).setAttribute("a2a.task.id", "task-1");
        verify(span).setAttribute("gen_ai.conversation.id", "context-1");
        verify(span, never()).setAttribute(eq("a2a.task.state"), anyString());
    }

    @Test
    void listResponseOmitsDistinctTaskIds() {
        Task first = Task.builder().id("task-1").contextId("context-1")
                .status(new TaskStatus(TaskState.TASK_STATE_WORKING)).build();
        Task second = Task.builder().id("task-2").contextId("context-1")
                .status(new TaskStatus(TaskState.TASK_STATE_WORKING)).build();
        Span span = mock(Span.class);

        A2ASpanAttributes.listResponse(span, mock(ListTasksParams.class), List.of(first, second));

        verify(span, never()).setAttribute(eq("a2a.task.id"), anyString());
        verify(span).setAttribute("a2a.task.state", "TASK_STATE_WORKING");
        verify(span).setAttribute("gen_ai.conversation.id", "context-1");
    }
}
