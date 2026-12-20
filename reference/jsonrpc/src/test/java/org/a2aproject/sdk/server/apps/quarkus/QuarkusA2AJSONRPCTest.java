package org.a2aproject.sdk.server.apps.quarkus;

import java.util.concurrent.TimeUnit;

import org.a2aproject.sdk.client.ClientBuilder;
import org.a2aproject.sdk.server.apps.common.AbstractA2AServerTest;
import org.a2aproject.sdk.spec.TransportProtocol;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

public abstract class QuarkusA2AJSONRPCTest extends AbstractA2AServerTest {

    public QuarkusA2AJSONRPCTest() {
        super(8081);
    }

    @Override
    protected String getTransportProtocol() {
        return TransportProtocol.JSONRPC.asString();
    }

    @Override
    protected String getTransportUrl() {
        return "http://localhost:8081";
    }

    @Override
    protected abstract void configureTransport(ClientBuilder builder);

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    public void testActivatedExtensionReturnedInStreamingResponse() throws Exception {
        assertActivatedExtensionInStreamingResponse("/", """
                {
                  "jsonrpc": "2.0",
                  "id": "1",
                  "method": "SendStreamingMessage",
                  "params": {
                    "message": {
                      "messageId": "activate-extensions",
                      "role": "ROLE_USER",
                      "parts": [{"text": "activate-extensions:"}]
                    }
                  }
                }""");
    }
}
