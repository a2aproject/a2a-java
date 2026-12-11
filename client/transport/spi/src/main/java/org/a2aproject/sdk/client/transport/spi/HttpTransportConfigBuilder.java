package org.a2aproject.sdk.client.transport.spi;

import java.util.Set;

import org.a2aproject.sdk.util.Assert;

/**
 * Base builder for {@link HttpTransportConfig} instances, holding the shared redirect settings.
 *
 * @param <T> the transport configuration type this builder creates
 * @param <B> the concrete builder type (for method chaining)
 */
public abstract class HttpTransportConfigBuilder<T extends HttpTransportConfig<? extends ClientTransport>,
        B extends HttpTransportConfigBuilder<T, B>> extends ClientTransportConfigBuilder<T, B> {

    /** Whether non-streaming POST requests may follow a redirect. */
    protected boolean followRedirects;
    /** Headers allowed on a followed redirect in addition to the defaults. */
    protected Set<String> redirectAllowedHeaders = Set.of();

    /**
     * Enables explicit, one-hop redirect following for non-streaming POST requests.
     * <p>
     * Disabled by default. The configured HTTP client remains responsible for applying its
     * redirect-header policy. When using {@code JdkA2AHttpClient} with a supplied JDK client, that JDK
     * client must have native redirects disabled.
     * <p>
     * A request carrying any header other than the {@link PostRedirectPolicy#DEFAULT_ALLOWED_HEADERS}
     * after interceptors have run, such as credentials added by an authentication interceptor, never
     * follows a redirect. Use {@link #redirectAllowedHeaders(Set)} to allow more headers.
     * <p>
     * Streaming SSE requests are never redirected.
     *
     * @param followRedirects whether non-streaming POST requests may follow a redirect
     * @return this builder for method chaining
     */
    @SuppressWarnings("unchecked")
    public B followRedirects(boolean followRedirects) {
        this.followRedirects = followRedirects;
        return (B) this;
    }

    /**
     * Allows more headers on non-streaming POST requests that follow a redirect.
     * <p>
     * The headers given here are added to the {@link PostRedirectPolicy#DEFAULT_ALLOWED_HEADERS}.
     * Header names are matched ignoring case.
     * <p>
     * <strong>Security:</strong> allowed headers are sent again to the redirect target. Do not allow a
     * header carrying credentials, such as {@code Authorization} or {@code Cookie}, unless every possible
     * redirect target may receive it; doing so logs a warning when a transport is created.
     *
     * @param redirectAllowedHeaders additional header names (copied)
     * @return this builder for method chaining
     */
    @SuppressWarnings("unchecked")
    public B redirectAllowedHeaders(Set<String> redirectAllowedHeaders) {
        this.redirectAllowedHeaders = Set.copyOf(
                Assert.checkNotNullParam("redirectAllowedHeaders", redirectAllowedHeaders));
        return (B) this;
    }
}
