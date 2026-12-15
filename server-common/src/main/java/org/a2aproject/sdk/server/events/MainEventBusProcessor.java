package org.a2aproject.sdk.server.events;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import jakarta.annotation.Nullable;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.a2aproject.sdk.server.tasks.PushNotificationSender;
import org.a2aproject.sdk.server.tasks.TaskManager;
import org.a2aproject.sdk.server.tasks.TaskPersistenceException;
import org.a2aproject.sdk.server.tasks.TaskSerializationException;
import org.a2aproject.sdk.server.tasks.TaskStore;
import org.a2aproject.sdk.spec.A2AError;
import org.a2aproject.sdk.spec.Event;
import org.a2aproject.sdk.spec.InternalError;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.StreamingEventKind;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskArtifactUpdateEvent;
import org.a2aproject.sdk.spec.TaskStatusUpdateEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Background processor for the MainEventBus.
 * <p>
 * This processor runs in a dedicated background thread, consuming events from the MainEventBus
 * and performing two critical operations in order:
 * </p>
 * <ol>
 *   <li>Update TaskStore with event data (persistence FIRST)</li>
 *   <li>Distribute event to ChildQueues (clients see it AFTER persistence)</li>
 * </ol>
 * <p>
 * This architecture ensures clients never receive events before they're persisted,
 * eliminating race conditions and enabling reliable event replay.
 * </p>
 * <p>
 * <b>Note:</b> This bean is eagerly initialized by {@link MainEventBusProcessorInitializer}
 * to ensure the background thread starts automatically when the application starts.
 * </p>
 *
 * <h2>Exception Handling</h2>
 * TaskStore persistence failures are caught and handled gracefully:
 * <ul>
 *   <li>{@link TaskSerializationException} - Data corruption or schema mismatch.
 *       Logged at ERROR level, distributed as {@link InternalError} to clients.</li>
 *   <li>{@link TaskPersistenceException} - Database/storage system failure.
 *       Logged at ERROR level, distributed as {@link InternalError} to clients.</li>
 * </ul>
 *
 * <p>Processing continues after errors - the failed event is distributed as InternalError
 * to all ChildQueues, and the MainEventBusProcessor continues consuming subsequent events.</p>
 */
@ApplicationScoped
public class MainEventBusProcessor implements Runnable {
    private static final Logger LOGGER = LoggerFactory.getLogger(MainEventBusProcessor.class);

    private record UpdateResult(boolean isFinal, @Nullable Task taskSnapshot) {}

    /**
     * Callback for testing synchronization with async event processing.
     * Default is NOOP to avoid null checks in production code.
     * Tests can inject their own callback via setCallback().
     */
    private volatile MainEventBusProcessorCallback callback = MainEventBusProcessorCallback.NOOP;

    /**
     * Optional executor for push notifications.
     * If null, uses default ForkJoinPool (async).
     * Tests can inject a synchronous executor to ensure deterministic ordering.
     */
    private volatile @Nullable java.util.concurrent.Executor pushNotificationExecutor = null;

    /**
     * Per-task tail of the push-notification chain. {@link #sendPushNotification} is only ever
     * called from this class's own single-threaded processing loop, so pushes for a given task
     * are chained onto this exact sequence rather than submitted independently -- each one only
     * starts once the previous one for the same task has finished, which is what guarantees they
     * reach the client in the order they were produced even though delivery itself happens off
     * this thread. A completed chain removes its own entry (compare-and-remove against the future
     * it added) so the map does not grow forever.
     */
    private final ConcurrentHashMap<String, CompletableFuture<Void>> pushNotificationChains = new ConcurrentHashMap<>();

    /**
     * Initial client messages for tasks that have not emitted their first event yet. Event
     * persistence creates its own TaskManager, so this preserves the message that opened a task
     * when that first event creates the task in the TaskStore.
     */
    private final ConcurrentHashMap<String, Message> initialMessages = new ConcurrentHashMap<>();

    /**
     * Initial Tasks for new streaming tasks that have not emitted their first event yet. When that
     * first event is a status or artifact update, this Task is what the TaskStore creates for the
     * task, so the streaming response can begin with the same Task object.
     */
    private final ConcurrentHashMap<String, Task> initialTasks = new ConcurrentHashMap<>();

    private MainEventBus eventBus;

    private TaskStore taskStore;

    private PushNotificationSender pushSender;

    private QueueManager queueManager;

    private volatile boolean running = true;
    private volatile @Nullable Thread processorThread;

    /**
     * No-arg constructor for CDI proxying.
     * CDI requires this for @ApplicationScoped beans.
     * Fields are initialized via the @Inject constructor.
     */
    @SuppressWarnings("NullAway")
    protected MainEventBusProcessor() {
    }

    @Inject
    public MainEventBusProcessor(MainEventBus eventBus, TaskStore taskStore, PushNotificationSender pushSender, QueueManager queueManager) {
        this.eventBus = eventBus;
        this.taskStore = taskStore;
        this.pushSender = pushSender;
        this.queueManager = queueManager;
    }

    /**
     * Set a callback for testing synchronization with async event processing.
     * <p>
     * This is primarily intended for tests that need to wait for event processing to complete.
     * Pass null to reset to the default NOOP callback.
     * </p>
     *
     * @param callback the callback to invoke during event processing, or null for NOOP
     */
    public void setCallback(MainEventBusProcessorCallback callback) {
        this.callback = callback != null ? callback : MainEventBusProcessorCallback.NOOP;
    }

    /**
     * Registers the message that opens a new task until its first event is persisted.
     *
     * @param taskId the new task identifier
     * @param message the opening client message
     */
    public void registerInitialMessage(String taskId, Message message) {
        initialMessages.put(taskId, message);
    }

    /**
     * Registers the Task that a new task's first event creates in the TaskStore when that event is a
     * status or artifact update, until its first event is persisted. Without a registration, the
     * TaskManager creates it.
     *
     * @param taskId the new task identifier
     * @param initialTask the Task to create: SUBMITTED, with the opening message as its history
     */
    public void registerInitialTask(String taskId, Task initialTask) {
        initialTasks.put(taskId, initialTask);
    }

    /** Remove a registration after all events already submitted by the agent are processed. */
    public void clearInitialMessageAfterEvents(String taskId) {
        eventBus.submit(() -> {
            initialMessages.remove(taskId);
            initialTasks.remove(taskId);
        });
    }

    /**
     * Runs an update that reads and saves a whole task on the processor thread, between events, and
     * returns its result.
     * <p>
     * Events are persisted on this thread one at a time. An update that reads a task, changes it and
     * saves it from another thread can overwrite an event persisted between its read and its save.
     * Running it here keeps it in order with those events.
     * </p>
     * <p>
     * If the processor thread is not running, or this is the processor thread, the update runs on the
     * calling thread. If the caller is interrupted, or the processor stops, before the update has started,
     * the update is dropped and an {@link InternalError} is thrown. Once it has started, the caller waits
     * for its outcome and keeps its interrupt status.
     * </p>
     *
     * @param update the read, change and save
     * @param <T> the update's result type
     * @return the update's result
     * @throws RuntimeException any exception the update throws, including {@link A2AError}
     */
    public <T> T runBetweenEvents(Supplier<T> update) {
        Thread thread = processorThread;
        if (thread == null || !thread.isAlive() || Thread.currentThread() == thread) {
            return update.get();
        }
        AtomicBoolean claimed = new AtomicBoolean();
        CompletableFuture<T> result = new CompletableFuture<>();
        eventBus.submit(() -> {
            if (!claimed.compareAndSet(false, true)) {
                return; // the caller gave up before the update started
            }
            try {
                result.complete(update.get());
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    return result.get(1, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    interrupted = true;
                    if (claimed.compareAndSet(false, true)) {
                        throw new InternalError("Interrupted before the task update ran");
                    }
                    // The update has started; wait for its outcome.
                } catch (TimeoutException e) {
                    Thread current = processorThread;
                    if ((current == null || !current.isAlive()) && claimed.compareAndSet(false, true)) {
                        throw new InternalError("MainEventBusProcessor stopped before the task update ran");
                    }
                }
            }
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            if (e.getCause() instanceof Error cause) {
                throw cause;
            }
            throw new InternalError("Task update failed: " + e.getCause());
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Set a custom executor for push notifications (primarily for testing).
     * <p>
     * By default, push notifications are sent asynchronously using CompletableFuture.runAsync()
     * with the default ForkJoinPool. For tests that need deterministic ordering of push
     * notifications, inject a synchronous executor that runs tasks immediately on the calling thread.
     * </p>
     * Example synchronous executor for tests:
     * <pre>{@code
     * Executor syncExecutor = Runnable::run;
     * mainEventBusProcessor.setPushNotificationExecutor(syncExecutor);
     * }</pre>
     *
     * @param executor the executor to use for push notifications, or null to use default ForkJoinPool
     */
    public void setPushNotificationExecutor(java.util.concurrent.Executor executor) {
        this.pushNotificationExecutor = executor;
    }

    /**
     * Test-only visibility into the per-task chain map, to assert entries don't leak.
     */
    int pushNotificationChainCount() {
        return pushNotificationChains.size();
    }

    /**
     * Starts the background processor thread if it is not already running.
     */
    @SuppressWarnings("NullAway.Init")
    @PostConstruct
    public synchronized void start() {
        if (processorThread != null && processorThread.isAlive()) {
            LOGGER.debug("MainEventBusProcessor already started");
            return;
        }
        running = true;
        processorThread = new Thread(this, "MainEventBusProcessor");
        processorThread.setDaemon(true); // Allow JVM to exit even if this thread is running
        processorThread.start();
        LOGGER.info("MainEventBusProcessor started");
    }

    @PreDestroy
    synchronized void stop() {
        LOGGER.info("MainEventBusProcessor stopping...");
        running = false;
        if (processorThread != null) {
            processorThread.interrupt();
            try {
                long start = System.currentTimeMillis();
                processorThread.join(5000); // Wait up to 5 seconds
                long elapsed = System.currentTimeMillis() - start;
                LOGGER.info("MainEventBusProcessor thread stopped in {}ms", elapsed);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                LOGGER.warn("Interrupted while waiting for MainEventBusProcessor thread to stop");
            }
        }
        LOGGER.info("MainEventBusProcessor stopped");
    }

    @Override
    public void run() {
        LOGGER.info("MainEventBusProcessor processing loop started");
        while (running) {
            try {
                LOGGER.debug("MainEventBusProcessor: Waiting for event from MainEventBus...");
                Object item = eventBus.take();
                if (item instanceof MainEventBusContext context) {
                    processEvent(context);
                } else if (item instanceof Runnable action) {
                    action.run();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                LOGGER.info("MainEventBusProcessor interrupted, shutting down");
                break;
            } catch (Exception e) {
                LOGGER.error("Error processing event from MainEventBus", e);
                // Continue processing despite errors
            }
        }
        LOGGER.info("MainEventBusProcessor processing loop ended");
    }

    private void processEvent(MainEventBusContext context) {
        String taskId = context.taskId();
        Event event = context.eventQueueItem().getEvent();
        // MainEventBus.submit() guarantees this is always a MainQueue
        EventQueue.MainQueue mainQueue = (EventQueue.MainQueue) context.eventQueue();

        LOGGER.debug("MainEventBusProcessor: Processing event for task {}: {}",
                    taskId, event.getClass().getSimpleName());

        Event eventToDistribute = null;
        UpdateResult updateResult = null;
        boolean persisted = false;
        boolean isReplicated = context.eventQueueItem().isReplicated();
        try {
            // Step 1: Update TaskStore FIRST (persistence before clients see it)
            // If this throws, we distribute an error to ensure "persist before client visibility"

            try {
                Message initialMessage = initialMessages.get(taskId);
                Task initialTask = initialTasks.get(taskId);
                updateResult = updateTaskStore(taskId, event, isReplicated, initialMessage, initialTask);
                if (event instanceof Task || event instanceof TaskStatusUpdateEvent
                        || event instanceof TaskArtifactUpdateEvent || event instanceof A2AError) {
                    initialMessages.remove(taskId);
                    initialTasks.remove(taskId);
                }
                boolean isFinal = updateResult.isFinal();

                eventToDistribute = event instanceof Task && updateResult.taskSnapshot() != null
                        ? updateResult.taskSnapshot() : event;

                // Trigger replication AFTER successful persistence
                // SKIP replication if task is final - ReplicatedQueueManager handles this via TaskFinalizedEvent
                // to ensure final Task is sent before poison pill (QueueClosedEvent)
                if (!isFinal) {
                    EventEnqueueHook hook = mainQueue.getEnqueueHook();
                    if (hook != null) {
                        LOGGER.debug("Triggering replication hook for task {} after successful persistence", taskId);
                        hook.onEnqueue(eventToDistribute == event ? context.eventQueueItem()
                                : new LocalEventQueueItem(eventToDistribute));
                    }
                } else {
                    LOGGER.debug("Task {} is final - skipping replication hook (handled by ReplicatedQueueManager)", taskId);
                }
                persisted = true;
            } catch (InternalError e) {
                // Persistence failed - create error event to distribute instead
                LOGGER.error("Failed to persist event for task {}, distributing error to clients", taskId, e);
                String errorMessage = "Failed to persist event: " + e.getMessage();
                eventToDistribute = e;
            } catch (Exception e) {
                LOGGER.error("Failed to persist event for task {}, distributing error to clients", taskId, e);
                String errorMessage = "Failed to persist event: " + e.getMessage();
                eventToDistribute = new InternalError(errorMessage);
            }

            // Step 2: Send push notification AFTER successful persistence (only from active node)
            // Skip push notifications for replicated events to avoid duplicate notifications in multi-instance deployments
            // Push notifications are sent for all StreamingEventKind events (Task, Message, TaskStatusUpdateEvent, TaskArtifactUpdateEvent)
            // per A2A spec section 4.3.3
            if (!isReplicated && persisted && eventToDistribute instanceof StreamingEventKind streamingEvent
                    && (!(eventToDistribute instanceof Message message) || message.taskId() != null)) {
                // Send the streaming event directly - it will be wrapped in StreamResponse format by PushNotificationSender
                sendPushNotification(taskId, streamingEvent, updateResult != null ? updateResult.taskSnapshot() : null);
            }

            // Step 3: Then distribute to ChildQueues (clients see either event or error AFTER persistence attempt)
            int childCount = mainQueue.getChildCount();
            LOGGER.debug("MainEventBusProcessor: Distributing {} to {} children for task {}",
                        eventToDistribute.getClass().getSimpleName(), childCount, taskId);
            // Create new EventQueueItem with the event to distribute (original or error)
            EventQueueItem itemToDistribute = new LocalEventQueueItem(eventToDistribute);
            mainQueue.distributeToChildren(itemToDistribute);
            LOGGER.debug("MainEventBusProcessor: Distributed {} to {} children for task {}",
                        eventToDistribute.getClass().getSimpleName(), childCount, taskId);

            // Step 3b: Notify stream lifecycle hook after distribution (only if there were active subscribers)
            TaskStreamLifecycleHook streamHook = mainQueue.getTaskStreamLifecycleHook();
            if (streamHook != null && childCount > 0) {
                try {
                    streamHook.onEvent(taskId, eventToDistribute, mainQueue.getStreamCloseHandle());
                } catch (Exception e) {
                    LOGGER.error("Error in TaskStreamLifecycleHook.onEvent for task {}", taskId, e);
                }
            }

            LOGGER.debug("MainEventBusProcessor: Completed processing event for task {}", taskId);

        } finally {
            try {
                // Step 4: Notify callback after all processing is complete
                // Call callback with the distributed event (original or error)
                if (eventToDistribute != null) {
                    callback.onEventProcessed(taskId, eventToDistribute);

                    // Step 5: If this is a final event, notify task finalization
                    // Only for successful persistence (not for errors)
                    if (persisted && isFinalEvent(eventToDistribute)) {
                        callback.onTaskFinalized(taskId);
                    }
                }
            } finally {
                 // ALWAYS release semaphore, even if processing fails
                // Balances the acquire() in MainQueue.enqueueEvent()
                mainQueue.releaseSemaphore();
            }
        }
    }

    /**
     * Updates TaskStore using TaskManager.process().
     * <p>
     * Creates a temporary TaskManager instance for this event and delegates to its process() method,
     * which handles all event types (Task, TaskStatusUpdateEvent, TaskArtifactUpdateEvent).
     * This leverages existing TaskManager logic for status updates, artifact appending, message history, etc.
     * </p>
     * <p>
     * If persistence fails, the exception is propagated to processEvent() which distributes an
     * InternalError to clients instead of the original event, ensuring "persist before visibility".
     * See Gemini's comment: https://github.com/a2aproject/a2a-java/pull/515#discussion_r2604621833
     * </p>
     *
     * @param taskId the task ID
     * @param event the event to persist
     * @return true if the task reached a final state, false otherwise
     * @throws InternalError if persistence fails
     */
    private UpdateResult updateTaskStore(String taskId, Event event, boolean isReplicated,
            @Nullable Message initialMessage, @Nullable Task initialTask) throws InternalError {
        try {
            // A new task opened by a status or artifact update: create it as registered (see
            // registerInitialTask); TaskManager then finds it in the TaskStore and applies the update
            if (initialTask != null && (event instanceof TaskStatusUpdateEvent
                    || event instanceof TaskArtifactUpdateEvent) && taskStore.get(taskId) == null) {
                taskStore.save(initialTask, false);
            }

            // Extract contextId from event (all relevant events have it)
            String contextId = extractContextId(event);

            // Create temporary TaskManager instance for this event
            TaskManager taskManager = new TaskManager(taskId, contextId, taskStore, initialMessage);

            // Use TaskManager.process() - handles all event types with existing logic
            AtomicReference<Task> taskSnapshot = new AtomicReference<>();
            boolean isFinal = taskManager.process(event, isReplicated, taskSnapshot);
            LOGGER.debug("TaskStore updated via TaskManager.process() for task {}: {} (final: {}, replicated: {})",
                        taskId, event.getClass().getSimpleName(), isFinal, isReplicated);
            return new UpdateResult(isFinal, taskSnapshot.get());

        } catch (TaskSerializationException e) {
            // Data corruption or schema mismatch - ALWAYS permanent
            LOGGER.error("Task {} event serialization failed - data corruption detected: {}",
                        taskId, e.getMessage(), e);
            throw new InternalError("Failed to serialize task " + taskId + ": " + e.getMessage());

        } catch (TaskPersistenceException e) {
            // Database/storage failure
            LOGGER.error("Task {} event persistence failed: {}", taskId, e.getMessage(), e);
            throw new InternalError("Storage failure for task " + taskId + ": " + e.getMessage());

        } catch (InternalError e) {
            // Already an InternalError from TaskManager validation - pass through
            LOGGER.error("Error updating TaskStore via TaskManager for task {}", taskId, e);
            // Rethrow to prevent distributing unpersisted event to clients
            throw e;

        } catch (Exception e) {
            // Unexpected exception type - treat as permanent failure
            LOGGER.error("Unexpected error updating TaskStore for task {}", taskId, e);
            // Rethrow to prevent distributing unpersisted event to clients
            throw new InternalError("TaskStore persistence failed: " + e.getMessage());
        }
    }

    /**
     * Sends push notification for the streaming event AFTER persistence.
     * <p>
     * This is called after updateTaskStore() to ensure the notification contains
     * the latest persisted state, avoiding race conditions.
     * </p>
     * <p>
     * <b>CRITICAL:</b> Push notifications are sent asynchronously in the background
     * to avoid blocking event distribution to ChildQueues. The 83ms overhead from
     * PushNotificationSender.sendNotification() was causing streaming delays.
     * </p>
     * <p>
     * <b>IMPORTANT:</b> The event parameter is the actual event being processed.
     * This ensures we send the event as it was when processed, not whatever state
     * might exist in TaskStore when the async callback executes (subsequent events
     * may have already updated the store).
     * </p>
     * <p>
     * Supports all StreamingEventKind event types per A2A spec section 4.3.3:
     * Task, Message, TaskStatusUpdateEvent, TaskArtifactUpdateEvent.
     * The event will be automatically wrapped in StreamResponse format by JsonUtil.
     * </p>
     * <p>
     * <b>Ordering:</b> chained onto {@link #pushNotificationChains this task's own tail future}
     * rather than submitted independently, so pushes for the same task are always delivered in
     * the order they were produced, regardless of executor scheduling. Different tasks remain
     * fully independent -- one task's slow delivery never delays another's.
     * </p>
     * <p>
     * Tests can inject a synchronous executor via setPushNotificationExecutor() to make delivery
     * itself synchronous too, but ordering does not depend on that.
     * </p>
     *
     * @param taskId the task ID
     * @param event the streaming event to send (Task, Message, TaskStatusUpdateEvent, or TaskArtifactUpdateEvent)
     */
    private void sendPushNotification(String taskId, StreamingEventKind event, @Nullable Task taskSnapshot) {
        Runnable pushTask = () -> {
            try {
                if (event != null) {
                    LOGGER.debug("Sending push notification for task {}", taskId);
                    boolean sent = pushSender.sendNotification(event, taskSnapshot);
                    if (!sent) {
                        LOGGER.warn("One or more push notification deliveries failed for task {}", taskId);
                    }
                } else {
                    LOGGER.debug("Skipping push notification - event is null for task {}", taskId);
                }
            } catch (Exception e) {
                LOGGER.error("Error sending push notification for task {}", taskId, e);
                // Don't rethrow - push notifications are best-effort
            }
        };

        Executor executor = pushNotificationExecutor != null ? pushNotificationExecutor : ForkJoinPool.commonPool();

        // Registered after compute() returns: with a synchronous executor, next
        // completes before compute()'s lambda returns, so attaching whenComplete
        // in there fires the removal before next is even stored -- a no-op that
        // leaks one entry per task.
        CompletableFuture<Void> next = pushNotificationChains.compute(taskId, (id, previous) -> {
            CompletableFuture<Void> previousOrDone = previous != null ? previous : CompletableFuture.completedFuture(null);
            return previousOrDone.thenRunAsync(pushTask, executor);
        });
        next.whenComplete((v, t) -> pushNotificationChains.remove(taskId, next));
    }

    /**
     * Extracts contextId from an event.
     * Returns null if the event type doesn't have a contextId (e.g., Message).
     */
    @Nullable
    private String extractContextId(Event event) {
        if (event instanceof Task task) {
            return task.contextId();
        } else if (event instanceof TaskStatusUpdateEvent statusUpdate) {
            return statusUpdate.contextId();
        } else if (event instanceof TaskArtifactUpdateEvent artifactUpdate) {
            return artifactUpdate.contextId();
        }
        // Message and other events don't have contextId
        return null;
    }

    /**
     * Checks if an event represents a final task state.
     *
     * @param event the event to check
     * @return true if the event represents a final state (COMPLETED, FAILED, CANCELED, REJECTED, UNKNOWN, or A2AError)
     */
    private boolean isFinalEvent(Event event) {
        if (event instanceof Task task) {
            return task.status() != null && task.status().state() != null
                    && task.status().state().isFinal();
        } else if (event instanceof TaskStatusUpdateEvent statusUpdate) {
            return statusUpdate.isFinal();
        } else if (event instanceof A2AError) {
            // A2AError events are terminal - they trigger FAILED state transition
            return true;
        }
        return false;
    }
}
