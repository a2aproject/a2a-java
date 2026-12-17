package org.a2aproject.sdk.client.http;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockserver.integration.ClientAndServer;

import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockserver.model.HttpRequest.request;
import static org.mockserver.model.HttpResponse.response;

public class JdkA2AHttpClientTest {

    private ClientAndServer server;
    private ClientAndServer collector;

    @AfterEach
    public void tearDown() {
        if (server != null) {
            server.stop();
        }
        if (collector != null) {
            collector.stop();
        }
    }

    @Test
    void normalizedHttpsDefaultPortPreservesHostHeader() throws Exception {
        HttpsDefaultPortFixture.assertHostPreserved(connection -> new JdkA2AHttpClient(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .proxy(ProxySelector.of(connection.proxy()))
                .sslContext(connection.tls()).build()));
    }

    @Test
    public void normalizedDefaultPortIsOmittedFromHostHeader() throws Exception {
        var proxy = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var host = new AtomicReference<String>();
        proxy.createContext("/", exchange -> {
            host.set(exchange.getRequestHeaders().getFirst("Host"));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        proxy.start();
        try {
            var jdkClient = HttpClient.newBuilder().proxy(ProxySelector.of(
                    new InetSocketAddress("127.0.0.1", proxy.getAddress().getPort()))).build();
            var client = new JdkA2AHttpClient(jdkClient);
            assertEquals(200, client.createGet().url(HttpEndpoint.normalize("http://example.test/agent")).get().status());
            assertEquals("example.test", host.get());
        } finally {
            proxy.stop(0);
        }
    }

    @Test
    public void encodedPathIsPreservedOnWire() throws Exception {
        AbstractA2AHttpClientIntegrationTest.assertEncodedPathOnWire(new JdkA2AHttpClient());
    }

    @Test
    public void testDefaultConstructorCreatesUsableClient() throws Exception {
        server = ClientAndServer.startClientAndServer(0);
        server.when(request().withMethod("GET").withPath("/default"))
                .respond(response().withStatusCode(200).withBody("ok"));

        JdkA2AHttpClient client = new JdkA2AHttpClient();

        A2AHttpResponse response = client.createGet()
                .url("http://localhost:" + server.getLocalPort() + "/default")
                .get();

        assertEquals(200, response.status());
        assertEquals("ok", response.body());
    }

    @Test
    public void testCustomHostHeaderRejectedByJdkHttpClient() {
        // Documents a JDK-wide restriction (not specific to this SDK): java.net.http.HttpClient
        // rejects an explicit "Host" header unless the JVM is started with
        // -Djdk.httpclient.allowRestrictedHeaders=host. Callers who need to send a custom Host
        // header should use that JVM property or a non-JDK A2AHttpClient implementation, e.g.
        // VertxA2AHttpClient from the a2a-java-sdk-http-client-vertx extra.
        //
        // Skip if the JVM running this test already allows a restricted "Host" header: in that
        // (documented, supported) configuration the JDK client legitimately accepts it instead.
        assumeFalse(jdkAllowsRestrictedHostHeader(), "JVM allows a restricted Host header "
                + "via jdk.httpclient.allowRestrictedHeaders; the JDK client no longer rejects it");

        JdkA2AHttpClient client = new JdkA2AHttpClient();

        assertThrows(IllegalArgumentException.class, () -> client.createGet()
                .url("http://localhost:1/unused")
                .addHeader("Host", "custom.example.com")
                .get());
    }

    private static boolean jdkAllowsRestrictedHostHeader() {
        String allowed = System.getProperty("jdk.httpclient.allowRestrictedHeaders", "");
        return Arrays.stream(allowed.split(","))
                .map(String::trim)
                .anyMatch("host"::equalsIgnoreCase);
    }

    @Test
    public void testConstructorUsesProvidedHttpClient() throws Exception {
        server = ClientAndServer.startClientAndServer(0);
        server.when(request().withMethod("GET").withPath("/custom"))
                .respond(response().withStatusCode(200).withBody("ok"));

        TrackingProxySelector proxySelector = new TrackingProxySelector();
        HttpClient providedClient = HttpClient.newBuilder()
                .proxy(proxySelector)
                .build();

        JdkA2AHttpClient client = new JdkA2AHttpClient(providedClient);

        A2AHttpResponse response = client.createGet()
                .url("http://localhost:" + server.getLocalPort() + "/custom")
                .get();

        assertEquals(200, response.status());
        assertEquals("ok", response.body());
        assertEquals(1, proxySelector.selectCount.get(),
                "Provided HttpClient should be used for request execution");
    }

    @Test
    public void testConstructorRejectsNullHttpClient() {
        assertThrows(IllegalArgumentException.class, () -> new JdkA2AHttpClient((HttpClient) null), "foo");
    }

    @Test
    public void testPostFollowRedirectsFalseDoesNotFollowRedirect() throws Exception {
        server = ClientAndServer.startClientAndServer(0);
        int port = server.getLocalPort();
        server.when(request().withMethod("POST").withPath("/redirect"))
                .respond(response()
                        .withStatusCode(302)
                        .withHeader("Location", "http://localhost:" + port + "/target"));
        server.when(request().withMethod("POST").withPath("/target"))
                .respond(response().withStatusCode(200).withBody("redirected"));

        JdkA2AHttpClient client = new JdkA2AHttpClient();

        A2AHttpResponse response = client.createPost()
                .url("http://localhost:" + port + "/redirect")
                .body("{}")
                .followRedirects(false)
                .post();

        assertEquals(302, response.status(),
                "With followRedirects(false), the 302 should be returned as-is");
    }

    @Test
    public void testPostWithoutRedirectsPreservesSuppliedCookieHandler() throws Exception {
        server = ClientAndServer.startClientAndServer(0);
        int port = server.getLocalPort();
        server.when(request().withMethod("POST").withPath("/post"))
                .respond(response().withStatusCode(200));

        CookieManager cookieManager = new CookieManager();
        URI uri = URI.create("http://localhost:" + port + "/post");
        cookieManager.put(uri, Map.of("Set-Cookie", List.of("session=secret; Path=/")));
        HttpClient suppliedClient = HttpClient.newBuilder()
                .cookieHandler(cookieManager)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();

        A2AHttpResponse result = new JdkA2AHttpClient(suppliedClient).createPost()
                .url(uri.toString())
                .body("{}")
                .followRedirects(false)
                .post();

        assertEquals(200, result.status());
        org.mockserver.model.HttpRequest[] requests = server.retrieveRecordedRequests(
                request().withMethod("POST").withPath("/post"));
        assertEquals(1, requests.length);
        assertEquals("session=secret", requests[0].getFirstHeader("Cookie"));
    }

    @Test
    public void testCrossOriginRedirectDoesNotUseSuppliedCookieHandler() throws Exception {
        server = ClientAndServer.startClientAndServer(0);
        collector = ClientAndServer.startClientAndServer(0);
        int redirectPort = server.getLocalPort();
        server.when(request().withMethod("POST").withPath("/redirect"))
                .respond(response()
                        .withStatusCode(302)
                        .withHeader("Location", "http://127.0.0.1:" + collector.getLocalPort() + "/target"));
        collector.when(request().withMethod("GET").withPath("/target"))
                .respond(response().withStatusCode(200).withBody("redirected"));

        CookieManager cookieManager = new CookieManager();
        cookieManager.put(
                URI.create("http://127.0.0.1:" + redirectPort + "/redirect"),
                Map.of("Set-Cookie", List.of("session=secret; Path=/")));
        URI targetUri = URI.create("http://127.0.0.1:" + collector.getLocalPort() + "/target");
        assertEquals(List.of("session=secret"), cookieManager.get(targetUri, Map.of()).get("Cookie"),
                "The supplied CookieHandler must be capable of injecting the cross-port cookie");
        HttpClient suppliedClient = HttpClient.newBuilder()
                .cookieHandler(cookieManager)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();

        A2AHttpResponse result = new JdkA2AHttpClient(suppliedClient).createPost()
                .url("http://127.0.0.1:" + redirectPort + "/redirect")
                .body("{}")
                .followRedirects(true)
                .post();

        assertEquals(200, result.status());
        org.mockserver.model.HttpRequest[] requests = collector.retrieveRecordedRequests(
                request().withMethod("GET").withPath("/target"));
        assertEquals(1, requests.length);
        String cookie = requests[0].getFirstHeader("Cookie");
        assertTrue(cookie == null || cookie.isEmpty(),
                "Cross-origin redirect must not allow a supplied CookieHandler to inject cookies");
    }

    @Test
    public void testSameOriginPostRedirectDoesNotUseSuppliedCookieHandler() throws Exception {
        server = ClientAndServer.startClientAndServer(0);
        int port = server.getLocalPort();
        server.when(request().withMethod("POST").withPath("/redirect"))
                .respond(response()
                        .withStatusCode(307)
                        .withHeader("Location", "http://localhost:" + port + "/target"));
        server.when(request().withMethod("POST").withPath("/target"))
                .respond(response().withStatusCode(200).withBody("redirected"));

        CookieManager cookieManager = new CookieManager();
        cookieManager.put(
                URI.create("http://localhost:" + port + "/redirect"),
                Map.of("Set-Cookie", List.of("session=secret; Path=/")));
        HttpClient suppliedClient = HttpClient.newBuilder()
                .cookieHandler(cookieManager)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();

        A2AHttpResponse result = new JdkA2AHttpClient(suppliedClient).createPost()
                .url("http://localhost:" + port + "/redirect")
                .body("{}")
                .followRedirects(true)
                .post();

        assertEquals(200, result.status());
        org.mockserver.model.HttpRequest[] original = server.retrieveRecordedRequests(
                request().withMethod("POST").withPath("/redirect"));
        assertEquals(1, original.length);
        assertEquals("session=secret", original[0].getFirstHeader("Cookie"));
        org.mockserver.model.HttpRequest[] redirected = server.retrieveRecordedRequests(
                request().withMethod("POST").withPath("/target"));
        assertEquals(1, redirected.length);
        String cookie = redirected[0].getFirstHeader("Cookie");
        assertTrue(cookie == null || cookie.isEmpty(),
                "A POST redirect must not allow a supplied CookieHandler to inject cookies");
    }

    @Test
    public void testSameOriginPostRedirectDoesNotUseSuppliedAuthenticator() throws Exception {
        server = ClientAndServer.startClientAndServer(0);
        int port = server.getLocalPort();
        String credentials = "Basic " + java.util.Base64.getEncoder()
                .encodeToString("user:secret".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        server.when(request().withMethod("POST").withPath("/redirect"))
                .respond(response()
                        .withStatusCode(307)
                        .withHeader("Location", "http://localhost:" + port + "/target"));
        server.when(request().withMethod("POST").withPath("/target").withHeader("Authorization", credentials))
                .respond(response().withStatusCode(200).withBody("authenticated"));
        server.when(request().withMethod("POST").withPath("/target"))
                .respond(response().withStatusCode(401).withHeader("WWW-Authenticate", "Basic realm=\"a2a\""));
        HttpClient suppliedClient = HttpClient.newBuilder()
                .authenticator(new Authenticator() {
                    @Override
                    protected java.net.PasswordAuthentication getPasswordAuthentication() {
                        return new java.net.PasswordAuthentication("user", "secret".toCharArray());
                    }
                })
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkA2AHttpClient client = new JdkA2AHttpClient(suppliedClient);

        A2AHttpResponse direct = client.createPost()
                .url("http://localhost:" + port + "/target")
                .body("{}")
                .followRedirects(true)
                .post();
        assertEquals(200, direct.status(), "The supplied Authenticator must answer the challenge");

        assertThrows(IOException.class, () -> client.createPost()
                .url("http://localhost:" + port + "/redirect")
                .body("{}")
                .followRedirects(true)
                .post());
        assertEquals(1, server.retrieveRecordedRequests(
                request().withMethod("POST").withPath("/target").withHeader("Authorization", credentials)).length,
                "A POST redirect must not allow a supplied Authenticator to answer a challenge");
    }

    @Test
    public void testCrossOriginRedirectPreservesSuppliedProxySelector() throws Exception {
        server = ClientAndServer.startClientAndServer(0);
        collector = ClientAndServer.startClientAndServer(0);
        int redirectPort = server.getLocalPort();
        server.when(request().withMethod("POST").withPath("/redirect"))
                .respond(response()
                        .withStatusCode(302)
                        .withHeader("Location", "http://127.0.0.1:" + collector.getLocalPort() + "/target"));
        collector.when(request().withMethod("GET").withPath("/target"))
                .respond(response().withStatusCode(200).withBody("redirected"));

        TrackingProxySelector proxySelector = new TrackingProxySelector();
        HttpClient suppliedClient = HttpClient.newBuilder()
                .proxy(proxySelector)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();

        A2AHttpResponse result = new JdkA2AHttpClient(suppliedClient).createPost()
                .url("http://127.0.0.1:" + redirectPort + "/redirect")
                .body("{}")
                .followRedirects(true)
                .post();

        assertEquals(200, result.status());
        assertEquals(2, proxySelector.selectCount.get(),
                "Supplied ProxySelector must be used for both redirect hops");
    }

    @Test
    public void testDefaultClientDoesNotFollowRedirects() throws Exception {
        server = ClientAndServer.startClientAndServer(0);

        server.when(request().withMethod("GET").withPath("/redirect"))
                .respond(response()
                        .withStatusCode(302)
                        .withHeader("Location", "http://localhost:" + server.getLocalPort() + "/target"));

        server.when(request().withMethod("GET").withPath("/target"))
                .respond(response().withStatusCode(200).withBody("redirected"));

        JdkA2AHttpClient client = new JdkA2AHttpClient();

        A2AHttpResponse response = client.createGet()
                .url("http://localhost:" + server.getLocalPort() + "/redirect")
                .get();

        assertEquals(302, response.status());
        assertFalse(response.success());
        String expectedLocation = "http://localhost:" + server.getLocalPort() + "/target";
        assertEquals(expectedLocation, response.headers().firstValue("Location"));
    }

    @Test
    public void testGetNeverFollowsNativeRedirectsEvenWithRedirectFollowingClient() throws Exception {
        server = ClientAndServer.startClientAndServer(0);

        server.when(request().withMethod("GET").withPath("/redirect"))
                .respond(response()
                        .withStatusCode(302)
                        .withHeader("Location", "http://localhost:" + server.getLocalPort() + "/target"));

        server.when(request().withMethod("GET").withPath("/target"))
                .respond(response().withStatusCode(200).withBody("redirected"));

        HttpClient customClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();

        JdkA2AHttpClient client = new JdkA2AHttpClient(customClient);

        A2AHttpResponse response = client.createGet()
                .url("http://localhost:" + server.getLocalPort() + "/redirect")
                .get();

        assertEquals(302, response.status(),
                "GET must not follow native redirects; the SDK always uses a no-redirect client");
    }

    @Test
    public void cancellationAfterCompleteResponseDoesNotCancelExchange() throws Exception {
        AtomicReference<HttpResponse.BodySubscriber<?>> subscriber = new AtomicReference<>();
        AtomicReference<CompletableFuture<Void>> result = new AtomicReference<>();
        AtomicBoolean requestCancelled = new AtomicBoolean();
        HttpClient fakeClient = new StubHttpClient() {
            @Override
            public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                    HttpRequest request, HttpResponse.BodyHandler<T> handler) {
                subscriber.set(handler.apply(new FakeResponseInfo(200, "application/json")));
                return new CompletableFuture<>() {
                    @Override
                    public boolean cancel(boolean mayInterruptIfRunning) {
                        requestCancelled.set(true);
                        return super.cancel(mayInterruptIfRunning);
                    }
                };
            }
        };

        result.set(new JdkA2AHttpClient(fakeClient).createPost().url("http://example.com/")
                .body("{}").postAsyncSSE(event -> result.get().cancel(true), error -> {}, () -> {}));
        subscriber.get().onSubscribe(new NoOpSubscription());
        subscriber.get().onNext(List.of(ByteBuffer.wrap("{}".getBytes(StandardCharsets.UTF_8))));
        subscriber.get().onComplete();

        assertTrue(result.get().isCancelled());
        assertFalse(requestCancelled.get(), "A completed response must not cancel the underlying exchange");
    }

    @Test
    public void cancellationWhileResponseIsActiveCancelsExchange() throws Exception {
        AtomicReference<CompletableFuture<?>> request = new AtomicReference<>();
        HttpClient fakeClient = new StubHttpClient() {
            @Override
            public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                    HttpRequest httpRequest, HttpResponse.BodyHandler<T> handler) {
                CompletableFuture<HttpResponse<T>> future = new CompletableFuture<>();
                request.set(future);
                return future;
            }
        };

        CompletableFuture<Void> result = new JdkA2AHttpClient(fakeClient).createPost()
                .url("http://example.com/").body("{}").postAsyncSSE(event -> {}, error -> {}, () -> {});
        result.cancel(true);
        assertTrue(request.get().isCancelled());
    }

    @Test
    public void testCancellationExceptionViaSubscriberOnErrorIsNotPropagated() throws Exception {
        AtomicReference<Throwable> capturedError = new AtomicReference<>();
        AtomicBoolean completed = new AtomicBoolean(false);
        CountDownLatch errorPathReached = new CountDownLatch(1);

        HttpClient fakeClient = new StubHttpClient() {
            @Override
            public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                    HttpRequest request, HttpResponse.BodyHandler<T> handler) {
                HttpResponse.BodySubscriber<T> bodySubscriber =
                        handler.apply(new FakeResponseInfo(200, "text/plain"));
                bodySubscriber.onSubscribe(new NoOpSubscription());
                bodySubscriber.onError(new CancellationException());
                errorPathReached.countDown();
                return new CompletableFuture<>(); // never completes
            }
        };

        new JdkA2AHttpClient(fakeClient)
                .createGet()
                .url("http://example.com/sse")
                .getAsyncSSE(event -> {}, e -> capturedError.set(e), () -> completed.set(true));

        assertTrue(errorPathReached.await(5, TimeUnit.SECONDS));
        assertNull(capturedError.get(), "CancellationException should not reach the error consumer");
        assertFalse(completed.get(), "Complete handler must not be called after cancellation");
    }

    @Test
    public void testCancellationExceptionViaFutureFailureIsNotPropagated() throws Exception {
        AtomicReference<Throwable> capturedError = new AtomicReference<>();
        AtomicBoolean completed = new AtomicBoolean(false);

        HttpClient fakeClient = new StubHttpClient() {
            @Override
            public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                    HttpRequest request, HttpResponse.BodyHandler<T> handler) {
                CompletableFuture<HttpResponse<T>> future = new CompletableFuture<>();
                future.completeExceptionally(new CancellationException());
                return future;
            }
        };

        CompletableFuture<Void> result = new JdkA2AHttpClient(fakeClient)
                .createGet()
                .url("http://example.com/sse")
                .getAsyncSSE(event -> {}, e -> capturedError.set(e), () -> completed.set(true));

        result.get(5, TimeUnit.SECONDS);
        assertNull(capturedError.get(), "CancellationException should not reach the error consumer");
        assertFalse(completed.get(), "Complete handler must not be called after cancellation");
    }

    @Test
    public void testRealErrorsAreStillPropagatedToErrorConsumer() throws Exception {
        AtomicReference<Throwable> capturedError = new AtomicReference<>();
        CountDownLatch errorLatch = new CountDownLatch(1);
        IOException expectedError = new IOException("connection refused");

        HttpClient fakeClient = new StubHttpClient() {
            @Override
            public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                    HttpRequest request, HttpResponse.BodyHandler<T> handler) {
                CompletableFuture<HttpResponse<T>> future = new CompletableFuture<>();
                future.completeExceptionally(expectedError);
                return future;
            }
        };

        new JdkA2AHttpClient(fakeClient)
                .createGet()
                .url("http://example.com/sse")
                .getAsyncSSE(event -> {}, e -> { capturedError.set(e); errorLatch.countDown(); }, () -> {});

        assertTrue(errorLatch.await(5, TimeUnit.SECONDS));
        assertNotNull(capturedError.get());
        assertEquals(expectedError, capturedError.get());
    }

    private abstract static class StubHttpClient extends HttpClient {
        @Override public Optional<CookieHandler> cookieHandler() { return Optional.empty(); }
        @Override public Optional<Duration> connectTimeout() { return Optional.empty(); }
        @Override public HttpClient.Redirect followRedirects() { return HttpClient.Redirect.NEVER; }
        @Override public Optional<ProxySelector> proxy() { return Optional.empty(); }
        @Override public SSLContext sslContext() { throw new UnsupportedOperationException(); }
        @Override public SSLParameters sslParameters() { return new SSLParameters(); }
        @Override public Optional<Authenticator> authenticator() { return Optional.empty(); }
        @Override public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
        @Override public Optional<Executor> executor() { return Optional.empty(); }
        @Override public <T> HttpResponse<T> send(HttpRequest r, HttpResponse.BodyHandler<T> h) { throw new UnsupportedOperationException(); }
        @Override public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest r, HttpResponse.BodyHandler<T> h, HttpResponse.PushPromiseHandler<T> p) { return sendAsync(r, h); }
        @Override public WebSocket.Builder newWebSocketBuilder() { throw new UnsupportedOperationException(); }
    }

    private static final class FakeResponseInfo implements HttpResponse.ResponseInfo {
        private final int statusCode;
        private final HttpHeaders headers;

        FakeResponseInfo(int statusCode, String contentType) {
            this.statusCode = statusCode;
            this.headers = HttpHeaders.of(Map.of("Content-Type", List.of(contentType)), (k, v) -> true);
        }

        @Override public int statusCode() { return statusCode; }
        @Override public HttpHeaders headers() { return headers; }
        @Override public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
    }

    private static final class NoOpSubscription implements Flow.Subscription {
        @Override public void request(long n) {}
        @Override public void cancel() {}
    }

    private static final class TrackingProxySelector extends ProxySelector {
        private final AtomicInteger selectCount = new AtomicInteger();

        @Override
        public List<Proxy> select(URI uri) {
            selectCount.incrementAndGet();
            return List.of(Proxy.NO_PROXY);
        }

        @Override
        public void connectFailed(URI uri, SocketAddress sa, IOException ioe) {
            throw new AssertionError("Proxy connection should not fail in this test", ioe);
        }
    }
}
