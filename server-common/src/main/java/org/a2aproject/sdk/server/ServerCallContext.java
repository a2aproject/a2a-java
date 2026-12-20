package org.a2aproject.sdk.server;

import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.a2aproject.sdk.server.auth.User;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.util.Utils;
import org.jspecify.annotations.Nullable;

public class ServerCallContext {
    private static final String EFFECTIVE_AGENT_CARD_KEY = ServerCallContext.class.getName() + ".effectiveAgentCard";
    /**
     * Key for transport protocol type in the state map.
     * Value should be a {@link org.a2aproject.sdk.spec.TransportProtocol} instance.
     */
    public static final String TRANSPORT_KEY = "transport";

    /**
     * Key for context ID validation mode in the state map.
     * Value should be a {@link Boolean}.
     * If true or absent, strict validation is enabled (v1.0 behavior).
     * If false, context ID mismatch validation is skipped (v0.3 compatibility).
     */
    public static final String STRICT_CONTEXT_VALIDATION_KEY = "strictContextValidation";

    /**
     * Key for an execution wrapper in the state map.
     * Value should be a {@link java.util.function.UnaryOperator UnaryOperator&lt;Runnable&gt;} that wraps
     * the agent execution runnable. Used by gRPC transport to fork the inbound call's context
     * so that agent outbound calls are isolated from inbound cancellation.
     */
    public static final String EXECUTION_WRAPPER_KEY = "executionWrapper";

    private final Map<String, Object> state;
    private final User user;
    private final Set<String> requestedExtensions;
    private final Set<String> activatedExtensions;
    private final @Nullable String requestedProtocolVersion;
    private volatile @Nullable Runnable eventConsumerCancelCallback;

    public ServerCallContext(User user, Map<String, Object> state, Set<String> requestedExtensions) {
        this(user, state, requestedExtensions, null);
    }

    public ServerCallContext(User user, Map<String, Object> state, Set<String> requestedExtensions, @Nullable String requestedProtocolVersion) {
        this.user = user;
        this.state = new ConcurrentHashMap<>();
        this.state.putAll(state);
        this.requestedExtensions = new HashSet<>(requestedExtensions);
        // Always starts empty, populated later by application code. Concurrent because the agent
        // activates extensions on its own thread while the transport reads them for the response.
        this.activatedExtensions = ConcurrentHashMap.newKeySet();
        this.requestedProtocolVersion = requestedProtocolVersion;
    }

    public Map<String, Object> getState() {
        return state;
    }

    /** Atomically attaches a card; only the same canonical tenant and card instance may be reattached. */
    public void attachEffectiveAgentCard(@Nullable String tenant, AgentCard card) {
        String normalizedTenant = Utils.canonicalizeTenant(tenant);
        state.compute(EFFECTIVE_AGENT_CARD_KEY, (key, oldValue) -> {
            EffectiveAgentCard next = new EffectiveAgentCard(normalizedTenant, card);
            if (oldValue == null) {
                return next;
            }
            if (oldValue instanceof EffectiveAgentCard current
                    && Objects.equals(current.tenant(), next.tenant())
                    && current.card() == next.card()) {
                return current;
            }
            throw new IllegalStateException("Conflicting effective Agent Card");
        });
    }

    /** Returns the v1 effective card, or null when no request policy has attached one. */
    public @Nullable EffectiveAgentCard getEffectiveAgentCard() {
        Object value = state.get(EFFECTIVE_AGENT_CARD_KEY);
        return value instanceof EffectiveAgentCard card ? card : null;
    }

    public User getUser() {
        return user;
    }

    public Set<String> getRequestedExtensions() {
        return new HashSet<>(requestedExtensions);
    }

    public Set<String> getActivatedExtensions() {
        return new HashSet<>(activatedExtensions);
    }

    /**
     * Marks an extension as activated for this request.
     *
     * <p>The JSON-RPC and REST transports return the activated extensions in the {@code A2A-Extensions}
     * response header. A streaming response sends its headers with the first event, so activate extensions
     * before emitting it: later activations are not returned to the client.
     *
     * @param extensionUri the URI of the extension
     */
    public void activateExtension(String extensionUri) {
        activatedExtensions.add(extensionUri);
    }

    public void deactivateExtension(String extensionUri) {
        activatedExtensions.remove(extensionUri);
    }

    public boolean isExtensionActivated(String extensionUri) {
        return activatedExtensions.contains(extensionUri);
    }

    public boolean isExtensionRequested(String extensionUri) {
        return requestedExtensions.contains(extensionUri);
    }

    public @Nullable String getRequestedProtocolVersion() {
        return requestedProtocolVersion;
    }

    /**
     * Sets the callback to be invoked when the client disconnects or the call is cancelled.
     * <p>
     * This callback is typically used to stop the EventConsumer polling loop when a client
     * disconnects from a streaming endpoint. The callback is invoked by transport layers
     * (JSON-RPC over HTTP/SSE, REST over HTTP/SSE, gRPC streaming) when they detect that
     * the client has closed the connection.
     * </p>
     * <p>
     * <strong>Thread Safety:</strong> The callback may be invoked from any thread, depending
     * on the transport implementation. Implementations should be thread-safe.
     * </p>
     * <strong>Example Usage:</strong>
     * <pre>{@code
     * EventConsumer consumer = new EventConsumer(queue);
     * context.setEventConsumerCancelCallback(consumer::cancel);
     * }</pre>
     *
     * @param callback the callback to invoke on client disconnect, or null to clear any existing callback
     * @see #invokeEventConsumerCancelCallback()
     */
    public void setEventConsumerCancelCallback(@Nullable Runnable callback) {
        this.eventConsumerCancelCallback = callback;
    }

    /**
     * Invokes the EventConsumer cancel callback if one has been set.
     * <p>
     * This method is called by transport layers when a client disconnects or cancels a
     * streaming request. It triggers the callback registered via
     * {@link #setEventConsumerCancelCallback(Runnable)}, which typically stops the
     * EventConsumer polling loop.
     * </p>
     * <p>
     * <strong>Transport-Specific Behavior:</strong>
     * </p>
     * <ul>
     *   <li><strong>JSON-RPC/REST over HTTP/SSE:</strong> Called from Vert.x
     *       {@code HttpServerResponse.closeHandler()} when the SSE connection is closed</li>
     *   <li><strong>gRPC streaming:</strong> Called from gRPC
     *       {@code Context.CancellationListener.cancelled()} when the call is cancelled</li>
     * </ul>
     * <p>
     * <strong>Thread Safety:</strong> This method is thread-safe. The callback is stored
     * in a volatile field and null-checked before invocation to prevent race conditions.
     * </p>
     * <p>
     * If no callback has been set, this method does nothing (no-op).
     * </p>
     *
     * @see #setEventConsumerCancelCallback(Runnable)
     * @see org.a2aproject.sdk.server.events.EventConsumer#cancel()
     */
    public void invokeEventConsumerCancelCallback() {
        Runnable callback = this.eventConsumerCancelCallback;
        if (callback != null) {
            callback.run();
        }
    }
}
