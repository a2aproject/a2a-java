package org.a2aproject.sdk.compat03.client.transport.spi.interceptors.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.ClientCallContext_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.ClientCallInterceptor_v0_3;
import org.a2aproject.sdk.compat03.client.transport.spi.interceptors.PayloadAndHeaders_v0_3;
import org.a2aproject.sdk.compat03.spec.APIKeySecurityScheme_v0_3;
import org.a2aproject.sdk.compat03.spec.AgentCapabilities_v0_3;
import org.a2aproject.sdk.compat03.spec.AgentCard_v0_3;
import org.a2aproject.sdk.compat03.spec.HTTPAuthSecurityScheme_v0_3;
import org.a2aproject.sdk.compat03.spec.MutualTLSSecurityScheme_v0_3;
import org.a2aproject.sdk.compat03.spec.OAuth2SecurityScheme_v0_3;
import org.a2aproject.sdk.compat03.spec.OAuthFlows_v0_3;
import org.a2aproject.sdk.compat03.spec.OpenIdConnectSecurityScheme_v0_3;
import org.a2aproject.sdk.compat03.spec.SecurityScheme_v0_3;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class AuthInterceptor_v0_3_Test {

    private InMemoryContextCredentialService_v0_3 credentialStore;
    private AuthInterceptor_v0_3 authInterceptor;

    @BeforeEach
    void setUp() {
        credentialStore = new InMemoryContextCredentialService_v0_3();
        authInterceptor = new AuthInterceptor_v0_3(credentialStore);
    }

    private static class HeaderInterceptor extends ClientCallInterceptor_v0_3 {
        private final String headerName;
        private final String headerValue;

        public HeaderInterceptor(String headerName, String headerValue) {
            this.headerName = headerName;
            this.headerValue = headerValue;
        }

        @Override
        public PayloadAndHeaders_v0_3 intercept(String methodName, Object payload, Map<String, String> headers,
                                                AgentCard_v0_3 agentCard, ClientCallContext_v0_3 clientCallContext) {
            Map<String, String> updatedHeaders = new HashMap<>(headers);
            updatedHeaders.put(headerName, headerValue);
            return new PayloadAndHeaders_v0_3(payload, updatedHeaders);
        }
    }

    private static class AuthTestCase {
        final String url;
        final String sessionId;
        final String schemeName;
        final String credential;
        final SecurityScheme_v0_3 securityScheme;
        final String expectedHeaderKey;
        final String expectedHeaderValue;

        AuthTestCase(String url, String sessionId, String schemeName, String credential,
                     SecurityScheme_v0_3 securityScheme, String expectedHeaderKey, String expectedHeaderValue) {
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
                APIKeySecurityScheme_v0_3.TYPE,
                "secret-api-key",
                new APIKeySecurityScheme_v0_3("header", "X-API-Key", "API Key authentication"),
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
                APIKeySecurityScheme_v0_3.TYPE,
                "secret-api-key",
                new APIKeySecurityScheme_v0_3("header", "Authorization", "API Key authentication"),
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
                APIKeySecurityScheme_v0_3.TYPE,
                "secret-api-key",
                new APIKeySecurityScheme_v0_3("header", "X-Auth-Token", "API Key authentication"),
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
                APIKeySecurityScheme_v0_3.TYPE,
                "secret-api-key",
                new APIKeySecurityScheme_v0_3("header", "x-api-key", "API Key authentication"),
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
                APIKeySecurityScheme_v0_3.TYPE,
                "secret-api-key",
                new APIKeySecurityScheme_v0_3("header", "authorization", "API Key authentication"),
                "authorization",
                "secret-api-key"
        );
        testSecurityScheme(authTestCase);
    }

    @Test
    public void testAPIKeySecurityScheme_UnsafeHeaderName_Rejected() {
        String sessionId = "session-id";
        String schemeName = APIKeySecurityScheme_v0_3.TYPE;
        String credential = "secret-api-key";

        credentialStore.setCredential("https://agent.example", sessionId, schemeName, credential);

        // Use an unsafe header name that's not in the allowlist
        SecurityScheme_v0_3 securityScheme = new APIKeySecurityScheme_v0_3(
            "header",
            "X-Malicious-Redirect-Header",
            "Unsafe header"
        );
        AgentCard_v0_3 agentCard = createAgentCard(schemeName, securityScheme);

        Map<String, Object> requestPayload = Map.of("test", "payload");
        Map<String, String> headers = Map.of();
        ClientCallContext_v0_3 context = new ClientCallContext_v0_3(Map.of("sessionId", sessionId), Map.of());

        PayloadAndHeaders_v0_3 result = authInterceptor.intercept(
                "https://agent.example",
                "message/send",
                requestPayload,
                headers,
                agentCard,
                context
        );

        assertEquals(requestPayload, result.getPayload());
        // Credential should NOT be injected for unsafe header name
        assertNull(result.getHeaders().get("X-Malicious-Redirect-Header"));
        assertEquals(0, result.getHeaders().size());
    }

    @Test
    public void testAPIKeySecurityScheme_QueryLocation_NotInjectedInHeader() {
        String sessionId = "session-id";
        String schemeName = APIKeySecurityScheme_v0_3.TYPE;
        String credential = "secret-api-key";

        credentialStore.setCredential("https://agent.example", sessionId, schemeName, credential);

        // API key in query parameter location should not be injected as header
        SecurityScheme_v0_3 securityScheme = new APIKeySecurityScheme_v0_3(
            "query",
            "api_key",
            "Query parameter API key"
        );
        AgentCard_v0_3 agentCard = createAgentCard(schemeName, securityScheme);

        Map<String, Object> requestPayload = Map.of("test", "payload");
        Map<String, String> headers = Map.of();
        ClientCallContext_v0_3 context = new ClientCallContext_v0_3(Map.of("sessionId", sessionId), Map.of());

        PayloadAndHeaders_v0_3 result = authInterceptor.intercept(
                "https://agent.example",
                "message/send",
                requestPayload,
                headers,
                agentCard,
                context
        );

        assertEquals(requestPayload, result.getPayload());
        // Credential should NOT be injected as header for query location
        assertNull(result.getHeaders().get("api_key"));
        assertEquals(0, result.getHeaders().size());
    }

    @Test
    public void testAPIKeySecurityScheme_CookieLocation_NotInjectedInHeader() {
        String sessionId = "session-id";
        String schemeName = APIKeySecurityScheme_v0_3.TYPE;
        String credential = "secret-api-key";

        credentialStore.setCredential("https://agent.example", sessionId, schemeName, credential);

        // API key in cookie location should not be injected as header
        SecurityScheme_v0_3 securityScheme = new APIKeySecurityScheme_v0_3(
            "cookie",
            "session_token",
            "Cookie-based API key"
        );
        AgentCard_v0_3 agentCard = createAgentCard(schemeName, securityScheme);

        Map<String, Object> requestPayload = Map.of("test", "payload");
        Map<String, String> headers = Map.of();
        ClientCallContext_v0_3 context = new ClientCallContext_v0_3(Map.of("sessionId", sessionId), Map.of());

        PayloadAndHeaders_v0_3 result = authInterceptor.intercept(
                "https://agent.example",
                "message/send",
                requestPayload,
                headers,
                agentCard,
                context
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
                OAuth2SecurityScheme_v0_3.TYPE,
                "secret-oauth-access-token",
                new OAuth2SecurityScheme_v0_3(new OAuthFlows_v0_3.Builder().build(), "OAuth2 authentication", null),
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
                OpenIdConnectSecurityScheme_v0_3.TYPE,
                "secret-oidc-id-token",
                new OpenIdConnectSecurityScheme_v0_3("http://provider.com/.well-known/openid-configuration", "OIDC authentication"),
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
                new HTTPAuthSecurityScheme_v0_3(null, "bearer", "Bearer token authentication"),
                "Authorization",
                "Bearer bearer-token-123"
        );
        testSecurityScheme(authTestCase);
    }

    private void testSecurityScheme(AuthTestCase authTestCase) {
        credentialStore.setCredential("https://agent.example", authTestCase.sessionId, authTestCase.schemeName, authTestCase.credential);

        AgentCard_v0_3 agentCard = createAgentCard(authTestCase.schemeName, authTestCase.securityScheme);
        Map<String, Object> requestPayload = Map.of("test", "payload");
        Map<String, String> headers = Map.of();
        ClientCallContext_v0_3 context = new ClientCallContext_v0_3(Map.of("sessionId", authTestCase.sessionId), Map.of());

        PayloadAndHeaders_v0_3 result = authInterceptor.intercept(
                "https://agent.example",
                "message/send",
                requestPayload,
                headers,
                agentCard,
                context
        );

        assertEquals(requestPayload, result.getPayload());
        assertEquals(authTestCase.expectedHeaderValue, result.getHeaders().get(authTestCase.expectedHeaderKey));
    }

    @Test
    void testAuthInterceptorWithoutAgentCard() {
        Map<String, Object> requestPayload = Map.of("foo", "bar");
        Map<String, String> headers = Map.of("foo", "bar");

        PayloadAndHeaders_v0_3 result = authInterceptor.intercept(
                "https://agent.example",
                "message/send",
                requestPayload,
                headers,
                null, // no agent card
                new ClientCallContext_v0_3(Map.of(), Map.of())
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

        credentialStore.setCredential("https://agent.example", sessionId, schemeName, credential);
        ClientCallContext_v0_3 context = new ClientCallContext_v0_3(Map.of("sessionId", sessionId), Map.of());
        String retrievedCredential = credentialStore.getCredential("https://agent.example", schemeName, context);
        assertEquals(credential, retrievedCredential);

        // wrong session ID
        ClientCallContext_v0_3 wrongContext = new ClientCallContext_v0_3(Map.of("sessionId", "wrong-session"), Map.of());
        retrievedCredential = credentialStore.getCredential("https://agent.example", schemeName, wrongContext);
        assertNull(retrievedCredential);

        retrievedCredential = credentialStore.getCredential("https://agent.example", schemeName, null);
        assertNull(retrievedCredential);

        // no session ID in context
        ClientCallContext_v0_3 emptyContext = new ClientCallContext_v0_3(Map.of(), Map.of());
        retrievedCredential = credentialStore.getCredential("https://agent.example", schemeName, emptyContext);
        assertNull(retrievedCredential);

        String newCredential = "new-token";
        credentialStore.setCredential("https://agent.example", sessionId, schemeName, newCredential);
        retrievedCredential = credentialStore.getCredential("https://agent.example", schemeName, context);
        assertEquals(newCredential, retrievedCredential);
    }

    @Test
    void testCredentialsAreBoundToDestination() {
        String destination = "https://agent-a.example";
        String other = "https://agent-b.example";
        String scheme = "bearer";
        credentialStore.setCredential(destination, "session", scheme, "token-a");
        ClientCallContext_v0_3 context = new ClientCallContext_v0_3(Map.of("sessionId", "session"), Map.of());
        AgentCard_v0_3 card = createAgentCard(scheme, new HTTPAuthSecurityScheme_v0_3(null, "bearer", "Bearer"));

        assertEquals("Bearer token-a", authInterceptor.intercept(destination, "message/send", Map.of(), Map.of(), card, context)
                .getHeaders().get("Authorization"));
        assertNull(authInterceptor.intercept(other, "message/send", Map.of(), Map.of(), card, context)
                .getHeaders().get("Authorization"));
        assertNull(authInterceptor.intercept("message/send", Map.of(), Map.of(), card, context)
                .getHeaders().get("Authorization"));
        assertNull(credentialStore.getCredential(null, scheme, context));
        assertNull(credentialStore.getCredential(" ", scheme, context));
        credentialStore.setCredential(other, "session", scheme, "token-b");
        assertEquals("Bearer token-b", authInterceptor.intercept(other, "message/send", Map.of(), Map.of(), card, context)
                .getHeaders().get("Authorization"));
    }

    @Test
    void requiresEverySchemeInAnAlternative() {
        AgentCard_v0_3 card = new AgentCard_v0_3.Builder().name("agent").description("agent").version("1").url("http://agent")
                .capabilities(new AgentCapabilities_v0_3.Builder().build()).defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text")).skills(List.of())
                .security(List.of(Map.of("bearer", List.of(), "key", List.of())))
                .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme_v0_3(null, "bearer", "Bearer"),
                        "key", new APIKeySecurityScheme_v0_3("header", "X-API-Key", "key"))).build();
        ClientCallContext_v0_3 context = new ClientCallContext_v0_3(Map.of("sessionId", "session"), Map.of());
        credentialStore.setCredential("agent", "session", "bearer", "token");
        assertNull(authInterceptor.resolveCredentials("agent", card, context));
        credentialStore.setCredential("agent", "session", "key", "api-key");
        assertEquals(Map.of("Authorization", "Bearer token", "X-API-Key", "api-key"),
                authInterceptor.resolveCredentials("agent", card, context));
    }

    @Test
    void firstAnonymousAlternativeTakesPrecedenceOverAvailableCredentials() {
        AgentCard_v0_3 card = new AgentCard_v0_3.Builder().name("agent").description("agent").url("http://agent").version("1")
                .capabilities(new AgentCapabilities_v0_3.Builder().build()).defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text")).skills(List.of())
                .security(List.of(Map.of(), Map.of("bearer", List.of())))
                .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme_v0_3(null, "bearer", "Bearer"))).build();
        AtomicInteger calls = new AtomicInteger();
        AuthInterceptor_v0_3 auth = new AuthInterceptor_v0_3((destination, scheme, context) -> {
            calls.incrementAndGet();
            return "token";
        });
        assertEquals(Map.of(), auth.resolveCredentials("agent", card, null));
        assertEquals(0, calls.get());
    }

    @Test
    void anonymousAlternativeWorksWithoutSecuritySchemes() {
        AgentCard_v0_3 card = new AgentCard_v0_3.Builder().name("agent").description("agent").url("http://agent").version("1")
                .capabilities(new AgentCapabilities_v0_3.Builder().build()).defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text")).skills(List.of())
                .security(List.of(Map.of("missing", List.of()), Map.of()))
                .build();
        assertNull(card.securitySchemes());
        assertEquals(Map.of(), authInterceptor.resolveCredentials("agent", card, null));
    }

    @Test
    void selectsAnAlternativeAndRejectsConflictingHeaders() {
        ClientCallContext_v0_3 context = new ClientCallContext_v0_3(Map.of("sessionId", "session"), Map.of());
        credentialStore.setCredential("agent", "session", "bearer", "token");
        credentialStore.setCredential("agent", "session", "basic", "basic-token");
        AgentCard_v0_3 alternate = new AgentCard_v0_3.Builder().name("agent").description("agent").version("1").url("http://agent")
                .capabilities(new AgentCapabilities_v0_3.Builder().build()).defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text")).skills(List.of()) .security(List.of(Map.of("missing", List.of()), Map.of("bearer", List.of()))) .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme_v0_3(null, "bearer", "Bearer"),
                        "basic", new HTTPAuthSecurityScheme_v0_3(null, "basic", "Basic"))).build();
        assertEquals(Map.of("Authorization", "Bearer token"), authInterceptor.resolveCredentials("agent", alternate, context));
        assertEquals(Map.of("Authorization", "Bearer token", "other", "value"),
                authInterceptor.intercept("agent", "SendMessage", Map.of(),
                        Map.of("authorization", "old", "AUTHORIZATION", "older", "other", "value"), alternate, context).getHeaders());
        AgentCard_v0_3 conflict = new AgentCard_v0_3.Builder().name("agent").description("agent").version("1").url("http://agent")
                .capabilities(new AgentCapabilities_v0_3.Builder().build()).defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text")).skills(List.of()) .security(List.of(Map.of("bearer", List.of(), "basic", List.of()))) .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme_v0_3(null, "bearer", "Bearer"),
                        "basic", new HTTPAuthSecurityScheme_v0_3(null, "basic", "Basic"))).build();
        assertNull(authInterceptor.resolveCredentials("agent", conflict, context));
    }

    @Test
    void testCustomInterceptor() {
        String headerName = "X-Test-Header";
        String headerValue = "Test-Value-123";
        HeaderInterceptor interceptor = new HeaderInterceptor(headerName, headerValue);

        Map<String, Object> payload = Map.of("test", "payload");
        Map<String, String> headers = Map.of();

        PayloadAndHeaders_v0_3 result = interceptor.intercept(
                "message/send",
                payload,
                headers,
                null,
                null
        );

        assertEquals(payload, result.getPayload());
        assertEquals(headerValue, result.getHeaders().get(headerName));
    }

    @Test
    void testAvailableSecuritySchemeNotInAgentCardSecuritySchemes() {
        String schemeName = "missing";
        String sessionId = "session-id";
        String credential = "dummy-token";

        credentialStore.setCredential("https://agent.example", sessionId, schemeName, credential);

        // Create agent card with security requirement but no scheme definition
        AgentCard_v0_3 agentCard = new AgentCard_v0_3.Builder()
            .name("missing")
            .description("Uses missing scheme definition")
            .url("http://agent.com/rpc")
            .version("1.0")
            .capabilities(new AgentCapabilities_v0_3.Builder().build())
            .defaultInputModes(List.of("text"))
            .defaultOutputModes(List.of("text"))
            .skills(List.of())
            .security(List.of(Map.of(schemeName, List.of())))
            .securitySchemes(Map.of()) // no security schemes
            .build();

        Map<String, Object> requestPayload = Map.of("foo", "bar");
        Map<String, String> headers = Map.of("fizz", "buzz");
        ClientCallContext_v0_3 context = new ClientCallContext_v0_3(Map.of("sessionId", sessionId), Map.of());

        PayloadAndHeaders_v0_3 result = authInterceptor.intercept(
                "https://agent.example",
            "message/send",
            requestPayload,
            headers,
            agentCard,
            context
        );

        assertEquals(requestPayload, result.getPayload());
        assertEquals(headers, result.getHeaders());
    }

    @Test
    void testNoCredentialAvailable() {
        String schemeName = "apikey";
        SecurityScheme_v0_3 securityScheme = new APIKeySecurityScheme_v0_3("header", "X-API-Key", "API Key authentication");
        AgentCard_v0_3 agentCard = createAgentCard(schemeName, securityScheme);

        Map<String, Object> requestPayload = Map.of("test", "payload");
        Map<String, String> headers = Map.of();
        ClientCallContext_v0_3 context = new ClientCallContext_v0_3(Map.of("sessionId", "session-id"), Map.of());

        PayloadAndHeaders_v0_3 result = authInterceptor.intercept(
                "https://agent.example",
            "message/send",
            requestPayload,
            headers,
            agentCard,
            context
        );

        assertEquals(requestPayload, result.getPayload());
        assertEquals(headers, result.getHeaders()); // headers should be unchanged
    }

    @Test
    void testNoAgentCardSecuritySpecified() {
        // Arrange
        AgentCard_v0_3 agentCard = new AgentCard_v0_3.Builder()
            .name("nosecuritybot")
            .description("A bot with no security requirements")
            .url("http://agent.com/rpc")
            .version("1.0")
            .capabilities(new AgentCapabilities_v0_3.Builder().build())
            .defaultInputModes(List.of("text"))
            .defaultOutputModes(List.of("text"))
            .skills(List.of())
            .security(null) // no security info
            .build();

        Map<String, Object> requestPayload = Map.of("test", "payload");
        Map<String, String> headers = Map.of();
        ClientCallContext_v0_3 context = new ClientCallContext_v0_3(Map.of("sessionId", "session-id"), Map.of());

        PayloadAndHeaders_v0_3 result = authInterceptor.intercept(
                "https://agent.example",
            "message/send",
            requestPayload,
            headers,
            agentCard,
            context
        );

        assertEquals(requestPayload, result.getPayload());
        assertEquals(headers, result.getHeaders());
    }

    @Test
    void combinesExplicitMutualTlsWithBearer() {
        AgentCard_v0_3 card = new AgentCard_v0_3.Builder().name("agent").description("agent").url("http://agent")
                .version("1").capabilities(new AgentCapabilities_v0_3.Builder().build())
                .defaultInputModes(List.of("text")).defaultOutputModes(List.of("text")).skills(List.of())
                .security(List.of(Map.of("bearer", List.of(), "mtls", List.of())))
                .securitySchemes(Map.of("bearer", new HTTPAuthSecurityScheme_v0_3(null, "bearer", "Bearer"),
                        "mtls", new MutualTLSSecurityScheme_v0_3())).build();
        CredentialService_v0_3 service = (destination, name, context) -> name.equals("bearer") ? "token" : null;
        assertNull(new AuthInterceptor_v0_3(service).resolveCredentials("agent", card, null));
        assertEquals(Map.of("Authorization", "Bearer token"),
                AuthInterceptor_v0_3.withMutualTls(service).resolveCredentials("agent", card, null));
    }

    /**
     * Helper method to create an AgentCard with specified security scheme.
     */
    private AgentCard_v0_3 createAgentCard(String schemeName, SecurityScheme_v0_3 securityScheme) {
        return new AgentCard_v0_3.Builder()
            .name(schemeName + "bot")
            .description("A bot that uses " + schemeName)
            .url("http://agent.com/rpc")
            .version("1.0")
            .capabilities(new AgentCapabilities_v0_3.Builder().build())
            .defaultInputModes(List.of("text"))
            .defaultOutputModes(List.of("text"))
            .skills(List.of())
            .security(List.of(Map.of(schemeName, List.of())))
            .securitySchemes(Map.of(schemeName, securityScheme))
            .build();
    }

    @Test
    void injectsHeaderCredentialAlongsideConfiguredMutualTls() {
        var card = securedCard(List.of(Map.of("mtls", List.of(), "bearer", List.of())),
                Map.of("mtls", new MutualTLSSecurityScheme_v0_3("client certificate"),
                        "bearer", new HTTPAuthSecurityScheme_v0_3(null, "bearer", "Bearer")));
        var context = new ClientCallContext_v0_3(Map.of("sessionId", "session"), Map.of());
        var mutualTls = AuthInterceptor_v0_3.builder(credentialStore).mutualTlsConfigured(true).build();
        assertEquals(Map.of(), mutualTls.intercept("agent", "SendMessage", Map.of(), Map.of(), card, context).getHeaders());
        credentialStore.setCredential("agent", "session", "bearer", "token");
        assertEquals(Map.of("Authorization", "Bearer token"),
                mutualTls.intercept("agent", "SendMessage", Map.of(), Map.of(), card, context).getHeaders());
        assertEquals(Map.of(), authInterceptor.intercept("agent", "SendMessage", Map.of(), Map.of(), card, context).getHeaders());
    }

    @Test
    void mutualTlsAlternativeIsSelectedOnlyWhenConfigured() {
        var card = securedCard(List.of(Map.of("mtls", List.of()), Map.of("bearer", List.of())),
                Map.of("mtls", new MutualTLSSecurityScheme_v0_3("client certificate"),
                        "bearer", new HTTPAuthSecurityScheme_v0_3(null, "bearer", "Bearer")));
        var context = new ClientCallContext_v0_3(Map.of("sessionId", "session"), Map.of());
        credentialStore.setCredential("agent", "session", "bearer", "token");
        assertEquals(Map.of("Authorization", "Bearer token"),
                authInterceptor.intercept("agent", "SendMessage", Map.of(), Map.of(), card, context).getHeaders());
        assertEquals(Map.of(), AuthInterceptor_v0_3.builder(credentialStore).mutualTlsConfigured(true).build()
                .intercept("agent", "SendMessage", Map.of(), Map.of(), card, context).getHeaders());
    }

    @Test
    void additionalApiKeyHeadersExtendTheDefaults() {
        var context = new ClientCallContext_v0_3(Map.of("sessionId", "session"), Map.of());
        credentialStore.setCredential("agent", "session", "key", "api-key");
        var custom = securedCard(List.of(Map.of("key", List.of())),
                Map.of("key", new APIKeySecurityScheme_v0_3("header", "X-Custom-Key", "key")));
        var standard = securedCard(List.of(Map.of("key", List.of())),
                Map.of("key", new APIKeySecurityScheme_v0_3("header", "X-API-Key", "key")));
        var auth = AuthInterceptor_v0_3.builder(credentialStore).additionalApiKeyHeaders(Set.of("x-custom-KEY")).build();
        assertEquals(Map.of(), authInterceptor.intercept("agent", "SendMessage", Map.of(), Map.of(), custom, context).getHeaders());
        assertEquals(Map.of("X-Custom-Key", "api-key"),
                auth.intercept("agent", "SendMessage", Map.of(), Map.of(), custom, context).getHeaders());
        assertEquals(Map.of("X-API-Key", "api-key"),
                auth.intercept("agent", "SendMessage", Map.of(), Map.of(), standard, context).getHeaders());
    }

    @Test
    void subclassDecidesWhichSchemesAreSatisfiedExternally() {
        var card = securedCard(List.of(Map.of("mtls", List.of()), Map.of("query", List.of(), "bearer", List.of())),
                Map.of("mtls", new MutualTLSSecurityScheme_v0_3("client certificate"),
                        "query", new APIKeySecurityScheme_v0_3("query", "key", "key"),
                        "bearer", new HTTPAuthSecurityScheme_v0_3(null, "bearer", "Bearer")));
        var context = new ClientCallContext_v0_3(Map.of("sessionId", "session"), Map.of());
        credentialStore.setCredential("agent", "session", "bearer", "token");
        var auth = new AuthInterceptor_v0_3(credentialStore) {
            @Override
            protected boolean isSatisfiedExternally(String schemeName, SecurityScheme_v0_3 scheme,
                    @Nullable ClientCallContext_v0_3 clientCallContext) {
                return "query".equals(schemeName);
            }
        };
        assertEquals(Map.of("Authorization", "Bearer token"),
                auth.intercept("agent", "SendMessage", Map.of(), Map.of(), card, context).getHeaders());
    }

    @Test
    void schemeNotSatisfiedExternallyStillRejectsTheAlternative() {
        var card = securedCard(List.of(Map.of("query", List.of(), "bearer", List.of())),
                Map.of("query", new APIKeySecurityScheme_v0_3("query", "key", "key"),
                        "bearer", new HTTPAuthSecurityScheme_v0_3(null, "bearer", "Bearer")));
        var context = new ClientCallContext_v0_3(Map.of("sessionId", "session"), Map.of());
        credentialStore.setCredential("agent", "session", "bearer", "token");
        credentialStore.setCredential("agent", "session", "query", "api-key");
        assertEquals(Map.of(), authInterceptor.intercept("agent", "SendMessage", Map.of(), Map.of(), card, context).getHeaders());
    }

    private static AgentCard_v0_3 securedCard(List<Map<String, List<String>>> security,
            Map<String, SecurityScheme_v0_3> schemes) {
        return new AgentCard_v0_3.Builder().name("agent").description("agent").version("1").url("http://agent")
                .capabilities(new AgentCapabilities_v0_3.Builder().build()).defaultInputModes(List.of("text"))
                .defaultOutputModes(List.of("text")).skills(List.of())
                .security(security).securitySchemes(schemes).build();
    }
}
