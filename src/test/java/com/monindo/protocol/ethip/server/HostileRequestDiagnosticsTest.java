package com.monindo.protocol.ethip.server;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.Route;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.kb.Requirement;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What the server says about requests that it drops or refuses. */
class HostileRequestDiagnosticsTest {

    /** Text that would forge log lines. It must not come back in a diagnostic. */
    private static final byte[] MARK = "\u001b[31m\r\nPEERMARKé".getBytes(StandardCharsets.ISO_8859_1);
    /** The bound of the sink: 160 characters, plus the last escape. */
    private static final int LONGEST_DETAIL = 165;

    private final LinkedBlockingQueue<DiagnosticEvent> events = new LinkedBlockingQueue<>();
    private EthipServer server;

    @BeforeEach
    void start() {
        server = EthipServerTest.builder().diagnostics(events::add).build();
        server.start();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    /** The detail of the next event of one type. Every event on the way must be bounded and clean. */
    private String next(DiagnosticEvent.Type type) throws InterruptedException {
        DiagnosticEvent e;
        do {
            e = Objects.requireNonNull(events.poll(5, TimeUnit.SECONDS), "no diagnostic " + type);
            for (String text : List.of(e.peer(), e.detail())) {
                assertThat(text.length()).isLessThanOrEqualTo(LONGEST_DETAIL);
                assertThat(text).matches("[ -~]*").doesNotContain("PEERMARK").doesNotContainIgnoringCase(
                        "504545524d41524b");
            }
            assertThat(e.type()).isNotEqualTo(DiagnosticEvent.Type.HANDLER_ERROR);
        } while (e.type() != type);
        return e.detail();
    }

    private static CipData marked(int... head) {
        Octets.Writer w = new Octets.Writer();
        for (int octet : head) {
            w.u8(octet);
        }
        return w.bytes(MARK).toData();
    }

    /** A request that gets no reply. */
    private static void unanswered(Wire w, CipData request) throws IOException {
        w.send(Encapsulation.SEND_RR_DATA, Cpf.unconnected(10, request));
    }

    private static CipData forwardOpen(byte[] keySegment) {
        Octets.Writer path = new Octets.Writer().bytes(keySegment).bytes(Wire.encoded(Wire.path(2, 1)));
        long p = ConnectionManager.classThreeParameters(500, false);
        var open = new ConnectionManager.ForwardOpen(false, 0, 0x1000, new ConnectionManager.Triad(1, 1, 1), 0,
                2_000_000, p, 2_000_000, p, ConnectionManager.CLASS_3_TRIGGER, path.toData());
        return MessageRouter.request(ConnectionManager.FORWARD_OPEN, ConnectionManager.PATH,
                ConnectionManager.encode(open));
    }

    @Test
    @Requirement("SEC-ERR-001")
    void droppedAndRefusedRequestsAreDescribedInFixedText() throws Exception {
        try (Wire w = Wire.registered(server.address())) {
            // Message Router: the drops.
            unanswered(w, CipData.of(new byte[] {0x1B}));
            assertThat(next(DiagnosticEvent.Type.SECURITY_MALFORMED)).isEqualTo("request without header");
            unanswered(w, marked(0x8E, 0));
            assertThat(next(DiagnosticEvent.Type.SECURITY_MALFORMED)).isEqualTo("request with the reply bit set");
            unanswered(w, ConnectionManager.unconnectedSend(marked(0x8E, 0), Route.none()));
            assertThat(next(DiagnosticEvent.Type.SECURITY_MALFORMED))
                    .isEqualTo("embedded request with the reply bit set");

            // Common Packet Format.
            for (int command : new int[] {Encapsulation.SEND_RR_DATA, Encapsulation.SEND_UNIT_DATA}) {
                assertThat(w.exchange(command, marked()).status()).isEqualTo(Encapsulation.INCORRECT_DATA);
                assertThat(next(DiagnosticEvent.Type.SECURITY_MALFORMED)).isEqualTo("interface handle is not CIP");
                assertThat(w.exchange(command, marked(0, 0, 0, 0, 0, 0, 1, 0)).status())
                        .isEqualTo(Encapsulation.INCORRECT_DATA);
                assertThat(next(DiagnosticEvent.Type.SECURITY_MALFORMED)).isEqualTo("message too short");
            }
            w.send(Encapsulation.SEND_UNIT_DATA, Cpf.connected(0x50455552, 1, marked()));
            assertThat(next(DiagnosticEvent.Type.SECURITY_UNMATCHED)).isEqualTo("unknown connection");

            // Encapsulation header.
            w.write(new Encapsulation(Encapsulation.NOP, w.session, 0, 0, 0x50455552L, marked()).encode());
            assertThat(next(DiagnosticEvent.Type.SECURITY_UNEXPECTED)).isEqualTo("non-zero options");
            w.write(new Encapsulation(Encapsulation.NOP, w.session, 0x50455552L, 0, 0, marked()).encode());
            assertThat(next(DiagnosticEvent.Type.SECURITY_UNEXPECTED)).isEqualTo("request with a status");

            // Electronic keys: one that does not decode, and one with the longest values.
            byte[] unreadable = new Octets.Writer().u8(0x34).u8(5).bytes(MARK).toBytes();
            w.request(forwardOpen(unreadable));
            assertThat(next(DiagnosticEvent.Type.SECURITY_REFUSED))
                    .startsWith("connection refused: unreadable electronic key");
            var key = new CipPath.ElectronicKey(0xFFFE, 0xFFFE, 0xFFFE, 127, 255, true);
            w.request(forwardOpen(Wire.encoded(new CipPath(List.of(key)))));
            assertThat(next(DiagnosticEvent.Type.SECURITY_REFUSED)).startsWith("electronic key: wrong ");

            // A length over the cap ends the session.
            w.write(new Octets.Writer().u16(Encapsulation.SEND_RR_DATA).u16(0xFFFF).u32(w.session).zeros(16)
                    .toBytes());
            assertThat(next(DiagnosticEvent.Type.SESSION_CLOSED))
                    .isEqualTo("message longer than the limit; see ServerLimits encapsulationDataOctets");
        }
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.send(new DatagramPacket(MARK, MARK.length, server.address()));
            assertThat(next(DiagnosticEvent.Type.SECURITY_MALFORMED)).isEqualTo("datagram");
        }
        assertThat(server.statistics().count(DiagnosticEvent.Type.HANDLER_ERROR)).isZero();
    }
}
