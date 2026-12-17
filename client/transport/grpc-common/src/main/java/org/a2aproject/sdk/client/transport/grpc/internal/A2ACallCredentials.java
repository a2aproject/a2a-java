package org.a2aproject.sdk.client.transport.grpc.internal;

import static org.a2aproject.sdk.common.ClientCallContextKeys.SESSION_ID;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

import io.grpc.CallCredentials;
import io.grpc.Metadata;
import io.grpc.SecurityLevel;
import io.grpc.Status;
import org.a2aproject.sdk.client.transport.grpc.binding.GrpcTargetBinding;
import org.jspecify.annotations.Nullable;

/**
 * Applies recipient-bound credential metadata for the v1 and v0.3 gRPC client transports.
 *
 * <p>The transport supplies a lookup bound to the application-approved recipient. This class
 * checks the actual call authority and transport security before invoking that lookup.
 */
public final class A2ACallCredentials extends CallCredentials {
    private static final Logger LOGGER = Logger.getLogger(A2ACallCredentials.class.getName());

    private final GrpcTargetBinding binding;
    private final boolean allowInsecureAuthentication;
    private final boolean anonymousAllowed;
    private final Set<String> sdkManagedHeaderNames;
    private final CredentialLookup credentialLookup;
    private final AtomicBoolean warnedAboutUnsatisfiedRequirements;

    /** Looks up credential headers, returning null when no alternative can be satisfied. */
    @FunctionalInterface
    public interface CredentialLookup {
        @Nullable Map<String, String> get(String recipient);
    }

    /**
     * Creates credentials for one call.
     *
     * @param binding the approved recipient and expected call authority
     * @param allowInsecureAuthentication whether to permit credential lookup below
     *        {@link SecurityLevel#PRIVACY_AND_INTEGRITY}
     * @param anonymousAllowed whether to proceed without SDK-managed credentials when transport
     *        security is insufficient and insecure authentication is disabled
     * @param sdkManagedHeaderNames lowercase header names reserved for SDK-managed credentials
     * @param credentialLookup the lookup for the trusted recipient, returning a header map
     *        that may be empty, or {@code null} if no security alternative can be satisfied
     * @param warnedAboutUnsatisfiedRequirements the warning flag shared by calls on the transport
     */
    public A2ACallCredentials(GrpcTargetBinding binding, boolean allowInsecureAuthentication, boolean anonymousAllowed,
            Set<String> sdkManagedHeaderNames, CredentialLookup credentialLookup,
            AtomicBoolean warnedAboutUnsatisfiedRequirements) {
        this.binding = binding;
        this.allowInsecureAuthentication = allowInsecureAuthentication;
        this.anonymousAllowed = anonymousAllowed;
        this.sdkManagedHeaderNames = Set.copyOf(sdkManagedHeaderNames);
        this.credentialLookup = credentialLookup;
        this.warnedAboutUnsatisfiedRequirements = warnedAboutUnsatisfiedRequirements;
    }

    /**
     * Returns the header names reserved for SDK-managed credentials on this call.
     *
     * @return the reserved header names in lowercase
     */
    public Set<String> sdkManagedHeaderNames() {
        return sdkManagedHeaderNames;
    }

    /**
     * Copies the session ID into immutable state for a deferred credential lookup.
     *
     * @param state the original client call state
     * @return the state passed to the credential lookup
     */
    public static Map<String, Object> snapshotSessionState(Map<String, Object> state) {
        return state.get(SESSION_ID) instanceof String id ? Map.of(SESSION_ID, id) : Map.of();
    }

    /**
     * Applies credential metadata after checking the call authority and transport security.
     *
     * <p>The authority is compared to the binding's expected authority ignoring case. A mismatch
     * always fails the call. If the call lacks
     * {@link SecurityLevel#PRIVACY_AND_INTEGRITY} and insecure authentication is disabled, an
     * anonymous call receives empty metadata when permitted. Otherwise the call fails.
     *
     * <p>After those checks, the supplied executor runs the lookup and converts the returned
     * headers into ASCII metadata with lowercase names. If no security alternative can be
     * satisfied, the call proceeds without SDK-managed credentials and the first such call on
     * the transport logs a warning. A lookup or metadata conversion exception fails the call
     * with {@link Status#UNAUTHENTICATED}. A scheduling exception fails an incomplete call with
     * {@link Status#UNAVAILABLE}.
     *
     * @param info the authority and security level reported by gRPC for the call
     * @param executor the executor used for credential lookup
     * @param applier the callback that receives metadata or a failure status
     */
    @Override
    public void applyRequestMetadata(RequestInfo info, Executor executor, MetadataApplier applier) {
        if (!binding.expectedAuthority().equalsIgnoreCase(info.getAuthority())) {
            applier.fail(Status.UNAUTHENTICATED.withDescription("gRPC recipient mismatch"));
            return;
        }
        if (!allowInsecureAuthentication && info.getSecurityLevel() != SecurityLevel.PRIVACY_AND_INTEGRITY) {
            if (anonymousAllowed) {
                applier.apply(new Metadata());
            } else {
                applier.fail(Status.UNAUTHENTICATED.withDescription("gRPC transport security mismatch"));
            }
            return;
        }
        AtomicBoolean completed = new AtomicBoolean();
        try {
            executor.execute(() -> {
                try {
                    Map<String, String> selected = credentialLookup.get(binding.trustedRecipient());
                    if (selected == null) {
                        if (completed.compareAndSet(false, true)) {
                            if (warnedAboutUnsatisfiedRequirements.compareAndSet(false, true)) {
                                LOGGER.warning("No advertised security alternative could be satisfied. Sending the request without SDK-managed credentials.");
                            }
                            applier.apply(new Metadata());
                        }
                        return;
                    }
                    Metadata metadata = new Metadata();
                    for (Map.Entry<String, String> header : selected.entrySet()) {
                        metadata.put(Metadata.Key.of(header.getKey().toLowerCase(Locale.ROOT),
                                Metadata.ASCII_STRING_MARSHALLER), header.getValue());
                    }
                    if (completed.compareAndSet(false, true)) {
                        applier.apply(metadata);
                    }
                } catch (Exception e) {
                    LOGGER.fine(() -> "Credential lookup failed: " + e.getClass().getName());
                    if (completed.compareAndSet(false, true)) {
                        applier.fail(Status.UNAUTHENTICATED.withDescription("Credential lookup failed"));
                    }
                }
            });
        } catch (Exception e) {
            LOGGER.fine(() -> "Credential lookup scheduling failed: " + e.getClass().getName());
            if (completed.compareAndSet(false, true)) {
                applier.fail(Status.UNAVAILABLE.withDescription("Credential lookup could not be scheduled"));
            }
        }
    }
}
