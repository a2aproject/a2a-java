package org.a2aproject.sdk.common.internal;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

/** Selects credential headers for a card's security alternatives, independent of the card model. */
public final class AuthenticationHeaders {
    public static final String AUTHORIZATION = "Authorization";
    public static final Set<String> DEFAULT_API_KEY_HEADERS = Set.of(
            "authorization", "x-api-key", "api-key", "x-auth-token", "x-authentication");

    private static final Header BASIC = new Header(AUTHORIZATION, "Basic ");
    private static final Header BEARER = new Header(AUTHORIZATION, "Bearer ");

    private final Set<String> apiKeyHeaders;

    public AuthenticationHeaders(Set<String> additionalApiKeyHeaders) {
        Set<String> headers = new HashSet<>(DEFAULT_API_KEY_HEADERS);
        for (String header : additionalApiKeyHeaders) {
            headers.add(header.toLowerCase(Locale.ROOT));
        }
        this.apiKeyHeaders = Set.copyOf(headers);
    }

    public record Header(String name, String prefix) {
    }

    public @Nullable Header forHttpScheme(String scheme) {
        if ("bearer".equalsIgnoreCase(scheme)) {
            return BEARER;
        }
        if ("basic".equalsIgnoreCase(scheme)) {
            return BASIC;
        }
        return null;
    }

    public Header forBearerToken() {
        return BEARER;
    }

    public @Nullable Header forHeaderApiKey(String name) {
        return apiKeyHeaders.contains(name.toLowerCase(Locale.ROOT)) ? new Header(name, "") : null;
    }

    /** Maps protocol-specific security requirements and schemes to header information. */
    public interface Adapter<R, S> {
        Set<String> schemeNames(R requirement);

        @Nullable Header headerForScheme(S scheme);
    }

    /** Looks up a credential, returning null when it is unavailable. */
    @FunctionalInterface
    public interface CredentialLookup {
        @Nullable String get(String schemeName);
    }

    /** Returns the first complete alternative, or null if no alternative can be satisfied. */
    public <R, S> @Nullable Map<String, String> resolve(@Nullable List<R> alternatives, @Nullable Map<String, S> schemes,
            Adapter<R, S> adapter, BiPredicate<String, S> externallySatisfied, CredentialLookup credentialLookup) {
        if (alternatives == null || alternatives.isEmpty()) {
            return Map.of();
        }
        for (R alternative : alternatives) {
            if (alternative != null) {
                Map<String, String> headers = resolveAlternative(adapter.schemeNames(alternative), schemes,
                        adapter::headerForScheme, externallySatisfied, credentialLookup);
                if (headers != null) {
                    return headers;
                }
            }
        }
        return null;
    }

    /** Returns lowercase header names reserved for SDK credentials without looking up any credentials. */
    public <R, S> Set<String> managedNames(@Nullable List<R> alternatives, @Nullable Map<String, S> schemes,
            Adapter<R, S> adapter, BiPredicate<String, S> externallySatisfied) {
        if (alternatives == null || schemes == null) {
            return Set.of();
        }
        Set<String> headers = new HashSet<>();
        for (R alternative : alternatives) {
            if (alternative == null) {
                continue;
            }
            for (String name : adapter.schemeNames(alternative)) {
                S scheme = schemes.get(name);
                if (scheme == null) {
                    continue;
                }
                Header header = adapter.headerForScheme(scheme);
                if (header != null && !externallySatisfied.test(name, scheme)) {
                    headers.add(header.name().toLowerCase(Locale.ROOT));
                }
            }
        }
        return Set.copyOf(headers);
    }

    private static <S> @Nullable Map<String, String> resolveAlternative(Set<String> names, @Nullable Map<String, S> schemes,
            Function<S, @Nullable Header> headerForScheme, BiPredicate<String, S> externallySatisfied,
            CredentialLookup credentialLookup) {
        Map<String, String> headers = new HashMap<>();
        Set<String> headerNames = new HashSet<>();
        for (String name : names) {
            S scheme = schemes == null ? null : schemes.get(name);
            if (scheme == null) {
                return null;
            }
            if (externallySatisfied.test(name, scheme)) {
                continue;
            }
            Header header = headerForScheme.apply(scheme);
            if (header == null || !headerNames.add(header.name().toLowerCase(Locale.ROOT))) {
                return null;
            }
            String value = credentialLookup.get(name);
            if (value == null) {
                return null;
            }
            headers.put(header.name(), header.prefix() + value);
        }
        return headers;
    }

    /** Applies credentials to a mutable HTTP header map using case-insensitive header names. */
    public static void apply(Map<String, String> headers, Map<String, String> credentials) {
        credentials.forEach((name, value) -> {
            headers.keySet().removeIf(existing -> existing.equalsIgnoreCase(name));
            headers.put(name, value);
        });
    }
}
