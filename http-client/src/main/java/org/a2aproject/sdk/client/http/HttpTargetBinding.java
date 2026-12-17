package org.a2aproject.sdk.client.http;

import java.net.URI;
import java.util.Map;

import org.a2aproject.sdk.util.Assert;
import org.jspecify.annotations.Nullable;

/**
 * Binds an HTTP endpoint to an application-approved virtual host for managed credentials.
 *
 * @param endpoint connection endpoint, normalized for the transport
 * @param authority expected Host value, with an optional port
 */
public record HttpTargetBinding(String endpoint, String authority) {
    public HttpTargetBinding {
        endpoint = HttpEndpoint.normalizeJsonRpc(endpoint);
        Assert.checkNotNullParam("authority", authority);
        authority = normalizeAuthority(URI.create(endpoint).getScheme(), authority);
    }

    /**
     * Creates a binding for a REST base endpoint.
     *
     * @param endpoint configured REST base URL
     * @param authority approved Host value
     * @return trusted REST binding
     */
    public static HttpTargetBinding forRest(String endpoint, String authority) {
        return new HttpTargetBinding(HttpEndpoint.normalizeRest(endpoint), authority);
    }

    /**
     * Returns the credential key for this binding, using the approved authority and endpoint path.
     *
     * @return the credential recipient to provision
     */
    public String credentialDestination() {
        URI uri = URI.create(endpoint);
        return uri.getScheme() + "://" + authority + uri.getRawPath();
    }

    /**
     * Returns the approved credential recipient for a transport endpoint.
     *
     * @param endpoint canonical transport endpoint
     * @param binding explicit virtual host binding, if configured
     * @return the approved credential recipient
     */
    public static String credentialDestination(String endpoint, @Nullable HttpTargetBinding binding) {
        if (binding == null) {
            return endpoint;
        }
        binding.requireEndpoint(endpoint);
        return binding.credentialDestination();
    }

    /**
     * Rejects a final request whose authority differs from the approved credential recipient.
     *
     * @param endpoint canonical transport endpoint
     * @param headers final request headers
     * @param binding explicit virtual host binding, if configured
     */
    public static void requireAuthority(String endpoint, Map<String, String> headers, @Nullable HttpTargetBinding binding) {
        if (binding != null) {
            binding.requireEndpoint(endpoint);
        }
        URI uri = URI.create(endpoint);
        String expected = binding == null ? uri.getRawAuthority() : binding.authority();
        String actual = uri.getRawAuthority();
        boolean hostSeen = false;
        for (Map.Entry<String,String> header : headers.entrySet()) {
            if (":authority".equalsIgnoreCase(header.getKey())) {
                throw new IllegalArgumentException("HTTP authority must be configured through the Host header");
            }
            if ("Host".equalsIgnoreCase(header.getKey())) {
                if (hostSeen) {
                    throw new IllegalArgumentException("Multiple Host headers for an authenticated HTTP request");
                }
                actual = normalizeAuthority(uri.getScheme(), header.getValue());
                hostSeen = true;
            }
        }
        if (!expected.equals(actual)) {
            throw new IllegalArgumentException("HTTP request authority does not match the credential recipient");
        }
    }

    private void requireEndpoint(String configuredEndpoint) {
        if (!endpoint.equals(configuredEndpoint)) {
            throw new IllegalArgumentException("HTTP credential binding does not match the configured endpoint");
        }
    }

    private static String normalizeAuthority(String scheme, String authority) {
        Assert.checkNotNullParam("authority", authority);
        URI supplied = URI.create(scheme + "://" + authority);
        if (supplied.getHost() != null && supplied.getHost().endsWith(".")) {
            throw new IllegalArgumentException("HTTP Host header must omit the trailing DNS dot");
        }
        if (!"".equals(supplied.getRawPath())) {
            throw new IllegalArgumentException("Invalid HTTP Host header");
        }
        return HttpEndpoint.normalize(supplied.toString()).substring(scheme.length() + 3);
    }
}
