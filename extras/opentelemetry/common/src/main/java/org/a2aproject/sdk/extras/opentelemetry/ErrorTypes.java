package org.a2aproject.sdk.extras.opentelemetry;

import org.a2aproject.sdk.spec.A2AError;
import org.a2aproject.sdk.spec.A2AErrorCodes;
import org.jspecify.annotations.Nullable;

public final class ErrorTypes {

    private ErrorTypes() {
    }

    /**
     * Returns the {@code error.type} value for a failed operation: the A2A error reason (for example
     * {@code TASK_NOT_FOUND}) when the error carries a known A2A error code, the code itself when it is not
     * known, and the exception class name when there is no A2A error.
     *
     * @param error the error that failed the operation, or a client exception caused by an A2A error
     * @return the value to record as {@code error.type}
     */
    public static String of(Throwable error) {
        A2AError a2aError = asA2AError(error);
        if (a2aError == null) {
            return error.getClass().getName();
        }
        A2AErrorCodes errorCode = A2AErrorCodes.fromCode(a2aError.getCode());
        return errorCode != null ? errorCode.name() : String.valueOf(a2aError.getCode());
    }

    private static @Nullable A2AError asA2AError(Throwable error) {
        if (error instanceof A2AError a2aError) {
            return a2aError;
        }
        if (error.getCause() instanceof A2AError cause) {
            return cause;
        }
        return null;
    }
}
