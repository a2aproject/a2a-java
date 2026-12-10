package org.a2aproject.sdk.compat03.client.transport.grpc;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import io.grpc.Context;
import io.grpc.stub.StreamObserver;
import org.jspecify.annotations.Nullable;

/**
 * Tracks a transport's active streaming calls and cancels them when the transport is closed.
 * Each call runs in its own cancellable {@link Context}, so cancelling that context makes gRPC
 * cancel the call, whether it has started or is still being set up.
 */
final class GrpcStreamLifecycle_v0_3 implements AutoCloseable {

    private final Set<ActiveStream<?>> activeStreams = new HashSet<>();
    private boolean closed;

    /**
     * Starts a streaming call, or reports cancellation without starting it if shutdown has begun.
     *
     * @param observer receives the events and the terminal signal of the call
     * @param call starts the call with the observer it is given
     * @param <T> the type of the streamed responses
     */
    <T> void start(StreamObserver<T> observer, Consumer<StreamObserver<T>> call) {
        ActiveStream<T> stream = new ActiveStream<>(observer);
        boolean shutdown;
        synchronized (activeStreams) {
            shutdown = closed;
            if (!shutdown) {
                activeStreams.add(stream);
            }
        }
        if (shutdown) {
            stream.cancel();
            return;
        }
        try {
            stream.context.run(() -> call.accept(stream));
        } catch (RuntimeException | Error e) {
            stream.release();
            throw e;
        }
    }

    /**
     * Cancels every active call. Each one receives a cancellation error through its observer
     * before its call is cancelled. Subsequent close calls have no effect.
     */
    @Override
    public void close() {
        List<ActiveStream<?>> streams;
        synchronized (activeStreams) {
            if (closed) {
                return;
            }
            closed = true;
            streams = new ArrayList<>(activeStreams);
            activeStreams.clear();
        }
        RuntimeException failure = null;
        for (ActiveStream<?> stream : streams) {
            try {
                stream.cancel();
            } catch (RuntimeException e) {
                failure = accumulate(failure, e);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    private static RuntimeException accumulate(@Nullable RuntimeException failure, RuntimeException next) {
        if (failure == null) {
            return next;
        }
        if (failure != next) {
            failure.addSuppressed(next);
        }
        return failure;
    }

    /** Forwards one call's signals to its observer until the call ends or the transport closes. */
    private final class ActiveStream<T> implements StreamObserver<T> {

        private final StreamObserver<T> observer;
        private final Context.CancellableContext context = Context.current().withCancellation();
        private final AtomicBoolean ended = new AtomicBoolean();

        ActiveStream(StreamObserver<T> observer) {
            this.observer = observer;
        }

        @Override
        public void onNext(T value) {
            if (!ended.get()) {
                observer.onNext(value);
            }
        }

        @Override
        public void onError(Throwable error) {
            if (ended.compareAndSet(false, true)) {
                release();
                observer.onError(error);
            }
        }

        @Override
        public void onCompleted() {
            if (ended.compareAndSet(false, true)) {
                release();
                observer.onCompleted();
            }
        }

        /** Reports cancellation to the observer, then cancels the call even if the observer throws. */
        void cancel() {
            if (!ended.compareAndSet(false, true)) {
                return;
            }
            CancellationException cancellation = new CancellationException("gRPC transport closed");
            try {
                observer.onError(cancellation);
            } finally {
                context.cancel(cancellation);
            }
        }

        /** Stops tracking the call and frees its context. */
        void release() {
            synchronized (activeStreams) {
                activeStreams.remove(this);
            }
            context.cancel(null);
        }
    }
}
