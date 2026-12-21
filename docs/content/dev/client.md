---
title: A2A Client Guide
description: Communicate with A2A-compliant agents using the A2A Java SDK client.
layout: page
---

# A2A Client

The A2A Java SDK provides a Java client for communicating with any A2A-compliant agent. Supports JSON-RPC 2.0, gRPC, and HTTP+JSON/REST transports.

## 1. Add the Client Dependency

```xml
<dependency>
    <groupId>org.a2aproject.sdk</groupId>
    <artifactId>a2a-java-sdk-client</artifactId>
    <!-- Use a released version from https://github.com/a2aproject/a2a-java/releases -->
    <version>$\{org.a2aproject.sdk.version}</version>
</dependency>
```

The client artifact includes the JSON-RPC transport by default. For gRPC or REST, add the corresponding transport:

```xml
<!-- gRPC transport -->
<dependency>
    <groupId>org.a2aproject.sdk</groupId>
    <artifactId>a2a-java-sdk-client-transport-grpc</artifactId>
    <version>$\{org.a2aproject.sdk.version}</version>
</dependency>

<!-- HTTP+JSON/REST transport -->
<dependency>
    <groupId>org.a2aproject.sdk</groupId>
    <artifactId>a2a-java-sdk-client-transport-rest</artifactId>
    <version>$\{org.a2aproject.sdk.version}</version>
</dependency>
```

## 2. Create a Client

```java
// Resolve the agent card from the server
AgentCard agentCard = A2ACardResolver.builder()
        .baseUrl("http://localhost:1234")
        .build()
        .getAgentCard();

// Configure accepted output modes
ClientConfig clientConfig = new ClientConfig.Builder()
        .setAcceptedOutputModes(List.of("text"))
        .build();

// Define event consumers
List<BiConsumer<ClientEvent, AgentCard>> consumers = List.of(
    (event, card) -> {
        if (event instanceof MessageEvent messageEvent) {
            // handle message
        } else if (event instanceof TaskEvent taskEvent) {
            // handle task
        } else if (event instanceof TaskUpdateEvent updateEvent) {
            // handle task update
        }
    }
);

// Build the client
Client client = Client
        .builder(agentCard)
        .clientConfig(clientConfig)
        .withTransport(JSONRPCTransport.class, new JSONRPCTransportConfig())
        .addConsumers(consumers)
        .streamingErrorHandler(error -> { /* handle errors */ })
        .build();
```

## 3. Send Messages

```java
// Send a text message (streaming used automatically if supported)
Message message = A2A.toUserMessage("tell me a joke");
client.sendMessage(message);

// Send with per-call custom consumers
client.sendMessage(message, customConsumers, customErrorHandler);

// Send with a call context
client.sendMessage(message, clientCallContext);
```

## Task Management

```java
// Get task state
Task task = client.getTask(new TaskQueryParams("task-1234"));
Task task = client.getTask(new TaskQueryParams("task-1234", 10)); // with history limit

// Cancel a task
Task cancelled = client.cancelTask(new CancelTaskParams("task-1234"));

// Subscribe to an ongoing task
client.subscribeToTask(new TaskIdParams("task-1234"));
client.subscribeToTask(taskIdParams, customConsumers, customErrorHandler);

// Retrieve the server agent card
AgentCard serverCard = client.getExtendedAgentCard();
```

If a client may disconnect, save the task ID from the original `TaskEvent`
(`taskEvent.getTask().id()`) in your application. After reconnecting, use that ID
with `subscribeToTask`. In A2A 1.0 the first event contains the current task
snapshot, followed by live updates. The protocol does not guarantee replay of
individual events missed during the disconnect. If the task has already reached a
terminal state, use `getTask` to retrieve its final state and artifacts. See
[Subscribe to Task in the A2A specification](https://a2a-protocol.org/v1.0.0/specification/#316-subscribe-to-task).

## Push Notifications

```java
// Set a push notification configuration
TaskPushNotificationConfig taskConfig = TaskPushNotificationConfig.builder()
        .id("config-4567")
        .taskId("task-1234")
        .url("https://example.com/callback")
        .authentication(new AuthenticationInfo("bearer", "my-token"))
        .build();

TaskPushNotificationConfig created = client.createTaskPushNotificationConfiguration(taskConfig);

// Get a specific configuration
TaskPushNotificationConfig config = client.getTaskPushNotificationConfiguration(
        new GetTaskPushNotificationConfigParams("task-1234", "config-4567"));

// List configurations
ListTaskPushNotificationConfigsResult result =
        client.listTaskPushNotificationConfigurations(
                new ListTaskPushNotificationConfigsParams("task-1234"));

// Delete a configuration
client.deleteTaskPushNotificationConfigurations(
        new DeleteTaskPushNotificationConfigParams("task-1234", "config-4567"));
```

## Transport Configuration

### Client Interceptor Payloads

**Migration:** `ClientCallInterceptor.intercept` now has a sixth parameter,
`@Nullable String tenant`, containing the tenant selected for the call. Update
custom interceptor implementations to accept it:

```java
@Override
public PayloadAndHeaders intercept(String methodName, Object payload,
        Map<String, String> headers, @Nullable AgentCard agentCard,
        @Nullable ClientCallContext context, @Nullable String tenant) {
    return new PayloadAndHeaders(payload, headers);
}
```

The built-in REST, JSON-RPC, and gRPC transports initially pass a protobuf
request builder. An earlier interceptor can return a built message, so an
interceptor used in a chain may receive either form. To select a different
tenant, implement `ClientRoutingInterceptor`; ordinary interceptors cannot
change the selected tenant.

Client call interceptors receive a non-null request payload and must return a
`PayloadAndHeaders` with a non-null payload. The `PayloadAndHeaders` constructor
throws `IllegalArgumentException` if the payload is null. Headers may still be
null, in which case they are treated as an empty map.

**Migration:** Existing interceptors that construct `PayloadAndHeaders` with a
null payload must pass through the received payload or provide a non-null
replacement of the appropriate request type. For an interceptor that only
changes headers, return the original payload:

```java
return new PayloadAndHeaders(payload, updatedHeaders);
```

For REST extended-agent-card calls, interceptors previously received a null
payload. They now receive a `GetExtendedAgentCardRequest.Builder` containing
the selected tenant, or an empty tenant string for an unscoped request. Use
`ClientRoutingInterceptor.routeTenant()` to choose the tenant before the REST URL
and credential lookup are determined.

### JSON-RPC with a Custom HTTP Client

```java
// Native redirects must remain disabled when using followRedirects(true), so the SDK can apply RedirectHeaderPolicy.
HttpClient jdkHttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .build();

Client client = Client
        .builder(agentCard)
        .withTransport(JSONRPCTransport.class,
                new JSONRPCTransportConfig(new JdkA2AHttpClient(jdkHttpClient)))
        .build();
```

With `followRedirects(true)`, a non-streaming POST carrying any header other than the A2A headers,
standard content negotiation headers such as `Accept` or `User-Agent`, or a W3C trace context header
still does not follow redirects. See
[HTTP Redirect Handling](security#http-redirect-handling).

### REST stream and HTTP client lifecycle

Closing a REST transport cancels its active SSE streams. Interrupted streams deliver a
`CancellationException` to the terminal callback. A stream that already completed normally
keeps its successful outcome. REST and JSON-RPC close the clients they own when those clients
implement `AutoCloseable`. The application or container manages injected and shared clients.
Configuration builders defer default HTTP client selection until the transport has validated
the endpoint. `getHttpClient()` returns the injected client, or `null` when the transport
selects a default client.

### Interceptor changes on the wire

REST serializes explicit query defaults such as `historyLength=0` on Get Task and
`includeArtifacts=false` on List Tasks. An interceptor can clear fields with protobuf
presence to omit them. For List Tasks, REST also omits empty `contextId` and `pageToken`
values and an unspecified `status`. Those protobuf fields have implicit defaults.

For v0.3 REST, the List Push Notification Configurations request provides the parent as
<code>tasks/&#123;id&#125;</code>. The transport appends `/pushNotificationConfigs` and sends an unpaginated list request.
Get and Delete Push Notification Configuration interceptors both receive the resource name
<code>tasks/&#123;id&#125;/pushNotificationConfigs/&#123;configId&#125;</code>.
These protobuf resource names contain the original IDs. Supply raw IDs when replacing
`name` or `parent` in an interceptor. The transport percent-encodes each ID when
constructing the HTTP path. For push configuration creation, the effective `parent`
sets the task in both the URL and the nested configuration name. An explicit
`configId` takes precedence over the ID in the nested name.

Both gRPC versions honor interceptor replacements that have the expected protobuf request type.

### Setting a Custom `Host` Header

The JDK-based `JdkA2AHttpClient` (the default) delegates to `java.net.http.HttpClient`,
which rejects an explicit `Host` header (`addHeader("Host", ...)`) with an
`IllegalArgumentException` unless the JVM is started with
`-Djdk.httpclient.allowRestrictedHeaders=host`. This is a JDK-wide restriction and
cannot be worked around per-client-instance.

If you need to send a custom `Host` header — for example, connecting directly to an
instance by IP while presenting the hostname a load balancer would normally supply —
either set that JVM property, or use the `VertxA2AHttpClient` from the
`a2a-java-sdk-http-client-vertx` extra, which does not build on `java.net.http.HttpClient`
and has no such restriction:

```java
// Both resources are closed separately because Client.close() does not close an injected
// A2AHttpClient. VertxA2AHttpClient's no-args constructor also owns the Vert.x instance.
try (VertxA2AHttpClient httpClient = new VertxA2AHttpClient()) {
    try (Client client = Client
            .builder(agentCard)
            .withTransport(JSONRPCTransport.class,
                    new JSONRPCTransportConfig(httpClient))
            .build()) {
        // use client...
    }
}
```

When the SDK manages credentials, the final `Host` must match the authority approved for the
endpoint. To use a different virtual host, configure an explicit `HttpTargetBinding` and add
`Host` to the request. See [HTTP credential destinations](security#credential-destinations-for-http-transports).

### REST with a Custom HTTP Client

```java
A2AHttpClient customHttpClient = ...

Client client = Client
        .builder(agentCard)
        .withTransport(RestTransport.class, new RestTransportConfig(customHttpClient))
        .build();
```

### gRPC

For authenticated calls, configure trusted channel bindings and destination-aware credentials as
described in the [security guide](security#credential-destinations-for-grpc). The example below
shows a channel factory without SDK-managed authentication.

```java
Function<String, Channel> channelFactory = agentUrl ->
        ManagedChannelBuilder.forTarget(agentUrl).build();

Client client = Client
        .builder(agentCard)
        .withTransport(GrpcTransport.class, new GrpcTransportConfig(channelFactory))
        .build();
```

### Multiple Transports

```java
Client client = Client
        .builder(agentCard)
        .withTransport(GrpcTransport.class, new GrpcTransportConfig(channelFactory))
        .withTransport(JSONRPCTransport.class, new JSONRPCTransportConfig())
        .withTransport(RestTransport.class, new RestTransportConfig())
        .build();
```

### Authentication

The SDK does not add credentials to requests by default. Add an `AuthInterceptor` to each transport
configuration that must authenticate. It reads the security requirements of the Agent Card, selects the
first alternative whose schemes it can satisfy, and adds a header for each scheme of that alternative.
A `CredentialService` checks the transport's destination and the scheme name from the Agent Card
before returning a credential. It returns `null` when no credential matches.

```java
String approvedDestination = HttpEndpoint.normalizeJsonRpc("https://agent.example/rpc");
CredentialService credentialService = (destination, schemeName, context) ->
        approvedDestination.equals(destination) && "bearerAuth".equals(schemeName)
                ? System.getenv("AGENT_TOKEN")
                : null;

Client client = Client
        .builder(agentCard)
        .withTransport(JSONRPCTransport.class, new JSONRPCTransportConfigBuilder()
                .addInterceptor(new AuthInterceptor(credentialService))
                .build())
        .build();
```

Choose the approved endpoint from application configuration. `InMemoryContextCredentialService`
scopes credentials by destination, tenant, session, and scheme, using the `sessionId` entry of the
`ClientCallContext` state. Use `setTenantCredential` for tenant-scoped calls. See
[Credential destinations for HTTP transports](security#credential-destinations-for-http-transports).

Use `AuthInterceptor.builder(credentialService)` to change the defaults:

- `mutualTlsConfigured(true)` declares that the transport presents a client certificate, so that mutual
  TLS schemes of the Agent Card are satisfied. The interceptor cannot see the TLS configuration of the
  transport, so by default it selects another alternative.
- `additionalApiKeyHeaders(...)` allows API keys in headers other than the default ones, such as
  `X-Custom-Key`. The built-in HTTP transports disable POST redirects when an authentication
  interceptor is configured.

```java
// An A2AHttpClient whose TLS context presents a client certificate
A2AHttpClient httpClient = ...

Client client = Client
        .builder(agentCard)
        .withTransport(JSONRPCTransport.class, new JSONRPCTransportConfigBuilder()
                .httpClient(httpClient)
                .addInterceptor(AuthInterceptor.builder(credentialService)
                        .mutualTlsConfigured(true)
                        .additionalApiKeyHeaders(Set.of("X-Custom-Key"))
                        .build())
                .build())
        .build();
```

`AuthInterceptor_v0_3` offers the same builder for v0.3 agents. See
[API Key Header Name Validation](security#api-key-header-name-validation) and
[Security Requirement Alternatives](security#security-requirement-alternatives).

### SSE Parser Configuration

The client uses a Server-Sent Events (SSE) parser for streaming responses. You can tune its limits via `SSEParserConfig` to handle agents that return large payloads (e.g., large artifacts or tool results):

| Parameter        | Description                                              | Default   |
|------------------|----------------------------------------------------------|-----------|
| `maxLineLength`  | Max bytes per raw SSE line (`0` = disabled)               | 1 MB      |
| `maxBufferLines` | Max `data:` lines per event block                        | 1 000     |
| `maxBufferChars` | Max total characters across all `data:` values per event | 1 MB      |

The defaults are suitable for most deployments. To override them, build a custom `SSEParserConfig` and pass it to the HTTP client.

> **Security note:** setting `maxLineLength` to `0` disables the per-line memory protection entirely. Without this limit, a malicious server sending a single unterminated line (no newline) can consume unbounded memory — `maxBufferChars` only limits accumulated `data:` field values _after_ lines have been decoded, not the raw line itself. Only disable the per-line check when you trust the remote agent or have other safeguards (e.g. a reverse proxy with its own line-length limit). Note that `maxLineLength` is enforced as a byte limit on raw UTF-8 data; for ASCII content (the common case) bytes and characters are equivalent.

```java
SSEParserConfig sseConfig = SSEParserConfig.builder()
        .maxLineLength(4 * 1024 * 1024)   // 4 MB per line
        .maxBufferChars(4 * 1024 * 1024)   // 4 MB per event
        .build();

// Pass to JdkA2AHttpClient, then to your transport config
JdkA2AHttpClient httpClient = JdkA2AHttpClient.withSseConfig(sseConfig);

Client client = Client
        .builder(agentCard)
        .withTransport(JSONRPCTransport.class, new JSONRPCTransportConfig(httpClient))
        .build();
```

## Observability (Optional)

Add distributed tracing and W3C Trace Context propagation to client calls with the [OpenTelemetry extras modules](extra/opentelemetry#client).

## Communicating with v0.3 Agents

See [Backward Compatibility](compatibility#client-communicating-with-v03-agents) for using `Client_v0_3` with older protocol agents.

## Examples

See [Examples](examples) for Hello World walkthroughs and sample applications.
