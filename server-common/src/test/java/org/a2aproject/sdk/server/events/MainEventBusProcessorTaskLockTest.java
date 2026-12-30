package org.a2aproject.sdk.server.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import org.a2aproject.sdk.server.tasks.PushNotificationSender;
import org.a2aproject.sdk.server.tasks.TaskStore;
import org.a2aproject.sdk.spec.Event;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatus;
import org.junit.jupiter.api.Test;

/**
 * The subscribe lock of {@link MainEventBusProcessor} is per task (striped by task ID). While a subscriber to one
 * task holds it (its TaskStore read and queue tap), a subscriber to, and the events of, a task on another stripe are
 * not held up; a second subscriber to the same task, and that task's events, wait.
 */
class MainEventBusProcessorTaskLockTest {

    /** A task ID whose stripe differs from {@code taskA}'s; fails if none of the first 10,000 candidates has one. */
    private static String otherStripe(String taskA) {
        for (int i = 0; i < 10_000; i++) {
            String id = "task-" + i;
            if (MainEventBusProcessor.stripe(id) != MainEventBusProcessor.stripe(taskA)) {
                return id;
            }
        }
        throw new AssertionError("no task ID on another stripe than " + taskA + "'s");
    }

    /** Waits until {@code condition} holds, at most 10 s. */
    private static boolean await(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < end) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(10);
        }
        return false;
    }

    /** Whether {@code thread} is blocked on a monitor inside the given method of MainEventBusProcessor. */
    private static boolean blockedIn(Thread thread, String method) {
        if (thread.getState() != Thread.State.BLOCKED) {
            return false;
        }
        for (StackTraceElement f : thread.getStackTrace()) {
            if (f.getClassName().equals(MainEventBusProcessor.class.getName())
                    && f.getMethodName().equals(method)) {
                return true;
            }
        }
        return false;
    }

    /** Holds task A's stripe on another thread until {@code release} counts down; returns once it is held. */
    private static CompletableFuture<String> holdStripe(MainEventBusProcessor processor, String taskId,
                                                         CountDownLatch release) throws InterruptedException {
        CountDownLatch entered = new CountDownLatch(1);
        CompletableFuture<String> holder = CompletableFuture.supplyAsync(() ->
                processor.withEventProcessingPaused(taskId, () -> {
                    entered.countDown();
                    try {
                        release.await(30, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return taskId;
                }));
        assertTrue(entered.await(10, TimeUnit.SECONDS), "the holder never entered");
        return holder;
    }

    @Test
    void subscribeOnOneTask_doesNotBlockAnotherTasksSubscribe_butBlocksTheSameTask() throws Exception {
        MainEventBusProcessor processor = new MainEventBusProcessor();
        String taskA = "task-A";
        String taskB = otherStripe(taskA);
        assertNotEquals(MainEventBusProcessor.stripe(taskA), MainEventBusProcessor.stripe(taskB));
        CountDownLatch release = new CountDownLatch(1);
        try {
            CompletableFuture<String> holderA = holdStripe(processor, taskA, release);

            // Another task: proceeds while task A's lock is held.
            assertEquals("B", CompletableFuture.supplyAsync(() ->
                    processor.withEventProcessingPaused(taskB, () -> "B")).get(10, TimeUnit.SECONDS));

            // The same task: blocks on the monitor until the holder is done.
            CompletableFuture<String> secondA = new CompletableFuture<>();
            Thread second = new Thread(() -> secondA.complete(processor.withEventProcessingPaused(taskA, () -> "A2")));
            second.start();
            assertTrue(await(() -> second.getState() == Thread.State.BLOCKED), "the second subscriber never blocked");
            assertFalse(secondA.isDone());

            release.countDown();
            assertEquals(taskA, holderA.get(10, TimeUnit.SECONDS));
            assertEquals("A2", secondA.get(10, TimeUnit.SECONDS));
        } finally {
            release.countDown();
        }
    }

    @Test
    void eventsOfAnotherTask_areProcessed_whileATasksSubscribeHoldsItsLock() throws Exception {
        MainEventBus bus = new MainEventBus();
        InMemoryQueueManager queueManager = new InMemoryQueueManager(null, bus);
        MainEventBusProcessor processor = new MainEventBusProcessor(bus, mock(TaskStore.class),
                PushNotificationSender.NOOP, queueManager);
        String taskA = "task-A";
        String taskB = otherStripe(taskA);
        Map<String, CountDownLatch> processed = new ConcurrentHashMap<>();
        processed.put(taskA, new CountDownLatch(1));
        processed.put(taskB, new CountDownLatch(1));
        AtomicBoolean released = new AtomicBoolean();
        AtomicReference<Thread> processorThread = new AtomicReference<>();
        AtomicBoolean aBeforeRelease = new AtomicBoolean();
        processor.setCallback(new MainEventBusProcessorCallback() {
            @Override
            public void onEventProcessed(String taskId, Event event) {
                // The callback runs on this processor's thread.
                processorThread.compareAndSet(null, Thread.currentThread());
                if (taskId.equals(taskA) && !released.get()) {
                    aBeforeRelease.set(true);
                }
                processed.get(taskId).countDown();
            }

            @Override
            public void onTaskFinalized(String taskId) {
            }
        });
        EventQueueUtil.start(processor);
        EventQueue queueA = EventQueueUtil.getEventQueueBuilder(bus).taskId(taskA).mainEventBus(bus).build().tap();
        EventQueue queueB = EventQueueUtil.getEventQueueBuilder(bus).taskId(taskB).mainEventBus(bus).build().tap();
        CountDownLatch release = new CountDownLatch(1);
        try {
            CompletableFuture<String> holderA = holdStripe(processor, taskA, release);

            // Task B's event is processed while task A's lock is held.
            queueB.enqueueEvent(task(taskB));
            assertTrue(processed.get(taskB).await(10, TimeUnit.SECONDS), "task B's event was held up");
            Thread busThread = processorThread.get();

            // Task A's event waits: this processor's thread blocks in processEvent on A's stripe until the holder is
            // done.
            queueA.enqueueEvent(task(taskA));
            assertTrue(await(() -> blockedIn(busThread, "processEvent")),
                    "the processor never blocked on task A's lock");
            released.set(true);
            release.countDown();
            assertTrue(processed.get(taskA).await(10, TimeUnit.SECONDS), "task A's event was never processed");
            assertFalse(aBeforeRelease.get(), "task A's event was processed while its lock was held");
            assertEquals(taskA, holderA.get(10, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            processor.setCallback(null);
            EventQueueUtil.stop(processor);
        }
    }

    @Test
    void stripe_isWithinBounds_andStableForATask() {
        for (String id : new String[] {"", "t", "task-A", "a-much-longer-task-identifier-0123456789"}) {
            int s = MainEventBusProcessor.stripe(id);
            assertTrue(s >= 0 && s < MainEventBusProcessor.LOCK_STRIPES, id + " -> " + s);
            assertEquals(s, MainEventBusProcessor.stripe(new String(id.toCharArray())));
        }
        assertEquals(0, MainEventBusProcessor.stripe(null));
    }

    private static Task task(String id) {
        return Task.builder().id(id).contextId("ctx").status(new TaskStatus(TaskState.TASK_STATE_SUBMITTED)).build();
    }
}
