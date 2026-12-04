package org.a2aproject.sdk.client.transport.spi.interceptors.auth;

import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.jspecify.annotations.Nullable;

/**
 * Used to retrieve credentials.
 */
public interface CredentialService {

    /**
     * Retrieves a credential (e.g., token) for a security scheme.
     *
     * @param securitySchemeName the name of the security scheme
     * @param clientCallContext the client call context, which may be {@code null}.
     * @return the credential or {@code null} if the credential could not be retrieved
     */
    @Nullable String getCredential(String securitySchemeName, @Nullable ClientCallContext clientCallContext);

    /**
     * Retrieves a credential for the routed tenant. Implementations can override this method
     * for tenant-specific credentials; the default delegates to the original lookup.
     *
     * @param securitySchemeName the name of the security scheme
     * @param tenant the selected tenant, or null for an unscoped request
     * @param clientCallContext the call context, which may be null
     * @return the credential, or null if unavailable
     */
    default @Nullable String getCredential(String securitySchemeName, @Nullable String tenant,
            @Nullable ClientCallContext clientCallContext) {
        return getCredential(securitySchemeName, clientCallContext);
    }
}
