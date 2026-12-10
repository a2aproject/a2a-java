package org.a2aproject.sdk.client.http;

import java.io.IOException;
import java.net.URISyntaxException;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

import static org.a2aproject.sdk.util.Assert.checkNotNullParam;

import org.a2aproject.sdk.client.http.A2AHttpClientFactory.ClientSelection;
import org.a2aproject.sdk.grpc.utils.JSONRPCUtils;
import org.a2aproject.sdk.grpc.utils.ProtoUtils;
import org.a2aproject.sdk.jsonrpc.common.json.JsonProcessingException;
import org.a2aproject.sdk.spec.A2AClientError;
import org.a2aproject.sdk.spec.A2AClientHTTPError;
import org.a2aproject.sdk.spec.A2AClientJSONError;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.util.Utils;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Utility for fetching agent cards from A2A agents.
 *
 * <p>
 * Retrieves agent cards from the standard {@code /.well-known/agent-card.json} endpoint
 * with support for tenant-specific paths and authentication headers.
 *
 * <h2>Features</h2>
 * <ul>
 * <li>Standard agent card endpoint discovery ({@code /.well-known/agent-card.json})</li>
 * <li>Tenant-specific path support ({@code /.well-known/{tenant}/agent-card.json})</li>
 * <li>Custom card path support for non-standard agent card locations</li>
 * <li>Custom authentication header injection</li>
 * <li>Pluggable HTTP client via {@link A2AHttpClientFactory}</li>
 * </ul>
 *
 * <h2>Usage Examples</h2>
 * <pre>{@code
 * // Basic usage - fetch the agent card from a base URL
 * A2ACardResolver resolver = A2ACardResolver.builder()
 *     .baseUrl("http://localhost:9999")
 *     .build();
 * AgentCard card = resolver.getAgentCard();
 *
 * // With tenant — fetches from /.well-known/my-tenant/agent-card.json
 * A2ACardResolver resolver = A2ACardResolver.builder()
 *     .baseUrl("http://localhost:9999")
 *     .tenant("my-tenant")
 *     .build();
 * AgentCard card = resolver.getAgentCard();
 *
 * // With custom HTTP client and authentication
 * A2AHttpClient httpClient = A2AHttpClientFactory.create();
 * A2ACardResolver resolver = A2ACardResolver.builder()
 *     .httpClient(httpClient)
 *     .baseUrl("http://localhost:9999")
 *     .tenant("my-tenant")
 *     .authHeader("Authorization", "Bearer token")
 *     .build();
 * AgentCard card = resolver.getAgentCard();
 *
 * // With a custom agent card path
 * A2ACardResolver resolver = A2ACardResolver.builder()
 *     .baseUrl("http://localhost:9999")
 *     .agentCardPath("/custom/agent.json")
 *     .build();
 * AgentCard card = resolver.getAgentCard();
 *
 * // Using a complete URL (e.g., with path prefix like /spec03)
 * A2ACardResolver resolver = A2ACardResolver.builder()
 *     .baseUrl("https://example.com/spec03")
 *     .build();
 * AgentCard card = resolver.getAgentCard();
 * }</pre>
 *
 * @see AgentCard
 * @see A2AHttpClient
 */
public class A2ACardResolver {

    private static final Logger LOGGER = LoggerFactory.getLogger(A2ACardResolver.class);

    private final @Nullable A2AHttpClient httpClient;
    private final Supplier<ClientSelection> defaultClientFactory;
    private final String cardUrl;
    private final @Nullable String fallbackUrl;
    private final @Nullable Map<String, String> authHeaders;

    private A2ACardResolver(@Nullable A2AHttpClient httpClient, Supplier<ClientSelection> defaultClientFactory, String baseUrl, @Nullable String tenant, @Nullable String agentCardPath, @Nullable Map<String, String> authHeaders) throws A2AClientError {
        checkNotNullParam("baseUrl", baseUrl);
        this.httpClient = httpClient;
        this.defaultClientFactory = defaultClientFactory;
        try {
            // Strip any well-known suffix from baseUrl so that a full card URL like
            // https://host/.well-known/agent-card.json doesn't produce a malformed path.
            String cleanBase = Utils.stripWellKnownSuffix(baseUrl);
            ResolvedUrls resolved = resolveUrls(cleanBase, baseUrl, tenant, agentCardPath);
            this.cardUrl = resolved.cardUrl();
            this.fallbackUrl = resolved.fallbackUrl();
        } catch (URISyntaxException e) {
            throw new A2AClientError("Invalid agent URL", e);
        }
        this.authHeaders = authHeaders != null ? Map.copyOf(authHeaders) : null;
        LOGGER.debug("Initialized A2ACardResolver with cardUrl={}", cardUrl);
    }

    /**
     * Creates a new builder for constructing an A2ACardResolver.
     *
     * @return a new builder instance
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Builder for creating A2ACardResolver instances with a fluent API.
     */
    public static class Builder {

        private @Nullable A2AHttpClient httpClient;
        private Supplier<ClientSelection> defaultClientFactory =
                () -> A2AHttpClientFactory.createWithOwnership(A2AHttpClientConfiguration.DEFAULT);
        private @Nullable String baseUrl;
        private @Nullable String tenant;
        private @Nullable String agentCardPath;
        private @Nullable Map<String, String> authHeaders;

        private Builder() {
        }

        /**
         * Sets the HTTP client to use for fetching agent cards. The resolver never closes it.
         * If not called, each {@link A2ACardResolver#getAgentCard()} call takes a client from
         * {@link A2AHttpClientFactory} and closes it afterwards, unless its provider keeps the
         * ownership of the client.
         *
         * @param httpClient the HTTP client to use
         * @return this builder
         */
        public Builder httpClient(A2AHttpClient httpClient) {
            this.httpClient = httpClient;
            return this;
        }

        /** Replaces the factory that supplies a client when none was set. */
        Builder defaultClientFactory(Supplier<ClientSelection> defaultClientFactory) {
            this.defaultClientFactory = defaultClientFactory;
            return this;
        }

        /**
         * Sets the base URL for the agent.
         *
         * @param baseUrl the base URL, must not be null
         * @return this builder
         */
        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        /**
         * Sets the tenant path to use when fetching the agent card.
         *
         * @param tenant the tenant path, may be null for no tenant
         * @return this builder
         */
        public Builder tenant(@Nullable String tenant) {
            this.tenant = tenant;
            return this;
        }

        /**
         * Sets a custom agent card path relative to the base URL.
         *
         * @param agentCardPath the custom agent card path; if null or empty, defaults to
         *                      {@code /.well-known/agent-card.json}
         * @return this builder
         */
        public Builder agentCardPath(@Nullable String agentCardPath) {
            this.agentCardPath = agentCardPath;
            return this;
        }

        /**
         * Sets the authentication headers to use when fetching the agent card.
         *
         * @param authHeaders the authentication headers, may be null
         * @return this builder
         */
        public Builder authHeaders(@Nullable Map<String, String> authHeaders) {
            if (authHeaders != null) {
                this.authHeaders = new HashMap<>(authHeaders);
            }
            return this;
        }

        /**
         * Adds a single authentication header.
         *
         * @param name the header name
         * @param value the header value
         * @return this builder
         */
        public Builder authHeader(String name, String value) {
            if (this.authHeaders == null) {
                this.authHeaders = new HashMap<>();
            }
            this.authHeaders.put(name, value);
            return this;
        }

        /**
         * Builds the A2ACardResolver instance.
         *
         * @return a new A2ACardResolver
         * @throws A2AClientError if the configuration is invalid
         * @throws IllegalArgumentException if baseUrl is null
         */
        public A2ACardResolver build() throws A2AClientError {
            if (baseUrl == null) {
                throw new IllegalArgumentException("baseUrl must not be null");
            }
            return new A2ACardResolver(httpClient, defaultClientFactory, baseUrl, tenant, agentCardPath, authHeaders);
        }
    }

    /**
     * Fetches the agent card for this resolver's configured agent.
     *
     * <p>Fetches from the custom {@code agentCardPath} when one was supplied, otherwise fetches
     * from the standard {@code /.well-known/agent-card.json} (or tenant-specific variant) endpoint.
     * When no custom path was provided and the computed card URL differs from the originally
     * supplied base URL, a 404 response from the primary URL triggers a single retry against
     * the original base URL before propagating the error.
     *
     * @return the agent card
     * @throws A2AClientHTTPError If the server returns a non-2xx response (carries status, body, and headers)
     * @throws A2AClientError If a network error occurs fetching the card
     * @throws A2AClientJSONError If the response body cannot be decoded as JSON or validated
     * against the AgentCard schema
     */
    public AgentCard getAgentCard() throws A2AClientError, A2AClientJSONError {
        if (httpClient != null) {
            return getAgentCard(httpClient);
        }
        // No client was supplied, so this request gets its own and releases it afterwards.
        try (ClientSelection selection = defaultClientFactory.get()) {
            return getAgentCard(selection.client());
        }
    }

    private AgentCard getAgentCard(A2AHttpClient client) throws A2AClientError, A2AClientJSONError {
        LOGGER.debug("Fetching agent card from URL: {}", cardUrl);
        try {
            return fetchAgentCard(client, cardUrl);
        } catch (A2AClientHTTPError e) {
            if (fallbackUrl != null && e.getCode() == 404) {
                LOGGER.debug("Failed to fetch agent card from {} (status {}); retrying with provided URL: {}", cardUrl, e.getCode(), fallbackUrl);
                try {
                    return fetchAgentCard(client, fallbackUrl);
                } catch (A2AClientError fallbackEx) {
                    fallbackEx.addSuppressed(e);
                    throw fallbackEx;
                }
            }
            throw e;
        }
    }

    private static ResolvedUrls resolveUrls(String cleanBase, String originalBase, @Nullable String tenant, @Nullable String agentCardPath) throws URISyntaxException {
        if (agentCardPath != null && !agentCardPath.isBlank()) {
            // Custom path: tenant goes as path prefix (explicit override); no fallback.
            String baseUrlWithTenant = Utils.buildBaseUrl(cleanBase, tenant);
            Utils.validateAbsoluteUrl(baseUrlWithTenant);
            return new ResolvedUrls(Utils.buildCardUrl(baseUrlWithTenant, agentCardPath), null);
        }
        // Standard well-known path: optionally embed tenant inside the path.
        String cardUrl;
        if (tenant != null && !tenant.isBlank()) {
            // {base}/.well-known/{tenant}/agent-card.json
            Utils.canonicalizeTenant(tenant);
            Utils.validateAbsoluteUrl(cleanBase);
            cardUrl = Utils.buildCardUrl(cleanBase, Utils.buildTenantCardPath(tenant));
        } else {
            // {base}/.well-known/agent-card.json
            Utils.validateAbsoluteUrl(cleanBase);
            cardUrl = Utils.buildCardUrl(cleanBase, Utils.DEFAULT_AGENT_CARD_PATH);
        }
        String fallbackUrl = isSameUrl(cardUrl, originalBase) ? cleanBase : originalBase;
        return new ResolvedUrls(cardUrl, fallbackUrl);
    }

    private record ResolvedUrls(String cardUrl, @Nullable String fallbackUrl) {}

    // Intentionally limited: only strips trailing slashes. Both arguments are always
    // programmatically constructed URLs so case, port, and percent-encoding are consistent.
    private static boolean isSameUrl(String a, String b) {
        String normA = a.endsWith("/") ? a.substring(0, a.length() - 1) : a;
        String normB = b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
        return normA.equals(normB);
    }

    private AgentCard fetchAgentCard(A2AHttpClient client, String url) throws A2AClientError, A2AClientJSONError {
        A2AHttpClient.GetBuilder builder = client.createGet()
                .url(url)
                .followRedirects(true)
                .addHeader("Content-Type", "application/json");

        if (authHeaders != null) {
            builder.addHeaders(authHeaders);
        }

        String body;
        try {
            A2AHttpResponse response = builder.get();
            if (!response.success()) {
                String msg = "Failed to obtain agent card: " + response.status();
                LOGGER.debug("Failed to fetch agent card from {}, status: {}", url, response.status());
                throw new A2AClientHTTPError(response.status(), msg, response.body(), response.headers().toMap());
            }
            body = response.body();
            LOGGER.debug("Successfully fetched agent card from {}", url);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new A2AClientError("Failed to obtain agent card", e);
        } catch (IOException e) {
            throw new A2AClientError("Failed to obtain agent card", e);
        }

        try {
            org.a2aproject.sdk.grpc.AgentCard.Builder agentCardBuilder = org.a2aproject.sdk.grpc.AgentCard.newBuilder();
            JSONRPCUtils.parseJsonString(body, agentCardBuilder, "", true);
            return ProtoUtils.FromProto.agentCard(agentCardBuilder);
        } catch (JsonProcessingException e) {
            throw new A2AClientJSONError("Could not unmarshal agent card response", e);
        }
    }
}
