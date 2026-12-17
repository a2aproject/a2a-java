package org.a2aproject.sdk.compat03.client.transport.spi.interceptors;

import java.util.Map;

import org.a2aproject.sdk.compat03.spec.AgentCard_v0_3;
import org.jspecify.annotations.Nullable;

/**
 * An abstract base class for client-side call interceptors.
 * Interceptors can inspect and modify requests before they are sent,
 * which is ideal for concerns like authentication, logging, or tracing.
 */
public abstract class ClientCallInterceptor_v0_3 {

    /**
     * Intercept a client call before the request is sent.
     *
     * @param methodName the name of the protocol method (e.g., 'message/send')
     * @param payload the request payload
     * @param headers the headers to use
     * @param agentCard the agent card (may be {@code null})
     * @param clientCallContext the {@code ClientCallContext} for this call (may be {@code null})
     * @return the potentially modified payload and headers
     */
    public abstract PayloadAndHeaders_v0_3 intercept(String methodName, Object payload, Map<String, String> headers,
                                                     AgentCard_v0_3 agentCard, @Nullable ClientCallContext_v0_3 clientCallContext);
    /**
     * Intercept a call with its transport-selected destination. For gRPC this is the trusted
     * recipient of an SDK-managed binding, or the channel authority without one. Existing interceptors
     * continue to receive calls through the legacy overload.
     *
     * @param destination trusted destination, or null when unavailable
     * @param methodName protocol method
     * @param payload request payload
     * @param headers request headers
     * @param agentCard agent card
     * @param clientCallContext call context
     * @return modified payload and headers
     */
    public PayloadAndHeaders_v0_3 intercept(@Nullable String destination, String methodName, Object payload,
            Map<String, String> headers, AgentCard_v0_3 agentCard, @Nullable ClientCallContext_v0_3 clientCallContext) {
        return intercept(methodName, payload, headers, agentCard, clientCallContext);
    }
}
