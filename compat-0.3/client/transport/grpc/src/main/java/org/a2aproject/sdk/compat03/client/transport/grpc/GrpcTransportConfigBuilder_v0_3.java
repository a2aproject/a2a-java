package org.a2aproject.sdk.compat03.client.transport.grpc;

import java.util.ArrayList;
import java.util.function.Function;

import io.grpc.Channel;
import org.a2aproject.sdk.client.transport.grpc.binding.GrpcTargetBinding;
import org.a2aproject.sdk.compat03.client.transport.spi.ClientTransportConfigBuilder_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.ClientCallInterceptor_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.auth.AuthInterceptor_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.auth.CredentialService_v0_3;
import org.a2aproject.sdk.util.Assert;
import org.jspecify.annotations.Nullable;

public class GrpcTransportConfigBuilder_v0_3 extends ClientTransportConfigBuilder_v0_3<GrpcTransportConfig_v0_3, GrpcTransportConfigBuilder_v0_3> {

    private @Nullable Function<String, Channel> channelFactory;
    private @Nullable Function<String, GrpcTargetBinding> bindingFactory;
    private boolean allowInsecureAuthentication;
    private boolean applicationManagedAuthentication;
    private @Nullable CredentialService_v0_3 credentialService;

    /** Configure the destination-aware service used to obtain call credentials. */
    public GrpcTransportConfigBuilder_v0_3 credentialService(CredentialService_v0_3 service) {
        this.credentialService = Assert.checkNotNullParam("service", service);
        return this;
    }

    /** Configure trusted per-target channel bindings. Unknown targets must be rejected by the factory. */
    public GrpcTransportConfigBuilder_v0_3 channelBindingFactory(Function<String, GrpcTargetBinding> factory) {
        this.bindingFactory = Assert.checkNotNullParam("factory", factory);
        return this;
    }

    /** Use the configured channel for authentication, such as mTLS or a channel interceptor. */
    public GrpcTransportConfigBuilder_v0_3 applicationManagedAuthentication(boolean enabled) {
        this.applicationManagedAuthentication = enabled;
        return this;
    }

    /** Allow credentials over insecure channels, intended only for controlled test environments. */
    public GrpcTransportConfigBuilder_v0_3 allowInsecureAuthentication(boolean allow) {
        this.allowInsecureAuthentication = allow;
        return this;
    }

    public GrpcTransportConfigBuilder_v0_3 channelFactory(Function<String, Channel> channelFactory) {
        Assert.checkNotNullParam("channelFactory", channelFactory);

        this.channelFactory = channelFactory;

        return this;
    }

    @Override
    public GrpcTransportConfig_v0_3 build() {
        if (channelFactory == null && bindingFactory == null) {
            throw new IllegalStateException("A channel factory or trusted channel binding factory must be set");
        }
        if (channelFactory != null && bindingFactory != null) {
            throw new IllegalStateException("Configure either a gRPC channel factory or a trusted channel binding factory");
        }
        GrpcTransportConfig_v0_3 config = channelFactory == null
                ? new GrpcTransportConfig_v0_3() : new GrpcTransportConfig_v0_3(channelFactory);
        if (bindingFactory != null) {
            config.setBindingFactory(bindingFactory);
        }
        config.setAllowInsecureAuthentication(allowInsecureAuthentication);
        config.setApplicationManagedAuthentication(applicationManagedAuthentication);
        ArrayList<ClientCallInterceptor_v0_3> configuredInterceptors = new ArrayList<>(interceptors);
        long authCount = configuredInterceptors.stream().filter(AuthInterceptor_v0_3.class::isInstance).count();
        if (authCount > 1 || (authCount != 0 && credentialService != null)) {
            throw new IllegalStateException("Configure exactly one gRPC authentication source");
        }
        if (applicationManagedAuthentication && (authCount != 0 || credentialService != null)) {
            throw new IllegalStateException("Application-managed gRPC authentication cannot be combined with SDK-managed authentication");
        }
        if ((authCount != 0 || credentialService != null) && bindingFactory == null) {
            throw new IllegalStateException("gRPC authentication requires a trusted channel binding factory");
        }
        if (credentialService != null) {
            configuredInterceptors.add(new AuthInterceptor_v0_3(credentialService));
        }
        config.setInterceptors(configuredInterceptors);
        return config;
    }
}
