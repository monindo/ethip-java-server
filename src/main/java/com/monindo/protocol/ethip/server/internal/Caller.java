package com.monindo.protocol.ethip.server.internal;

import com.monindo.protocol.ethip.codec.Cpf;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;

/** Where a request comes from, and what its reply may carry. */
public final class Caller {

    private final Object session;
    private final String address;
    private final int replyRoom;
    private final InetSocketAddress remote;
    private final InetAddress local;
    private final List<Cpf.Item> replyItems;
    private final WriteGate gate;

    /**
     * @param session    key of the TCP session
     * @param remote     peer address
     * @param replyRoom  largest Message Router reply that fits in the answer
     * @param local      address of this device that the peer reaches
     * @param replyItems items to add to the reply message, or {@code null} when the message cannot carry any
     */
    Caller(Object session, InetSocketAddress remote, int replyRoom, InetAddress local, List<Cpf.Item> replyItems,
            WriteGate gate) {
        this.gate = gate;
        this.session = session;
        this.address = remote.getAddress().getHostAddress();
        this.remote = remote;
        this.replyRoom = replyRoom;
        this.local = local;
        this.replyItems = replyItems;
    }

    Object session() {
        return session;
    }

    String address() {
        return address;
    }

    int replyRoom() {
        return replyRoom;
    }

    InetAddress remote() {
        return remote.getAddress();
    }

    InetSocketAddress peer() {
        return remote;
    }

    InetAddress local() {
        return local;
    }

    /** Whether the reply message can carry more items than the reply. */
    boolean canAdd() {
        return replyItems != null;
    }

    void add(Cpf.Item item) {
        replyItems.add(item);
    }

    Caller withRoom(int room) {
        return new Caller(session, remote, room, local, replyItems, gate);
    }

    WriteGate gate() {
        return gate;
    }
}
