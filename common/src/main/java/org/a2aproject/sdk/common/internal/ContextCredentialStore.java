package org.a2aproject.sdk.common.internal;

import static org.a2aproject.sdk.common.ClientCallContextKeys.SESSION_ID;
import static org.a2aproject.sdk.util.Assert.checkNotNullParam;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;
import java.util.logging.Logger;

import org.jspecify.annotations.Nullable;

/** Storage for the in-memory credential services, scoped to a recipient, tenant, session and scheme. */
public final class ContextCredentialStore {
    private final ConcurrentMap<Recipient, ConcurrentMap<String, ConcurrentMap<String, String>>> recipients =
            new ConcurrentHashMap<>();

    private record Recipient(String destination, String tenant) {
    }

    public @Nullable String get(@Nullable String destination, Supplier<String> tenant,
            Supplier<@Nullable Object> session, String scheme, Logger logger) {
        if (destination == null || destination.isBlank()
                || !(session.get() instanceof String sessionId) || sessionId.isBlank()) {
            return null;
        }
        Map<String, ConcurrentMap<String, String>> sessions = recipients.get(new Recipient(destination, tenant.get()));
        if (sessions == null) {
            logger.fine(() -> {
                List<String> known = recipients.keySet().stream().map(Recipient::destination).distinct().sorted().toList();
                String reason = known.contains(destination)
                        ? "Credential lookup matched the destination, but no credential scope for the requested tenant."
                        : "Credential lookup found no matching destination.";
                return reason + " Configured destinations: "
                        + known.stream().map(name -> name.replaceAll("[\\p{Cntrl}]", "?")).toList();
            });
            return null;
        }
        Map<String, String> credentials = sessions.get(sessionId);
        return credentials == null ? null : credentials.get(scheme);
    }

    public void put(String destination, String tenant, String sessionId, String scheme, String credential) {
        checkNotNullParam("destination", destination);
        checkNotNullParam("tenant", tenant);
        checkNotNullParam(SESSION_ID, sessionId);
        checkNotNullParam("securitySchemeName", scheme);
        checkNotNullParam("credential", credential);
        if (destination.isBlank() || sessionId.isBlank()) {
            throw new IllegalArgumentException("destination and sessionId must not be blank");
        }
        recipients.computeIfAbsent(new Recipient(destination, tenant), ignored -> new ConcurrentHashMap<>())
                .computeIfAbsent(sessionId, ignored -> new ConcurrentHashMap<>())
                .put(scheme, credential);
    }
}
