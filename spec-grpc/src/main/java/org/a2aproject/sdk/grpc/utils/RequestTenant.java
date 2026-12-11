package org.a2aproject.sdk.grpc.utils;

import java.util.Objects;

import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Message;
import com.google.protobuf.MessageOrBuilder;
import org.a2aproject.sdk.spec.util.Utils;
import org.jspecify.annotations.Nullable;

/** Reads and writes the tenant of a current-protocol request. */
public final class RequestTenant {
    private RequestTenant() {
    }

    /**
     * Sets the routed tenant on a request builder.
     *
     * @param request builder with a singular string tenant field
     * @param tenant tenant to set, or null to clear it
     * @throws IllegalArgumentException if the builder has no singular string tenant field
     */
    public static void set(Message.Builder request, @Nullable String tenant) {
        FieldDescriptor field = field(request);
        if (field == null) {
            throw new IllegalArgumentException("Request does not support a tenant");
        }
        request.setField(field, tenant == null ? "" : tenant);
    }

    /** Sets the tenant on a protobuf builder and returns the builder. */
    public static Object setOnBuilder(Object request, @Nullable String tenant) {
        if (!(request instanceof Message.Builder builder)) {
            throw new IllegalArgumentException("Request payload must be a protobuf builder");
        }
        set(builder, tenant);
        return builder;
    }

    /** Rejects tenant changes outside the routing phase. */
    public static void requireUnchanged(Object request, @Nullable String tenant) {
        if (!(request instanceof MessageOrBuilder message)) {
            throw new IllegalArgumentException("Interceptor payload must be a protobuf request");
        }
        FieldDescriptor field = field(message);
        if (field == null) {
            throw new IllegalArgumentException("Interceptor payload must have a string tenant field");
        }
        String actual = (String) message.getField(field);
        if (!Objects.equals(Utils.canonicalizeTenant(tenant), Utils.canonicalizeTenant(actual))) {
            throw new IllegalArgumentException("Only a ClientRoutingInterceptor can change the request tenant");
        }
    }

    /**
     * Checks the tenant and normalizes its spelling on the returned payload.
     *
     * @param request protobuf request or builder
     * @param tenant the selected tenant, or null for an unscoped request
     * @return the request with its canonical tenant; builders remain mutable
     */
    public static Object canonicalizeUnchanged(Object request, @Nullable String tenant) {
        requireUnchanged(request, tenant);
        MessageOrBuilder message = (MessageOrBuilder) request;
        FieldDescriptor field = Objects.requireNonNull(field(message));
        String canonical = Utils.canonicalizeTenant(tenant);
        String expected = canonical == null ? "" : canonical;
        if (expected.equals(message.getField(field))) {
            return request;
        }
        if (request instanceof Message.Builder builder) {
            set(builder, canonical);
            return builder;
        }
        if (request instanceof Message built) {
            Message.Builder builder = built.toBuilder();
            set(builder, canonical);
            return builder.build();
        }
        throw new IllegalArgumentException("Interceptor payload must be a protobuf request or builder");
    }

    private static @Nullable FieldDescriptor field(MessageOrBuilder request) {
        FieldDescriptor field = request.getDescriptorForType().findFieldByName("tenant");
        return field != null && !field.isRepeated() && field.getJavaType() == FieldDescriptor.JavaType.STRING ? field : null;
    }
}
