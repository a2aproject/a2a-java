package org.a2aproject.sdk.spec;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class A2AErrorCodesTest {
    @Test
    void mapsA2aErrorsAccordingToVersion100() {
        assertEquals(409, A2AErrorCodes.TASK_NOT_CANCELABLE.httpCode());
        assertEquals("UNIMPLEMENTED", A2AErrorCodes.PUSH_NOTIFICATION_NOT_SUPPORTED.grpcStatus());
        assertEquals("UNIMPLEMENTED", A2AErrorCodes.UNSUPPORTED_OPERATION.grpcStatus());
        assertEquals(415, A2AErrorCodes.CONTENT_TYPE_NOT_SUPPORTED.httpCode());
        assertEquals(502, A2AErrorCodes.INVALID_AGENT_RESPONSE.httpCode());
        assertEquals("UNIMPLEMENTED", A2AErrorCodes.VERSION_NOT_SUPPORTED.grpcStatus());
    }

    @Test
    void errorTypeUsesA2AErrorReason() {
        assertEquals("TASK_NOT_FOUND", A2AErrorCodes.errorType(new TaskNotFoundError()));
        assertEquals("INVALID_PARAMS", A2AErrorCodes.errorType(new InvalidParamsError()));
    }

    @Test
    void errorTypeUsesCodeForUnknownA2AError() {
        assertEquals("-31000", A2AErrorCodes.errorType(new A2AError(-31000, "Custom error", null)));
    }

    @Test
    void errorTypeUsesReasonOfClientExceptionCause() {
        assertEquals("TASK_NOT_FOUND",
                A2AErrorCodes.errorType(new A2AClientException("Task not found", new TaskNotFoundError())));
    }

    @Test
    void errorTypeUsesClassNameWithoutA2AError() {
        assertEquals(A2AClientException.class.getName(),
                A2AErrorCodes.errorType(new A2AClientException("Connection refused")));
        assertEquals(IllegalStateException.class.getName(), A2AErrorCodes.errorType(new IllegalStateException("boom")));
    }
}
