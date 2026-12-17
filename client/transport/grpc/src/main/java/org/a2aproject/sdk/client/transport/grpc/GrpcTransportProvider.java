package org.a2aproject.sdk.client.transport.grpc;

import io.grpc.Channel;
import java.util.function.Function;
import org.a2aproject.sdk.client.transport.grpc.binding.GrpcTargetBinding;
import org.a2aproject.sdk.client.transport.spi.ClientTransportProvider;
import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.TransportProtocol;

/**
 * Provider for gRPC transport implementation.
 */
public class GrpcTransportProvider implements ClientTransportProvider<GrpcTransport, GrpcTransportConfig> {

    @Override
    public boolean supportsTenantRouting() {
        return true;
    }

    @Override
    public GrpcTransport create(GrpcTransportConfig grpcTransportConfig, AgentCard agentCard, AgentInterface agentInterface) throws A2AClientException {
        Function<AgentInterface,GrpcTargetBinding> bindingFactory = grpcTransportConfig.getBindingFactory();
        if (bindingFactory != null) {
            GrpcTargetBinding binding = bindingFactory.apply(agentInterface);
            if (binding == null) {
                throw new A2AClientException("No trusted gRPC channel binding configured");
            }
            if (grpcTransportConfig.isApplicationManagedAuthentication()) {
                return new GrpcTransport(binding.channel(), agentCard, agentInterface.tenant(), grpcTransportConfig.getInterceptors());
            }
            return grpcTransportConfig.isInsecureAuthenticationAllowed()
                    ? GrpcTransport.withInsecureBinding(binding, agentCard, agentInterface.tenant(), grpcTransportConfig.getInterceptors())
                    : GrpcTransport.withBinding(binding, agentCard, agentInterface.tenant(), grpcTransportConfig.getInterceptors());
        }

        Function<String,Channel> channelFactory = grpcTransportConfig.getChannelFactory().orElse(null);
        Channel channel = channelFactory == null ? null : channelFactory.apply(agentInterface.url());
        if (channel != null) {
            return new GrpcTransport(channel, agentCard, agentInterface.tenant(), grpcTransportConfig.getInterceptors());
        }

        throw new A2AClientException("Missing required GrpcTransportConfig");
    }

    @Override
    public String getTransportProtocol() {
        return TransportProtocol.GRPC.asString();
    }

    @Override
    public Class<GrpcTransport> getTransportProtocolClass() {
        return GrpcTransport.class;
    }
}
