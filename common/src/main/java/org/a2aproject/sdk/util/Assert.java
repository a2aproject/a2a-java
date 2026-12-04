package org.a2aproject.sdk.util;

import org.jspecify.annotations.Nullable;

/** Parameter validation utilities. */
public final class Assert {

    private Assert() {
    }

    /**
     * Checks whether the value is {@code null}, empty, or blank.
     *
     * @param value the value to check
     * @return {@code true} if the value is {@code null}, empty, or blank
     */
    public static boolean isNullOrEmpty(@Nullable String value) {
        return value == null || value.isBlank();
    }

    /**
     * Check that the named parameter is not {@code null}.  Use a standard exception message if it is.
     *
     * @param name the parameter name
     * @param value the parameter value
     * @param <T> the value type
     * @return the value that was passed in
     * @throws IllegalArgumentException if the value is {@code null}
     */
    public static <T> @NotNull T checkNotNullParam(String name, @Nullable T value) throws IllegalArgumentException {
        checkNotNullParamChecked("name", name);
        if (value == null) {
            throw new IllegalArgumentException("Parameter '%s' may not be null".formatted(name));
        }
        return value;
    }

    /**
     * Validates an identifier usable as a single resource path segment across transports.
     *
     * @param name name of the identifier being checked
     * @param value identifier to validate
     * @return the validated identifier
     * @throws IllegalArgumentException if the identifier is empty or ambiguous
     */
    public static String checkResourceId(String name, @Nullable String value) {
        if (value == null || value.isEmpty() || value.equals(".") || value.equals("..")
                || value.indexOf('/') >= 0 || value.indexOf('\\') >= 0
                || value.indexOf('?') >= 0 || value.indexOf('#') >= 0) {
            throw new IllegalArgumentException("Invalid identifier for '%s'".formatted(name));
        }
        return value;
    }

    private static <T> void checkNotNullParamChecked(final String name, final @Nullable T value) {
        if (value == null) {
            throw new IllegalArgumentException("Parameter '%s' may not be null".formatted(name));
        }
    }

    /**
     * Validates that the given value is a legal JSON-RPC id ({@code null}, {@code String}, or {@code Number}).
     *
     * @param value the id value to validate
     * @throws IllegalArgumentException if the value is not a valid JSON-RPC id type
     */
    public static void isValidJsonRpcId(@Nullable Object value) {
        if (! (value == null || value instanceof String || value instanceof Number)) {
            throw new IllegalArgumentException("JSON-RPC id must be null, a String, or a Number");
        }
    }

}
