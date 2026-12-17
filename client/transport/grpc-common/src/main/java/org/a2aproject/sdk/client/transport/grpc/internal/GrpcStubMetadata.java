package org.a2aproject.sdk.client.transport.grpc.internal;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

import io.grpc.CallCredentials;
import io.grpc.Metadata;
import io.grpc.stub.AbstractStub;
import io.grpc.stub.MetadataUtils;
import org.jspecify.annotations.Nullable;

/** Attaches call metadata to blocking and asynchronous gRPC stubs. */
public final class GrpcStubMetadata {
    private GrpcStubMetadata() {
    }

    /**
     * Adds interceptor headers to the call metadata and attaches it to a copy of the stub.
     * Headers reserved for SDK-managed credentials are supplied through call credentials.
     *
     * @param <S> the concrete stub type
     * @param stub the base stub
     * @param metadata the per-call metadata initialized by the transport
     * @param headers the headers from request interceptors, if any
     * @param sdkManagedHeaders lowercase header names reserved for SDK-managed credentials
     * @param credentials the SDK-managed call credentials, if configured
     * @return the configured stub
     */
    public static <S extends AbstractStub<S>> S attach(S stub, Metadata metadata, @Nullable Map<String, String> headers,
            Set<String> sdkManagedHeaders, @Nullable CallCredentials credentials) {
        if (headers != null) {
            for (Map.Entry<String, String> header : headers.entrySet()) {
                String name = header.getKey();
                String value = header.getValue();
                if (value != null && !sdkManagedHeaders.contains(name.toLowerCase(Locale.ROOT))) {
                    Metadata.Key<String> key = Metadata.Key.of(name, Metadata.ASCII_STRING_MARSHALLER);
                    metadata.put(key, value);
                }
            }
        }
        S configuredStub = stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata));
        return credentials == null ? configuredStub : configuredStub.withCallCredentials(credentials);
    }
}
