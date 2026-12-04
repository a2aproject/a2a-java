package org.a2aproject.sdk.util;

import java.util.function.Function;

import org.jspecify.annotations.Nullable;

/** Type checks for payloads returned by client interceptors. */
public final class InterceptorPayloads {

    private InterceptorPayloads() {
    }

    /**
     * Casts a non-null interceptor payload.
     *
     * @param payload the interceptor payload
     * @param expectedType the expected payload type
     * @param <T> the expected payload type
     * @return the cast payload
     * @throws IllegalArgumentException if the payload has an unexpected type
     */
    public static <T> T cast(Object payload, Class<T> expectedType) {
        return Assert.checkNotNullParam("payload", castNullable(payload, expectedType));
    }

    /**
     * Builds a payload of the supplied builder type if necessary, then casts the result.
     *
     * @param payload the interceptor payload
     * @param expectedType the expected result type
     * @param builderType the builder type
     * @param build converts a builder to its result
     * @param <T> the expected result type
     * @param <B> the builder type
     * @return the built or original payload
     * @throws IllegalArgumentException if the payload is null or has an unexpected type
     */
    public static <T, B> T buildAndCast(Object payload, Class<T> expectedType, Class<B> builderType,
            Function<? super B, ?> build) {
        Object result = builderType.isInstance(payload) ? build.apply(builderType.cast(payload)) : payload;
        return cast(result, expectedType);
    }

    /** Casts a payload while preserving null for transports that allow it. */
    public static <T> @Nullable T castNullable(@Nullable Object payload, Class<T> expectedType) {
        if (payload != null && !expectedType.isInstance(payload)) {
            throw new IllegalArgumentException("Interceptor payload must be " + expectedType.getName()
                    + "; got " + payload.getClass().getName());
        }
        return expectedType.cast(payload);
    }
}
