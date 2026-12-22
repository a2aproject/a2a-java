package org.a2aproject.sdk.compat03.client.transport.jsonrpc;

import static org.a2aproject.sdk.compat03.client.transport.jsonrpc.JsonMessages_v0_3.GET_TASK_TEST_RESPONSE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.ClientCallContext_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.auth.AuthInterceptor_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.auth.InMemoryContextCredentialService_v0_3;
import org.a2aproject.sdk.compat03.spec.AgentCapabilities_v0_3;
import org.a2aproject.sdk.compat03.spec.AgentCard_v0_3;
import org.a2aproject.sdk.compat03.spec.HTTPAuthSecurityScheme_v0_3;
import org.a2aproject.sdk.compat03.spec.TaskQueryParams_v0_3;
import org.junit.jupiter.api.Test;

class JSONRPCAuthentication_v0_3_Test {
    private static final String TASK_ID = "de38c76d-d54c-436c-8b9f-4c2703648d64";

    @Test
    void bindsCredentialsToTheActualEndpoint() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        AtomicReference<String> authA = new AtomicReference<String>();
        AtomicReference<String> authB = new AtomicReference<String>();
        AtomicInteger calls = new AtomicInteger();
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            (exchange.getRequestURI().getPath().equals("/agent-a") ? authA : authB)
                    .set(exchange.getRequestHeaders().getFirst("Authorization"));
            String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String id = JsonParser.parseString(request).getAsJsonObject().get("id").getAsString();
            byte[] body = GET_TASK_TEST_RESPONSE.replace("\"jsonrpc\": \"2.0\",",
                    "\"jsonrpc\": \"2.0\", \"id\":\"" + id + "\",").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) { out.write(body); }
        });
        server.start();
        try {
            String base = "http://localhost:" + server.getAddress().getPort();
            String agentA = base + "/agent-a";
            String agentB = base + "/agent-b";
            AgentCard_v0_3 card = new AgentCard_v0_3.Builder().name("agent").description("agent").url(agentA)
                    .version("1").capabilities(new AgentCapabilities_v0_3.Builder().build())
                    .defaultInputModes(List.of("text")).defaultOutputModes(List.of("text")).skills(List.of())
                    .security(List.of(Map.of("bearer", List.of())))
                    .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme_v0_3(null, "bearer", "Bearer")))
                    .build();
            InMemoryContextCredentialService_v0_3 credentials = new InMemoryContextCredentialService_v0_3();
            credentials.setCredential(agentA, "session", "bearer", "token-a");
            AuthInterceptor_v0_3 auth = new AuthInterceptor_v0_3(credentials);
            ClientCallContext_v0_3 context = new ClientCallContext_v0_3(Map.of("sessionId", "session"), Map.of());
            TaskQueryParams_v0_3 params = new TaskQueryParams_v0_3(TASK_ID, 10);
            try (JSONRPCTransport_v0_3 clientA = new JSONRPCTransport_v0_3(null, card, agentA, List.of(auth));
                    JSONRPCTransport_v0_3 clientB = new JSONRPCTransport_v0_3(null, card, agentB, List.of(auth))) {
                clientA.getTask(params, context);
                clientB.getTask(params, context);
                assertEquals("Bearer token-a", authA.get());
                assertNull(authB.get());
                ClientCallContext_v0_3 mismatched = new ClientCallContext_v0_3(context.getState(), Map.of("Host", "different.example"));
                assertThrows(IllegalArgumentException.class, () -> clientA.getTask(params, mismatched));
                assertEquals(2, calls.get());
            }
        } finally { server.stop(0); }
    }

}
