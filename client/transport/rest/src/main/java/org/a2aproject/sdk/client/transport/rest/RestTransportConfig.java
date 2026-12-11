package org.a2aproject.sdk.client.transport.rest;

import java.util.Set;

import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.client.http.A2AHttpClientConfiguration;
import org.a2aproject.sdk.client.transport.spi.HttpTransportConfig;
import org.jspecify.annotations.Nullable;

/**
 * Configuration for the REST transport protocol.
 * <p>
 * This configuration class allows customization of the HTTP client used for RESTful
 * communication with A2A agents. If no HTTP client is specified, the default JDK-based
 * implementation is used.
 * <p>
 * <b>Basic usage:</b>
 * <pre>{@code
 * // Use default HTTP client
 * RestTransportConfig config = new RestTransportConfigBuilder()
 *     .build();
 *
 * Client client = Client.builder(agentCard)
 *     .withTransport(RestTransport.class, config)
 *     .build();
 * }</pre>
 * <p>
 * <b>Custom HTTP client:</b>
 * <pre>{@code
 * // Custom HTTP client with timeouts
 * A2AHttpClient customClient = new CustomHttpClient()
 *     .withConnectTimeout(Duration.ofSeconds(10))
 *     .withReadTimeout(Duration.ofSeconds(30));
 *
 * RestTransportConfig config = new RestTransportConfigBuilder()
 *     .httpClient(customClient)
 *     .build();
 * }</pre>
 * <p>
 * <b>With interceptors:</b>
 * <pre>{@code
 * RestTransportConfig config = new RestTransportConfigBuilder()
 *     .httpClient(customClient)
 *     .addInterceptor(new LoggingInterceptor())
 *     .addInterceptor(new AuthInterceptor(credentialService))
 *     .build();
 * }</pre>
 *
 * <p>Each transport built without an explicit HTTP client selects one from the configured
 * providers. The transport closes clients whose providers transfer lifecycle ownership.
 * An explicitly supplied client remains owned by the application.
 *
 * @see RestTransportConfigBuilder
 * @see RestTransport
 * @see A2AHttpClient
 * @see org.a2aproject.sdk.client.http.JdkA2AHttpClient
 */
public class RestTransportConfig extends HttpTransportConfig<RestTransport> {

    private final @Nullable A2AHttpClient httpClient;
    private final A2AHttpClientConfiguration httpClientConfiguration;

    /**
     * Create a REST transport configuration with the default HTTP client.
     * <p>
     * The default provider selects the HTTP client. Consider using
     * {@link RestTransportConfigBuilder} instead for a more fluent API.
     */
    public RestTransportConfig() {
        this(null, false);
    }

    /**
     * Create a REST transport configuration with a custom HTTP client.
     * <p>
     * Consider using {@link RestTransportConfigBuilder} instead for a more fluent API.
     *
     * @param httpClient the HTTP client to use for REST requests
     */
    public RestTransportConfig(A2AHttpClient httpClient) {
        this(httpClient, false);
    }

    /**
     * Create a REST transport configuration with a custom HTTP client and redirect policy.
     *
     * @param httpClient the HTTP client to use for REST requests
     * @param followRedirects whether non-streaming POST requests may follow a single redirect, as
     *        described by {@link HttpTransportConfig#isFollowRedirects()}
     */
    public RestTransportConfig(@Nullable A2AHttpClient httpClient, boolean followRedirects) {
        this(httpClient, followRedirects, Set.of(), A2AHttpClientConfiguration.DEFAULT);
    }

    RestTransportConfig(@Nullable A2AHttpClient httpClient, boolean followRedirects, Set<String> redirectAllowedHeaders,
            A2AHttpClientConfiguration httpClientConfiguration) {
        super(followRedirects, redirectAllowedHeaders);
        this.httpClient = httpClient;
        this.httpClientConfiguration = httpClientConfiguration;
    }

    A2AHttpClientConfiguration httpClientConfiguration() {
        return httpClientConfiguration;
    }

    /**
     * Get the configured HTTP client.
     *
     * @return the HTTP client, or {@code null} if using the default
     */
    public @Nullable A2AHttpClient getHttpClient() {
        return httpClient;
    }
}
