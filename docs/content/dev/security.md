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

To allow more header names, set them on the interceptor's builder when configuring the transport. They are added to `AuthInterceptor.DEFAULT_API_KEY_HEADERS` and matched case-insensitively. Only add headers dedicated to credentials for the agents the client talks to; like other credential headers, they prevent POST redirects unless they are also listed in the transport's `redirectAllowedHeaders`.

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

To treat other schemes as satisfied outside the interceptor, such as a query or cookie API key that the application supplies itself, override `isSatisfiedExternally`. The v0.3 compatibility layer's `AuthInterceptor_v0_3` offers the same options. See [Authentication](client#authentication) for a complete client example.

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
`followRedirects(true)`. A non-streaming POST follows a redirect only when every request header,
after interceptors have run, is an A2A header (`A2A-Version`, `A2A-Extensions`, `X-Request-Id`), a
standard header carrying no credentials (`Accept`, `Accept-Encoding`, `Accept-Language`,
`Cache-Control`, `Content-Type`, `User-Agent`), or a W3C trace context header (`traceparent`,
`tracestate`, `baggage`). Any other header, such as an `Authorization` header added
by an `AuthInterceptor` or a custom header from the `ClientCallContext`, disables the redirect, and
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

## Best Practices

1. **Use Standard Authentication Headers**: When implementing custom agents, use standard authentication header names from the safe allowlist to ensure credentials are properly injected.

2. **Validate Agent Cards**: Before connecting to an agent, review its security schemes to ensure they use appropriate authentication methods and header names.

3. **Handle Redirects Carefully**: Enable SDK-managed redirects only when needed. A custom `RedirectHeaderPolicy` requires explicit trusted target origins before forwarding additional headers; use HTTPS origins for credentials.

4. **Keep Dependencies Updated**: Regularly update the SDK and its dependencies to receive the latest security patches.

5. **Use TLS**: Always use HTTPS/TLS for agent communication in production environments to protect credentials in transit.

## Reporting Security Issues

If you discover a security vulnerability in the A2A Java SDK, please report it according to the guidelines in [SECURITY.md](https://github.com/a2a-protocol/a2a-java/blob/main/SECURITY.md).
