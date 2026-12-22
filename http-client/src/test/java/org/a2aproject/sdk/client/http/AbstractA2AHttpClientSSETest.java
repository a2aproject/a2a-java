package org.a2aproject.sdk.client.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockserver.model.HttpRequest.request;
import static org.mockserver.model.HttpResponse.response;

import org.a2aproject.sdk.common.A2AErrorMessages;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockserver.integration.ClientAndServer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public abstract class AbstractA2AHttpClientSSETest {

    private ClientAndServer mockServer;
    private A2AHttpClient client;

    protected abstract A2AHttpClient createClient();

    /**
     * Creates a client with a custom {@link SSEParserConfig}.
     * Returns {@code null} if the implementation does not support SSEParserConfig,
     * in which case the SSE config integration tests are skipped.
     */
    protected @Nullable A2AHttpClient createClient(SSEParserConfig sseParserConfig) {
        return null;
    }

    @BeforeEach
    public void setup() {
        mockServer = ClientAndServer.startClientAndServer(0);
        client = createClient();
    }

    @AfterEach
    public void teardown() {
        if (mockServer != null) {
            mockServer.stop();
        }
    }

    private String getBaseUrl() {
        return "http://localhost:" + mockServer.getPort();
    }

    @Test
    public void completedResponseCancellationDoesNotBreakNextRequest() throws Exception {
        mockServer.when(request().withMethod("POST").withPath("/json"))
                .respond(response().withStatusCode(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":\"rejected\"}"));

        for (int i = 0; i < 30; i++) {
            CountDownLatch received = new CountDownLatch(1);
            CountDownLatch published = new CountDownLatch(1);
            AtomicReference<CompletableFuture<Void>> future = new AtomicReference<>();
            AtomicReference<String> body = new AtomicReference<>();
            AtomicReference<Throwable> error = new AtomicReference<>();
            future.set(client.createPost().url(getBaseUrl() + "/json").body("{}")
                    .postAsyncSSE(event -> {
                        body.set(event.data());
                        received.countDown();
                        try {
                            if (published.await(5, TimeUnit.SECONDS)) {
                                future.get().cancel(true);
                            }
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }, failure -> {
                        error.set(failure);
                        received.countDown();
                    }, received::countDown));
            published.countDown();
            assertTrue(received.await(5, TimeUnit.SECONDS), "Response " + i + " timed out");
            assertNull(error.get(), "Response " + i + " failed");
            assertEquals("{\"error\":\"rejected\"}", body.get(), "Response " + i + " completed without its body");
        }
    }

    @Test
    public void testGetAsyncSSE() throws Exception {
        mockServer
                .when(request().withMethod("GET").withPath("/sse"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody("data: event1\n\ndata: event2\n\ndata: event3\n\n"));

        CountDownLatch latch = new CountDownLatch(1);
        List<String> events = new ArrayList<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        client.createGet()
                .url(getBaseUrl() + "/sse")
                .getAsyncSSE(
                        event -> events.add(event.data()),
                        error::set,
                        latch::countDown
                );

        assertTrue(latch.await(5, TimeUnit.SECONDS), "Expected completion handler to be called");
        assertNull(error.get(), "Expected no errors");
        assertEquals(3, events.size(), "Expected to receive 3 events");
        assertTrue(events.contains("event1"));
        assertTrue(events.contains("event2"));
        assertTrue(events.contains("event3"));
    }

    @Test
    public void testPostAsyncSSE() throws Exception {
        mockServer
                .when(request()
                        .withMethod("POST")
                        .withPath("/sse")
                        .withBody("{\"subscribe\":true}"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody("data: message1\n\ndata: message2\n\n"));

        CountDownLatch latch = new CountDownLatch(1);
        List<String> events = new ArrayList<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        client.createPost()
                .url(getBaseUrl() + "/sse")
                .body("{\"subscribe\":true}")
                .postAsyncSSE(
                        event -> events.add(event.data()),
                        error::set,
                        latch::countDown
                );

        assertTrue(latch.await(5, TimeUnit.SECONDS), "Expected completion handler to be called");
        assertNull(error.get(), "Expected no errors");
        assertEquals(2, events.size(), "Expected to receive 2 events");
        assertTrue(events.contains("message1"));
        assertTrue(events.contains("message2"));
    }

    @Test
    public void testSSEDataPrefixStripping() throws Exception {
        mockServer
                .when(request().withMethod("GET").withPath("/sse"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody("data: content here\n\ndata:no space\n\ndata:  extra spaces  \n\n"));

        CountDownLatch latch = new CountDownLatch(1);
        List<String> events = new ArrayList<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        client.createGet()
                .url(getBaseUrl() + "/sse")
                .getAsyncSSE(
                        event -> events.add(event.data()),
                        error::set,
                        latch::countDown
                );

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(error.get());
        assertTrue(events.contains("content here"), "Should have stripped 'data: ' prefix");
        assertTrue(events.contains("no space"), "Should handle 'data:' without space");
        // SSE spec: only first space after colon is removed, rest is preserved
        assertTrue(events.contains(" extra spaces  "), "Should preserve whitespace after first space");
    }

    @Test
    public void testSSEAuthenticationError() throws Exception {
        mockServer
                .when(request().withMethod("GET").withPath("/sse"))
                .respond(response().withStatusCode(401));

        CountDownLatch errorLatch = new CountDownLatch(1);
        AtomicReference<Throwable> error = new AtomicReference<>();
        AtomicBoolean completed = new AtomicBoolean(false);

        client.createGet()
                .url(getBaseUrl() + "/sse")
                .getAsyncSSE(
                        msg -> {},
                        e -> {
                            error.set(e);
                            errorLatch.countDown();
                        },
                        () -> completed.set(true)
                );

        assertTrue(errorLatch.await(5, TimeUnit.SECONDS), "Expected error handler to be called");
        assertNotNull(error.get(), "Expected an error");
        assertTrue(error.get() instanceof IOException, "Expected IOException");
        assertTrue(error.get().getMessage().contains(A2AErrorMessages.AUTHENTICATION_FAILED),
            "Expected authentication error message but got: " + error.get().getMessage());
        assertFalse(completed.get(), "Should not call completion handler on error");
    }

    @Test
    public void testSSEAuthorizationError() throws Exception {
        mockServer
                .when(request().withMethod("GET").withPath("/sse"))
                .respond(response().withStatusCode(403));

        CountDownLatch errorLatch = new CountDownLatch(1);
        AtomicReference<Throwable> error = new AtomicReference<>();
        AtomicBoolean completed = new AtomicBoolean(false);

        client.createGet()
                .url(getBaseUrl() + "/sse")
                .getAsyncSSE(
                        msg -> {},
                        e -> {
                            error.set(e);
                            errorLatch.countDown();
                        },
                        () -> completed.set(true)
                );

        assertTrue(errorLatch.await(5, TimeUnit.SECONDS), "Expected error handler to be called");
        assertNotNull(error.get(), "Expected an error");
        assertTrue(error.get() instanceof IOException, "Expected IOException");
        assertTrue(error.get().getMessage().contains(A2AErrorMessages.AUTHORIZATION_FAILED),
            "Expected authorization error message but got: " + error.get().getMessage());
        assertFalse(completed.get(), "Should not call completion handler on error");
    }

    @Test
    public void testSSEEmptyLinesIgnored() throws Exception {
        mockServer
                .when(request().withMethod("GET").withPath("/sse"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody("data: first\n\n\n\ndata: second\n\ndata: \n\ndata: third\n\n"));

        CountDownLatch latch = new CountDownLatch(1);
        List<String> events = new ArrayList<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        client.createGet()
                .url(getBaseUrl() + "/sse")
                .getAsyncSSE(
                        event -> events.add(event.data()),
                        error::set,
                        latch::countDown
                );

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(error.get());
        assertEquals(3, events.size(), "Should have received 3 non-empty events");
        assertTrue(events.contains("first"));
        assertTrue(events.contains("second"));
        assertTrue(events.contains("third"));
    }

    @Test
    public void testSSEHeaderPropagation() throws Exception {
        mockServer
                .when(request()
                        .withMethod("GET")
                        .withPath("/sse")
                        .withHeader("Accept", "text/event-stream")
                        .withHeader("Authorization", "Bearer token"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody("data: authenticated\n\n"));

        CountDownLatch latch = new CountDownLatch(1);
        List<String> events = new ArrayList<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        client.createGet()
                .url(getBaseUrl() + "/sse")
                .addHeader("Authorization", "Bearer token")
                .getAsyncSSE(
                        event -> events.add(event.data()),
                        error::set,
                        latch::countDown
                );

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(error.get());
        assertTrue(events.contains("authenticated"));
    }

    @Test
    public void testSSETypedEvents() throws Exception {
        mockServer
                .when(request().withMethod("GET").withPath("/sse"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody("event: update\ndata: payload1\n\nevent: delete\ndata: payload2\n\ndata: no-type\n\n"));

        CountDownLatch latch = new CountDownLatch(1);
        List<ServerSentEvent> events = new ArrayList<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        client.createGet()
                .url(getBaseUrl() + "/sse")
                .getAsyncSSE(events::add, error::set, latch::countDown);

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(error.get());
        assertEquals(3, events.size());
        assertEquals("update", events.get(0).eventType());
        assertEquals("payload1", events.get(0).data());
        assertEquals("delete", events.get(1).eventType());
        assertEquals("payload2", events.get(1).data());
        assertEquals("message", events.get(2).eventType(), "Event without 'event:' field should default to 'message'");
    }

    @Test
    public void testSSEEventIdAndLastEventId() throws Exception {
        mockServer
                .when(request().withMethod("GET").withPath("/sse"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody("id: 42\ndata: identified\n\ndata: no-id\n\n"));

        CountDownLatch latch = new CountDownLatch(1);
        List<ServerSentEvent> events = new ArrayList<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        client.createGet()
                .url(getBaseUrl() + "/sse")
                .getAsyncSSE(events::add, error::set, latch::countDown);

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(error.get());
        assertEquals(2, events.size());
        assertEquals("42", events.get(0).id());
        assertEquals("42", events.get(1).id(), "Event without 'id:' field inherits last event ID per SSE spec");
    }

    @Test
    public void testSSEMultiLineData() throws Exception {
        mockServer
                .when(request().withMethod("GET").withPath("/sse"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody("data: line1\ndata: line2\ndata: line3\n\n"));

        CountDownLatch latch = new CountDownLatch(1);
        List<ServerSentEvent> events = new ArrayList<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        client.createGet()
                .url(getBaseUrl() + "/sse")
                .getAsyncSSE(events::add, error::set, latch::countDown);

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(error.get());
        assertEquals(1, events.size());
        assertEquals("line1\nline2\nline3", events.get(0).data());
    }

    @Test
    public void testSSEStreamEndingWithoutTrailingEmptyLine() throws Exception {
        // Stream ends mid-event with no terminal empty line — flush() must dispatch the buffered data
        mockServer
                .when(request().withMethod("GET").withPath("/sse"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody("data: flushed-event"));

        CountDownLatch latch = new CountDownLatch(1);
        List<ServerSentEvent> events = new ArrayList<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        client.createGet()
                .url(getBaseUrl() + "/sse")
                .getAsyncSSE(events::add, error::set, latch::countDown);

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(error.get());
        assertEquals(1, events.size(), "Buffered event must be dispatched on stream end");
        assertEquals("flushed-event", events.get(0).data());
    }

    @Test
    public void testPostSSETypedEvents() throws Exception {
        mockServer
                .when(request().withMethod("POST").withPath("/sse"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody("event: result\nid: 99\ndata: done\n\n"));

        CountDownLatch latch = new CountDownLatch(1);
        List<ServerSentEvent> events = new ArrayList<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        client.createPost()
                .url(getBaseUrl() + "/sse")
                .body("{}")
                .postAsyncSSE(events::add, error::set, latch::countDown);

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(error.get());
        assertEquals(1, events.size());
        assertEquals("result", events.get(0).eventType());
        assertEquals("99", events.get(0).id());
        assertEquals("done", events.get(0).data());
    }

    @Test
    public void testCustomSSEParserConfigRejectsOversizedLine() throws Exception {
        A2AHttpClient configClient = createClient(SSEParserConfig.builder().maxLineLength(50).build());
        assumeTrue(configClient != null, "Implementation does not support SSEParserConfig");

        // 60-char payload exceeds the 50-char per-line limit
        String oversizedPayload = "x".repeat(60);
        mockServer
                .when(request().withMethod("POST").withPath("/sse"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody("data: " + oversizedPayload + "\n\n"));

        CountDownLatch latch = new CountDownLatch(1);
        List<ServerSentEvent> events = new ArrayList<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        configClient.createPost()
                .url(getBaseUrl() + "/sse")
                .body("{}")
                .postAsyncSSE(
                        events::add,
                        e -> {
                            error.set(e);
                            latch.countDown();
                        },
                        latch::countDown
                );

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNotNull(error.get(), "Custom maxLineLength should reject oversized SSE line");
        assertEquals(0, events.size(), "Oversized event must not be dispatched");
    }

    @Test
    public void testCustomSSEParserConfigAcceptsLineWithinLimit() throws Exception {
        A2AHttpClient configClient = createClient(SSEParserConfig.builder().maxLineLength(200).build());
        assumeTrue(configClient != null, "Implementation does not support SSEParserConfig");

        // 100-char payload is within the 200-char per-line limit
        String payload = "x".repeat(100);
        mockServer
                .when(request().withMethod("POST").withPath("/sse"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody("data: " + payload + "\n\n"));

        CountDownLatch latch = new CountDownLatch(1);
        List<ServerSentEvent> events = new ArrayList<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        configClient.createPost()
                .url(getBaseUrl() + "/sse")
                .body("{}")
                .postAsyncSSE(
                        events::add,
                        error::set,
                        latch::countDown
                );

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(error.get(), "Payload within limit should not trigger an error");
        assertEquals(1, events.size());
        assertEquals(payload, events.get(0).data());
    }

    @Test
    public void testSSEWithCRLFLineEndings() throws Exception {
        mockServer
                .when(request().withMethod("GET").withPath("/sse"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody("data: first\r\n\r\ndata: second\r\n\r\n"));

        CountDownLatch latch = new CountDownLatch(1);
        List<ServerSentEvent> events = new ArrayList<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        client.createGet()
                .url(getBaseUrl() + "/sse")
                .getAsyncSSE(events::add, error::set, latch::countDown);

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(error.get(), "CRLF line endings should be handled correctly");
        assertEquals(2, events.size());
        assertEquals("first", events.get(0).data());
        assertEquals("second", events.get(1).data());
    }

    @Test
    public void testSSEWithBareCRLineEndings() throws Exception {
        mockServer
                .when(request().withMethod("GET").withPath("/sse"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody("data: first\r\rdata: second\r\r"));

        CountDownLatch latch = new CountDownLatch(1);
        List<ServerSentEvent> events = new ArrayList<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        client.createGet()
                .url(getBaseUrl() + "/sse")
                .getAsyncSSE(events::add, error::set, latch::countDown);

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(error.get(), "Bare CR line endings should be handled correctly");
        assertEquals(2, events.size());
        assertEquals("first", events.get(0).data());
        assertEquals("second", events.get(1).data());
    }

    @Test
    public void testSSEWithMixedLineEndings() throws Exception {
        // Mix of LF, CRLF, and bare CR terminators
        mockServer
                .when(request().withMethod("GET").withPath("/sse"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody("data: lf\n\ndata: crlf\r\n\r\ndata: cr\r\r"));

        CountDownLatch latch = new CountDownLatch(1);
        List<ServerSentEvent> events = new ArrayList<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        client.createGet()
                .url(getBaseUrl() + "/sse")
                .getAsyncSSE(events::add, error::set, latch::countDown);

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(error.get(), "Mixed line endings should be handled correctly");
        assertEquals(3, events.size());
        assertEquals("lf", events.get(0).data());
        assertEquals("crlf", events.get(1).data());
        assertEquals("cr", events.get(2).data());
    }

    @Test
    public void testSSEOversizedLineRejectedBeforeMemoryExhaustion() throws Exception {
        A2AHttpClient configClient = createClient(SSEParserConfig.builder().maxLineLength(50).build());
        assumeTrue(configClient != null, "Implementation does not support SSEParserConfig");

        // Valid event followed by an oversized line in the same event block.
        // The oversized event must be dropped, but the parser should recover.
        String oversized = "x".repeat(60);
        String body = "data: good\n\ndata: " + oversized + "\n\ndata: recovered\n\n";

        mockServer
                .when(request().withMethod("GET").withPath("/sse"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "text/event-stream")
                        .withBody(body));

        CountDownLatch latch = new CountDownLatch(1);
        List<ServerSentEvent> events = new ArrayList<>();
        List<Throwable> errors = new ArrayList<>();

        configClient.createGet()
                .url(getBaseUrl() + "/sse")
                .getAsyncSSE(events::add, errors::add, latch::countDown);

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertTrue(errors.size() >= 1, "Error should be reported for oversized line");
        assertEquals(2, events.size(), "Good and recovered events should be dispatched");
        assertEquals("good", events.get(0).data());
        assertEquals("recovered", events.get(1).data());
    }
}
