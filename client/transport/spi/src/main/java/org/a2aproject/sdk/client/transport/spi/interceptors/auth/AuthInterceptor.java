package org.a2aproject.sdk.client.transport.spi.interceptors.auth;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.PayloadAndHeaders;
import org.a2aproject.sdk.spec.APIKeySecurityScheme;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.HTTPAuthSecurityScheme;
import org.a2aproject.sdk.spec.MutualTLSSecurityScheme;
import org.a2aproject.sdk.spec.OAuth2SecurityScheme;
import org.a2aproject.sdk.spec.OpenIdConnectSecurityScheme;
import org.a2aproject.sdk.spec.SecurityRequirement;
import org.a2aproject.sdk.spec.SecurityScheme;
import org.a2aproject.sdk.util.Assert;
import org.jspecify.annotations.Nullable;

/**
 * An interceptor that automatically adds authentication details to requests
 * based on the agent's security schemes and the credentials available.
 * Subclasses that customize interception should override {@code intercept}, which receives
 * the tenant selected by the built-in transports.
 */
public class AuthInterceptor extends ClientCallInterceptor {

    private static final String BEARER_SCHEME = "bearer";
    private static final String BASIC_SCHEME = "basic";
    public static final String AUTHORIZATION = "Authorization";
    private static final String BEARER = "Bearer ";
    private static final String BASIC = "Basic ";

    /**
     * Header names, in lowercase, that may always carry an API key.
     * This prevents credential leakage through malicious header names that could
     * be forwarded to third-party origins during redirects or other scenarios.
     * Only standard authentication-related headers are permitted by default.
     */
    public static final Set<String> DEFAULT_API_KEY_HEADERS = Set.of(
        "authorization",
        "x-api-key",
        "api-key",
        "x-auth-token",
        "x-authentication"
    );

    private final CredentialService credentialService;
    private final boolean mutualTlsConfigured;
    private final Set<String> apiKeyHeaders;

    /**
     * Creates an interceptor that does not consider mutual TLS configured and accepts only the
     * {@link #DEFAULT_API_KEY_HEADERS} for API keys. Use {@link #builder(CredentialService)} to change these settings.
     *
     * @param credentialService the service providing the credentials
     */
    public AuthInterceptor(final CredentialService credentialService) {
        this(builder(credentialService));
    }

    /**
     * Creates an interceptor from a builder, for subclasses that need non-default settings.
     *
     * @param builder the builder holding the settings
     */
    protected AuthInterceptor(Builder builder) {
        Assert.checkNotNullParam("builder", builder);
        this.credentialService = builder.credentialService;
        this.mutualTlsConfigured = builder.mutualTlsConfigured;
        Set<String> headers = new HashSet<>(DEFAULT_API_KEY_HEADERS);
        for (String header : builder.additionalApiKeyHeaders) {
            headers.add(header.toLowerCase(Locale.ROOT));
        }
        this.apiKeyHeaders = Set.copyOf(headers);
    }

    /**
     * Returns a builder for an interceptor, typically created where the transport is configured:
     * <pre>{@code
     * transportConfigBuilder.addInterceptor(AuthInterceptor.builder(credentialService)
     *         .mutualTlsConfigured(true)
     *         .additionalApiKeyHeaders(Set.of("X-Custom-Key"))
     *         .build());
     * }</pre>
     *
     * @param credentialService the service providing the credentials
     * @return a builder with mutual TLS not configured and no additional API key headers
     */
    public static Builder builder(CredentialService credentialService) {
        return new Builder(credentialService);
    }

    @Override
    public PayloadAndHeaders intercept(String methodName, Object payload, Map<String, String> headers,
            @Nullable AgentCard agentCard, @Nullable ClientCallContext clientCallContext, @Nullable String tenant) {
        Map<String, String> updatedHeaders = new HashMap<>(headers == null ? new HashMap<>() : headers);
        if (agentCard != null) {
            Map<String, String> credentials = resolveCredentials(agentCard, clientCallContext, tenant);
            if (credentials != null) {
                credentials.forEach((name, value) -> {
                    updatedHeaders.keySet().removeIf(existing -> existing.equalsIgnoreCase(name));
                    updatedHeaders.put(name, value);
                });
            }
        }
        return new PayloadAndHeaders(payload, updatedHeaders);
    }

    private @Nullable Map<String, String> resolveCredentials(
            AgentCard agentCard, @Nullable ClientCallContext clientCallContext, @Nullable String tenant) {
        if (agentCard.securityRequirements() == null || agentCard.securityRequirements().isEmpty()) {
            return Map.of();
        }
        var schemes = agentCard.securitySchemes();
        for (SecurityRequirement requirement : agentCard.securityRequirements()) {
            if (requirement == null) {
                continue;
            }
            Map<String, String> headers = resolveAlternative(requirement.schemes().keySet(), schemes,
                    clientCallContext, tenant);
            if (headers != null) {
                return headers;
            }
        }
        return null;
    }

    private @Nullable Map<String, String> resolveAlternative(Set<String> names,
            @Nullable Map<String, SecurityScheme> schemes,
            @Nullable ClientCallContext context, @Nullable String tenant) {
        Map<String, String> headers = new HashMap<>();
        Set<String> headerNames = new HashSet<>();
        for (String name : names) {
            SecurityScheme scheme = schemes == null ? null : schemes.get(name);
            if (scheme != null && isSatisfiedExternally(name, scheme, context, tenant)) {
                continue;
            }
            HeaderCredential header = headerForScheme(scheme);
            if (header == null || !headerNames.add(header.name().toLowerCase(Locale.ROOT))) {
                return null;
            }
            String value = credentialService.getCredential(name, tenant, context);
            if (value == null) {
                return null;
            }
            headers.put(header.name(), header.prefix() + value);
        }
        return headers;
    }

    /**
     * Tells whether a security scheme of a requirement alternative is satisfied outside this interceptor,
     * for example by the transport. Such a scheme contributes no header and does not prevent the
     * alternative from being selected.
     * <p>
     * Alternatives are evaluated in order, so an alternative made only of externally satisfied schemes
     * is selected without trying the following ones. Override this method to return {@code true} for
     * schemes such as query or cookie API keys that the application supplies itself.
     *
     * @param schemeName the name of the security scheme in the Agent Card
     * @param scheme the security scheme
     * @param clientCallContext the client call context, if any
     * @param tenant the tenant of the request, if any
     * @return {@code true} if the scheme is satisfied outside this interceptor; by default only for mutual TLS
     *         when the interceptor was created with mutual TLS configured
     */
    protected boolean isSatisfiedExternally(String schemeName, SecurityScheme scheme,
            @Nullable ClientCallContext clientCallContext, @Nullable String tenant) {
        return mutualTlsConfigured && scheme instanceof MutualTLSSecurityScheme;
    }

    private @Nullable HeaderCredential headerForScheme(@Nullable SecurityScheme scheme) {
        if (scheme instanceof HTTPAuthSecurityScheme http) {
            if (BEARER_SCHEME.equalsIgnoreCase(http.scheme())) {
                return new HeaderCredential(AUTHORIZATION, BEARER);
            }
            if (BASIC_SCHEME.equalsIgnoreCase(http.scheme())) {
                return new HeaderCredential(AUTHORIZATION, BASIC);
            }
        } else if (scheme instanceof OAuth2SecurityScheme || scheme instanceof OpenIdConnectSecurityScheme) {
            return new HeaderCredential(AUTHORIZATION, BEARER);
        } else if (scheme instanceof APIKeySecurityScheme apiKey
                && apiKey.location() == APIKeySecurityScheme.Location.HEADER && isSafeHeaderName(apiKey.name())) {
            return new HeaderCredential(apiKey.name(), "");
        }
        return null;
    }

    private record HeaderCredential(String name, String prefix) {}

    /**
     * Validates that a header name is allowed for API key injection.
     * This prevents credential leakage by rejecting header names that could
     * be exploited to forward credentials to unintended destinations.
     * Header name comparison is case-insensitive per RFC 7230.
     *
     * @param headerName the header name to validate
     * @return true if the header name is in the allowlist, false otherwise
     */
    private boolean isSafeHeaderName(String headerName) {
        return apiKeyHeaders.contains(headerName.toLowerCase(Locale.ROOT));
    }

    /**
     * Builder for {@link AuthInterceptor}.
     */
    public static final class Builder {
        private final CredentialService credentialService;
        private boolean mutualTlsConfigured;
        private Set<String> additionalApiKeyHeaders = Set.of();

        private Builder(CredentialService credentialService) {
            this.credentialService = Assert.checkNotNullParam("credentialService", credentialService);
        }

        /**
         * Declares whether the transport presents a client certificate, so that mutual TLS security
         * schemes of the Agent Card are satisfied without a header. Disabled by default: the interceptor
         * cannot see the TLS configuration, so it then selects another security requirement alternative.
         *
         * @param mutualTlsConfigured whether the transport presents a client certificate
         * @return this builder for method chaining
         */
        public Builder mutualTlsConfigured(boolean mutualTlsConfigured) {
            this.mutualTlsConfigured = mutualTlsConfigured;
            return this;
        }

        /**
         * Allows more headers to carry an API key.
         * <p>
         * The headers given here are added to the {@link AuthInterceptor#DEFAULT_API_KEY_HEADERS}.
         * Header names are matched ignoring case.
         * <p>
         * <strong>Security:</strong> an API key is sent in any allowed header that the Agent Card names.
         * Only allow headers dedicated to credentials for the agents this client talks to. Such headers
         * prevent POST redirects unless they are also allowed on redirects by the transport configuration.
         *
         * @param additionalApiKeyHeaders additional header names (copied)
         * @return this builder for method chaining
         */
        public Builder additionalApiKeyHeaders(Set<String> additionalApiKeyHeaders) {
            this.additionalApiKeyHeaders = Set.copyOf(
                    Assert.checkNotNullParam("additionalApiKeyHeaders", additionalApiKeyHeaders));
            return this;
        }

        /**
         * Creates the interceptor.
         *
         * @return the interceptor
         */
        public AuthInterceptor build() {
            return new AuthInterceptor(this);
        }
    }
}
