package org.a2aproject.sdk.client.transport.jsonrpc;

import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.CANCEL_TASK_TEST_REQUEST;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.CANCEL_TASK_TEST_RESPONSE;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.GET_AUTHENTICATED_EXTENDED_AGENT_CARD_REQUEST;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.GET_AUTHENTICATED_EXTENDED_AGENT_CARD_RESPONSE;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.GET_TASK_PUSH_NOTIFICATION_CONFIG_TEST_REQUEST;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.GET_TASK_PUSH_NOTIFICATION_CONFIG_TEST_RESPONSE;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.GET_TASK_TEST_REQUEST;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.GET_TASK_TEST_RESPONSE;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.SEND_MESSAGE_ERROR_TEST_RESPONSE;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.SEND_MESSAGE_TEST_REQUEST;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.SEND_MESSAGE_TEST_REQUEST_WITH_MESSAGE_RESPONSE;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.SEND_MESSAGE_TEST_RESPONSE;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.SEND_MESSAGE_TEST_RESPONSE_WITH_MESSAGE_RESPONSE;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.SEND_MESSAGE_WITH_DATA_PART_TEST_REQUEST;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.SEND_MESSAGE_WITH_DATA_PART_TEST_RESPONSE;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.SEND_MESSAGE_WITH_ERROR_TEST_REQUEST;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.SEND_MESSAGE_WITH_FILE_PART_TEST_REQUEST;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.SEND_MESSAGE_WITH_FILE_PART_TEST_RESPONSE;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.SEND_MESSAGE_WITH_MIXED_PARTS_TEST_REQUEST;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.SEND_MESSAGE_WITH_MIXED_PARTS_TEST_RESPONSE;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.SET_TASK_PUSH_NOTIFICATION_CONFIG_TEST_REQUEST;
import static org.a2aproject.sdk.client.transport.jsonrpc.JsonMessages.SET_TASK_PUSH_NOTIFICATION_CONFIG_TEST_RESPONSE;
import static org.a2aproject.sdk.spec.AgentInterface.CURRENT_PROTOCOL_VERSION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockserver.model.HttpRequest.request;
import static org.mockserver.model.HttpResponse.response;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.a2aproject.sdk.client.http.HttpEndpoint;
import org.a2aproject.sdk.client.transport.spi.PostRedirectPolicy;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientRoutingInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.PayloadAndHeaders;
import org.a2aproject.sdk.client.transport.spi.interceptors.auth.AuthInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.auth.InMemoryContextCredentialService;
import org.a2aproject.sdk.grpc.ListTasksRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.ListTasksResult;
import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.spec.A2AClientHTTPError;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.AgentSkill;
import org.a2aproject.sdk.spec.Artifact;
import org.a2aproject.sdk.spec.AuthenticationInfo;
import org.a2aproject.sdk.spec.CancelTaskParams;
import org.a2aproject.sdk.spec.DataPart;
import org.a2aproject.sdk.spec.EventKind;
import org.a2aproject.sdk.spec.ExtensionSupportRequiredError;
import org.a2aproject.sdk.spec.FileContent;
import org.a2aproject.sdk.spec.FilePart;
import org.a2aproject.sdk.spec.FileWithBytes;
import org.a2aproject.sdk.spec.FileWithUri;
import org.a2aproject.sdk.spec.GetExtendedAgentCardParams;
import org.a2aproject.sdk.spec.GetTaskPushNotificationConfigParams;
import org.a2aproject.sdk.spec.HTTPAuthSecurityScheme;
import org.a2aproject.sdk.spec.ListTasksParams;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendConfiguration;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.OpenIdConnectSecurityScheme;
import org.a2aproject.sdk.spec.Part;
import org.a2aproject.sdk.spec.SecurityRequirement;
import org.a2aproject.sdk.spec.SecurityScheme;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskPushNotificationConfig;
import org.a2aproject.sdk.spec.TaskQueryParams;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TextPart;
import org.a2aproject.sdk.spec.VersionNotSupportedError;
import org.a2aproject.sdk.spec.util.Utils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockserver.integration.ClientAndServer;
import org.mockserver.matchers.MatchType;
import org.mockserver.model.HttpRequest;
import org.mockserver.model.JsonBody;

public class JSONRPCTransportTest {

    private ClientAndServer server;

    @BeforeEach
    public void setUp() {
        server = new ClientAndServer(4001);
    }

    @AfterEach
    public void tearDown() {
        server.stop();
    }

    @Test
    public void testListTasksWithDefaultBuilder() throws Exception {
        JsonObject params = listTasksAndGetRequestParams(ListTasksParams.builder().build());

        assertFalse(params.has("tenant"), "an unset tenant must be omitted instead of being sent as \"\"");
    }

    @Test
    public void testListTasksWithDefaultConstructor() throws Exception {
        JsonObject params = listTasksAndGetRequestParams(new ListTasksParams());

        assertFalse(params.has("tenant"), "an unset tenant must be omitted instead of being sent as \"\"");
    }

    @Test
    public void testListTasksWithTenant() throws Exception {
        JsonObject params = listTasksAndGetRequestParams(ListTasksParams.builder().tenant("tenant-123").build());

        assertEquals("tenant-123", params.get("tenant").getAsString());
    }

    private JsonObject listTasksAndGetRequestParams(ListTasksParams params) throws Exception {
        String body = """
                {
                  "jsonrpc": "2.0",
                  "id": "list-tasks",
                  "result": {"tasks": [], "totalSize": 0, "pageSize": 0}
                }
                """;
        server.when(request().withMethod("POST").withPath("/"))
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response().withStatusCode(200).withBody(ResponseFixture.echoId(body, req)));

        ListTasksResult result = new JSONRPCTransport("http://localhost:4001").listTasks(params, null);

        assertTrue(result.tasks().isEmpty());
        assertEquals(0, result.totalSize());
        assertEquals(0, result.pageSize());
        var requests = server.retrieveRecordedRequests(request().withMethod("POST").withPath("/"));
        assertEquals(1, requests.length);
        JsonObject json = JsonParser.parseString(requests[0].getBodyAsString()).getAsJsonObject();
        assertEquals("ListTasks", json.get("method").getAsString());
        return json.getAsJsonObject("params");
    }

    @Test
    public void configBuilderDisablesRedirectFollowingByDefault() {
        assertFalse(new JSONRPCTransportConfigBuilder().build().isFollowRedirects());
    }

    @Test
    public void configBuilderEnablesRedirectFollowing() {
        assertTrue(new JSONRPCTransportConfigBuilder().followRedirects(true).build().isFollowRedirects());
    }

    @Test
    public void configuredRedirectHeadersKeepRedirectsEnabled() throws Exception {
        String body = """
                {"jsonrpc": "2.0", "id": "list-tasks", "result": {"tasks": [], "totalSize": 0, "pageSize": 0}}
                """;
        server.when(request().withMethod("POST").withPath("/agent-a"))
                .respond(response().withStatusCode(307).withHeader("Location", "http://localhost:4001/agent-b"));
        server.when(request().withMethod("POST").withPath("/agent-b"))
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response().withStatusCode(200).withBody(ResponseFixture.echoId(body, req)));
        JSONRPCTransportConfig config = new JSONRPCTransportConfigBuilder()
                .followRedirects(true)
                .redirectAllowedHeaders(Set.of("X-Custom-Header"))
                .build();
        try (JSONRPCTransport transport = new JSONRPCTransportProvider().create(config, AgentCard.builder()
                .name("test").description("test").version("1").supportedInterfaces(List.of())
                .capabilities(AgentCapabilities.builder().build()).defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text")).skills(List.of()).build(),
                new AgentInterface("JSONRPC", "http://localhost:4001/agent-a"))) {
            transport.listTasks(new ListTasksParams(), new ClientCallContext(Map.of(), Map.of("x-custom-header", "value")));
        }
        assertEquals(1, server.retrieveRecordedRequests(request().withPath("/agent-b")).length);
    }
    @Test
    public void credentialsAreScopedToTheActualEndpoint() throws Exception {
        String agentA = "HTTP://LOCALHOST:4001/agent-a";
        String agentB = "http://localhost:4001/agent-b";
        String body = """
                {"jsonrpc":"2.0","id":"request","result":{"tasks":[],"totalSize":0,"pageSize":0}}
                """;
        server.when(request().withMethod("POST"))
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req ->
                        response().withStatusCode(200).withBody(ResponseFixture.echoId(body, req)));
        InMemoryContextCredentialService credentials = new InMemoryContextCredentialService();
        credentials.setCredential(HttpEndpoint.normalize(agentA), "session", "bearer", "token-a");
        AuthInterceptor auth = new AuthInterceptor(credentials);
        AgentCard card = AgentCard.builder()
                .name("agent").description("agent").version("1")
                .supportedInterfaces(List.of(new AgentInterface("JSONRPC", agentA)))
                .capabilities(AgentCapabilities.builder().build())
                .defaultInputModes(List.of("text")).defaultOutputModes(List.of("text")).skills(List.of())
                .securityRequirements(List.of(SecurityRequirement.builder().scheme("bearer", List.of()).build()))
                .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme(null, "bearer", "Bearer")))
                .build();
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", "session"), Map.of());

        new JSONRPCTransport(null, card, new AgentInterface("JSONRPC", agentA), List.of(auth))
                .listTasks(new ListTasksParams(), context);
        new JSONRPCTransport(null, card, new AgentInterface("JSONRPC", agentB), List.of(auth))
                .listTasks(new ListTasksParams(), context);

        assertEquals("Bearer token-a", server.retrieveRecordedRequests(request().withPath("/agent-a"))[0]
                .getFirstHeader("Authorization"));
        assertTrue(server.retrieveRecordedRequests(request().withPath("/agent-b"))[0]
                .getHeader("Authorization").isEmpty());
    }

    @Test
    void doesNotSendCredentialsToAnotherOriginInTheSameSession() throws Exception {
        ClientAndServer otherOrigin = ClientAndServer.startClientAndServer(0);
        try {
            AgentInterface agentA = new AgentInterface("JSONRPC", "http://localhost:" + server.getPort() + "/rpc");
            AgentInterface agentB = new AgentInterface("JSONRPC", "http://localhost:" + otherOrigin.getPort() + "/rpc");
            String body = """
                    {"jsonrpc":"2.0","id":"request","result":{"tasks":[],"totalSize":0,"pageSize":0}}
                    """;
            HttpRequest rpcRequest = request().withMethod("POST").withPath("/rpc");
            for (ClientAndServer origin : List.of(server, otherOrigin)) {
                origin.when(rpcRequest).respond((org.mockserver.mock.action.ExpectationResponseCallback) req ->
                        response().withStatusCode(200).withBody(ResponseFixture.echoId(body, req)));
            }
            String scheme = "bearerAuth";
            AgentCard cardA = AgentCard.builder().name("agent-a").description("test agent").version("1")
                    .supportedInterfaces(List.of(agentA)).capabilities(AgentCapabilities.builder().build())
                    .defaultInputModes(List.of("text")).defaultOutputModes(List.of("text")).skills(List.of())
                    .securityRequirements(List.of(SecurityRequirement.builder().scheme(scheme, List.of()).build()))
                    .securitySchemes(Map.of(scheme, new HTTPAuthSecurityScheme(null, "bearer", null)))
                    .build();
            AgentCard cardB = AgentCard.builder(cardA).name("agent-b").supportedInterfaces(List.of(agentB)).build();
            InMemoryContextCredentialService credentials = new InMemoryContextCredentialService();
            credentials.setCredential(HttpEndpoint.normalizeJsonRpc(agentA.url()), "shared-session", scheme, "token-a");
            AuthInterceptor auth = new AuthInterceptor(credentials);
            try (JSONRPCTransport clientA = new JSONRPCTransport(null, cardA, agentA, List.of(auth));
                    JSONRPCTransport clientB = new JSONRPCTransport(null, cardB, agentB, List.of(auth))) {
                clientA.listTasks(new ListTasksParams(), new ClientCallContext(Map.of("sessionId", "shared-session"), Map.of()));
                clientB.listTasks(new ListTasksParams(), new ClientCallContext(Map.of("sessionId", "shared-session"), Map.of()));
            }

            HttpRequest[] requestsA = server.retrieveRecordedRequests(rpcRequest);
            HttpRequest[] requestsB = otherOrigin.retrieveRecordedRequests(rpcRequest);
            assertEquals(1, requestsA.length);
            assertEquals(1, requestsB.length);
            assertEquals("Bearer token-a", requestsA[0].getFirstHeader("Authorization"));
            assertTrue(requestsB[0].getHeader("Authorization").isEmpty());
        } finally {
            otherOrigin.stop();
        }
    }

    @Test
    public void credentialsAreIsolatedByTenantAtTheSameEndpoint() throws Exception {
        String endpoint = "http://localhost:4001";
        String body = "{\"jsonrpc\":\"2.0\",\"id\":\"request\",\"result\":{\"tasks\":[],\"totalSize\":0,\"pageSize\":0}}";
        server.when(request().withMethod("POST"))
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req ->
                        response().withStatusCode(200).withBody(ResponseFixture.echoId(body, req)));
        InMemoryContextCredentialService credentials = new InMemoryContextCredentialService();
        credentials.setTenantCredential(endpoint, "tenant-a", "session", "bearer", "token-a");
        credentials.setTenantCredential(endpoint, "tenant-b", "session", "bearer", "token-b");
        credentials.setCredential(endpoint, "session", "bearer", "unscoped-token");
        AgentCard card = AgentCard.builder().name("agent").description("agent").version("1")
                .supportedInterfaces(List.of(new AgentInterface("JSONRPC", endpoint)))
                .capabilities(AgentCapabilities.builder().build()).defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text")).skills(List.of())
                .securityRequirements(List.of(SecurityRequirement.builder().scheme("bearer", List.of()).build()))
                .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme(null, "bearer", "Bearer"))).build();
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", "session"), Map.of());
        JSONRPCTransport transport = new JSONRPCTransport(null, card, new AgentInterface("JSONRPC", endpoint, "tenant-a",
                AgentInterface.CURRENT_PROTOCOL_VERSION), List.of(new AuthInterceptor(credentials)));
        transport.listTasks(new ListTasksParams(), context);
        transport.listTasks(ListTasksParams.builder().tenant("tenant-b").build(), context);
        transport.listTasks(ListTasksParams.builder().tenant("tenant-c").build(), context);
        ClientRoutingInterceptor router = new ClientRoutingInterceptor() {
            @Override
            public String routeTenant(String destination, String method, String tenant, AgentCard agentCard,
                    ClientCallContext callContext) {
                assertEquals(endpoint, destination);
                assertEquals("tenant-a", tenant);
                return "/tenant-b/";
            }
        };
        JSONRPCTransport routed = new JSONRPCTransport(null, card, new AgentInterface("JSONRPC", endpoint, "tenant-a"),
                List.of(new AuthInterceptor(credentials), router));
        routed.listTasks(new ListTasksParams(), context);

        HttpRequest[] calls = server.retrieveRecordedRequests(request().withMethod("POST"));
        assertEquals("Bearer token-b", calls[3].getFirstHeader("Authorization"));
        assertEquals("tenant-b", JsonParser.parseString(calls[3].getBodyAsString()).getAsJsonObject()
                .getAsJsonObject("params").get("tenant").getAsString());
        assertEquals("Bearer token-a", calls[0].getFirstHeader("Authorization"));
        assertEquals("Bearer token-b", calls[1].getFirstHeader("Authorization"));
        assertTrue(calls[2].getHeader("Authorization").isEmpty());
        assertEquals("tenant-a", JsonParser.parseString(calls[0].getBodyAsString()).getAsJsonObject()
                .getAsJsonObject("params").get("tenant").getAsString());
        assertEquals("tenant-b", JsonParser.parseString(calls[1].getBodyAsString()).getAsJsonObject()
                .getAsJsonObject("params").get("tenant").getAsString());
    }

    @Test
    public void rejectsTenantChangesAfterAuthentication() {
        AuthInterceptor auth = new AuthInterceptor((destination, scheme, context) -> "token");
        ClientCallInterceptor reroute = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(
                    String method, Object payload, Map<String, String> headers, AgentCard card, ClientCallContext context, String tenant) {
                ListTasksRequest request = ((ListTasksRequest.Builder) payload).build();
                return new PayloadAndHeaders(
                        request.toBuilder().setTenant("tenant-b").build(), headers);
            }
        };
        JSONRPCTransport transport = new JSONRPCTransport(null, null, new AgentInterface("JSONRPC", "http://localhost:4001"),
                List.of(auth, reroute));
        assertThrows(IllegalArgumentException.class,
                () -> transport.listTasks(ListTasksParams.builder().tenant("tenant-a").build(), null));
        assertEquals(0, server.retrieveRecordedRequests(request().withMethod("POST")).length);
    }

    @Test
    public void rejectsClearingDefaultTenantAfterAuthentication() {
        AuthInterceptor auth = new AuthInterceptor((destination, scheme, context) -> "token");
        ClientCallInterceptor reroute = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(
                    String method, Object payload, Map<String, String> headers, AgentCard card, ClientCallContext context, String tenant) {
                ListTasksRequest request = ((ListTasksRequest.Builder) payload).build();
                return new PayloadAndHeaders(
                        request.toBuilder().clearTenant().build(), headers);
            }
        };
        JSONRPCTransport transport = new JSONRPCTransport(null, null,
                new AgentInterface("JSONRPC", "http://localhost:4001", "tenant-a"), List.of(auth, reroute));
        assertThrows(IllegalArgumentException.class, () -> transport.listTasks(new ListTasksParams(), null));
        assertEquals(0, server.retrieveRecordedRequests(request().withMethod("POST")).length);
    }

    @Test
    public void configuredAuthenticationDisablesRedirects() {
        server.when(request().withMethod("POST").withPath("/agent-a"))
                .respond(response().withStatusCode(307).withHeader("Location", "http://localhost:4001/agent-b"));
        AuthInterceptor auth = new AuthInterceptor((destination, scheme, context) -> null);
        JSONRPCTransport transport = new JSONRPCTransport(null, null,
                new AgentInterface("JSONRPC", "http://localhost:4001/agent-a"), List.of(auth), true);

        assertThrows(A2AClientException.class, () -> transport.listTasks(new ListTasksParams(), null));
        assertEquals(0, server.retrieveRecordedRequests(request().withPath("/agent-b")).length);
    }

    @Test
    public void requestHeadersDisableCrossOriginRedirects() {
        ClientAndServer target = new ClientAndServer(4002);
        try {
            server.when(request().withMethod("POST").withPath("/agent-a"))
                    .respond(response().withStatusCode(307).withHeader("Location", "http://localhost:4002/agent-b"));
            JSONRPCTransport transport = new JSONRPCTransport(null, null,
                    new AgentInterface("JSONRPC", "http://localhost:4001/agent-a"), null, true);
            ClientCallContext context = new ClientCallContext(Map.of(), Map.of("Authorization", "Bearer token-a"));

            assertThrows(A2AClientException.class, () -> transport.listTasks(new ListTasksParams(), context));
            assertEquals(0, target.retrieveRecordedRequests(request().withPath("/agent-b")).length);
        } finally {
            target.stop();
        }
    }

    @Test
    public void requestHeadersDisableSameOriginRedirects() throws Exception {
        String body = """
                {"jsonrpc": "2.0", "id": "list-tasks", "result": {"tasks": [], "totalSize": 0, "pageSize": 0}}
                """;
        server.when(request().withMethod("POST").withPath("/agent-a"))
                .respond(response().withStatusCode(307).withHeader("Location", "http://localhost:4001/agent-b"));
        server.when(request().withMethod("POST").withPath("/agent-b"))
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response().withStatusCode(200).withBody(ResponseFixture.echoId(body, req)));
        Logger logger = Logger.getLogger(PostRedirectPolicy.class.getName());
        Level previousLevel = logger.getLevel();
        List<LogRecord> warnings = new CopyOnWriteArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord logRecord) {
                if (logRecord.getLevel() == Level.WARNING) {
                    warnings.add(logRecord);
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        logger.setLevel(Level.INFO);
        logger.addHandler(handler);
        try (JSONRPCTransport transport = new JSONRPCTransport(null, null,
                new AgentInterface("JSONRPC", "http://localhost:4001/agent-a"), null, true)) {
            transport.listTasks(new ListTasksParams(), new ClientCallContext(Map.of(), Map.of("X-Request-Id", "request-1")));
            assertEquals(1, server.retrieveRecordedRequests(request().withPath("/agent-b")).length);
            assertTrue(warnings.isEmpty());

            ClientCallContext context = new ClientCallContext(Map.of(), Map.of("Authorization", "Bearer token-a"));
            A2AClientException failure = assertThrows(A2AClientException.class,
                    () -> transport.listTasks(new ListTasksParams(), context));
            assertEquals("Request failed with HTTP 307 (redirect not followed because of request headers Authorization)",
                    failure.getMessage());
            assertEquals(1, server.retrieveRecordedRequests(request().withPath("/agent-b")).length);
            assertEquals(1, warnings.size());
            assertEquals("Requested POST redirects disabled by request headers Authorization", warnings.get(0).getMessage());
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
        }
    }

    @Test
    public void authenticatedRedirectDoesNotUseProvisionedTarget() {
        ClientAndServer target = new ClientAndServer(4002);
        try {
            String agentA = "http://localhost:4001/agent-a";
            String agentB = "http://localhost:4002/agent-b";
            server.when(request().withMethod("POST").withPath("/agent-a"))
                    .respond(response().withStatusCode(307).withHeader("Location", agentB));
            AgentCard card = AgentCard.builder().name("agent").description("agent").version("1")
                    .supportedInterfaces(List.of(new AgentInterface("JSONRPC", agentA)))
                    .capabilities(AgentCapabilities.builder().build())
                    .defaultInputModes(List.of("text")).defaultOutputModes(List.of("text")).skills(List.of())
                    .securityRequirements(List.of(SecurityRequirement.builder().scheme("bearer", List.of()).build()))
                    .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme(null, "bearer", "Bearer")))
                    .build();
            InMemoryContextCredentialService credentials = new InMemoryContextCredentialService();
            credentials.setCredential(agentA, "session", "bearer", "token-a");
            credentials.setCredential(agentB, "session", "bearer", "token-b");
            JSONRPCTransport transport = new JSONRPCTransport(null, card, new AgentInterface("JSONRPC", agentA),
                    List.of(new AuthInterceptor(credentials)), true);
            ClientCallContext context = new ClientCallContext(Map.of("sessionId", "session"), Map.of());

            assertThrows(A2AClientException.class, () -> transport.listTasks(new ListTasksParams(), context));
            assertEquals("Bearer token-a", server.retrieveRecordedRequests(request().withPath("/agent-a"))[0]
                    .getFirstHeader("Authorization"));
            assertEquals(0, target.retrieveRecordedRequests(request().withPath("/agent-b")).length);
        } finally {
            target.stop();
        }
    }

    @Test
    public void testA2AClientSendMessage() throws Exception {
        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/")
                                .withBody(JsonBody.json(SEND_MESSAGE_TEST_REQUEST, MatchType.ONLY_MATCHING_FIELDS))

                )
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response()
                                .withStatusCode(200)
                                .withBody(ResponseFixture.echoId(SEND_MESSAGE_TEST_RESPONSE, req)));

        JSONRPCTransport client = new JSONRPCTransport("http://localhost:4001");
        Message message = Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(Collections.singletonList(new TextPart("tell me a joke")))
                .contextId("context-1234")
                .messageId("message-1234")
                .build();
        MessageSendConfiguration configuration = MessageSendConfiguration.builder()
                .acceptedOutputModes(List.of("text"))
                .returnImmediately(false)
                .build();
        MessageSendParams params = MessageSendParams.builder()
                .message(message)
                .configuration(configuration)
                .build();

        EventKind result = client.sendMessage(params, null);
        assertInstanceOf(Task.class, result);
        Task task = (Task) result;
        assertEquals("de38c76d-d54c-436c-8b9f-4c2703648d64", task.id());
        assertNotNull(task.contextId());
        assertEquals(TaskState.TASK_STATE_COMPLETED,task.status().state());
        assertEquals(1, task.artifacts().size());
        Artifact artifact = task.artifacts().get(0);
        assertEquals("artifact-1", artifact.artifactId());
        assertEquals("joke", artifact.name());
        assertEquals(1, artifact.parts().size());
        Part<?> part = artifact.parts().get(0);
        assertTrue(part instanceof TextPart);
        assertEquals("Why did the chicken cross the road? To get to the other side!", ((TextPart) part).text());
        assertTrue(task.metadata().isEmpty());
    }

    @Test
    public void testA2AClientSendMessageWithMessageResponse() throws Exception {
        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/")
                                .withBody(JsonBody.json(SEND_MESSAGE_TEST_REQUEST_WITH_MESSAGE_RESPONSE, MatchType.ONLY_MATCHING_FIELDS))

                )
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response()
                                .withStatusCode(200)
                                .withBody(ResponseFixture.echoId(SEND_MESSAGE_TEST_RESPONSE_WITH_MESSAGE_RESPONSE, req)));

        JSONRPCTransport client = new JSONRPCTransport("http://localhost:4001");
        Message message = Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(Collections.singletonList(new TextPart("tell me a joke")))
                .contextId("context-1234")
                .messageId("message-1234")
                .build();
        MessageSendConfiguration configuration = MessageSendConfiguration.builder()
                .acceptedOutputModes(List.of("text"))
                .returnImmediately(false)
                .build();
        MessageSendParams params = MessageSendParams.builder()
                .message(message)
                .configuration(configuration)
                .build();

        EventKind result = client.sendMessage(params, null);
        assertInstanceOf(Message.class, result);
        Message agentMessage = (Message) result;
        assertEquals(Message.Role.ROLE_AGENT, agentMessage.role());
        Part<?> part = agentMessage.parts().get(0);
        assertTrue(part instanceof TextPart);
        assertEquals("Why did the chicken cross the road? To get to the other side!", ((TextPart) part).text());
        assertEquals("msg-456", agentMessage.messageId());
    }


    @Test
    public void testA2AClientSendMessageWithError() throws Exception {
        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/")
                                .withBody(JsonBody.json(SEND_MESSAGE_WITH_ERROR_TEST_REQUEST, MatchType.ONLY_MATCHING_FIELDS))

                )
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response()
                                .withStatusCode(200)
                                .withBody(ResponseFixture.echoId(SEND_MESSAGE_ERROR_TEST_RESPONSE, req)));

        JSONRPCTransport client = new JSONRPCTransport("http://localhost:4001");
        Message message = Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(Collections.singletonList(new TextPart("tell me a joke")))
                .contextId("context-1234")
                .messageId("message-1234")
                .build();
        MessageSendConfiguration configuration = MessageSendConfiguration.builder()
                .acceptedOutputModes(List.of("text"))
                .returnImmediately(false)
                .build();
        MessageSendParams params = MessageSendParams.builder()
                .message(message)
                .configuration(configuration)
                .build();

        try {
            client.sendMessage(params, null);
            fail(); // should not reach here
        } catch (A2AClientException e) {
            assertTrue(e.getMessage().contains("Invalid parameters: {info=Hello world}"),e.getMessage());
        }
    }

    @Test
    public void testA2AClientGetTask() throws Exception {
        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/")
                                .withBody(JsonBody.json(GET_TASK_TEST_REQUEST, MatchType.ONLY_MATCHING_FIELDS))

                )
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response()
                                .withStatusCode(200)
                                .withBody(ResponseFixture.echoId(GET_TASK_TEST_RESPONSE, req)));

        JSONRPCTransport client = new JSONRPCTransport("http://localhost:4001");
        Task task = client.getTask(new TaskQueryParams("de38c76d-d54c-436c-8b9f-4c2703648d64",
                10), null);
        assertEquals("de38c76d-d54c-436c-8b9f-4c2703648d64", task.id());
        assertEquals("c295ea44-7543-4f78-b524-7a38915ad6e4", task.contextId());
        assertEquals(TaskState.TASK_STATE_COMPLETED, task.status().state());
        assertEquals(1, task.artifacts().size());
        Artifact artifact = task.artifacts().get(0);
        assertEquals(1, artifact.parts().size());
        assertEquals("artifact-1", artifact.artifactId());
        Part<?> part = artifact.parts().get(0);
        assertTrue(part instanceof TextPart);
        assertEquals("Why did the chicken cross the road? To get to the other side!", ((TextPart) part).text());
        assertTrue(task.metadata().isEmpty());
        List<Message> history = task.history();
        assertNotNull(history);
        assertEquals(1, history.size());
        Message message = history.get(0);
        assertEquals(Message.Role.ROLE_USER, message.role());
        List<Part<?>> parts = message.parts();
        assertNotNull(parts);
        assertEquals(3, parts.size());
        part = parts.get(0);
        assertTrue(part instanceof TextPart);
        assertEquals("tell me a joke", ((TextPart)part).text());
        part = parts.get(1);
        assertTrue(part instanceof FilePart);
        FileContent filePart = ((FilePart) part).file();
        assertEquals("file:///path/to/file.txt", ((FileWithUri) filePart).uri());
        assertEquals("text/plain", filePart.mimeType());
        part = parts.get(2);
        assertTrue(part instanceof FilePart);
        filePart = ((FilePart) part).file();
        assertEquals("aGVsbG8=", ((FileWithBytes) filePart).bytes());
        assertEquals("hello.txt", filePart.name());
        assertTrue(task.metadata().isEmpty());
    }

    @Test
    public void testA2AClientCancelTask() throws Exception {
        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/")
                                .withBody(JsonBody.json(CANCEL_TASK_TEST_REQUEST, MatchType.ONLY_MATCHING_FIELDS))

                )
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response()
                                .withStatusCode(200)
                                .withBody(ResponseFixture.echoId(CANCEL_TASK_TEST_RESPONSE, req)));

        JSONRPCTransport client = new JSONRPCTransport("http://localhost:4001");
        Task task = client.cancelTask(new CancelTaskParams("de38c76d-d54c-436c-8b9f-4c2703648d64"), null);
        assertEquals("de38c76d-d54c-436c-8b9f-4c2703648d64", task.id());
        assertEquals("c295ea44-7543-4f78-b524-7a38915ad6e4", task.contextId());
        assertEquals(TaskState.TASK_STATE_CANCELED, task.status().state());
        assertTrue(task.metadata().isEmpty());
    }

    @Test
    public void testA2AClientGetTaskPushNotificationConfig() throws Exception {
        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/")
                                .withBody(JsonBody.json(GET_TASK_PUSH_NOTIFICATION_CONFIG_TEST_REQUEST, MatchType.ONLY_MATCHING_FIELDS))

                )
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response()
                                .withStatusCode(200)
                                .withBody(ResponseFixture.echoId(GET_TASK_PUSH_NOTIFICATION_CONFIG_TEST_RESPONSE, req)));

        JSONRPCTransport client = new JSONRPCTransport("http://localhost:4001");
        TaskPushNotificationConfig taskPushNotificationConfig = client.getTaskPushNotificationConfiguration(
                new GetTaskPushNotificationConfigParams("de38c76d-d54c-436c-8b9f-4c2703648d64", "c295ea44-7543-4f78-b524-7a38915ad6e4"), null);
        assertNotNull(taskPushNotificationConfig);
        assertEquals("https://example.com/callback", taskPushNotificationConfig.url());
        AuthenticationInfo authenticationInfo = taskPushNotificationConfig.authentication();
        assertEquals("jwt", authenticationInfo.scheme());
    }

    @Test
    public void testA2AClientCreateTaskPushNotificationConfig() throws Exception {
        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/")
                                .withBody(JsonBody.json(SET_TASK_PUSH_NOTIFICATION_CONFIG_TEST_REQUEST, MatchType.ONLY_MATCHING_FIELDS))

                )
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response()
                                .withStatusCode(200)
                                .withBody(ResponseFixture.echoId(SET_TASK_PUSH_NOTIFICATION_CONFIG_TEST_RESPONSE, req)));

        JSONRPCTransport client = new JSONRPCTransport("http://localhost:4001");
        TaskPushNotificationConfig taskPushNotificationConfig = client.createTaskPushNotificationConfiguration(
                TaskPushNotificationConfig.builder()
                        .id("c295ea44-7543-4f78-b524-7a38915ad6e4")
                        .taskId("de38c76d-d54c-436c-8b9f-4c2703648d64")
                        .url("https://example.com/callback")
                        .authentication(new AuthenticationInfo("jwt", null))
                        .tenant("")
                        .build(), null);
        assertNotNull(taskPushNotificationConfig);
        assertEquals("https://example.com/callback", taskPushNotificationConfig.url());
        AuthenticationInfo authenticationInfo = taskPushNotificationConfig.authentication();
        assertEquals("jwt", authenticationInfo.scheme());
    }

    @Test
    public void testA2AClientGetExtendedAgentCard() throws Exception {
        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/")
                                .withBody(JsonBody.json(GET_AUTHENTICATED_EXTENDED_AGENT_CARD_REQUEST, MatchType.ONLY_MATCHING_FIELDS))
                )
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response()
                                .withStatusCode(200)
                                .withBody(ResponseFixture.echoId(GET_AUTHENTICATED_EXTENDED_AGENT_CARD_RESPONSE, req)));

        JSONRPCTransport client = new JSONRPCTransport("http://localhost:4001");
        GetExtendedAgentCardParams params = new GetExtendedAgentCardParams(null);
        AgentCard agentCard = client.getExtendedAgentCard(params, null);
        assertEquals("GeoSpatial Route Planner Agent Extended", agentCard.name());
        assertEquals("Extended description", agentCard.description());
        assertEquals("https://georoute-agent.example.com/a2a/v1", Utils.getFavoriteInterface(agentCard).url());
        assertEquals("Example Geo Services Inc.", agentCard.provider().organization());
        assertEquals("https://www.examplegeoservices.com", agentCard.provider().url());
        assertEquals("1.2.0", agentCard.version());
        assertEquals("https://docs.examplegeoservices.com/georoute-agent/api", agentCard.documentationUrl());
        assertTrue(agentCard.capabilities().streaming());
        assertTrue(agentCard.capabilities().pushNotifications());
        assertTrue(agentCard.capabilities().extendedAgentCard());
        Map<String, SecurityScheme> securitySchemes = agentCard.securitySchemes();
        assertNotNull(securitySchemes);
        OpenIdConnectSecurityScheme google = (OpenIdConnectSecurityScheme) securitySchemes.get("google");
        assertEquals("https://accounts.google.com/.well-known/openid-configuration", google.openIdConnectUrl());
        List<SecurityRequirement> security = agentCard.securityRequirements();
        assertEquals(1, security.size());
        Map<String, List<String>> securityMap = security.get(0).schemes();
        List<String> scopes = securityMap.get("google");
        List<String> expectedScopes = List.of("openid", "profile", "email");
        assertEquals(expectedScopes, scopes);
        List<String> defaultInputModes = List.of("application/json", "text/plain");
        assertEquals(defaultInputModes, agentCard.defaultInputModes());
        List<String> defaultOutputModes = List.of("application/json", "image/png");
        assertEquals(defaultOutputModes, agentCard.defaultOutputModes());
        List<AgentSkill> skills = agentCard.skills();
        assertEquals("route-optimizer-traffic", skills.get(0).id());
        assertEquals("Traffic-Aware Route Optimizer", skills.get(0).name());
        assertEquals("Calculates the optimal driving route between two or more locations, taking into account real-time traffic conditions, road closures, and user preferences (e.g., avoid tolls, prefer highways).", skills.get(0).description());
        List<String> tags = List.of("maps", "routing", "navigation", "directions", "traffic");
        assertEquals(tags, skills.get(0).tags());
        List<String> examples = List.of("Plan a route from '1600 Amphitheatre Parkway, Mountain View, CA' to 'San Francisco International Airport' avoiding tolls.",
                "{\"origin\": {\"lat\": 37.422, \"lng\": -122.084}, \"destination\": {\"lat\": 37.7749, \"lng\": -122.4194}, \"preferences\": [\"avoid_ferries\"]}");
        assertEquals(examples, skills.get(0).examples());
        assertEquals(defaultInputModes, skills.get(0).inputModes());
        List<String> outputModes = List.of("application/json", "application/vnd.geo+json", "text/html");
        assertEquals(outputModes, skills.get(0).outputModes());
        assertEquals("custom-map-generator", skills.get(1).id());
        assertEquals("Personalized Map Generator", skills.get(1).name());
        assertEquals("Creates custom map images or interactive map views based on user-defined points of interest, routes, and style preferences. Can overlay data layers.", skills.get(1).description());
        tags = List.of("maps", "customization", "visualization", "cartography");
        assertEquals(tags, skills.get(1).tags());
        examples = List.of("Generate a map of my upcoming road trip with all planned stops highlighted.",
                "Show me a map visualizing all coffee shops within a 1-mile radius of my current location.");
        assertEquals(examples, skills.get(1).examples());
        List<String> inputModes = List.of("application/json");
        assertEquals(inputModes, skills.get(1).inputModes());
        outputModes = List.of("image/png", "image/jpeg", "application/json", "text/html");
        assertEquals(outputModes, skills.get(1).outputModes());
        assertEquals("skill-extended", skills.get(2).id());
        assertEquals("Extended Skill", skills.get(2).name());
        assertEquals("This is an extended skill.", skills.get(2).description());
        assertEquals(List.of("extended"), skills.get(2).tags());
        assertEquals("https://georoute-agent.example.com/icon.png", agentCard.iconUrl());
        assertEquals(CURRENT_PROTOCOL_VERSION, agentCard.supportedInterfaces().get(0).protocolVersion());
    }

    @Test
    public void testA2AClientSendMessageWithFilePart() throws Exception {
        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/")
                                .withBody(JsonBody.json(SEND_MESSAGE_WITH_FILE_PART_TEST_REQUEST, MatchType.ONLY_MATCHING_FIELDS))

                )
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response()
                                .withStatusCode(200)
                                .withBody(ResponseFixture.echoId(SEND_MESSAGE_WITH_FILE_PART_TEST_RESPONSE, req)));

        JSONRPCTransport client = new JSONRPCTransport("http://localhost:4001");
        Message message = Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(List.of(
                        new TextPart("analyze this image"),
                        new FilePart(new FileWithUri("image/jpeg", null, "file:///path/to/image.jpg"))
                ))
                .contextId("context-1234")
                .messageId("message-1234-with-file")
                .build();
        MessageSendConfiguration configuration = MessageSendConfiguration.builder()
                .acceptedOutputModes(List.of("text"))
                .returnImmediately(false)
                .build();
        MessageSendParams params = MessageSendParams.builder()
                .message(message)
                .configuration(configuration)
                .build();

        EventKind result = client.sendMessage(params, null);
        assertInstanceOf(Task.class, result);
        Task task = (Task) result;
        assertEquals("de38c76d-d54c-436c-8b9f-4c2703648d64", task.id());
        assertNotNull(task.contextId());
        assertEquals(TaskState.TASK_STATE_COMPLETED, task.status().state());
        assertEquals(1, task.artifacts().size());
        Artifact artifact = task.artifacts().get(0);
        assertEquals("artifact-1", artifact.artifactId());
        assertEquals("image-analysis", artifact.name());
        assertEquals(1, artifact.parts().size());
        Part<?> part = artifact.parts().get(0);
        assertTrue(part instanceof TextPart);
        assertEquals("This is an image of a cat sitting on a windowsill.", ((TextPart) part).text());
        assertFalse(task.metadata().isEmpty());
        assertEquals(1, task.metadata().size());
        assertEquals("metadata-test", task.metadata().get("test"));
    }

    @Test
    public void testA2AClientSendMessageWithDataPart() throws Exception {
        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/")
                                .withBody(JsonBody.json(SEND_MESSAGE_WITH_DATA_PART_TEST_REQUEST, MatchType.ONLY_MATCHING_FIELDS))

                )
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response()
                                .withStatusCode(200)
                                .withBody(ResponseFixture.echoId(SEND_MESSAGE_WITH_DATA_PART_TEST_RESPONSE, req)));

        JSONRPCTransport client = new JSONRPCTransport("http://localhost:4001");

        Map<String, Object> data = new HashMap<>();
        data.put("temperature", 25.5);
        data.put("humidity", 60.2);
        data.put("location", "San Francisco");
        data.put("timestamp", "2024-01-15T10:30:00Z");

        Message message = Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(List.of(
                        new TextPart("process this data"),
                        new DataPart(data)
                ))
                .contextId("context-1234")
                .messageId("message-1234-with-data")
                .build();
        MessageSendConfiguration configuration = MessageSendConfiguration.builder()
                .acceptedOutputModes(List.of("text"))
                .returnImmediately(false)
                .build();
        MessageSendParams params = MessageSendParams.builder()
                .message(message)
                .configuration(configuration)
                .build();

        EventKind result = client.sendMessage(params, null);
        assertInstanceOf(Task.class, result);
        Task task = (Task) result;
        assertEquals("de38c76d-d54c-436c-8b9f-4c2703648d64", task.id());
        assertNotNull(task.contextId());
        assertEquals(TaskState.TASK_STATE_COMPLETED, task.status().state());
        assertEquals(1, task.artifacts().size());
        Artifact artifact = task.artifacts().get(0);
        assertEquals("artifact-1", artifact.artifactId());
        assertEquals("data-analysis", artifact.name());
        assertEquals(1, artifact.parts().size());
        Part<?> part = artifact.parts().get(0);
        assertTrue(part instanceof TextPart);
        assertEquals("Processed weather data: Temperature is 25.5°C, humidity is 60.2% in San Francisco.", ((TextPart) part).text());
        assertTrue(task.metadata().isEmpty());
    }

    @Test
    public void testA2AClientSendMessageWithMixedParts() throws Exception {
        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/")
                                .withBody(JsonBody.json(SEND_MESSAGE_WITH_MIXED_PARTS_TEST_REQUEST, MatchType.ONLY_MATCHING_FIELDS))

                )
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response()
                                .withStatusCode(200)
                                .withBody(ResponseFixture.echoId(SEND_MESSAGE_WITH_MIXED_PARTS_TEST_RESPONSE, req)));

        JSONRPCTransport client = new JSONRPCTransport("http://localhost:4001");

        Map<String, Object> data = new HashMap<>();
        data.put("chartType", "bar");
        data.put("dataPoints", List.of(10, 20, 30, 40));
        data.put("labels", List.of("Q1", "Q2", "Q3", "Q4"));

        Message message = Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(List.of(
                        new TextPart("analyze this data and image"),
                        new FilePart(new FileWithBytes("image/png", "chart.png", "aGVsbG8=")),
                        new DataPart(data)
                ))
                .contextId("context-1234")
                .messageId("message-1234-with-mixed")
                .build();
        MessageSendConfiguration configuration = MessageSendConfiguration.builder()
                .acceptedOutputModes(List.of("text"))
                .returnImmediately(false)
                .build();
        MessageSendParams params = MessageSendParams.builder()
                .message(message)
                .configuration(configuration)
                .build();

        EventKind result = client.sendMessage(params, null);
        assertInstanceOf(Task.class, result);
        Task task = (Task) result;
        assertEquals("de38c76d-d54c-436c-8b9f-4c2703648d64", task.id());
        assertNotNull(task.contextId());
        assertEquals(TaskState.TASK_STATE_COMPLETED, task.status().state());
        assertEquals(1, task.artifacts().size());
        Artifact artifact = task.artifacts().get(0);
        assertEquals("artifact-1", artifact.artifactId());
        assertEquals("mixed-analysis", artifact.name());
        assertEquals(1, artifact.parts().size());
        Part<?> part = artifact.parts().get(0);
        assertTrue(part instanceof TextPart);
        assertEquals("Analyzed chart image and data: Bar chart showing quarterly data with values [10, 20, 30, 40].", ((TextPart) part).text());
        assertTrue(task.metadata().isEmpty());
    }

    /**
     * Test that ExtensionSupportRequiredError is properly unmarshalled from JSON-RPC error response.
     */
    @Test
    public void testExtensionSupportRequiredErrorUnmarshalling() throws Exception {
        // Mock server returns JSON-RPC error with code -32008 (EXTENSION_SUPPORT_REQUIRED_ERROR)
        String errorResponseBody = """
                {
                    "jsonrpc": "2.0",
                    "id": 1,
                    "error": {
                        "code": -32008,
                        "message": "Extension required: https://example.com/test-extension"
                    }
                }
                """;

        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/")
                )
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response()
                                .withStatusCode(200)
                                .withBody(ResponseFixture.echoId(errorResponseBody, req)));

        JSONRPCTransport client = new JSONRPCTransport("http://localhost:4001");
        Message message = Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(Collections.singletonList(new TextPart("test message")))
                .contextId("context-test")
                .messageId("message-test")
                .build();
        MessageSendConfiguration configuration = MessageSendConfiguration.builder()
                .acceptedOutputModes(List.of("text"))
                .returnImmediately(false)
                .build();
        MessageSendParams params = MessageSendParams.builder()
                .message(message)
                .configuration(configuration)
                .build();

        // Should throw A2AClientException with ExtensionSupportRequiredError as cause
        try {
            client.sendMessage(params, null);
            fail("Expected A2AClientException to be thrown");
        } catch (A2AClientException e) {
            // Verify the cause is ExtensionSupportRequiredError
            assertInstanceOf(ExtensionSupportRequiredError.class, e.getCause());
            ExtensionSupportRequiredError extensionError = (ExtensionSupportRequiredError) e.getCause();
            assertTrue(extensionError.getMessage().contains("https://example.com/test-extension"));
        }
    }

    /**
     * Test that HTTP error responses expose the status code via A2AClientHTTPError cause,
     * while remaining backward compatible (A2AClientException is still thrown).
     */
    @Test
    public void testHttpErrorExposeStatusCode() throws Exception {
        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/")
                )
                .respond(
                        response()
                                .withStatusCode(503)
                                .withBody("{\"error\": \"Service Unavailable\"}")
                );

        JSONRPCTransport client = new JSONRPCTransport("http://localhost:4001");
        MessageSendParams params = MessageSendParams.builder()
                .message(Message.builder()
                        .role(Message.Role.ROLE_USER)
                        .parts(Collections.singletonList(new TextPart("hello")))
                        .contextId("ctx")
                        .messageId("msg")
                        .build())
                .build();

        try {
            client.sendMessage(params, null);
            fail("Expected A2AClientException to be thrown");
        } catch (A2AClientException e) {
            // Backward compatible: still throws A2AClientException
            assertTrue(e.getMessage().contains("503"), "Expected message to contain '503' but was: " + e.getMessage());
            // New: cause carries structured HTTP status
            assertInstanceOf(A2AClientHTTPError.class, e.getCause());
            A2AClientHTTPError httpError = (A2AClientHTTPError) e.getCause();
            assertEquals(503, httpError.getCode());
            assertNotNull(httpError.getResponseBody());
            assertTrue(httpError.getResponseBody().contains("Service Unavailable"), "Expected response body to contain 'Service Unavailable' but was: " + httpError.getResponseBody());
        }
    }

    /**
     * Test that HTTP error responses expose response headers via A2AClientHTTPError,
     * enabling callers to read headers like Retry-After on 429 responses.
     */
    @Test
    public void testHttpErrorExposeResponseHeaders() throws Exception {
        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/")
                )
                .respond(
                        response()
                                .withStatusCode(429)
                                .withHeader("Retry-After", "120")
                                .withHeader("X-RateLimit-Remaining", "0")
                                .withBody("{\"error\": \"Too Many Requests\"}")
                );

        JSONRPCTransport client = new JSONRPCTransport("http://localhost:4001");
        MessageSendParams params = MessageSendParams.builder()
                .message(Message.builder()
                        .role(Message.Role.ROLE_USER)
                        .parts(Collections.singletonList(new TextPart("hello")))
                        .contextId("ctx")
                        .messageId("msg")
                        .build())
                .build();

        try {
            client.sendMessage(params, null);
            fail("Expected A2AClientException to be thrown");
        } catch (A2AClientException e) {
            assertInstanceOf(A2AClientHTTPError.class, e.getCause());
            A2AClientHTTPError httpError = (A2AClientHTTPError) e.getCause();
            assertEquals(429, httpError.getCode());

            Map<String, List<String>> headers = httpError.getResponseHeaders();
            assertNotNull(headers);
            assertFalse(headers.isEmpty());

            List<String> retryAfter = headers.getOrDefault("Retry-After", List.of());
            assertFalse(retryAfter.isEmpty(), "Expected Retry-After header");
            assertEquals("120", retryAfter.get(0));

            List<String> rateLimitRemaining = headers.getOrDefault("X-RateLimit-Remaining", List.of());
            assertFalse(rateLimitRemaining.isEmpty(), "Expected X-RateLimit-Remaining header");
            assertEquals("0", rateLimitRemaining.get(0));
        }
    }

    /**
     * Test that VersionNotSupportedError is properly unmarshalled from JSON-RPC error response.
     */
    @Test
    public void testVersionNotSupportedErrorUnmarshalling() throws Exception {
        // Mock server returns JSON-RPC error with code -32009 (VERSION_NOT_SUPPORTED_ERROR)
        String errorResponseBody = """
                {
                    "jsonrpc": "2.0",
                    "id": 1,
                    "error": {
                        "code": -32009,
                        "message": "Protocol version 2.0 is not supported. This agent supports version 1.0"
                    }
                }
                """;

        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/")
                )
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response()
                                .withStatusCode(200)
                                .withBody(ResponseFixture.echoId(errorResponseBody, req)));

        JSONRPCTransport client = new JSONRPCTransport("http://localhost:4001");
        Message message = Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(Collections.singletonList(new TextPart("test message")))
                .contextId("context-test")
                .messageId("message-test")
                .build();
        MessageSendConfiguration configuration = MessageSendConfiguration.builder()
                .acceptedOutputModes(List.of("text"))
                .returnImmediately(false)
                .build();
        MessageSendParams params = MessageSendParams.builder()
                .message(message)
                .configuration(configuration)
                .build();

        // Should throw A2AClientException with VersionNotSupportedError as cause
        try {
            client.sendMessage(params, null);
            fail("Expected A2AClientException to be thrown");
        } catch (A2AClientException e) {
            // Verify the cause is VersionNotSupportedError
            assertInstanceOf(VersionNotSupportedError.class, e.getCause());
            VersionNotSupportedError versionError = (VersionNotSupportedError) e.getCause();
            assertTrue(versionError.getMessage().contains("2.0"));
            assertTrue(versionError.getMessage().contains("1.0"));
        }
    }

    @Test
    public void testListTasksWithNullData() throws Exception {
        listTasksWithData("null");
    }

    @Test
    public void testListTasksWithNestedNullData() throws Exception {
        listTasksWithData("{\"optional\":null,\"items\":[null,{},[]]}");
    }

    private void listTasksWithData(String data) throws Exception {
        String resultJson = """
                {"tasks":[{"id":"task-null","contextId":"context-null",
                  "status":{"state":"TASK_STATE_COMPLETED","timestamp":"2026-10-28T00:00:00Z"},
                  "history":[{"messageId":"message-null","role":"ROLE_AGENT","parts":[{"data":%s}],
                    "metadata":{"optional":null}}],"metadata":{"optional":null}}],
                 "totalSize":1,"pageSize":1}
                """.formatted(data);
        server.when(request().withMethod("POST").withPath("/"))
                .respond((org.mockserver.mock.action.ExpectationResponseCallback) req -> response().withStatusCode(200).withBody(ResponseFixture.echoId("{\"jsonrpc\":\"2.0\",\"id\":\"null-task\",\"result\":" + resultJson + "}", req)));

        var result = new JSONRPCTransport("http://localhost:4001").listTasks(new ListTasksParams(), null);

        assertEquals(1, result.tasks().size());
        assertEquals(Collections.singletonMap("optional", null), result.tasks().get(0).metadata());
        assertEquals(Collections.singletonMap("optional", null), result.tasks().get(0).history().get(0).metadata());
        var part = assertInstanceOf(DataPart.class,
                result.tasks().get(0).history().get(0).parts().get(0));
        assertEquals(new Gson().fromJson(data, Object.class), part.data());
    }
}
