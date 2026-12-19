package com.monindo.protocol.ethip.server.docs.examples;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.ethip.CipType;
import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.TagValue;
import com.monindo.protocol.ethip.server.AssemblyObject;
import com.monindo.protocol.ethip.server.EthipServer;
import com.monindo.protocol.ethip.server.WritePolicy;
import com.monindo.protocol.ethip.server.logix.StructureDefinition;
import com.monindo.protocol.ethip.server.logix.StructureMember;
import com.monindo.protocol.ethip.server.logix.TagStore;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

/** The code of docs/tutorials/first-server.md and of README.md. */
class FirstServerExample {

    /** The address of the tutorial: compiles only, the test takes a free port. */
    void theAddress() {
        InetSocketAddress bind = new InetSocketAddress("127.0.0.1", 44818);
    }

    void readme(int vendorId, long serialNumber) {
        TagStore tags = new TagStore();
        tags.define("Counter", CipType.DINT);
        EthipServer server = EthipServer.builder()
                .anomalyReports(true)
                .bindAddress(new InetSocketAddress("192.0.2.20", 44818))
                .identity(new DeviceIdentity(vendorId, 12, 1, 1, 0, 0, serialNumber, "My device", 3))
                .tags(tags)
                .build();
        server.start();
    }

    @Test
    void theTutorialRuns() throws IOException, InterruptedException {
        InetSocketAddress bind = Exchange.loopback();
        DeviceIdentity identity = new DeviceIdentity(0xFFFF, 12, 1, 1, 0, 0, 1234, "My device", 3);

        TagStore tags = new TagStore();
        tags.define("Counter", CipType.DINT);
        tags.define("Setpoint", CipType.DINT);
        tags.define("Samples", CipType.DINT, 300);
        tags.define("Flags", CipType.DWORD);
        tags.set("Counter", TagValue.of(CipType.DINT, 42));

        StructureDefinition pump = new StructureDefinition(0x101, "Pump", 0x1234, 8, List.of(
                StructureMember.bool("Running", 0, 0),
                StructureMember.atomic("Speed", CipType.DINT, 4)));
        tags.define("Pump", pump, 0);

        AssemblyObject input = new AssemblyObject(100, 32);
        AssemblyObject output = new AssemblyObject(150, 32);

        WritePolicy policy = WritePolicy.builder()
                .allowTag("Counter")
                .build();

        List<String> printed = new CopyOnWriteArrayList<>();
        var stdout = System.out;
        var captured = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(captured, true));
        try {
            EthipServer server = EthipServer.builder()
                    .anomalyReports(true)
                    .bindAddress(bind)
                    .identity(identity)
                    .assembly(input)
                    .assembly(output)
                    .tags(tags)
                    .policy(policy)
                    .onTagWrite(name -> System.out.println("written: " + name))
                    .diagnostics(event -> System.out.println(event.type() + " " + event.detail()))
                    .build();
            server.start();

            assertThat(Exchange.readTag(server, "Counter").data().hex()).isEqualTo("c4002a000000");
            assertThat(Exchange.readTag(server, "NoSuchTag").status().general()).isEqualTo(5);
            assertThat(Exchange.writeDint(server, "Counter", 43).status().general()).isZero();
            assertThat(Exchange.writeDint(server, "Setpoint", 1).status().general()).isEqualTo(0x0F);
            awaitText(captured, "written: Counter");
            awaitText(captured, "SECURITY_REFUSED write refused: Setpoint; "
                    + "WritePolicy.Builder.allowTag or allowAllTags allows it");

            tags.set("Counter", TagValue.of(CipType.DINT, 100));
            TagValue current = tags.get("Counter");
            assertThat(current).isEqualTo(TagValue.of(CipType.DINT, 100));

            server.close();
        } finally {
            System.setOut(stdout);
        }
    }

    private static void awaitText(java.io.ByteArrayOutputStream output, String text) throws InterruptedException {
        for (int i = 0; i < 100 && !output.toString().contains(text); i++) {
            Thread.sleep(50);
        }
        assertThat(output.toString()).contains(text);
    }
}
