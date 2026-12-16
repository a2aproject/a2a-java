package org.a2aproject.sdk.extras.taskstore.database.jpa;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.a2aproject.sdk.jsonrpc.common.json.JsonProcessingException;
import org.a2aproject.sdk.jsonrpc.common.json.JsonUtil;
import org.a2aproject.sdk.spec.Task;
import org.jspecify.annotations.Nullable;

@Entity
@Table(name = "a2a_tasks")
public class JpaTask {
    @Id
    @Column(name = "task_id")
    private String id;

    @Column(name = "context_id")
    private String contextId;

    @Column(name = "state")
    private String state;

    @Column(name = "status_timestamp")
    private Instant statusTimestamp;

    @Column(name = "status_timestamp_seconds", nullable = false)
    private long statusTimestampSeconds;

    @Column(name = "status_timestamp_nanos", nullable = false)
    private int statusTimestampNanos;

    @Column(name = "task_data", columnDefinition = "TEXT", nullable = false)
    private String taskJson;

    @Column(name = "finalized_at")
    private Instant finalizedAt;

    @Transient
    private Task task;

    // Default constructor required by JPA
    public JpaTask() {
    }

    public JpaTask(String id, String taskJson) {
        this.id = id;
        this.taskJson = taskJson;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getContextId() {
        return contextId;
    }

    public void setContextId(String contextId) {
        this.contextId = contextId;
    }

    public String getState() {
        return state;
    }

    public void setState(String state) {
        this.state = state;
    }

    public Instant getStatusTimestamp() {
        return statusTimestamp;
    }

    public void setStatusTimestamp(Instant statusTimestamp) {
        this.statusTimestamp = statusTimestamp;
    }

    public String getTaskJson() {
        return taskJson;
    }

    public void setTaskJson(String taskJson) {
        this.taskJson = taskJson;
    }

    public Instant getFinalizedAt() {
        return finalizedAt;
    }

    /**
     * Sets the finalized timestamp for this task.
     * <p>
     * This method is idempotent - it only sets the timestamp on the first transition
     * to a final state, as a defense-in-depth measure complementing the existing
     * application logic that prevents modifications to final tasks.
     * </p>
     *
     * @param finalizedAt the timestamp when the task was finalized
     * @param isFinalState whether the current task state is final
     */
    public void setFinalizedAt(Instant finalizedAt, boolean isFinalState) {
        if (this.finalizedAt == null && isFinalState) {
            this.finalizedAt = finalizedAt;
        }
    }

    public Task getTask() throws JsonProcessingException {
        if (task == null) {
            this.task = JsonUtil.fromJson(taskJson, Task.class);
        }
        return task;
    }

    public void setTask(Task task) throws JsonProcessingException {
        taskJson = JsonUtil.toJson(task);
        if (id == null) {
            id = task.id();
        }
        this.task = task;
        updateDenormalizedFields(task);
        updateFinalizedTimestamp(task);
    }

    static JpaTask createFromTask(Task task) throws JsonProcessingException {
        return createFromTask(task, null);
    }

    /**
     * Builds the entity to persist for {@code task}, carrying over the finalization instant
     * already recorded for the same task ID.
     * <p>
     * The freshly constructed instance has no {@code finalizedAt} of its own, so without the
     * carried-over value every write of an already finalized task would stamp a new
     * timestamp and restart the replication grace period. The previous value must come from
     * the persisted row, never from this new instance.
     * </p>
     *
     * @param task the task to persist
     * @param previousFinalizedAt the finalization instant already stored for this task ID,
     *                            or {@code null} if the task was never finalized before
     * @return a new entity instance ready for {@code merge}
     */
    static JpaTask createFromTask(Task task, @Nullable Instant previousFinalizedAt) throws JsonProcessingException {
        String json = JsonUtil.toJson(task);
        JpaTask jpaTask = new JpaTask(task.id(), json);
        jpaTask.task = task;
        jpaTask.finalizedAt = previousFinalizedAt;
        jpaTask.updateDenormalizedFields(task);
        jpaTask.updateFinalizedTimestamp(task);
        return jpaTask;
    }

    /**
     * Updates denormalized fields (contextId, state, statusTimestamp) from the task object.
     * These fields are duplicated from the JSON to enable efficient querying.
     *
     * @param task the task to extract fields from
     */
    private void updateDenormalizedFields(Task task) {
        this.contextId = task.contextId();
        org.a2aproject.sdk.spec.TaskState taskState = task.status().state();
        this.state = taskState.name();
        // Extract status timestamp for efficient querying and sorting
        // Truncate to milliseconds for keyset pagination consistency (pageToken uses millis)
        Instant timestamp = task.status().timestamp().toInstant();
        this.statusTimestamp = timestamp.truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        this.statusTimestampSeconds = timestamp.getEpochSecond();
        this.statusTimestampNanos = timestamp.getNano();
    }

    /**
     * Updates the finalizedAt timestamp if the task is in a final state.
     * This method is idempotent and only sets the timestamp on first finalization.
     *
     * @param task the task to check for finalization
     */
    private void updateFinalizedTimestamp(Task task) {
        setFinalizedAt(Instant.now(), task.status().state().isFinal());
    }
}
