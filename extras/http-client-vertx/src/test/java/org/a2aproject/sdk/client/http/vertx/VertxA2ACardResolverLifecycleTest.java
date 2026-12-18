package org.a2aproject.sdk.client.http.vertx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockserver.model.HttpRequest.request;
import static org.mockserver.model.HttpResponse.response;

import java.util.Set;
import java.util.stream.Collectors;

import org.a2aproject.sdk.client.http.A2ACardResolver;
import org.a2aproject.sdk.client.http.A2AHttpClientConfiguration;
import org.a2aproject.sdk.client.http.A2AHttpClientFactory;
import org.a2aproject.sdk.client.http.A2AHttpClientFactory.ClientSelection;
import org.a2aproject.sdk.spec.AgentCard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockserver.integration.ClientAndServer;

/**
 * Covers the client that {@link A2ACardResolver} takes from the factory when it is built without
 * one. Outside a CDI container that client owns a Vert.x instance, whose threads keep running
 * until the client is closed.
 */
class VertxA2ACardResolverLifecycleTest {

    private static final String AGENT_CARD = """
            {
              "name": "Test Agent",
              "description": "Agent card used by a test",
              "supportedInterfaces": [{"url": "http://localhost:9999", "protocolBinding": "JSONRPC", "tenant": ""}],
              "version": "1.0.0",
              "capabilities": {"streaming": true},
              "defaultInputModes": ["text/plain"],
              "defaultOutputModes": ["text/plain"],
              "skills": [{"id": "skill", "name": "Skill", "description": "A skill", "tags": ["test"]}]
            }
            """;

    private ClientAndServer server;

    @BeforeEach
    void startServer() {
        server = ClientAndServer.startClientAndServer(0);
        server.when(request().withMethod("GET").withPath("/.well-known/agent-card.json"))
                .respond(response()
                        .withStatusCode(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(AGENT_CARD));
    }

    @AfterEach
    void stopServer() {
        server.stop();
    }

    @Test
    void resolverWithoutClientLeavesNoVertxThreadsRunning() throws Exception {
        try (ClientSelection selection = A2AHttpClientFactory.createWithOwnership(A2AHttpClientConfiguration.DEFAULT)) {
            assertInstanceOf(VertxA2AHttpClient.class, selection.client());
            assertTrue(selection.owned());
        }
        String url = "http://localhost:" + server.getLocalPort();
        Set<Thread> before = vertxThreads();

        for (int i = 0; i < 3; i++) {
            AgentCard card = A2ACardResolver.builder().baseUrl(url).build().getAgentCard();
            assertEquals("Test Agent", card.name());
        }

        Set<Thread> left = awaitThreadsStartedSince(before);
        assertTrue(left.isEmpty(), "Vert.x threads still running: " + left);
    }

    /** Vert.x stops its threads asynchronously once the client is closed, so give them time to end. */
    private static Set<Thread> awaitThreadsStartedSince(Set<Thread> before) throws InterruptedException {
        long deadline = System.nanoTime() + 10_000_000_000L;
        Set<Thread> started = startedSince(before);
        while (!started.isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(50);
            started = startedSince(before);
        }
        return started;
    }

    private static Set<Thread> startedSince(Set<Thread> before) {
        return vertxThreads().stream().filter(thread -> !before.contains(thread)).collect(Collectors.toSet());
    }

    private static Set<Thread> vertxThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(Thread::isAlive)
                .filter(thread -> thread.getName().startsWith("vert.x-") || thread.getName().startsWith("vertx-"))
                .collect(Collectors.toSet());
    }
}
