package com.monindo.protocol.ethip.server.snippets;

import java.util.concurrent.CompletableFuture;
import java.net.UnknownHostException;
import com.monindo.protocol.ethip.server.WriteRequest;
import com.monindo.protocol.ethip.server.WriteHandler;
import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipType;
import com.monindo.protocol.ethip.CipValue;
import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.TagName;
import com.monindo.protocol.ethip.TagValue;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.server.AssemblyObject;
import com.monindo.protocol.ethip.server.EthipServer;
import com.monindo.protocol.ethip.server.ExampleSupport;
import com.monindo.protocol.ethip.server.IoListener;
import com.monindo.protocol.ethip.server.IpNetwork;
import com.monindo.protocol.ethip.server.ServerLimits;
import com.monindo.protocol.ethip.server.WritePolicy;
import com.monindo.protocol.ethip.server.logix.StructureDefinition;
import com.monindo.protocol.ethip.server.logix.StructureMember;
import com.monindo.protocol.ethip.server.logix.TagStore;
import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

/**
 * The code examples of the Javadoc. The Javadoc shows the regions between {@code @start} and {@code @end}; the
 * assertions after a region check what its comments say. The servers run on the loopback: a {@code @replace} shows
 * the address of a real network instead.
 */
class JavadocSnippetsTest {

    private static final DeviceIdentity IDENTITY = new DeviceIdentity(0xFFFF, 12, 1, 1, 0, 0, 1234, "My device", 3);

    private final List<String> seen = new CopyOnWriteArrayList<>();

    @Test
    void theQuickStartServes() throws Exception {
        InetSocketAddress bind = loopback();
        int vendorId = IDENTITY.vendorId();
        long serialNumber = IDENTITY.serialNumber();
        // @start region=quick-start
        TagStore tags = new TagStore();
        tags.define("Counter", CipType.DINT);
        tags.define("Setpoint", CipType.DINT);

        WritePolicy policy = WritePolicy.builder()
                .allowTag("Setpoint")                            // clients may write Setpoint only
                .build();

        EthipServer server = EthipServer.builder()
                // @replace substring="(bind)" replacement='(new InetSocketAddress("192.0.2.20", 44818))' :
                .bindAddress(bind)
                .identity(new DeviceIdentity(vendorId, 12, 1, 1, 0, 0, serialNumber, "My device", 3))
                .tags(tags)
                .policy(policy)
                .anomalyReports(true)
                .build();
        server.start();                                          // clients can connect until server.close()
        tags.set("Counter", TagValue.of(CipType.DINT, 42));      // the application changes values at any time
        // @end
        try {
            assertThat(readTag(server, "Counter").data().hex()).isEqualTo("c4002a000000");
            assertThat(writeDint(server, "Setpoint", 7).status().general()).isZero();
            assertThat(writeDint(server, "Counter", 7).status().general()).isEqualTo(0x0F);
            assertThat(tags.get("Setpoint")).isEqualTo(TagValue.of(CipType.DINT, 7));
            assertThat(tags.get("Counter")).isEqualTo(TagValue.of(CipType.DINT, 42));
        } finally {
            server.close();
        }
    }

    @Test
    void theTagsDefine() {
        // @start region=tags
        TagStore tags = new TagStore();
        tags.define("Counter", CipType.DINT);                    // one value, 0 at the start
        tags.define("Levels", CipType.REAL, 100);                // an array of 100 REAL
        tags.define("Program:Main.Step", CipType.INT);           // a tag of the program Main
        tags.define("Name", StructureDefinition.STRING, 0);      // the built-in string

        tags.set("Levels", new TagValue(List.of(                 // from the first element
                new CipValue.Floating(CipType.REAL, 1.5),
                new CipValue.Floating(CipType.REAL, 2.5))));
        TagValue levels = tags.get("Levels");                    // all 100 elements
        double first = ((CipValue.Floating) levels.elements().get(0)).value();
        // @end
        assertThat(first).isEqualTo(1.5);
        assertThat(levels.elements()).hasSize(100);
        assertThat(tags.find("Program:Main.Step")).isPresent();
    }

    @Test
    void theStructureDefines() {
        // @start region=structure
        StructureDefinition pump = new StructureDefinition(0x101, "Pump", 0x1234, 8, List.of(
                StructureMember.bool("Running", 0, 0),           // bit 0 of the octet at offset 0
                StructureMember.atomic("Speed", CipType.DINT, 4)));
        TagStore tags = new TagStore();
        tags.define("Pump", pump, 0);                            // one structure
        tags.define("Pumps", pump, 4);                           // an array of 4 structures

        tags.write("Pumps", 8 + 4, CipData.of(new byte[] {(byte) 0xE8, 0x03, 0, 0})); // Pumps[1].Speed = 1000
        // @end
        assertThat(tags.read("Pumps", 12, 4).hex()).isEqualTo("e8030000");
    }

    @Test
    void thePolicyBuilds() {
        // @start region=policy
        WritePolicy policy = WritePolicy.builder()
                .allowTag("Setpoint")
                .allowTag("Program:Main.Mode")                   // the full name of a program tag
                .allowAssembly(150)                              // the output assembly of an I/O connection
                .build();
        // @end
        assertThat(policy.allowsTag("Setpoint")).isTrue();
        assertThat(policy.allowsTag("Counter")).isFalse();
        assertThat(policy.allowsReset()).isFalse();
        assertThat(policy.allowsAssembly(150)).isTrue();
    }

    @Test
    void theConfigurationBuilds() throws Exception {
        TagStore tags = new TagStore();
        // @start region=configure
        ServerLimits defaults = ServerLimits.defaults();
        ServerLimits limits = new ServerLimits(16, 2, defaults.class3Connections(),
                defaults.requestsInFlightPerSession(), defaults.requestsInFlight(),
                defaults.encapsulationDataOctets(), defaults.udpIdentityRepliesPerSecond(),
                defaults.udpIdentityRepliesPerPeer(), Duration.ofSeconds(30),
                defaults.partialMessageTimeout(), defaults.ioConnections(), defaults.minimumRpi(),
                defaults.ioDataOctets());                        // 16 sessions, 2 for each peer, 30 s idle

        EthipServer server = EthipServer.builder()
                .bindAddress(new InetSocketAddress("0.0.0.0", 44818)) // the wildcard: UDP discovery works
                .identity(IDENTITY)
                .tags(tags)
                .allowPeers(new IpNetwork(InetAddress.getByName("192.0.2.0"), 24)) // other hosts are not served
                .limits(limits)
                .onTagWrite(name -> seen.add("written: " + name))
                .diagnostics(event -> seen.add(event.type() + " " + event.detail()))
                .anomalyReports(true)
                .build();
        // @end
        assertThat(limits.sessions()).isEqualTo(16);
        server.close();
    }

    @Test
    void theIoAdapterRuns() throws Exception {
        InetSocketAddress bind = loopback();
        try (DatagramSocket originator = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(),
                0))) {
            int port = originator.getLocalPort();
            // @start region=io
            AssemblyObject input = new AssemblyObject(100, 32);      // the originator reads it
            AssemblyObject output = new AssemblyObject(150, 32);     // the originator writes it
            AssemblyObject config = new AssemblyObject(151, 0);      // the originator can send configuration data

            IoListener listener = new IoListener() {
                @Override
                public void outputChanged(Connection connection, CipData data) {
                    seen.add("outputs " + data.hex());               // drive the outputs from the data
                }

                @Override
                public void ended(Connection connection, String reason) {
                    seen.add("ended: " + reason);                    // put the outputs in their safe state
                }
            };

            EthipServer.Builder builder = EthipServer.builder()
                    // @replace substring="(bind)" replacement='(new InetSocketAddress("192.0.2.20", 44818))' :
                    .bindAddress(bind)
                    .identity(IDENTITY)
                    .assembly(input)
                    .assembly(output)
                    .assembly(config)
                    .exclusiveOwner(config, output, input)
                    .policy(WritePolicy.builder().allowAssembly(150).allowAssembly(151).build())
                    .ioListener(listener)
                    .anomalyReports(true);
            // @replace substring="ioPorts(builder, port)" replacement="builder" :
            EthipServer server = ioPorts(builder, port).build();
            server.start();
            input.data(CipData.of(new byte[32]));                // the next datagram carries the new input data
            // @end
            try (ExampleSupport.Scanner scanner = new ExampleSupport.Scanner(server, originator)) {
                scanner.run(1);
                for (int i = 0; i < 100 && seen.stream().noneMatch(s -> s.startsWith("ended")); i++) {
                    Thread.sleep(50);
                }
            }
            server.close();
        }
        assertThat(seen).anyMatch(s -> s.startsWith("outputs 01")).anyMatch(s -> s.startsWith("ended: "));
    }

    /** A free port on the loopback, where the documentation shows a fixed address. */
    private static InetSocketAddress loopback() {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
    }

    /** The builder with the I/O ports of the test: the server cannot use port 2222 on a shared host. */
    private static EthipServer.Builder ioPorts(EthipServer.Builder builder, int port) {
        return ExampleSupport.ioPorts(builder, port);
    }

    private static MessageRouter.Reply readTag(EthipServer server, String name) throws IOException {
        return ExampleSupport.request(server.address(), 0x4C, new CipPath(new TagName(name).segments()),
                new Octets.Writer().u16(1).toBytes());
    }

    private static MessageRouter.Reply writeDint(EthipServer server, String name, int value) throws IOException {
        return ExampleSupport.request(server.address(), 0x4D, new CipPath(new TagName(name).segments()),
                new Octets.Writer().u16(0xC4).u16(1).u32(value).toBytes());
    }

    @Test
    void writeHandler() throws UnknownHostException {
        InetAddress hmi = InetAddress.getByName("192.0.2.10");
        InetSocketAddress from = new InetSocketAddress(hmi, 50_000);
        InetSocketAddress other = new InetSocketAddress(InetAddress.getByName("192.0.2.11"), 50_000);
        // @start region=write-handler
        WriteHandler fromTheHmiOnly = request -> CompletableFuture.completedFuture(request.peer().getAddress().equals(hmi));
        // @end
        CipData value = CipData.of(new byte[] {1});
        assertThat(fromTheHmiOnly.accept(new WriteRequest.Tag(from, "Count", 0, value)).toCompletableFuture().join())
                .isTrue();
        assertThat(fromTheHmiOnly.accept(new WriteRequest.Assembly(other, 100, value))
                .toCompletableFuture().join()).isFalse();
    }
}

