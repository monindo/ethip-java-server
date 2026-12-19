package com.monindo.protocol.ethip.server.docs.examples;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.server.AssemblyObject;
import com.monindo.protocol.ethip.server.EthipServer;
import com.monindo.protocol.ethip.server.ExampleSupport;
import com.monindo.protocol.ethip.server.IoListener;
import com.monindo.protocol.ethip.server.WritePolicy;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import org.junit.jupiter.api.Test;

/** The code of docs/tutorials/first-io-adapter.md and of docs/how-to/serve-io.md. */
class IoAdapterExample {

    /** Addresses of a real network: compiles only. */
    void theAddress() {
        InetSocketAddress bind = new InetSocketAddress("192.0.2.20", 44818);
    }

    /** The tutorial: the same builder as the test below, without its test ports. */
    void declareTheConnections(InetSocketAddress bind, DeviceIdentity identity, WritePolicy policy,
            AssemblyObject input, AssemblyObject output, AssemblyObject config, IoListener listener) {
        EthipServer.Builder builder = EthipServer.builder()
                .anomalyReports(true)
                .bindAddress(bind)
                .identity(identity)
                .policy(policy)
                .assembly(input).assembly(output).assembly(config)
                .exclusiveOwner(config, output, input)
                .inputOnly(config, 152, input)        // 152 is the heartbeat point
                .ioListener(listener);
        EthipServer server = builder.build();
        server.start();
    }

    void howTo(DeviceIdentity identity, AssemblyObject input, AssemblyObject output, AssemblyObject config,
            WritePolicy policy, IoListener listener) {
        EthipServer server = EthipServer.builder()
                .anomalyReports(true)
                .bindAddress(new InetSocketAddress("192.0.2.20", 44818))
                .identity(identity)
                .policy(policy)
                .assembly(input).assembly(output).assembly(config)
                .exclusiveOwner(config, output, input)
                .inputOnly(config, 152, input)        // 152 is the heartbeat point
                .ioListener(listener)
                .build();
        server.start();
    }

    void multicast(EthipServer.Builder builder, AssemblyObject config, AssemblyObject input) throws IOException {
        builder.listenOnly(config, 153, input)
                .multicast(InetAddress.getByName("239.192.1.0"));
    }

    @Test
    void theTutorialRuns() throws Exception {
        InetSocketAddress bind = Exchange.loopback();
        DeviceIdentity identity = new DeviceIdentity(0xFFFF, 12, 1, 1, 0, 0, 1234, "My device", 3);

        AssemblyObject input = new AssemblyObject(100, 32);   // the originator reads it
        AssemblyObject output = new AssemblyObject(150, 32);  // the originator writes it
        AssemblyObject config = new AssemblyObject(151, 10);

        WritePolicy policy = WritePolicy.builder().allowAssembly(150).allowAssembly(151).build();

        IoListener listener = new IoListener() {
            @Override
            public void runChanged(Connection connection, boolean run) {
                System.out.println(run ? "run" : "idle");
            }

            @Override
            public void outputChanged(Connection connection, CipData data) {
                System.out.println("outputs " + data.hex());
            }

            @Override
            public void ended(Connection connection, String reason) {
                System.out.println("ended: " + reason + " - outputs to the safe state");
            }
        };

        var stdout = System.out;
        var captured = new ByteArrayOutputStream();
        try (DatagramSocket originator = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))) {
            System.setOut(new PrintStream(captured, true));
            EthipServer.Builder builder = EthipServer.builder()
                    .anomalyReports(true)
                    .bindAddress(bind)
                    .identity(identity)
                    .policy(policy)
                    .assembly(input).assembly(output).assembly(config)
                    .exclusiveOwner(config, output, input)
                    .inputOnly(config, 152, input)        // 152 is the heartbeat point
                    .ioListener(listener);
            EthipServer server = ExampleSupport.ioPorts(builder, originator.getLocalPort()).build();
            server.start();

            byte[] values = new byte[32];
            values[0] = 7;
            input.data(CipData.of(values));

            try (ExampleSupport.Scanner scanner = new ExampleSupport.Scanner(server, originator)) {
                scanner.run(1);
                awaitText(captured, "run");
                awaitText(captured, "outputs 0100");
                awaitText(captured, "ended: timed out - outputs to the safe state");
            }
            server.close();
        } finally {
            System.setOut(stdout);
        }
        assertThat(output.data().bytes()[0]).isEqualTo((byte) 1);
    }

    private static void awaitText(ByteArrayOutputStream output, String text) throws InterruptedException {
        for (int i = 0; i < 200 && !output.toString().contains(text); i++) {
            Thread.sleep(50);
        }
        assertThat(output.toString()).contains(text);
    }
}
