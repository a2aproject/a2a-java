package org.a2aproject.sdk.client.transport.spi;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.PayloadAndHeaders;
import org.a2aproject.sdk.client.transport.spi.interceptors.auth.AuthInterceptor;
import org.a2aproject.sdk.common.A2AHeaders;
import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.util.Assert;
import org.jspecify.annotations.Nullable;

/**
 * Decides whether a non-streaming POST request may follow a redirect.
 * <p>
 * Following a redirect is permitted only when the transport is configured to follow redirects, it has no
 * SDK authentication interceptor, and every request header, after interceptors have run, is in
 * an allowlist: the {@link #DEFAULT_ALLOWED_HEADERS}
 * (the A2A headers {@code A2A-Version}, {@code A2A-Extensions}, {@code X-Request-Id}, the standard
 * content negotiation headers {@code Accept}, {@code Accept-Encoding}, {@code Accept-Language},
 * {@code Content-Type}, {@code Cache-Control}, {@code User-Agent} and the W3C trace context headers
 * {@code traceparent}, {@code tracestate}, {@code baggage}) plus any additional headers configured for the
 * transport. Any other
 * header (credentials added by an authentication interceptor, custom headers,
 * ...) disables the redirect: the HTTP clients only protect cross-origin redirects, while a same-origin
 * redirect or a trusted redirect origin would otherwise replay those headers to a target the caller did not
 * choose.
 * <p>
 * Each instance belongs to one transport. It warns when SDK-managed authentication disables redirects.
 * When request headers block redirects, it warns on the first request and logs later requests at
 * {@link Level#FINE}.
 */
public final class PostRedirectPolicy {
    private static final Logger LOGGER = Logger.getLogger(PostRedirectPolicy.class.getName());

    /** Headers that never prevent a POST redirect, in lowercase. */
    public static final Set<String> DEFAULT_ALLOWED_HEADERS = Set.of(
            A2AHeaders.A2A_VERSION.toLowerCase(Locale.ROOT),
            A2AHeaders.A2A_EXTENSIONS.toLowerCase(Locale.ROOT),
            A2AHeaders.X_REQUEST_ID.toLowerCase(Locale.ROOT),
            "accept",
            "accept-encoding",
            "accept-language",
            "cache-control",
            "content-type",
            "user-agent",
            "traceparent",
            "tracestate",
            "baggage");

    private static final Set<String> CREDENTIAL_HEADERS = Set.of("authorization", "proxy-authorization", "cookie");
    private static final Set<Integer> REDIRECT_STATUSES = Set.of(301, 302, 303, 307, 308);
    private static final Pattern NON_TOKEN_CHARS = Pattern.compile("[^A-Za-z0-9!#$%&'*+.^_`|~-]");

    private final boolean followRedirectsRequested;
    private final boolean managedAuthentication;
    private final Set<String> allowedHeaders;
    private final Set<String> allowedCredentialHeaders;
    private final AtomicBoolean warned = new AtomicBoolean();
    private final AtomicBoolean warnedAboutAllowedCredentials = new AtomicBoolean();

    /**
     * Creates the policy of one transport with the {@link #DEFAULT_ALLOWED_HEADERS}.
     *
     * @param followRedirectsRequested whether the transport is configured to follow POST redirects
     */
    public PostRedirectPolicy(boolean followRedirectsRequested) {
        this(followRedirectsRequested, Set.of());
    }

    /**
     * Creates the policy of one transport.
     * <p>
     * Additional headers are sent again on the redirected request: never add a header carrying
     * credentials unless every possible redirect target may receive them. Allowing
     * {@code Authorization}, {@code Proxy-Authorization} or {@code Cookie} logs a warning
     * the first time the policy permits a request to follow a redirect.
     *
     * @param followRedirectsRequested whether the transport is configured to follow POST redirects
     * @param additionalAllowedHeaders header names, matched ignoring case, allowed in addition to the
     *        {@link #DEFAULT_ALLOWED_HEADERS}
     */
    public PostRedirectPolicy(boolean followRedirectsRequested, Set<String> additionalAllowedHeaders) {
        this.followRedirectsRequested = followRedirectsRequested;
        this.managedAuthentication = false;
        Set<String> allowed = new HashSet<>(DEFAULT_ALLOWED_HEADERS);
        Set<String> credentials = new HashSet<>();
        for (String header : Assert.checkNotNullParam("additionalAllowedHeaders", additionalAllowedHeaders)) {
            String name = header.toLowerCase(Locale.ROOT);
            allowed.add(name);
            if (CREDENTIAL_HEADERS.contains(name)) {
                credentials.add(name);
            }
        }
        this.allowedHeaders = Set.copyOf(allowed);
        this.allowedCredentialHeaders = Set.copyOf(credentials);
    }

    private PostRedirectPolicy(PostRedirectPolicy policy) {
        this.followRedirectsRequested = policy.followRedirectsRequested;
        this.allowedHeaders = policy.allowedHeaders;
        this.allowedCredentialHeaders = policy.allowedCredentialHeaders;
        this.managedAuthentication = true;
    }

    /**
     * Binds the redirect policy to a transport's fixed list of request interceptors.
     * Logs a warning when recipient-bound credentials disable requested redirects.
     *
     * @param interceptors the transport's request interceptors
     * @return the policy to use for requests from the transport
     */
    public PostRedirectPolicy withInterceptors(@Nullable List<ClientCallInterceptor> interceptors) {
        if (followRedirectsRequested && !managedAuthentication && interceptors != null
                && interceptors.stream().anyMatch(AuthInterceptor.class::isInstance)) {
            LOGGER.warning("Requested POST redirects disabled by SDK-managed authentication");
            return new PostRedirectPolicy(this);
        }
        return this;
    }

    /**
     * Tests whether a non-streaming request may follow a redirect.
     * <p>
     * When request headers suppress a redirect requested by the configuration, their names
     * (never their values) are logged: as a warning the first time, then at {@link Level#FINE}.
     *
     * @param payloadAndHeaders request after interceptors have run
     * @return whether following a redirect is permitted
     */
    public boolean allows(PayloadAndHeaders payloadAndHeaders) {
        if (!followRedirectsRequested || managedAuthentication) {
            return false;
        }
        Set<String> blocking = blockingHeaders(payloadAndHeaders);
        if (blocking.isEmpty()) {
            if (!allowedCredentialHeaders.isEmpty() && warnedAboutAllowedCredentials.compareAndSet(false, true)) {
                LOGGER.warning(() -> "Credential headers allowed on POST redirects: " + describe(allowedCredentialHeaders));
            }
            return true;
        }
        Level level = warned.compareAndSet(false, true) ? Level.WARNING : Level.FINE;
        LOGGER.log(level, () -> "Requested POST redirects disabled by request headers " + describe(blocking));
        return false;
    }

    /**
     * Explains a failed request whose redirect this policy suppressed.
     *
     * @param failure exception describing the failed request
     * @param status HTTP status of the response
     * @param payloadAndHeaders request after interceptors have run
     * @return {@code failure}, or a copy whose message names the headers that suppressed the redirect
     */
    public A2AClientException explain(A2AClientException failure, int status, PayloadAndHeaders payloadAndHeaders) {
        if (!followRedirectsRequested || !REDIRECT_STATUSES.contains(status)) {
            return failure;
        }
        Set<String> blocking = blockingHeaders(payloadAndHeaders);
        if (blocking.isEmpty()) {
            return failure;
        }
        String message = failure.getMessage() + " (redirect not followed because of request headers "
                + describe(blocking) + ")";
        Throwable cause = failure.getCause();
        A2AClientException explained = cause == null ? new A2AClientException(message)
                : new A2AClientException(message, cause);
        explained.setStackTrace(failure.getStackTrace());
        return explained;
    }

    private Set<String> blockingHeaders(PayloadAndHeaders payloadAndHeaders) {
        return payloadAndHeaders.getHeaders().keySet().stream()
                .filter(header -> !allowedHeaders.contains(header.toLowerCase(Locale.ROOT)))
                .collect(Collectors.toSet());
    }

    private static String describe(Set<String> headers) {
        return headers.stream()
                .map(header -> NON_TOKEN_CHARS.matcher(header).replaceAll("?"))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .collect(Collectors.joining(", "));
    }
}
