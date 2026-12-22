package org.a2aproject.sdk.client.transport.spi.interceptors.auth;

import static org.a2aproject.sdk.common.ClientCallContextKeys.SESSION_ID;

import java.util.Objects;
import java.util.logging.Logger;

import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.common.internal.ContextCredentialStore;
import org.a2aproject.sdk.spec.util.Utils;
import org.a2aproject.sdk.util.Assert;
import org.jspecify.annotations.Nullable;

/** An in-memory credential store keyed by destination, tenant, session and scheme. */
public class InMemoryContextCredentialService implements CredentialService {
    private static final Logger LOGGER = Logger.getLogger(InMemoryContextCredentialService.class.getName());
    private final ContextCredentialStore credentialStore = new ContextCredentialStore();

    @Override
    public @Nullable String getCredential(@Nullable String destination, String securitySchemeName,
            @Nullable ClientCallContext clientCallContext) {
        return getCredential(destination, null, securitySchemeName, clientCallContext);
    }

    @Override
    public @Nullable String getCredential(@Nullable String destination, @Nullable String tenant, String securitySchemeName,
            @Nullable ClientCallContext clientCallContext) {
        return credentialStore.get(destination, () -> normalizeTenant(tenant),
                () -> clientCallContext == null ? null : clientCallContext.getState().get(SESSION_ID), securitySchemeName, LOGGER);
    }

    /**
     * Provision a credential for a trusted recipient and session.
     * @param destination trusted recipient identity
     * @param sessionId session ID
     * @param securitySchemeName security scheme name
     * @param credential credential value
     */
    public void setCredential(String destination, String sessionId, String securitySchemeName, String credential) {
        setCredential(destination, null, sessionId, securitySchemeName, credential);
    }

    /**
     * Provisions a credential for a specific recipient, tenant and session.
     *
     * @param destination trusted recipient identity
     * @param tenant nonempty tenant identity, normalized as for routing
     * @param sessionId session ID
     * @param securitySchemeName security scheme name
     * @param credential credential value
     */
    public void setTenantCredential(String destination, String tenant, String sessionId,
            String securitySchemeName, String credential) {
        Assert.checkNotNullParam("tenant", tenant);
        String canonicalTenant = Utils.canonicalizeTenant(tenant);
        if (canonicalTenant == null) {
            throw new IllegalArgumentException("tenant must not be blank");
        }
        setCredential(destination, canonicalTenant, sessionId, securitySchemeName, credential);
    }

    private void setCredential(String destination, @Nullable String tenant, String sessionId,
            String securitySchemeName, String credential) {
        credentialStore.put(destination, normalizeTenant(tenant), sessionId, securitySchemeName, credential);
    }

    private static String normalizeTenant(@Nullable String tenant) {
        return Objects.toString(Utils.canonicalizeTenant(tenant), "");
    }
}
