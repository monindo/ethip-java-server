package com.monindo.protocol.ethip.server;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.EPath;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.Octets;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/** A minimal originator for the server tests: it sends what it is told to and returns what comes back. */
final class Wire implements AutoCloseable {

    final Socket socket = new Socket();
    private final DataInputStream in;
    long session;
    private long context;

    Wire(InetSocketAddress server) throws IOException {
        socket.connect(server, 5_000);
        socket.setSoTimeout(5_000);
        in = new DataInputStream(socket.getInputStream());
    }

    static Wire registered(InetSocketAddress server) throws IOException {
        Wire w = new Wire(server);
        Encapsulation r = w.exchange(Encapsulation.REGISTER_SESSION, new Octets.Writer().u16(1).u16(0).toData());
        if (r.status() != 0) {
            throw new IOException("registration refused: " + r.status());
        }
        w.session = r.session();
        return w;
    }

    void write(byte[] octets) throws IOException {
        socket.getOutputStream().write(octets);
        socket.getOutputStream().flush();
    }

    void send(int command, CipData data) throws IOException {
        write(Encapsulation.request(command, session, ++context, data).encode());
    }

    /** The next message, or null when the server closed the connection. */
    Encapsulation receive() throws IOException {
        byte[] header = in.readNBytes(24);
        if (header.length < 24) {
            return null;
        }
        byte[] message = java.util.Arrays.copyOf(header, 24 + ((header[2] & 0xFF) | (header[3] & 0xFF) << 8));
        in.readFully(message, 24, message.length - 24);
        return Encapsulation.decode(message);
    }

    Encapsulation exchange(int command, CipData data) throws IOException {
        send(command, data);
        return receive();
    }

    MessageRouter.Reply request(CipData message) throws IOException {
        Encapsulation r = exchange(Encapsulation.SEND_RR_DATA, Cpf.unconnected(10, message));
        return MessageRouter.parseReply(Cpf.unconnectedData(Cpf.parseMessage(r.data())));
    }

    MessageRouter.Reply request(int service, CipPath path, byte[] data) throws IOException {
        return request(MessageRouter.request(service, path, CipData.of(data)));
    }

    MessageRouter.Reply connected(long id, int sequence, CipData message) throws IOException {
        Encapsulation r = exchange(Encapsulation.SEND_UNIT_DATA, Cpf.connected(id, sequence, message));
        return MessageRouter.parseReply(Cpf.connectedData(Cpf.parseMessage(r.data())).messageRouter());
    }

    static CipPath path(long... values) {
        CipPath.LogicalType[] types = {CipPath.LogicalType.CLASS, CipPath.LogicalType.INSTANCE,
            CipPath.LogicalType.ATTRIBUTE};
        List<CipPath.Segment> segments = new ArrayList<>();
        for (int i = 0; i < values.length; i++) {
            segments.add(new CipPath.Logical(types[i], values[i]));
        }
        return new CipPath(segments);
    }

    static byte[] encoded(CipPath path) {
        return EPath.encode(path);
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
