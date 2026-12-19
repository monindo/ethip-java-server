package com.monindo.protocol.ethip.server.docs.examples;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.server.EthipServer;
import com.monindo.protocol.ethip.server.ExampleSupport;
import java.io.IOException;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

/** The bytes that docs/explanation/ethernet-ip-and-cip.md shows are the bytes on the wire. */
class ProtocolWalkthroughExample {

    @Test
    void theReplyOfTheExplanationIsOnTheWire() throws IOException {
        try (EthipServer server = EthipServer.builder()
                .anomalyReports(true)
                .bindAddress(Exchange.loopback())
                .identity(new DeviceIdentity(0xFFFF, 12, 1, 1, 0, 0, 1234, "My device", 3))
                .build()) {
            server.start();
            byte[] reply = ExampleSupport.vendorExchange(server.address()).get(1);
            String hex = HexFormat.of().formatHex(reply);
            // The session handle, octets 4 to 7, is random.
            assertThat(hex.substring(0, 8) + hex.substring(16)).isEqualTo(("6f001600 00000000 0100000000000000"
                    + " 00000000 00000000 0000 0200 00000000 b2000600 8e000000 ffff").replace(" ", ""));
        }
    }
}
