---
title: Security
description: Security features and best practices for the A2A Java SDK
---

# Security

The A2A Java SDK implements several security hardening measures to protect against credential leakage and other security vulnerabilities.

## API Key Header Name Validation

When using API key authentication with header-based transport, the SDK validates the header name provided by the remote agent's security scheme against a safe allowlist. This prevents malicious agents from exploiting custom header names to leak credentials to unintended destinations.

**Safe Header Names (comparison is case-insensitive):**
- `Authorization`
- `X-API-Key`
- `API-Key`
- `X-Auth-Token`
- `X-Authentication`

Header names are matched case-insensitively per [RFC 7230](https://datatracker.ietf.org/doc/html/rfc7230#section-3.2), so `X-Api-Key`, `x-api-key`, and `X-API-Key` are all treated as the same entry. If an agent specifies an API key header name that is not in this allowlist, the SDK will skip credential injection for that scheme. This behavior applies to both the current protocol version and the v0.3 compatibility layer.

**Example:**
```java
// Safe: Uses an allowed header name
APIKeySecurityScheme scheme = new APIKeySecurityScheme(
    APIKeySecurityScheme.Location.HEADER,
    "X-API-Key",
    "API Key authentication"
);
// Credential will be injected

// Unsafe: Uses a non-standard header name
APIKeySecurityScheme unsafeScheme = new APIKeySecurityScheme(
    APIKeySecurityScheme.Location.HEADER,
    "X-Custom-Header",
    "Custom header"
);
// Credential will NOT be injected
```

Additionally, API keys are only injected when the security scheme explicitly specifies header-based transport (`Location.HEADER`). Query parameter and cookie-based API keys are not injected as HTTP headers.

To allow more header names, set them on the interceptor's builder when configuring the transport. They are added to `AuthInterceptor.DEFAULT_API_KEY_HEADERS` and matched case-insensitively. Only add headers dedicated to credentials for the agents the client talks to. The built-in HTTP transports disable POST redirects when an authentication interceptor is configured.

```java
new JSONRPCTransportConfigBuilder()
    .addInterceptor(AuthInterceptor.builder(credentialService)
        .additionalApiKeyHeaders(Set.of("X-Custom-Key"))
        .build());
```

## Security Requirement Alternatives

`AuthInterceptor` evaluates the Agent Card's security requirements in order and selects the first alternative whose schemes can all be satisfied; it then sends the credentials of every scheme of that alternative. An alternative with no scheme allows anonymous access.

Mutual TLS is negotiated by the transport, not by a header, so the interceptor cannot tell whether a client certificate is configured. By default it treats mutual TLS schemes as unsatisfied and selects another alternative. When the transport presents a client certificate, say so on the interceptor's builder:

```java
new JSONRPCTransportConfigBuilder()
    .httpClient(httpClientWithClientCertificate)
    .addInterceptor(AuthInterceptor.builder(credentialService)
        .mutualTlsConfigured(true)
        .build());
```

Override `isSatisfiedExternally` when the application supplies credentials separately. This example
assumes the HTTP client supplies the `sessionCookie` scheme for requests routed to `tenant-a`.

```java
AuthInterceptor auth = new AuthInterceptor(credentialService) {
    @Override
    protected boolean isSatisfiedExternally(String schemeName, SecurityScheme scheme,
            @Nullable ClientCallContext context, @Nullable String tenant) {
        return ("sessionCookie".equals(schemeName) && "tenant-a".equals(tenant))
                || super.isSatisfiedExternally(schemeName, scheme, context, tenant);
    }
};
```

In v1, the hook takes the effective tenant as its fourth argument. Update any three-argument
override to include `@Nullable String tenant`. The v0.3 compatibility layer uses its own
three-argument hook because v0.3 requests have no tenant. See [Authentication](client#authentication)
for a complete client example.

## HTTP Redirect Handling

SDK-managed HTTP clients do not follow redirects automatically by default. A synchronous GET can
opt into one redirect hop with `followRedirects(true)`; this is enabled automatically for agent
card discovery. A synchronous POST can opt in the same way. Redirect following never applies to
SSE streaming methods (`getAsyncSSE()` and `postAsyncSSE()`).

JDK and Vert.x clients follow cross-origin 301, 302, and 303 redirects as GET requests with only
the default safe headers, including `A2A-Version` and `A2A-Extensions`, unless additional headers
are configured for that exact target origin. No client follows a cross-origin 307 or 308 redirect,
so the original POST body is never forwarded to another origin. GET requests also deliberately do
not follow 307 or 308 redirects, even though they have no body: GET and POST share the same
conservative redirect policy to keep method-preserving redirects consistent. HTTPS-to-HTTP
redirects are not followed; the client returns the original redirect response.

The JSON-RPC and REST transports add one more restriction when they are configured with
`followRedirects(true)`. An `AuthInterceptor` disables POST redirects. Otherwise, a non-streaming POST
follows a redirect only when every request header,
after interceptors have run, is an A2A header (`A2A-Version`, `A2A-Extensions`, `X-Request-Id`), a
standard header carrying no credentials (`Accept`, `Accept-Encoding`, `Accept-Language`,
`Cache-Control`, `Content-Type`, `User-Agent`), or a W3C trace context header (`traceparent`,
`tracestate`, `baggage`). Any other header, such as an `Authorization` header or a custom header
from the `ClientCallContext`, disables the redirect, and
the client returns the original redirect response. The HTTP clients only protect cross-origin
redirects; this keeps credentials and other caller headers from being replayed to a same-origin path
or a trusted redirect origin that the caller did not choose. The first suppression per transport is
logged as a warning that names the headers but not their values; later ones are logged at `FINE`.
When the redirect response then fails the request, the exception message also names those headers.

To allow more headers, configure them on the transport. They are added to the default list, and
names are matched ignoring case:

```java
Client client = Client
        .builder(agentCard)
        .withTransport(RestTransport.class, new RestTransportConfigBuilder()
                .followRedirects(true)
                .redirectAllowedHeaders(Set.of("X-Tenant-Hint")))
        .build();
```

Allowed headers are sent again to the redirect target. Do not allow a header carrying credentials,
such as `Authorization` or `Cookie`, unless every possible redirect target may receive it. Allowing
`Authorization`, `Proxy-Authorization`, or `Cookie` logs a warning when a transport is created.

The JDK client never uses the `CookieHandler` or `Authenticator` of a supplied `HttpClient` for the
follow-up request of a POST redirect, even within the same origin. The Vert.x client does not manage
cookies. The Android client cannot isolate process-wide state; see [Android HTTP Client](#android-http-client).

Authenticated calls therefore do not follow redirects by default. When an agent moves, configure the client with
the final endpoint URL (for example, from an updated agent card) instead of relying on a redirect.

For example, an application can enable a redirect for a regular GET request:

```java
A2AHttpResponse response = client.createGet()
    .url("https://agent.example/.well-known/agent-card.json")
    .followRedirects(true)
    .get();
```

`A2ACardResolver` and `A2A.getAgentCard(...)` enable this setting when retrieving an agent card.

### JDK HTTP Client

The default `JdkA2AHttpClient` uses `HttpClient.Redirect.NEVER`. Native JDK redirect following
must remain disabled so the SDK can apply its redirect policy. Enable the SDK-managed one-hop
redirect on an individual synchronous `post()` request:

```java
JdkA2AHttpClient client = new JdkA2AHttpClient();
client.createPost()
    .url("https://agent.example/rpc")
    .followRedirects(true)
    .body("{}")
    .post();
```

When supplying your own `HttpClient`, configure `HttpClient.Redirect.NEVER` before using
`followRedirects(true)`. The SDK rejects native redirect policies for that request with an
`IOException`; native handling would bypass the SDK redirect policy.

### Vert.x HTTP Client

The default `VertxA2AHttpClient` is configured with `setFollowRedirects(false)`. Use
`followRedirects(true)` on a synchronous `post()` builder to enable the same SDK-managed one-hop
redirect policy. `postAsyncSSE()` does not follow redirects.

### Android HTTP Client

The `AndroidA2AHttpClient` disables automatic redirect following by calling
`setInstanceFollowRedirects(false)` on all `HttpURLConnection` instances. Use
`followRedirects(true)` on a synchronous `get()` or `post()` builder to enable same-origin
one-hop redirects. Android always returns the original redirect response for a cross-origin target:
`HttpURLConnection` cannot isolate process-wide `CookieHandler` or `Authenticator` state for an
individual follow-up request, and those globals can change concurrently.
Neither `getAsyncSSE()` nor `postAsyncSSE()` follows redirects.

For the same reason, a same-origin follow-up request on Android still uses the process-wide
`CookieHandler` and `Authenticator`: it can carry a cookie, or an `Authorization` header answering an
authentication challenge, even when the transport-level header policy allowed the redirect. Do not enable
`followRedirects(true)` on Android when the process installs a default `CookieHandler` or
`Authenticator` whose credentials must not reach other paths of the agent's origin.

## Client credential selection

An `AuthInterceptor` obtains credentials from a `CredentialService` using the destination, the
security scheme name from the Agent Card, and the call context. Custom implementations must
enforce destination scope and return `null` when no credential is scoped to that recipient.
Ignoring `destination` can return a credential intended for another recipient even after
migrating to the new method signature. The built-in `InMemoryContextCredentialService` stores
credentials by destination, session ID, and scheme name. It requires a nonblank string
`sessionId` in the call context. Credentials for the same scheme can therefore differ between
agents and sessions.

The Agent Card's security requirements describe alternatives: the SDK tries them in order and
selects the first one for which every scheme can be satisfied. For example, an alternative that
requires both a bearer token and an API key needs both credentials. An alternative cannot be used
if a scheme is unsupported, a credential is missing, or two schemes produce the same header name
(case-insensitively). An empty alternative permits an anonymous call. If it appears before an
authenticated alternative, the SDK selects it without looking up credentials; list authenticated
alternatives first when they should take precedence. The API key header restrictions above also
apply when selecting an alternative.

These rules apply to the current protocol and the v0.3 compatibility layer. Existing custom
credential services must implement the destination-aware lookup. Each authentication interceptor
warns on its first call through the legacy overload that omits the destination. That overload
passes the request through without adding credentials.

## Migration notes

HTTP transport construction rejects endpoint URLs containing user information, queries, fragments,
repeated path separators, dot segments, or encoded path separators and dots. Use a hostname that
Java's URI parser recognizes. Replace hostnames containing underscores with a DNS alias or an IP
literal, and use ASCII Punycode for internationalized domain names. Normalization omits a trailing
DNS root-label dot and makes the default port explicit in the request URL. REST path identifiers are
UTF-8 encoded. The transport rejects ambiguous separators and dot segments and encodes literal
percent signs.

JSON-RPC requests use the interface tenant when the request does not supply one.

`GrpcTransportConfig.getChannelFactory()` now returns an `Optional`: it is empty when only a
binding factory is configured. The v0.3 configuration follows the same contract.

Direct gRPC transport construction with a trusted binding now uses `GrpcTransport.withBinding` or
`GrpcTransport.withInsecureBinding`. Use the `GrpcTransport` constructor when the channel handles authentication. The equivalent
constructors and binding methods are available on `GrpcTransport_v0_3`. To declare
that a channel supplies a client certificate, use `AuthInterceptor.withMutualTls` (or the v0.3
counterpart).

## Credential destinations for HTTP transports

REST and JSON-RPC authentication lookups use the canonical endpoint URL as the destination. When
provisioning a JSON-RPC credential, use `HttpEndpoint.normalizeJsonRpc(endpoint)` for the destination key. For
REST, use `HttpEndpoint.normalizeRest(endpoint)` on the configured base URL. In either case,
use an endpoint that the application has independently trusted. The URL includes the endpoint path,
so credentials for separate paths on one origin can be configured separately. Scheme and host are
lowercased and default ports are explicit. That changes the request URL while preserving the `Host`
header for the default port. Endpoints containing user info, queries, fragments,
repeated path separators, dot segments, or encoded path separators and dots are rejected at
transport construction. JSON-RPC uses the same key for `http://example.com` and
`http://example.com/` and preserves the trailing slash on non-root paths. REST uses the
configured base URL after removing the trailing slash. For example, JSON-RPC endpoints
`https://agent.example/rpc` and `https://agent.example/rpc/` use distinct credential keys, while
REST base URLs `https://agent.example/api` and `https://agent.example/api/` use the same key.
Use the normalization method for the configured transport when provisioning credentials. REST uses
the normalized configured endpoint as the destination and passes the effective tenant separately to
the credential service. Provision credentials for each tenant explicitly.
For v0.3 REST, credentials previously provisioned with a trailing slash must be stored under the
normalized base URL without that slash.

For example, configure a JSON-RPC client with a credential for a trusted endpoint and a specific
session. The Agent Card must declare a matching `bearer` security scheme and requirement:

```java
String endpoint = "https://agent.example/rpc"; // Independently approved by the application
String sessionId = "session-123";
InMemoryContextCredentialService credentials = new InMemoryContextCredentialService();
credentials.setCredential(HttpEndpoint.normalizeJsonRpc(endpoint), sessionId, "bearer", token);

JSONRPCTransportConfig config = new JSONRPCTransportConfigBuilder()
        .addInterceptor(new AuthInterceptor(credentials))
        .build();
Client client = Client.builder(agentCard)
        .withTransport(JSONRPCTransport.class, config)
        .build();
ClientCallContext context = new ClientCallContext(Map.of("sessionId", sessionId), Map.of());
// Pass context to the client call that needs the credential.
```

Use the same approach with `RestTransportConfigBuilder` and `HttpEndpoint.normalizeRest` for REST. Load `token` from an appropriate
secret source rather than embedding it in application code. The in-memory service returns no
credential when the destination, session, or scheme does not match. It looks up credentials only
under the requested destination key. On a destination-key miss, the built-in service logs the
configured destination names at `FINE`.

With SDK-managed HTTP credentials, the transport checks the final `Host` against the approved
authority before sending the request. To use an approved virtual host that differs from the
connection endpoint, configure an `HttpTargetBinding` and provision the credential under its
`credentialDestination()`. The application approves both values independently of the Agent Card:

```java
HttpTargetBinding binding = new HttpTargetBinding(endpoint, "virtual.agent.example");
credentials.setCredential(binding.credentialDestination(), sessionId, "bearer", token);
AuthInterceptor auth = AuthInterceptor.withHttpBinding(credentials, binding);
ClientCallContext context = new ClientCallContext(Map.of("sessionId", sessionId), Map.of("Host", "virtual.agent.example"));
```

Add `auth` to the transport configuration and pass `context` to the call. Use
`HttpTargetBinding.forRest(endpoint, authority)` for REST and `AuthInterceptor_v0_3.withHttpBinding`
for compatibility transports. A custom `Host` requires an HTTP client that supports the override.
TLS verification still uses the configured connection endpoint.

If credential lookup finds no complete security alternative, HTTP and gRPC send the request
without SDK-managed credentials. HTTP warns once per authentication interceptor and gRPC warns
once per transport. An advertised anonymous alternative is satisfied without credentials or a
warning. HTTP preserves caller-supplied authentication headers when no SDK credential is selected.
With SDK-managed authentication enabled, gRPC filters caller-supplied headers reserved for
SDK-managed schemes. It preserves headers for externally satisfied schemes unless an SDK-managed
scheme also reserves the same header.
The legacy `AuthInterceptor.intercept` overload without a destination cannot select credentials and
logs a warning; custom transports should call the destination-aware overload.

The v0.3 HTTP transports do not enable automatic redirects. Applications supplying a custom HTTP
client must ensure it respects the SDK's redirect settings.

For gRPC interceptors, the destination is the trusted recipient when SDK-managed authentication uses a binding;
otherwise it is the channel authority.

## Credential destinations for gRPC

For SDK-managed gRPC authentication, configure a `channelBindingFactory` that maps approved targets
to a `GrpcTargetBinding` from `org.a2aproject.sdk.client.transport.grpc.binding`. Both v1 and v0.3
use this type to hold the channel, a trusted recipient identity, and its expected authority.
Choose one authentication source, either a destination-aware `CredentialService` or an `AuthInterceptor`.
The factory must reject targets outside the application's trusted registry. The channel's TLS and
authority configuration must authenticate the intended recipient; an Agent Card alone does not
establish trust.

For example, bind one approved Agent Card target to a channel that the application has already
configured with TLS. Unlike HTTP endpoint keys, the gRPC destination is an application-defined
identity and can use a different value for the same agent. It is not necessarily the URL from
the Agent Card:

```java
import org.a2aproject.sdk.client.transport.grpc.binding.GrpcTargetBinding;

String approvedTarget = "dns:///agent.example:443";
String recipient = "agent-production";
InMemoryContextCredentialService credentials = new InMemoryContextCredentialService();
credentials.setCredential(recipient, "session-123", "bearer", token);

GrpcTransportConfig config = new GrpcTransportConfigBuilder()
        .channelBindingFactory(target -> {
            if (!approvedTarget.equals(target.url())) {
                throw new IllegalArgumentException("Untrusted gRPC target");
            }
            return new GrpcTargetBinding(channel, recipient, channel.authority());
        })
        .credentialService(credentials)
        .build();
Client client = Client.builder(agentCard)
        .withTransport(GrpcTransport.class, config)
        .build();
ClientCallContext context = new ClientCallContext(Map.of("sessionId", "session-123"), Map.of());
// Pass context to the client call that needs the credential.
```

Here `channel` is a preconfigured TLS channel for the approved target; the application must verify
that its authority and TLS configuration identify the intended agent. A registry with multiple
approved targets can return a separate binding for each one. A binding factory is required when
SDK-managed authentication is configured, and the builder rejects multiple authentication sources.

For a channel that handles all authentication through mTLS or a channel interceptor, supply the
channel through a factory that accepts only trusted targets and do not configure an SDK credential
service. The optional `applicationManagedAuthentication(true)` setting explicitly declares this
mode and cannot be combined with a credential service or `AuthInterceptor`.

When credential lookup finds no match, the server decides whether to accept the call and the
application handles the server response as usual. An authority mismatch, insufficient transport
security, or a credential lookup exception can still fail the call locally with `UNAUTHENTICATED`.
When insecure credential transmission is disabled, a card that advertises an anonymous alternative
can be accessed anonymously over a matching plaintext channel. The SDK skips lookup in that case.

Credentials are applied per call after checking the authority and transport security level. The
`allowInsecureAuthentication` option is intended for controlled test environments. For gRPC
credential lookup, the per-call context snapshot contains only the `sessionId` string; other state
and headers are not passed to the credential service. Custom services that used additional context
fields must use another application-managed mechanism for those values. Applications must not
modify the call context concurrently while creating a call.

## Best Practices

1. **Use Standard Authentication Headers**: When implementing custom agents, use standard authentication header names from the safe allowlist to ensure credentials are properly injected.

2. **Validate Agent Cards**: Before connecting to an agent, review its security schemes to ensure they use appropriate authentication methods and header names.

3. **Handle Redirects Carefully**: Enable SDK-managed redirects only when needed. A custom `RedirectHeaderPolicy` requires explicit trusted target origins before forwarding additional headers; use HTTPS origins for credentials.

4. **Keep Dependencies Updated**: Regularly update the SDK and its dependencies to receive the latest security patches.

5. **Use TLS**: Always use HTTPS/TLS for agent communication in production environments to protect credentials in transit.

## Tenant-scoped credentials

For REST, JSON-RPC and gRPC, the credential service receives the effective request tenant, falling back
to the agent interface tenant when the request does not specify one. The in-memory service keeps
credentials for different tenants separate even when the endpoint and session are identical:

```java
credentials.setTenantCredential(recipient, "tenant-a", "session-123", "bearer", tokenA);
credentials.setTenantCredential(recipient, "tenant-b", "session-123", "bearer", tokenB);
```

`setCredential` on the service itself provisions credentials only for requests without a
tenant. Existing custom `CredentialService` implementations must override the tenant-aware
`getCredential(destination, tenant, scheme, context)` method to provide credentials for tenant
requests. Its default refuses tenant-scoped lookups, so legacy services do not accidentally share
a token across tenants. REST credentials previously keyed by a tenant-specific URL must be
reprovisioned using the configured base endpoint and tenant. Enable FINE logging for the in-memory
credential service to distinguish an unknown destination from a missing tenant scope. The
diagnostic lists configured destination names. Keep credentials and other secrets out of
recipient identifiers.

## Combining mutual TLS with header credentials

When the HTTP client or gRPC channel is configured with a client certificate, construct the
authentication interceptor with `AuthInterceptor.withMutualTls(credentialService)` to declare that
the transport satisfies mutual TLS. This permits a security requirement to combine mutual TLS
with bearer or API-key credentials. Use `AuthInterceptor_v0_3` for the v0.3 client. Only set
this option when the configured connection actually presents the certificate.

## Client tenant routing

For current-protocol REST, JSON-RPC and gRPC calls, implement
`ClientRoutingInterceptor.routeTenant` to select the request tenant. It receives the request
tenant or the interface default. Each routing interceptor runs once in registration order
before other interceptors and credential lookup. Returning null selects the unscoped agent.
The configured destination is fixed for the call.

REST uses the selected tenant in its path and in any request body with a tenant field.
JSON-RPC and gRPC send it in the request parameters. The same tenant is passed to the
credential service. Ordinary interceptors retain their relative order and cannot change
the tenant. Migrate a payload-based `route` override to `routeTenant` and use an ordinary
interceptor for header changes. The v0.3 protocol has no request tenant.

Task and push-notification IDs used in REST paths are encoded as UTF-8 path segments.
Separators, dot segments, and encoded dot sequences are rejected to avoid ambiguous routing.

## Push Notification URL Validation

On the server, `DefaultPushNotificationUrlValidator` checks every push notification URL before delivery.
By default it accepts only `https` URLs and rejects hosts that resolve to private, loopback, link-local,
shared, unique-local or multicast addresses, including IPv6 addresses that embed such an IPv4 address.
Push notification requests do not follow redirects. To disable push notifications entirely, set
`a2a.push-notification.enabled=false`.

If the deployment uses a network-specific NAT64 prefix, list it in
`a2a.push-notification.url.nat64-prefixes`. Validation happens before the connection is opened, so
DNS rebinding remains possible; block outbound traffic to internal ranges at the network level as well.
See [Push Notifications](configuration#push-notifications) for all settings.

## Reporting Security Issues

If you discover a security vulnerability in the A2A Java SDK, please report it according to the guidelines in [SECURITY.md](https://github.com/a2aproject/a2a-java/blob/main/SECURITY.md).
