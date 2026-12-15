package org.a2aproject.sdk.extras.opentelemetry.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.logs.Severity;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.logs.SdkLoggerProvider;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.logs.export.SimpleLogRecordProcessor;
import io.opentelemetry.sdk.testing.exporter.InMemoryLogRecordExporter;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.a2aproject.sdk.client.Client;
import org.a2aproject.sdk.client.transport.jsonrpc.JSONRPCTransport;
import org.a2aproject.sdk.client.transport.jsonrpc.JSONRPCTransportConfig;
import org.a2aproject.sdk.client.transport.jsonrpc.JSONRPCTransportConfigBuilder;
import org.a2aproject.sdk.client.transport.spi.ClientTransport;
import org.a2aproject.sdk.extras.opentelemetry.ProtocolLogEmitter;
import org.a2aproject.sdk.extras.opentelemetry.ProtocolPayloadFormatter;
import org.a2aproject.sdk.extras.opentelemetry.client.OpenTelemetryClientTransport;
import org.a2aproject.sdk.extras.opentelemetry.client.OpenTelemetryClientTransportWrapper;
import org.a2aproject.sdk.spec.A2AClientException;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.DataPart;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.StreamingEventKind;
import org.a2aproject.sdk.spec.TaskNotFoundError;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

class ProtocolLogExportTest {
    @Test
    void clientBuilderExportsNegotiatedProtocol() throws Exception {
        InMemoryLogRecordExporter exporter = InMemoryLogRecordExporter.create();
        try (SdkLoggerProvider logs = SdkLoggerProvider.builder()
                    .addLogRecordProcessor(SimpleLogRecordProcessor.create(exporter)).build();
             SdkTracerProvider traces = SdkTracerProvider.builder().build()) {
            OpenTelemetrySdk telemetry = OpenTelemetrySdk.builder()
                    .setLoggerProvider(logs).setTracerProvider(traces).build();
            AgentCard card = mock(AgentCard.class);
            when(card.supportedInterfaces()).thenReturn(List.of(new AgentInterface("JSONRPC", "http://localhost:9999")));
            JSONRPCTransportConfig config = new JSONRPCTransportConfigBuilder().build();
            config.setParameters(Map.of(
                    OpenTelemetryClientTransportWrapper.OTEL_TRACER_KEY, telemetry.getTracer("a2a-test"),
                    OpenTelemetryClientTransportWrapper.OTEL_LOGGER_KEY, telemetry.getLogsBridge().get("a2a-test")));

            Client.builder(card).withTransport(JSONRPCTransport.class, config).build();

            List<LogRecordData> records = exporter.getFinishedLogRecordItems();
            assertEquals(1, records.size());
            assertEquals("a2a.negotiation", records.get(0).getEventName());
            assertEquals("selected", records.get(0).getAttributes().get(AttributeKey.stringKey("a2a.event.kind")));
            assertEquals("JSONRPC", records.get(0).getAttributes().get(AttributeKey.stringKey("a2a.protocol.binding")));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @SuppressWarnings("unchecked")
    void exportsSanitizedStreamingLogsWithTraceContext(boolean fails) throws Exception {
        InMemoryLogRecordExporter exporter = InMemoryLogRecordExporter.create();
        InMemorySpanExporter spanExporter = InMemorySpanExporter.create();
        try (SdkLoggerProvider logs = SdkLoggerProvider.builder()
                    .addLogRecordProcessor(SimpleLogRecordProcessor.create(exporter)).build();
             SdkTracerProvider traces = SdkTracerProvider.builder()
                    .addSpanProcessor(SimpleSpanProcessor.create(spanExporter)).build()) {
            OpenTelemetrySdk telemetry = OpenTelemetrySdk.builder()
                    .setLoggerProvider(logs).setTracerProvider(traces).build();
            ClientTransport delegate = mock(ClientTransport.class);
            ProtocolLogEmitter emitter = new ProtocolLogEmitter(telemetry.getLogsBridge().get("a2a-test"),
                    new ProtocolPayloadFormatter(4096, value -> value));
            OpenTelemetryClientTransport client = new OpenTelemetryClientTransport(delegate, telemetry.getTracer("a2a-test"), null, emitter);
            Message message = Message.builder().messageId("id").role(Message.Role.ROLE_USER)
                    .parts(List.of(new DataPart(Map.of("api_key", "private-secret", "message", "hello")))).build();
            client.sendMessageStreaming(new MessageSendParams(message, null, null, ""), event -> {}, error -> {}, null);
            ArgumentCaptor<Consumer<StreamingEventKind>> events = ArgumentCaptor.forClass(Consumer.class);
            ArgumentCaptor<Consumer<Throwable>> terminal = ArgumentCaptor.forClass(Consumer.class);
            verify(delegate).sendMessageStreaming(any(), events.capture(), terminal.capture(), any());
            CompletableFuture.runAsync(() -> {
                events.getValue().accept(message);
                terminal.getValue().accept(fails ? new A2AClientException(new TaskNotFoundError()) : null);
            }).get();

            List<LogRecordData> records = exporter.getFinishedLogRecordItems();
            assertEquals(3, records.size());
            LogRecordData request = records.get(0);
            LogRecordData event = records.get(1);
            LogRecordData end = records.get(2);
            assertEquals("a2a.task.request", request.getEventName());
            assertEquals("a2a.task.event", event.getEventName());
            assertEquals(Severity.DEBUG, event.getSeverity());
            assertTrue(event.getSpanContext().isValid());
            assertNotEquals(request.getSpanContext().getTraceId(), event.getSpanContext().getTraceId());
            assertNotEquals(request.getSpanContext().getTraceId(), end.getSpanContext().getTraceId());
            for (LogRecordData callback : records.subList(1, 3)) {
                SpanData span = spanExporter.getFinishedSpanItems().stream()
                        .filter(s -> s.getSpanContext().equals(callback.getSpanContext()))
                        .findFirst().orElseThrow();
                assertFalse(span.getParentSpanContext().isValid());
                assertEquals(1, span.getLinks().size());
                assertEquals(request.getSpanContext(), span.getLinks().get(0).getSpanContext());
            }
            assertEquals("a2a.task.stream.end", end.getEventName());
            assertEquals(fails ? "error" : "complete", end.getAttributes().get(AttributeKey.stringKey("a2a.event.kind")));
            assertEquals(fails ? Severity.ERROR : Severity.DEBUG, end.getSeverity());
            AttributeKey<String> errorType = AttributeKey.stringKey("error.type");
            assertEquals(fails ? "-32001" : null, end.getAttributes().get(errorType));
            for (LogRecordData record : List.of(request, end)) {
                SpanData span = spanExporter.getFinishedSpanItems().stream()
                        .filter(s -> s.getSpanContext().equals(record.getSpanContext()))
                        .findFirst().orElseThrow();
                assertEquals(end.getAttributes().get(errorType), span.getAttributes().get(errorType));
            }
            assertNull(end.getBodyValue());
            assertEquals("inbound", event.getAttributes().get(AttributeKey.stringKey("a2a.log.direction")));
            assertFalse(event.getBody().asString().contains("private-secret"));
            assertTrue(event.getBody().asString().contains("[redacted]"));
        }
    }
}
