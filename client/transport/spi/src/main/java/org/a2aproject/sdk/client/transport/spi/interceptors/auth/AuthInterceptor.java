package org.a2aproject.sdk.client.transport.spi.interceptors.auth;

import static org.a2aproject.sdk.util.Assert.checkNotNullParam;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

import org.a2aproject.sdk.client.http.HttpTargetBinding;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.PayloadAndHeaders;
import org.a2aproject.sdk.common.internal.AuthenticationHeaders;
import org.a2aproject.sdk.common.internal.AuthenticationHeaders.Header;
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
 *
 * <p>For HTTP request customization, override the destination-aware
 * {@link #intercept(String, String, String, Object, Map, AgentCard, ClientCallContext) intercept}
 * overload that takes the destination and tenant first.
 *
 * <p>The gRPC transport invokes
 * {@link #resolveCredentials(String, String, AgentCard, ClientCallContext) resolveCredentials}
 * directly after checking the bound authority and transport security. Override this tenant-aware
 * method to customize credential selection for both HTTP and gRPC. To change only how credentials
 * are retrieved, supply a {@link CredentialService}. Use a separate {@link ClientCallInterceptor}
 * to customize gRPC request payloads or application headers.
 */
public class AuthInterceptor extends ClientCallInterceptor {

    private static final Logger LOGGER = Logger.getLogger(AuthInterceptor.class.getName());

    public static final String AUTHORIZATION = AuthenticationHeaders.AUTHORIZATION;

    /**
     * Header names, in lowercase, that may always carry an API key.
     * This prevents credential leakage through malicious header names that could
     * be forwarded to third-party origins during redirects or other scenarios.
     * Only standard authentication-related headers are permitted by default.
     */
    public static final Set<String> DEFAULT_API_KEY_HEADERS = AuthenticationHeaders.DEFAULT_API_KEY_HEADERS;

    private final CredentialService credentialService;
    private final boolean mutualTlsConfigured;
    private final AuthenticationHeaders authenticationHeaders;
    private final AuthenticationHeaders.Adapter<SecurityRequirement, SecurityScheme> securityAdapter = new AuthenticationHeaders.Adapter<>() {
        @Override
        public Set<String> schemeNames(SecurityRequirement requirement) {
            return requirement.schemes().keySet();
        }

        @Override
        public @Nullable Header headerForScheme(SecurityScheme scheme) {
            return AuthInterceptor.this.headerForScheme(scheme);
        }
    };

    private final @Nullable HttpTargetBinding httpBinding;
    private final AtomicBoolean warnedAboutMissingDestination = new AtomicBoolean();
    private final AtomicBoolean warnedAboutUnsatisfiedRequirements = new AtomicBoolean();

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
        this.httpBinding = builder.httpBinding;
        this.authenticationHeaders = new AuthenticationHeaders(builder.additionalApiKeyHeaders);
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

    /**
     * Creates an interceptor that treats mutual TLS requirements as satisfied. Configure the
     * HTTP client or gRPC channel to present the client certificate.
     *
     * @param credentialService the service providing credentials for other schemes
     * @return the interceptor configured to accept mutual TLS as an externally satisfied scheme
     */
    public static AuthInterceptor withMutualTls(CredentialService credentialService) {
        return builder(credentialService).mutualTlsConfigured(true).build();
    }

    /**
     * Configures managed credentials for an application-approved HTTP virtual host.
     *
     * @param credentialService credential lookup
     * @param binding trusted connection endpoint and virtual host
     * @return interceptor configured for that binding
     */
    public static AuthInterceptor withHttpBinding(CredentialService credentialService, HttpTargetBinding binding) {
        return builder(credentialService).httpBinding(checkNotNullParam("binding", binding)).build();
    }

    /**
     * Creates an interceptor for an approved HTTP virtual host and treats mutual TLS requirements as
     * satisfied. Configure the HTTP client to present the client certificate.
     *
     * @param credentialService credential lookup
     * @param binding trusted connection endpoint and virtual host
     * @return interceptor configured for mutual TLS and the binding
     */
    public static AuthInterceptor withMutualTls(CredentialService credentialService, HttpTargetBinding binding) {
        return builder(credentialService).mutualTlsConfigured(true).httpBinding(checkNotNullParam("binding", binding)).build();
    }

    /**
     * Returns the credential recipient for the configured HTTP endpoint.
     *
     * @param endpoint canonical endpoint
     * @return approved recipient
     */
    public final String httpCredentialDestination(String endpoint) {
        return HttpTargetBinding.credentialDestination(endpoint, httpBinding);
    }

    /**
     * Checks final HTTP authority after all request interceptors have run.
     *
     * @param endpoint canonical endpoint
     * @param headers final request headers
     */
    public final void requireHttpAuthority(String endpoint, Map<String, String> headers) {
        HttpTargetBinding.requireAuthority(endpoint, headers, httpBinding);
    }

    /**
     * Handles a request for which the caller supplied no credential recipient. The first call to
     * this overload logs a warning.
     *
     * @param methodName the protocol method
     * @param payload the request payload
     * @param headers the existing request headers
     * @param agentCard the agent card, if available
     * @param clientCallContext the per-call context, if available
     * @param tenant the effective tenant, if present
     * @return the payload and a copy of the headers without SDK-managed credentials added
     */
    @Override
    public PayloadAndHeaders intercept(String methodName, Object payload, Map<String, String> headers,
            @Nullable AgentCard agentCard, @Nullable ClientCallContext clientCallContext, @Nullable String tenant) {
        if (warnedAboutMissingDestination.compareAndSet(false, true)) {
            LOGGER.warning("Authentication interceptor called without a destination; no credentials will be added");
        }
        return new PayloadAndHeaders(payload, headers == null ? new HashMap<>() : new HashMap<>(headers));
    }

    /**
     * Handles an unscoped request for which the caller supplied no credential recipient.
     *
     * @param methodName the protocol method
     * @param payload the request payload
     * @param headers the existing request headers
     * @param agentCard the agent card, if available
     * @param context the per-call context, if available
     * @return the payload and a copy of the headers without SDK-managed credentials added
     */
    public PayloadAndHeaders intercept(String methodName, Object payload, Map<String, String> headers,
            @Nullable AgentCard agentCard, @Nullable ClientCallContext context) {
        return intercept(methodName, payload, headers, agentCard, context, null);
    }

    /**
     * Selects credentials for an unscoped request to the approved recipient.
     *
     * @param destination the approved credential recipient, if available
     * @param methodName the protocol method
     * @param payload the request payload
     * @param headers the existing request headers
     * @param agentCard the agent card, if available
     * @param context the per-call context, if available
     * @return the payload and resulting headers
     */
    public PayloadAndHeaders intercept(@Nullable String destination, String methodName, Object payload,
            Map<String, String> headers, @Nullable AgentCard agentCard, @Nullable ClientCallContext context) {
        return intercept(destination, null, methodName, payload, headers, agentCard, context);
    }

    /**
     * Applies credentials for the transport-selected recipient and effective tenant. Delegates to
     * the {@link #intercept(String, String, String, Object, Map, AgentCard, ClientCallContext)
     * overload that takes the destination and tenant first}.
     *
     * @param destination the approved credential recipient, if available
     * @param methodName the protocol method
     * @param payload the request payload
     * @param headers the existing request headers
     * @param agentCard the agent card, if available
     * @param context the per-call context, if available
     * @param tenant the effective tenant, if present
     * @return the payload and resulting headers
     */
    @Override
    public PayloadAndHeaders intercept(@Nullable String destination, String methodName, Object payload,
            Map<String, String> headers, @Nullable AgentCard agentCard, @Nullable ClientCallContext context,
            @Nullable String tenant) {
        return intercept(destination, tenant, methodName, payload, headers, agentCard, context);
    }

    /**
     * Applies credentials selected for the destination and tenant to a copy of the request headers.
     * The copied headers are returned as supplied when the recipient or card is unavailable or no
     * advertised security alternative can be satisfied.
     *
     * @param destination approved recipient identity, if available
     * @param tenant effective tenant, if present
     * @param methodName protocol method
     * @param payload request payload
     * @param headers existing request headers
     * @param agentCard agent security requirements, if available
     * @param clientCallContext per-call context, if available
     * @return payload and resulting headers
     */
    public PayloadAndHeaders intercept(@Nullable String destination, @Nullable String tenant, String methodName,
            Object payload, Map<String, String> headers, @Nullable AgentCard agentCard,
            @Nullable ClientCallContext clientCallContext) {
        Map<String, String> updatedHeaders = new HashMap<>(headers == null ? new HashMap<>() : headers);
        if (destination == null || destination.isBlank() || agentCard == null) {
            return new PayloadAndHeaders(payload, updatedHeaders);
        }
        Map<String, String> credentials = resolveCredentials(destination, tenant, agentCard, clientCallContext);
        if (credentials != null) {
            AuthenticationHeaders.apply(updatedHeaders, credentials);
        } else if (warnedAboutUnsatisfiedRequirements.compareAndSet(false, true)) {
            LOGGER.warning("No advertised security alternative could be satisfied. Sending the request without SDK-managed credentials.");
        }
        return new PayloadAndHeaders(payload, updatedHeaders);
    }

    /** Returns headers for one complete security alternative, or null if none can be satisfied. */
    public @Nullable Map<String, String> resolveCredentials(@Nullable String destination, AgentCard agentCard,
            @Nullable ClientCallContext clientCallContext) {
        return resolveCredentials(destination, null, agentCard, clientCallContext);
    }

    /** Selects one complete security alternative for a recipient and tenant.
     * @param destination approved recipient identity
     * @param tenant effective tenant, if present
     * @param agentCard agent security requirements
     * @param clientCallContext per-call context
     * @return headers for a complete alternative, or null if none can be satisfied
     */
    public @Nullable Map<String, String> resolveCredentials(@Nullable String destination, @Nullable String tenant,
            AgentCard agentCard, @Nullable ClientCallContext clientCallContext) {
        if (destination == null || destination.isBlank()) {
            return null;
        }
        return authenticationHeaders.resolve(agentCard.securityRequirements(), agentCard.securitySchemes(),
                securityAdapter,
                (name, scheme) -> isSatisfiedExternally(name, scheme, clientCallContext, tenant),
                name -> credentialService.getCredential(destination, tenant, name, clientCallContext));
    }

    /**
     * Returns the lowercase header names reserved for SDK credentials across the card's
     * declared security alternatives. This checks scheme ownership without looking up credentials.
     *
     * @param agentCard agent security requirements
     * @param context context used for credential lookup
     * @param tenant effective tenant, if present
     * @return header names reserved for SDK credentials
     */
    public final Set<String> sdkManagedHeaderNames(AgentCard agentCard, @Nullable ClientCallContext context,
            @Nullable String tenant) {
        return authenticationHeaders.managedNames(agentCard.securityRequirements(), agentCard.securitySchemes(),
                securityAdapter,
                (name, scheme) -> isSatisfiedExternally(name, scheme, context, tenant));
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

    private @Nullable Header headerForScheme(SecurityScheme scheme) {
        if (scheme instanceof HTTPAuthSecurityScheme http) {
            return authenticationHeaders.forHttpScheme(http.scheme());
        }
        if (scheme instanceof OAuth2SecurityScheme || scheme instanceof OpenIdConnectSecurityScheme) {
            return authenticationHeaders.forBearerToken();
        }
        if (scheme instanceof APIKeySecurityScheme apiKey && apiKey.location() == APIKeySecurityScheme.Location.HEADER) {
            return authenticationHeaders.forHeaderApiKey(apiKey.name());
        }
        return null;
    }

    /**
     * Builder for {@link AuthInterceptor}.
     */
    public static final class Builder {
        private final CredentialService credentialService;
        private boolean mutualTlsConfigured;
        private @Nullable HttpTargetBinding httpBinding;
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
         * Binds HTTP credential lookup to an approved endpoint and virtual host. The request's final
         * authority must match the binding.
         *
         * @param binding the trusted connection endpoint and expected HTTP authority
         * @return this builder for method chaining
         * @throws IllegalArgumentException if the binding is null
         */
        public Builder httpBinding(HttpTargetBinding binding) {
            this.httpBinding = checkNotNullParam("binding", binding);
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
