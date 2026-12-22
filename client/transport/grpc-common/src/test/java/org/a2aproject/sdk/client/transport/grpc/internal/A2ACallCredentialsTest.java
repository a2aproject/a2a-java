package org.a2aproject.sdk.client.transport.grpc.internal;

import static org.a2aproject.sdk.common.ClientCallContextKeys.SESSION_ID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import io.grpc.CallCredentials.MetadataApplier;
import io.grpc.CallCredentials.RequestInfo;
import io.grpc.Channel;
import io.grpc.Metadata;
import io.grpc.SecurityLevel;
import io.grpc.Status;
import org.a2aproject.sdk.client.transport.grpc.binding.GrpcTargetBinding;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class A2ACallCredentialsTest {
    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private final GrpcTargetBinding binding = new GrpcTargetBinding(mock(Channel.class), "agent-a", "agent.example");
    private final MetadataApplier applier = mock(MetadataApplier.class);

    @Test
    void appliesCredentialForTrustedRecipientAfterAuthorityAndSecurityChecks() {
        A2ACallCredentials credentials = credentials(false, false, recipient -> {
            assertEquals("agent-a", recipient);
            return Map.of("Authorization", "Bearer example");
        });

        credentials.applyRequestMetadata(request("AGENT.EXAMPLE", SecurityLevel.PRIVACY_AND_INTEGRITY), Runnable::run, applier);

        ArgumentCaptor<Metadata> metadata = ArgumentCaptor.forClass(Metadata.class);
        verify(applier).apply(metadata.capture());
        assertEquals("Bearer example", metadata.getValue().get(AUTHORIZATION));
        verifyNoMoreInteractions(applier);
    }

    @Test
    void rejectsAuthorityMismatchBeforeSchedulingEvenWhenInsecureAuthenticationIsAllowed() {
        A2ACallCredentials credentials = credentials(true, true, this::unexpectedLookup);

        credentials.applyRequestMetadata(request("other.example", SecurityLevel.NONE), task -> {
            throw new AssertionError("Unexpected scheduling");
        }, applier);

        assertFailure(Status.Code.UNAUTHENTICATED, "gRPC recipient mismatch");
    }

    @Test
    void rejectsInsufficientTransportSecurityForAuthenticatedCall() {
        credentials(false, false, this::unexpectedLookup)
                .applyRequestMetadata(request("agent.example", SecurityLevel.NONE), Runnable::run, applier);

        assertFailure(Status.Code.UNAUTHENTICATED, "gRPC transport security mismatch");
    }

    @Test
    void permitsAnonymousFallbackWithoutLookingUpCredentials() {
        credentials(false, true, this::unexpectedLookup)
                .applyRequestMetadata(request("agent.example", SecurityLevel.NONE), Runnable::run, applier);

        ArgumentCaptor<Metadata> metadata = ArgumentCaptor.forClass(Metadata.class);
        verify(applier).apply(metadata.capture());
        assertEquals(Set.of(), metadata.getValue().keys());
        verifyNoMoreInteractions(applier);
    }

    @Test
    void proceedsWithoutCredentialsAndWarnsOnceAcrossCallsWhenLookupFindsNoMatch() {
        Logger logger = Logger.getLogger(A2ACallCredentials.class.getName());
        Level previousLevel = logger.getLevel();
        AtomicInteger warnings = new AtomicInteger();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel() == Level.WARNING) {
                    warnings.incrementAndGet();
                }
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        logger.setLevel(Level.WARNING);
        logger.addHandler(handler);
        AtomicBoolean warned = new AtomicBoolean();
        RequestInfo secureCall = request("agent.example", SecurityLevel.PRIVACY_AND_INTEGRITY);
        try {
            credentials(false, true, recipient -> Map.of()).applyRequestMetadata(secureCall, Runnable::run, applier);
            assertEquals(0, warnings.get());
            new A2ACallCredentials(binding, false, false, Set.of(), recipient -> null, warned)
                    .applyRequestMetadata(secureCall, Runnable::run, applier);
            new A2ACallCredentials(binding, false, false, Set.of(), recipient -> null, warned)
                    .applyRequestMetadata(secureCall, Runnable::run, applier);
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
        }

        assertEquals(1, warnings.get());
        ArgumentCaptor<Metadata> metadata = ArgumentCaptor.forClass(Metadata.class);
        verify(applier, times(3)).apply(metadata.capture());
        for (Metadata headers : metadata.getAllValues()) {
            assertEquals(Set.of(), headers.keys());
        }
        verifyNoMoreInteractions(applier);
    }

    @Test
    void handlesExecutorRejection() {
        credentials(false, false, this::unexpectedLookup)
                .applyRequestMetadata(request("agent.example", SecurityLevel.PRIVACY_AND_INTEGRITY), task -> {
                    verifyNoInteractions(applier);
                    throw new RejectedExecutionException("executor details");
                }, applier);

        assertFailure(Status.Code.UNAVAILABLE, "Credential lookup could not be scheduled");
    }

    @Test
    void snapshotsOnlyTheStringSessionId() {
        Map<String, Object> state = new HashMap<>(Map.of(SESSION_ID, "original", "other", "value"));

        Map<String, Object> snapshot = A2ACallCredentials.snapshotSessionState(state);
        state.put(SESSION_ID, 123);

        assertEquals(Map.of(SESSION_ID, "original"), snapshot);
        assertThrows(UnsupportedOperationException.class, () -> snapshot.put(SESSION_ID, "changed"));
        assertEquals(Map.of(), A2ACallCredentials.snapshotSessionState(state));
    }

    private A2ACallCredentials credentials(boolean allowInsecure, boolean anonymousAllowed,
            A2ACallCredentials.CredentialLookup lookup) {
        return new A2ACallCredentials(binding, allowInsecure, anonymousAllowed, Set.of("authorization"), lookup,
                new AtomicBoolean());
    }

    private static RequestInfo request(String authority, SecurityLevel securityLevel) {
        RequestInfo info = mock(RequestInfo.class);
        when(info.getAuthority()).thenReturn(authority);
        when(info.getSecurityLevel()).thenReturn(securityLevel);
        return info;
    }

    private void assertFailure(Status.Code code, String description) {
        ArgumentCaptor<Status> failure = ArgumentCaptor.forClass(Status.class);
        verify(applier).fail(failure.capture());
        assertEquals(code, failure.getValue().getCode());
        assertEquals(description, failure.getValue().getDescription());
        assertNull(failure.getValue().getCause());
        verifyNoMoreInteractions(applier);
    }

    private Map<String, String> unexpectedLookup(String recipient) {
        throw new AssertionError("Unexpected lookup for " + recipient);
    }
}
