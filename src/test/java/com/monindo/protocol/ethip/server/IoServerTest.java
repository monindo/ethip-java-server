package com.monindo.protocol.ethip.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.IdentityItem;
import com.monindo.protocol.ethip.codec.IoDatagram;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.codec.SockaddrInfo;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.kb.Requirement;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The I/O adapter against a plain originator on the loopback. */
class IoServerTest {

    private static final int CONFIG = 151;
    private static final int OUTPUT = 150;
    private static final int INPUT = 100;
    private static final int INPUT_ONLY = 152;
    private static final int LISTEN_ONLY = 153;
    private static final int P2P = ConnectionManager.POINT_TO_POINT;
    private static final int MULTICAST = ConnectionManager.MULTICAST;
    /** 20 ms, so that x64 gives a timeout of 1.28 s. */
    private static final long RPI = 20_000;

    private final AssemblyObject config = new AssemblyObject(CONFIG, 4);
    private final AssemblyObject output = new AssemblyObject(OUTPUT, 4);
    private final AssemblyObject input = new AssemblyObject(INPUT, 8);
    private final LinkedBlockingQueue<String> events = new LinkedBlockingQueue<>();
    private DatagramSocket originator;
    private EthipServer server;
    private int serial;

    private EthipServer.Builder builder() {
        return EthipServerTest.builder().assembly(config).assembly(output).assembly(input)
                .exclusiveOwner(config, output, input).inputOnly(config, INPUT_ONLY, input)
                .ioPorts(0, originator.getLocalPort()).ioListener(new IoListener() {
                    @Override
                    public void opened(Connection c) {
                        events.add("opened " + c.type());
                    }

                    @Override
                    public void runChanged(Connection c, boolean run) {
                        events.add("run " + run);
                    }

                    @Override
                    public void outputChanged(Connection c, CipData data) {
                        events.add("output " + data.hex());
                    }

                    @Override
                    public void ended(Connection c, String reason) {
                        events.add("ended " + c.type() + " " + reason);
                    }
                });
    }

    private static InetAddress group() throws IOException {
        return InetAddress.getByName("239.192.1.0");
    }

    private static WritePolicy writes() {
        return WritePolicy.builder().allowAssembly(OUTPUT).allowAssembly(CONFIG).build();
    }

    private void start(EthipServer.Builder b) {
        server = b.build();
        server.start();
    }

    @BeforeEach
    void open() throws IOException {
        originator = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        originator.setSoTimeout(3_000);
        input.data(CipData.of(new byte[] {1, 2, 3, 4, 5, 6, 7, 8}));
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.close();
        }
        originator.close();
    }

    // ---- the originator

    /** Stands for a connection path without a configuration instance. */
    private static final int NONE = -1;

    private static CipData connectionPath(int cfg, int out, int in, byte[] data) {
        List<CipPath.Segment> segments = new ArrayList<>();
        segments.add(new CipPath.Logical(CipPath.LogicalType.CLASS, 4));
        if (cfg != NONE) {
            segments.add(new CipPath.Logical(CipPath.LogicalType.INSTANCE, cfg));
        }
        segments.add(new CipPath.Logical(CipPath.LogicalType.CONNECTION_POINT, out));
        segments.add(new CipPath.Logical(CipPath.LogicalType.CONNECTION_POINT, in));
        CipPath path = new CipPath(segments);
        if (data.length > 0) {
            path = path.then(new CipPath.Data(CipData.of(data)));
        }
        return CipData.of(Wire.encoded(path));
    }

    private static CipData keyed(CipPath.ElectronicKey key, CipData path) {
        if (key == null) {
            return path;
        }
        return new Octets.Writer().bytes(Wire.encoded(new CipPath(List.of(key)))).data(path).toData();
    }

    /** A Forward_Open under construction: the defaults ask for the exclusive owner. */
    private final class Ask {

        private int out = OUTPUT;
        private int in = INPUT;
        private int otSize = 10;
        private int toSize = 10;
        private int otType = P2P;
        private int toType = P2P;
        private long otRpi = RPI;
        private long toRpi = RPI;
        private int multiplier = 4;
        private int trigger = 0x01;
        private byte[] configData = new byte[0];
        private int cfg = CONFIG;
        private CipPath.ElectronicKey key;
        private boolean large;
        private ConnectionManager.Triad triad = new ConnectionManager.Triad(++serial, 1, 99);

        private Ask listen(int point) {
            out = point;
            otSize = 2;
            toType = point == LISTEN_ONLY ? MULTICAST : toType;
            return this;
        }

        private ConnectionManager.ForwardOpen request() {
            return new ConnectionManager.ForwardOpen(large, 0, 1_000 + triad.serial(), triad, multiplier, otRpi,
                    ConnectionManager.parameters(otType, 2, otSize, large), toRpi,
                    ConnectionManager.parameters(toType, 2, toSize, large), trigger,
                    keyed(key, connectionPath(cfg, out, in, configData)));
        }
    }

    /** A reply with the connection it opened, when it did. */
    private record Answer(MessageRouter.Reply reply, List<Cpf.Item> items, ConnectionManager.ForwardOpen request) {

        private ConnectionManager.Opened opened() {
            assertThat(reply.status().general()).as("status %s", reply.status()).isZero();
            return ConnectionManager.decodeOpened(reply.data());
        }

        private int extended() {
            return reply.status().extended().get(0);
        }
    }

    private static Answer send(Wire w, Ask ask) throws IOException {
        ConnectionManager.ForwardOpen request = ask.request();
        Encapsulation r = w.exchange(Encapsulation.SEND_RR_DATA, Cpf.unconnected(10, MessageRouter.request(
                request.large() ? ConnectionManager.LARGE_FORWARD_OPEN : ConnectionManager.FORWARD_OPEN,
                ConnectionManager.PATH, ConnectionManager.encode(request))));
        List<Cpf.Item> items = Cpf.parseMessage(r.data());
        return new Answer(MessageRouter.parseReply(Cpf.unconnectedData(items)), items, request);
    }

    private static MessageRouter.Reply close(Wire w, ConnectionManager.Triad triad) throws IOException {
        return w.request(MessageRouter.request(ConnectionManager.FORWARD_CLOSE, ConnectionManager.PATH,
                ConnectionManager.encodeForwardClose(triad, CipData.empty())));
    }

    private void produce(long id, long sequence, String bodyHex) throws IOException {
        byte[] octets = new IoDatagram(id, sequence, (int) sequence, CipData.of(HexFormat.of().parseHex(bodyHex)))
                .encode();
        originator.send(new DatagramPacket(octets, octets.length, server.ioAddress()));
    }

    private IoDatagram consume() throws IOException {
        DatagramPacket p = new DatagramPacket(new byte[2_000], 2_000);
        originator.receive(p);
        return IoDatagram.decode(Arrays.copyOf(p.getData(), p.getLength()));
    }

    /** The next datagram of one connection; others may still be in the socket buffer. */
    private IoDatagram consume(long id) throws IOException {
        for (int i = 0; i < 500; i++) {
            IoDatagram d = consume();
            if (d.connectionId() == id) {
                return d;
            }
        }
        throw new AssertionError("no datagram of the connection");
    }

    private void silence() throws IOException {
        originator.setSoTimeout(200);
        assertThatThrownBy(() -> {
            for (int i = 0; i < 100; i++) {
                consume();
            }
        }).isInstanceOf(SocketTimeoutException.class);
        originator.setSoTimeout(3_000);
    }

    private String event() throws InterruptedException {
        return events.poll(5, TimeUnit.SECONDS);
    }

    // ---- tests

    @Test
    @Requirement({"REQ-IO-001", "REQ-IO-002", "REQ-IO-003", "REQ-IO-004", "REQ-IO-007", "REQ-CM-001",
        "REQ-CM-005"})
    void anExclusiveOwnerExchangesData() throws Exception {
        start(builder().policy(writes()));
        try (Wire w = Wire.registered(server.address())) {
            Answer answer = send(w, new Ask());
            ConnectionManager.Opened opened = answer.opened();
            assertThat(opened.toConnectionId()).isEqualTo(answer.request().toConnectionId());
            assertThat(opened.otApiMicros()).isEqualTo(RPI);
            assertThat(answer.items()).hasSize(2);
            assertThat(event()).isEqualTo("opened EXCLUSIVE_OWNER");

            IoDatagram first = consume(opened.toConnectionId());
            IoDatagram second = consume(opened.toConnectionId());
            assertThat(first.body()).isEqualTo(input.data());
            assertThat(second.sequence()).isEqualTo(first.sequence() + 1);
            assertThat(second.cipSequence()).isEqualTo(first.cipSequence() + 1);

            produce(opened.otConnectionId(), 1, "00000000aabbccdd");
            // Idle: nothing is applied.
            produce(opened.otConnectionId(), 2, "01000000aabbccdd");
            assertThat(event()).isEqualTo("run true");
            assertThat(event()).isEqualTo("output aabbccdd");
            assertThat(output.data().hex()).isEqualTo("aabbccdd");
            produce(opened.otConnectionId(), 3, "0000000011111111");
            assertThat(event()).isEqualTo("run false");
            assertThat(output.data().hex()).isEqualTo("aabbccdd");
            // An old and a repeated sequence number, another size, an unknown connection and junk change nothing.
            produce(opened.otConnectionId(), 3, "0100000022222222");
            produce(opened.otConnectionId(), 2, "0100000022222222");
            produce(opened.otConnectionId(), 4, "0100000022");
            produce(opened.otConnectionId() + 1, 4, "0100000022222222");
            originator.send(new DatagramPacket(new byte[] {1, 2, 3}, 3, server.ioAddress()));
            produce(opened.otConnectionId(), 4, "0100000033333333");
            assertThat(event()).isEqualTo("run true");
            assertThat(event()).isEqualTo("output 33333333");

            assertThat(close(w, answer.request().triad()).status().general()).isZero();
            assertThat(event()).isEqualTo("ended EXCLUSIVE_OWNER closed");
            silence();
            assertThat(close(w, answer.request().triad()).status().extended()).containsExactly(0x0107);
        }
        assertThat(server.statistics().count(DiagnosticEvent.Type.SECURITY_UNMATCHED)).isPositive();
        assertThat(server.statistics().count(DiagnosticEvent.Type.SECURITY_MALFORMED)).isEqualTo(2);
        assertThat(server.statistics().count(DiagnosticEvent.Type.SECURITY_UNEXPECTED)).isEqualTo(2);
    }

    @Test
    @Requirement({"REQ-CM-010", "REQ-CM-011"})
    void anElectronicKeyOpensOrRefusesAnIoConnection() throws Exception {
        start(builder().policy(writes()));
        try (Wire w = Wire.registered(server.address())) {
            Ask wrong = new Ask();
            wrong.key = new CipPath.ElectronicKey(0, 0, 0, 99, 0, false);
            assertThat(send(w, wrong).extended()).isEqualTo(0x0116);
            Ask exact = new Ask();
            exact.key = CipPath.ElectronicKey.of(EthipServerTest.IDENTITY);
            assertThat(send(w, exact).reply().status().general()).isZero();
        }
    }

    @Test
    @Requirement({"REQ-IO-004", "REQ-CM-002"})
    void dataWithoutRunIdleHeaderAndLargeForwardOpen() throws Exception {
        start(builder().policy(writes()));
        try (Wire w = Wire.registered(server.address())) {
            Ask ask = new Ask();
            ask.otSize = 6;
            ask.large = true;
            ConnectionManager.Opened opened = send(w, ask).opened();
            assertThat(event()).startsWith("opened");
            produce(opened.otConnectionId(), 7, "0a0b0c0d");
            assertThat(event()).isEqualTo("run true");
            assertThat(event()).isEqualTo("output 0a0b0c0d");
        }
    }

    @Test
    @Requirement("REQ-IO-005")
    void silenceEndsTheConnection() throws Exception {
        start(builder().policy(writes()));
        try (Wire w = Wire.registered(server.address())) {
            Ask ask = new Ask();
            ask.multiplier = 0;
            Answer answer = send(w, ask);
            ConnectionManager.Opened opened = answer.opened();
            assertThat(event()).startsWith("opened");
            long begin = System.nanoTime();
            produce(opened.otConnectionId(), 1, "0100000001020304");
            assertThat(event()).isEqualTo("run true");
            assertThat(event()).isEqualTo("output 01020304");
            assertThat(event()).isEqualTo("ended EXCLUSIVE_OWNER timed out");
            assertThat(Duration.ofNanos(System.nanoTime() - begin)).isGreaterThanOrEqualTo(Duration.ofMillis(80));
            assertThat(output.data().hex()).isEqualTo("01020304");
            assertThat(close(w, answer.request().triad()).status().extended()).containsExactly(0x0107);
            // The point is free again.
            assertThat(send(w, new Ask()).reply().status().general()).isZero();
        }
    }

    @Test
    @Requirement({"REQ-IO-005", "SEC-RES-001"})
    void anIdleSessionWithAnIoConnectionStays() throws Exception {
        ServerLimits d = ServerLimits.defaults();
        start(builder().policy(writes()).limits(new ServerLimits(d.sessions(), d.sessionsPerPeer(),
                d.class3Connections(), 1, 128, 8_192, 20, 5, Duration.ofMillis(300), d.partialMessageTimeout(), 16,
                d.minimumRpi(), 1_400)));
        try (Wire w = Wire.registered(server.address())) {
            Answer answer = send(w, new Ask());
            ConnectionManager.Opened opened = answer.opened();
            for (int i = 1; i <= 8; i++) {
                produce(opened.otConnectionId(), i, "0100000001020304");
                Thread.sleep(100);
            }
            assertThat(close(w, answer.request().triad()).status().general()).isZero();
            // Without the connection, the silent session is closed.
            assertThat(w.receive()).isNull();
        }
    }

    @Test
    @Requirement({"REQ-CM-003", "REQ-CM-006", "REQ-CM-007", "REQ-ROB-005"})
    void refusals() throws Exception {
        start(builder().policy(writes()));
        try (Wire w = Wire.registered(server.address())) {
            Ask ask = new Ask();
            ask.in = 101;
            assertThat(send(w, ask).extended()).isEqualTo(0x0117);
            ask = new Ask();
            ask.otSize = 9;
            assertThat(send(w, ask).extended()).isEqualTo(0x0127);
            ask = new Ask();
            ask.toSize = 14;
            assertThat(send(w, ask).extended()).isEqualTo(0x0128);
            for (long rpi : new long[] {1, 4_999, 10_000_001}) {
                ask = new Ask();
                ask.otRpi = rpi;
                assertThat(send(w, ask).extended()).isEqualTo(0x0111);
                ask = new Ask();
                ask.toRpi = rpi;
                assertThat(send(w, ask).extended()).isEqualTo(0x0111);
            }
            ask = new Ask();
            ask.multiplier = 8;
            assertThat(send(w, ask).extended()).isEqualTo(0x0111);
            ask = new Ask();
            ask.trigger = 0x21;
            assertThat(send(w, ask).extended()).isEqualTo(0x0103);
            ask = new Ask();
            ask.trigger = 0x00;
            assertThat(send(w, ask).extended()).isEqualTo(0x0103);
            ask = new Ask();
            ask.otType = MULTICAST;
            assertThat(send(w, ask).extended()).isEqualTo(0x0108);
            ask = new Ask();
            ask.toType = ConnectionManager.NULL_CONNECTION;
            assertThat(send(w, ask).extended()).isEqualTo(0x0108);
            // Multicast is off unless the application allows it.
            ask = new Ask();
            ask.toType = MULTICAST;
            assertThat(send(w, ask).extended()).isEqualTo(0x0108);
            ask = new Ask();
            ask.configData = new byte[2];
            assertThat(send(w, ask).extended()).isEqualTo(0x0129);
            assertThat(w.request(0x54, ConnectionManager.PATH, ConnectionManager.encode(new ConnectionManager
                    .ForwardOpen(false, 0, 1, new ConnectionManager.Triad(900, 1, 1), 0, RPI, 0x480A, RPI, 0x480A, 1,
                    CipData.of(Wire.encoded(Wire.path(4, 1))))).bytes()).status().extended()).containsExactly(0x0117);

            Answer owner = send(w, new Ask());
            assertThat(owner.reply().status().general()).isZero();
            assertThat(send(w, new Ask()).extended()).isEqualTo(0x0106);
            ask = new Ask();
            ask.triad = owner.request().triad();
            assertThat(send(w, ask).extended()).isEqualTo(0x0100);
            for (int i = 0; i < 15; i++) {
                assertThat(send(w, new Ask().listen(INPUT_ONLY)).reply().status().general()).isZero();
            }
            assertThat(send(w, new Ask().listen(INPUT_ONLY)).extended()).isEqualTo(0x0113);
        }
    }

    @Test
    @Requirement({"REQ-CM-006", "SEC-NET-001"})
    void theOutputAndTheConfigurationAreWritesThatThePolicyAllows() throws Exception {
        start(builder().policy(WritePolicy.builder().allowAssembly(OUTPUT).build()));
        try (Wire w = Wire.registered(server.address())) {
            Ask ask = new Ask();
            ask.configData = new byte[] {9, 8, 7, 6};
            assertThat(send(w, ask).reply().status().general()).isEqualTo(0x0F);
            assertThat(config.data()).isEqualTo(CipData.of(new byte[4]));
            assertThat(send(w, new Ask()).reply().status().general()).isZero();
        }
        server.close();
        start(builder());
        try (Wire w = Wire.registered(server.address())) {
            assertThat(send(w, new Ask()).reply().status().general()).isEqualTo(0x0F);
            // Reading needs no permission.
            assertThat(send(w, new Ask().listen(INPUT_ONLY)).reply().status().general()).isZero();
        }
    }

    @Test
    @Requirement({"REQ-CM-001", "REQ-IO-002", "SEC-NET-001"})
    void aPathWithoutAConfigurationInstanceOpens() throws Exception {
        start(builder().policy(writes()));
        try (Wire w = Wire.registered(server.address())) {
            Ask ask = new Ask();
            ask.cfg = NONE;
            ConnectionManager.Opened opened = send(w, ask).opened();
            assertThat(consume(opened.toConnectionId()).body()).isEqualTo(input.data());
            assertThat(close(w, ask.triad).status().general()).isZero();

            // Configuration data needs the instance that names its target.
            ask = new Ask();
            ask.cfg = NONE;
            ask.configData = new byte[] {9, 8, 7, 6};
            assertThat(send(w, ask).extended()).isEqualTo(ConnectionManager.INVALID_PATH);
            assertThat(config.data()).isEqualTo(CipData.of(new byte[4]));
        }
        server.close();
        // The shorter path gives no extra right: the output is still a write.
        start(builder());
        try (Wire w = Wire.registered(server.address())) {
            Ask ask = new Ask();
            ask.cfg = NONE;
            assertThat(send(w, ask).reply().status().general()).isEqualTo(0x0F);
        }
    }

    @Test
    void configurationDataIsWritten() throws Exception {
        start(builder().policy(writes()));
        try (Wire w = Wire.registered(server.address())) {
            Ask ask = new Ask();
            ask.configData = new byte[] {9, 8, 7, 6};
            assertThat(send(w, ask).reply().status().general()).isZero();
            assertThat(config.data().hex()).isEqualTo("09080706");
        }
    }

    @Test
    @Requirement("REQ-IO-006")
    void multicastConsumersShareOneProducer() throws Exception {
        start(builder().policy(writes()).multicast(group()).listenOnly(config, LISTEN_ONLY, input));
        try (Wire w = Wire.registered(server.address())) {
            assertThat(send(w, new Ask().listen(LISTEN_ONLY)).extended()).isEqualTo(0x0119);
            Ask ask = new Ask().listen(LISTEN_ONLY);
            ask.toType = P2P;
            assertThat(send(w, ask).extended()).isEqualTo(0x0108);

            Ask first = new Ask();
            first.toType = MULTICAST;
            Answer owner = send(w, first);
            assertThat(owner.items()).hasSize(3);
            assertThat(owner.items().get(2).type()).isEqualTo(Cpf.SOCKADDR_T_O);
            assertThat(SockaddrInfo.decode(owner.items().get(2).data()))
                    .isEqualTo(new InetSocketAddress(group(), 2222));
            assertThat(owner.opened().toConnectionId()).isNotEqualTo(owner.request().toConnectionId());

            Ask slower = new Ask().listen(LISTEN_ONLY);
            slower.toRpi = 2 * RPI;
            assertThat(send(w, slower).extended()).isEqualTo(0x0112);
            Answer listener = send(w, new Ask().listen(LISTEN_ONLY));
            assertThat(listener.opened().toConnectionId()).isEqualTo(owner.opened().toConnectionId());
            assertThat(event()).isEqualTo("opened EXCLUSIVE_OWNER");
            assertThat(event()).isEqualTo("opened LISTEN_ONLY");

            assertThat(close(w, owner.request().triad()).status().general()).isZero();
            assertThat(event()).isEqualTo("ended EXCLUSIVE_OWNER closed");
            assertThat(event()).isEqualTo("ended LISTEN_ONLY no producing connection left");
            assertThat(close(w, listener.request().triad()).status().extended()).containsExactly(0x0107);
        }
    }

    @Test
    @Requirement("REQ-IO-006")
    void multicastDatagramsReachTheGroup() throws Exception {
        NetworkInterface loopback = NetworkInterface.getByInetAddress(InetAddress.getLoopbackAddress());
        start(builder().policy(writes()).multicast(group()));
        try (MulticastSocket member = new MulticastSocket(2222); Wire w = Wire.registered(server.address())) {
            try {
                member.joinGroup(new InetSocketAddress(group(), 2222), loopback);
            } catch (SocketException | UnsupportedOperationException e) {
                assumeTrue(false, "no multicast on the loopback interface of this host");
            }
            assumeTrue(loopback.supportsMulticast(), "no multicast on the loopback interface of this host");
            member.setSoTimeout(3_000);
            Ask ask = new Ask();
            ask.toType = MULTICAST;
            ConnectionManager.Opened opened = send(w, ask).opened();
            DatagramPacket p = new DatagramPacket(new byte[600], 600);
            member.receive(p);
            IoDatagram d = IoDatagram.decode(Arrays.copyOf(p.getData(), p.getLength()));
            assertThat(d.connectionId()).isEqualTo(opened.toConnectionId());
            assertThat(d.body()).isEqualTo(input.data());
        }
    }

    @Test
    void closingTheServerEndsTheConnections() throws Exception {
        start(builder().policy(writes()));
        try (Wire w = Wire.registered(server.address())) {
            assertThat(send(w, new Ask()).reply().status().general()).isZero();
            assertThat(event()).startsWith("opened");
            var services = Cpf.decode(
                    Octets.Reader.of(w.exchange(Encapsulation.LIST_SERVICES, CipData.empty()).data()));
            assertThat(services.get(0).data()).isEqualTo(IdentityItem.services(true));
            server.close();
            assertThat(event()).isEqualTo("ended EXCLUSIVE_OWNER server closed");
        }
    }

    @Test
    void connectionPointsMustFitTheServer() throws IOException {
        AssemblyObject other = new AssemblyObject(200, 4);
        assertThatThrownBy(() -> builder().exclusiveOwner(null, other, input).build())
                .isInstanceOf(IllegalStateException.class);
        assertThatIllegalArgumentException().isThrownBy(() -> builder().exclusiveOwner(null, output, input));
        assertThatIllegalArgumentException().isThrownBy(() -> builder().inputOnly(null, 0, input));
        assertThatThrownBy(() -> EthipServerTest.builder().assembly(output).assembly(input)
                .inputOnly(null, OUTPUT, input).build()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> builder().listenOnly(null, LISTEN_ONLY, input).build())
                .isInstanceOf(IllegalStateException.class);
        AssemblyObject big = new AssemblyObject(201, 1_401);
        assertThatThrownBy(() -> builder().assembly(big).inputOnly(null, 154, big).build())
                .isInstanceOf(IllegalStateException.class);
        for (String address : List.of("192.0.2.1", "239.196.0.0", "224.0.0.1")) {
            InetAddress a = InetAddress.getByName(address);
            assertThatIllegalArgumentException().isThrownBy(() -> builder().multicast(a));
        }
    }

    /** Keeps the callbacks until the test runs them. */
    private static final class Held implements java.util.concurrent.Executor {

        private final LinkedBlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();

        @Override
        public void execute(Runnable task) {
            tasks.add(task);
        }

        private void runAll() {
            Runnable r;
            while ((r = tasks.poll()) != null) {
                r.run();
            }
        }
    }

    @Test
    @Requirement("SEC-RES-001")
    void aChangeThatFindsNoRoomIsToldLater() throws Exception {
        Held held = new Held();
        start(builder().policy(writes()).callbackExecutor(held));
        try (Wire w = Wire.registered(server.address())) {
            // Each write leaves one call to the application: more than wait at most.
            CipData write = MessageRouter.request(0x10, new CipPath(List.of(
                    new CipPath.Logical(CipPath.LogicalType.CLASS, 4),
                    new CipPath.Logical(CipPath.LogicalType.INSTANCE, CONFIG),
                    new CipPath.Logical(CipPath.LogicalType.ATTRIBUTE, 3))), CipData.of(new byte[4]));
            for (int i = 0; i < 260; i++) {
                assertThat(w.request(write).status().isSuccess()).isTrue();
            }
            Answer answer = send(w, new Ask());
            long id = answer.opened().otConnectionId();
            produce(id, 1, "01000000aabbccdd");
            long end = System.nanoTime() + 5_000_000_000L;
            while (!output.data().hex().equals("aabbccdd") && System.nanoTime() < end) {
                Thread.sleep(5);
            }
            held.runAll();
            assertThat(events).isEmpty();
            // The next datagram has the same data: the listener must still learn what it missed.
            for (int n = 2; n < 100 && events.isEmpty(); n++) {
                produce(id, n, "01000000aabbccdd");
                Thread.sleep(10);
                held.runAll();
            }
            assertThat(close(w, answer.request().triad()).status().general()).isZero();
            held.runAll();
            assertThat(events).containsExactly("opened EXCLUSIVE_OWNER", "run true", "output aabbccdd",
                    "ended EXCLUSIVE_OWNER closed");
        }
    }

    @Test
    void theEndIsToldAfterACallThatIsStillRunningWhenTheServerCloses() throws Exception {
        java.util.concurrent.CountDownLatch running = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        // The thread of the server, which close() stops.
        start(builder().policy(writes()).ioListener(new IoListener() {
            @Override
            public void opened(Connection c) {
                running.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                events.add("opened");
            }

            @Override
            public void ended(Connection c, String reason) {
                events.add("ended " + reason);
            }
        }));
        try (Wire w = Wire.registered(server.address())) {
            send(w, new Ask()).opened();
            assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();
            server.close();
            release.countDown();
            assertThat(event()).isEqualTo("opened");
            assertThat(event()).isEqualTo("ended server closed");
        }
    }

    @Test
    void theCallsOfOneConnectionComeInOrderOnManyThreads() throws Exception {
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        try (var workers = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            start(builder().policy(writes()).callbackExecutor(workers).ioListener(new IoListener() {
                @Override
                public void opened(Connection c) {
                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    events.add("opened");
                }

                @Override
                public void runChanged(Connection c, boolean run) {
                    events.add("run " + run);
                    throw new IllegalStateException("application");
                }

                @Override
                public void outputChanged(Connection c, CipData data) {
                    events.add("output " + data.hex());
                }

                @Override
                public void ended(Connection c, String reason) {
                    events.add("ended " + reason);
                }
            }));
            try (Wire w = Wire.registered(server.address())) {
                Answer answer = send(w, new Ask());
                produce(answer.opened().otConnectionId(), 1, "01000000aabbccdd");
                assertThat(events.poll(200, TimeUnit.MILLISECONDS)).isNull();
                close(w, answer.request().triad());
                assertThat(events.poll(200, TimeUnit.MILLISECONDS)).isNull();
                release.countDown();
                assertThat(event()).isEqualTo("opened");
                assertThat(event()).isEqualTo("run true");
                // A listener that fails at one call still gets the next ones.
                assertThat(event()).isEqualTo("output aabbccdd");
                assertThat(event()).isEqualTo("ended closed");
            }
        }
    }
}
