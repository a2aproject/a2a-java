package org.a2aproject.sdk.server.requesthandlers;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.a2aproject.sdk.server.ServerCallContext;
import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.a2aproject.sdk.server.agentexecution.RequestContext;
import org.a2aproject.sdk.server.events.EventQueue;
import org.a2aproject.sdk.server.events.EventQueueUtil;
import org.a2aproject.sdk.server.events.InMemoryQueueManager;
import org.a2aproject.sdk.server.events.MainEventBus;
import org.a2aproject.sdk.server.events.MainEventBusProcessor;
import org.a2aproject.sdk.server.events.MainEventBusProcessorCallback;
import org.a2aproject.sdk.server.tasks.AgentEmitter;
import org.a2aproject.sdk.server.tasks.InMemoryPushNotificationConfigStore;
import org.a2aproject.sdk.server.tasks.InMemoryTaskStore;
import org.a2aproject.sdk.server.tasks.PushNotificationSender;
import org.a2aproject.sdk.spec.A2AError;
import org.a2aproject.sdk.spec.Event;
import org.a2aproject.sdk.spec.EventKind;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendConfiguration;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.StreamingEventKind;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskArtifactUpdateEvent;
import org.a2aproject.sdk.spec.TaskIdParams;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatusUpdateEvent;
import org.a2aproject.sdk.spec.TextPart;
import org.a2aproject.sdk.spec.UnsupportedOperationError;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * SubscribeToTask reads the task from the store, checks that it is not terminal, and only then taps the task's event
 * queue. These tests stop the subscribe when it calls {@code QueueManager.tap}, let the agent publish, and give the
 * event bus up to {@link #WINDOW_MILLIS} to persist and distribute the event before the tap goes ahead. Where the read
 * and the tap are not serialised with the bus (the defect), the bus finishes inside the window. Where they are (a
 * fix that reads and taps under the bus's lock), the bus cannot run until the subscribe is done, the wait times out,
 * and the event follows the tap. A fix that taps before it reads meets the hook before its read. Every run must show
 * that the window was exercised ({@link #assertWindowExercised}): either the bus finished inside it, or, when the
 * wait ended, the agent had published and the bus thread ({@code MainEventBusProcessor}) was blocked on a lock held
 * by the subscribing thread, and the bus finished only after the tap returned. A late agent or a bus that is merely
 * slow fails the run instead of passing it. The assertions accept
 * every correct outcome: the event in the snapshot or on the stream; for a terminal state, a closed stream showing
 * the completion in the snapshot or on the stream, or a refusal of a subscribe that found the task terminal.
 */
public class SubscribeWindowTest {

    /** How long the held tap waits for the bus to finish the event published in the window. */
    static final long WINDOW_MILLIS = 3_000;

    private static final ServerCallContext NULL_CONTEXT = null;

    private static final MessageSendConfiguration RETURN_IMMEDIATELY = MessageSendConfiguration.builder()
        .returnImmediately(true)
        .acceptedOutputModes(List.of())
        .build();

    /**
     * At the next {@code tap}: counts {@link #reached} down, then waits up to {@link #WINDOW_MILLIS} for {@link
     * #processed} (counted down by the bus callback), recording whether the bus finished inside the window, whether
     * the agent had published by the end of the wait ({@link #published}), and when the tap returned.
     */
    static final class WindowQueueManager extends InMemoryQueueManager {
        volatile boolean armed;
        final CountDownLatch reached = new CountDownLatch(1);
        final CountDownLatch published = new CountDownLatch(1);
        final CountDownLatch processed = new CountDownLatch(1);
        volatile boolean processedInWindow;
        volatile boolean publishedInWindow;
        volatile boolean busBlockedOnSubscriber;
        volatile String busStateAtTimeout = "-";
        volatile long tapReturnedNanos;
        volatile long processedNanos;

        WindowQueueManager(InMemoryTaskStore store, MainEventBus bus) {
            super(store, bus);
        }

        /** Whether the bus thread is blocked on a lock (monitor or synchronizer) owned by the calling thread. */
        private void inspectBus() {
            long me = Thread.currentThread().getId();
            for (ThreadInfo t : ManagementFactory.getThreadMXBean().dumpAllThreads(true, true)) {
                if ("MainEventBusProcessor".equals(t.getThreadName())) {
                    busStateAtTimeout = t.getThreadState() + " on " + t.getLockName() + " owned by " + t.getLockOwnerId();
                    busBlockedOnSubscriber = t.getLockOwnerId() == me;
                }
            }
        }

        @Override
        public EventQueue tap(String taskId) {
            if (armed) {
                armed = false;
                reached.countDown();
                try {
                    processedInWindow = processed.await(WINDOW_MILLIS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted in the window", e);
                }
                publishedInWindow = published.getCount() == 0;
                if (!processedInWindow) {
                    inspectBus();
                }
                EventQueue q = super.tap(taskId);
                tapReturnedNanos = System.nanoTime();
                return q;
            }
            return super.tap(taskId);
        }
    }

    interface AgentBody {
        void run(RequestContext context, AgentEmitter emitter) throws A2AError;
    }

    private volatile AgentBody agentBody;
    private InMemoryTaskStore taskStore;
    private WindowQueueManager queueManager;
    private MainEventBusProcessor processor;
    private DefaultRequestHandler handler;
    private final ExecutorService pool = Executors.newCachedThreadPool();

    @BeforeEach
    void init() {
        AgentExecutor executor = new AgentExecutor() {
            @Override
            public void execute(RequestContext context, AgentEmitter emitter) throws A2AError {
                agentBody.run(context, emitter);
            }

            @Override
            public void cancel(RequestContext context, AgentEmitter emitter) throws A2AError {
            }
        };
        taskStore = new InMemoryTaskStore();
        MainEventBus bus = new MainEventBus();
        queueManager = new WindowQueueManager(taskStore, bus);
        processor = new MainEventBusProcessor(bus, taskStore, PushNotificationSender.NOOP, queueManager);
        EventQueueUtil.start(processor);
        handler = DefaultRequestHandler.builder()
            .agentExecutor(executor)
            .taskStore(taskStore)
            .queueManager(queueManager)
            .pushConfigStore(new InMemoryPushNotificationConfigStore())
            .pushNotificationsEnabled(false)
            .mainEventBusProcessor(processor)
            .executor(pool)
            .eventConsumerExecutor(pool)
            .authorizationRequired(false)
            .build();
    }

    @AfterEach
    void cleanup() {
        queueManager.processed.countDown();
        EventQueueUtil.stop(processor);
        pool.shutdownNow();
    }

    /** Collects a subscribe stream. */
    static final class Collector implements Flow.Subscriber<StreamingEventKind> {
        final List<StreamingEventKind> items = new CopyOnWriteArrayList<>();
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<Throwable> error = new AtomicReference<>();

        @Override
        public void onSubscribe(Flow.Subscription s) {
            s.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(StreamingEventKind item) {
            items.add(item);
        }

        @Override
        public void onError(Throwable t) {
            error.set(t);
            done.countDown();
        }

        @Override
        public void onComplete() {
            done.countDown();
        }
    }

    private Task startWorkingTask(CountDownLatch working) throws Exception {
        Message message = Message.builder()
            .messageId("m-" + System.nanoTime())
            .role(Message.Role.ROLE_USER)
            .parts(new TextPart("go"))
            .build();
        EventKind kind = handler.onMessageSend(
            MessageSendParams.builder().message(message).configuration(RETURN_IMMEDIATELY).build(), NULL_CONTEXT);
        assertInstanceOf(Task.class, kind);
        Task task = (Task) kind;
        assertTrue(working.await(5, TimeUnit.SECONDS), "the agent did not start");
        long deadline = System.currentTimeMillis() + 5_000;
        while (System.currentTimeMillis() < deadline) {
            Task stored = taskStore.get(task.id());
            if (stored != null && stored.status().state() == TaskState.TASK_STATE_WORKING) {
                return stored;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("the task was not stored as WORKING");
    }

    /**
     * Subscribes on another thread, arms the hook, and lets the agent publish once the subscribe has reached {@code
     * tap}. Returns the subscribe's future: its publisher, or the refusal it threw.
     */
    private Future<Flow.Publisher<StreamingEventKind>> subscribeAndPublishInTheWindow(Task task, CountDownLatch publish)
            throws Exception {
        queueManager.armed = true;
        Future<Flow.Publisher<StreamingEventKind>> f = pool.submit(
            () -> handler.onSubscribeToTask(new TaskIdParams(task.id(), null), NULL_CONTEXT));
        awaitOrFail(queueManager.reached, "the subscribe did not reach tap");
        publish.countDown();
        return f;
    }

    /** Counts {@code processed} down when the bus has finished an event of {@code type}, or the task's final event. */
    private MainEventBusProcessorCallback countDownOn(Class<? extends Event> type, boolean onFinal) {
        return new MainEventBusProcessorCallback() {
            @Override
            public void onEventProcessed(String taskId, Event event) {
                if (type != null && type.isInstance(event)) {
                    processed();
                }
            }

            @Override
            public void onTaskFinalized(String taskId) {
                if (onFinal) {
                    processed();
                }
            }

            private void processed() {
                if (queueManager.processed.getCount() > 0) {
                    queueManager.processedNanos = System.nanoTime();
                }
                queueManager.processed.countDown();
            }
        };
    }

    /**
     * Fails unless the window was exercised: the bus finished the event inside it (no serialisation); or, when the
     * wait ended, the agent had published and the bus thread was blocked on a lock the subscribing thread held, and the
     * bus finished only after the tap returned (verified serialisation). Called after the event is known to have been
     * processed or its stream to have ended.
     */
    private void assertWindowExercised() {
        WindowQueueManager w = queueManager;
        if (w.processedInWindow) {
            return;
        }
        awaitOrFail(w.processed, "the bus did not finish the window's event after the tap");
        assertTrue(w.publishedInWindow, "window not exercised: the agent had not published when the "
            + WINDOW_MILLIS + " ms wait ended");
        assertTrue(w.busBlockedOnSubscriber, "window not exercised: the bus had not finished the event within "
            + WINDOW_MILLIS + " ms but was not blocked on a lock of the subscribing thread (" + w.busStateAtTimeout + ")");
        assertTrue(w.processedNanos - w.tapReturnedNanos > 0,
            "window not exercised: the bus finished the event before the tap returned, outside the wait");
    }

    /**
     * (a) An event published after the subscribe read the task and before it tapped the queue must reach the
     * subscriber, in the Task snapshot or on the stream (S:288's rationale, "This prevents a potential loss of
     * information").
     */
    @Test
    void eventPublishedBetweenReadAndTap_reachesSnapshotOrStream() throws Exception {
        CountDownLatch working = new CountDownLatch(1);
        CountDownLatch publishArtifact = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        agentBody = (context, emitter) -> {
            emitter.startWork();
            working.countDown();
            awaitOrFail(publishArtifact, "the agent was not told to publish");
            emitter.addArtifact(List.of(new TextPart("in the window")));
            queueManager.published.countDown();
            awaitOrFail(finish, "the agent was not told to finish");
            emitter.complete();
        };
        processor.setCallback(countDownOn(TaskArtifactUpdateEvent.class, false));
        Task task = startWorkingTask(working);
        Future<Flow.Publisher<StreamingEventKind>> f = subscribeAndPublishInTheWindow(task, publishArtifact);

        Collector c = new Collector();
        f.get(WINDOW_MILLIS + 5_000, TimeUnit.MILLISECONDS).subscribe(c);
        finish.countDown();
        assertTrue(c.done.await(5, TimeUnit.SECONDS), "the stream did not close after completion: " + c.items);
        assertNull(c.error.get());
        assertWindowExercised();

        Task snapshot = (Task) c.items.get(0);
        boolean inSnapshot = snapshot.artifacts() != null && !snapshot.artifacts().isEmpty();
        boolean onStream = c.items.stream().anyMatch(i -> i instanceof TaskArtifactUpdateEvent);
        assertTrue(inSnapshot || onStream, "the artifact published in the window (bus done inside the window: "
            + queueManager.processedInWindow + ") reached neither the snapshot nor the stream: " + c.items);
    }

    /**
     * (b) A task that reaches a terminal state after the subscribe read it (non-terminal) and before it tapped the
     * queue must still end the subscriber's stream (S:286, "The stream MUST terminate when the task reaches a terminal
     * state"). Correct outcomes: the stream closes and shows the completion in its snapshot or as an update; or the
     * subscribe is refused because it found the task terminal (S:282).
     */
    @Test
    void terminalStateBetweenReadAndTap_closesTheStream() throws Exception {
        CountDownLatch working = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        agentBody = (context, emitter) -> {
            emitter.startWork();
            working.countDown();
            awaitOrFail(finish, "the agent was not told to finish");
            emitter.complete();
            queueManager.published.countDown();
        };
        processor.setCallback(countDownOn(null, true));
        Task task = startWorkingTask(working);
        Future<Flow.Publisher<StreamingEventKind>> f = subscribeAndPublishInTheWindow(task, finish);

        Flow.Publisher<StreamingEventKind> publisher;
        try {
            publisher = f.get(WINDOW_MILLIS + 5_000, TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            assertInstanceOf(UnsupportedOperationError.class, e.getCause(),
                "a refused subscribe must be refused as terminal: " + e.getCause());
            assertWindowExercised();
            return;
        }
        Collector c = new Collector();
        publisher.subscribe(c);
        assertTrue(c.done.await(5, TimeUnit.SECONDS), "the subscriber's stream never closed after the task completed in"
            + " the window (bus done inside the window: " + queueManager.processedInWindow + "): " + c.items);
        assertNull(c.error.get());
        assertWindowExercised();
        boolean completedSnapshot = c.items.get(0) instanceof Task t
            && t.status().state() == TaskState.TASK_STATE_COMPLETED;
        boolean completedUpdate = c.items.stream().anyMatch(i -> i instanceof TaskStatusUpdateEvent u
            && u.status().state() == TaskState.TASK_STATE_COMPLETED);
        assertTrue(completedSnapshot || completedUpdate, "the completion is in neither the snapshot nor the stream: "
            + c.items);
    }

    private static void awaitOrFail(CountDownLatch l, String what) {
        try {
            if (!l.await(10, TimeUnit.SECONDS)) {
                fail(what + " within 10 s");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            fail("interrupted: " + what);
        }
    }
}
