package org.a2aproject.sdk.compat03.spec;

import java.util.Map;


/**
 * Defines parameters containing a task ID, used for simple task operations.
 */
public record TaskIdParams_v0_3(String id, Map<String, Object> metadata) {

    public TaskIdParams_v0_3 {
        ResourceIdValidation_v0_3.check("taskId", id);
    }

    public TaskIdParams_v0_3(String id) {
        this(id, null);
    }
}
