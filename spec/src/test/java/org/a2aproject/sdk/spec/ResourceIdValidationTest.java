package org.a2aproject.sdk.spec;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

class ResourceIdValidationTest {
    @Test
    void taskAndConfigurationIdsUseTheSameRules() {
        List<Consumer<String>> requests = List.of(
                id -> new TaskIdParams(id),
                id -> new TaskQueryParams(id),
                id -> new CancelTaskParams(id),
                id -> new ListTaskPushNotificationConfigsParams(id),
                id -> new GetTaskPushNotificationConfigParams(id, "config"),
                id -> new DeleteTaskPushNotificationConfigParams(id, "config"),
                id -> new DeleteTaskPushNotificationConfigParams("task", id));
        for (Consumer<String> request : requests) {
            for (String invalid : List.of("", ".", "..", "a/b", "a\\b", "a?b", "a#b")) {
                assertThrows(InvalidParamsError.class, () -> request.accept(invalid));
            }
            assertDoesNotThrow(() -> request.accept("urn:task:café%2E"));
        }
        assertDoesNotThrow(() -> new GetTaskPushNotificationConfigParams("task", null));
        assertEquals("", new GetTaskPushNotificationConfigParams("task", "").id());
        assertEquals("", new TaskPushNotificationConfig("", "task", "https://example.com", null, null, null).id());
        assertDoesNotThrow(() -> new TaskPushNotificationConfig(null, null, "https://example.com", null, null, null));
        for (String invalid : List.of(".", "..", "a/b", "a\\b", "a?b", "a#b")) {
            assertThrows(InvalidParamsError.class, () -> new GetTaskPushNotificationConfigParams("task", invalid));
            assertThrows(InvalidParamsError.class, () -> new TaskPushNotificationConfig(invalid, "task", "https://example.com", null, null, null));
            assertThrows(InvalidParamsError.class, () -> new TaskPushNotificationConfig(null, invalid, "https://example.com", null, null, null));
        }
    }
}
