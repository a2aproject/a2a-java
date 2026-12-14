package org.a2aproject.sdk.server.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.a2aproject.sdk.server.tasks.InMemoryTaskStore;
import org.a2aproject.sdk.server.tasks.PushNotificationSender;
import org.a2aproject.sdk.spec.Artifact;
import org.a2aproject.sdk.spec.Event;
import org.a2aproject.sdk.spec.InternalError;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskArtifactUpdateEvent;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatus;
import org.a2aproject.sdk.spec.TextPart;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Two nodes share one TaskStore and replicate their events. The node that runs the agent stores an artifact,
 * replicates it, and stores COMPLETED. The replicated artifact can reach the other node after COMPLETED is in the
 * shared store. That node must hand the artifact to its subscribers, not an error: the artifact was accepted, before
 * the final state, by the node that produced it.
 *
 * <p>An artifact produced on a node for a task that is already final is still refused there.
 */
public class MainEventBusProcessorReplicatedArtifactTest {

    private static final String TASK_ID = "replicated-artifact-task";
    private static final String CONTEXT_ID = "ctx-1";

    private InMemoryTaskStore sharedTaskStore;
    private MainEventBusProcessor processor;
    private EventQueue eventQueue;
    private Artifact artifact;
    private TaskArtifactUpdateEvent artifactEvent;

    @BeforeEach
    public void setUp() {
        sharedTaskStore = new InMemoryTaskStore();
        MainEventBus mainEventBus = new MainEventBus();
        InMemoryQueueManager queueManager = new InMemoryQueueManager(sharedTaskStore, mainEventBus);
        processor = new MainEventBusProcessor(mainEventBus, sharedTaskStore, PushNotificationSender.NOOP, queueManager);
        EventQueueUtil.start(processor);
        eventQueue = EventQueueUtil.getEventQueueBuilder(mainEventBus)
                .taskId(TASK_ID)
                .mainEventBus(mainEventBus)
                .build().tap();

        artifact = Artifact.builder().artifactId("result").parts(new TextPart("result")).build();
        artifactEvent = TaskArtifactUpdateEvent.builder()
                .taskId(TASK_ID)
                .contextId(CONTEXT_ID)
                .artifact(artifact)
                .build();
        // The shared store as the node that ran the agent left it: the artifact, then COMPLETED
        sharedTaskStore.save(Task.builder()
                .id(TASK_ID)
                .contextId(CONTEXT_ID)
                .status(new TaskStatus(TaskState.TASK_STATE_COMPLETED))
                .artifacts(List.of(artifact))
                .build(), false);
    }

    @AfterEach
    public void tearDown() {
        processor.setCallback(null);
        EventQueueUtil.stop(processor);
    }

    @Test
    public void replicatedArtifactArrivingAfterTheFinalStateIsDistributed() throws InterruptedException {
        Event distributed = process(item(artifactEvent, true));

        assertSame(artifactEvent, distributed, "the replicated artifact is distributed, not an error");
        assertStoredTaskUnchanged();
    }

    @Test
    public void locallyProducedArtifactAfterTheFinalStateIsRefused() throws InterruptedException {
        Event distributed = process(item(artifactEvent, false));

        InternalError error = assertInstanceOf(InternalError.class, distributed);
        assertTrue(error.getMessage().contains("terminal state"), error.getMessage());
        assertStoredTaskUnchanged();
    }

    private void assertStoredTaskUnchanged() {
        Task stored = sharedTaskStore.get(TASK_ID);
        assertEquals(TaskState.TASK_STATE_COMPLETED, stored.status().state());
        assertEquals(List.of(artifact), stored.artifacts());
    }

    private Event process(EventQueueItem item) throws InterruptedException {
        AtomicReference<Event> distributed = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        processor.setCallback(new MainEventBusProcessorCallback() {
            @Override
            public void onEventProcessed(String taskId, Event processedEvent) {
                distributed.set(processedEvent);
                latch.countDown();
            }

            @Override
            public void onTaskFinalized(String taskId) {
            }
        });
        eventQueue.enqueueItem(item);
        assertTrue(latch.await(5, TimeUnit.SECONDS), "the event is processed within the timeout");
        return distributed.get();
    }

    private static EventQueueItem item(Event event, boolean replicated) {
        return new EventQueueItem() {
            @Override
            public Event getEvent() {
                return event;
            }

            @Override
            public boolean isReplicated() {
                return replicated;
            }
        };
    }
}
