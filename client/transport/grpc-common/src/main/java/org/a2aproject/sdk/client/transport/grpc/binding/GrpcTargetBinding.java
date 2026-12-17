package org.a2aproject.sdk.client.transport.grpc.binding;

import static org.a2aproject.sdk.util.Assert.checkNotNullParam;

import io.grpc.Channel;
import org.jspecify.annotations.NullMarked;

/**
 * An application-approved channel, credential recipient, and call authority for either A2A protocol version.
 *
 * @param channel the channel used for calls
 * @param trustedRecipient the recipient identity used to look up credentials
 * @param expectedAuthority the expected gRPC call authority
 */
@NullMarked
public record GrpcTargetBinding(Channel channel, String trustedRecipient, String expectedAuthority) {
    /**
     * Creates a binding for the approved recipient and call authority.
     *
     * @param channel the channel used for calls
     * @param trustedRecipient the recipient identity used to look up credentials
     * @param expectedAuthority the expected gRPC call authority
     * @throws IllegalArgumentException if any argument is null or either string is blank
     */
    public GrpcTargetBinding {
        checkNotNullParam("channel", channel);
        checkNotNullParam("trustedRecipient", trustedRecipient);
        checkNotNullParam("expectedAuthority", expectedAuthority);
        if (trustedRecipient.isBlank() || expectedAuthority.isBlank()) {
            throw new IllegalArgumentException("trustedRecipient and expectedAuthority must not be blank");
        }
    }
}
