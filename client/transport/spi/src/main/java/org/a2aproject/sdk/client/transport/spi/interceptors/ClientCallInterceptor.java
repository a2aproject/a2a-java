package org.a2aproject.sdk.client.transport.spi.interceptors;

import java.util.Map;
import org.a2aproject.sdk.spec.AgentCard;
import org.jspecify.annotations.Nullable;

/**
 * An abstract base class for client-side call interceptors.
 * Interceptors can inspect and modify requests before they are sent,
 * which is ideal for concerns like authentication, logging, or tracing.
 */
public abstract class ClientCallInterceptor {

    /**
     * Intercept a client call before the request is sent.
     * <p>
     * For the built-in REST, gRPC and JSON-RPC transports, the initial payload is a protobuf
     * request builder. An earlier interceptor may replace
     * that payload with either a compatible builder or message, so interceptors shared across
     * transports should handle both forms. The concrete request type depends on the method.
     *
     * @param methodName the name of the protocol method (e.g., 'message/send')
     * @param payload the non-null request payload
     * @param headers the headers to use
     * @param agentCard the agent card (may be {@code null})
     * @param clientCallContext the {@code ClientCallContext} for this call (may be {@code null})
     * @param tenant the selected tenant, or null for an unscoped request
     * @return the potentially modified payload and headers; the payload must not be null
     */
    public abstract PayloadAndHeaders intercept(String methodName, Object payload, Map<String, String> headers,
            @Nullable AgentCard agentCard, @Nullable ClientCallContext clientCallContext, @Nullable String tenant);

    /**
     * Intercepts a request with its transport-selected credential destination. For gRPC this is
     * the trusted recipient of an SDK-managed binding, or the channel authority without one.
     */
    public PayloadAndHeaders intercept(@Nullable String destination, String methodName, Object payload,
            Map<String, String> headers, @Nullable AgentCard agentCard, @Nullable ClientCallContext context,
            @Nullable String tenant) {
        return intercept(methodName, payload, headers, agentCard, context, tenant);
    }
}
