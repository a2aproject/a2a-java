package org.a2aproject.sdk.extras.opentelemetry.it;

import jakarta.enterprise.context.ApplicationScoped;
import org.a2aproject.sdk.server.ServerCallContext;
import org.a2aproject.sdk.server.auth.TaskAuthorizationProvider;
import org.a2aproject.sdk.server.auth.TaskOperation;

/** Allows integration test operations except for reads of the task used to test denials. */
@ApplicationScoped
public class TestTaskAuthorizationProvider implements TaskAuthorizationProvider {
    static final String DENIED_TASK_ID = "otel-denied-task";

    @Override
    public boolean checkRead(ServerCallContext context, String taskId, TaskOperation operation) {
        return !DENIED_TASK_ID.equals(taskId);
    }

    @Override
    public boolean checkWrite(ServerCallContext context, String taskId, TaskOperation operation) {
        return true;
    }

    @Override
    public boolean checkCreate(ServerCallContext context, TaskOperation operation) {
        return true;
    }

    @Override
    public boolean isTaskRecorded(String taskId) {
        return true;
    }

    @Override
    public void recordOwnership(ServerCallContext context, String taskId, TaskOperation operation) {
    }
}
