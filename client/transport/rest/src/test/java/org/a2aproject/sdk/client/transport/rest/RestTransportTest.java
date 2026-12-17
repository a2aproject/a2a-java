package org.a2aproject.sdk.client.transport.rest;


import static org.a2aproject.sdk.client.transport.rest.JsonRestMessages.CANCEL_TASK_TEST_REQUEST;
import static org.a2aproject.sdk.client.transport.rest.JsonRestMessages.CANCEL_TASK_TEST_RESPONSE;
import static org.a2aproject.sdk.client.transport.rest.JsonRestMessages.GET_TASK_PUSH_NOTIFICATION_CONFIG_TEST_RESPONSE;
import static org.a2aproject.sdk.client.transport.rest.JsonRestMessages.GET_TASK_TEST_RESPONSE;
import static org.a2aproject.sdk.client.transport.rest.JsonRestMessages.LIST_TASKS_TEST_RESPONSE;
import static org.a2aproject.sdk.client.transport.rest.JsonRestMessages.LIST_TASK_PUSH_NOTIFICATION_CONFIG_TEST_RESPONSE;
import static org.a2aproject.sdk.client.transport.rest.JsonRestMessages.SEND_MESSAGE_STREAMING_TEST_REQUEST;
import static org.a2aproject.sdk.client.transport.rest.JsonRestMessages.SEND_MESSAGE_STREAMING_TEST_RESPONSE;
import static org.a2aproject.sdk.client.transport.rest.JsonRestMessages.SEND_MESSAGE_TEST_REQUEST;
import static org.a2aproject.sdk.client.transport.rest.JsonRestMessages.SEND_MESSAGE_TEST_RESPONSE;
import static org.a2aproject.sdk.client.transport.rest.JsonRestMessages.SET_TASK_PUSH_NOTIFICATION_CONFIG_TEST_REQUEST;
import static org.a2aproject.sdk.client.transport.rest.JsonRestMessages.SET_TASK_PUSH_NOTIFICATION_CONFIG_TEST_RESPONSE;
import static org.a2aproject.sdk.client.transport.rest.JsonRestMessages.TASK_RESUBSCRIPTION_REQUEST_TEST_RESPONSE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockserver.model.HttpRequest.request;
import static org.mockserver.model.HttpResponse.response;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import java.util.logging.StreamHandler;
import org.a2aproject.sdk.client.transport.spi.PostRedirectPolicy;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientRoutingInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.PayloadAndHeaders;
import org.a2aproject.sdk.client.transport.spi.interceptors.auth.AuthInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.auth.InMemoryContextCredentialService;
import org.a2aproject.sdk.grpc.CancelTaskRequest;
import org.a2aproject.sdk.grpc.GetExtendedAgentCardRequestOrBuilder;
import org.a2aproject.sdk.grpc.ListTaskPushNotificationConfigsRequest;
import org.a2aproject.sdk.grpc.ListTasksRequest;
import org.a2aproject.sdk.grpc.SendMessageRequest;
import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.AgentSkill;
import org.a2aproject.sdk.spec.Artifact;
import org.a2aproject.sdk.spec.AuthenticationInfo;
import org.a2aproject.sdk.spec.CancelTaskParams;
import org.a2aproject.sdk.spec.DataPart;
import org.a2aproject.sdk.spec.DeleteTaskPushNotificationConfigParams;
import org.a2aproject.sdk.spec.EventKind;
import org.a2aproject.sdk.spec.ExtensionSupportRequiredError;
import org.a2aproject.sdk.spec.FilePart;
import org.a2aproject.sdk.spec.FileWithBytes;
import org.a2aproject.sdk.spec.FileWithUri;
import org.a2aproject.sdk.spec.GetExtendedAgentCardParams;
import org.a2aproject.sdk.spec.GetTaskPushNotificationConfigParams;
import org.a2aproject.sdk.spec.HTTPAuthSecurityScheme;
import org.a2aproject.sdk.spec.ListTaskPushNotificationConfigsParams;
import org.a2aproject.sdk.spec.ListTaskPushNotificationConfigsResult;
import org.a2aproject.sdk.spec.ListTasksParams;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendConfiguration;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.Part;
import org.a2aproject.sdk.spec.SecurityRequirement;
import org.a2aproject.sdk.spec.StreamingEventKind;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskIdParams;
import org.a2aproject.sdk.spec.TaskPushNotificationConfig;
import org.a2aproject.sdk.spec.TaskQueryParams;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TextPart;
import org.a2aproject.sdk.spec.VersionNotSupportedError;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockserver.integration.ClientAndServer;
import org.mockserver.matchers.MatchType;
import org.mockserver.model.HttpRequest;
import org.mockserver.model.JsonBody;

public class RestTransportTest {

    private static final Logger LOGGER = Logger.getLogger(RestTransportTest.class.getName());
    private static final Throwable SENTINEL = new RuntimeException("not yet called");
    private ClientAndServer server;
    private static final AgentCard CARD = AgentCard.builder()
                .name("Hello World Agent")
                .description("Just a hello world agent")
                .supportedInterfaces(Collections.singletonList(new AgentInterface("HTTP+JSON", "http://localhost:4001")))
                .version("1.0.0")
                .documentationUrl("http://example.com/docs")
                .capabilities(AgentCapabilities.builder()
                        .streaming(true)
                        .pushNotifications(true)
                        .build())
                .defaultInputModes(Collections.singletonList("text"))
                .defaultOutputModes(Collections.singletonList("text"))
                .skills(Collections.singletonList(AgentSkill.builder()
                                .id("hello_world")
                                .name("Returns hello world")
                                .description("just returns hello world")
                                .tags(Collections.singletonList("hello world"))
                                .examples(List.of("hi", "hello world"))
                                .build()))
                .build();

    @BeforeEach
    public void setUp() throws IOException {
        server = new ClientAndServer(4001);
    }

    @AfterEach
    public void tearDown() {
        server.stop();
    }

    @Test
    public void configBuilderDisablesRedirectFollowingByDefault() {
        assertFalse(new RestTransportConfigBuilder().build().isFollowRedirects());
    }

    @Test
    public void configBuilderEnablesRedirectFollowing() {
        assertTrue(new RestTransportConfigBuilder().followRedirects(true).build().isFollowRedirects());
    }

    @Test
    public void configuredRedirectHeadersKeepRedirectsEnabled() throws Exception {
        server.when(request().withMethod("POST").withPath("/agent-a/tasks/task-1:cancel"))
                .respond(response().withStatusCode(307).withHeader("Location", "http://localhost:4001/agent-b"));
        server.when(request().withMethod("POST").withPath("/agent-b"))
                .respond(response().withStatusCode(200).withBody(CANCEL_TASK_TEST_RESPONSE));
        RestTransportConfig config = new RestTransportConfigBuilder()
                .followRedirects(true)
                .redirectAllowedHeaders(Set.of("x-custom-header"))
                .build();
        assertEquals(Set.of("x-custom-header"), config.getRedirectAllowedHeaders());
        try (RestTransport transport = new RestTransportProvider().create(config, CARD,
                new AgentInterface("HTTP+JSON", "http://localhost:4001/agent-a"))) {
            transport.cancelTask(new CancelTaskParams("task-1"),
                    new ClientCallContext(Map.of(), Map.of("X-Custom-Header", "value")));
        }
        assertEquals(1, server.retrieveRecordedRequests(request().withMethod("POST").withPath("/agent-b")).length);
    }

    @Test
    public void allowlistedHeadersKeepRedirectsEnabled() throws Exception {
        server.when(request().withMethod("POST").withPath("/agent-a/tasks/task-1:cancel"))
                .respond(response().withStatusCode(307).withHeader("Location", "http://localhost:4001/agent-b"));
        server.when(request().withMethod("POST").withPath("/agent-b"))
                .respond(response().withStatusCode(200).withBody(CANCEL_TASK_TEST_RESPONSE));
        try (RestTransport transport = new RestTransport(null, CARD,
                new AgentInterface("HTTP+JSON", "http://localhost:4001/agent-a"), null, true)) {
            transport.cancelTask(new CancelTaskParams("task-1"),
                    new ClientCallContext(Map.of(), Map.of("X-Request-Id", "request-1")));
        }
        assertEquals(1, server.retrieveRecordedRequests(request().withMethod("POST").withPath("/agent-b")).length);
    }

    @Test
    public void configuredAuthenticationDisablesRedirects() {
        server.when(request().withMethod("POST").withPath("/agent-a/tasks/task-1:cancel"))
                .respond(response().withStatusCode(307).withHeader("Location", "http://localhost:4001/agent-b"));
        AuthInterceptor auth = new AuthInterceptor((destination, scheme, context) -> null);

        try (RestTransport transport = new RestTransport(null, CARD,
                new AgentInterface("HTTP+JSON", "http://localhost:4001/agent-a"), List.of(auth), true)) {
            assertThrows(A2AClientException.class, () -> transport.cancelTask(new CancelTaskParams("task-1"), null));
        }
        assertEquals(0, server.retrieveRecordedRequests(request().withPath("/agent-b")).length);
    }

    @Test
    public void interceptorCredentialsDisableRedirectsAndWarnOnce() {
        ClientCallInterceptor credentials = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String methodName, Object payload, Map<String, String> headers,
                    @Nullable AgentCard agentCard, @Nullable ClientCallContext clientCallContext, @Nullable String tenant) {
                Map<String, String> updated = new HashMap<>(headers);
                updated.put("Authorization", "Bearer secret-token");
                return new PayloadAndHeaders(payload, updated);
            }
        };
        assertRedirectSuppressed(List.of(credentials), Map.of("X-Custom-Header", "private-value"),
                "Authorization, X-Custom-Header", "private-value", "secret-token");
    }

    @Test
    public void customHeaderDisablesRedirectsAndWarnsOnce() {
        assertRedirectSuppressed(null, Map.of("X-Custom-Header", "private-value"), "X-Custom-Header", "private-value");
    }

    private void assertRedirectSuppressed(@Nullable List<ClientCallInterceptor> interceptors, Map<String, String> headers,
            String blockingHeaders, String... hiddenValues) {
        server.when(request().withMethod("POST").withPath("/agent-a/tasks/task-1:cancel"))
                .respond(response().withStatusCode(307).withHeader("Location", "http://localhost:4001/agent-b"));
        RestTransport transport = new RestTransport(null, CARD,
                new AgentInterface("HTTP+JSON", "http://localhost:4001/agent-a"), interceptors, true);
        ClientCallContext context = new ClientCallContext(Map.of(), headers);
        Logger logger = Logger.getLogger(PostRedirectPolicy.class.getName());
        Level previousLevel = logger.getLevel();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        StreamHandler handler = new StreamHandler(output, new SimpleFormatter());
        logger.setLevel(Level.INFO);
        logger.addHandler(handler);
        try {
            A2AClientException failure = assertThrows(A2AClientException.class,
                    () -> transport.cancelTask(new CancelTaskParams("task-1"), context));
            assertTrue(failure.getMessage().endsWith(
                    "(redirect not followed because of request headers " + blockingHeaders + ")"), failure.getMessage());
            assertThrows(A2AClientException.class, () -> transport.cancelTask(new CancelTaskParams("task-1"), context));
            handler.flush();
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
            handler.close();
            transport.close();
        }

        String log = output.toString();
        assertEquals(1, log.lines()
                .filter(line -> line.contains("Requested POST redirects disabled by request headers " + blockingHeaders))
                .count());
        for (String hiddenValue : hiddenValues) {
            assertFalse(log.contains(hiddenValue));
        }
        assertEquals(0, server.retrieveRecordedRequests(request().withPath("/agent-b")).length);
    }

    private AgentCard authenticatedCard() {
        return AgentCard.builder(CARD)
                .securityRequirements(List.of(SecurityRequirement.builder().scheme("bearer", List.of()).build()))
                .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme(null, "bearer", "Bearer")))
                .build();
    }

    @Test
    public void customInterceptorReceivesCredentialDestination() throws Exception {
        String endpoint = "http://localhost:4001/agent";
        AtomicReference<String> observed = new AtomicReference<String>();
        ClientCallInterceptor interceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String method, Object payload, Map<String, String> headers,
                    AgentCard card, ClientCallContext context, String tenant) {
                throw new AssertionError("destination-aware overload must be used");
            }

            @Override
            public PayloadAndHeaders intercept(String destination, String method, Object payload,
                    Map<String, String> headers, AgentCard card, ClientCallContext context, String tenant) {
                observed.set(destination);
                return new PayloadAndHeaders(payload, headers);
            }
        };
        server.when(request().withMethod("POST").withPath("/agent/tenant-a/tasks/task-1:cancel"))
                .respond(response().withStatusCode(200).withBody(CANCEL_TASK_TEST_RESPONSE));
        RestTransport transport = new RestTransport(null, CARD, new AgentInterface("HTTP+JSON", endpoint, "tenant-a"),
                List.of(interceptor));
        transport.cancelTask(new CancelTaskParams("task-1"), null);
        assertEquals(endpoint, observed.get());
    }

    @Test
    public void credentialsUseTheEffectiveTenant() throws Exception {
        String endpoint = "http://localhost:4001/agent";
        InMemoryContextCredentialService credentials = new InMemoryContextCredentialService();
        credentials.setTenantCredential(endpoint, "tenant-a", "session", "bearer", "token-a");
        credentials.setTenantCredential(endpoint, "tenant-b", "session", "bearer", "token-b");
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", "session"), Map.of());
        HttpRequest tenantARequest = request().withMethod("POST").withPath("/agent/tenant-a/tasks/task-1:cancel");
        HttpRequest tenantBRequest = request().withMethod("POST").withPath("/agent/tenant-b/tasks/task-1:cancel");
        server.when(tenantARequest).respond(response().withStatusCode(200).withBody(CANCEL_TASK_TEST_RESPONSE));
        server.when(tenantBRequest).respond(response().withStatusCode(200).withBody(CANCEL_TASK_TEST_RESPONSE));
        RestTransport transport = new RestTransport(null, authenticatedCard(), new AgentInterface("HTTP+JSON", endpoint, "tenant-a",
                AgentInterface.CURRENT_PROTOCOL_VERSION), List.of(new AuthInterceptor(credentials)));

        transport.cancelTask(new CancelTaskParams("task-1"), context);
        transport.cancelTask(new CancelTaskParams("task-1", "tenant-b", Map.of()), context);

        assertEquals("Bearer token-a", server.retrieveRecordedRequests(tenantARequest)[0].getFirstHeader("Authorization"));
        assertEquals("Bearer token-b", server.retrieveRecordedRequests(tenantBRequest)[0].getFirstHeader("Authorization"));
    }

    @Test
    public void cancelTaskUsesInterceptedIdWithRoutedTenantCredentials() throws Exception {
        String endpoint = "http://localhost:4001";
        InMemoryContextCredentialService credentials = new InMemoryContextCredentialService();
        credentials.setTenantCredential(endpoint, "routed", "session", "bearer", "tenant-token");
        ClientRoutingInterceptor router = new ClientRoutingInterceptor() {
            @Override
            public String routeTenant(@Nullable String destination, String method, @Nullable String tenant,
                    @Nullable AgentCard card, @Nullable ClientCallContext context) {
                return "routed";
            }
        };
        ClientCallInterceptor interceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String method, Object payload, Map<String, String> headers,
                    @Nullable AgentCard card, @Nullable ClientCallContext context, @Nullable String tenant) {
                CancelTaskRequest.Builder request = (CancelTaskRequest.Builder) payload;
                return new PayloadAndHeaders(request.setId("replacement").build(), headers);
            }
        };
        HttpRequest expected = request().withMethod("POST").withPath("/routed/tasks/replacement:cancel");
        server.when(expected).respond(response().withStatusCode(200).withBody(CANCEL_TASK_TEST_RESPONSE));
        RestTransport transport = new RestTransport(null, authenticatedCard(), new AgentInterface("HTTP+JSON", endpoint),
                List.of(new AuthInterceptor(credentials), interceptor, router));

        transport.cancelTask(new CancelTaskParams("original"), new ClientCallContext(Map.of("sessionId", "session"), Map.of()));

        HttpRequest sent = server.retrieveRecordedRequests(expected)[0];
        assertEquals("Bearer tenant-token", sent.getFirstHeader("Authorization"));
        JsonObject body = JsonParser.parseString(sent.getBodyAsString()).getAsJsonObject();
        assertEquals("routed", body.get("tenant").getAsString());
        assertEquals("replacement", body.get("id").getAsString());
    }

    @Test
    public void credentialsUseNormalizedHostnameAndBasePath() throws Exception {
        String endpoint = "http://LOCALHOST.:4001/agent/";
        InMemoryContextCredentialService credentials = new InMemoryContextCredentialService();
        credentials.setCredential("http://localhost:4001/agent", "session", "bearer", "token");
        HttpRequest request = request().withMethod("POST").withPath("/agent/tasks/task-1:cancel");
        server.when(request).respond(response().withStatusCode(200).withBody(CANCEL_TASK_TEST_RESPONSE));
        RestTransport transport = new RestTransport(null, authenticatedCard(), new AgentInterface("HTTP+JSON", endpoint, null,
                AgentInterface.CURRENT_PROTOCOL_VERSION), List.of(new AuthInterceptor(credentials)));
        transport.cancelTask(new CancelTaskParams("task-1"), new ClientCallContext(Map.of("sessionId", "session"), Map.of()));
        assertEquals("Bearer token", server.retrieveRecordedRequests(request)[0].getFirstHeader("Authorization"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"../../other", "id?other", "id/other", ".."})
    public void rejectsUnsafeTaskIdsBeforeCredentialLookup(String id) {
        AtomicInteger lookups = new AtomicInteger();
        AuthInterceptor auth = new AuthInterceptor((destination, scheme, context) -> {
            lookups.incrementAndGet();
            return "secret";
        });
        RestTransport transport = new RestTransport(null, authenticatedCard(),
                new AgentInterface("HTTP+JSON", "http://localhost:4001"), List.of(auth));
        assertThrows(org.a2aproject.sdk.spec.InvalidParamsError.class,
                () -> transport.getTask(new TaskQueryParams(id, null, "tenant"), null));
        assertEquals(0, lookups.get());
    }

    @Test
    public void acceptsAtSignInTaskId() throws Exception {
        server.when(request().withMethod("GET").withPath("/tasks/job@east"))
                .respond(response().withStatusCode(200).withBody(GET_TASK_TEST_RESPONSE));
        var transport = new RestTransport(null, CARD, new AgentInterface("HTTP+JSON", "http://localhost:4001"), null);
        assertNotNull(transport.getTask(new TaskQueryParams("job@east"), null));
        assertEquals(1, server.retrieveRecordedRequests(request().withMethod("GET").withPath("/tasks/job@east")).length);
        server.when(request().withMethod("GET").withPath("/tasks/job@east/pushNotificationConfigs/config@east"))
                .respond(response().withStatusCode(200).withBody(GET_TASK_PUSH_NOTIFICATION_CONFIG_TEST_RESPONSE));
        assertNotNull(transport.getTaskPushNotificationConfiguration(
                new GetTaskPushNotificationConfigParams("job@east", "config@east"), null));
    }

    @Test
    public void rejectsTenantChangesBeforeSendingMessage() {
        ClientCallInterceptor interceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String methodName, Object payload, Map<String, String> headers,
                    AgentCard card, ClientCallContext context, @Nullable String tenant) {
                var request = (SendMessageRequest.Builder) payload;
                request.setTenant("tenant-b");
                return new PayloadAndHeaders(request, headers);
            }
        };
        var transport = new RestTransport(null, CARD,
                new AgentInterface("HTTP+JSON", "http://localhost:4001"), List.of(interceptor));
        var message = Message.builder().role(Message.Role.ROLE_USER)
                .parts(List.of(new TextPart("hello"))).messageId("message-1").build();
        var params = new MessageSendParams(message, null, null, "tenant-a");
        assertThrows(IllegalArgumentException.class, () -> transport.sendMessage(params, null));
        assertThrows(IllegalArgumentException.class,
                () -> transport.sendMessageStreaming(params, event -> {}, error -> {}, null));
        assertEquals(0, server.retrieveRecordedRequests(request().withMethod("POST")).length);
    }

    @Test
    public void testExtendedAgentCardUsesInterceptedTenant() throws Exception {
        var routingCalls = new AtomicInteger();
        ClientCallInterceptor interceptor = new ClientRoutingInterceptor() {
            @Override
            public String routeTenant(String destination, String methodName, String tenant, AgentCard agentCard,
                    ClientCallContext context) {
                assertEquals(1, routingCalls.incrementAndGet());
                assertEquals("original", tenant);
                return "intercepted";
            }
        };
        var extendedCardRequest = request().withMethod("GET").withPath("/intercepted/extendedAgentCard");
        server.when(extendedCardRequest).respond(response().withStatusCode(200).withBody(new Gson().toJson(CARD)));

        String endpoint = "http://localhost:4001";
        InMemoryContextCredentialService credentials = new InMemoryContextCredentialService();
        credentials.setTenantCredential(endpoint, "original", "session", "bearer", "original-token");
        credentials.setTenantCredential(endpoint, "intercepted", "session", "bearer", "intercepted-token");
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", "session"), Map.of());
        AgentInterface agentInterface = new AgentInterface("HTTP+JSON", endpoint);
        AtomicInteger signerCalls = new AtomicInteger();
        ClientCallInterceptor signer = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String methodName, Object payload, Map<String, String> headers,
                    AgentCard agentCard, ClientCallContext clientCallContext, String tenant) {
                assertEquals(1, signerCalls.incrementAndGet());
                HashMap<String,String> signed = new HashMap<>(headers);
                signed.put("X-Signed-Authorization", headers.get("Authorization"));
                return new PayloadAndHeaders(payload, signed);
            }
        };
        RestTransport client = new RestTransport(null, authenticatedCard(), agentInterface,
                List.of(new AuthInterceptor(credentials), interceptor, signer));

        assertEquals(CARD.name(), client.getExtendedAgentCard(new GetExtendedAgentCardParams("original"), context).name());
        assertEquals("Bearer intercepted-token",
                server.retrieveRecordedRequests(extendedCardRequest)[0].getFirstHeader("Authorization"));
        assertEquals("Bearer intercepted-token",
                server.retrieveRecordedRequests(extendedCardRequest)[0].getFirstHeader("X-Signed-Authorization"));
    }

    @Test
    public void testExtendedAgentCardInterceptorReceivesAbsentTenant() throws Exception {
        AtomicReference<String> capturedTenant = new AtomicReference<>();
        ClientCallInterceptor interceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String methodName, Object payload,
                    Map<String, String> headers, AgentCard agentCard,
                    ClientCallContext clientCallContext, @Nullable String tenant) {
                GetExtendedAgentCardRequestOrBuilder request =
                        (GetExtendedAgentCardRequestOrBuilder) payload;
                capturedTenant.set(request.getTenant());
                return new PayloadAndHeaders(payload, headers);
            }
        };
        server.when(request().withMethod("GET").withPath("/extendedAgentCard"))
                .respond(response().withStatusCode(200).withBody(new Gson().toJson(CARD)));

        AgentInterface agentInterface = new AgentInterface("HTTP+JSON", "http://localhost:4001");
        RestTransport client = new RestTransport(null, CARD, agentInterface, List.of(interceptor));
        client.getExtendedAgentCard(new GetExtendedAgentCardParams(null), null);
        assertEquals("", capturedTenant.get());
    }

    @Test
    public void testExtendedAgentCardRejectsUnrelatedInterceptorPayload() {
        ClientCallInterceptor interceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String methodName, Object payload,
                    Map<String, String> headers, AgentCard agentCard, ClientCallContext context, @Nullable String tenant) {
                return new PayloadAndHeaders("unexpected", headers);
            }
        };
        AgentInterface agentInterface = new AgentInterface("HTTP+JSON", "http://localhost:4001");
        RestTransport client = new RestTransport(null, CARD, agentInterface, List.of(interceptor));

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> client.getExtendedAgentCard(new GetExtendedAgentCardParams(null), null));
        assertEquals("Interceptor payload must be a protobuf request", exception.getMessage());
    }

    /**
     * Test of sendMessage method, of class JSONRestTransport.
     */
    @Test
    public void testSendMessage() throws Exception {
        Message message = Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(Collections.singletonList(new TextPart("tell me a joke")))
                .contextId("context-1234")
                .messageId("message-1234")
                .taskId("")
                .build();
        this.server.when(
                request()
                        .withMethod("POST")
                        .withPath("/message:send")
                        .withBody(JsonBody.json(SEND_MESSAGE_TEST_REQUEST, MatchType.ONLY_MATCHING_FIELDS))
        )
                .respond(
                        response()
                                .withStatusCode(200)
                                .withBody(SEND_MESSAGE_TEST_RESPONSE)
                );
        MessageSendParams messageSendParams = new MessageSendParams(message, null, null, "");
        ClientCallContext context = null;

        RestTransport instance = new RestTransport(CARD);
        EventKind result = instance.sendMessage(messageSendParams, context);
        assertEquals("task", result.kind());
        Task task = (Task) result;
        assertEquals("9b511af4-b27c-47fa-aecf-2a93c08a44f8", task.id());
        assertEquals("context-1234", task.contextId());
        assertEquals(TaskState.TASK_STATE_SUBMITTED, task.status().state());
        assertNull(task.status().message());
        assertNull(task.metadata());
        assertEquals(true, task.artifacts().isEmpty());
        assertEquals(1, task.history().size());
        Message history = task.history().get(0);
        assertEquals("message", history.kind());
        assertEquals(Message.Role.ROLE_USER, history.role());
        assertEquals("context-1234", history.contextId());
        assertEquals("message-1234", history.messageId());
        assertEquals("9b511af4-b27c-47fa-aecf-2a93c08a44f8", history.taskId());
        assertEquals(1, history.parts().size());
        assertTrue(history.parts().get(0) instanceof TextPart);
        assertEquals("tell me a joke", ((TextPart) history.parts().get(0)).text());
        assertNull(task.metadata());
        assertNull(history.referenceTaskIds());
    }

    @Test
    public void testSendMessageIgnoresUnknownResponseFields() throws Exception {
        Message message = Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(Collections.singletonList(new TextPart("tell me a joke")))
                .contextId("context-1234")
                .messageId("message-1234")
                .build();
        this.server.when(
                request()
                        .withMethod("POST")
                        .withPath("/message:send")
        )
                .respond(
                        response()
                                .withStatusCode(200)
                                .withBody("""
                                        {
                                          "task": {
                                            "id": "task-1234",
                                            "contextId": "context-1234",
                                            "status": {
                                              "state": "TASK_STATE_SUBMITTED"
                                            },
                                            "unknownTaskField": "ignored"
                                          },
                                          "unknownResponseField": 42
                                        }""")
                );
        MessageSendParams messageSendParams = new MessageSendParams(message, null, null, "");

        RestTransport instance = new RestTransport(CARD);
        Task task = (Task) instance.sendMessage(messageSendParams, null);
        assertEquals("task-1234", task.id());
        assertEquals(TaskState.TASK_STATE_SUBMITTED, task.status().state());
    }

    @Test
    public void testSendMessageRejectsUnrecognizedEnumValueInResponse() throws Exception {
        Message message = Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(Collections.singletonList(new TextPart("tell me a joke")))
                .contextId("context-1234")
                .messageId("message-1234")
                .build();
        this.server.when(
                request()
                        .withMethod("POST")
                        .withPath("/message:send")
        )
                .respond(
                        response()
                                .withStatusCode(200)
                                .withBody("""
                                        {
                                          "task": {
                                            "id": "task-1234",
                                            "contextId": "context-1234",
                                            "status": {
                                              "state": "NOT_A_TASK_STATE"
                                            },
                                            "unknownTaskField": "ignored"
                                          }
                                        }""")
                );
        MessageSendParams messageSendParams = new MessageSendParams(message, null, null, "");

        RestTransport instance = new RestTransport(CARD);
        A2AClientException exception = assertThrows(A2AClientException.class,
                () -> instance.sendMessage(messageSendParams, null));
        assertTrue(exception.getMessage().contains("NOT_A_TASK_STATE"), exception.getMessage());
    }

    /**
     * Test of cancelTask method, of class JSONRestTransport.
     */
    @Test
    public void testCancelTask() throws Exception {
        this.server.when(
                request()
                        .withMethod("POST")
                        .withPath("/tasks/de38c76d-d54c-436c-8b9f-4c2703648d64:cancel")
                        .withBody(JsonBody.json(CANCEL_TASK_TEST_REQUEST, MatchType.ONLY_MATCHING_FIELDS))
        )
                .respond(
                        response()
                                .withStatusCode(200)
                                .withBody(CANCEL_TASK_TEST_RESPONSE)
                );
        ClientCallContext context = null;
        RestTransport instance = new RestTransport(CARD);
        Task task = instance.cancelTask(new CancelTaskParams("de38c76d-d54c-436c-8b9f-4c2703648d64"), context);
        assertEquals("de38c76d-d54c-436c-8b9f-4c2703648d64", task.id());
        assertEquals(TaskState.TASK_STATE_CANCELED, task.status().state());
        assertNull(task.status().message());
        assertNotNull(task.metadata());
        assertTrue(task.metadata().isEmpty());
    }

    /**
     * Test of getTask method, of class JSONRestTransport.
     */
    @Test
    public void getTaskIncludesZeroHistoryLength() throws Exception {
        AtomicReference<Object> capturedPayload = new AtomicReference<>();
        AtomicReference<String> capturedTenant = new AtomicReference<>();
        ClientCallInterceptor capturingInterceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String methodName, Object payload,
                    java.util.Map<String, String> headers, AgentCard agentCard,
                    ClientCallContext clientCallContext, @Nullable String tenant) {
                capturedPayload.set(payload);
                capturedTenant.set(tenant);
                return new PayloadAndHeaders(payload, headers);
            }
        };
        this.server.when(
                request()
                        .withMethod("GET")
                        .withPath("/acme/tasks/de38c76d-d54c-436c-8b9f-4c2703648d64")
                        .withQueryStringParameter("historyLength", "0")
        ).respond(response().withStatusCode(200).withBody(GET_TASK_TEST_RESPONSE));

        AgentInterface agentInterface = new AgentInterface("HTTP+JSON", "http://localhost:4001");
        RestTransport instance = new RestTransport(null, CARD, agentInterface, List.of(capturingInterceptor));
        Task task = instance.getTask(new TaskQueryParams("de38c76d-d54c-436c-8b9f-4c2703648d64", 0, "acme"), null);
        assertEquals("de38c76d-d54c-436c-8b9f-4c2703648d64", task.id());
        org.a2aproject.sdk.grpc.GetTaskRequest proto =
                ((org.a2aproject.sdk.grpc.GetTaskRequest.Builder) capturedPayload.get()).build();
        assertTrue(proto.hasHistoryLength());
        assertEquals(0, proto.getHistoryLength());
        assertEquals("acme", capturedTenant.get());
    }

    @Test
    public void getTaskOmitsUnsetHistoryLength() throws Exception {
        var requestMatcher = request()
                .withMethod("GET")
                .withPath("/tasks/de38c76d-d54c-436c-8b9f-4c2703648d64");
        this.server.when(requestMatcher)
                .respond(response().withStatusCode(200).withBody(GET_TASK_TEST_RESPONSE));

        RestTransport instance = new RestTransport(CARD);
        instance.getTask(new TaskQueryParams("de38c76d-d54c-436c-8b9f-4c2703648d64"), null);

        var requests = this.server.retrieveRecordedRequests(requestMatcher);
        assertEquals(1, requests.length);
        assertTrue(requests[0].getQueryStringParameterList().isEmpty());
    }

    @Test
    public void testGetTask() throws Exception {
        this.server.when(
                request()
                        .withMethod("GET")
                        .withPath("/tasks/de38c76d-d54c-436c-8b9f-4c2703648d64")
                        .withQueryStringParameter("historyLength", "5")
        )
                .respond(
                        response()
                                .withStatusCode(200)
                                .withBody(GET_TASK_TEST_RESPONSE)
                );
        ClientCallContext context = null;
        TaskQueryParams request = new TaskQueryParams("de38c76d-d54c-436c-8b9f-4c2703648d64", 5);
        RestTransport instance = new RestTransport(CARD);
        Task task = instance.getTask(request, context);
        assertEquals("de38c76d-d54c-436c-8b9f-4c2703648d64", task.id());
        assertEquals(TaskState.TASK_STATE_COMPLETED, task.status().state());
        assertNull(task.status().message());
        assertNotNull(task.metadata());
        assertTrue(task.metadata().isEmpty());
        assertEquals(false, task.artifacts().isEmpty());
        assertEquals(1, task.artifacts().size());
        Artifact artifact = task.artifacts().get(0);
        assertEquals("artifact-1", artifact.artifactId());
        assertNull(artifact.name());
        assertEquals(false, artifact.parts().isEmpty());
        assertTrue(artifact.parts().get(0) instanceof TextPart);
        assertEquals("Why did the chicken cross the road? To get to the other side!", ((TextPart) artifact.parts().get(0)).text());
        assertEquals(1, task.history().size());
        Message history = task.history().get(0);
        assertEquals("message", history.kind());
        assertEquals(Message.Role.ROLE_USER, history.role());
        assertEquals("message-123", history.messageId());
        assertEquals(3, history.parts().size());
        assertTrue(history.parts().get(0) instanceof TextPart);
        assertEquals("tell me a joke", ((TextPart) history.parts().get(0)).text());
        assertTrue(history.parts().get(1) instanceof FilePart);
        FilePart part = (FilePart) history.parts().get(1);
        assertEquals("text/plain", part.file().mimeType());
        assertEquals("file:///path/to/file.txt", ((FileWithUri) part.file()).uri());
        part = (FilePart) history.parts().get(2);
        assertTrue(part instanceof FilePart);
        assertEquals("text/plain", part.file().mimeType());
        assertEquals("aGVsbG8=", ((FileWithBytes) part.file()).bytes());
        assertNull(history.metadata());
        assertNull(history.referenceTaskIds());
    }

    /**
     * Test of sendMessageStreaming method, of class JSONRestTransport.
     */
    @Test
    public void testSendMessageStreaming() throws Exception {
        HttpRequest streamingRequest = request().withMethod("POST").withPath("/tenant-b/message:stream");
        this.server.when(streamingRequest
                        .withBody(JsonBody.json(SEND_MESSAGE_STREAMING_TEST_REQUEST, MatchType.ONLY_MATCHING_FIELDS)))
                .respond(
                        response()
                                .withStatusCode(200)
                                .withHeader("Content-Type", "text/event-stream")
                                .withBody(SEND_MESSAGE_STREAMING_TEST_RESPONSE)
                );

        String endpoint = "http://localhost:4001";
        InMemoryContextCredentialService credentials = new InMemoryContextCredentialService();
        credentials.setTenantCredential(endpoint, "tenant-b", "session", "bearer", "token-b");
        ClientRoutingInterceptor router = new ClientRoutingInterceptor() {
            @Override
            public String routeTenant(String destination, String method, String tenant, AgentCard card,
                    ClientCallContext context) {
                assertEquals("tenant-a", tenant);
                return "tenant-b";
            }
        };
        RestTransport client = new RestTransport(null, authenticatedCard(), new AgentInterface("HTTP+JSON", endpoint, "tenant-a"),
                List.of(new AuthInterceptor(credentials), router));
        Message message = Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(Collections.singletonList(new TextPart("tell me some jokes")))
                .contextId("context-1234")
                .messageId("message-1234")
                .build();
        MessageSendConfiguration configuration = MessageSendConfiguration.builder()
                .acceptedOutputModes(List.of("text"))
                .returnImmediately(true)
                .build();
        MessageSendParams params = MessageSendParams.builder()
                .message(message)
                .configuration(configuration)
                .build();
        AtomicReference<StreamingEventKind> receivedEvent = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        Consumer<StreamingEventKind> eventHandler = event -> {
            receivedEvent.set(event);
            latch.countDown();
        };
        Consumer<Throwable> errorHandler = error -> {
        };
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", "session"), Map.of());
        client.sendMessageStreaming(params, eventHandler, errorHandler, context);

        boolean eventReceived = latch.await(10, TimeUnit.SECONDS);
        assertTrue(eventReceived);
        assertNotNull(receivedEvent.get());
        assertEquals("task", receivedEvent.get().kind());
        Task task = (Task) receivedEvent.get();
        assertEquals("2", task.id());
        HttpRequest received = server.retrieveRecordedRequests(streamingRequest)[0];
        assertEquals("Bearer token-b", received.getFirstHeader("Authorization"));
        assertEquals("tenant-b", JsonParser.parseString(received.getBodyAsString())
                .getAsJsonObject().get("tenant").getAsString());
    }

    /**
     * Test of CreateTaskPushNotificationConfiguration method, of class JSONRestTransport.
     */
    @Test
    public void testCreateTaskPushNotificationConfiguration() throws Exception {
        LOGGER.info("Testing CreateTaskPushNotificationConfiguration");
        this.server.when(
                request()
                        .withMethod("POST")
                        .withPath("/tenant/tasks/de38c76d-d54c-436c-8b9f-4c2703648d64/pushNotificationConfigs")
                        .withBody(JsonBody.json(SET_TASK_PUSH_NOTIFICATION_CONFIG_TEST_REQUEST, MatchType.ONLY_MATCHING_FIELDS))
        )
                .respond(
                        response()
                                .withStatusCode(200)
                                .withBody(SET_TASK_PUSH_NOTIFICATION_CONFIG_TEST_RESPONSE)
                );
        RestTransport client = new RestTransport(CARD);
        TaskPushNotificationConfig pushedConfig = TaskPushNotificationConfig.builder()
                .id("default-config-id")
                .taskId("de38c76d-d54c-436c-8b9f-4c2703648d64")
                .url("https://example.com/callback")
                .authentication(new AuthenticationInfo("jwt", null))
                .tenant("tenant")
                .build();
        TaskPushNotificationConfig taskPushNotificationConfig = client.createTaskPushNotificationConfiguration(pushedConfig, null);
        assertNotNull(taskPushNotificationConfig);
        assertEquals("https://example.com/callback", taskPushNotificationConfig.url());
        AuthenticationInfo authenticationInfo = taskPushNotificationConfig.authentication();
        assertEquals("jwt", authenticationInfo.scheme());
    }

    /**
     * Test of getTaskPushNotificationConfiguration method, of class JSONRestTransport.
     */
    @Test
    public void testGetTaskPushNotificationConfiguration() throws Exception {
        this.server.when(
                request()
                        .withMethod("GET")
                        .withPath("/tasks/de38c76d-d54c-436c-8b9f-4c2703648d64/pushNotificationConfigs/10")
        )
                .respond(
                        response()
                                .withStatusCode(200)
                                .withBody(GET_TASK_PUSH_NOTIFICATION_CONFIG_TEST_RESPONSE)
                );

        RestTransport client = new RestTransport(CARD);
        TaskPushNotificationConfig taskPushNotificationConfig = client.getTaskPushNotificationConfiguration(
                new GetTaskPushNotificationConfigParams("de38c76d-d54c-436c-8b9f-4c2703648d64", "10"), null);
        assertNotNull(taskPushNotificationConfig);
        assertEquals("https://example.com/callback", taskPushNotificationConfig.url());
        AuthenticationInfo authenticationInfo = taskPushNotificationConfig.authentication();
        assertEquals("jwt", authenticationInfo.scheme());
    }

    @Test
    public void testGetTaskPushNotificationConfigurationWithOmittedId() throws Exception {
        assertGetTaskPushNotificationConfigurationWithDefaultId(
                new GetTaskPushNotificationConfigParams("de38c76d-d54c-436c-8b9f-4c2703648d64"));
    }

    @Test
    public void testGetTaskPushNotificationConfigurationWithEmptyId() throws Exception {
        assertGetTaskPushNotificationConfigurationWithDefaultId(
                new GetTaskPushNotificationConfigParams("de38c76d-d54c-436c-8b9f-4c2703648d64", ""));
    }

    private void assertGetTaskPushNotificationConfigurationWithDefaultId(
            GetTaskPushNotificationConfigParams params) throws Exception {
        this.server.when(request()
                        .withMethod("GET")
                        .withPath("/tasks/de38c76d-d54c-436c-8b9f-4c2703648d64/pushNotificationConfigs/"))
                .respond(response()
                        .withStatusCode(200)
                        .withBody(GET_TASK_PUSH_NOTIFICATION_CONFIG_TEST_RESPONSE));

        RestTransport client = new RestTransport(CARD);
        TaskPushNotificationConfig config = client.getTaskPushNotificationConfiguration(params, null);

        assertEquals("https://example.com/callback", config.url());
    }

    /**
     * Test of listTaskPushNotificationConfigurations method, of class JSONRestTransport.
     */
    @Test
    public void testListTaskPushNotificationConfigurations() throws Exception {
        this.server.when(
                request()
                        .withMethod("GET")
                        .withPath("/tasks/de38c76d-d54c-436c-8b9f-4c2703648d64/pushNotificationConfigs")
        )
                .respond(
                        response()
                                .withStatusCode(200)
                                .withBody(LIST_TASK_PUSH_NOTIFICATION_CONFIG_TEST_RESPONSE)
                );

        RestTransport client = new RestTransport(CARD);
        ListTaskPushNotificationConfigsResult result = client.listTaskPushNotificationConfigurations(
                new ListTaskPushNotificationConfigsParams("de38c76d-d54c-436c-8b9f-4c2703648d64"), null);
        assertEquals(2, result.configs().size());
        TaskPushNotificationConfig config0 = result.configs().get(0);
        assertNotNull(config0);
        assertEquals("https://example.com/callback", config0.url());
        assertEquals("10", config0.id());
        AuthenticationInfo authenticationInfo = config0.authentication();
        assertEquals("jwt", authenticationInfo.scheme());
        assertEquals("", authenticationInfo.credentials());
        TaskPushNotificationConfig config1 = result.configs().get(1);
        assertNotNull(config1);
        assertEquals("https://test.com/callback", config1.url());
        assertEquals("5", config1.id());
        authenticationInfo = config1.authentication();
        assertNull(authenticationInfo);
    }

    /**
     * Test of deleteTaskPushNotificationConfigurations method, of class JSONRestTransport.
     */
    @Test
    public void testDeleteTaskPushNotificationConfigurations() throws Exception {
        LOGGER.info("Testing deleteTaskPushNotificationConfigurations");
        this.server.when(
                request()
                        .withMethod("DELETE")
                        .withPath("/tasks/de38c76d-d54c-436c-8b9f-4c2703648d64/pushNotificationConfigs/10")
        )
                .respond(
                        response()
                                .withStatusCode(200)
                );
        ClientCallContext context = null;
        RestTransport instance = new RestTransport(CARD);
        instance.deleteTaskPushNotificationConfigurations(new DeleteTaskPushNotificationConfigParams("de38c76d-d54c-436c-8b9f-4c2703648d64", "10"), context);
    }

    /**
     * Test of subscribe method, of class JSONRestTransport.
     */
    @Test
    public void testSubscribe() throws Exception {
        LOGGER.info("Testing subscribeToTask");

        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/tasks/task-1234:subscribe")
                )
                .respond(
                        response()
                                .withStatusCode(200)
                                .withHeader("Content-Type", "text/event-stream")
                                .withBody(TASK_RESUBSCRIPTION_REQUEST_TEST_RESPONSE)
                );

        RestTransport client = new RestTransport(CARD);
        TaskIdParams taskIdParams = new TaskIdParams("task-1234");

        AtomicReference<StreamingEventKind> receivedEvent = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        Consumer<StreamingEventKind> eventHandler = event -> {
            receivedEvent.set(event);
            latch.countDown();
        };
        Consumer<Throwable> errorHandler = error -> {};
        client.subscribeToTask(taskIdParams, eventHandler, errorHandler, null);

        boolean eventReceived = latch.await(10, TimeUnit.SECONDS);
        assertTrue(eventReceived);

        StreamingEventKind eventKind = receivedEvent.get();;
        assertNotNull(eventKind);
        assertInstanceOf(Task.class, eventKind);
        Task task = (Task) eventKind;
        assertEquals("2", task.id());
        assertEquals("context-1234", task.contextId());
        assertEquals(TaskState.TASK_STATE_COMPLETED, task.status().state());
        List<Artifact> artifacts = task.artifacts();
        assertEquals(1, artifacts.size());
        Artifact artifact = artifacts.get(0);
        assertEquals("artifact-1", artifact.artifactId());
        assertEquals("joke", artifact.name());
        Part<?> part = artifact.parts().get(0);
        assertTrue(part instanceof TextPart);
        assertEquals("Why did the chicken cross the road? To get to the other side!", ((TextPart) part).text());
    }

    /**
     * Test that the error handler is called with null on normal stream completion for sendMessageStreaming.
     */
    @Test
    public void testSendMessageStreamingCompletion() throws Exception {
        this.server.when(
                request()
                        .withMethod("POST")
                        .withPath("/message:stream")
                        .withBody(JsonBody.json(SEND_MESSAGE_STREAMING_TEST_REQUEST, MatchType.ONLY_MATCHING_FIELDS))
        )
                .respond(
                        response()
                                .withStatusCode(200)
                                .withHeader("Content-Type", "text/event-stream")
                                .withBody(SEND_MESSAGE_STREAMING_TEST_RESPONSE)
                );

        RestTransport client = new RestTransport(CARD);
        Message message = Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(Collections.singletonList(new TextPart("tell me some jokes")))
                .contextId("context-1234")
                .messageId("message-1234")
                .build();
        MessageSendConfiguration configuration = MessageSendConfiguration.builder()
                .acceptedOutputModes(List.of("text"))
                .returnImmediately(true)
                .build();
        MessageSendParams params = MessageSendParams.builder()
                .message(message)
                .configuration(configuration)
                .build();
        CountDownLatch eventLatch = new CountDownLatch(1);
        CountDownLatch completionLatch = new CountDownLatch(1);
        AtomicReference<Throwable> completionValue = new AtomicReference<>(SENTINEL);
        Consumer<StreamingEventKind> eventHandler = event -> eventLatch.countDown();
        Consumer<Throwable> errorHandler = error -> {
            completionValue.set(error);
            completionLatch.countDown();
        };
        client.sendMessageStreaming(params, eventHandler, errorHandler, null);

        assertTrue(eventLatch.await(10, TimeUnit.SECONDS), "Should receive streaming event");
        assertTrue(completionLatch.await(10, TimeUnit.SECONDS), "Error handler should be called on stream completion");
        assertNull(completionValue.get(), "Error handler should be called with null for successful completion");
    }

    /**
     * Test that the error handler is called with null on normal stream completion for subscribeToTask.
     */
    @Test
    public void testSubscribeToTaskCompletion() throws Exception {
        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/tasks/task-1234:subscribe")
                )
                .respond(
                        response()
                                .withStatusCode(200)
                                .withHeader("Content-Type", "text/event-stream")
                                .withBody(TASK_RESUBSCRIPTION_REQUEST_TEST_RESPONSE)
                );

        RestTransport client = new RestTransport(CARD);
        TaskIdParams taskIdParams = new TaskIdParams("task-1234");

        CountDownLatch eventLatch = new CountDownLatch(1);
        CountDownLatch completionLatch = new CountDownLatch(1);
        AtomicReference<Throwable> completionValue = new AtomicReference<>(SENTINEL);
        Consumer<StreamingEventKind> eventHandler = event -> eventLatch.countDown();
        Consumer<Throwable> errorHandler = error -> {
            completionValue.set(error);
            completionLatch.countDown();
        };
        client.subscribeToTask(taskIdParams, eventHandler, errorHandler, null);

        assertTrue(eventLatch.await(10, TimeUnit.SECONDS), "Should receive streaming event");
        assertTrue(completionLatch.await(10, TimeUnit.SECONDS), "Error handler should be called on stream completion");
        assertNull(completionValue.get(), "Error handler should be called with null for successful completion");
    }

    /**
     * Test that ExtensionSupportRequiredError is properly unmarshalled from REST error response.
     */
    @Test
    public void testExtensionSupportRequiredErrorUnmarshalling() throws Exception {
        LOGGER.info("Testing ExtensionSupportRequiredError unmarshalling");

        // Mock server returns HTTP 400 with ExtensionSupportRequiredError
        String errorResponseBody = """
                {
                    "error": "org.a2aproject.sdk.spec.ExtensionSupportRequiredError",
                    "message": "Extension required: https://example.com/test-extension"
                }
                """;

        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/message:send")
                )
                .respond(
                        response()
                                .withStatusCode(400)
                                .withHeader("Content-Type", "application/json")
                                .withBody(errorResponseBody)
                );

        RestTransport client = new RestTransport(CARD);
        Message message = Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(Collections.singletonList(new TextPart("test message")))
                .contextId("context-test")
                .messageId("message-test")
                .build();
        MessageSendParams params = new MessageSendParams(message, null, null, "");

        // Should throw A2AClientException with ExtensionSupportRequiredError as cause
        try {
            client.sendMessage(params, null);
            Assertions.fail("Expected A2AClientException to be thrown");
        } catch (A2AClientException e) {
            // Verify the cause is ExtensionSupportRequiredError
            assertInstanceOf(ExtensionSupportRequiredError.class, e.getCause());
            ExtensionSupportRequiredError extensionError = (ExtensionSupportRequiredError) e.getCause();
            assertTrue(extensionError.getMessage().contains("https://example.com/test-extension"));
        }
    }

    /**
     * Test that VersionNotSupportedError is properly unmarshalled from REST error response.
     */
    @Test
    public void testVersionNotSupportedErrorUnmarshalling() throws Exception {
        LOGGER.info("Testing VersionNotSupportedError unmarshalling");

        // Mock server returns HTTP 501 with VersionNotSupportedError
        String errorResponseBody = """
                {
                    "error": "org.a2aproject.sdk.spec.VersionNotSupportedError",
                    "message": "Protocol version 2.0 is not supported. This agent supports version 1.0"
                }
                """;

        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/message:send")
                )
                .respond(
                        response()
                                .withStatusCode(501)
                                .withHeader("Content-Type", "application/json")
                                .withBody(errorResponseBody)
                );

        RestTransport client = new RestTransport(CARD);
        Message message = Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(Collections.singletonList(new TextPart("test message")))
                .contextId("context-test")
                .messageId("message-test")
                .build();
        MessageSendParams params = new MessageSendParams(message, null, null, "");

        // Should throw A2AClientException with VersionNotSupportedError as cause
        try {
            client.sendMessage(params, null);
            Assertions.fail("Expected A2AClientException to be thrown");
        } catch (A2AClientException e) {
            // Verify the cause is VersionNotSupportedError
            assertInstanceOf(VersionNotSupportedError.class, e.getCause());
            VersionNotSupportedError versionError = (VersionNotSupportedError) e.getCause();
            assertTrue(versionError.getMessage().contains("2.0"));
            assertTrue(versionError.getMessage().contains("1.0"));
        }
    }

    /**
     * Test that VersionNotSupportedError is properly handled in streaming responses.
     */
    @Test
    public void testVersionNotSupportedErrorUnmarshallingStreaming() throws Exception {
        LOGGER.info("Testing VersionNotSupportedError unmarshalling in streaming");

        // Mock server returns HTTP 200 with error event in SSE stream
        String streamResponseBody = """
                data: {"kind":"error","error":"org.a2aproject.sdk.spec.VersionNotSupportedError","message":"Protocol version 2.0 is not supported. This agent supports version 1.0"}

                """;

        this.server.when(
                        request()
                                .withMethod("POST")
                                .withPath("/message:stream")
                )
                .respond(
                        response()
                                .withStatusCode(200)
                                .withHeader("Content-Type", "text/event-stream")
                                .withBody(streamResponseBody)
                );

        RestTransport client = new RestTransport(CARD);
        Message message = Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(Collections.singletonList(new TextPart("test message")))
                .contextId("context-test")
                .messageId("message-test")
                .build();
        MessageSendConfiguration configuration = MessageSendConfiguration.builder()
                .acceptedOutputModes(List.of("text"))
                .returnImmediately(true)
                .build();
        MessageSendParams params = MessageSendParams.builder()
                .message(message)
                .configuration(configuration)
                .build();

        AtomicReference<Throwable> receivedError = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        Consumer<StreamingEventKind> eventHandler = event -> {
            // Should not receive events, only error
        };
        Consumer<Throwable> errorHandler = error -> {
            receivedError.set(error);
            latch.countDown();
        };
        client.sendMessageStreaming(params, eventHandler, errorHandler, null);

        boolean errorReceived = latch.await(10, TimeUnit.SECONDS);
        assertTrue(errorReceived);
        assertNotNull(receivedError.get());
        assertInstanceOf(A2AClientException.class, receivedError.get());
        A2AClientException clientException = (A2AClientException) receivedError.get();
        assertInstanceOf(VersionNotSupportedError.class, clientException.getCause());
        VersionNotSupportedError versionError = (VersionNotSupportedError) clientException.getCause();
        assertTrue(versionError.getMessage().contains("2.0"));
        assertTrue(versionError.getMessage().contains("1.0"));
    }

    /**
     * Regression test for #1233: listTasks proto builder must set statusTimestampAfter so
     * interceptors (auth, tracing, etc.) see the complete request.
     */
    @Test
    public void testListTasksProtoBuilderIncludesStatusTimestampAfter() throws Exception {
        Instant cutoff = Instant.parse("2026-10-01T00:00:00Z");
        AtomicReference<Object> capturedPayload = new AtomicReference<>();

        ClientCallInterceptor capturingInterceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String methodName, Object payload,
                    Map<String, String> headers, AgentCard agentCard,
                    ClientCallContext clientCallContext, @Nullable String tenant) {
                capturedPayload.set(payload);
                return new PayloadAndHeaders(payload, headers);
            }
        };

        this.server.when(
                request().withMethod("GET").withPath("/tasks")
        ).respond(response().withStatusCode(200).withBody(LIST_TASKS_TEST_RESPONSE));

        AgentInterface agentInterface = new AgentInterface("HTTP+JSON", "http://localhost:4001");
        RestTransport client = new RestTransport(null, CARD, agentInterface, List.of(capturingInterceptor));

        ListTasksParams params = ListTasksParams.builder().statusTimestampAfter(cutoff).build();
        client.listTasks(params, null);

        assertNotNull(capturedPayload.get());
        ListTasksRequest proto =
                ((ListTasksRequest.Builder) capturedPayload.get()).build();
        assertTrue(proto.hasStatusTimestampAfter(), "proto builder must set statusTimestampAfter");
        assertEquals(cutoff.getEpochSecond(), proto.getStatusTimestampAfter().getSeconds());
        assertEquals(cutoff.getNano(), proto.getStatusTimestampAfter().getNanos());
    }

    /**
     * Regression test for #1233: listTaskPushNotificationConfigurations proto builder must set
     * pageSize and pageToken so interceptors see the complete request.
     */
    @Test
    public void testListTaskPushNotificationConfigurationsProtoBuilderIncludesPagination() throws Exception {
        AtomicReference<Object> capturedPayload = new AtomicReference<>();

        ClientCallInterceptor capturingInterceptor = new ClientCallInterceptor() {
            @Override
            public PayloadAndHeaders intercept(String methodName, Object payload,
                    Map<String, String> headers, AgentCard agentCard,
                    ClientCallContext clientCallContext, @Nullable String tenant) {
                capturedPayload.set(payload);
                return new PayloadAndHeaders(payload, headers);
            }
        };

        this.server.when(
                request().withMethod("GET")
                        .withPath("/tasks/de38c76d-d54c-436c-8b9f-4c2703648d64/pushNotificationConfigs")
        ).respond(response().withStatusCode(200).withBody(LIST_TASK_PUSH_NOTIFICATION_CONFIG_TEST_RESPONSE));

        AgentInterface agentInterface = new AgentInterface("HTTP+JSON", "http://localhost:4001");
        RestTransport client = new RestTransport(null, CARD, agentInterface, List.of(capturingInterceptor));

        ListTaskPushNotificationConfigsParams params = ListTaskPushNotificationConfigsParams.builder()
                .id("de38c76d-d54c-436c-8b9f-4c2703648d64")
                .pageSize(10)
                .pageToken("next-page-token")
                .build();
        client.listTaskPushNotificationConfigurations(params, null);

        assertNotNull(capturedPayload.get());
        ListTaskPushNotificationConfigsRequest proto =
                ((ListTaskPushNotificationConfigsRequest.Builder) capturedPayload.get()).build();
        assertEquals(10, proto.getPageSize(), "proto builder must set pageSize");
        assertEquals("next-page-token", proto.getPageToken(), "proto builder must set pageToken");
    }

    /**
     * Regression test for #1233: listTasks must include statusTimestampAfter in the query string.
     * The mock server only responds when the parameter is present; without the fix the mock will
     * not match and the client throws an exception, causing the assertion to fail.
     */
    @Test
    public void testListTasksIncludesStatusTimestampAfterQueryParam() throws Exception {
        Instant cutoff = Instant.parse("2026-10-01T00:00:00Z");
        this.server.when(
                request()
                        .withMethod("GET")
                        .withPath("/tasks")
                        .withQueryStringParameter("statusTimestampAfter", "2026-10-01T00:00:00Z")
        )
                .respond(
                        response()
                                .withStatusCode(200)
                                .withBody(LIST_TASKS_TEST_RESPONSE)
                );

        RestTransport client = new RestTransport(CARD);
        ListTasksParams params = ListTasksParams.builder()
                .statusTimestampAfter(cutoff)
                .build();

        var result = client.listTasks(params, null);
        assertEquals(1, result.tasks().size());
        assertEquals("de38c76d-d54c-436c-8b9f-4c2703648d64", result.tasks().get(0).id());
    }

    /**
     * Regression test for #1233: listTaskPushNotificationConfigurations must include pageSize and
     * pageToken in the query string. The mock server only responds when both parameters are present;
     * without the fix the mock will not match and the client throws an exception.
     */
    @Test
    public void testListTaskPushNotificationConfigurationsIncludesPaginationQueryParams() throws Exception {
        this.server.when(
                request()
                        .withMethod("GET")
                        .withPath("/tasks/de38c76d-d54c-436c-8b9f-4c2703648d64/pushNotificationConfigs")
                        .withQueryStringParameter("pageSize", "10")
                        .withQueryStringParameter("pageToken", "next-page-token")
        )
                .respond(
                        response()
                                .withStatusCode(200)
                                .withBody(LIST_TASK_PUSH_NOTIFICATION_CONFIG_TEST_RESPONSE)
                );

        RestTransport client = new RestTransport(CARD);
        ListTaskPushNotificationConfigsParams params = ListTaskPushNotificationConfigsParams.builder()
                .id("de38c76d-d54c-436c-8b9f-4c2703648d64")
                .pageSize(10)
                .pageToken("next-page-token")
                .build();

        ListTaskPushNotificationConfigsResult result = client.listTaskPushNotificationConfigurations(params, null);
        assertEquals(2, result.configs().size());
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
        server.when(request().withMethod("GET").withPath("/tasks"))
                .respond(response().withStatusCode(200).withBody(resultJson));

        var result = new RestTransport(CARD).listTasks(new ListTasksParams(), null);

        assertEquals(1, result.tasks().size());
        assertEquals(Collections.singletonMap("optional", null), result.tasks().get(0).metadata());
        assertEquals(Collections.singletonMap("optional", null), result.tasks().get(0).history().get(0).metadata());
        var part = assertInstanceOf(DataPart.class,
                result.tasks().get(0).history().get(0).parts().get(0));
        assertEquals(new Gson().fromJson(data, Object.class), part.data());
    }
}
