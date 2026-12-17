package org.a2aproject.sdk.compat03.client.transport.spi.interceptors.auth;

import static org.a2aproject.sdk.util.Assert.checkNotNullParam;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import org.a2aproject.sdk.client.http.HttpTargetBinding;
import org.a2aproject.sdk.common.internal.AuthenticationHeaders;
import org.a2aproject.sdk.common.internal.AuthenticationHeaders.Header;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.ClientCallContext_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.ClientCallInterceptor_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.PayloadAndHeaders_v0_3;
import org.a2aproject.sdk.compat03.spec.APIKeySecurityScheme_v0_3;
import org.a2aproject.sdk.compat03.spec.AgentCard_v0_3;
import org.a2aproject.sdk.compat03.spec.HTTPAuthSecurityScheme_v0_3;
import org.a2aproject.sdk.compat03.spec.MutualTLSSecurityScheme_v0_3;
import org.a2aproject.sdk.compat03.spec.OAuth2SecurityScheme_v0_3;
import org.a2aproject.sdk.compat03.spec.OpenIdConnectSecurityScheme_v0_3;
import org.a2aproject.sdk.compat03.spec.SecurityScheme_v0_3;
import org.a2aproject.sdk.util.Assert;
import org.jspecify.annotations.Nullable;

/**
 * An interceptor that automatically adds authentication details to requests
 * based on the agent's security schemes and the credentials available.
 *
 * <p>For HTTP request customization, override the destination-aware
 * {@link #intercept(String, String, Object, Map, AgentCard_v0_3, ClientCallContext_v0_3) intercept}
 * overload.
 *
 * <p>The gRPC transport invokes
 * {@link #resolveCredentials(String, AgentCard_v0_3, ClientCallContext_v0_3) resolveCredentials}
 * directly after checking the bound authority and transport security. Override this method to
 * customize credential selection for both HTTP and gRPC. To change only how credentials are
 * retrieved, supply a {@link CredentialService_v0_3}. Use a separate {@link ClientCallInterceptor_v0_3}
 * to customize gRPC request payloads or application headers.
 */
public class AuthInterceptor_v0_3 extends ClientCallInterceptor_v0_3 {

    private static final Logger LOGGER = Logger.getLogger(AuthInterceptor_v0_3.class.getName());

    public static final String AUTHORIZATION = AuthenticationHeaders.AUTHORIZATION;

    /**
     * Header names, in lowercase, that may always carry an API key.
     * This prevents credential leakage through malicious header names that could
     * be forwarded to third-party origins during redirects or other scenarios.
     * Only standard authentication-related headers are permitted by default.
     */
    public static final Set<String> DEFAULT_API_KEY_HEADERS = AuthenticationHeaders.DEFAULT_API_KEY_HEADERS;

    private final CredentialService_v0_3 credentialService;
    private final boolean mutualTlsConfigured;
    private final AuthenticationHeaders authenticationHeaders;
    private final AuthenticationHeaders.Adapter<Map<String, List<String>>, SecurityScheme_v0_3> securityAdapter = new AuthenticationHeaders.Adapter<>() {
        @Override
        public Set<String> schemeNames(Map<String, List<String>> requirement) {
            return requirement.keySet();
        }

        @Override
        public @Nullable Header headerForScheme(SecurityScheme_v0_3 scheme) {
            return AuthInterceptor_v0_3.this.headerForScheme(scheme);
        }
    };

    private final @Nullable HttpTargetBinding httpBinding;
    private final AtomicBoolean warnedAboutMissingDestination = new AtomicBoolean();
    private final AtomicBoolean warnedAboutUnsatisfiedRequirements = new AtomicBoolean();

    /**
     * Creates an interceptor that does not consider mutual TLS configured and accepts only the
     * {@link #DEFAULT_API_KEY_HEADERS} for API keys. Use {@link #builder(CredentialService_v0_3)} to change these settings.
     *
     * @param credentialService the service providing the credentials
     */
    public AuthInterceptor_v0_3(final CredentialService_v0_3 credentialService) {
        this(builder(credentialService));
    }

    /**
     * Creates an interceptor from a builder, for subclasses that need non-default settings.
     *
     * @param builder the builder holding the settings
     */
    protected AuthInterceptor_v0_3(Builder builder) {
        Assert.checkNotNullParam("builder", builder);
        this.credentialService = builder.credentialService;
        this.mutualTlsConfigured = builder.mutualTlsConfigured;
        this.httpBinding = builder.httpBinding;
        this.authenticationHeaders = new AuthenticationHeaders(builder.additionalApiKeyHeaders);
    }

    /**
     * Returns a builder for an interceptor, typically created where the transport is configured:
     * <pre>{@code
     * transportConfigBuilder.addInterceptor(AuthInterceptor_v0_3.builder(credentialService)
     *         .mutualTlsConfigured(true)
     *         .additionalApiKeyHeaders(Set.of("X-Custom-Key"))
     *         .build());
     * }</pre>
     *
     * @param credentialService the service providing the credentials
     * @return a builder with mutual TLS not configured and no additional API key headers
     */
    public static Builder builder(CredentialService_v0_3 credentialService) {
        return new Builder(credentialService);
    }

    /**
     * Creates an interceptor that treats mutual TLS requirements as satisfied. Configure the
     * HTTP client or gRPC channel to present the client certificate.
     *
     * @param credentialService the service providing credentials for other schemes
     * @return the interceptor configured to accept mutual TLS as an externally satisfied scheme
     */
    public static AuthInterceptor_v0_3 withMutualTls(CredentialService_v0_3 credentialService) {
        return builder(credentialService).mutualTlsConfigured(true).build();
    }

    /**
     * Configures managed credentials for an application-approved HTTP virtual host.
     *
     * @param credentialService credential lookup
     * @param binding trusted connection endpoint and virtual host
     * @return interceptor configured for that binding
     */
    public static AuthInterceptor_v0_3 withHttpBinding(CredentialService_v0_3 credentialService, HttpTargetBinding binding) {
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
    public static AuthInterceptor_v0_3 withMutualTls(CredentialService_v0_3 credentialService, HttpTargetBinding binding) {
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
     * @return the payload and a copy of the headers without SDK-managed credentials added
     */
    @Override
    public PayloadAndHeaders_v0_3 intercept(String methodName, Object payload, Map<String, String> headers,
                                            AgentCard_v0_3 agentCard, @Nullable ClientCallContext_v0_3 clientCallContext) {
        if (warnedAboutMissingDestination.compareAndSet(false, true)) {
            LOGGER.warning("Authentication interceptor called without a destination; no credentials will be added");
        }
        return new PayloadAndHeaders_v0_3(payload, headers == null ? new HashMap<>() : new HashMap<>(headers));
    }

    /**
     * Applies credentials for the approved recipient to a copy of the request headers.
     * The copied headers are returned as supplied when the recipient or card is unavailable or no
     * advertised security alternative can be satisfied.
     *
     * @param destination the approved credential recipient, if available
     * @param methodName the protocol method
     * @param payload the request payload
     * @param headers the existing request headers
     * @param agentCard the agent card, if available
     * @param clientCallContext the per-call context, if available
     * @return the payload and resulting headers
     */
    @Override
    public PayloadAndHeaders_v0_3 intercept(@Nullable String destination, String methodName, Object payload, Map<String, String> headers,
            @Nullable AgentCard_v0_3 agentCard, @Nullable ClientCallContext_v0_3 clientCallContext) {
        Map<String, String> updatedHeaders = new HashMap<>(headers == null ? new HashMap<>() : headers);
        if (destination == null || destination.isBlank() || agentCard == null) {
            return new PayloadAndHeaders_v0_3(payload, updatedHeaders);
        }
        Map<String, String> credentials = resolveCredentials(destination, agentCard, clientCallContext);
        if (credentials != null) {
            AuthenticationHeaders.apply(updatedHeaders, credentials);
        } else if (warnedAboutUnsatisfiedRequirements.compareAndSet(false, true)) {
            LOGGER.warning("No advertised security alternative could be satisfied. Sending the request without SDK-managed credentials.");
        }
        return new PayloadAndHeaders_v0_3(payload, updatedHeaders);
    }

    /** Returns headers for one complete security alternative, or null if none can be satisfied. */
    public @Nullable Map<String, String> resolveCredentials(@Nullable String destination, AgentCard_v0_3 agentCard,
            @Nullable ClientCallContext_v0_3 clientCallContext) {
        if (destination == null || destination.isBlank()) {
            return null;
        }
        return authenticationHeaders.resolve(agentCard.security(), agentCard.securitySchemes(),
                securityAdapter,
                (name, scheme) -> isSatisfiedExternally(name, scheme, clientCallContext),
                name -> credentialService.getCredential(destination, name, clientCallContext));
    }

    /**
     * Returns the lowercase header names reserved for SDK credentials across the card's
     * declared security alternatives. This checks scheme ownership without looking up credentials.
     *
     * @param agentCard agent security requirements
     * @param context context used for credential lookup
     * @return header names reserved for SDK credentials
     */
    public final Set<String> sdkManagedHeaderNames(AgentCard_v0_3 agentCard, @Nullable ClientCallContext_v0_3 context) {
        return authenticationHeaders.managedNames(agentCard.security(), agentCard.securitySchemes(),
                securityAdapter,
                (name, scheme) -> isSatisfiedExternally(name, scheme, context));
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
     * @return {@code true} if the scheme is satisfied outside this interceptor; by default only for mutual TLS
     *         when the interceptor was created with mutual TLS configured
     */
    protected boolean isSatisfiedExternally(String schemeName, SecurityScheme_v0_3 scheme,
            @Nullable ClientCallContext_v0_3 clientCallContext) {
        return mutualTlsConfigured && scheme instanceof MutualTLSSecurityScheme_v0_3;
    }

    private @Nullable Header headerForScheme(SecurityScheme_v0_3 scheme) {
        if (scheme instanceof HTTPAuthSecurityScheme_v0_3 http) {
            return authenticationHeaders.forHttpScheme(http.scheme());
        }
        if (scheme instanceof OAuth2SecurityScheme_v0_3 || scheme instanceof OpenIdConnectSecurityScheme_v0_3) {
            return authenticationHeaders.forBearerToken();
        }
        if (scheme instanceof APIKeySecurityScheme_v0_3 apiKey && "header".equals(apiKey.in())) {
            return authenticationHeaders.forHeaderApiKey(apiKey.name());
        }
        return null;
    }

    /**
     * Builder for {@link AuthInterceptor_v0_3}.
     */
    public static final class Builder {
        private final CredentialService_v0_3 credentialService;
        private boolean mutualTlsConfigured;
        private @Nullable HttpTargetBinding httpBinding;
        private Set<String> additionalApiKeyHeaders = Set.of();

        private Builder(CredentialService_v0_3 credentialService) {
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
         * The headers given here are added to the {@link AuthInterceptor_v0_3#DEFAULT_API_KEY_HEADERS}.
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
        public AuthInterceptor_v0_3 build() {
            return new AuthInterceptor_v0_3(this);
        }
    }
}
