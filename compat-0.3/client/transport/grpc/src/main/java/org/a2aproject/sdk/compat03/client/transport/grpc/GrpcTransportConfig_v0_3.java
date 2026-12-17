package org.a2aproject.sdk.compat03.client.transport.grpc;

import io.grpc.Channel;
import org.a2aproject.sdk.client.transport.grpc.binding.GrpcTargetBinding;
import org.a2aproject.sdk.compat03.client.transport.spi.ClientTransportConfig_v0_3;
import org.a2aproject.sdk.util.Assert;

import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

public class GrpcTransportConfig_v0_3 extends ClientTransportConfig_v0_3<GrpcTransport_v0_3> {

    private final @Nullable Function<String, Channel> channelFactory;
    private @Nullable Function<String, GrpcTargetBinding> bindingFactory;
    private boolean allowInsecureAuthentication;
    private boolean applicationManagedAuthentication;

    void setBindingFactory(Function<String, GrpcTargetBinding> factory) {
        this.bindingFactory = factory;
    }

    @Nullable Function<String, GrpcTargetBinding> getBindingFactory() {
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

    public GrpcTransportConfig_v0_3(Function<String, Channel> channelFactory) {
        Assert.checkNotNullParam("channelFactory", channelFactory);
        this.channelFactory = channelFactory;
    }

    /** Configuration backed exclusively by a trusted binding factory. */
    GrpcTransportConfig_v0_3() {
        this.channelFactory = null;
    }

    /** Returns the channel factory, or an empty optional for a binding-only configuration.
     * @return an optional containing the channel factory, if present
     */
    public Optional<Function<String, Channel>> getChannelFactory() {
        return Optional.ofNullable(this.channelFactory);
    }
}
