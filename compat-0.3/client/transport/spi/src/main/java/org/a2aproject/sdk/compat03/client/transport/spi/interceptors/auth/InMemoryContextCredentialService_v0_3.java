package org.a2aproject.sdk.compat03.client.transport.spi.interceptors.auth;

import static org.a2aproject.sdk.common.ClientCallContextKeys.SESSION_ID;

import java.util.logging.Logger;

import org.a2aproject.sdk.common.internal.ContextCredentialStore;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.ClientCallContext_v0_3;
import org.jspecify.annotations.Nullable;

/** An in-memory credential store keyed by destination, session and scheme. */
public class InMemoryContextCredentialService_v0_3 implements CredentialService_v0_3 {
    private static final Logger LOGGER = Logger.getLogger(InMemoryContextCredentialService_v0_3.class.getName());
    private final ContextCredentialStore credentialStore = new ContextCredentialStore();

    @Override
    public @Nullable String getCredential(@Nullable String destination, String securitySchemeName,
            @Nullable ClientCallContext_v0_3 clientCallContext) {
        return credentialStore.get(destination, () -> "",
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
        credentialStore.put(destination, "", sessionId, securitySchemeName, credential);
    }
}
