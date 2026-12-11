package org.a2aproject.sdk.client.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.a2aproject.sdk.client.http.A2AHttpClientFactory.ClientSelection;
import org.junit.jupiter.api.Test;

class HttpStreamLifecycleTest {
    @Test
    void closeCancelsPendingStreamsOnlyOnceAndClosesOwnedClient() {
        var client = new PendingSseHttpClient();
        var lifecycle = new HttpStreamLifecycle(new ClientSelection(client, true));
        var pending = new CompletableFuture<Void>();
        var completed = new CompletableFuture<Void>();
        var cancellations = new AtomicInteger();
        assertSame(pending, lifecycle.track(pending, cancellations::incrementAndGet));
        lifecycle.track(completed, cancellations::incrementAndGet);
        completed.complete(null);
        assertNull(lifecycle.track(null, cancellations::incrementAndGet));

        lifecycle.close();
        lifecycle.close();

        assertTrue(pending.isCancelled());
        assertFalse(completed.isCancelled());
        assertEquals(1, cancellations.get());
        assertEquals(1, client.closeCount());
    }

    @Test
    void trackAfterCloseCancelsImmediatelyWithoutClosingUnownedClient() {
        var client = new PendingSseHttpClient();
        var lifecycle = new HttpStreamLifecycle(new ClientSelection(client, false));
        lifecycle.close();
        var pending = new CompletableFuture<Void>();
        var cancellations = new AtomicInteger();

        assertSame(pending, lifecycle.track(pending, cancellations::incrementAndGet));

        assertTrue(pending.isCancelled());
        assertEquals(1, cancellations.get());
        assertEquals(0, client.closeCount());
    }

    @Test
    void closeAccumulatesFailuresAndStillCancelsStreamsAndClosesClient() {
        var first = new IllegalStateException("first");
        var second = new IllegalStateException("second");
        var closeFailure = new IllegalStateException("client close");
        var client = new PendingSseHttpClient() {
            @Override
            public void close() {
                super.close();
                throw closeFailure;
            }
        };
        var lifecycle = new HttpStreamLifecycle(new ClientSelection(client, true));
        var stream1 = new CompletableFuture<Void>();
        var stream2 = new CompletableFuture<Void>();
        lifecycle.track(stream1, () -> { throw first; });
        lifecycle.track(stream2, () -> { throw second; });

        RuntimeException thrown = assertThrows(RuntimeException.class, lifecycle::close);

        assertTrue(stream1.isCancelled());
        assertTrue(stream2.isCancelled());
        assertEquals(1, client.closeCount());
        assertTrue(thrown == first || thrown == second);
        var failures = new ArrayList<Throwable>(List.of(thrown.getSuppressed()));
        failures.add(thrown);
        assertTrue(failures.containsAll(List.of(first, second, closeFailure)));
        assertEquals(3, failures.size());
        lifecycle.close();
        assertEquals(1, client.closeCount());
    }

    @Test
    void repeatedExceptionIsNotSuppressedOnItself() {
        var failure = new IllegalStateException("shared");
        var lifecycle = new HttpStreamLifecycle(new ClientSelection(new PendingSseHttpClient(), false));
        var first = new CompletableFuture<Void>();
        var second = new CompletableFuture<Void>();
        lifecycle.track(first, () -> { throw failure; });
        lifecycle.track(second, () -> { throw failure; });

        assertSame(failure, assertThrows(IllegalStateException.class, lifecycle::close));
        assertEquals(0, failure.getSuppressed().length);
        assertTrue(first.isCancelled());
        assertTrue(second.isCancelled());
    }

    @Test
    void checkedClientCloseFailureIsWrapped() {
        var failure = new IOException("close failed");
        class FailingClient extends JdkA2AHttpClient implements AutoCloseable {
            @Override
            public void close() throws IOException {
                throw failure;
            }
        }
        var lifecycle = new HttpStreamLifecycle(new ClientSelection(new FailingClient(), true));

        var thrown = assertThrows(IllegalStateException.class, lifecycle::close);
        assertSame(failure, thrown.getCause());
    }

    @Test
    void ownedNonCloseableClientIsLogged() {
        Logger logger = Logger.getLogger(HttpStreamLifecycle.class.getName());
        Level previous = logger.getLevel();
        List<LogRecord> records = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() { }

            @Override
            public void close() { }
        };
        handler.setLevel(Level.FINE);
        logger.addHandler(handler);
        logger.setLevel(Level.FINE);
        try {
            new HttpStreamLifecycle(new ClientSelection(new JdkA2AHttpClient(), true)).close();
            assertTrue(records.stream().anyMatch(record -> record.getLevel() == Level.FINE
                    && record.getMessage().contains(JdkA2AHttpClient.class.getName())));
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previous);
        }
    }
}
