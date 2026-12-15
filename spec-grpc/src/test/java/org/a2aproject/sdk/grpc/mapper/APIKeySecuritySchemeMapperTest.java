package org.a2aproject.sdk.grpc.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.a2aproject.sdk.spec.APIKeySecurityScheme;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class APIKeySecuritySchemeMapperTest {

    @ParameterizedTest
    @EnumSource(APIKeySecurityScheme.Location.class)
    void locationSurvivesProtoRoundTrip(APIKeySecurityScheme.Location location) {
        APIKeySecurityScheme scheme = APIKeySecurityScheme.builder().location(location).name("X-API-Key").build();
        org.a2aproject.sdk.grpc.APIKeySecurityScheme proto = APIKeySecuritySchemeMapper.INSTANCE.toProto(scheme);
        assertEquals(location.asString(), proto.getLocation());
        assertEquals(scheme, APIKeySecuritySchemeMapper.INSTANCE.fromProto(proto));
    }
}
