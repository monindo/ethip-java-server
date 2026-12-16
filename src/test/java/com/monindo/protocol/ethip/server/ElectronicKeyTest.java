package com.monindo.protocol.ethip.server;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.kb.Requirement;
import java.io.IOException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The electronic key of a connection request. The device is vendor 0xFFFF, type 12, product 7, revision 1.2. */
class ElectronicKeyTest {

    private static final int OPEN = 0;
    private final LinkedBlockingQueue<DiagnosticEvent> events = new LinkedBlockingQueue<>();
    private EthipServer server;
    private int serial;

    private Wire start(KeyCheck check) throws IOException {
        EthipServer.Builder b = EthipServerTest.builder().diagnostics(events::add);
        if (check != null) {
            b.keyCheck(check);
        }
        server = b.build();
        server.start();
        return Wire.registered(server.address());
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private static CipPath.ElectronicKey key(int vendor, int type, int product, int major, int minor) {
        return new CipPath.ElectronicKey(vendor, type, product, major, minor, false);
    }

    private static CipPath.ElectronicKey compatible(int major, int minor) {
        return new CipPath.ElectronicKey(0xFFFF, 12, 7, major, minor, true);
    }

    /** A class 3 Forward_Open whose path is the given octets then the Message Router: 0 or the extended status. */
    private int open(Wire w, byte[] before) throws IOException {
        CipPath router = new CipPath(List.of(new CipPath.Logical(CipPath.LogicalType.CLASS, 2),
                new CipPath.Logical(CipPath.LogicalType.INSTANCE, 1)));
        var path = new Octets.Writer().bytes(before).bytes(Wire.encoded(router)).toData();
        long p = ConnectionManager.classThreeParameters(500, false);
        var request = new ConnectionManager.ForwardOpen(false, 0, 0x1000,
                new ConnectionManager.Triad(++serial, 1, 1), 0, 2_000_000, p, 2_000_000, p, 0xA3, path);
        MessageRouter.Reply reply = w.request(0x54, ConnectionManager.PATH,
                ConnectionManager.encode(request).bytes());
        return reply.status().general() == 0 ? OPEN : reply.status().extended().get(0);
    }

    private int open(Wire w, CipPath.ElectronicKey key) throws IOException {
        return open(w, Wire.encoded(new CipPath(List.of(key))));
    }

    private String diagnostic(DiagnosticEvent.Type type) throws InterruptedException {
        DiagnosticEvent e;
        do {
            e = Objects.requireNonNull(events.poll(5, TimeUnit.SECONDS), "no diagnostic " + type);
        } while (e.type() != type);
        return e.detail();
    }

    @Test
    @Requirement({"REQ-CM-010", "REQ-CM-011"})
    void strictByDefault() throws Exception {
        try (Wire w = start(null)) {
            assertThat(open(w, key(0xFFFF, 12, 7, 1, 2))).isEqualTo(OPEN);
            assertThat(open(w, key(0, 0, 0, 0, 0))).isEqualTo(OPEN);
            assertThat(open(w, key(1, 12, 7, 1, 2))).isEqualTo(0x0114);
            assertThat(open(w, key(0xFFFF, 12, 8, 1, 2))).isEqualTo(0x0114);
            assertThat(open(w, key(0xFFFF, 13, 7, 1, 2))).isEqualTo(0x0115);
            assertThat(open(w, key(0xFFFF, 12, 7, 2, 2))).isEqualTo(0x0116);
            assertThat(open(w, key(0xFFFF, 12, 7, 1, 1))).isEqualTo(0x0116);
            assertThat(open(w, compatible(1, 2))).isEqualTo(OPEN);
            assertThat(open(w, compatible(1, 1))).isEqualTo(OPEN);
            assertThat(open(w, compatible(1, 3))).isEqualTo(0x0116);
            assertThat(open(w, compatible(2, 0))).isEqualTo(0x0116);
            assertThat(open(w, compatible(0, 0))).isEqualTo(0x0116);
        }
    }

    @Test
    @Requirement("REQ-CM-011")
    void anyRevisionKeepsTheIdentityFields() throws Exception {
        try (Wire w = start(KeyCheck.ANY_REVISION)) {
            assertThat(open(w, key(0xFFFF, 12, 7, 9, 9))).isEqualTo(OPEN);
            assertThat(diagnostic(DiagnosticEvent.Type.SECURITY_UNEXPECTED))
                    .contains("accepted only by", "keyCheck(KeyCheck.ANY_REVISION)", " 9.9, device");
            assertThat(open(w, compatible(1, 3))).isEqualTo(OPEN);
            assertThat(open(w, key(1, 12, 7, 1, 2))).isEqualTo(0x0114);
            assertThat(open(w, key(0xFFFF, 13, 7, 1, 2))).isEqualTo(0x0115);
        }
    }

    @Test
    void ignoreAcceptsEveryKey() throws Exception {
        try (Wire w = start(KeyCheck.IGNORE)) {
            assertThat(open(w, key(1, 2, 3, 4, 5))).isEqualTo(OPEN);
            assertThat(diagnostic(DiagnosticEvent.Type.SECURITY_UNEXPECTED)).contains("keyCheck(KeyCheck.IGNORE)");
        }
    }

    @Test
    void aRefusalNamesTheFieldAndTheSetting() throws Exception {
        try (Wire w = start(null)) {
            open(w, key(0xFFFF, 12, 7, 2, 5));
            assertThat(diagnostic(DiagnosticEvent.Type.SECURITY_REFUSED)).contains("wrong revision",
                    "keyCheck(KeyCheck.ANY_REVISION)", "key 65535/12/7 2.5, device 65535/12/7 1.2");
            // The longest values: nothing is cut.
            open(w, new CipPath.ElectronicKey(65_534, 65_534, 65_534, 127, 255, true));
            assertThat(diagnostic(DiagnosticEvent.Type.SECURITY_REFUSED)).contains("wrong vendor/product",
                    "set identity(...) or keyCheck(KeyCheck.IGNORE)", "65534/65534/65534 127.255c")
                    .endsWith("65535/12/7 1.2");
        }
    }

    @Test
    void theKeyFollowsAPortSegmentAndOnlyFormatFourIsRead() throws Exception {
        HexFormat hex = HexFormat.of();
        try (Wire w = start(null)) {
            assertThat(open(w, hex.parseHex("01003404ffff0c0007000102"))).isEqualTo(OPEN);
            assertThat(open(w, hex.parseHex("3405ffff0c0007000102"))).isEqualTo(0x0315);
            assertThat(diagnostic(DiagnosticEvent.Type.SECURITY_REFUSED)).contains("only key format 4");
            assertThat(open(w, hex.parseHex("01003405ffff0c0007000102"))).isEqualTo(0x0315);
            // The key comes before the path, not after it.
            assertThat(open(w, hex.parseHex("200224013404ffff0c0007000102"))).isEqualTo(0x0117);
        }
    }

    @Test
    void aKeyInAnOrdinaryRequestIsNoPath() throws Exception {
        try (Wire w = start(null)) {
            CipPath path = new CipPath(List.of(key(0, 0, 0, 0, 0),
                    new CipPath.Logical(CipPath.LogicalType.CLASS, 1),
                    new CipPath.Logical(CipPath.LogicalType.INSTANCE, 1)));
            assertThat(w.request(0x01, path, new byte[0]).status().general()).isNotZero();
        }
    }
}
