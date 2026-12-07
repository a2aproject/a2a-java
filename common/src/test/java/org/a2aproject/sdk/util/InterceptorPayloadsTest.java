package org.a2aproject.sdk.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class InterceptorPayloadsTest {

    @Test
    void publicMethodsCanBeInspectedWithoutProtobuf() {
        assertTrue(InterceptorPayloads.class.getDeclaredMethods().length > 0);
    }

    @Test
    void castsCompatiblePayloadsAndPreservesNull() {
        String payload = "request";
        assertSame(payload, InterceptorPayloads.cast(payload, CharSequence.class));
        assertNull(InterceptorPayloads.castNullable(null, CharSequence.class));
    }

    @Test
    void describesUnexpectedPayloadType() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> InterceptorPayloads.cast(42, CharSequence.class));
        assertEquals("Interceptor payload must be java.lang.CharSequence; got java.lang.Integer", exception.getMessage());
    }

    @Test
    void buildsOrPreservesPayloadsAndRejectsInvalidTypes() {
        String value = "value";
        assertSame(value, InterceptorPayloads.buildAndCast(value, String.class, StringBuilder.class, StringBuilder::toString));
        assertEquals(value, InterceptorPayloads.buildAndCast(new StringBuilder(value), String.class, StringBuilder.class, StringBuilder::toString));
        assertThrows(IllegalArgumentException.class,
                () -> InterceptorPayloads.buildAndCast(new StringBuilder(value), Integer.class, StringBuilder.class, StringBuilder::toString));
        assertThrows(IllegalArgumentException.class,
                () -> InterceptorPayloads.buildAndCast(null, String.class, StringBuilder.class, StringBuilder::toString));
    }
}
