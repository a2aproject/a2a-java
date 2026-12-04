package org.a2aproject.sdk.compat03.conversion.mappers.params;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.a2aproject.sdk.compat03.spec.MessageSendConfiguration_v0_3;
import org.a2aproject.sdk.compat03.spec.PushNotificationAuthenticationInfo_v0_3;
import org.a2aproject.sdk.compat03.spec.PushNotificationConfig_v0_3;
import org.junit.jupiter.api.Test;

class MessageSendConfigurationMapper_v0_3_Test {
    @Test
    void convertsPushConfigurationBeforeTaskIsCreated() {
        var authentication = new PushNotificationAuthenticationInfo_v0_3(List.of("Bearer"), "credentials");
        var push = new PushNotificationConfig_v0_3("https://example.com/notifications", "token", authentication, "config-id");
        var original = new MessageSendConfiguration_v0_3(List.of("text"), 4, push, true);

        var converted = MessageSendConfigurationMapper_v0_3.INSTANCE.toV10(original);
        var convertedPush = converted.taskPushNotificationConfig();
        assertNull(convertedPush.taskId());
        assertEquals("config-id", convertedPush.id());
        assertEquals(push.url(), convertedPush.url());
        assertEquals(push.token(), convertedPush.token());
        assertEquals("Bearer", convertedPush.authentication().scheme());
        assertEquals("credentials", convertedPush.authentication().credentials());
        assertFalse(converted.returnImmediately());
        assertEquals(original, MessageSendConfigurationMapper_v0_3.INSTANCE.fromV10(converted));
    }
}
