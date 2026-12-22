package org.a2aproject.sdk.spec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;

class OAuthFlowsTest {

    private final AuthorizationCodeOAuthFlow authorizationCode =
            new AuthorizationCodeOAuthFlow("https://example.com/authorize", null, Map.of(), "https://example.com/token", false);
    private final ClientCredentialsOAuthFlow clientCredentials =
            new ClientCredentialsOAuthFlow(null, Map.of(), "https://example.com/token");
    private final DeviceCodeOAuthFlow deviceCode =
            new DeviceCodeOAuthFlow("https://example.com/device", "https://example.com/token", null, Map.of());

    @Test
    void acceptsZeroOrOneFlow() {
        assertEquals(new OAuthFlows(null, null, null), OAuthFlows.builder().build());
        assertEquals(authorizationCode, OAuthFlows.builder().authorizationCode(authorizationCode).build().authorizationCode());
        assertEquals(clientCredentials, OAuthFlows.builder().clientCredentials(clientCredentials).build().clientCredentials());
        assertEquals(deviceCode, OAuthFlows.builder().deviceCode(deviceCode).build().deviceCode());
    }

    @Test
    void rejectsMultipleFlows() {
        assertThrows(IllegalArgumentException.class, () -> new OAuthFlows(authorizationCode, clientCredentials, null));
        assertThrows(IllegalArgumentException.class, () -> new OAuthFlows(authorizationCode, null, deviceCode));
        assertThrows(IllegalArgumentException.class, () -> new OAuthFlows(null, clientCredentials, deviceCode));
        assertThrows(IllegalArgumentException.class, () -> OAuthFlows.builder()
                .authorizationCode(authorizationCode).clientCredentials(clientCredentials).deviceCode(deviceCode).build());
    }
}
