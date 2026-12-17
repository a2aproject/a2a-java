package org.a2aproject.sdk.common.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.logging.Logger;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class ContextCredentialStoreTest {
    private static final Logger LOGGER = Logger.getLogger(ContextCredentialStoreTest.class.getName());
    private final ContextCredentialStore store = new ContextCredentialStore();

    @Test
    void isolatesCredentialsByRecipientTenantSessionAndScheme() {
        store.put("agent-a", "tenant-a", "session", "bearer", "scoped-token");
        store.put("agent-a", "tenant-b", "session", "bearer", "other-tenant-token");
        store.put("agent-a", "", "session", "bearer", "unscoped-token");
        store.put("agent-b", "tenant-a", "session", "bearer", "other-agent-token");

        assertEquals("scoped-token", lookup("agent-a", "tenant-a", "session", "bearer"));
        assertEquals("other-tenant-token", lookup("agent-a", "tenant-b", "session", "bearer"));
        assertEquals("unscoped-token", lookup("agent-a", "", "session", "bearer"));
        assertEquals("other-agent-token", lookup("agent-b", "tenant-a", "session", "bearer"));
        assertNull(lookup("agent-a", "unknown", "session", "bearer"));
        assertNull(lookup("agent-a", "tenant-a", "other-session", "bearer"));
        assertNull(lookup("agent-a", "tenant-a", "session", "other-scheme"));
        assertNull(lookup("unknown", "tenant-a", "session", "bearer"));
    }

    @Test
    void rejectsBlankDestinationAndSessionWhenProvisioning() {
        assertThrows(IllegalArgumentException.class, () -> store.put("agent-a", null, "session", "bearer", "token"));
        assertThrows(IllegalArgumentException.class, () -> store.put(" ", "tenant-a", "session", "bearer", "token"));
        assertThrows(IllegalArgumentException.class, () -> store.put("agent-a", "tenant-a", "", "bearer", "token"));
    }

    @Test
    void returnsNoCredentialForMissingOrInvalidLookupScope() {
        store.put("agent-a", "tenant-a", "session", "bearer", "token");
        assertNull(lookup(null, "tenant-a", "session", "bearer"));
        assertNull(lookup(" ", "tenant-a", "session", "bearer"));
        assertNull(lookup("agent-a", "tenant-a", null, "bearer"));
        assertNull(lookup("agent-a", "tenant-a", " ", "bearer"));
        assertNull(lookup("agent-a", "tenant-a", 123, "bearer"));
    }

    @Test
    void evaluatesTenantOnlyForValidDestinationAndSession() {
        assertNull(store.get("", () -> {
            throw new AssertionError("Unexpected tenant lookup");
        }, () -> {
            throw new AssertionError("Unexpected session lookup");
        }, "bearer", LOGGER));
        assertNull(store.get("agent-a", () -> {
            throw new AssertionError("Unexpected tenant lookup");
        }, () -> "", "bearer", LOGGER));
    }

    private @Nullable String lookup(@Nullable String destination, String tenant, @Nullable Object session, String scheme) {
        return store.get(destination, () -> tenant, () -> session, scheme, LOGGER);
    }
}
