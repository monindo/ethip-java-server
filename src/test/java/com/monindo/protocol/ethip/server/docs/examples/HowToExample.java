package com.monindo.protocol.ethip.server.docs.examples;

import java.util.concurrent.Executor;
import java.util.concurrent.CompletableFuture;
import java.net.UnknownHostException;
import com.monindo.protocol.ethip.server.WriteRequest;
import com.monindo.protocol.ethip.server.WriteHandler;
import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipType;
import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.TagValue;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.server.AssemblyObject;
import com.monindo.protocol.ethip.server.EthipServer;
import com.monindo.protocol.ethip.server.IpNetwork;
import com.monindo.protocol.ethip.server.ServerLimits;
import com.monindo.protocol.ethip.server.WritePolicy;
import com.monindo.protocol.ethip.server.logix.StructureDefinition;
import com.monindo.protocol.ethip.server.logix.StructureMember;
import com.monindo.protocol.ethip.server.logix.TagStore;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The code of the how-to guides. */
class HowToExample {

    private final DeviceIdentity identity = new DeviceIdentity(0xFFFF, 12, 1, 1, 0, 0, 1234, "My device", 3);
    private final InetSocketAddress bind = Exchange.loopback();

    /** Starts and stops what a guide has configured. */
    private static void start(EthipServer.Builder builder) {
        try (EthipServer server = builder.build()) {
            server.start();
            long refused = server.statistics().count(DiagnosticEvent.Type.SECURITY_REFUSED);
            assertThat(refused).isZero();
        }
    }

    // ---- serve-tags.md

    @Test
    void tags() throws IOException {
        TagStore tags = new TagStore();
        tags.define("Counter", CipType.DINT);
        tags.define("Samples", CipType.DINT, 300);
        tags.define("Name", StructureDefinition.STRING, 0);
        tags.set("Counter", TagValue.of(CipType.DINT, 42));

        tags.define("Program:Main.Count", CipType.DINT);
        tags.set("Program:Main.Count", TagValue.of(CipType.DINT, 7));

        StructureDefinition pump = new StructureDefinition(0x101, "Pump", 0x1234, 8, List.of(
                StructureMember.bool("Running", 0, 0),
                StructureMember.atomic("Speed", CipType.DINT, 4)));
        tags.define("Pump", pump, 0);

        WritePolicy policy = WritePolicy.builder()
                .allowTag("Counter")
                .allowAssembly(150)
                .build();
        assertThat(policy.allowsTag("Counter")).isTrue();
        assertThat(tags.find("Pump")).isPresent();
    }

    /** The address of a real network: compiles only. */
    void startTheServer(TagStore tags, WritePolicy policy) throws IOException {
        EthipServer server = EthipServer.builder()
                .anomalyReports(true)
                .bindAddress(new InetSocketAddress("192.0.2.20", 44818))
                .identity(identity)
                .assembly(new AssemblyObject(100, 32))
                .assembly(new AssemblyObject(150, 32))
                .tags(tags)
                .policy(policy)
                .onTagWrite(name -> System.out.println("written: " + name))
                .allowPeers(new IpNetwork(InetAddress.getByName("192.0.2.0"), 24))
                .build();
        server.start();
        server.close();
    }

    // ---- serve-assemblies.md

    @Test
    void assemblies() {
        AssemblyObject measurements = new AssemblyObject(100, 8);
        AssemblyObject commands = new AssemblyObject(150, 8);

        WritePolicy policy = WritePolicy.builder().allowAssembly(150).build();

        EthipServer.Builder builder = EthipServer.builder()
                .anomalyReports(true)
                .bindAddress(bind)
                .identity(identity)
                .policy(policy)
                .assembly(measurements)
                .assembly(commands)
                .onAssemblyWrite(instance -> System.out.println("assembly written: " + instance));

        measurements.data(CipData.of(new byte[] {1, 2, 3, 4, 5, 6, 7, 8}));
        CipData received = commands.data();
        assertThat(received.length()).isEqualTo(8);
        start(builder);
    }

    // ---- handle-resets.md

    @Test
    void resets() {
        WritePolicy policy = WritePolicy.builder().allowReset().build();

        EthipServer.Builder builder = EthipServer.builder()
                .anomalyReports(true)
                .bindAddress(bind)
                .identity(identity)
                .policy(policy)
                .onReset(() -> System.out.println("reset asked"));
        start(builder);
    }

    // ---- restrict-access.md

    /** The address of a real network: compiles only. */
    void oneInterface() {
        InetSocketAddress bind = new InetSocketAddress("192.0.2.20", 44818);
    }

    @Test
    void restrictAccess() throws IOException {
        EthipServer.Builder builder = EthipServer.builder()
                .anomalyReports(true)
                .bindAddress(bind)
                .identity(identity)
                .allowPeers(new IpNetwork(InetAddress.getByName("192.0.2.10"), 32))
                .allowPeers(new IpNetwork(InetAddress.getByName("192.0.2.64"), 26));

        WritePolicy policy = WritePolicy.builder()
                .allowTag("Setpoint")
                .allowAssembly(150)
                .build();

        ServerLimits d = ServerLimits.defaults();
        ServerLimits tight = new ServerLimits(8, 2, 4, d.requestsInFlightPerSession(), d.requestsInFlight(),
                d.encapsulationDataOctets(), d.udpIdentityRepliesPerSecond(), d.udpIdentityRepliesPerPeer(),
                Duration.ofSeconds(60), d.partialMessageTimeout(), 2, d.minimumRpi(), d.ioDataOctets());
        start(builder.policy(policy).limits(tight));
    }

    // ---- observe-the-server.md

    @Test
    void observe() {
        EthipServer.Builder builder = EthipServer.builder()
                .anomalyReports(true)
                .bindAddress(bind)
                .identity(identity)
                .diagnostics(event -> {
                    if (event.type().name().startsWith("SECURITY_")) {
                        System.err.println(event.type() + " " + event.peer() + " " + event.detail());
                    }
                });
        start(builder);
    }

    static void decideWrites() throws UnknownHostException {
        InetAddress hmi = InetAddress.getByName("192.0.2.10");
        EthipServer.builder()
                .writeHandler(write -> CompletableFuture.completedFuture(write.peer().getAddress().equals(hmi)));
    }

    static WriteHandler toEquipment(Equipment equipment, Executor workers) {
        WriteHandler toEquipment = write -> CompletableFuture.supplyAsync(() -> equipment.accept(write), workers);
        return toEquipment;
    }

    interface Equipment {
        boolean accept(WriteRequest write);
    }
}
