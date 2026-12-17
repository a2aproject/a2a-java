package org.a2aproject.sdk.client.transport.spi.interceptors;

import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.util.CollectionCopies;
import org.a2aproject.sdk.util.Assert;
import org.jspecify.annotations.Nullable;

/** Applies tenant routing and the ordinary request interceptor chain. */
public final class ClientRequestInterceptors {
    private ClientRequestInterceptors() {
    }

    /** A request after tenant routing and interception. */
    public record RoutedRequest(@Nullable String tenant, PayloadAndHeaders payloadAndHeaders) {
    }

    /**
     * Inputs used to route and intercept a request. The transport supplies the operations
     * that set and validate the tenant on its payload.
     *
     * @param interceptors registered interceptors
     * @param destination configured recipient, if known
     * @param methodName protocol method
     * @param requestTenant tenant supplied by the request, if any
     * @param defaultTenant tenant supplied by the agent interface, if any
     * @param payload initial request payload
     * @param setTenant sets the selected tenant on the initial payload
     * @param validateTenant verifies and normalizes the tenant after interception
     * @param headers initial request headers
     * @param agentCard agent card, if available
     * @param context original call context, if available
     */
    public record Request(@Nullable List<ClientCallInterceptor> interceptors,
            @Nullable String destination, String methodName, @Nullable String requestTenant,
            @Nullable String defaultTenant, Object payload,
            BiFunction<Object, @Nullable String, Object> setTenant,
            BiFunction<Object, @Nullable String, Object> validateTenant,
            @Nullable Map<String, String> headers, @Nullable AgentCard agentCard,
            @Nullable ClientCallContext context) {
        public Request {
            Assert.checkNotNullParam("methodName", methodName);
            Assert.checkNotNullParam("payload", payload);
            Assert.checkNotNullParam("setTenant", setTenant);
            Assert.checkNotNullParam("validateTenant", validateTenant);
            interceptors = interceptors == null ? null : List.copyOf(interceptors);
            headers = CollectionCopies.unmodifiableNullableShallowMap(headers);
        }

        /** Creates a builder with the required method, payload, and tenant operations. */
        public static Builder builder(String methodName, Object payload,
                BiFunction<Object, @Nullable String, Object> setTenant,
                BiFunction<Object, @Nullable String, Object> validateTenant) {
            return new Builder(methodName, payload, setTenant, validateTenant);
        }

        /** Builder for request routing inputs. */
        public static final class Builder {
            private final String methodName;
            private final Object payload;
            private final BiFunction<Object, @Nullable String, Object> setTenant;
            private final BiFunction<Object, @Nullable String, Object> validateTenant;
            private @Nullable List<ClientCallInterceptor> interceptors;
            private @Nullable String destination;
            private @Nullable String requestTenant;
            private @Nullable String defaultTenant;
            private @Nullable Map<String, String> headers;
            private @Nullable AgentCard agentCard;
            private @Nullable ClientCallContext context;

            private Builder(String methodName, Object payload, BiFunction<Object, @Nullable String, Object> setTenant,
                    BiFunction<Object, @Nullable String, Object> validateTenant) {
                this.methodName = methodName;
                this.payload = payload;
                this.setTenant = setTenant;
                this.validateTenant = validateTenant;
            }

            public Builder interceptors(@Nullable List<ClientCallInterceptor> interceptors) {
                this.interceptors = interceptors;
                return this;
            }

            public Builder destination(@Nullable String destination) {
                this.destination = destination;
                return this;
            }

            public Builder requestTenant(@Nullable String requestTenant) {
                this.requestTenant = requestTenant;
                return this;
            }

            public Builder defaultTenant(@Nullable String defaultTenant) {
                this.defaultTenant = defaultTenant;
                return this;
            }

            public Builder headers(@Nullable Map<String, String> headers) {
                this.headers = headers;
                return this;
            }

            public Builder agentCard(@Nullable AgentCard agentCard) {
                this.agentCard = agentCard;
                return this;
            }

            public Builder context(@Nullable ClientCallContext context) {
                this.context = context;
                return this;
            }

            public Request build() {
                return new Request(interceptors, destination, methodName, requestTenant, defaultTenant, payload,
                        setTenant, validateTenant, headers, agentCard, context);
            }
        }
    }

    /** Runs routing before ordinary interceptors and rejects changes to the canonical tenant. */
    public static RoutedRequest apply(Request request) {
        String requestTenant = request.requestTenant();
        String initialTenant = requestTenant == null || requestTenant.isBlank() ? request.defaultTenant() : requestTenant;
        String selectedTenant = ClientRoutingInterceptor.selectTenant(request.interceptors(), request.destination(),
                request.methodName(), initialTenant, request.agentCard(), request.context());
        PayloadAndHeaders call = new PayloadAndHeaders(request.setTenant().apply(request.payload(), selectedTenant), request.headers());
        if (request.interceptors() != null) {
            for (ClientCallInterceptor interceptor : request.interceptors()) {
                if (!(interceptor instanceof ClientRoutingInterceptor)) {
                    String destination = request.destination();
                    if (interceptor instanceof org.a2aproject.sdk.client.transport.spi.interceptors.auth.AuthInterceptor auth
                            && destination != null) {
                        destination = auth.httpCredentialDestination(destination);
                    }
                    call = interceptor.intercept(destination, request.methodName(), call.getPayload(), call.getHeaders(),
                            request.agentCard(), request.context(), selectedTenant);
                    Object canonicalPayload = request.validateTenant().apply(call.getPayload(), selectedTenant);
                    if (canonicalPayload != call.getPayload()) {
                        call = new PayloadAndHeaders(canonicalPayload, call.getHeaders());
                    }
                }
            }
            for (ClientCallInterceptor interceptor : request.interceptors()) {
                if (interceptor instanceof org.a2aproject.sdk.client.transport.spi.interceptors.auth.AuthInterceptor auth
                        && request.destination() != null) {
                    auth.requireHttpAuthority(request.destination(), call.getHeaders());
                }
            }
        }
        return new RoutedRequest(selectedTenant, call);
    }
}
