package org.a2aproject.sdk.compat03.spec;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

class ResourceIdValidation_v0_3_Test {
    @Test
    void taskAndConfigurationIdsUseTheSameRules() {
        PushNotificationConfig_v0_3 config = new PushNotificationConfig_v0_3("https://example.com", null, null, null);
        List<Consumer<String>> requests = List.of(
                id -> new TaskIdParams_v0_3(id),
                id -> new TaskQueryParams_v0_3(id),
                id -> new TaskPushNotificationConfig_v0_3(id, config),
                id -> new ListTaskPushNotificationConfigParams_v0_3(id),
                id -> new GetTaskPushNotificationConfigParams_v0_3(id, "config"),
                id -> new DeleteTaskPushNotificationConfigParams_v0_3(id, "config"),
                id -> new DeleteTaskPushNotificationConfigParams_v0_3("task", id));
        for (Consumer<String> request : requests) {
            for (String invalid : List.of("", ".", "..", "a/b", "a\\b", "a?b", "a#b")) {
                assertThrows(InvalidParamsError_v0_3.class, () -> request.accept(invalid));
            }
            assertDoesNotThrow(() -> request.accept("urn:task:café%2E"));
        }
        assertDoesNotThrow(() -> new GetTaskPushNotificationConfigParams_v0_3("task", null));
        assertEquals("", new GetTaskPushNotificationConfigParams_v0_3("task", "").pushNotificationConfigId());
        assertEquals("", new PushNotificationConfig_v0_3("https://example.com", null, null, "").id());
        for (String invalid : List.of(".", "..", "a/b", "a\\b", "a?b", "a#b")) {
            assertThrows(InvalidParamsError_v0_3.class, () -> new GetTaskPushNotificationConfigParams_v0_3("task", invalid));
            assertThrows(InvalidParamsError_v0_3.class, () -> new PushNotificationConfig_v0_3("https://example.com", null, null, invalid));
        }
    }
}
