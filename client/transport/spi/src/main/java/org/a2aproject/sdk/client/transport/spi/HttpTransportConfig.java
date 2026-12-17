package org.a2aproject.sdk.client.transport.spi;

import java.util.Set;

import org.a2aproject.sdk.util.Assert;

/**
 * Base configuration for transports that send A2A requests over HTTP.
 * <p>
 * Holds the redirect settings shared by these transports. Redirect following is limited to
 * non-streaming POST requests, as described by {@link PostRedirectPolicy}.
 *
 * @param <T> the transport type this configuration is for
 * @see HttpTransportConfigBuilder
 */
public abstract class HttpTransportConfig<T extends ClientTransport> extends ClientTransportConfig<T> {

    private final boolean followRedirects;
    private final Set<String> redirectAllowedHeaders;

    /**
     * Creates the redirect settings of an HTTP transport configuration.
     *
     * @param followRedirects whether non-streaming POST requests may follow a single redirect
     * @param redirectAllowedHeaders headers allowed on a followed redirect in addition to the
     *        {@link PostRedirectPolicy#DEFAULT_ALLOWED_HEADERS} (copied)
     */
    protected HttpTransportConfig(boolean followRedirects, Set<String> redirectAllowedHeaders) {
        this.followRedirects = followRedirects;
        this.redirectAllowedHeaders = Set.copyOf(
                Assert.checkNotNullParam("redirectAllowedHeaders", redirectAllowedHeaders));
    }

    /**
     * Whether POST requests issued by this transport may follow a redirect.
     * <p>
     * Even when enabled, a request only follows a redirect when the transport has no SDK authentication
     * interceptor and each of its headers, after interceptors have run, is one of the
     * {@link PostRedirectPolicy#DEFAULT_ALLOWED_HEADERS} or of the
     * {@linkplain #getRedirectAllowedHeaders() additional allowed headers}.
     *
     * @return {@code true} when redirect following is enabled
     */
    public boolean isFollowRedirects() {
        return followRedirects;
    }

    /**
     * Headers allowed on a followed POST redirect in addition to the
     * {@link PostRedirectPolicy#DEFAULT_ALLOWED_HEADERS}.
     *
     * @return the unmodifiable additional header names, possibly empty
     */
    public Set<String> getRedirectAllowedHeaders() {
        return redirectAllowedHeaders;
    }

    /**
     * Creates the redirect policy of one transport built from this configuration.
     *
     * @return a new policy applying these redirect settings
     */
    public PostRedirectPolicy createPostRedirectPolicy() {
        return new PostRedirectPolicy(followRedirects, redirectAllowedHeaders);
    }
}
