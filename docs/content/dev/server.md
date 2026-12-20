---
title: A2A Server Guide
description: Run your agentic Java application as an A2A server following the Agent2Agent Protocol.
layout: page
---

# A2A Server

The A2A Java SDK provides a Java server implementation of the [Agent2Agent (A2A) Protocol](https://a2a-protocol.org/). To run your agentic Java application as an A2A server, follow the steps below.

## Supported Transports

- JSON-RPC 2.0
- gRPC
- HTTP+JSON/REST

## 1. Add a Server Dependency

### JSON-RPC

```xml
<dependency>
    <groupId>org.a2aproject.sdk</groupId>
    <artifactId>a2a-java-sdk-reference-jsonrpc</artifactId>
    <!-- Use a released version from https://github.com/a2aproject/a2a-java/releases -->
    <version>$\{org.a2aproject.sdk.version}</version>
</dependency>
```

### gRPC

```xml
<dependency>
    <groupId>org.a2aproject.sdk</groupId>
    <artifactId>a2a-java-sdk-reference-grpc</artifactId>
    <version>$\{org.a2aproject.sdk.version}</version>
</dependency>
```

### HTTP+JSON/REST

```xml
<dependency>
    <groupId>org.a2aproject.sdk</groupId>
    <artifactId>a2a-java-sdk-reference-rest</artifactId>
    <version>$\{org.a2aproject.sdk.version}</version>
</dependency>
```

You can add more than one transport dependency to support multiple protocols simultaneously.

## 2. Define an Agent Card

The agent card tells clients what the agent can do. Two qualifiers control how the card is exposed:

- **`@PublicAgentCard`** — served at `/.well-known/agent-card.json` for public discovery. Use this when external clients need to find your agent.
- **`@ExtendedAgentCard`** — used for internal capability checks (transport validation, feature gates) and served via the `GetExtendedAgentCard` JSON-RPC method. Use this when you need to advertise additional capabilities that are not publicly visible.

`@PublicAgentCard` is optional — if omitted, the public endpoint returns HTTP 404 and the server falls back to `@ExtendedAgentCard` for internal capability checks. At least one of the two must be provided, or the server will fail to start with an error.

```java
@ApplicationScoped
public class WeatherAgentCardProducer {

    private static final String AGENT_URL = "http://localhost:10001";

    @Produces
    @PublicAgentCard
    public AgentCard agentCard() {
        return AgentCard.builder()
                .name("Weather Agent")
                .description("Helps with weather")
                .supportedInterfaces(List.of(
                        new AgentInterface(TransportProtocol.JSONRPC.asString(), AGENT_URL)))
                .version("1.0.0")
                .capabilities(AgentCapabilities.builder()
                        .streaming(true)
                        .pushNotifications(false)
                        .build())
                .defaultInputModes(Collections.singletonList("text"))
                .defaultOutputModes(Collections.singletonList("text"))
                .skills(Collections.singletonList(AgentSkill.builder()
                        .id("weather_search")
                        .name("Search weather")
                        .description("Helps with weather in cities or states")
                        .tags(Collections.singletonList("weather"))
                        .examples(List.of("weather in LA, CA"))
                        .build()))
                .build();
    }
}
```

## 3. Implement an Agent Executor

```java
@ApplicationScoped
public class WeatherAgentExecutorProducer {

    @Inject
    WeatherAgent weatherAgent;

    @Produces
    public AgentExecutor agentExecutor() {
        return new WeatherAgentExecutor(weatherAgent);
    }

    private static class WeatherAgentExecutor implements AgentExecutor {

        private final WeatherAgent weatherAgent;

        public WeatherAgentExecutor(WeatherAgent weatherAgent) {
            this.weatherAgent = weatherAgent;
        }

        @Override
        public void execute(RequestContext context, AgentEmitter agentEmitter) throws A2AError {
            if (context.getTask() == null) {
                agentEmitter.submit();
            }
            agentEmitter.startWork();

            String userMessage = extractTextFromMessage(context.getMessage());
            String response = weatherAgent.chat(userMessage);

            agentEmitter.addArtifact(List.of(new TextPart(response)));
            agentEmitter.complete();
        }

        @Override
        public void cancel(RequestContext context, AgentEmitter agentEmitter) throws A2AError {
            Task task = context.getTask();
            if (task == null) {
                agentEmitter.cancel();
                return;
            }
            if (task.status().state() == TaskState.TASK_STATE_CANCELED ||
                task.status().state() == TaskState.TASK_STATE_COMPLETED) {
                throw new TaskNotCancelableError();
            }
            agentEmitter.cancel();
        }

        private String extractTextFromMessage(Message message) {
            if (message == null) {
                return "";
            }
            StringBuilder textBuilder = new StringBuilder();
            for (Part<?> part : message.parts()) {
                if (part instanceof TextPart textPart) {
                    textBuilder.append(textPart.text());
                }
            }
            return textBuilder.toString();
        }
    }
}
```

### Activating Extensions

When the agent uses an extension the client requested, activate it in the call context:

```java
ServerCallContext callContext = context.getCallContext();
if (callContext.isExtensionRequested(EXTENSION_URI)) {
    callContext.activateExtension(EXTENSION_URI);
}
```

JSON-RPC and REST responses list the activated extensions in the `A2A-Extensions` header. A streaming response sends its headers with the first event, so activate extensions before emitting any event: later activations are not returned to the client.

## 4. Configuration

See [Configuration](configuration) for all config properties and tuning.

## 5. Task Authorization (Optional)

See [Task Authorization](authorization) for per-user access control.

## 6. Stream Lifecycle Hook (Optional)

The `TaskStreamLifecycleHook` lets you observe and control streaming connections for a task. You are notified when clients subscribe, unsubscribe, or when events are distributed, and you can close all active streams on demand via the `StreamCloseHandle`.

### Implementing a Hook

Create a CDI bean that implements `TaskStreamLifecycleHook` and overrides the default no-op:

```java
@ApplicationScoped
@Alternative
@Priority(1)
public class MyStreamHook implements TaskStreamLifecycleHook {

    @Override
    public void onSubscribe(String taskId, StreamCloseHandle handle) {
        // Called when a client subscribes to a task's event stream
    }

    @Override
    public void onUnsubscribe(String taskId, StreamCloseHandle handle) {
        // Called when a client disconnects
    }

    @Override
    public void onEvent(String taskId, Event event, StreamCloseHandle handle) {
        // Called after an event is persisted and distributed to all subscribers
    }
}
```

### StreamCloseHandle

Each callback receives a `StreamCloseHandle` with two methods:

- **`closeStreams()`** — Gracefully closes all active subscriber streams for the task. The agent executor continues running and the MainQueue stays alive (for non-finalized tasks), so new clients can resubscribe.
- **`getActiveSubscriberCount()`** — Returns the number of currently connected subscribers.

### Example: Close Streams at a Subscriber Threshold

```java
@ApplicationScoped
@Alternative
@Priority(1)
public class CloseStreamsHook implements TaskStreamLifecycleHook {

    private static final int MAX_SUBSCRIBERS = 3;

    @Override
    public void onSubscribe(String taskId, StreamCloseHandle handle) {
        if (handle.getActiveSubscriberCount() >= MAX_SUBSCRIBERS) {
            handle.closeStreams();
        }
    }

    @Override
    public void onUnsubscribe(String taskId, StreamCloseHandle handle) { }

    @Override
    public void onEvent(String taskId, Event event, StreamCloseHandle handle) { }
}
```

See the [`examples/stream-lifecycle`](https://github.com/a2aproject/a2a-java/tree/main/examples/stream-lifecycle) directory for a complete working example with server, client, and integration tests for all three transports.

## Multi-Tenancy (Optional)

Serve multiple tenants from a single server with per-tenant `AgentExecutor` and `AgentCard` beans. See [Multi-Tenancy](multi-tenancy) for setup and configuration.

## Observability (Optional)

Add distributed tracing to your server with the [OpenTelemetry extras module](extra/opentelemetry). It decorates the request handler to create spans for every A2A protocol method, with automatic error tracking and optional request/response extraction.

## Backward Compatibility with v0.3

See [Backward Compatibility](compatibility) for multi-version modules, version routing, and v0.3 client support.

## Server Integrations

- **Quarkus** — Reference implementations are Quarkus-based (JSON-RPC, gRPC, REST)
- **Jakarta EE** — [a2a-jakarta](https://github.com/wildfly-extras/a2a-jakarta) works with any Jakarta EE Web Profile runtime
- **Spring Boot** — [a2a-spring](https://github.com/soheilqalamkari/a2a-spring) provides Spring MVC JSON-RPC hosting for the official A2A Java SDK.

### Manual Wiring

For example, when wiring the server components as Spring beans, expose the event processor as a bean and pass it to the request handler. The handler starts the processor when it is constructed, including when the processor was created manually:

```java
@Configuration
class A2AServerConfiguration {

    @Bean
    MainEventBus mainEventBus() {
        return new MainEventBus();
    }

    @Bean
    MainEventBusProcessor mainEventBusProcessor(MainEventBus mainEventBus, TaskStore taskStore,
                                                PushNotificationSender pushSender, QueueManager queueManager) {
        return new MainEventBusProcessor(mainEventBus, taskStore, pushSender, queueManager);
    }

    @Bean(destroyMethod = "shutdown")
    ExecutorService a2aEventConsumerExecutor() {
        return Executors.newCachedThreadPool();
    }

    @Bean
    RequestHandler requestHandler(AgentExecutor agentExecutor, TaskStore taskStore,
                                  QueueManager queueManager, PushNotificationConfigStore pushConfigStore,
                                  MainEventBusProcessor mainEventBusProcessor,
                                  TaskAuthorizationProvider authorizationProvider,
                                  @Qualifier("a2aInternalExecutor") Executor executor,
                                  @Qualifier("a2aEventConsumerExecutor") Executor eventConsumerExecutor) {
        return DefaultRequestHandler.builder()
                .agentExecutor(agentExecutor)
                .taskStore(taskStore)
                .queueManager(queueManager)
                .pushConfigStore(pushConfigStore)
                .mainEventBusProcessor(mainEventBusProcessor)
                .authorizationProvider(authorizationProvider)
                .executor(executor)
                .eventConsumerExecutor(eventConsumerExecutor)
                .build();
    }
}
```

Register the remaining dependencies, including an `a2aInternalExecutor` bean and a `TaskAuthorizationProvider`, as Spring beans. Keep the cached event consumer executor separate from the agent executor: blocking event polling can exhaust a bounded pool under load.

Manually built handlers use blocking timeouts of 30 seconds for agent execution, 5 seconds for event consumption, and 1 second for TaskStore reconciliation. Override these with `agentCompletionTimeoutSeconds(int)`, `consumptionCompletionTimeoutSeconds(int)`, and `reconciliationTimeoutSeconds(int)` on the builder. The `a2a.blocking.*` configuration properties apply to CDI-managed handlers; manual wiring uses the builder methods.

See [CONTRIBUTING_INTEGRATIONS.md](https://github.com/a2aproject/a2a-java/blob/main/CONTRIBUTING_INTEGRATIONS.md) to submit your own integration.
