package com.monindo.protocol.ethip.server;

import static com.monindo.protocol.ethip.server.Wire.path;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipType;
import com.monindo.protocol.ethip.TagValue;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.MultipleService;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.codec.TagCodec;
import com.monindo.protocol.ethip.server.logix.TagStore;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The write handler: it sees each valid write before the store changes, and can refuse it. */
class WriteHandlerTest {

    private static final int PRIVILEGE_VIOLATION = 0x0F;

    /** One write that waits for the test to decide. */
    private record Asked(WriteRequest request, CompletableFuture<Boolean> answer) {
    }

    private final TagStore tags = new TagStore();
    private final AssemblyObject assembly = new AssemblyObject(150, 2);
    private final LinkedBlockingQueue<Asked> asked = new LinkedBlockingQueue<>();
    private EthipServer server;
    private Wire wire;

    private void start(WriteHandler handler, Duration timeout) throws IOException {
        tags.define("Count", CipType.DINT);
        tags.define("Flags", CipType.DINT);
        tags.define("Locked", CipType.DINT);
        server = EthipServerTest.builder().tags(tags).assembly(assembly)
                .policy(WritePolicy.builder().allowTag("Count").allowTag("Flags").allowAssembly(150).build())
                .writeHandler(handler).writeHandlerTimeout(timeout).build();
        server.start();
        wire = Wire.registered(server.address());
    }

    private void startAsking() throws IOException {
        start(request -> {
            CompletableFuture<Boolean> answer = new CompletableFuture<>();
            asked.add(new Asked(request, answer));
            return answer;
        }, Duration.ofSeconds(5));
    }

    @AfterEach
    void stop() throws IOException {
        if (server != null) {
            wire.close();
            server.close();
        }
    }

    private static CipPath tag(String name) {
        return new CipPath(List.of(new CipPath.Symbol(name)));
    }

    private static CipData write(String name, long value) {
        CipData data = new Octets.Writer().u16(CipType.DINT.code()).u16(1).u32(value).toData();
        return MessageRouter.request(TagCodec.WRITE, tag(name), data);
    }

    private long value(String name) {
        return tags.read(name, 0, 4).unsigned(0, 4);
    }

    private Asked next() throws InterruptedException {
        Asked a = asked.poll(5, TimeUnit.SECONDS);
        assertThat(a).isNotNull();
        return a;
    }

    private MessageRouter.Reply reply() throws IOException {
        var r = wire.receive();
        return MessageRouter.parseReply(com.monindo.protocol.ethip.codec.Cpf.unconnectedData(
                com.monindo.protocol.ethip.codec.Cpf.parseMessage(r.data())));
    }

    private void send(CipData message) throws IOException {
        wire.send(com.monindo.protocol.ethip.codec.Encapsulation.SEND_RR_DATA,
                com.monindo.protocol.ethip.codec.Cpf.unconnected(10, message));
    }

    @Test
    void theReplyWaitsForTheDecisionAndKeepsTheOrder() throws Exception {
        startAsking();
        send(write("Count", 5));
        send(write("Flags", 6));
        Asked first = next();
        WriteRequest.Tag request = (WriteRequest.Tag) first.request();
        assertThat(request.name()).isEqualTo("Count");
        assertThat(request.offset()).isZero();
        assertThat(request.data().unsigned(0, 4)).isEqualTo(5);
        assertThat(request.peer().getAddress().isLoopbackAddress()).isTrue();
        assertThat(value("Count")).isZero();
        assertThat(asked.poll(200, TimeUnit.MILLISECONDS)).as("the second write waits").isNull();

        // Another connection is served while this one waits.
        try (Wire other = Wire.registered(server.address())) {
            assertThat(other.request(0x0E, path(1, 1, 1), new byte[0]).status().isSuccess()).isTrue();
        }

        first.answer().complete(true);
        assertThat(reply().status().isSuccess()).isTrue();
        assertThat(value("Count")).isEqualTo(5);
        next().answer().complete(false);
        assertThat(reply().status().general()).isEqualTo(PRIVILEGE_VIOLATION);
        assertThat(value("Flags")).isZero();
    }

    @Test
    void theHandlerIsNotAskedForAWriteThatIsRefusedAnyway() throws Exception {
        startAsking();
        assertThat(wire.request(write("Locked", 1)).status().general()).isEqualTo(PRIVILEGE_VIOLATION);
        CipData wrongType = new Octets.Writer().u16(CipType.INT.code()).u16(1).u16(1).toData();
        assertThat(wire.request(TagCodec.WRITE, tag("Count"), wrongType.bytes()).status().isSuccess()).isFalse();
        assertThat(asked).isEmpty();
    }

    @Test
    void theServicesOfAPacketRunOnce() throws Exception {
        startAsking();
        CipData modify = new Octets.Writer().u16(4).u32(0x0F).u32(0x07).toData();
        send(MessageRouter.request(MultipleService.SERVICE, path(2, 1), MultipleService.encode(List.of(
                write("Count", 1),
                MessageRouter.request(TagCodec.READ_MODIFY_WRITE, tag("Flags"), modify),
                write("Locked", 2),
                write("Count", 3)))));
        next().answer().complete(true);
        Asked second = next();
        assertThat(((WriteRequest.Tag) second.request()).data().unsigned(0, 4)).isEqualTo(0x07);
        // The first write ran already: it must not run a second time.
        tags.set("Count", TagValue.of(CipType.DINT, 99));
        second.answer().complete(true);
        Asked third = next();
        assertThat(value("Count")).isEqualTo(99);
        third.answer().complete(true);
        MessageRouter.Reply packet = reply();
        assertThat(packet.status().general()).as("one service failed").isEqualTo(0x1E);
        assertThat(MultipleService.decode(packet.data())).extracting(r -> r.unsigned(2, 1))
                .containsExactly(0L, 0L, (long) PRIVILEGE_VIOLATION, 0L);
        assertThat(value("Count")).isEqualTo(3);
        assertThat(value("Flags")).isEqualTo(0x07);
        assertThat(asked).isEmpty();
    }

    @Test
    void anAssemblyWriteIsDecidedToo() throws Exception {
        startAsking();
        send(MessageRouter.request(0x10, path(4, 150, 3), CipData.of(new byte[] {1, 2})));
        Asked a = next();
        assertThat(((WriteRequest.Assembly) a.request()).instance()).isEqualTo(150);
        assertThat(assembly.data().hex()).isEqualTo("0000");
        a.answer().complete(true);
        assertThat(reply().status().isSuccess()).isTrue();
        assertThat(assembly.data().hex()).isEqualTo("0102");
    }

    @Test
    void noAnswerInTimeRefuses() throws Exception {
        start(request -> new CompletableFuture<>(), Duration.ofMillis(200));
        assertThat(wire.request(write("Count", 5)).status().general()).isEqualTo(PRIVILEGE_VIOLATION);
        assertThat(value("Count")).isZero();
    }

    @Test
    void aFailingHandlerRefuses() throws Exception {
        start(request -> {
            throw new IllegalStateException("test");
        }, Duration.ofSeconds(5));
        assertThat(wire.request(write("Count", 5)).status().general()).isEqualTo(PRIVILEGE_VIOLATION);
        assertThat(value("Count")).isZero();
    }

    @Test
    void tooManyRequestsBehindAWaitingWriteCloseTheConnection() throws Exception {
        startAsking();
        send(write("Count", 1));
        next();
        for (int i = 0; i < ServerLimits.defaults().requestsInFlightPerSession() + 1; i++) {
            send(write("Count", 2));
        }
        assertThat(wire.receive()).isNull();
    }

    @Test
    void theTimeoutHasARange() {
        assertThatThrownBy(() -> EthipServer.builder().writeHandlerTimeout(Duration.ofMillis(99)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EthipServer.builder().writeHandlerTimeout(Duration.ofSeconds(61)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
