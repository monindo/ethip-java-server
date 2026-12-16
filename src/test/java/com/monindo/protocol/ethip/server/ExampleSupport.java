package com.monindo.protocol.ethip.server;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.IoDatagram;
import com.monindo.protocol.ethip.codec.MessageRouter;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.util.List;

/** Lets the documentation examples play the originator, and run I/O connections on one host. */
@SuppressWarnings("exports") // test code: the codec types are those of the module under test
public final class ExampleSupport {

    private ExampleSupport() {
    }

    /** Makes a server receive I/O data on a free port and send it to {@code peerPort}. */
    public static EthipServer.Builder ioPorts(EthipServer.Builder builder, int peerPort) {
        return builder.ioPorts(0, peerPort);
    }

    /** One unconnected request in a new session. */
    public static MessageRouter.Reply request(InetSocketAddress server, int service, CipPath path, byte[] data)
            throws IOException {
        try (Wire wire = Wire.registered(server)) {
            return wire.request(service, path, data);
        }
    }

    /** The RegisterSession reply and the reply to one Get_Attribute_Single of the vendor id, as sent. */
    public static List<byte[]> vendorExchange(InetSocketAddress server) throws IOException {
        try (Wire wire = new Wire(server)) {
            Encapsulation registered = wire.exchange(Encapsulation.REGISTER_SESSION,
                    CipData.of(new byte[] {1, 0, 0, 0}));
            wire.session = registered.session();
            CipData request = MessageRouter.request(0x0E, Wire.path(1, 1, 1), CipData.empty());
            // The explanation starts the sender context of this request at 1.
            wire.write(Encapsulation.request(Encapsulation.SEND_RR_DATA, wire.session, 1,
                    Cpf.unconnected(10, request)).encode());
            return List.of(registered.encode(), wire.receive().encode());
        }
    }

    /** An exclusive owner of output 150 (32 octets) and input 100 (32 octets), as a scanner opens it. */
    public static final class Scanner implements AutoCloseable {

        private final Wire wire;
        private final DatagramSocket socket;
        private final long connectionId;
        private long sequence;
        private final InetSocketAddress ioAddress;

        public Scanner(EthipServer server, DatagramSocket socket) throws IOException {
            this.socket = socket;
            this.ioAddress = server.ioAddress();
            this.wire = Wire.registered(server.address());
            CipData path = CipData.of(Wire.encoded(new CipPath(List.of(
                    new CipPath.Logical(CipPath.LogicalType.CLASS, 4),
                    new CipPath.Logical(CipPath.LogicalType.INSTANCE, 151),
                    new CipPath.Logical(CipPath.LogicalType.CONNECTION_POINT, 150),
                    new CipPath.Logical(CipPath.LogicalType.CONNECTION_POINT, 100)))));
            // 2 octets of sequence count, the run/idle header on the output, 32 octets of data each way.
            ConnectionManager.ForwardOpen open = new ConnectionManager.ForwardOpen(false, 0, 1_000,
                    new ConnectionManager.Triad(1, 0xFFFF, 1), 2, 100_000,
                    ConnectionManager.parameters(ConnectionManager.POINT_TO_POINT, 2, 38, false), 100_000,
                    ConnectionManager.parameters(ConnectionManager.POINT_TO_POINT, 2, 34, false), 0x01, path);
            MessageRouter.Reply reply = wire.request(MessageRouter.request(ConnectionManager.FORWARD_OPEN,
                    ConnectionManager.PATH, ConnectionManager.encode(open)));
            if (!reply.status().isSuccess()) {
                throw new IOException("Forward_Open refused: " + reply.status());
            }
            this.connectionId = ConnectionManager.decodeOpened(reply.data()).otConnectionId();
        }

        /** Sends one output datagram in run, with {@code first} as the first octet of the data. */
        public void run(int first) throws IOException {
            byte[] body = new byte[36];
            body[0] = 1;
            body[4] = (byte) first;
            sequence++;
            byte[] octets = new IoDatagram(connectionId, sequence, (int) sequence, CipData.of(body)).encode();
            socket.send(new DatagramPacket(octets, octets.length, ioAddress));
        }

        @Override
        public void close() throws IOException {
            wire.close();
        }
    }
}
