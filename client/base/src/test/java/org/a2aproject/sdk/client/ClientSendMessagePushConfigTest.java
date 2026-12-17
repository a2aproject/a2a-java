package org.a2aproject.sdk.client;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.Collections;
import java.util.List;

import org.a2aproject.sdk.client.config.ClientConfig;
import org.a2aproject.sdk.client.transport.jsonrpc.JSONRPCTransport;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.EventKind;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskPushNotificationConfig;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatus;
import org.a2aproject.sdk.spec.TextPart;
import org.a2aproject.sdk.spec.TransportProtocol;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

public class ClientSendMessagePushConfigTest {

    private static final AgentCard CARD = AgentCard.builder()
            .name("Push agent")
            .description("Agent for push config tests")
            .version("1.0.0")
            .capabilities(AgentCapabilities.builder().pushNotifications(true).build())
            .defaultInputModes(Collections.singletonList("text"))
            .defaultOutputModes(Collections.singletonList("text"))
            .skills(List.of())
            .supportedInterfaces(List.of(
                    new AgentInterface(TransportProtocol.JSONRPC.asString(), "http://localhost:9999")))
            .build();

    private static final Message MESSAGE = Message.builder()
            .messageId("push-config-message")
            .role(Message.Role.ROLE_USER)
            .parts(new TextPart("hello"))
            .build();

    private static final TaskPushNotificationConfig CLIENT_PUSH_CONFIG = TaskPushNotificationConfig.builder()
            .id("client-config")
            .url("https://example.com/client-webhook")
            .build();

    /** Records the request instead of sending it. */
    private static final class RecordingTransport extends JSONRPCTransport {
        private @Nullable MessageSendParams sent;

        RecordingTransport() {
            super("http://localhost:9999");
        }

        @Override
        public EventKind sendMessage(MessageSendParams request, @Nullable ClientCallContext context) {
            sent = request;
            return Task.builder()
                    .id("push-config-task")
                    .contextId("push-config-context")
                    .status(new TaskStatus(TaskState.TASK_STATE_COMPLETED))
                    .build();
        }
    }

    private static @Nullable TaskPushNotificationConfig sentPushConfig(
            @Nullable TaskPushNotificationConfig clientConfigPush, @Nullable TaskPushNotificationConfig argument)
            throws A2AClientException {
        ClientConfig.Builder config = new ClientConfig.Builder().setStreaming(false);
        if (clientConfigPush != null) {
            config.setTaskPushNotificationConfig(clientConfigPush);
        }
        RecordingTransport transport = new RecordingTransport();
        Client client = new Client(CARD, config.build(), transport, List.of(), null);

        client.sendMessage(MESSAGE, argument, null, null);

        return transport.sent.configuration().taskPushNotificationConfig();
    }

    @Test
    void nullUsesTheClientConfigPushConfig() throws A2AClientException {
        assertSame(CLIENT_PUSH_CONFIG, sentPushConfig(CLIENT_PUSH_CONFIG, null));
    }

    @Test
    void givenPushConfigReplacesTheClientConfigPushConfig() throws A2AClientException {
        TaskPushNotificationConfig callConfig = TaskPushNotificationConfig.builder()
                .id("call-config")
                .url("https://example.com/call-webhook")
                .build();

        assertSame(callConfig, sentPushConfig(CLIENT_PUSH_CONFIG, callConfig));
    }

    @Test
    void noPushNotificationConfigSendsNone() throws A2AClientException {
        assertNull(sentPushConfig(CLIENT_PUSH_CONFIG, Client.NO_PUSH_NOTIFICATION_CONFIG));
    }

    @Test
    void nullWithoutClientConfigPushConfigSendsNone() throws A2AClientException {
        assertNull(sentPushConfig(null, null));
    }
}
