package com.monindo.protocol.ethip.server;

import static com.monindo.protocol.ethip.server.Wire.path;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipType;
import com.monindo.protocol.ethip.ClassId;
import com.monindo.protocol.ethip.InstanceId;
import com.monindo.protocol.ethip.CipValue;
import com.monindo.protocol.ethip.TagName;
import com.monindo.protocol.ethip.TagValue;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.codec.TagCodec;
import com.monindo.protocol.ethip.kb.Requirement;
import com.monindo.protocol.ethip.server.logix.StructureDefinition;
import com.monindo.protocol.ethip.server.logix.StructureMember;
import com.monindo.protocol.ethip.server.logix.TagStore;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LogixServerTest {

    static final StructureDefinition MOTOR = new StructureDefinition(0x101, "Motor", 0x5A3C, 108, List.of(
            StructureMember.atomic("ZZZZZZZZZZMotor0", CipType.SINT, 0), StructureMember.bool("Enabled", 0, 0),
            StructureMember.bool("Faulted", 1, 0), StructureMember.atomic("Speed", CipType.DINT, 4),
            StructureMember.atomic("Current", CipType.REAL, 8), StructureMember.array("Setpoints", CipType.INT, 4, 12),
            StructureMember.structure("Label", StructureDefinition.STRING, 0, 20)));

    private final TagStore tags = new TagStore();
    private final LinkedBlockingQueue<String> writes = new LinkedBlockingQueue<>();
    private EthipServer server;
    private Wire wire;

    @BeforeEach
    void start() throws IOException {
        tags.define("Flags", CipType.DINT);
        tags.define("Samples", CipType.DINT, 300);
        tags.define("Message", StructureDefinition.STRING, 0);
        tags.define("Pump", MOTOR, 0);
        tags.define("Fans", MOTOR, 3);
        tags.define("Speed", CipType.REAL);
        tags.set("Samples", new TagValue(IntStream.range(0, 300)
                .mapToObj(i -> (CipValue) new CipValue.Integral(CipType.DINT, 7 * i - 1_000)).toList()));
        server = EthipServerTest.builder().tags(tags).onTagWrite(writes::add)
                .policy(WritePolicy.builder().allowTag("Flags").allowTag("Samples").allowTag("Pump")
                        .allowTag("Program:Main.Motor").build()).build();
        server.start();
        wire = Wire.registered(server.address());
    }

    @AfterEach
    void stop() throws IOException {
        wire.close();
        server.close();
    }

    private static Octets.Writer listRequest() {
        return new Octets.Writer().u16(2).u16(1).u16(2);
    }

    /** The names of a symbol list, each with its instance id. */
    private List<String> list(List<CipPath.Segment> scope, long start) throws IOException {
        List<CipPath.Segment> segments = new ArrayList<>(scope);
        segments.add(new CipPath.Logical(CipPath.LogicalType.CLASS, TagCodec.SYMBOL_CLASS));
        segments.add(new CipPath.Logical(CipPath.LogicalType.INSTANCE, start));
        MessageRouter.Reply reply = wire.request(TagCodec.INSTANCE_LIST, new CipPath(segments),
                listRequest().toBytes());
        assertThat(status(reply)).isZero();
        Octets.Reader r = Octets.Reader.of(reply.data());
        List<String> names = new ArrayList<>();
        while (r.remaining() > 0) {
            long instance = r.u32();
            names.add(instance + " " + r.latin1(r.u16()));
            r.u16();
        }
        return names;
    }

    private static CipPath instance(String program, long id) {
        List<CipPath.Segment> segments = new ArrayList<>();
        if (program != null) {
            segments.add(new CipPath.Symbol("Program:" + program));
        }
        segments.add(new CipPath.Logical(CipPath.LogicalType.CLASS, TagCodec.SYMBOL_CLASS));
        segments.add(new CipPath.Logical(CipPath.LogicalType.INSTANCE, id));
        return new CipPath(segments);
    }

    private void definePrograms() {
        tags.define("Program:Main.Count", CipType.DINT);
        tags.define("Late", CipType.INT);
        tags.define("Program:Aux.Count", CipType.DINT);
        tags.define("Program:Main.Motor", MOTOR, 0);
        tags.set("Program:Main.Count", TagValue.of(CipType.DINT, 11));
        tags.set("Program:Aux.Count", TagValue.of(CipType.DINT, 22));
    }

    @Test
    @Requirement("REQ-LGX-027")
    void listsProgramsAndTheirTags() throws IOException {
        definePrograms();
        assertThat(list(List.of(), 0)).containsExactly("1 Flags", "2 Samples", "3 Message", "4 Pump", "5 Fans",
                "6 Speed", "7 Program:Main", "8 Late", "9 Program:Aux");
        assertThat(list(List.of(), 8)).containsExactly("8 Late", "9 Program:Aux");
        assertThat(list(List.of(new CipPath.Symbol("Program:Main")), 0)).containsExactly("1 Count", "2 Motor");
        assertThat(list(List.of(new CipPath.Symbol("Program:Main")), 2)).containsExactly("2 Motor");
        CipPath unknown = new CipPath(List.of(new CipPath.Symbol("Program:None"),
                new CipPath.Logical(CipPath.LogicalType.CLASS, TagCodec.SYMBOL_CLASS),
                new CipPath.Logical(CipPath.LogicalType.INSTANCE, 0)));
        assertThat(status(wire.request(TagCodec.INSTANCE_LIST, unknown, listRequest().toBytes()))).isEqualTo(0x05);
    }

    @Test
    @Requirement("REQ-LGX-027")
    void readsProgramTagsByNameAndByInstanceOfTheirProgram() throws IOException {
        definePrograms();
        byte[] one = new Octets.Writer().u16(1).toBytes();
        assertThat(read("Program:Main.Count", 1).data()).isNotEqualTo(read("Program:Aux.Count", 1).data());
        assertThat(wire.request(TagCodec.READ, instance("Aux", 1), one).data())
                .isEqualTo(read("Program:Aux.Count", 1).data());
        assertThat(wire.request(TagCodec.READ, instance(null, 1), one).data()).isEqualTo(read("Flags", 1).data());
        // The id of a program entry names no tag, and a program tag has no id in the controller scope.
        assertThat(status(wire.request(TagCodec.READ, instance(null, 7), one))).isEqualTo(0x05);
        assertThat(status(read("Count", 1))).isEqualTo(0x05);
        assertThat(status(read("Program:Main", 1))).isEqualTo(0x05);
        assertThat(status(wire.request(TagCodec.READ,
                new CipPath(List.of(new CipPath.Symbol("Program:Main.Count"))), one))).isEqualTo(0x05);
    }

    @Test
    @Requirement("REQ-LGX-027")
    void writesProgramTagsOnlyWhenThePolicyNamesThem() throws IOException {
        definePrograms();
        Octets.Writer write = new Octets.Writer().u16(CipType.DINT.code()).u16(1).u32(5);
        // "Flags" is allowed; no program tag is.
        assertThat(status(send(TagCodec.WRITE, "Program:Main.Count", write))).isEqualTo(0x0F);
        assertThat(status(wire.request(TagCodec.WRITE, instance("Main", 1), write.toBytes()))).isEqualTo(0x0F);
        assertThat(tags.get("Program:Main.Count")).isEqualTo(TagValue.of(CipType.DINT, 11));
    }

    @Test
    @Requirement("REQ-LGX-027")
    void writesAnAllowedProgramTagAndReportsItsFullName() throws Exception {
        definePrograms();
        Octets.Writer write = new Octets.Writer().u16(CipType.DINT.code()).u16(1).u32(1600);
        assertThat(status(send(TagCodec.WRITE, "Program:Main.Motor.Speed", write))).isZero();
        assertThat(writes.poll(5, TimeUnit.SECONDS)).isEqualTo("Program:Main.Motor");
        assertThat(read("Program:Main.Motor.Speed", 1).data().unsigned(2, 4)).isEqualTo(1600);
    }

    @Test
    void refusesBadProgramTagNames() {
        for (String name : List.of("Program:Main", "Program:Main.A.B", "Program:Main[0].A", "Program:.A",
                "Program:Main.A[0]", "Other:Main.A")) {
            assertThatThrownBy(() -> tags.define(name, CipType.DINT)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static CipPath tag(String name) {
        return new CipPath(new TagName(name).segments());
    }

    private MessageRouter.Reply send(int service, String name, Octets.Writer data) throws IOException {
        return wire.request(service, tag(name), data.toBytes());
    }

    private MessageRouter.Reply read(String name, int count) throws IOException {
        return send(TagCodec.READ, name, new Octets.Writer().u16(count));
    }

    private static int status(MessageRouter.Reply r) {
        return r.status().general();
    }

    private static List<Integer> extended(MessageRouter.Reply r) {
        return r.status().extended();
    }

    @Test
    @Requirement("SEC-INPUT-001")
    void octetsAfterTheValuesOfAWriteNeedTheSetting() throws IOException {
        // One DINT declared, then a second copy of the request, as one client sends it.
        byte[] data = new Octets.Writer().u16(0xC4).u16(1).u32(7).u16(3).u32(0x0491054D).toBytes();
        assertThat(status(wire.request(TagCodec.WRITE, tag("Flags"), data))).isEqualTo(0x15);
        assertThat(tags.get("Flags").elements()).containsExactly(new CipValue.Integral(CipType.DINT, 0));
        List<String> seen = new java.util.concurrent.CopyOnWriteArrayList<>();
        List<String> refused = new java.util.concurrent.CopyOnWriteArrayList<>();
        try (EthipServer lenient = EthipServerTest.builder().tags(tags).ignoreDataAfterTagWrite(true)
                .policy(WritePolicy.builder().allowTag("Flags").build()).build();
                EthipServer strict = EthipServerTest.builder().tags(tags).diagnostics(e -> {
                    seen.add(e.detail());
                    if (e.detail().startsWith("write refused")) {
                        refused.add(e.peer());
                    }
                })
                        .policy(WritePolicy.builder().allowTag("Flags").build()).build()) {
            lenient.start();
            strict.start();
            try (Wire other = Wire.registered(strict.address())) {
                assertThat(status(other.request(TagCodec.WRITE, tag("Flags"), data))).isEqualTo(0x15);
                assertThat(status(other.request(TagCodec.WRITE, tag("Speed"), data))).isEqualTo(0x0F);
                for (int i = 0; i < 100 && seen.size() < 3; i++) {
                    Thread.onSpinWait();
                    java.util.concurrent.locks.LockSupport.parkNanos(10_000_000);
                }
                assertThat(seen).anyMatch(d -> d.contains("ignoreDataAfterTagWrite(true)"))
                        .anyMatch(d -> d.contains("write refused: Speed") && d.contains("allowTag"));
                assertThat(refused).hasSize(2).allMatch(peer -> peer.contains("127.0.0.1"));
            }
            try (Wire other = Wire.registered(lenient.address())) {
                assertThat(status(other.request(TagCodec.WRITE, tag("Flags"), data))).isZero();
                assertThat(tags.get("Flags").elements()).containsExactly(new CipValue.Integral(CipType.DINT, 7));
                // Too few octets and a tag that the policy does not allow are refused as before.
                assertThat(status(other.request(TagCodec.WRITE, tag("Flags"),
                        new Octets.Writer().u16(0xC4).u16(1).u16(7).toBytes()))).isEqualTo(0x13);
                assertThat(status(other.request(TagCodec.WRITE, tag("Speed"), data))).isEqualTo(0x0F);
            }
        }
    }

    @Test
    void aTagServerGivesItsProgramName() throws IOException {
        CipPath program = CipPath.of(new ClassId(0x64), new InstanceId(1));
        var reply = wire.request(0x01, program, new byte[0]);
        assertThat(status(reply)).isZero();
        String name = EthipServerTest.IDENTITY.productName();
        assertThat(reply.data()).isEqualTo(new Octets.Writer().u16(name.length()).latin1(name).toData());
        assertThat(status(wire.request(0x0E, program, new byte[0]))).isEqualTo(0x08);
        assertThat(status(wire.request(0x01, CipPath.of(new ClassId(0x64), new InstanceId(2)), new byte[0])))
                .isEqualTo(0x05);
        try (EthipServer named = EthipServerTest.builder().tags(tags).programName("Line 1").build();
                EthipServer bare = EthipServerTest.builder().build()) {
            named.start();
            bare.start();
            try (Wire other = Wire.registered(named.address()); Wire none = Wire.registered(bare.address())) {
                assertThat(other.request(0x01, program, new byte[0]).data())
                        .isEqualTo(new Octets.Writer().u16(6).latin1("Line 1").toData());
                assertThat(status(none.request(0x01, program, new byte[0]))).isEqualTo(0x05);
            }
        }
        assertThatThrownBy(() -> EthipServer.builder().programName("x".repeat(41)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EthipServer.builder().programName("a\n"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement({"REQ-LGX-001", "REQ-LGX-002", "REQ-LGX-003", "REQ-LGX-005", "REQ-LGX-019", "REQ-LGX-021",
        "REQ-LGX-025", "REQ-LGX-018"})
    void readsByNameElementAndMember() throws IOException {
        tags.write("Pump", 0, CipData.of(new byte[] {2}));
        tags.write("Fans", 108 + 12 + 4, CipData.of(new byte[] {7, 0}));
        assertThat(read("Samples[3]", 2).data()).isEqualTo(
                new Octets.Writer().u16(0xC4).u32(-979).u32(-972).toData());
        // The type field of a BOOL gives the number of its bit: Faulted is bit 1, Enabled is bit 0.
        assertThat(read("Pump.Faulted", 1).data().hex()).isEqualTo("c10101");
        assertThat(read("Pump.Enabled", 1).data().hex()).isEqualTo("c10000");
        assertThat(read("Fans[1].Setpoints[2]", 1).data().hex()).isEqualTo("c3000700");
        assertThat(read("Pump", 1).data().length()).isEqualTo(4 + 108);
        assertThat(read("Message", 1).data().length()).isEqualTo(4 + 88);
        assertThat(read("Pump.Label.DATA", 82).data().length()).isEqualTo(2 + 82);
        for (String unknown : List.of("Missing", "Program:Main.Flags", "Flags[0]", "Samples[300]", "Samples[1,2]",
                "Pump.Nothing", "Flags.x")) {
            assertThat(status(read(unknown, 1))).as(unknown).isEqualTo(0x05);
        }
        assertThat(extended(read("Flags", 2))).containsExactly(0x2105);
        assertThat(status(read("Flags", 1))).isZero();
        assertThat(status(send(0x99 & 0x7F, "Flags", new Octets.Writer()))).isEqualTo(0x08);
        assertThat(status(send(TagCodec.READ, "Flags", new Octets.Writer().u8(1)))).isEqualTo(0x13);
    }

    @Test
    @Requirement({"REQ-LGX-007", "REQ-LGX-008", "REQ-LGX-006"})
    void largeReadsAreFragmented() throws IOException {
        var first = read("Samples", 300);
        assertThat(status(first)).isEqualTo(6);
        int received = first.data().length() - 2;
        assertThat(received % 4).isZero();
        while (true) {
            var next = send(TagCodec.READ_FRAGMENTED, "Samples", new Octets.Writer().u16(300).u32(received));
            received += next.data().length() - 2;
            if (status(next) == 0) {
                break;
            }
            assertThat(status(next)).isEqualTo(6);
        }
        assertThat(received).isEqualTo(1_200);
        assertThat(extended(send(TagCodec.READ_FRAGMENTED, "Samples", new Octets.Writer().u16(300).u32(1_201))))
                .containsExactly(0x2105);
        var structures = read("Fans", 3);
        assertThat(status(structures)).isZero();
    }

    @Test
    @Requirement({"REQ-MR-004", "REQ-LGX-006"})
    void aLargeReadInAPacketLeavesRoomForTheOtherAnswers() throws IOException {
        List<CipData> requests = new ArrayList<>();
        for (int count : new int[] {300, 1, 1}) {
            requests.add(MessageRouter.request(TagCodec.READ,
                    new CipPath(new TagName(count == 300 ? "Samples" : "Flags").segments()),
                    new Octets.Writer().u16(count).toData()));
        }
        var reply = wire.request(0x0A, Wire.path(2, 1),
                com.monindo.protocol.ethip.codec.MultipleService.encode(requests).bytes());
        assertThat(status(reply)).isEqualTo(0x1E);
        assertThat(com.monindo.protocol.ethip.codec.MultipleService.decode(reply.data()))
                .extracting(d -> (int) d.unsigned(2, 1)).containsExactly(6, 0x11, 0x11);
    }

    @Test
    @Requirement({"REQ-LGX-004", "REQ-LGX-009", "REQ-LGX-010", "SEC-DANGER-001"})
    void writesFollowThePolicy() throws Exception {
        assertThat(status(send(TagCodec.WRITE, "Speed", new Octets.Writer().u16(0xCA).u16(1).u32(1)))).isEqualTo(0x0F);
        assertThat(status(send(TagCodec.WRITE, "Flags", new Octets.Writer().u16(0xC4).u16(1).u32(5)))).isZero();
        assertThat(writes.poll(5, TimeUnit.SECONDS)).isEqualTo("Flags");
        assertThat(tags.get("Flags")).isEqualTo(TagValue.of(CipType.DINT, 5));
        assertThat(extended(send(TagCodec.WRITE, "Flags", new Octets.Writer().u16(0xC3).u16(1).u16(1))))
                .containsExactly(0x2107);
        assertThat(extended(send(TagCodec.WRITE, "Flags", new Octets.Writer().u16(0xC4).u16(2).u32(1).u32(1))))
                .containsExactly(0x2105);
        assertThat(status(send(TagCodec.WRITE, "Flags", new Octets.Writer().u16(0xC4).u16(1).u16(1))))
                .isEqualTo(0x13);
        assertThat(status(send(TagCodec.WRITE, "Flags", new Octets.Writer().u16(0xC4).u16(1).u32(1).u8(0))))
                .isEqualTo(0x15);
        assertThat(status(send(TagCodec.WRITE_FRAGMENTED, "Samples",
                new Octets.Writer().u16(0xC4).u16(300).u32(4).u32(11).u32(22)))).isZero();
        assertThat(tags.read("Samples", 4, 8).unsigned(0, 4)).isEqualTo(11);
        assertThat(extended(send(TagCodec.WRITE_FRAGMENTED, "Samples",
                new Octets.Writer().u16(0xC4).u16(300).u32(1_200).u32(5)))).containsExactly(0x2104);
        assertThat(extended(send(TagCodec.WRITE_FRAGMENTED, "Samples",
                new Octets.Writer().u16(0xC4).u16(300).u32(1_196).u32(5).u32(5)))).containsExactly(0x2105);
        assertThat(status(send(TagCodec.WRITE, "Pump.Speed", new Octets.Writer().u16(0xC4).u16(1).u32(1_600))))
                .isZero();
        assertThat(status(send(TagCodec.WRITE, "Pump.Faulted", new Octets.Writer().u16(0xC1).u16(1).u8(1)))).isZero();
        assertThat(read("Pump.Faulted", 1).data().hex()).isEqualTo("c10101");
        assertThat(status(send(TagCodec.WRITE, "Pump.Faulted", new Octets.Writer().u16(0xC1).u16(1).u8(0)))).isZero();
        assertThat(read("Pump.Faulted", 1).data().hex()).isEqualTo("c10100");
        // A write can also give the bit number of the member, 1 for Faulted. Another bit number is another type.
        assertThat(status(send(TagCodec.WRITE, "Pump.Faulted", new Octets.Writer().u16(0x01C1).u16(1).u8(0xFF))))
                .isZero();
        assertThat(read("Pump.Faulted", 1).data().hex()).isEqualTo("c10101");
        assertThat(read("Pump.Enabled", 1).data().hex()).isEqualTo("c10000");
        assertThat(extended(send(TagCodec.WRITE, "Pump.Faulted", new Octets.Writer().u16(0x02C1).u16(1).u8(0))))
                .containsExactly(0x2107);
        assertThat(extended(send(TagCodec.WRITE, "Pump.Enabled", new Octets.Writer().u16(0x01C1).u16(1).u8(1))))
                .containsExactly(0x2107);
        assertThat(read("Pump.Faulted", 1).data().hex()).isEqualTo("c10101");
        tags.set("Flags", TagValue.of(CipType.DINT, 0x12345678));
        assertThat(status(send(TagCodec.READ_MODIFY_WRITE, "Flags",
                new Octets.Writer().u16(4).u32(1).u32(0x0FFF_FFFF)))).isZero();
        assertThat(tags.get("Flags")).isEqualTo(TagValue.of(CipType.DINT, 36_984_441));
        assertThat(status(send(TagCodec.READ_MODIFY_WRITE, "Flags", new Octets.Writer().u16(3).zeros(6))))
                .isEqualTo(3);
        assertThat(status(send(TagCodec.READ_MODIFY_WRITE, "Flags", new Octets.Writer().u16(8).zeros(16))))
                .isEqualTo(3);
    }

    private MessageRouter.Reply symbols(long start, int... attributes) throws IOException {
        Octets.Writer w = new Octets.Writer().u16(attributes.length);
        for (int a : attributes) {
            w.u16(a);
        }
        return wire.request(TagCodec.INSTANCE_LIST, path(0x6B, start), w.toBytes());
    }

    @Test
    @Requirement({"REQ-LGX-013", "REQ-LGX-014", "REQ-LGX-024"})
    void theSymbolObject() throws IOException {
        var all = symbols(0, 1, 2, 7, 8);
        assertThat(status(all)).isZero();
        Octets.Reader r = Octets.Reader.of(all.data());
        List<String> names = new ArrayList<>();
        while (r.remaining() > 0) {
            r.u32();
            names.add(r.latin1(r.u16()));
            r.skip(2 + 2 + 12);
        }
        assertThat(names).containsExactly("Flags", "Samples", "Message", "Pump", "Fans", "Speed");
        assertThat(status(symbols(0, 4))).isEqualTo(0x14);
        // What some tag clients ask for: addresses and software control are zero, access is one octet.
        var wide = symbols(0, 1, 2, 3, 5, 6, 8, 10);
        assertThat(status(wide)).isZero();
        assertThat(wide.data().length()).isEqualTo(tags.tags().stream()
                .mapToInt(t -> 4 + 2 + t.name().length() + 2 + 4 + 4 + 4 + 12 + 1).sum());
        assertThat(status(symbols(0, new int[17]))).isEqualTo(0x15);
        var bySymbol = new CipPath(List.of(new CipPath.Logical(CipPath.LogicalType.CLASS, 0x6B),
                new CipPath.Logical(CipPath.LogicalType.INSTANCE, 1)));
        assertThat(wire.request(TagCodec.READ, bySymbol, new byte[] {1, 0}).data().length()).isEqualTo(6);
        for (int i = 0; i < 100; i++) {
            tags.define("Extra_" + i, CipType.DINT);
        }
        assertThat(status(symbols(0, 1, 2))).isEqualTo(6);
    }

    @Test
    @Requirement({"REQ-LGX-015", "REQ-LGX-016", "REQ-LGX-023"})
    void theTemplateAndChangeObjects() throws IOException {
        var attributes = wire.request(3, path(0x6C, 0x101), new Octets.Writer().u16(4).u16(1).u16(2).u16(4).u16(5)
                .toBytes());
        Octets.Reader r = Octets.Reader.of(attributes.data());
        assertThat(r.u16()).isEqualTo(4);
        r.skip(4);
        assertThat(r.u16()).isEqualTo(0x5A3C);
        r.skip(4);
        assertThat(r.u16()).isEqualTo(7);
        r.skip(4);
        int octets = (int) r.u32() * 4 - 23;
        r.skip(4);
        assertThat(r.u32()).isEqualTo(108);
        var definition = wire.request(TagCodec.READ, path(0x6C, 0x101),
                new Octets.Writer().u32(0).u16(octets).toBytes());
        assertThat(status(definition)).isZero();
        assertThat(definition.data().length()).isEqualTo(octets);
        assertThat(new String(definition.data().bytes(), java.nio.charset.StandardCharsets.ISO_8859_1))
                .contains("Motor;n\0", "Speed\0");
        assertThat(extended(wire.request(TagCodec.READ, path(0x6C, 0x101),
                new Octets.Writer().u32(9_999).u16(1).toBytes()))).containsExactly(0x2105);
        assertThat(status(wire.request(3, path(0x6C, 0x101), new byte[] {1, 0, 9, 0}))).isEqualTo(0x0A);
        assertThat(status(wire.request(3, path(0x6C, 0x101), new byte[] {17, 0}))).isEqualTo(0x15);
        assertThat(status(wire.request(3, path(0x6C, 0x222), new byte[] {0, 0}))).isEqualTo(0x05);
        assertThat(status(wire.request(1, path(0x6C, 0x101), new byte[0]))).isEqualTo(0x08);
        var change = wire.request(3, path(0xAC, 1), new Octets.Writer().u16(5).u16(1).u16(2).u16(3).u16(4).u16(10)
                .toBytes());
        assertThat(status(change)).isZero();
        assertThat(status(wire.request(3, path(0xAC, 1), new byte[] {1, 0, 7, 0}))).isEqualTo(0x14);
        assertThat(status(wire.request(3, path(0xAC, 1), new byte[] {17, 0}))).isEqualTo(0x15);
    }

    @Test
    void aSmallConnectionLimitsTheReply() throws IOException {
        var p = ConnectionManager.classThreeParameters(100, false);
        var open = new ConnectionManager.ForwardOpen(false, 0, 9, new ConnectionManager.Triad(3, 1, 1), 2,
                2_000_000, p, 2_000_000, p, 0xA3, CipData.of(Wire.encoded(path(2, 1))));
        var opened = ConnectionManager.decodeOpened(
                wire.request(0x54, ConnectionManager.PATH, ConnectionManager.encode(open).bytes()).data());
        var reply = wire.connected(opened.otConnectionId(), 1, MessageRouter.request(TagCodec.READ, tag("Samples"),
                new Octets.Writer().u16(300).toData()));
        assertThat(status(reply)).isEqualTo(6);
        assertThat(reply.data().length()).isLessThanOrEqualTo(98 - 4);
    }

    @Test
    void programsShareTheInstanceIdsOfTheControllerScope() {
        TagStore store = new TagStore();
        store.define("Program:A.x", CipType.DINT);
        store.define("y", CipType.DINT);
        store.define("Program:B.z", CipType.DINT);
        store.define("Program:A.w", CipType.DINT);
        store.define("v", CipType.DINT);
        assertThat(store.programs()).containsExactly(java.util.Map.entry("Program:A", 1),
                java.util.Map.entry("Program:B", 3));
        assertThat(store.find("y").orElseThrow().instanceId()).isEqualTo(2);
        assertThat(store.find("v").orElseThrow().instanceId()).isEqualTo(4);
        assertThatThrownBy(() -> store.programs().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void aRefusedDefinitionRegistersNoTemplate() {
        StructureDefinition first = new StructureDefinition(0x300, "First", 1, 4,
                List.of(StructureMember.atomic("a", CipType.DINT, 0)));
        assertThatThrownBy(() -> tags.define("Flags", first, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThat(tags.structure(0x300)).isEmpty();
        StructureDefinition second = new StructureDefinition(0x300, "Second", 2, 4,
                List.of(StructureMember.atomic("b", CipType.DINT, 0)));
        tags.define("Later", second, 0);
        assertThat(tags.structure(0x300)).contains(second);
    }

    @Test
    void theStoreChecksItsInput() {
        for (org.assertj.core.api.ThrowableAssert.ThrowingCallable bad : List
                .<org.assertj.core.api.ThrowableAssert.ThrowingCallable>of(
                        () -> tags.define("Flags", CipType.DINT), () -> tags.define("a.b", CipType.DINT),
                        () -> tags.define("b", CipType.BOOL, 4), () -> tags.define("b", CipType.DINT, 0),
                        () -> tags.define("b", CipType.LINT, 65_536), () -> tags.get("none"),
                        () -> tags.set("Flags", TagValue.of(CipType.INT, 1)),
                        () -> tags.define("b", new StructureDefinition(0x101, "Other", 1, 4,
                                List.of(StructureMember.atomic("a", CipType.DINT, 0))), 0),
                        () -> new StructureDefinition(1, "x", 1, 4,
                                List.of(StructureMember.atomic("a", CipType.DINT, 0))),
                        () -> new StructureDefinition(0x200, "x", 1, 4,
                                List.of(StructureMember.atomic("a", CipType.LINT, 0))),
                        () -> StructureMember.bool("a", 8, 0), () -> StructureMember.atomic("", CipType.DINT, 0))) {
            assertThatThrownBy(bad).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(tags.find("Flags")).isPresent();
        assertThat(tags.structure(0x0FCE)).contains(StructureDefinition.STRING);
    }
}
