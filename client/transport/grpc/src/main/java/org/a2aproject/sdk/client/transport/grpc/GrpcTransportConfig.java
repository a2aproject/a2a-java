package org.a2aproject.sdk.client.transport.grpc;

import java.util.Optional;
import java.util.function.Function;

import org.a2aproject.sdk.client.transport.grpc.binding.GrpcTargetBinding;
import org.a2aproject.sdk.client.transport.spi.ClientTransportConfig;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.util.Assert;
import io.grpc.Channel;
import org.jspecify.annotations.Nullable;

/**
 * Configuration for the gRPC transport protocol.
 * <p>
 * This configuration class allows customization of the gRPC channel factory used for
 * communication with A2A agents. Unlike other transports, gRPC requires a channel factory
 * to be explicitly provided - there is no default implementation.
 * <p>
 * <b>Channel Factory Requirement:</b> Provide a channel factory or a trusted channel binding
 * factory. Both let the application configure connection pooling, TLS, load balancing, and
 * interceptors. SDK-managed authentication requires a trusted channel binding factory.
 * <p>
 * <b>Basic usage with ManagedChannel:</b>
 * <pre>{@code
 * // Simple insecure channel for development
 * Function<String, Channel> channelFactory = url -> {
 *     String target = extractTarget(url); // e.g., "localhost:9999"
 *     return ManagedChannelBuilder.forTarget(target)
 *         .usePlaintext()
 *         .build();
 * };
 *
 * GrpcTransportConfig config = new GrpcTransportConfigBuilder()
 *     .channelFactory(channelFactory)
 *     .build();
 *
 * Client client = Client.builder(agentCard)
 *     .withTransport(GrpcTransport.class, config)
 *     .build();
 * }</pre>
 * <p>
 * <b>Production configuration with TLS and timeouts:</b>
 * <pre>{@code
 * Function<String, Channel> channelFactory = url -> {
 *     String target = extractTarget(url);
 *     return ManagedChannelBuilder.forTarget(target)
 *         .useTransportSecurity()
 *         .keepAliveTime(30, TimeUnit.SECONDS)
 *         .idleTimeout(5, TimeUnit.MINUTES)
 *         .maxInboundMessageSize(10 * 1024 * 1024) // 10MB
 *         .build();
 * };
 *
 * GrpcTransportConfig config = new GrpcTransportConfigBuilder()
 *     .channelFactory(channelFactory)
 *     .build();
 * }</pre>
 * <p>
 * <b>With load balancing and connection pooling:</b>
 * <pre>{@code
 * Function<String, Channel> channelFactory = url -> {
 *     String target = extractTarget(url);
 *     return ManagedChannelBuilder.forTarget(target)
 *         .defaultLoadBalancingPolicy("round_robin")
 *         .maxInboundMessageSize(50 * 1024 * 1024)
 *         .keepAliveTime(30, TimeUnit.SECONDS)
 *         .keepAliveTimeout(10, TimeUnit.SECONDS)
 *         .build();
 * };
 * }</pre>
 * <p>
 * <b>With SDK-managed authentication:</b>
 * <pre>{@code
 * String approvedTarget = "dns:///agent.example:443"; // From application configuration
 * ManagedChannel channel = ManagedChannelBuilder.forTarget(approvedTarget)
 *     .useTransportSecurity()
 *     .build();
 *
 * GrpcTransportConfig config = new GrpcTransportConfigBuilder()
 *     .channelBindingFactory(target -> {
 *         if (!approvedTarget.equals(target.url())) {
 *             throw new IllegalArgumentException("Untrusted gRPC target");
 *         }
 *         return new GrpcTargetBinding(channel, "agent-production", channel.authority());
 *     })
 *     .credentialService(credentialService) // Provision credentials for "agent-production"
 *     .build();
 * }</pre>
 * <p>
 * <b>Channel Lifecycle:</b> The channel factory creates channels on-demand when the client
 * connects to an agent. You are responsible for shutting down channels when the client is
 * closed. Consider using {@code ManagedChannel.shutdown()} in a cleanup hook.
 *
 * @see GrpcTransportConfigBuilder
 * @see GrpcTransport
 * @see org.a2aproject.sdk.client.transport.spi.ClientTransportConfig
 * @see io.grpc.ManagedChannelBuilder
 */
public class GrpcTransportConfig extends ClientTransportConfig<GrpcTransport> {

    private final @Nullable Function<String, Channel> channelFactory;
    private @Nullable Function<AgentInterface, GrpcTargetBinding> bindingFactory;
    private boolean allowInsecureAuthentication;
    private boolean applicationManagedAuthentication;

    void setBindingFactory(Function<AgentInterface, GrpcTargetBinding> factory) {
        this.bindingFactory = factory;
    }

    @Nullable Function<AgentInterface, GrpcTargetBinding> getBindingFactory() {
        return bindingFactory;
    }

    void setApplicationManagedAuthentication(boolean enabled) {
        this.applicationManagedAuthentication = enabled;
    }

    boolean isApplicationManagedAuthentication() {
        return applicationManagedAuthentication;
    }

    void setAllowInsecureAuthentication(boolean allow) {
        this.allowInsecureAuthentication = allow;
    }

    boolean isInsecureAuthenticationAllowed() {
        return allowInsecureAuthentication;
    }

    /**
     * Create a gRPC transport configuration with a custom channel factory.
     * <p>
     * Consider using {@link GrpcTransportConfigBuilder} instead for a more fluent API.
     *
     * @param channelFactory function to create gRPC channels from agent URLs (must not be null)
     * @throws IllegalArgumentException if channelFactory is null
     */
    public GrpcTransportConfig(Function<String, Channel> channelFactory) {
        Assert.checkNotNullParam("channelFactory", channelFactory);
        this.channelFactory = channelFactory;
    }

    /** Configuration backed exclusively by a trusted binding factory. */
    GrpcTransportConfig() {
        this.channelFactory = null;
    }

    /**
     * Get the configured channel factory.
     *
     * @return the channel factory, or an empty optional for a binding-only configuration
     */
    public Optional<Function<String, Channel>> getChannelFactory() {
        return Optional.ofNullable(this.channelFactory);
    }
}
