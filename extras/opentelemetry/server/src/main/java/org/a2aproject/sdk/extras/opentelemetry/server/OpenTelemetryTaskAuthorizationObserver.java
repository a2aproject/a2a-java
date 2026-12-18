package org.a2aproject.sdk.extras.opentelemetry.server;

import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.function.Supplier;
import org.a2aproject.sdk.extras.opentelemetry.ProtocolLogEmitter;
import org.a2aproject.sdk.server.auth.TaskAuthorizationDecision;
import org.jspecify.annotations.Nullable;

/** Publishes server permission decisions through the optional protocol log emitter. */
@Singleton
public class OpenTelemetryTaskAuthorizationObserver {
    private final Supplier<@Nullable ProtocolLogEmitter> emitterSupplier;

    @Inject
    OpenTelemetryTaskAuthorizationObserver(Instance<ProtocolLogEmitter> emitters) {
        emitterSupplier = ProtocolLogEmitters.lazy(emitters);
    }

    void onDecision(@Observes TaskAuthorizationDecision decision) {
        ProtocolLogEmitter emitter = emitterSupplier.get();
        if (emitter != null) {
            emitter.emitAuthorization(decision.operation().name(), decision.taskId(),
                    decision.allowed() ? null : "authorization_denied", decision.check().name());
        }
    }
}
