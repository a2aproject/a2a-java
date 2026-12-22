package org.a2aproject.sdk.client.http;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Collections;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class HttpTargetBindingTest {
    private static final String ENDPOINT = "https://example.test:443/rpc";

    @Test
    void defaultBindingRequiresEndpointAuthority() {
        assertDoesNotThrow(() -> HttpTargetBinding.requireAuthority(ENDPOINT, Map.of(), null));
        assertDoesNotThrow(() -> HttpTargetBinding.requireAuthority(ENDPOINT, Map.of("host", "EXAMPLE.TEST"), null));
        assertThrows(IllegalArgumentException.class,
                () -> HttpTargetBinding.requireAuthority(ENDPOINT, Map.of("host", "example.test:8443"), null));
        assertThrows(IllegalArgumentException.class,
                () -> HttpTargetBinding.requireAuthority(ENDPOINT, Map.of("Host", "example.test."), null));
        assertThrows(IllegalArgumentException.class,
                () -> HttpTargetBinding.requireAuthority(ENDPOINT, Map.of("Host", "example.test", "host", "example.test"), null));
        assertThrows(IllegalArgumentException.class,
                () -> HttpTargetBinding.requireAuthority(ENDPOINT, Map.of(":authority", "example.test"), null));
    }

    @Test
    void explicitBindingPinsEndpointAndExpectedVirtualHost() {
        HttpTargetBinding binding = new HttpTargetBinding(ENDPOINT, "virtual.example");
        assertEquals("https://virtual.example:443/rpc", HttpTargetBinding.credentialDestination(ENDPOINT, binding));
        assertDoesNotThrow(() -> HttpTargetBinding.requireAuthority(ENDPOINT, Map.of("Host", "virtual.example"), binding));
        assertThrows(IllegalArgumentException.class, () -> HttpTargetBinding.requireAuthority(ENDPOINT, Map.of(), binding));
        assertThrows(IllegalArgumentException.class,
                () -> HttpTargetBinding.credentialDestination("https://example.test:443/other", binding));
    }

    @Test
    void acceptsBracketedIpv6LiteralsAndChecksTheirPort() {
        String endpoint = "https://[2001:db8::1]:443/rpc";
        assertDoesNotThrow(() -> HttpTargetBinding.requireAuthority(endpoint, Map.of("Host", "[2001:DB8::1]"), null));
        assertThrows(IllegalArgumentException.class,
                () -> HttpTargetBinding.requireAuthority(endpoint, Map.of("Host", "[2001:db8::1]:8443"), null));
        HttpTargetBinding binding = new HttpTargetBinding(endpoint, "[2001:DB8::2]:8443");
        assertEquals("https://[2001:db8::2]:8443/rpc", binding.credentialDestination());
        assertDoesNotThrow(() -> HttpTargetBinding.requireAuthority(endpoint, Map.of("Host", "[2001:db8::2]:8443"), binding));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "user@example.test", "example.test/rpc", "example.test?query", "example.test:", "example.test:0", "invalid host"
    })
    void rejectsInvalidAuthoritiesInHostHeaderAndBinding(String host) {
        assertThrows(IllegalArgumentException.class,
                () -> HttpTargetBinding.requireAuthority(ENDPOINT, Map.of("Host", host), null));
        assertThrows(IllegalArgumentException.class, () -> new HttpTargetBinding(ENDPOINT, host));
    }

    @ParameterizedTest
    @CsvSource({
            "https://example.test/api/, https://example.test:443/api, https://virtual.example:443/api",
            "https://example.test/, https://example.test:443, https://virtual.example:443",
            "https://example.test, https://example.test:443, https://virtual.example:443"
    })
    void normalizesRestEndpoint(String endpoint, String normalized, String credentialDestination) {
        HttpTargetBinding binding = HttpTargetBinding.forRest(endpoint, "virtual.example");
        assertEquals(normalized, binding.endpoint());
        assertEquals(credentialDestination, binding.credentialDestination());
    }

    @Test
    void rejectsNullHostValue() {
        assertThrows(IllegalArgumentException.class,
                () -> HttpTargetBinding.requireAuthority(ENDPOINT, Collections.singletonMap("Host", null), null));
    }
}
