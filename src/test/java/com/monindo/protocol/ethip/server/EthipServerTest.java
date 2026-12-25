package com.monindo.protocol.ethip.server;

import static com.monindo.protocol.ethip.server.Wire.path;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.Route;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.IdentityItem;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.MultipleService;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.kb.MiniJson;
import com.monindo.protocol.ethip.kb.Requirement;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EthipServerTest {

    static final DeviceIdentity IDENTITY = new DeviceIdentity(0xFFFF, 12, 7, 1, 2, 0, 42, "test server", 3);
    private static final int GET = 0x0E;
    private static final int SET = 0x10;

    private final AssemblyObject input = new AssemblyObject(100, 32);
    private final AssemblyObject output = new AssemblyObject(150, 4);
    private final LinkedBlockingQueue<String> events = new LinkedBlockingQueue<>();
    private EthipServer server;

    static EthipServer.Builder builder() {
        return EthipServer.builder().identity(IDENTITY)
                .bindAddress(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
    }

    @BeforeEach
    void start() {
        server = builder().assembly(input).assembly(output)
                .policy(WritePolicy.builder().allowAssembly(150).build())
                .onAssemblyWrite(i -> events.add("assembly " + i))
                .build();
        server.start();
        server.start();
    }

    @AfterEach
    void stop() {
        server.close();
        server.close();
    }

    private Wire session() throws IOException {
        return Wire.registered(server.address());
    }

    private static int status(MessageRouter.Reply r) {
        return r.status().general();
    }

    @Test
    @Requirement({"REQ-SESS-001", "REQ-SESS-004", "REQ-ENCAP-002"})
    void sessionsOpenAndClose() throws IOException {
        try (Wire w = new Wire(server.address())) {
            Encapsulation r = w.exchange(Encapsulation.REGISTER_SESSION, CipData.of(new byte[] {1, 0, 0, 0}));
            assertThat(r.status()).isZero();
            assertThat(r.session()).isNotZero();
            assertThat(r.senderContext()).isOne();
            assertThat(r.data().hex()).isEqualTo("01000000");
            w.session = r.session();
            assertThat(w.exchange(Encapsulation.REGISTER_SESSION, CipData.of(new byte[] {1, 0, 0, 0})).status())
                    .isNotZero();
            w.send(Encapsulation.UNREGISTER_SESSION, CipData.empty());
            assertThat(w.receive()).isNull();
        }
    }

    @Test
    @Requirement({"REQ-SESS-002", "REQ-SESS-003", "REQ-SESS-005", "REQ-ENCAP-003", "REQ-ENCAP-005"})
    void sessionErrorsKeepTheConnection() throws IOException {
        try (Wire w = new Wire(server.address())) {
            Encapsulation r = w.exchange(Encapsulation.REGISTER_SESSION, CipData.of(new byte[] {2, 0, 0, 0}));
            assertThat(r.status()).isEqualTo(0x69);
            assertThat(r.data().hex()).isEqualTo("01000000");
            assertThat(w.exchange(Encapsulation.REGISTER_SESSION, CipData.empty()).status()).isEqualTo(3);
            assertThat(w.exchange(Encapsulation.SEND_RR_DATA, CipData.empty()).status()).isEqualTo(0x64);
            w.send(Encapsulation.NOP, CipData.empty());
            w.send(Encapsulation.NOP, CipData.of(new byte[10]));
            assertThat(w.exchange(0x00C8, CipData.empty()).status()).isOne();
            assertThat(w.exchange(Encapsulation.LIST_SERVICES, CipData.empty()).status()).isZero();
        }
        try (Wire w = session()) {
            long good = w.session;
            w.session = good + 1;
            assertThat(w.exchange(Encapsulation.SEND_RR_DATA, CipData.empty()).status()).isEqualTo(0x64);
            w.session = good;
            assertThat(w.exchange(Encapsulation.SEND_RR_DATA, CipData.of(new byte[2])).status()).isEqualTo(3);
        }
    }

    @Test
    @Requirement({"REQ-DISC-001", "REQ-DISC-002", "REQ-DISC-003", "REQ-DISC-004", "REQ-DISC-005"})
    void discoveryOverTcp() throws IOException {
        try (Wire w = new Wire(server.address())) {
            var items = Cpf.decode(Octets.Reader.of(w.exchange(Encapsulation.LIST_IDENTITY, CipData.empty()).data()));
            IdentityItem.Decoded id = IdentityItem.decode(items.get(0).data());
            assertThat(id.identity()).isEqualTo(IDENTITY);
            assertThat(id.address()).isEqualTo(server.address());
            var services = Cpf.decode(
                    Octets.Reader.of(w.exchange(Encapsulation.LIST_SERVICES, CipData.empty()).data()));
            assertThat(services.get(0).data()).isEqualTo(IdentityItem.services(false));
            assertThat(w.exchange(Encapsulation.LIST_INTERFACES, CipData.empty()).data().hex()).isEqualTo("0000");
        }
    }

    private static DatagramPacket udp(DatagramSocket socket, InetSocketAddress to, byte[] octets) throws IOException {
        socket.send(new DatagramPacket(octets, octets.length, to));
        DatagramPacket p = new DatagramPacket(new byte[600], 600);
        socket.receive(p);
        return p;
    }

    @Test
    @Requirement({"REQ-DISC-001", "REQ-DISC-007", "SEC-AMP-001"})
    void discoveryOverUdpIsRateLimited() throws IOException {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(2_500);
            byte[] ask = Encapsulation.request(Encapsulation.LIST_IDENTITY, 0, 100, CipData.empty()).encode();
            DatagramPacket p = udp(socket, server.address(), ask);
            assertThat(Encapsulation.decode(java.util.Arrays.copyOf(p.getData(), p.getLength())).senderContext())
                    .isEqualTo(100);
            socket.send(new DatagramPacket(new byte[] {1}, 1, server.address()));
            byte[] nop = Encapsulation.request(Encapsulation.NOP, 0, 0, CipData.empty()).encode();
            socket.send(new DatagramPacket(nop, nop.length, server.address()));
            byte[] services = Encapsulation.request(Encapsulation.LIST_SERVICES, 0, 0, CipData.empty()).encode();
            udp(socket, server.address(), services);
            socket.setSoTimeout(400);
            int replies = 0;
            for (int i = 0; i < 40; i++) {
                socket.send(new DatagramPacket(services, services.length, server.address()));
            }
            try {
                while (true) {
                    socket.receive(new DatagramPacket(new byte[600], 600));
                    replies++;
                }
            } catch (SocketTimeoutException end) {
                assertThat(replies).isBetween(1, 10);
            }
            assertThat(server.statistics().count(DiagnosticEvent.Type.SECURITY_RATE_LIMITED)).isPositive();
        }
    }

    @Test
    @Requirement({"REQ-OBJ-ID-001", "REQ-OBJ-ID-002", "REQ-MR-005", "REQ-MR-006", "REQ-MR-007", "REQ-MR-008",
        "REQ-MR-002"})
    void theIdentityObjectAndItsErrors() throws IOException {
        try (Wire w = session()) {
            assertThat(w.request(GET, path(1, 1, 1), new byte[0]).data().hex()).isEqualTo("ffff");
            assertThat(w.request(1, path(1, 1), new byte[0]).data().length()).isEqualTo(14 + 1 + 11);
            assertThat(w.request(GET, path(1, 0, 1), new byte[0]).data().hex()).isEqualTo("0100");
            assertThat(status(w.request(0x37, path(1, 1), new byte[0]))).isEqualTo(0x08);
            assertThat(status(w.request(GET, path(1, 1, 99), new byte[0]))).isEqualTo(0x14);
            assertThat(status(w.request(GET, path(1, 200, 1), new byte[0]))).isEqualTo(0x05);
            assertThat(status(w.request(GET, path(0x99, 1, 1), new byte[0]))).isEqualTo(0x05);
            assertThat(status(w.request(GET, path(1), new byte[0]))).isEqualTo(0x05);
            assertThat(status(w.request(SET, path(1, 1, 1), new byte[2]))).isEqualTo(0x0E);
            var list = w.request(3, path(1, 1), new byte[] {2, 0, 1, 0, 99, 0});
            assertThat(status(list)).isEqualTo(0x0A);
            assertThat(list.data().hex()).isEqualTo("020001000000ffff63001400");
            assertThat(status(w.request(3, path(1, 1), new byte[] {9}))).isEqualTo(0x13);
            assertThat(status(w.request(3, path(1, 1), new byte[] {65, 0}))).isEqualTo(0x15);
        }
    }

    @Test
    @Requirement({"REQ-OBJ-TCP-001", "REQ-OBJ-TCP-002", "REQ-OBJ-ETH-001", "REQ-OBJ-ASM-001", "REQ-EPATH-001"})
    void networkAndAssemblyObjects() throws Exception {
        input.data(CipData.of(new byte[32]));
        try (Wire w = session()) {
            for (int attribute = 1; attribute <= 3; attribute++) {
                assertThat(w.request(GET, path(0xF5, 1, attribute), new byte[0]).data().length()).isEqualTo(4);
            }
            assertThat(w.request(GET, path(0xF5, 1, 13), new byte[0]).data().unsigned(0, 2)).isEqualTo(120);
            assertThat(w.request(GET, path(0xF6, 1, 1), new byte[0]).data().unsigned(0, 4)).isEqualTo(100);
            assertThat(w.request(GET, path(0xF6, 1, 3), new byte[0]).data().length()).isEqualTo(6);
            assertThat(status(w.request(GET, path(0xF6, 2, 1), new byte[0]))).isEqualTo(0x05);
            assertThat(w.request(GET, path(4, 100, 3), new byte[0]).data().length()).isEqualTo(32);
            assertThat(w.request(GET, path(4, 100, 4), new byte[0]).data().unsigned(0, 2)).isEqualTo(32);
            assertThat(status(w.request(GET, path(4, 101, 3), new byte[0]))).isEqualTo(0x05);
            // 16-bit logical segments mean the same as 8-bit ones.
            byte[] wide = {0x0E, 6, 0x21, 0, 1, 0, 0x25, 0, 1, 0, 0x31, 0, 1, 0};
            assertThat(w.request(CipData.of(wide)).data().hex()).isEqualTo("ffff");
        }
    }

    @Test
    @Requirement({"SEC-DANGER-001"})
    void changesAreDeniedUnlessAllowed() throws Exception {
        try (Wire w = session()) {
            assertThat(status(w.request(5, path(1, 1), new byte[0]))).isEqualTo(0x0F);
            assertThat(status(w.request(SET, path(4, 100, 3), new byte[32]))).isEqualTo(0x0F);
            assertThat(status(w.request(SET, path(4, 150, 3), new byte[3]))).isEqualTo(0x13);
            assertThat(status(w.request(SET, path(4, 150, 3), new byte[5]))).isEqualTo(0x15);
            assertThat(status(w.request(SET, path(4, 150, 3), new byte[] {1, 2, 3, 4}))).isZero();
            assertThat(output.data().hex()).isEqualTo("01020304");
            assertThat(events.poll(5, TimeUnit.SECONDS)).isEqualTo("assembly 150");
            assertThat(status(w.request(SET, path(4, 150, 4), new byte[2]))).isEqualTo(0x0E);
            assertThat(status(w.request(SET, path(0xF5, 1, 3), new byte[4]))).isEqualTo(0x0E);
        }
        assertThat(server.statistics().count(DiagnosticEvent.Type.SECURITY_REFUSED)).isEqualTo(2);
    }

    @Test
    void anAllowedResetReachesTheApplication() throws Exception {
        try (EthipServer other = builder().policy(WritePolicy.builder().allowReset().build())
                .onReset(() -> events.add("reset")).build()) {
            other.start();
            try (Wire w = Wire.registered(other.address())) {
                assertThat(status(w.request(5, path(1, 1), new byte[] {1}))).isEqualTo(0x03);
                assertThat(status(w.request(5, path(1, 1), new byte[] {0}))).isZero();
                assertThat(events.poll(5, TimeUnit.SECONDS)).isEqualTo("reset");
            }
        }
    }

    private static CipData get(long... values) {
        return MessageRouter.request(GET, path(values), CipData.empty());
    }

    @Test
    @Requirement({"REQ-MR-004", "REQ-UCMM-001", "REQ-UCMM-002", "REQ-MR-001"})
    void multipleServicesAndUnconnectedSend() throws IOException {
        try (Wire w = session()) {
            var two = w.request(0x0A, path(2, 1), MultipleService.encode(List.of(get(1, 1, 1), get(1, 1, 2))).bytes());
            assertThat(status(two)).isZero();
            assertThat(MultipleService.decode(two.data())).hasSize(2);
            var mixed = w.request(0x0A, path(2, 1),
                    MultipleService.encode(List.of(get(1, 1, 1), get(1, 1, 99))).bytes());
            assertThat(status(mixed)).isEqualTo(0x1E);
            var nested = w.request(0x0A, path(2, 1), MultipleService.encode(List.of(
                    MessageRouter.request(0x0A, path(2, 1), CipData.of(new byte[2])))).bytes());
            assertThat(status(nested)).isEqualTo(0x1E);
            var huge = java.util.Collections.nCopies(40, get(1, 1, 7));
            assertThat(status(w.request(0x0A, path(2, 1), MultipleService.encode(huge).bytes()))).isEqualTo(0x11);
            assertThat(status(w.request(0x0A, path(2, 1), new byte[] {1, 0, 0, 0}))).isEqualTo(0x13);
            // A malformed service gets its own error; the others are answered.
            var broken = w.request(0x0A, path(2, 1), MultipleService.encode(List.of(get(1, 1, 1),
                    CipData.of(new byte[] {GET, 9, 0x20, 1}), CipData.of(new byte[] {GET}), CipData.empty(),
                    get(1, 1, 1))).bytes());
            assertThat(status(broken)).isEqualTo(0x1E);
            assertThat(MultipleService.decode(broken.data())).extracting(d -> (int) d.unsigned(2, 1))
                    .containsExactly(0, 0x26, 0x13, 0x13, 0);
            var routed = w.request(ConnectionManager.unconnectedSend(get(1, 1, 1), Route.backplane(0)));
            assertThat(routed.service()).isEqualTo(GET);
            assertThat(routed.data().hex()).isEqualTo("ffff");
            var elsewhere = w.request(ConnectionManager.unconnectedSend(get(1, 1, 1), Route.backplane(5)));
            assertThat(elsewhere.status().extended()).containsExactly(0x0312);
            var twice = w.request(ConnectionManager.unconnectedSend(
                    ConnectionManager.unconnectedSend(get(1, 1, 1), Route.backplane(0)), Route.backplane(0)));
            assertThat(status(twice)).isEqualTo(0x08);
        }
    }

    @Test
    @Requirement({"REQ-EPATH-002", "REQ-MR-009", "REQ-ROB-001", "REQ-ROB-004"})
    void malformedRequestsGetAnErrorOrNothing() throws IOException {
        try (Wire w = session()) {
            assertThat(status(w.request(CipData.of(new byte[] {0x0E, 8, 0x20, 1})))).isEqualTo(0x26);
            assertThat(status(w.request(CipData.of(new byte[] {0x0E, 1, 0x7F, 0})))).isEqualTo(0x04);
            assertThat(status(w.request(CipData.of(new byte[] {0x0E, 0})))).isEqualTo(0x05);
            // A request with the reply bit set, and one without header, get no reply.
            w.send(Encapsulation.SEND_RR_DATA, Cpf.unconnected(0, CipData.of(new byte[] {(byte) 0x8E, 0})));
            w.send(Encapsulation.SEND_RR_DATA, Cpf.unconnected(0, CipData.of(new byte[] {1})));
            assertThat(status(w.request(GET, path(1, 1, 1), new byte[0]))).isZero();
        }
    }

    private static final ConnectionManager.Triad TRIAD = new ConnectionManager.Triad(1, 0xFFFF, 99);

    private static ConnectionManager.ForwardOpen open(ConnectionManager.Triad triad, int size, long rpi,
            int trigger, byte[] route) {
        boolean large = size > 511;
        long p = ConnectionManager.classThreeParameters(size, large);
        Octets.Writer path = new Octets.Writer().bytes(route).bytes(Wire.encoded(path(2, 1)));
        return new ConnectionManager.ForwardOpen(large, 0, 0x1000, triad, 0, rpi, p, rpi, p, trigger,
                path.toData());
    }

    private static MessageRouter.Reply send(Wire w, ConnectionManager.ForwardOpen f) throws IOException {
        return w.request(f.large() ? 0x5B : 0x54, ConnectionManager.PATH, ConnectionManager.encode(f).bytes());
    }

    private static MessageRouter.Reply close(Wire w, ConnectionManager.Triad t) throws IOException {
        return w.request(0x4E, ConnectionManager.PATH,
                ConnectionManager.encodeForwardClose(t, CipData.of(Wire.encoded(path(2, 1)))).bytes());
    }

    @Test
    @Requirement({"REQ-CM-001", "REQ-CM-002", "REQ-CM-003", "REQ-CM-004", "REQ-CM-005", "REQ-CM-008",
        "REQ-CM-009"})
    void classThreeConnections() throws IOException {
        try (Wire w = session()) {
            var reply = send(w, open(TRIAD, 500, 2_000_000, 0xA3, new byte[] {1, 0}));
            var opened = ConnectionManager.decodeOpened(reply.data());
            assertThat(opened.triad()).isEqualTo(TRIAD);
            assertThat(opened.otConnectionId()).isNotZero();
            assertThat(send(w, open(TRIAD, 500, 2_000_000, 0xA3, new byte[0])).status().extended())
                    .containsExactly(0x0100);
            long id = opened.otConnectionId();
            var first = w.connected(id, 5, get(1, 1, 1));
            assertThat(first.data().hex()).isEqualTo("ffff");
            // The same sequence count again: the earlier reply, the request does not run.
            assertThat(w.connected(id, 5, get(1, 1, 2)).data().hex()).isEqualTo("ffff");
            assertThat(w.connected(id, 6, get(1, 1, 2)).data().hex()).isEqualTo("0c00");
            w.send(Encapsulation.SEND_UNIT_DATA, Cpf.connected(id + 1, 1, get(1, 1, 1)));
            w.send(Encapsulation.SEND_UNIT_DATA, Cpf.connected(id, 7, CipData.of(new byte[] {(byte) 0x8E, 0})));
            var large = send(w, open(new ConnectionManager.Triad(2, 1, 1), 4_000, 2_000_000, 0xA3, new byte[0]));
            assertThat(status(large)).isZero();
            assertThat(status(close(w, TRIAD))).isZero();
            assertThat(close(w, TRIAD).status().extended()).containsExactly(0x0107);
        }
    }

    @Test
    @Requirement({"REQ-ROB-003", "REQ-ROB-005"})
    void refusedConnections() throws IOException {
        try (Wire w = session()) {
            assertThat(send(w, open(TRIAD, 500, 0, 0xA3, new byte[0])).status().extended()).containsExactly(0x0111);
            assertThat(send(w, open(TRIAD, 500, 1000, 0x01, new byte[0])).status().extended())
                    .containsExactly(0x0103);
            assertThat(send(w, open(TRIAD, 2, 1000, 0xA3, new byte[0])).status().extended())
                    .containsExactly(0x0109);
            assertThat(send(w, open(TRIAD, 500, 1000, 0xA3, new byte[] {1, 3})).status().extended())
                    .containsExactly(0x0117);
            var wrong = open(TRIAD, 500, 1000, 0xA3, Wire.encoded(path(4, 100)));
            assertThat(send(w, wrong).status().extended()).containsExactly(0x0117);
            var broken = new ConnectionManager.ForwardOpen(false, 0, 1, TRIAD, 0, 1000, 0x43F4, 1000, 0x43F4, 0xA3,
                    CipData.of(new byte[] {0x7F, 0}));
            assertThat(send(w, broken).status().extended()).containsExactly(0x0117);
            var multicast = new ConnectionManager.ForwardOpen(false, 0, 1, TRIAD, 0, 1000, 0x23F4, 1000, 0x43F4,
                    0xA3, CipData.of(Wire.encoded(path(2, 1))));
            var refused = send(w, multicast);
            assertThat(refused.status().extended()).containsExactly(0x0108);
            assertThat(refused.data().length()).isEqualTo(10);
            assertThat(status(w.request(0x54, ConnectionManager.PATH, new byte[3]))).isEqualTo(0x13);
            assertThat(status(w.request(0x99 & 0x7F, ConnectionManager.PATH, new byte[0]))).isEqualTo(0x08);
            for (int i = 0; i < 32; i++) {
                assertThat(status(send(w, open(new ConnectionManager.Triad(100 + i, 1, 1), 100, 2_000_000, 0xA3,
                        new byte[0])))).isZero();
            }
            assertThat(send(w, open(TRIAD, 100, 2_000_000, 0xA3, new byte[0])).status().extended())
                    .containsExactly(0x0113);
        }
    }

    @Test
    @Requirement("SEC-RES-001")
    void silentConnectionsAndSessionsAreClosed() throws Exception {
        ServerLimits limits = new ServerLimits(2, 1, 4, 1, 4, 8_192, 20, 5, Duration.ofMillis(600),
                Duration.ofMillis(200), 16, Duration.ofMillis(5), 1_400);
        try (EthipServer other = builder().limits(limits).build()) {
            other.start();
            try (Wire w = Wire.registered(other.address()); Wire second = new Wire(other.address())) {
                assertThat(second.exchange(Encapsulation.REGISTER_SESSION, CipData.of(new byte[] {1, 0, 0, 0}))
                        .status()).isEqualTo(2);
                // 4 ms times 4: the connection ends at once without traffic.
                var opened = ConnectionManager.decodeOpened(
                        send(w, open(TRIAD, 500, 4_000, 0xA3, new byte[0])).data());
                Thread.sleep(400);
                assertThat(close(w, opened.triad()).status().extended()).containsExactly(0x0107);
                try (Wire third = new Wire(other.address())) {
                    assertThat(third.receive()).isNull();
                }
                assertThat(w.receive()).isNull();
            }
            try (Wire slow = new Wire(other.address())) {
                slow.write(new byte[10]);
                assertThat(slow.receive()).isNull();
            }
        }
    }

    @Test
    @Requirement("SEC-NET-001")
    void onlyAllowedPeersAndOnlyAfterStart() throws Exception {
        assertThatThrownBy(() -> EthipServer.builder().identity(IDENTITY).build())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> builder().assembly(input).assembly(input))
                .isInstanceOf(IllegalArgumentException.class);
        EthipServer idle = builder().build();
        assertThatThrownBy(idle::address).isInstanceOf(IllegalStateException.class);
        assertThat(idle.statistics().counts()).isEmpty();
        idle.close();
        assertThatThrownBy(idle::start).isInstanceOf(IllegalStateException.class);
        try (EthipServer taken = builder().bindAddress(server.address()).callbackExecutor(Runnable::run).build()) {
            assertThatThrownBy(taken::start).isInstanceOf(java.io.UncheckedIOException.class);
        }
        IpNetwork elsewhere = new IpNetwork(InetAddress.getByName("192.0.2.0"), 24);
        assertThat(elsewhere.contains(InetAddress.getByName("192.0.2.200"))).isTrue();
        assertThat(elsewhere.contains(InetAddress.getByName("192.0.3.1"))).isFalse();
        assertThat(elsewhere.contains(InetAddress.getByName("::1"))).isFalse();
        try (EthipServer closed = builder().allowPeers(elsewhere).diagnostics(e -> {
        }).build()) {
            closed.start();
            try (Wire w = new Wire(closed.address()); DatagramSocket socket = new DatagramSocket()) {
                assertThat(w.receive()).isNull();
                socket.setSoTimeout(300);
                byte[] ask = Encapsulation.request(Encapsulation.LIST_IDENTITY, 0, 0, CipData.empty()).encode();
                assertThatThrownBy(() -> udp(socket, closed.address(), ask))
                        .isInstanceOf(SocketTimeoutException.class);
            }
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    @Requirement({"REQ-ROB-001", "REQ-ROB-002", "SEC-PKT-001", "SEC-INPUT-001", "SEC-INPUT-002"})
    void recordedFuzzCasesDoNotStopTheServer() throws IOException {
        Map<String, Object> root;
        try (var fixture = com.monindo.protocol.ethip.kb.Kb.class
                .getResourceAsStream("/fixtures/regression/fuzz-cases.json")) {
            root = (Map<String, Object>) MiniJson.parse(
                    new String(fixture.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
        List<String> failed = new ArrayList<>();
        for (Object o : (List<Object>) root.get("cases")) {
            Map<String, Object> c = (Map<String, Object>) o;
            try (Wire w = new Wire(server.address())) {
                Encapsulation r = w.exchange(Encapsulation.REGISTER_SESSION, CipData.of(new byte[] {1, 0, 0, 0}));
                long session = r.session();
                w.socket.setSoTimeout(100);
                for (Object frame : (List<Object>) c.get("frames_hex")) {
                    byte[] octets = HexFormat.of().parseHex((String) frame);
                    if (octets.length >= 24 && octets[0] == 0x65) {
                        continue;
                    }
                    if (octets.length >= 8) {
                        // The session handle of this run.
                        for (int i = 0; i < 4; i++) {
                            octets[4 + i] = (byte) (session >>> 8 * i);
                        }
                    }
                    w.write(octets);
                    try {
                        w.receive();
                    } catch (IOException noReply) {
                        // No reply, or closed: both are allowed.
                    }
                }
            }
            try (Wire w = session()) {
                if (status(w.request(GET, path(1, 1, 1), new byte[0])) != 0) {
                    failed.add(String.valueOf(c.get("id")));
                }
            }
        }
        assertThat(failed).isEmpty();
    }

    @Test
    @Requirement({"REQ-ENCAP-004", "SEC-RES-003"})
    void messagesAreDelimitedAndASlowPeerDelaysNoOne() throws IOException {
        byte[] register = Encapsulation.request(Encapsulation.REGISTER_SESSION, 0, 1,
                CipData.of(new byte[] {1, 0, 0, 0})).encode();
        byte[] list = Encapsulation.request(Encapsulation.LIST_SERVICES, 0, 2, CipData.empty()).encode();
        try (Wire slow = new Wire(server.address()); Wire w = new Wire(server.address())) {
            slow.write(java.util.Arrays.copyOf(register, 7));
            byte[] both = java.util.Arrays.copyOf(register, register.length + list.length);
            System.arraycopy(list, 0, both, register.length, list.length);
            w.write(both);
            assertThat(w.receive().senderContext()).isEqualTo(1);
            assertThat(w.receive().senderContext()).isEqualTo(2);
            slow.write(java.util.Arrays.copyOfRange(register, 7, register.length));
            assertThat(slow.receive().status()).isZero();
        }
    }

    @Test
    @Requirement("SEC-LIFE-001")
    void closeReleasesThePortAndTheThread() throws Exception {
        java.util.function.LongSupplier threads = () -> Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().startsWith("ethip")).count();
        long before = threads.getAsLong();
        InetSocketAddress address = null;
        for (int i = 0; i < 20; i++) {
            EthipServer.Builder b = builder();
            if (address != null) {
                b.bindAddress(address);
            }
            try (EthipServer other = b.build()) {
                other.start();
                address = other.address();
                Wire.registered(address).close();
            }
        }
        for (int i = 0; i < 100 && threads.getAsLong() > before; i++) {
            Thread.sleep(20);
        }
        assertThat(threads.getAsLong()).isLessThanOrEqualTo(before);
    }

    @Test
    @Requirement("SEC-RES-003")
    void aPeerThatResetsAtOnceDoesNotStopTheServer() throws IOException {
        for (int i = 0; i < 300; i++) {
            try (java.net.Socket s = new java.net.Socket()) {
                s.setSoLinger(true, 0);
                s.connect(server.address(), 5_000);
            }
        }
        try (Wire w = session()) {
            assertThat(status(w.request(GET, path(1, 1, 1), new byte[0]))).isZero();
        }
    }

    @Test
    void closeDoesNotWaitForAListenerThatAsksTheServer() throws Exception {
        // The listener runs on the I/O thread: close waits for that thread, so it must not wait for close.
        java.util.concurrent.atomic.AtomicReference<EthipServer> self = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicLong closedSessions = new java.util.concurrent.atomic.AtomicLong();
        EthipServer direct = builder().callbackExecutor(Runnable::run).diagnostics(e -> {
            if (e.type() == DiagnosticEvent.Type.SESSION_CLOSED) {
                closedSessions.set(self.get().statistics().count(DiagnosticEvent.Type.SESSION_CLOSED));
            }
        }).build();
        self.set(direct);
        direct.start();
        try (java.net.Socket s = new java.net.Socket(direct.address().getAddress(), direct.address().getPort())) {
            s.getOutputStream().write(com.monindo.protocol.ethip.codec.Encapsulation.request(
                    com.monindo.protocol.ethip.codec.Encapsulation.REGISTER_SESSION, 0, 1,
                    CipData.of(new byte[] {1, 0, 0, 0})).encode());
            assertThat(s.getInputStream().readNBytes(28)).hasSize(28);
            long start = System.nanoTime();
            direct.close();
            assertThat(java.time.Duration.ofNanos(System.nanoTime() - start))
                    .isLessThan(java.time.Duration.ofSeconds(2));
        }
        assertThat(closedSessions.get()).isOne();
    }
}
