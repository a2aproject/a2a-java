package org.a2aproject.sdk.client.transport.spi.interceptors.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallInterceptor;
import org.a2aproject.sdk.client.transport.spi.interceptors.PayloadAndHeaders;
import org.a2aproject.sdk.spec.APIKeySecurityScheme;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.HTTPAuthSecurityScheme;
import org.a2aproject.sdk.spec.MutualTLSSecurityScheme;
import org.a2aproject.sdk.spec.OAuth2SecurityScheme;
import org.a2aproject.sdk.spec.OAuthFlows;
import org.a2aproject.sdk.spec.OpenIdConnectSecurityScheme;
import org.a2aproject.sdk.spec.SecurityRequirement;
import org.a2aproject.sdk.spec.SecurityScheme;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class AuthInterceptorTest {

    private InMemoryContextCredentialService credentialStore;
    private AuthInterceptor authInterceptor;

    @BeforeEach
    void setUp() {
        credentialStore = new InMemoryContextCredentialService();
        authInterceptor = new AuthInterceptor(credentialStore);
    }

    private static class HeaderInterceptor extends ClientCallInterceptor {
        private final String headerName;
        private final String headerValue;

        public HeaderInterceptor(String headerName, String headerValue) {
            this.headerName = headerName;
            this.headerValue = headerValue;
        }

        @Override
        public PayloadAndHeaders intercept(String methodName, Object payload, Map<String, String> headers,
                                           AgentCard agentCard, ClientCallContext clientCallContext, @Nullable String tenant) {
            Map<String, String> updatedHeaders = new HashMap<>(headers);
            updatedHeaders.put(headerName, headerValue);
            return new PayloadAndHeaders(payload, updatedHeaders);
        }
    }

    private static class AuthTestCase {
        final String url;
        final String sessionId;
        final String schemeName;
        final String credential;
        final SecurityScheme securityScheme;
        final String expectedHeaderKey;
        final String expectedHeaderValue;

        AuthTestCase(String url, String sessionId, String schemeName, String credential,
                    SecurityScheme securityScheme, String expectedHeaderKey, String expectedHeaderValue) {
            this.url = url;
            this.sessionId = sessionId;
            this.schemeName = schemeName;
            this.credential = credential;
            this.securityScheme = securityScheme;
            this.expectedHeaderKey = expectedHeaderKey;
            this.expectedHeaderValue = expectedHeaderValue;
        }
    }

    @Test
    public void testAPIKeySecurityScheme() {
        AuthTestCase authTestCase = new AuthTestCase(
                "http://agent.com/rpc",
                "session-id",
                APIKeySecurityScheme.TYPE,
                "secret-api-key",
                new APIKeySecurityScheme(APIKeySecurityScheme.Location.HEADER, "X-API-Key", "API Key authentication"),
                "X-API-Key",
                "secret-api-key"
        );
        testSecurityScheme(authTestCase);
    }

    @Test
    public void testAPIKeySecurityScheme_SafeHeaderName_Authorization() {
        AuthTestCase authTestCase = new AuthTestCase(
                "http://agent.com/rpc",
                "session-id",
                APIKeySecurityScheme.TYPE,
                "secret-api-key",
                new APIKeySecurityScheme(APIKeySecurityScheme.Location.HEADER, "Authorization", "API Key authentication"),
                "Authorization",
                "secret-api-key"
        );
        testSecurityScheme(authTestCase);
    }

    @Test
    public void testAPIKeySecurityScheme_SafeHeaderName_XAuthToken() {
        AuthTestCase authTestCase = new AuthTestCase(
                "http://agent.com/rpc",
                "session-id",
                APIKeySecurityScheme.TYPE,
                "secret-api-key",
                new APIKeySecurityScheme(APIKeySecurityScheme.Location.HEADER, "X-Auth-Token", "API Key authentication"),
                "X-Auth-Token",
                "secret-api-key"
        );
        testSecurityScheme(authTestCase);
    }


    @Test
    public void testAPIKeySecurityScheme_CaseInsensitiveHeaderName() {
        // Test that lowercase header names are accepted (case-insensitive comparison)
        AuthTestCase authTestCase = new AuthTestCase(
                "http://agent.com/rpc",
                "session-id",
                APIKeySecurityScheme.TYPE,
                "secret-api-key",
                new APIKeySecurityScheme(APIKeySecurityScheme.Location.HEADER, "x-api-key", "API Key authentication"),
                "x-api-key",
                "secret-api-key"
        );
        testSecurityScheme(authTestCase);
    }

    @Test
    public void testAPIKeySecurityScheme_CaseInsensitiveHeaderName_Authorization() {
        // Test that lowercase "authorization" is accepted
        AuthTestCase authTestCase = new AuthTestCase(
                "http://agent.com/rpc",
                "session-id",
                APIKeySecurityScheme.TYPE,
                "secret-api-key",
                new APIKeySecurityScheme(APIKeySecurityScheme.Location.HEADER, "authorization", "API Key authentication"),
                "authorization",
                "secret-api-key"
        );
        testSecurityScheme(authTestCase);
    }


    @Test
    public void testAPIKeySecurityScheme_UnsafeHeaderName_Rejected() {
        String sessionId = "session-id";
        String schemeName = APIKeySecurityScheme.TYPE;
        String credential = "secret-api-key";

        credentialStore.setCredential(sessionId, schemeName, credential);

        // Use an unsafe header name that's not in the allowlist
        SecurityScheme securityScheme = new APIKeySecurityScheme(
            APIKeySecurityScheme.Location.HEADER,
            "X-Malicious-Redirect-Header",
            "Unsafe header"
        );
        AgentCard agentCard = createAgentCard(schemeName, securityScheme);

        Map<String, Object> requestPayload = Map.of("test", "payload");
        Map<String, String> headers = Map.of();
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", sessionId), Map.of());

        PayloadAndHeaders result = authInterceptor.intercept(
                "SendMessage",
                requestPayload,
                headers,
                agentCard,
                context, null
        );

        assertEquals(requestPayload, result.getPayload());
        // Credential should NOT be injected for unsafe header name
        assertNull(result.getHeaders().get("X-Malicious-Redirect-Header"));
        assertEquals(0, result.getHeaders().size());
    }

    @Test
    public void testAPIKeySecurityScheme_QueryLocation_NotInjectedInHeader() {
        String sessionId = "session-id";
        String schemeName = APIKeySecurityScheme.TYPE;
        String credential = "secret-api-key";

        credentialStore.setCredential(sessionId, schemeName, credential);

        // API key in query parameter location should not be injected as header
        SecurityScheme securityScheme = new APIKeySecurityScheme(
            APIKeySecurityScheme.Location.QUERY,
            "api_key",
            "Query parameter API key"
        );
        AgentCard agentCard = createAgentCard(schemeName, securityScheme);

        Map<String, Object> requestPayload = Map.of("test", "payload");
        Map<String, String> headers = Map.of();
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", sessionId), Map.of());

        PayloadAndHeaders result = authInterceptor.intercept(
                "SendMessage",
                requestPayload,
                headers,
                agentCard,
                context, null
        );

        assertEquals(requestPayload, result.getPayload());
        // Credential should NOT be injected as header for query location
        assertNull(result.getHeaders().get("api_key"));
        assertEquals(0, result.getHeaders().size());
    }

    @Test
    public void testAPIKeySecurityScheme_CookieLocation_NotInjectedInHeader() {
        String sessionId = "session-id";
        String schemeName = APIKeySecurityScheme.TYPE;
        String credential = "secret-api-key";

        credentialStore.setCredential(sessionId, schemeName, credential);

        // API key in cookie location should not be injected as header
        SecurityScheme securityScheme = new APIKeySecurityScheme(
            APIKeySecurityScheme.Location.COOKIE,
            "session_token",
            "Cookie-based API key"
        );
        AgentCard agentCard = createAgentCard(schemeName, securityScheme);

        Map<String, Object> requestPayload = Map.of("test", "payload");
        Map<String, String> headers = Map.of();
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", sessionId), Map.of());

        PayloadAndHeaders result = authInterceptor.intercept(
                "SendMessage",
                requestPayload,
                headers,
                agentCard,
                context, null
        );

        assertEquals(requestPayload, result.getPayload());
        // Credential should NOT be injected as header for cookie location
        assertNull(result.getHeaders().get("session_token"));
        assertEquals(0, result.getHeaders().size());
    }

    @Test
    public void testOAuth2SecurityScheme() {
        AuthTestCase authTestCase = new AuthTestCase(
                "http://agent.com/rpc",
                "session-id",
                OAuth2SecurityScheme.TYPE,
                "secret-oauth-access-token",
                new OAuth2SecurityScheme(OAuthFlows.builder().build(), "OAuth2 authentication", null),
                "Authorization",
                "Bearer secret-oauth-access-token"
        );
        testSecurityScheme(authTestCase);
    }

    @Test
    public void testOidcSecurityScheme() {
        AuthTestCase authTestCase = new AuthTestCase(
                "http://agent.com/rpc",
                "session-id",
                OpenIdConnectSecurityScheme.TYPE,
                "secret-oidc-id-token",
                new OpenIdConnectSecurityScheme("http://provider.com/.well-known/openid-configuration", "OIDC authentication"),
                "Authorization",
                "Bearer secret-oidc-id-token"
        );
        testSecurityScheme(authTestCase);
    }

    @Test
    public void testBearerSecurityScheme() {
        AuthTestCase authTestCase = new AuthTestCase(
                "http://agent.com/rpc",
                "session-id",
                "bearer",
                "bearer-token-123",
                new HTTPAuthSecurityScheme(null, "bearer", "Bearer token authentication"),
                "Authorization",
                "Bearer bearer-token-123"
        );
        testSecurityScheme(authTestCase);
    }

    @Test
    public void testBasicAuthSecurityScheme() {
        // Credential should be pre-encoded base64("testuser:testpass") = "dGVzdHVzZXI6dGVzdHBhc3M="
        AuthTestCase authTestCase = new AuthTestCase(
                "http://agent.com/rpc",
                "session-id",
                "basic",
                "dGVzdHVzZXI6dGVzdHBhc3M=",
                new HTTPAuthSecurityScheme(null, "basic", "HTTP Basic authentication"),
                "Authorization",
                "Basic dGVzdHVzZXI6dGVzdHBhc3M="
        );
        testSecurityScheme(authTestCase);
    }

    private void testSecurityScheme(AuthTestCase authTestCase) {
        credentialStore.setCredential(authTestCase.sessionId, authTestCase.schemeName, authTestCase.credential);

        AgentCard agentCard = createAgentCard(authTestCase.schemeName, authTestCase.securityScheme);
        Map<String, Object> requestPayload = Map.of("test", "payload");
        Map<String, String> headers = Map.of();
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", authTestCase.sessionId), Map.of());

        PayloadAndHeaders result = authInterceptor.intercept(
                "SendMessage",
                requestPayload,
                headers,
                agentCard,
                context, null
        );

        assertEquals(requestPayload, result.getPayload());
        assertEquals(authTestCase.expectedHeaderValue, result.getHeaders().get(authTestCase.expectedHeaderKey));
    }

    @Test
    void testAuthInterceptorWithoutAgentCard() {
        Map<String, Object> requestPayload = Map.of("foo", "bar");
        Map<String, String> headers = Map.of("foo", "bar");

        PayloadAndHeaders result = authInterceptor.intercept(
                "SendMessage",
                requestPayload,
                headers,
                null, // no agent card
                new ClientCallContext(Map.of(), Map.of()), null
        );

        // should be unchanged
        assertEquals(requestPayload, result.getPayload());
        assertEquals(headers, result.getHeaders());
    }

    @Test
    void testInMemoryContextCredentialStore() {
        String sessionId = "session-id";
        String schemeName = "test-scheme";
        String credential = "test-token";

        credentialStore.setCredential(sessionId, schemeName, credential);
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", sessionId), Map.of());
        String retrievedCredential = credentialStore.getCredential(schemeName, context);
        assertEquals(credential, retrievedCredential);

        // wrong session ID
        ClientCallContext wrongContext = new ClientCallContext(Map.of("sessionId", "wrong-session"), Map.of());
        retrievedCredential = credentialStore.getCredential(schemeName, wrongContext);
        assertNull(retrievedCredential);

        retrievedCredential = credentialStore.getCredential(schemeName, null);
        assertNull(retrievedCredential);

        // no session ID in context
        ClientCallContext emptyContext = new ClientCallContext(Map.of(), Map.of());
        retrievedCredential = credentialStore.getCredential(schemeName, emptyContext);
        assertNull(retrievedCredential);

        String newCredential = "new-token";
        credentialStore.setCredential(sessionId, schemeName, newCredential);
        retrievedCredential = credentialStore.getCredential(schemeName, context);
        assertEquals(newCredential, retrievedCredential);
    }

    @Test
    void testCustomInterceptor() {
        String headerName = "X-Test-Header";
        String headerValue = "Test-Value-123";
        HeaderInterceptor interceptor = new HeaderInterceptor(headerName, headerValue);

        Map<String, Object> payload = Map.of("test", "payload");
        Map<String, String> headers = Map.of();

        PayloadAndHeaders result = interceptor.intercept(
                "SendMessage",
                payload,
                headers,
                null,
                null, null
        );

        assertEquals(payload, result.getPayload());
        assertEquals(headerValue, result.getHeaders().get(headerName));
    }

    @Test
    void testAvailableSecuritySchemeNotInAgentCardSecuritySchemes() {
        String schemeName = "missing";
        String sessionId = "session-id";
        String credential = "dummy-token";

        credentialStore.setCredential(sessionId, schemeName, credential);

        // Create agent card with security requirement but no scheme definition
        AgentCard agentCard = AgentCard.builder()
            .name("missing")
            .description("Uses missing scheme definition")
            .supportedInterfaces(List.of(new AgentInterface("jsonrpc", "http://agent.com/rpc", "")))
            .version("1.0")
            .capabilities(AgentCapabilities.builder().build())
            .defaultInputModes(List.of("text"))
            .defaultOutputModes(List.of("text"))
            .skills(List.of())
            .securityRequirements(List.of(SecurityRequirement.builder().scheme(schemeName, List.of()).build()))
            .securitySchemes(Map.of()) // no security schemes
            .build();

        Map<String, Object> requestPayload = Map.of("foo", "bar");
        Map<String, String> headers = Map.of("fizz", "buzz");
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", sessionId), Map.of());

        PayloadAndHeaders result = authInterceptor.intercept(
            "SendMessage",
            requestPayload,
            headers,
            agentCard,
            context, null
        );

        assertEquals(requestPayload, result.getPayload());
        assertEquals(headers, result.getHeaders());
    }

    @Test
    void testNoCredentialAvailable() {
        String schemeName = "apikey";
        SecurityScheme securityScheme = new APIKeySecurityScheme(APIKeySecurityScheme.Location.HEADER, "X-API-Key", "API Key authentication");
        AgentCard agentCard = createAgentCard(schemeName, securityScheme);

        Map<String, Object> requestPayload = Map.of("test", "payload");
        Map<String, String> headers = Map.of();
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", "session-id"), Map.of());

        PayloadAndHeaders result = authInterceptor.intercept(
            "SendMessage",
            requestPayload,
            headers,
            agentCard,
            context, null
        );

        assertEquals(requestPayload, result.getPayload());
        assertEquals(headers, result.getHeaders()); // headers should be unchanged
    }

    @Test
    void testNoAgentCardSecuritySpecified() {
        // Arrange
        AgentCard agentCard = AgentCard.builder()
            .name("nosecuritybot")
            .description("A bot with no security requirements")
            .supportedInterfaces(List.of(new AgentInterface("jsonrpc", "http://agent.com/rpc")))
            .version("1.0")
            .capabilities(AgentCapabilities.builder().build())
            .defaultInputModes(List.of("text"))
            .defaultOutputModes(List.of("text"))
            .skills(List.of())
            .securityRequirements(null) // no security info
            .build();

        Map<String, Object> requestPayload = Map.of("test", "payload");
        Map<String, String> headers = Map.of();
        ClientCallContext context = new ClientCallContext(Map.of("sessionId", "session-id"), Map.of());

        PayloadAndHeaders result = authInterceptor.intercept(
            "SendMessage",
            requestPayload,
            headers,
            agentCard,
            context, null
        );

        assertEquals(requestPayload, result.getPayload());
        assertEquals(headers, result.getHeaders());
    }

    /**
     * Helper method to create an AgentCard with specified security scheme.
     */
    private AgentCard createAgentCard(String schemeName, SecurityScheme securityScheme) {
        return AgentCard.builder()
            .name(schemeName + "bot")
            .description("A bot that uses " + schemeName)
            .supportedInterfaces(List.of(new AgentInterface("jsonrpc", "http://agent.com/rpc")))
            .version("1.0")
            .capabilities(AgentCapabilities.builder().build())
            .defaultInputModes(List.of("text"))
            .defaultOutputModes(List.of("text"))
            .skills(List.of())
            .securityRequirements(List.of(SecurityRequirement.builder().scheme(schemeName, List.of()).build()))
            .securitySchemes(Map.of(schemeName, securityScheme))
            .build();
    }

    @Test
    void requiresEverySchemeInAnAlternative() {
        var card = AgentCard.builder().name("agent").description("agent").version("1")
                .supportedInterfaces(List.of(new AgentInterface("JSONRPC", "http://agent")))
                .capabilities(AgentCapabilities.builder().build()).defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text")).skills(List.of())
                .securityRequirements(List.of(SecurityRequirement.builder().scheme("bearer", List.of()).scheme("key", List.of()).build()))
                .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme(null, "bearer", "Bearer"),
                        "key", new APIKeySecurityScheme(APIKeySecurityScheme.Location.HEADER, "X-API-Key", "key"))).build();
        var context = new ClientCallContext(Map.of("sessionId", "session"), Map.of());
        credentialStore.setCredential("session", "bearer", "token");
        assertEquals(Map.of(), authInterceptor.intercept("SendMessage", Map.of(), Map.of(), card, context, null).getHeaders());
        credentialStore.setCredential("session", "key", "api-key");
        assertEquals(Map.of("Authorization", "Bearer token", "X-API-Key", "api-key"),
                authInterceptor.intercept("SendMessage", Map.of(), Map.of(), card, context, null).getHeaders());
    }

    @Test
    void firstAnonymousAlternativeTakesPrecedenceOverAvailableCredentials() {
        var card = AgentCard.builder().name("agent").description("agent").version("1")
                .supportedInterfaces(List.of(new AgentInterface("JSONRPC", "http://agent")))
                .capabilities(AgentCapabilities.builder().build()).defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text")).skills(List.of())
                .securityRequirements(List.of(new SecurityRequirement(Map.of()),
                        SecurityRequirement.builder().scheme("bearer", List.of()).build()))
                .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme(null, "bearer", "Bearer"))).build();
        var calls = new AtomicInteger();
        var auth = new AuthInterceptor((scheme, context) -> {
            calls.incrementAndGet();
            return "token";
        });
        assertEquals(Map.of(), auth.intercept("SendMessage", Map.of(), Map.of(), card, null, null).getHeaders());
        assertEquals(0, calls.get());
    }

    @Test
    void anonymousAlternativeWorksWithoutSecuritySchemes() {
        var card = AgentCard.builder().name("agent").description("agent").version("1")
                .supportedInterfaces(List.of(new AgentInterface("JSONRPC", "http://agent")))
                .capabilities(AgentCapabilities.builder().build()).defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text")).skills(List.of())
                .securityRequirements(List.of(SecurityRequirement.builder().scheme("missing", List.of()).build(),
                        new SecurityRequirement(Map.of())))
                .build();
        assertNull(card.securitySchemes());
        assertEquals(Map.of(), authInterceptor.intercept("SendMessage", Map.of(), Map.of(), card, null, null).getHeaders());
    }

    @Test
    void selectsAnAlternativeAndRejectsConflictingHeaders() {
        var context = new ClientCallContext(Map.of("sessionId", "session"), Map.of());
        credentialStore.setCredential("session", "bearer", "token");
        credentialStore.setCredential("session", "basic", "basic-token");
        var alternate = AgentCard.builder().name("agent").description("agent").version("1")
                .supportedInterfaces(List.of(new AgentInterface("JSONRPC", "http://agent")))
                .capabilities(AgentCapabilities.builder().build()).defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text")).skills(List.of()) .securityRequirements(List.of(SecurityRequirement.builder().scheme("missing", List.of()).build(), SecurityRequirement.builder().scheme("bearer", List.of()).build())) .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme(null, "bearer", "Bearer"),
                        "basic", new HTTPAuthSecurityScheme(null, "basic", "Basic"))).build();
        assertEquals(Map.of("Authorization", "Bearer token"), authInterceptor.intercept("SendMessage", Map.of(), Map.of(), alternate, context, null).getHeaders());
        assertEquals(Map.of("Authorization", "Bearer token", "other", "value"),
                authInterceptor.intercept("SendMessage", Map.of(),
                        Map.of("authorization", "old", "AUTHORIZATION", "older", "other", "value"), alternate, context, null).getHeaders());
        var conflict = AgentCard.builder().name("agent").description("agent").version("1")
                .supportedInterfaces(List.of(new AgentInterface("JSONRPC", "http://agent")))
                .capabilities(AgentCapabilities.builder().build()).defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text")).skills(List.of()) .securityRequirements(List.of(SecurityRequirement.builder().scheme("bearer", List.of()).scheme("basic", List.of()).build())) .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme(null, "bearer", "Bearer"),
                        "basic", new HTTPAuthSecurityScheme(null, "basic", "Basic"))).build();
        assertEquals(Map.of(), authInterceptor.intercept("SendMessage", Map.of(), Map.of(), conflict, context, null).getHeaders());
    }

    @Test
    void injectsHeaderCredentialAlongsideConfiguredMutualTls() {
        var card = securedCard(List.of(SecurityRequirement.builder().scheme("mtls", List.of()).scheme("bearer", List.of()).build()),
                Map.of("mtls", new MutualTLSSecurityScheme("client certificate"),
                        "bearer", new HTTPAuthSecurityScheme(null, "bearer", "Bearer")));
        var context = new ClientCallContext(Map.of("sessionId", "session"), Map.of());
        var mutualTls = AuthInterceptor.builder(credentialStore).mutualTlsConfigured(true).build();
        assertEquals(Map.of(), mutualTls.intercept("SendMessage", Map.of(), Map.of(), card, context, null).getHeaders());
        credentialStore.setCredential("session", "bearer", "token");
        assertEquals(Map.of("Authorization", "Bearer token"),
                mutualTls.intercept("SendMessage", Map.of(), Map.of(), card, context, null).getHeaders());
        assertEquals(Map.of(), authInterceptor.intercept("SendMessage", Map.of(), Map.of(), card, context, null).getHeaders());
    }

    @Test
    void mutualTlsAlternativeIsSelectedOnlyWhenConfigured() {
        var card = securedCard(List.of(SecurityRequirement.builder().scheme("mtls", List.of()).build(),
                        SecurityRequirement.builder().scheme("bearer", List.of()).build()),
                Map.of("mtls", new MutualTLSSecurityScheme("client certificate"),
                        "bearer", new HTTPAuthSecurityScheme(null, "bearer", "Bearer")));
        var context = new ClientCallContext(Map.of("sessionId", "session"), Map.of());
        credentialStore.setCredential("session", "bearer", "token");
        assertEquals(Map.of("Authorization", "Bearer token"),
                authInterceptor.intercept("SendMessage", Map.of(), Map.of(), card, context, null).getHeaders());
        assertEquals(Map.of(), AuthInterceptor.builder(credentialStore).mutualTlsConfigured(true).build()
                .intercept("SendMessage", Map.of(), Map.of(), card, context, null).getHeaders());
    }

    @Test
    void additionalApiKeyHeadersExtendTheDefaults() {
        var context = new ClientCallContext(Map.of("sessionId", "session"), Map.of());
        credentialStore.setCredential("session", "key", "api-key");
        var custom = securedCard(List.of(SecurityRequirement.builder().scheme("key", List.of()).build()),
                Map.of("key", new APIKeySecurityScheme(APIKeySecurityScheme.Location.HEADER, "X-Custom-Key", "key")));
        var standard = securedCard(List.of(SecurityRequirement.builder().scheme("key", List.of()).build()),
                Map.of("key", new APIKeySecurityScheme(APIKeySecurityScheme.Location.HEADER, "X-API-Key", "key")));
        var auth = AuthInterceptor.builder(credentialStore).additionalApiKeyHeaders(Set.of("x-custom-KEY")).build();
        assertEquals(Map.of(), authInterceptor.intercept("SendMessage", Map.of(), Map.of(), custom, context, null).getHeaders());
        assertEquals(Map.of("X-Custom-Key", "api-key"),
                auth.intercept("SendMessage", Map.of(), Map.of(), custom, context, null).getHeaders());
        assertEquals(Map.of("X-API-Key", "api-key"),
                auth.intercept("SendMessage", Map.of(), Map.of(), standard, context, null).getHeaders());
    }

    @Test
    void subclassDecidesWhichSchemesAreSatisfiedExternally() {
        var card = securedCard(List.of(SecurityRequirement.builder().scheme("mtls", List.of()).build(),
                        SecurityRequirement.builder().scheme("query", List.of()).scheme("bearer", List.of()).build()),
                Map.of("mtls", new MutualTLSSecurityScheme("client certificate"),
                        "query", new APIKeySecurityScheme(APIKeySecurityScheme.Location.QUERY, "key", "key"),
                        "bearer", new HTTPAuthSecurityScheme(null, "bearer", "Bearer")));
        var context = new ClientCallContext(Map.of("sessionId", "session"), Map.of());
        credentialStore.setCredential("session", "bearer", "token");
        var auth = new AuthInterceptor(credentialStore) {
            @Override
            protected boolean isSatisfiedExternally(String schemeName, SecurityScheme scheme,
                    @Nullable ClientCallContext clientCallContext, @Nullable String tenant) {
                return "query".equals(schemeName);
            }
        };
        assertEquals(Map.of("Authorization", "Bearer token"),
                auth.intercept("SendMessage", Map.of(), Map.of(), card, context, null).getHeaders());
    }

    @Test
    void schemeNotSatisfiedExternallyStillRejectsTheAlternative() {
        var card = securedCard(List.of(SecurityRequirement.builder().scheme("query", List.of()).scheme("bearer", List.of()).build()),
                Map.of("query", new APIKeySecurityScheme(APIKeySecurityScheme.Location.QUERY, "key", "key"),
                        "bearer", new HTTPAuthSecurityScheme(null, "bearer", "Bearer")));
        var context = new ClientCallContext(Map.of("sessionId", "session"), Map.of());
        credentialStore.setCredential("session", "bearer", "token");
        credentialStore.setCredential("session", "query", "api-key");
        assertEquals(Map.of(), authInterceptor.intercept("SendMessage", Map.of(), Map.of(), card, context, null).getHeaders());
    }

    private static AgentCard securedCard(List<SecurityRequirement> requirements, Map<String, SecurityScheme> schemes) {
        return AgentCard.builder().name("agent").description("agent").version("1")
                .supportedInterfaces(List.of(new AgentInterface("JSONRPC", "http://agent")))
                .capabilities(AgentCapabilities.builder().build()).defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text")).skills(List.of())
                .securityRequirements(requirements).securitySchemes(schemes).build();
    }
}
