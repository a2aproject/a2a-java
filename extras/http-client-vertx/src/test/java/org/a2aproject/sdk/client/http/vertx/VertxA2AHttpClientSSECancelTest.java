package org.a2aproject.sdk.client.http.vertx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Covers cancellation of the future returned by the SSE methods: it resets the request, which
 * releases the connection, and nothing more is delivered to the callbacks of the stream.
 */
class VertxA2AHttpClientSSECancelTest {

    private static final byte[] STREAM_HEAD = ("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n"
            + "Transfer-Encoding: chunked\r\n\r\n").getBytes(StandardCharsets.US_ASCII);

    private final List<String> events = new CopyOnWriteArrayList<>();
    private final List<Throwable> errors = new CopyOnWriteArrayList<>();
    private final AtomicInteger completions = new AtomicInteger();
    private final CountDownLatch firstEvent = new CountDownLatch(1);
    private VertxA2AHttpClient client;
    private ExecutorService serverThread;
    private ServerSocket server;

    @BeforeEach
    void setUp() throws IOException {
        client = new VertxA2AHttpClient();
        serverThread = Executors.newSingleThreadExecutor();
        server = new ServerSocket(0);
    }

    @AfterEach
    void tearDown() throws IOException {
        server.close();
        serverThread.shutdownNow();
        client.close();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cancellingAnOpenStreamReleasesTheConnection(boolean post) throws Exception {
        CountDownLatch cancelled = new CountDownLatch(1);
        Future<Boolean> released = serverThread.submit(() -> {
            try (Socket socket = server.accept()) {
                socket.setSoTimeout(5000);
                BufferedReader reader = reader(socket);
                readRequest(reader);
                OutputStream output = socket.getOutputStream();
                output.write(STREAM_HEAD);
                writeEvent(output, "first");
                // An agent that is still working sends more events. A cancelled stream must not deliver them.
                cancelled.await(5, TimeUnit.SECONDS);
                try {
                    writeEvent(output, "after cancellation");
                } catch (IOException e) {
                    return true;
                }
                return clientLeft(reader);
            }
        });
        CompletableFuture<Void> stream = openStream(post);
        assertTrue(firstEvent.await(10, TimeUnit.SECONDS), "the stream should deliver the first event");

        stream.cancel(true);
        cancelled.countDown();

        assertTrue(released.get(10, TimeUnit.SECONDS), "cancelling the stream must release the HTTP connection");
        assertEquals(List.of("first"), events, "no event may be delivered after cancellation");
        assertNoTerminalSignal();
    }

    @Test
    void cancellingBeforeTheResponseArrivesReleasesTheConnection() throws Exception {
        CountDownLatch requestReceived = new CountDownLatch(1);
        Future<Boolean> released = serverThread.submit(() -> {
            try (Socket socket = server.accept()) {
                socket.setSoTimeout(5000);
                BufferedReader reader = reader(socket);
                readRequest(reader);
                requestReceived.countDown();
                // Never answer, as a server that is slow to open the stream would.
                return clientLeft(reader);
            }
        });
        CompletableFuture<Void> stream = openStream(true);
        assertTrue(requestReceived.await(10, TimeUnit.SECONDS), "the request should reach the server");

        stream.cancel(true);

        assertTrue(released.get(10, TimeUnit.SECONDS), "cancelling the stream must release the HTTP connection");
        assertTrue(events.isEmpty());
        assertNoTerminalSignal();
    }

    @Test
    void cancellingRightAwayDeliversNothing() throws Exception {
        server.setSoTimeout(2000);
        Future<Boolean> released = serverThread.submit(() -> {
            try (Socket socket = server.accept()) {
                // The request is normally cancelled before it is sent, so do not wait long for it.
                socket.setSoTimeout(500);
                BufferedReader reader = reader(socket);
                if (!readRequest(reader)) {
                    return true;
                }
                OutputStream output = socket.getOutputStream();
                output.write(STREAM_HEAD);
                writeEvent(output, "first");
                socket.setSoTimeout(5000);
                return clientLeft(reader);
            } catch (SocketTimeoutException | SocketException e) {
                // No request arrived, or the connection is already gone: nothing is left open.
                return true;
            }
        });

        openStream(false).cancel(true);

        assertTrue(released.get(10, TimeUnit.SECONDS), "a request that was sent anyway must still be reset");
        assertTrue(events.isEmpty(), "a stream cancelled right away must not deliver events");
        assertNoTerminalSignal();
    }

    @Test
    void cancellingWhileTheRequestIsCreatedReportsNoError() throws Exception {
        CountDownLatch serverDone = new CountDownLatch(1);
        server.setSoTimeout(2000);
        serverThread.execute(() -> {
            try (Socket socket = server.accept()) {
                // The request is normally dropped before it is sent, so do not wait long for it.
                socket.setSoTimeout(500);
                readRequest(reader(socket));
            } catch (IOException e) {
                // No request arrived.
            } finally {
                serverDone.countDown();
            }
        });
        CompletableFuture<Void> stream = openStream(false);
        // The JDK runs the dependents of a future newest first, so this one holds the cancelling thread
        // before the client's own cancellation hook runs. Meanwhile the client finds the future
        // cancelled while it creates the request.
        stream.whenComplete((ignored, error) -> awaitQuietly(serverDone));

        stream.cancel(true);

        assertTrue(events.isEmpty());
        assertNoTerminalSignal();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private CompletableFuture<Void> openStream(boolean post) throws Exception {
        String url = "http://localhost:" + server.getLocalPort() + "/stream";
        if (post) {
            return client.createPost().url(url).body("{}").postAsyncSSE(event -> {
                events.add(event.data());
                firstEvent.countDown();
            }, errors::add, completions::incrementAndGet);
        }
        return client.createGet().url(url).getAsyncSSE(event -> {
            events.add(event.data());
            firstEvent.countDown();
        }, errors::add, completions::incrementAndGet);
    }

    private void assertNoTerminalSignal() {
        assertTrue(errors.isEmpty(), "cancellation must not be reported as an error");
        assertEquals(0, completions.get(), "a cancelled stream must not be reported as completed");
    }

    private static BufferedReader reader(Socket socket) throws IOException {
        return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
    }

    /** Reads one request, head and body. Returns false if the client closed the connection first. */
    private static boolean readRequest(BufferedReader reader) throws IOException {
        int contentLength = 0;
        String line = reader.readLine();
        while (line != null && !line.isEmpty()) {
            if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                contentLength = Integer.parseInt(line.substring("content-length:".length()).trim());
            }
            line = reader.readLine();
        }
        if (line == null) {
            return false;
        }
        for (int i = 0; i < contentLength; i++) {
            if (reader.read() == -1) {
                return false;
            }
        }
        return true;
    }

    private static void writeEvent(OutputStream output, String data) throws IOException {
        byte[] event = ("data: " + data + "\n\n").getBytes(StandardCharsets.UTF_8);
        output.write((Integer.toHexString(event.length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
        output.write(event);
        output.write("\r\n".getBytes(StandardCharsets.US_ASCII));
        output.flush();
    }

    /** End of stream or a reset means the client let go of the connection; a timeout means it kept it. */
    private static boolean clientLeft(BufferedReader reader) throws IOException {
        try {
            return reader.read() == -1;
        } catch (SocketException e) {
            return true;
        } catch (SocketTimeoutException e) {
            return false;
        }
    }
}
