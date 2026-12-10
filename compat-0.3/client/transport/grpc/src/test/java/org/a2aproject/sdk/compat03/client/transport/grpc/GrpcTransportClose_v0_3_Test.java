package org.a2aproject.sdk.compat03.client.transport.grpc;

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
import org.a2aproject.sdk.compat03.grpc.A2AServiceGrpc;
import org.a2aproject.sdk.compat03.grpc.SendMessageRequest;
import org.a2aproject.sdk.compat03.grpc.StreamResponse;
import org.a2aproject.sdk.compat03.grpc.TaskSubscriptionRequest;
import org.a2aproject.sdk.compat03.grpc.utils.ProtoUtils_v0_3.ToProto;
import org.a2aproject.sdk.compat03.spec.AgentCapabilities_v0_3;
import org.a2aproject.sdk.compat03.spec.AgentCard_v0_3;
import org.a2aproject.sdk.compat03.spec.MessageSendParams_v0_3;
import org.a2aproject.sdk.compat03.spec.Message_v0_3;
import org.a2aproject.sdk.compat03.spec.StreamingEventKind_v0_3;
import org.a2aproject.sdk.compat03.spec.TaskIdParams_v0_3;
import org.a2aproject.sdk.compat03.spec.TextPart_v0_3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Covers the {@link GrpcTransport_v0_3#close()} contract: closing the transport cancels every streaming
 * call it still has open, reports that to each stream once as a cancellation, and leaves the
 * channel to its owner.
 */
@Timeout(10)
class GrpcTransportClose_v0_3_Test {

    private static final AgentCard_v0_3 CARD = new AgentCard_v0_3.Builder()
            .name("agent").description("agent").url("http://localhost").version("1")
            .capabilities(new AgentCapabilities_v0_3.Builder().streaming(true).build())
            .defaultInputModes(List.of("text")).defaultOutputModes(List.of("text")).skills(List.of()).build();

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
        GrpcTransport_v0_3 transport = new GrpcTransport_v0_3(channel, CARD);
        List<Throwable> streamTerminals = terminals();
        List<Throwable> subscriptionTerminals = terminals();
        sendStreaming(transport, event -> {}, streamTerminals::add);
        transport.resubscribe(new TaskIdParams_v0_3("task"), event -> {}, subscriptionTerminals::add, null);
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
        GrpcTransport_v0_3 transport = new GrpcTransport_v0_3(channel, CARD);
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
        GrpcTransport_v0_3 transport = new GrpcTransport_v0_3(channel, CARD);
        transport.close();
        List<Throwable> terminals = terminals();

        sendStreaming(transport, event -> {}, terminals::add);

        assertCancelledOnce(terminals);
        assertTrue(service.streams.isEmpty(), "a closed transport must not start new calls");
    }

    @Test
    void closeDuringCallSetupCancelsTheLateStream() throws Exception {
        GrpcTransport_v0_3 transport = new GrpcTransport_v0_3(channel, CARD);
        service.duringSetup = transport::close;
        List<Throwable> terminals = terminals();

        sendStreaming(transport, event -> {}, terminals::add);

        assertTrue(service.cancellations.tryAcquire(5, TimeUnit.SECONDS),
                "close() must not miss a call that is still being set up");
        assertCancelledOnce(terminals);
    }

    @Test
    void closeLeavesTheChannelUsableByAnotherTransport() throws Exception {
        GrpcTransport_v0_3 closed = new GrpcTransport_v0_3(channel, CARD);
        GrpcTransport_v0_3 open = new GrpcTransport_v0_3(channel, CARD);
        List<StreamingEventKind_v0_3> events = new CopyOnWriteArrayList<>();
        List<Throwable> terminals = terminals();
        sendStreaming(closed, event -> {}, error -> {});
        sendStreaming(open, events::add, terminals::add);

        closed.close();

        assertTrue(service.cancellations.tryAcquire(5, TimeUnit.SECONDS));
        service.streams.get(1).onNext(StreamResponse.newBuilder().setMsg(ToProto.message(userMessage())).build());
        assertEquals(1, events.size(), "a transport sharing the channel must keep streaming");
        assertTrue(terminals.isEmpty());
        assertFalse(channel.isShutdown(), "close() must leave the channel to its owner");
    }

    @Test
    void throwingHandlersCloseEveryStream() throws Exception {
        GrpcTransport_v0_3 transport = new GrpcTransport_v0_3(channel, CARD);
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
        GrpcTransport_v0_3 transport = new GrpcTransport_v0_3(channel, CARD);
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
        GrpcStreamLifecycle_v0_3 streams = new GrpcStreamLifecycle_v0_3();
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
        GrpcStreamLifecycle_v0_3 streams = new GrpcStreamLifecycle_v0_3();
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

    private static void sendStreaming(GrpcTransport_v0_3 transport, Consumer<StreamingEventKind_v0_3> eventConsumer,
            Consumer<Throwable> terminalConsumer) throws Exception {
        transport.sendMessageStreaming(new MessageSendParams_v0_3.Builder().message(userMessage()).build(),
                eventConsumer, terminalConsumer, null);
    }

    private static Message_v0_3 userMessage() {
        return new Message_v0_3.Builder().role(Message_v0_3.Role.USER).messageId("message")
                .parts(List.of(new TextPart_v0_3("hello"))).build();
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
        public void taskSubscription(TaskSubscriptionRequest request, StreamObserver<StreamResponse> responseObserver) {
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
