package org.a2aproject.sdk.client.transport.jsonrpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientRoutingInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.PayloadAndHeaders;
import org.a2aproject.sdk.client.transport.spi.interceptors.auth.AuthInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.auth.CredentialService;
import org.a2aproject.sdk.grpc.ListTasksRequest;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.HTTPAuthSecurityScheme;
import org.a2aproject.sdk.spec.ListTasksParams;
import org.a2aproject.sdk.spec.SecurityRequirement;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class JSONRPCRoutingWireTest {
    @Test
    void requestTenantOverridesInterfaceDefault() throws Exception {
        LinkedBlockingQueue<String> tenants = new LinkedBlockingQueue<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            var request = JsonParser.parseString(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            tenants.add(request.getAsJsonObject("params").get("tenant").getAsString());
            byte[] response = ("{\"jsonrpc\":\"2.0\",\"id\":" + request.get("id")
                    + ",\"result\":{\"tasks\":[],\"totalSize\":0}}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (var body = exchange.getResponseBody()) {
                body.write(response);
            }
        });
        server.start();
        try {
            AgentInterface endpoint = new AgentInterface("JSONRPC", "http://localhost:" + server.getAddress().getPort(), "default");
            try (JSONRPCTransport client = new JSONRPCTransport(null, null, endpoint, null)) {
                client.listTasks(new ListTasksParams(), null);
                assertEquals("default", tenants.poll(5, TimeUnit.SECONDS));
                client.listTasks(ListTasksParams.builder().tenant("/override/").build(), null);
                assertEquals("override", tenants.poll(5, TimeUnit.SECONDS));
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void routingRunsBeforeInterceptorsAndCredentialsUseSelectedTenant() throws Exception {
        var received = new LinkedBlockingQueue<String>();
        var server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            var request = JsonParser.parseString(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            received.add(request.getAsJsonObject("params").get("tenant").getAsString() + ":"
                    + exchange.getRequestHeaders().getFirst("Authorization") + ":"
                    + request.getAsJsonObject("params").get("contextId").getAsString());
            byte[] response = ("{\"jsonrpc\":\"2.0\",\"id\":" + request.get("id")
                    + ",\"result\":{\"tasks\":[],\"totalSize\":0}} ").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (var body = exchange.getResponseBody()) {
                body.write(response);
            }
        });
        server.start();
        try {
            var endpoint = new AgentInterface("JSONRPC", "http://localhost:" + server.getAddress().getPort(), "default");
            var card = AgentCard.builder().name("test").description("test").version("1")
                    .supportedInterfaces(List.of(endpoint)).capabilities(AgentCapabilities.builder().build())
                    .defaultInputModes(List.of("text")).defaultOutputModes(List.of("text")).skills(List.of())
                    .securitySchemes(Map.of("auth", new HTTPAuthSecurityScheme(null, "bearer", null)))
                    .securityRequirements(List.of(new SecurityRequirement(Map.of("auth", List.of())))).build();
            var selected = new AtomicReference<>("tenant-a");
            var order = new ArrayList<String>();
            var router = new ClientRoutingInterceptor() {
                @Override
                public @Nullable String routeTenant(@Nullable String destination, String method, @Nullable String tenant,
                        @Nullable AgentCard agent, @Nullable ClientCallContext context) {
                    order.add("route");
                    return selected.get();
                }
            };
            var interceptor = new ClientCallInterceptor() {
                @Override
                public PayloadAndHeaders intercept(String method, Object payload, Map<String, String> headers,
                        @Nullable AgentCard agent, @Nullable ClientCallContext context, @Nullable String tenant) {
                    order.add("intercept");
                    ListTasksRequest.Builder request = (ListTasksRequest.Builder) payload;
                    assertEquals(selected.get(), request.getTenant());
                    request.setContextId("intercepted");
                    assertEquals(selected.get(), tenant);
                    return new PayloadAndHeaders("tenant-b".equals(selected.get()) ? request.build() : request, headers);
                }
            };
            var credentials = new CredentialService() {
                @Override
                public @Nullable String getCredential(String destination, String scheme, @Nullable ClientCallContext context) {
                    throw new AssertionError("tenant-aware lookup expected");
                }
                @Override
                public @Nullable String getCredential(String destination, @Nullable String tenant, String scheme, @Nullable ClientCallContext context) {
                    return Map.of("tenant-a", "token-a", "tenant-b", "token-b").get(tenant);
                }
            };
            try (var client = new JSONRPCTransport(null, card, endpoint, List.of(interceptor, new AuthInterceptor(credentials), router))) {
                client.listTasks(new ListTasksParams(), null);
                assertEquals("tenant-a:Bearer token-a:intercepted", received.poll(5, TimeUnit.SECONDS));
                selected.set("tenant-b");
                client.listTasks(new ListTasksParams(), null);
                assertEquals("tenant-b:Bearer token-b:intercepted", received.poll(5, TimeUnit.SECONDS));
                assertEquals(List.of("route", "intercept", "route", "intercept"), order);
            }
            var mutator = new ClientCallInterceptor() {
                @Override
                public PayloadAndHeaders intercept(String method, Object payload, Map<String, String> headers,
                        @Nullable AgentCard agent, @Nullable ClientCallContext context, @Nullable String tenant) {
                    return new PayloadAndHeaders(((ListTasksRequest.Builder) payload).setTenant("other"), headers);
                }
            };
            try (var client = new JSONRPCTransport(null, card, endpoint, List.of(router, mutator))) {
                assertThrows(IllegalArgumentException.class, () -> client.listTasks(new ListTasksParams(), null));
                assertEquals(0, received.size());
            }
        } finally {
            server.stop(0);
        }
    }
}
