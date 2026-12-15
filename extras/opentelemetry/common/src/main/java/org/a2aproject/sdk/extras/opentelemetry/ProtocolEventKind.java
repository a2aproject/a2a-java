package org.a2aproject.sdk.extras.opentelemetry;

import org.jspecify.annotations.Nullable;

/** Supported values of the {@code a2a.event.kind} telemetry attribute. */
public enum ProtocolEventKind {
    ALLOW("allow"),
    ARTIFACT_UPDATE("artifactUpdate"),
    CANCEL("cancel"),
    COMPLETE("complete"),
    CREATED("created"),
    DELETED("deleted"),
    DENY("deny"),
    ERROR("error"),
    FAILURE("failure"),
    MESSAGE("message"),
    OTHER("other"),
    REQUESTED("requested"),
    SELECTED("selected"),
    STATUS_UPDATE("statusUpdate"),
    SUCCESS("success"),
    TASK("task");

    private final String value;

    ProtocolEventKind(String value) {
        this.value = value;
    }

    /** Returns the value used on exported spans and log records. */
    public String value() {
        return value;
    }

    /** Maps protocol event discriminators to the supported telemetry kinds. */
    public static ProtocolEventKind fromProtocolKind(@Nullable String kind) {
        if (kind == null) {
            return OTHER;
        }
        return switch (kind) {
            case "message" -> MESSAGE;
            case "task" -> TASK;
            case "statusUpdate" -> STATUS_UPDATE;
            case "artifactUpdate" -> ARTIFACT_UPDATE;
            default -> OTHER;
        };
    }
}
