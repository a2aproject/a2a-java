package org.a2aproject.sdk.compat03.client.transport.spi.interceptors.auth;

import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.ClientCallContext_v0_3;
import org.jspecify.annotations.Nullable;

/**
 * Used to retrieve credentials.
 */
public interface CredentialService_v0_3 {

    /**
     * Retrieves a credential (e.g., token) for a security scheme.
     *
     * Implementations must return credentials only for their intended destination.
     *
     * @param destination the trusted recipient identity, or null if unavailable
     * @param securitySchemeName the name of the security scheme
     * @param clientCallContext the client call context, which may be {@code null}. For SDK-managed
     *        gRPC authentication, a snapshot contains only the string {@code sessionId} state;
     *        other state and headers are unavailable.
     * @return the credential or {@code null} if the credential could not be retrieved
     */
    @Nullable String getCredential(@Nullable String destination, String securitySchemeName, @Nullable ClientCallContext_v0_3 clientCallContext);

}
