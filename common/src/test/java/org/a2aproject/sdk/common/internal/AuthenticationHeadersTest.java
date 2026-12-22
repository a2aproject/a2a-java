package org.a2aproject.sdk.common.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.a2aproject.sdk.common.internal.AuthenticationHeaders.Header;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class AuthenticationHeadersTest {
    private final AuthenticationHeaders headers = new AuthenticationHeaders(Set.of("X-Custom-Key"));
    private final AuthenticationHeaders.Adapter<Set<String>, String> adapter = new AuthenticationHeaders.Adapter<>() {
        @Override
        public Set<String> schemeNames(Set<String> requirement) {
            return requirement;
        }

        @Override
        public @Nullable Header headerForScheme(String scheme) {
            return AuthenticationHeadersTest.this.headerForScheme(scheme);
        }
    };

    @Test
    void selectsFirstCompleteAlternative() {
        List<Set<String>> alternatives = List.of(Set.of("missing"), Set.of("bearer", "apiKey"), Set.of("basic"));
        Map<String, String> schemes = Map.of("missing", "bearer", "bearer", "BEARER", "apiKey", "X-Custom-Key", "basic", "basic");
        Map<String, String> values = Map.of("bearer", "token", "apiKey", "key", "basic", "user-password");
        List<String> lookedUp = new ArrayList<>();

        Map<String, String> selected = headers.resolve(alternatives, schemes, adapter,
                (name, scheme) -> false, name -> {
                    lookedUp.add(name);
                    return values.get(name);
                });

        assertEquals(Map.of("Authorization", "Bearer token", "X-Custom-Key", "key"), selected);
        assertEquals("missing", lookedUp.get(0));
        assertEquals(Set.of("missing", "bearer", "apiKey"), Set.copyOf(lookedUp));
        assertEquals(3, lookedUp.size());
    }

    @Test
    void allExternallySatisfiedAlternativeRequiresNoLookup() {
        Map<String, String> selected = headers.resolve(List.of(Set.of("mtls"), Set.of("bearer")),
                Map.of("mtls", "mtls", "bearer", "bearer"), adapter,
                (name, scheme) -> "mtls".equals(scheme), name -> {
                    throw new AssertionError("Unexpected credential lookup for " + name);
                });

        assertEquals(Map.of(), selected);
    }

    @Test
    void rejectsCaseInsensitiveHeaderCollisionAndTriesNextAlternative() {
        Set<String> collision = Set.of("bearer", "apiKey");
        Map<String, String> schemes = Map.of("bearer", "bearer", "apiKey", "aUtHoRiZaTiOn", "basic", "BASIC");

        assertNull(headers.resolve(List.of(collision), schemes, adapter,
                (name, scheme) -> false, name -> "value"));
        assertEquals(Map.of("Authorization", "Basic value"),
                headers.resolve(List.of(collision, Set.of("basic")), schemes, adapter,
                        (name, scheme) -> false, name -> "value"));
    }

    @Test
    void managedNamesDeduplicatesAcrossAlternativesAndSkipsUnsupportedAndExternalSchemes() {
        List<Set<String>> alternatives = List.of(Set.of("bearer", "external", "unsupported"), Set.of("basic", "custom", "undefined"));
        Map<String, String> schemes = Map.of("bearer", "bearer", "basic", "basic", "external", "X-API-Key",
                "unsupported", "X-Unlisted", "custom", "X-CUSTOM-KEY");

        assertEquals(Set.of("authorization", "x-custom-key"),
                headers.managedNames(alternatives, schemes, adapter,
                        (name, scheme) -> "external".equals(name)));
    }

    @Test
    void replacesAllCaseVariantsAndPreservesApplicationHeaders() {
        Map<String, String> request = new HashMap<>(Map.of("AUTHORIZATION", "old", "authorization", "stale", "X-Request-Id", "123"));

        AuthenticationHeaders.apply(request, Map.of("Authorization", "Bearer fresh"));

        assertEquals(Map.of("Authorization", "Bearer fresh", "X-Request-Id", "123"), request);
    }

    private @Nullable Header headerForScheme(String scheme) {
        Header http = headers.forHttpScheme(scheme);
        return http != null ? http : headers.forHeaderApiKey(scheme);
    }
}
