package com.monindo.protocol.ethip.server;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.anomaly.AnomalyLog;
import com.monindo.protocol.ethip.anomaly.AnomalyReplay;
import com.monindo.protocol.ethip.anomaly.AnomalyReport;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.kb.Requirement;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The anomaly reports of the server: what a malformed request logs, and only when the application asks. */
@Tag("SEC-ERR-002")
class ServerAnomalyReportTest {

    private static final int GET_ATTRIBUTE_SINGLE = 0x0E;

    private final LinkedBlockingQueue<DiagnosticEvent> events = new LinkedBlockingQueue<>();
    private EthipServer server;

    private void start(boolean reports) {
        server = EthipServerTest.builder().anomalyReports(reports).diagnostics(events::add).build();
        server.start();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private String next(DiagnosticEvent.Type type) throws InterruptedException {
        DiagnosticEvent e;
        do {
            e = Objects.requireNonNull(events.poll(5, TimeUnit.SECONDS), "no diagnostic " + type);
        } while (e.type() != type);
        return e.detail();
    }

    /** A Get_Attribute_Single request with the reply bit set: the server drops it. */
    private static CipData withReplyBit() {
        return CipData.of(new byte[] {(byte) (GET_ATTRIBUTE_SINGLE | 0x80), 2, 0x20, 1, 0x24, 1});
    }

    @Test
    @Requirement("SEC-ERR-002")
    void reportsAreOffByDefault() throws Exception {
        try (AnomalyLog log = AnomalyLog.capture(); Wire w = startAndRegister(false)) {
            w.send(Encapsulation.SEND_RR_DATA, Cpf.unconnected(10, withReplyBit()));
            assertThat(next(DiagnosticEvent.Type.SECURITY_MALFORMED)).isEqualTo("request with the reply bit set");
            assertThat(log.lines()).isEmpty();
        }
    }

    private Wire startAndRegister(boolean reports) throws Exception {
        start(reports);
        return Wire.registered(server.address());
    }

    @Test
    @Requirement("SEC-ERR-002")
    void aRequestWithTheReplyBitGivesOneReportThatReplays() throws Exception {
        try (AnomalyLog log = AnomalyLog.capture(); Wire w = startAndRegister(true)) {
            w.send(Encapsulation.SEND_RR_DATA, Cpf.unconnected(10, withReplyBit()));
            String detail = next(DiagnosticEvent.Type.SECURITY_MALFORMED);
            AnomalyReport r = log.report(0);
            assertThat(detail).isEqualTo("request with the reply bit set (report " + r.id() + ")");
            assertThat(r.role()).isEqualTo("server");
            assertThat(r.transport()).isEqualTo("tcp");
            assertThat(r.event().stage()).isEqualTo("cip");
            assertThat(r.setting("ignoreDataAfterTagWrite")).isFalse();
            assertThat(AnomalyReplay.replay(r)).isEqualTo(new AnomalyReplay.Outcome.Refused("cip",
                    "request with the reply bit set"));
            assertThat(log.line(0)).contains("https://github.com/monindo/ethip-java-server/issues/new")
                    .contains("\"keyCheck\":\"STRICT\"").doesNotContain("127.0.0.1");
        }
    }

    @Test
    @Requirement("SEC-ERR-002")
    void aPathThatDoesNotDecodeIsRefusedAndReported() throws Exception {
        try (AnomalyLog log = AnomalyLog.capture(); Wire w = startAndRegister(true)) {
            MessageRouter.Reply reply = w.request(CipData.of(new byte[] {GET_ATTRIBUTE_SINGLE, 1, (byte) 0xE0, 0}));
            assertThat(reply.status().general()).isEqualTo(0x04);
            assertThat(next(DiagnosticEvent.Type.SECURITY_MALFORMED)).startsWith("request path does not decode");
            AnomalyReport r = log.report(0);
            assertThat(r.event().stage()).isEqualTo("path");
            assertThat(AnomalyReplay.replay(r)).isInstanceOf(AnomalyReplay.Outcome.Refused.class);
        }
    }

    @Test
    @Requirement("SEC-ERR-002")
    void theReportNamesTheVendorOfTheOriginator() throws Exception {
        try (AnomalyLog log = AnomalyLog.capture(); Wire w = startAndRegister(true)) {
            long p = ConnectionManager.classThreeParameters(500, false);
            var open = new ConnectionManager.ForwardOpen(false, 0, 0x1000, new ConnectionManager.Triad(1, 0x1234, 7),
                    0, 2_000_000, p, 2_000_000, p, ConnectionManager.CLASS_3_TRIGGER,
                    CipData.of(Wire.encoded(Wire.path(2, 1))));
            assertThat(w.request(MessageRouter.request(ConnectionManager.FORWARD_OPEN, ConnectionManager.PATH,
                    ConnectionManager.encode(open))).status().isSuccess()).isTrue();
            // A Forward_Open whose data stops early.
            MessageRouter.Reply reply = w.request(MessageRouter.request(ConnectionManager.FORWARD_OPEN,
                    ConnectionManager.PATH, CipData.of(new byte[] {1, 2, 3})));
            assertThat(reply.status().isSuccess()).isFalse();
            assertThat(next(DiagnosticEvent.Type.SECURITY_MALFORMED)).startsWith("request data too short");
            AnomalyReport r = log.report(0);
            assertThat(r.event().service()).contains("forward-open");
            assertThat(log.line(0)).contains("\"peer\":{\"address\":\"192.0.2.10:")
                    .contains("\"vendorId\":4660");
            assertThat(AnomalyReplay.replay(r)).isInstanceOf(AnomalyReplay.Outcome.Refused.class);
        }
    }

    @Test
    @Requirement("SEC-ERR-002")
    void aDatagramThatDoesNotDecodeIsReportedOnUdp() throws Exception {
        try (AnomalyLog log = AnomalyLog.capture()) {
            start(true);
            try (DatagramSocket socket = new DatagramSocket()) {
                byte[] junk = {0x63, 0, 9};
                socket.send(new DatagramPacket(junk, junk.length, server.address()));
            }
            AnomalyReport r = log.report(0);
            assertThat(r.transport()).isEqualTo("udp");
            assertThat(r.event().stage()).isEqualTo("encapsulation");
            assertThat(r.event().command()).contains("list-identity");
        }
    }

    @Test
    @Requirement("SEC-ERR-002")
    void wellFormedRequestsGiveNoReport() throws Exception {
        try (AnomalyLog log = AnomalyLog.capture(); Wire w = startAndRegister(true)) {
            assertThat(w.request(GET_ATTRIBUTE_SINGLE, Wire.path(1, 1, 1), new byte[0]).status().isSuccess())
                    .isTrue();
            assertThat(w.request(GET_ATTRIBUTE_SINGLE, Wire.path(1, 1, 99), new byte[0]).status().isSuccess())
                    .isFalse();
            Thread.sleep(200);
            assertThat(log.lines()).isEqualTo(List.of());
        }
    }
}
