package org.a2aproject.sdk.compat03.client.transport.grpc;

import io.grpc.Channel;
import java.util.function.Function;
import org.a2aproject.sdk.client.transport.grpc.binding.GrpcTargetBinding;
import org.a2aproject.sdk.compat03.client.transport.spi.ClientTransportProvider_v0_3;
import org.a2aproject.sdk.compat03.spec.A2AClientException_v0_3;
import org.a2aproject.sdk.compat03.spec.AgentCard_v0_3;
import org.a2aproject.sdk.compat03.spec.TransportProtocol_v0_3;

/**
 * Provider for gRPC transport implementation.
 */
public class GrpcTransportProvider_v0_3 implements ClientTransportProvider_v0_3<GrpcTransport_v0_3, GrpcTransportConfig_v0_3> {

    @Override
    public GrpcTransport_v0_3 create(GrpcTransportConfig_v0_3 grpcTransportConfig, AgentCard_v0_3 agentCard, String agentUrl) throws A2AClientException_v0_3 {
        Function<String,GrpcTargetBinding> bindingFactory = grpcTransportConfig.getBindingFactory();
        if (bindingFactory != null) {
            GrpcTargetBinding binding = bindingFactory.apply(agentUrl);
            if (binding == null) {
                throw new A2AClientException_v0_3("No trusted gRPC channel binding configured");
            }
            if (grpcTransportConfig.isApplicationManagedAuthentication()) {
                return new GrpcTransport_v0_3(binding.channel(), agentCard, grpcTransportConfig.getInterceptors());
            }
            return grpcTransportConfig.isInsecureAuthenticationAllowed()
                    ? GrpcTransport_v0_3.withInsecureBinding(binding, agentCard, grpcTransportConfig.getInterceptors())
                    : GrpcTransport_v0_3.withBinding(binding, agentCard, grpcTransportConfig.getInterceptors());
        }

        Function<String,Channel> channelFactory = grpcTransportConfig.getChannelFactory().orElse(null);
        Channel channel = channelFactory == null ? null : channelFactory.apply(agentUrl);
        if (channel != null) {
            return new GrpcTransport_v0_3(channel, agentCard, grpcTransportConfig.getInterceptors());
        }

        throw new A2AClientException_v0_3("Missing required GrpcTransportConfig");
    }

    @Override
    public String getTransportProtocol() {
        return TransportProtocol_v0_3.GRPC.asString();
    }

    @Override
    public Class<GrpcTransport_v0_3> getTransportProtocolClass() {
        return GrpcTransport_v0_3.class;
    }
}
