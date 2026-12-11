package org.a2aproject.sdk.client.transport.spi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.a2aproject.sdk.client.transport.spi.interceptors.PayloadAndHeaders;
import org.junit.jupiter.api.Test;

class HttpTransportConfigBuilderTest {

    @Test
    void defaultsDisableRedirects() {
        TestConfig config = new TestConfigBuilder().build();

        assertFalse(config.isFollowRedirects());
        assertEquals(Set.of(), config.getRedirectAllowedHeaders());
    }

    @Test
    void rejectsNullRedirectAllowedHeaders() {
        assertThrows(IllegalArgumentException.class, () -> new TestConfigBuilder().redirectAllowedHeaders(null));
    }

    @Test
    void copiesRedirectAllowedHeaders() {
        Set<String> headers = new HashSet<>(Set.of("X-Tenant-Hint"));
        TestConfigBuilder builder = new TestConfigBuilder().followRedirects(true).redirectAllowedHeaders(headers);
        headers.add("X-Added-To-Builder-Input");
        TestConfig config = builder.build();
        headers.add("X-Added-After-Build");

        assertEquals(Set.of("X-Tenant-Hint"), config.getRedirectAllowedHeaders());
        assertThrows(UnsupportedOperationException.class, () -> config.getRedirectAllowedHeaders().add("X-Other"));
    }

    @Test
    void createsPolicyFromSettings() {
        TestConfig config = new TestConfigBuilder().followRedirects(true)
                .redirectAllowedHeaders(Set.of("X-Tenant-Hint")).build();
        PostRedirectPolicy policy = config.createPostRedirectPolicy();

        assertTrue(policy.allows(new PayloadAndHeaders(new Object(), Map.of("x-tenant-hint", "a"))));
        assertFalse(policy.allows(new PayloadAndHeaders(new Object(), Map.of("X-Other", "a"))));
    }

    private static final class TestConfig extends HttpTransportConfig<ClientTransport> {
        TestConfig(boolean followRedirects, Set<String> redirectAllowedHeaders) {
            super(followRedirects, redirectAllowedHeaders);
        }
    }

    private static final class TestConfigBuilder extends HttpTransportConfigBuilder<TestConfig, TestConfigBuilder> {
        @Override
        public TestConfig build() {
            return new TestConfig(followRedirects, redirectAllowedHeaders);
        }
    }
}
