package org.a2aproject.sdk.extras.opentelemetry;

import io.opentelemetry.api.logs.Severity;
import org.jspecify.annotations.Nullable;

/** Selects the severity of a protocol log event. Implementations must be thread-safe. */
@FunctionalInterface
public interface ProtocolLogSeverityPolicy {
    /** Returns the severity for an event using its metadata, without inspecting its payload. */
    Severity severity(String event, String operation, String direction, @Nullable ProtocolEventKind kind);

    /** Errors and failures are ERROR, denials are WARN, and other events are DEBUG. */
    static Severity defaultSeverity(String event, String operation, String direction, @Nullable ProtocolEventKind kind) {
        if (kind == ProtocolEventKind.ERROR || kind == ProtocolEventKind.FAILURE) {
            return Severity.ERROR;
        }
        return kind == ProtocolEventKind.DENY ? Severity.WARN : Severity.DEBUG;
    }
}
