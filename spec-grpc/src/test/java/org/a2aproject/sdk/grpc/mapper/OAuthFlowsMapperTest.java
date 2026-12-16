package org.a2aproject.sdk.grpc.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import org.a2aproject.sdk.spec.AuthorizationCodeOAuthFlow;
import org.a2aproject.sdk.spec.ClientCredentialsOAuthFlow;
import org.a2aproject.sdk.spec.DeviceCodeOAuthFlow;
import org.a2aproject.sdk.spec.OAuthFlows;
import org.junit.jupiter.api.Test;

class OAuthFlowsMapperTest {

    private static final Map<String, String> SCOPES = Map.of("read", "Read access");

    @Test
    void authorizationCodeFlowSurvivesProtoRoundTrip() {
        OAuthFlows flows = OAuthFlows.builder()
                .authorizationCode(new AuthorizationCodeOAuthFlow("https://auth.example.com/authorize",
                        "https://auth.example.com/refresh", SCOPES, "https://auth.example.com/token", true))
                .build();
        org.a2aproject.sdk.grpc.OAuthFlows proto = OAuthFlowsMapper.INSTANCE.toProto(flows);
        assertEquals(org.a2aproject.sdk.grpc.OAuthFlows.FlowCase.AUTHORIZATION_CODE, proto.getFlowCase());
        assertEquals(flows, OAuthFlowsMapper.INSTANCE.fromProto(proto));
    }

    @Test
    void clientCredentialsFlowSurvivesProtoRoundTrip() {
        OAuthFlows flows = OAuthFlows.builder()
                .clientCredentials(new ClientCredentialsOAuthFlow("https://auth.example.com/refresh", SCOPES,
                        "https://auth.example.com/token"))
                .build();
        org.a2aproject.sdk.grpc.OAuthFlows proto = OAuthFlowsMapper.INSTANCE.toProto(flows);
        assertEquals(org.a2aproject.sdk.grpc.OAuthFlows.FlowCase.CLIENT_CREDENTIALS, proto.getFlowCase());
        assertEquals(flows, OAuthFlowsMapper.INSTANCE.fromProto(proto));
    }

    @Test
    void deviceCodeFlowSurvivesProtoRoundTrip() {
        OAuthFlows flows = OAuthFlows.builder()
                .deviceCode(new DeviceCodeOAuthFlow("https://auth.example.com/device", "https://auth.example.com/token",
                        "https://auth.example.com/refresh", SCOPES))
                .build();
        org.a2aproject.sdk.grpc.OAuthFlows proto = OAuthFlowsMapper.INSTANCE.toProto(flows);
        assertEquals(org.a2aproject.sdk.grpc.OAuthFlows.FlowCase.DEVICE_CODE, proto.getFlowCase());
        assertEquals(flows, OAuthFlowsMapper.INSTANCE.fromProto(proto));
    }

    @Test
    void flowsWithoutRefreshUrlMapToProto() {
        assertEquals("", AuthorizationCodeOAuthFlowMapper.INSTANCE.toProto(new AuthorizationCodeOAuthFlow(
                "https://auth.example.com/authorize", null, SCOPES, "https://auth.example.com/token", false))
                .getRefreshUrl());
        assertEquals("", ClientCredentialsOAuthFlowMapper.INSTANCE.toProto(new ClientCredentialsOAuthFlow(
                null, SCOPES, "https://auth.example.com/token"))
                .getRefreshUrl());
        assertEquals("", OAuthFlowsMapper.INSTANCE.toProto(OAuthFlows.builder()
                .deviceCode(new DeviceCodeOAuthFlow("https://auth.example.com/device", "https://auth.example.com/token",
                        null, SCOPES))
                .build()).getDeviceCode().getRefreshUrl());
    }

    @Test
    void flowsWithoutRefreshUrlSurviveProtoRoundTrip() {
        List<OAuthFlows> flows = List.of(
                OAuthFlows.builder().authorizationCode(new AuthorizationCodeOAuthFlow(
                        "https://auth.example.com/authorize", null, SCOPES, "https://auth.example.com/token", false)).build(),
                OAuthFlows.builder().clientCredentials(new ClientCredentialsOAuthFlow(
                        null, SCOPES, "https://auth.example.com/token")).build(),
                OAuthFlows.builder().deviceCode(new DeviceCodeOAuthFlow(
                        "https://auth.example.com/device", "https://auth.example.com/token", null, SCOPES)).build());

        for (OAuthFlows flow : flows) {
            assertEquals(flow, OAuthFlowsMapper.INSTANCE.fromProto(OAuthFlowsMapper.INSTANCE.toProto(flow)));
        }
    }
}
