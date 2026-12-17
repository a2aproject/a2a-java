package org.a2aproject.sdk.client.transport.grpc.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import io.grpc.CallCredentials;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.stub.AbstractStub;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class GrpcStubMetadataTest {
    private final Channel channel = mock(Channel.class);
    private final TestStub base = new TestStub(channel, CallOptions.DEFAULT);

    @Test
    void attachesMetadataAndCredentialsWhileFilteringReservedAndNullHeaders() {
        CallCredentials credentials = mock(CallCredentials.class);
        Metadata metadata = new Metadata();
        metadata.put(key("a2a-version"), "1.0");
        Map<String, String> headers = new HashMap<>(Map.of("AUTHORIZATION", "stale", "X-Api-Key", "stale-key", "X-Request-Id", "123"));
        headers.put("x-missing", null);

        TestStub configured = GrpcStubMetadata.attach(base, metadata, headers, Set.of("authorization", "x-api-key"), credentials);
        Metadata sent = startCall(configured);

        assertEquals(Set.of("a2a-version", "x-request-id"), sent.keys());
        assertEquals("1.0", sent.get(key("a2a-version")));
        assertEquals("123", sent.get(key("x-request-id")));
        assertSame(credentials, configured.getCallOptions().getCredentials());
        assertNotSame(base, configured);
        assertSame(channel, base.getChannel());
        assertNull(base.getCallOptions().getCredentials());
    }

    @Test
    void preservesApplicationAuthorizationAndExistingCredentialsWhenSdkCredentialsAreAbsent() {
        CallCredentials applicationCredentials = mock(CallCredentials.class);
        TestStub configured = GrpcStubMetadata.attach(base.withCallCredentials(applicationCredentials), new Metadata(),
                Map.of("Authorization", "Bearer application-token"), Set.of(), null);

        Metadata sent = startCall(configured);

        assertEquals("Bearer application-token", sent.get(key("authorization")));
        assertSame(applicationCredentials, configured.getCallOptions().getCredentials());
    }

    @Test
    void attachesPreconfiguredMetadataWhenInterceptorHeadersAreAbsent() {
        Metadata metadata = new Metadata();
        metadata.put(key("a2a-version"), "1.0");

        TestStub configured = GrpcStubMetadata.attach(base, metadata, null, Set.of(), null);

        assertEquals("1.0", startCall(configured).get(key("a2a-version")));
    }

    private Metadata startCall(TestStub stub) {
        MethodDescriptor<String, String> method = mock();
        ClientCall<String, String> call = mock();
        when(channel.newCall(same(method), any(CallOptions.class))).thenReturn(call);
        stub.getChannel().newCall(method, stub.getCallOptions()).start(new ClientCall.Listener<>() {}, new Metadata());
        ArgumentCaptor<Metadata> sent = ArgumentCaptor.forClass(Metadata.class);
        verify(call).start(any(), sent.capture());
        return sent.getValue();
    }

    private static Metadata.Key<String> key(String name) {
        return Metadata.Key.of(name, Metadata.ASCII_STRING_MARSHALLER);
    }

    private static final class TestStub extends AbstractStub<TestStub> {
        private TestStub(Channel channel, CallOptions options) {
            super(channel, options);
        }

        @Override
        protected TestStub build(Channel channel, CallOptions options) {
            return new TestStub(channel, options);
        }
    }
}
