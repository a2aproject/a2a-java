package org.a2aproject.sdk.client.transport.grpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import org.a2aproject.sdk.grpc.A2AServiceGrpc;
import org.a2aproject.sdk.grpc.SendMessageRequest;
import org.a2aproject.sdk.grpc.StreamResponse;
import org.a2aproject.sdk.grpc.SubscribeToTaskRequest;
import org.a2aproject.sdk.grpc.utils.ProtoUtils.ToProto;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.StreamingEventKind;
import org.a2aproject.sdk.spec.TaskIdParams;
import org.a2aproject.sdk.spec.TextPart;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Covers the {@link GrpcTransport#close()} contract: closing the transport cancels every streaming
 * call it still has open, reports that to each stream once as a cancellation, and leaves the
 * channel to its owner.
 */
@Timeout(10)
class GrpcTransportCloseTest {

    private static final AgentCard CARD = AgentCard.builder()
            .name("Test Agent")
            .description("Agent for gRPC transport tests")
            .version("1.0.0")
            .supportedInterfaces(List.of(new AgentInterface("GRPC", "http://localhost")))
            .capabilities(AgentCapabilities.builder().streaming(true).build())
            .defaultInputModes(List.of("text"))
            .defaultOutputModes(List.of("text"))
            .skills(List.of())
            .build();

    private final OpenStreamService service = new OpenStreamService();
    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void setUp() throws Exception {
        String serverName = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(serverName)
                .directExecutor()
                .addService(service)
                .build()
                .start();
        channel = InProcessChannelBuilder.forName(serverName).directExecutor().build();
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
    }

    @Test
    void closeCancelsAllActiveStreamsAndIsIdempotent() throws Exception {
        GrpcTransport transport = new GrpcTransport(channel, CARD);
        List<Throwable> streamTerminals = terminals();
        List<Throwable> subscriptionTerminals = terminals();
        sendStreaming(transport, event -> {}, streamTerminals::add);
        transport.subscribeToTask(new TaskIdParams("task"), event -> {}, subscriptionTerminals::add, null);
        assertEquals(2, service.streams.size());

        transport.close();
        transport.close();

        assertTrue(service.cancellations.tryAcquire(2, 5, TimeUnit.SECONDS),
                "close() must cancel each active call on the server");
        assertCancelledOnce(streamTerminals);
        assertCancelledOnce(subscriptionTerminals);
    }

    @Test
    void closeDoesNotCancelCompletedStreams() throws Exception {
        GrpcTransport transport = new GrpcTransport(channel, CARD);
        List<Throwable> terminals = terminals();
        sendStreaming(transport, event -> {}, terminals::add);
        service.streams.get(0).onCompleted();

        transport.close();

        assertEquals(Collections.singletonList(null), terminals,
                "close() must not signal a completed stream again");
        assertEquals(0, service.cancellations.availablePermits(), "a completed call must not be cancelled");
    }

    @Test
    void streamStartedAfterCloseIsCancelledWithoutReachingTheServer() throws Exception {
        GrpcTransport transport = new GrpcTransport(channel, CARD);
        transport.close();
        List<Throwable> terminals = terminals();

        sendStreaming(transport, event -> {}, terminals::add);

        assertCancelledOnce(terminals);
        assertTrue(service.streams.isEmpty(), "a closed transport must not start new calls");
    }

    @Test
    void closeDuringCallSetupCancelsTheLateStream() throws Exception {
        GrpcTransport transport = new GrpcTransport(channel, CARD);
        service.duringSetup = transport::close;
        List<Throwable> terminals = terminals();

        sendStreaming(transport, event -> {}, terminals::add);

        assertTrue(service.cancellations.tryAcquire(5, TimeUnit.SECONDS),
                "close() must not miss a call that is still being set up");
        assertCancelledOnce(terminals);
    }

    @Test
    void closeLeavesTheChannelUsableByAnotherTransport() throws Exception {
        GrpcTransport closed = new GrpcTransport(channel, CARD);
        GrpcTransport open = new GrpcTransport(channel, CARD);
        List<StreamingEventKind> events = new CopyOnWriteArrayList<>();
        List<Throwable> terminals = terminals();
        sendStreaming(closed, event -> {}, error -> {});
        sendStreaming(open, events::add, terminals::add);

        closed.close();

        assertTrue(service.cancellations.tryAcquire(5, TimeUnit.SECONDS));
        service.streams.get(1).onNext(StreamResponse.newBuilder().setMessage(ToProto.message(userMessage())).build());
        assertEquals(1, events.size(), "a transport sharing the channel must keep streaming");
        assertTrue(terminals.isEmpty());
        assertFalse(channel.isShutdown(), "close() must leave the channel to its owner");
    }

    @Test
    void throwingHandlersCloseEveryStream() throws Exception {
        GrpcTransport transport = new GrpcTransport(channel, CARD);
        sendStreaming(transport, event -> {}, error -> {
            throw new IllegalStateException("first handler");
        });
        sendStreaming(transport, event -> {}, error -> {
            throw new IllegalStateException("second handler");
        });

        IllegalStateException thrown = assertThrows(IllegalStateException.class, transport::close);

        assertTrue(service.cancellations.tryAcquire(2, 5, TimeUnit.SECONDS),
                "a throwing handler must not leave a call open");
        assertEquals(1, thrown.getSuppressed().length, "every handler failure must be reported");
    }

    @Test
    void sameExceptionInstanceIsNotSelfSuppressed() throws Exception {
        GrpcTransport transport = new GrpcTransport(channel, CARD);
        IllegalStateException shared = new IllegalStateException("shared");
        for (int i = 0; i < 3; i++) {
            sendStreaming(transport, event -> {}, error -> {
                throw shared;
            });
        }

        assertSame(shared, assertThrows(IllegalStateException.class, transport::close));

        assertTrue(service.cancellations.tryAcquire(3, 5, TimeUnit.SECONDS),
                "rethrowing one exception instance must not leave a call open");
    }

    @Test
    void signalsArrivingAfterCloseAreDropped() {
        GrpcStreamLifecycle streams = new GrpcStreamLifecycle();
        RecordingObserver observer = new RecordingObserver();
        AtomicReference<StreamObserver<String>> call = new AtomicReference<>();
        streams.start(observer, call::set);
        call.get().onNext("before close");

        streams.close();
        call.get().onNext("after close");
        call.get().onError(new IllegalStateException("late error"));
        call.get().onCompleted();

        assertEquals(List.of("before close"), observer.events);
        assertCancelledOnce(observer.terminals);
    }

    @Test
    void callThatFailsToStartIsNotTracked() {
        GrpcStreamLifecycle streams = new GrpcStreamLifecycle();
        RecordingObserver observer = new RecordingObserver();
        IllegalStateException failure = new IllegalStateException("cannot start");

        assertSame(failure, assertThrows(IllegalStateException.class, () -> streams.start(observer, call -> {
            throw failure;
        })));
        streams.close();

        assertTrue(observer.terminals.isEmpty(), "the caller already received the failure");
    }

    private static List<Throwable> terminals() {
        return Collections.synchronizedList(new ArrayList<>());
    }

    private static void assertCancelledOnce(List<Throwable> terminals) {
        assertEquals(1, terminals.size(), "close() must report the cancellation exactly once");
        assertInstanceOf(CancellationException.class, terminals.get(0));
    }

    private static void sendStreaming(GrpcTransport transport, Consumer<StreamingEventKind> eventConsumer,
            Consumer<Throwable> terminalConsumer) throws Exception {
        transport.sendMessageStreaming(MessageSendParams.builder().message(userMessage()).build(), eventConsumer,
                terminalConsumer, null);
    }

    private static Message userMessage() {
        return Message.builder().role(Message.Role.ROLE_USER).messageId("message")
                .parts(List.of(new TextPart("hello"))).build();
    }

    /** Keeps every streaming call open, as an agent waiting for input does, and counts the calls the client cancels. */
    private static final class OpenStreamService extends A2AServiceGrpc.A2AServiceImplBase {
        private final List<StreamObserver<StreamResponse>> streams = new CopyOnWriteArrayList<>();
        private final Semaphore cancellations = new Semaphore(0);
        private volatile Runnable duringSetup = () -> {};

        @Override
        public void sendStreamingMessage(SendMessageRequest request, StreamObserver<StreamResponse> responseObserver) {
            open(responseObserver);
        }

        @Override
        public void subscribeToTask(SubscribeToTaskRequest request, StreamObserver<StreamResponse> responseObserver) {
            open(responseObserver);
        }

        private void open(StreamObserver<StreamResponse> responseObserver) {
            ((ServerCallStreamObserver<StreamResponse>) responseObserver).setOnCancelHandler(cancellations::release);
            streams.add(responseObserver);
            duringSetup.run();
        }
    }

    private static final class RecordingObserver implements StreamObserver<String> {
        private final List<String> events = new ArrayList<>();
        private final List<Throwable> terminals = new ArrayList<>();

        @Override
        public void onNext(String value) {
            events.add(value);
        }

        @Override
        public void onError(Throwable error) {
            terminals.add(error);
        }

        @Override
        public void onCompleted() {
            terminals.add(null);
        }
    }
}
