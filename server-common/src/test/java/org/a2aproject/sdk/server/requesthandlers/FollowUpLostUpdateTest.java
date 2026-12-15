package org.a2aproject.sdk.server.requesthandlers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.a2aproject.sdk.server.agentexecution.RequestContext;
import org.a2aproject.sdk.server.events.EventQueueUtil;
import org.a2aproject.sdk.server.events.InMemoryQueueManager;
import org.a2aproject.sdk.server.events.MainEventBus;
import org.a2aproject.sdk.server.events.MainEventBusProcessor;
import org.a2aproject.sdk.server.events.MainEventBusProcessorCallback;
import org.a2aproject.sdk.server.tasks.AgentEmitter;
import org.a2aproject.sdk.server.tasks.InMemoryPushNotificationConfigStore;
import org.a2aproject.sdk.server.tasks.InMemoryTaskStore;
import org.a2aproject.sdk.server.tasks.PushNotificationSender;
import org.a2aproject.sdk.spec.Event;
import org.a2aproject.sdk.spec.EventKind;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendConfiguration;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskArtifactUpdateEvent;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatusUpdateEvent;
import org.a2aproject.sdk.spec.TextPart;
import org.a2aproject.sdk.spec.UnsupportedOperationError;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * A follow-up message must not write back a task state that the event bus has moved past (issue #1388).
 * <p>
 * Cases A and B hold the follow-up's first read until the agent's next event is persisted: a task that
 * completed in between refuses the message, and an artifact added in between is kept. Case C holds the
 * read that comes right before the follow-up's save, and checks that an event submitted meanwhile is
 * persisted after that save, not between the read and the save.
 * </p>
 */
@Timeout(45)
class FollowUpLostUpdateTest {
    private static final String ARTIFACT_ID = "execution-one-artifact";
    private static final String FOLLOW_UP_ID = "follow-up";
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final CountDownLatch workStarted = new CountDownLatch(1);
    private final CountDownLatch workPersisted = new CountDownLatch(1);
    private final CountDownLatch emitEvent = new CountDownLatch(1);
    private final CountDownLatch endTest = new CountDownLatch(1);
    private final CountDownLatch eventProcessed = new CountDownLatch(1);
    private final AtomicReference<Task> persistedEventSnapshot = new AtomicReference<>();
    private final AtomicBoolean followUpRejected = new AtomicBoolean();
    private final HookedStore store = new HookedStore();
    private MainEventBusProcessor processor;

    @AfterEach
    void cleanUp() throws InterruptedException {
        emitEvent.countDown();
        eventProcessed.countDown();
        endTest.countDown();
        store.releaseReread.countDown();
        pool.shutdownNow();
        if (processor != null) {
            EventQueueUtil.stop(processor);
        }
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS), "executor did not terminate");
    }

    @Test
    void caseA_followUpMustNotUndoCompleted() throws Exception {
        reproduce(true);
    }

    @Test
    void caseB_followUpMustNotDropPersistedArtifact() throws Exception {
        reproduce(false);
    }

    private void reproduce(boolean complete) throws Exception {
        MainEventBus bus = new MainEventBus();
        InMemoryQueueManager queues = new InMemoryQueueManager(store, bus);
        processor = new MainEventBusProcessor(bus, store, PushNotificationSender.NOOP, queues);
        processor.setCallback(new MainEventBusProcessorCallback() {
            @Override
            public void onEventProcessed(String taskId, Event event) {
                if (event instanceof TaskStatusUpdateEvent status) {
                    if (status.status().state() == TaskState.TASK_STATE_WORKING) {
                        workPersisted.countDown();
                    } else if (complete && status.status().state() == TaskState.TASK_STATE_COMPLETED) {
                        persistedEventSnapshot.set(store.peek(taskId));
                    }
                } else if (!complete && event instanceof TaskArtifactUpdateEvent artifact
                        && ARTIFACT_ID.equals(artifact.artifact().artifactId())) {
                    persistedEventSnapshot.set(store.peek(taskId));
                    eventProcessed.countDown();
                }
            }

            @Override
            public void onTaskFinalized(String taskId) {
                if (complete && persistedEventSnapshot.get() != null) {
                    eventProcessed.countDown();
                }
            }
        });
        EventQueueUtil.start(processor);
        DefaultRequestHandler handler = handler(queues, agent(complete));
        Future<EventKind> first = pool.submit(() -> handler.onMessageSend(params(message("first", null)), null));
        await(workStarted, "execution #1 started work");
        await(workPersisted, "WORKING persisted");
        Task initial = assertInstanceOf(Task.class, first.get(10, TimeUnit.SECONDS));
        assertEquals(TaskState.TASK_STATE_WORKING, store.peek(initial.id()).status().state());

        // No agent events remain in flight. Arm immediately before the follow-up on its pool thread.
        // With authorization disabled and no provider, enforceWrite returns without reading the store.
        Future<EventKind> followUp = pool.submit(() -> {
            store.arm(initial.id());
            return handler.onMessageSend(params(message(FOLLOW_UP_ID, initial)), null);
        });
        await(store.readDone, "follow-up authorizeTaskAccess read");
        assertTrue(store.wasArmed.get(), "hook was never armed");
        assertEquals(1, store.hits.get(), "hook must intercept exactly one get");
        assertEquals(DefaultRequestHandler.class.getName(), store.caller.getClassName());
        assertEquals("authorizeTaskAccess", store.caller.getMethodName(), "wrong taskStore.get intercepted");
        assertTrue(store.insideInitMessageSend, "hook must be in initMessageSend's authorization read");
        assertEquals(TaskState.TASK_STATE_WORKING, store.stale.status().state());
        emitEvent.countDown();
        await(eventProcessed, "execution #1 event persisted and processed");
        Task beforeOverwrite = persistedEventSnapshot.get();
        assertNotNull(beforeOverwrite, "bus callback did not capture persisted event");
        if (complete) {
            assertEquals(TaskState.TASK_STATE_COMPLETED, beforeOverwrite.status().state());
        } else {
            assertTrue(hasArtifact(beforeOverwrite), "artifact was never persisted");
        }

        Task observed = awaitFollowUp(initial.id(), followUp, complete);
        assertFalse(store.armed.get(), "hook did not fire");
        assertEquals(1, store.hits.get());
        if (complete) {
            assertEquals(TaskState.TASK_STATE_COMPLETED, observed.status().state(),
                    "case A: follow-up must preserve the bus-persisted terminal state");
            assertTrue(followUpRejected.get(), "case A: follow-up to a task that completed must be refused");
        } else {
            assertTrue(hasArtifact(observed),
                    "case B: follow-up must preserve the bus-persisted artifact");
            endTest.countDown();
            assertInstanceOf(Task.class, followUp.get(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void caseC_eventSubmittedDuringTheAppendIsPersistedAfterIt() throws Exception {
        MainEventBus bus = new MainEventBus();
        InMemoryQueueManager queues = new InMemoryQueueManager(store, bus);
        processor = new MainEventBusProcessor(bus, store, PushNotificationSender.NOOP, queues);
        CountDownLatch artifactPersisted = new CountDownLatch(1);
        processor.setCallback(new MainEventBusProcessorCallback() {
            @Override
            public void onEventProcessed(String taskId, Event event) {
                if (event instanceof TaskStatusUpdateEvent status
                        && status.status().state() == TaskState.TASK_STATE_WORKING) {
                    workPersisted.countDown();
                } else if (event instanceof TaskArtifactUpdateEvent artifact
                        && ARTIFACT_ID.equals(artifact.artifact().artifactId())) {
                    artifactPersisted.countDown();
                }
            }

            @Override
            public void onTaskFinalized(String taskId) {
            }
        });
        EventQueueUtil.start(processor);
        DefaultRequestHandler handler = handler(queues, agent(false));
        Future<EventKind> first = pool.submit(() -> handler.onMessageSend(params(message("first", null)), null));
        await(workStarted, "execution #1 started work");
        await(workPersisted, "WORKING persisted");
        Task initial = assertInstanceOf(Task.class, first.get(10, TimeUnit.SECONDS));

        Future<EventKind> followUp = pool.submit(() -> {
            store.armReread(initial.id());
            return handler.onMessageSend(params(message(FOLLOW_UP_ID, initial)), null);
        });
        await(store.rereadStarted, "follow-up read before its save");
        assertEquals("MainEventBusProcessor", store.rereadThread,
                "case C: the follow-up's read and save must run on the processor thread");
        emitEvent.countDown(); // execution #1 adds an artifact while the follow-up is between read and save
        assertFalse(artifactPersisted.await(500, TimeUnit.MILLISECONDS),
                "case C: an event was persisted between the follow-up's read and its save");
        store.releaseReread.countDown();
        await(artifactPersisted, "artifact persisted after the follow-up's save");

        Task stored = awaitFollowUp(initial.id(), followUp, false);
        assertTrue(hasArtifact(stored), "case C: artifact must be kept");
        endTest.countDown();
        assertInstanceOf(Task.class, followUp.get(10, TimeUnit.SECONDS));
    }

    private AgentExecutor agent(boolean complete) {
        AtomicInteger executions = new AtomicInteger();
        return new AgentExecutor() {
            @Override
            public void execute(RequestContext context, AgentEmitter emitter) {
                if (executions.incrementAndGet() == 1) {
                    emitter.startWork();
                    workStarted.countDown();
                    await(emitEvent, "release execution #1");
                    if (complete) {
                        emitter.complete();
                    } else {
                        emitter.addArtifact(List.of(new TextPart("persisted result")), ARTIFACT_ID, "result", null);
                        await(endTest, "end test for execution #1");
                    }
                } else {
                    // The follow-up produces no event that could repair or mask an overwrite until the
                    // test has checked the stored task.
                    await(endTest, "end test for execution #2");
                    emitter.complete();
                }
            }

            @Override
            public void cancel(RequestContext context, AgentEmitter emitter) {
                fail("cancel is not part of this reproduction");
            }
        };
    }

    private DefaultRequestHandler handler(InMemoryQueueManager queues, AgentExecutor agent) {
        return DefaultRequestHandler.builder()
                .agentExecutor(agent)
                .taskStore(store)
                .queueManager(queues)
                .pushConfigStore(new InMemoryPushNotificationConfigStore())
                .mainEventBusProcessor(processor)
                .executor(pool)
                .eventConsumerExecutor(pool)
                .authorizationRequired(false)
                .build();
    }

    private Task awaitFollowUp(String taskId, Future<EventKind> followUp, boolean allowRejection) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Task current = store.peek(taskId);
            if (current != null && current.history().stream().anyMatch(m -> FOLLOW_UP_ID.equals(m.messageId()))) {
                return current;
            }
            if (followUp.isDone()) {
                try {
                    followUp.get(1, TimeUnit.SECONDS);
                } catch (ExecutionException e) {
                    if (allowRejection && e.getCause() instanceof UnsupportedOperationError) {
                        followUpRejected.set(true);
                        return current;
                    }
                    throw e;
                }
            }
            // Poll only for observation; the race ordering is exclusively controlled by latches.
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
        }
        throw new AssertionError("follow-up was neither appended nor rejected within 10 seconds");
    }

    private static boolean hasArtifact(Task task) {
        return task.artifacts().stream().anyMatch(a -> ARTIFACT_ID.equals(a.artifactId()));
    }

    private static Message message(String id, @Nullable Task task) {
        return Message.builder().messageId(id).role(Message.Role.ROLE_USER)
                .parts(new TextPart(id))
                .taskId(task == null ? null : task.id())
                .contextId(task == null ? null : task.contextId()).build();
    }

    private static MessageSendParams params(Message message) {
        return MessageSendParams.builder().message(message)
                .configuration(MessageSendConfiguration.builder().returnImmediately(true).build()).build();
    }

    private static void await(CountDownLatch latch, String description) {
        try {
            assertTrue(latch.await(20, TimeUnit.SECONDS), "timed out: " + description);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            // Teardown releases the latch before interrupting the pool; that wait succeeded.
            if (latch.getCount() == 0) {
                return;
            }
            throw new AssertionError("interrupted: " + description, e);
        }
    }

    private final class HookedStore extends InMemoryTaskStore {
        private final AtomicBoolean armed = new AtomicBoolean();
        private final AtomicBoolean wasArmed = new AtomicBoolean();
        private final AtomicInteger hits = new AtomicInteger();
        private final CountDownLatch readDone = new CountDownLatch(1);
        private String target;
        private Task stale;
        private StackTraceElement caller;
        private boolean insideInitMessageSend;
        private final CountDownLatch rereadStarted = new CountDownLatch(1);
        private final CountDownLatch releaseReread = new CountDownLatch(1);
        private final AtomicBoolean rereadArmed = new AtomicBoolean();
        private volatile String rereadTarget;
        private volatile String rereadThread;

        /** Holds the follow-up's read in {@code DefaultRequestHandler.appendMessage}, right before its save. */
        void armReread(String taskId) {
            rereadTarget = taskId;
            rereadArmed.set(true);
        }

        void arm(String taskId) {
            target = taskId;
            wasArmed.set(true);
            armed.set(true);
        }

        @Override
        public @Nullable Task get(String taskId) {
            Task value = super.get(taskId);
            if (armed.get() && taskId.equals(target) && armed.compareAndSet(true, false)) {
                stale = value;
                StackTraceElement[] stack = Thread.currentThread().getStackTrace();
                caller = stack[2];
                insideInitMessageSend = java.util.Arrays.stream(stack).anyMatch(frame ->
                        frame.getClassName().equals(DefaultRequestHandler.class.getName())
                                && frame.getMethodName().equals("initMessageSend"));
                hits.incrementAndGet();
                readDone.countDown();
                await(eventProcessed, "bus callback before returning stale task");
            }
            if (rereadArmed.get() && taskId.equals(rereadTarget) && inAppendMessage()
                    && rereadArmed.compareAndSet(true, false)) {
                rereadThread = Thread.currentThread().getName();
                rereadStarted.countDown();
                await(releaseReread, "release the follow-up's read before its save");
            }
            return value;
        }

        private boolean inAppendMessage() {
            return java.util.Arrays.stream(Thread.currentThread().getStackTrace()).anyMatch(frame ->
                    frame.getClassName().equals(DefaultRequestHandler.class.getName())
                            && frame.getMethodName().contains("appendMessage"));
        }

        @Nullable Task peek(String taskId) {
            return super.get(taskId);
        }
    }
}
