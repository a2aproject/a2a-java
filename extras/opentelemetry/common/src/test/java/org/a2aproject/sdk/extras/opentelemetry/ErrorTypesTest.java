package org.a2aproject.sdk.extras.opentelemetry;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.spec.A2AError;
import org.a2aproject.sdk.spec.InvalidParamsError;
import org.a2aproject.sdk.spec.TaskNotFoundError;
import org.junit.jupiter.api.Test;

class ErrorTypesTest {

    @Test
    void usesA2AErrorReason() {
        assertEquals("TASK_NOT_FOUND", ErrorTypes.of(new TaskNotFoundError()));
        assertEquals("INVALID_PARAMS", ErrorTypes.of(new InvalidParamsError()));
    }

    @Test
    void usesCodeForUnknownA2AError() {
        assertEquals("-31000", ErrorTypes.of(new A2AError(-31000, "Custom error", null)));
    }

    @Test
    void usesReasonOfClientExceptionCause() {
        assertEquals("TASK_NOT_FOUND",
                ErrorTypes.of(new A2AClientException("Task not found", new TaskNotFoundError())));
    }

    @Test
    void usesClassNameWithoutA2AError() {
        assertEquals(A2AClientException.class.getName(), ErrorTypes.of(new A2AClientException("Connection refused")));
        assertEquals(IllegalStateException.class.getName(), ErrorTypes.of(new IllegalStateException("boom")));
    }
}
