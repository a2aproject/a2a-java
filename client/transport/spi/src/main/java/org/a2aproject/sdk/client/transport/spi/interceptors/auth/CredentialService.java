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
     * Implementations must return credentials only for their intended destination.
     *
     * @param destination the trusted recipient identity, or null if unavailable
     * @param securitySchemeName the name of the security scheme
     * @param clientCallContext the client call context, which may be {@code null}. For SDK-managed
     *        gRPC authentication, a snapshot contains only the string {@code sessionId} state;
     *        other state and headers are unavailable.
     * @return the credential or {@code null} if the credential could not be retrieved
     */
    @Nullable String getCredential(@Nullable String destination, String securitySchemeName, @Nullable ClientCallContext clientCallContext);

    /**
     * Retrieves credentials scoped to a tenant. Implementations using tenant-specific credentials
     * must override this method. The default only permits destination-only lookups without a tenant.
     * @param destination approved credential recipient, if available
     * @param tenant effective tenant, or null when no tenant is specified
     * @param securitySchemeName security scheme to satisfy
     * @param clientCallContext per-call credential context, if available
     * @return credential value, or null when no credential matches
     */
    default @Nullable String getCredential(@Nullable String destination, @Nullable String tenant,
            String securitySchemeName, @Nullable ClientCallContext clientCallContext) {
        return tenant == null || tenant.isBlank()
                ? getCredential(destination, securitySchemeName, clientCallContext) : null;
    }

}
