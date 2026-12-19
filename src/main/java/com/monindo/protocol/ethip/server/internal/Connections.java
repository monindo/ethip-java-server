package com.monindo.protocol.ethip.server.internal;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.EPath;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** The class 3 connections of a server. Loop thread only. */
public final class Connections {

    private static final int MAX_CONNECTION_SIZE = 4_002;
    private static final int MIN_CONNECTION_SIZE = 16;
    private static final int TRANSPORT_CLASS_3 = 3;
    private static final int POINT_TO_POINT = 2;
    private static final int CONNECTION_IN_USE = 0x0100;
    private static final int TRANSPORT_NOT_SUPPORTED = 0x0103;
    private static final int NOT_FOUND = 0x0107;
    private static final int INVALID_PARAMETER = 0x0108;
    private static final int INVALID_SIZE = 0x0109;
    private static final int RPI_NOT_SUPPORTED = 0x0111;
    private static final int OUT_OF_CONNECTIONS = 0x0113;
    private static final int INVALID_PATH = 0x0117;
    private static final long MILLI = 1_000_000L;

    /** One open connection. */
    public static final class Connection {

        private final ConnectionManager.Triad triad;
        private final Object session;
        private final String peer;
        private final long otId;
        private final long toId;
        private final int toSize;
        private final long timeoutNanos;
        private long lastActivity = System.nanoTime();
        private int lastSequence = -1;
        private CipData lastReply;

        private Connection(Caller caller, ConnectionManager.ForwardOpen open, long otId) {
            this.triad = open.triad();
            this.session = caller.session();
            this.peer = caller.address();
            this.otId = otId;
            this.toId = open.toConnectionId();
            this.toSize = open.toSize();
            // The device gives up after the interval times 4, 8, ... 512.
            this.timeoutNanos = Math.max(MILLI, open.otRpiMicros() * 1_000 * (4L << open.timeoutMultiplier()));
        }

        /** {@return the connection id of the replies} */
        public long toId() {
            return toId;
        }

        /** {@return the octets that a reply can hold: the connection size less the sequence count} */
        public int replyRoom() {
            return toSize - 2;
        }

        /**
         * The reply already sent for this sequence count, or {@code null} for a new request.
         *
         * @param sequence the sequence count of the request
         * @return the reply, or {@code null}
         */
        public CipData duplicate(int sequence) {
            lastActivity = System.nanoTime();
            return sequence == lastSequence ? lastReply : null;
        }

        /**
         * Keeps the reply to a request, to send it again for a duplicate.
         *
         * @param sequence the sequence count of the request
         * @param reply    the reply
         */
        public void answered(int sequence, CipData reply) {
            lastSequence = sequence;
            lastReply = reply;
        }
    }

    private final ServerContext context;
    private final SecureRandom random = new SecureRandom();
    private final Map<Long, Connection> byId = new HashMap<>();

    private final Predicate<ConnectionManager.Triad> ioHolds;

    Connections(ServerContext context, Predicate<ConnectionManager.Triad> ioHolds) {
        this.context = context;
        this.ioHolds = ioHolds;
    }

    boolean has(ConnectionManager.Triad triad) {
        return find(triad) != null;
    }

    ConnectionManager.Opened open(Caller caller, ConnectionManager.ForwardOpen request) {
        check(caller, request);
        long otId;
        do {
            otId = random.nextInt() & 0xFFFF_FFFFL;
        } while (otId == 0 || byId.containsKey(otId));
        byId.put(otId, new Connection(caller, request, otId));
        context.diagnostics().emit(DiagnosticEvent.Type.CONNECTION_OPENED, caller.address(), "class 3");
        context.opened(caller.remote(), request.triad().vendorId());
        return new ConnectionManager.Opened(otId, request.toConnectionId(), request.triad(), request.otRpiMicros(),
                request.toRpiMicros());
    }

    private void check(Caller caller, ConnectionManager.ForwardOpen request) {
        if ((request.transportTrigger() & 0x0F) != TRANSPORT_CLASS_3) {
            throw failure(TRANSPORT_NOT_SUPPORTED);
        }
        checkPath(caller, request.connectionPath());
        int shift = request.large() ? 29 : 13;
        if ((request.otParameters() >>> shift & 3) != POINT_TO_POINT
                || (request.toParameters() >>> shift & 3) != POINT_TO_POINT) {
            throw failure(INVALID_PARAMETER);
        }
        for (int size : new int[] {request.otSize(), request.toSize()}) {
            if (size < MIN_CONNECTION_SIZE || size > MAX_CONNECTION_SIZE
                    || size > context.config().limits().encapsulationDataOctets() - 32) {
                throw failure(INVALID_SIZE);
            }
        }
        if (request.otRpiMicros() == 0 || request.toRpiMicros() == 0 || request.timeoutMultiplier() > 7) {
            throw failure(RPI_NOT_SUPPORTED);
        }
        if (find(request.triad()) != null || ioHolds.test(request.triad())) {
            throw failure(CONNECTION_IN_USE);
        }
        if (byId.size() >= context.config().limits().class3Connections()) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_OVERLOAD, caller.address(),
                    "connection table full; see ServerLimits class3Connections");
            throw failure(OUT_OF_CONNECTIONS);
        }
    }

    /**
     * The path leads to the Message Router of this device: an optional backplane hop, an optional electronic key,
     * then class 2 instance 1.
     */
    private void checkPath(Caller caller, CipData path) {
        List<CipPath.Segment> segments;
        try {
            segments = new ArrayList<>(EPath.decode(path.bytes()).segments());
        } catch (MalformedMessageException e) {
            throw ElectronicKeys.unreadable(context, caller, path, INVALID_PATH);
        }
        if (!segments.isEmpty() && segments.get(0) instanceof CipPath.Port port) {
            if (port.port() != 1 || port.link().length() != 1
                    || port.link().unsigned(0, 1) != context.config().slot()) {
                throw failure(INVALID_PATH);
            }
            segments.remove(0);
        }
        ElectronicKeys.take(context, caller, segments);
        if (!segments.equals(List.of(new CipPath.Logical(CipPath.LogicalType.CLASS, 2),
                new CipPath.Logical(CipPath.LogicalType.INSTANCE, 1)))) {
            throw failure(INVALID_PATH);
        }
    }

    private static Refusal failure(int extended) {
        return new Refusal(Refusal.CONNECTION_FAILURE, extended);
    }

    private Connection find(ConnectionManager.Triad triad) {
        return byId.values().stream().filter(c -> c.triad.equals(triad)).findFirst().orElse(null);
    }

    /** Closes the connection that this triad names, for the same peer address only. */
    void close(Caller caller, ConnectionManager.Triad triad) {
        Connection c = find(triad);
        if (c == null || !c.peer.equals(caller.address())) {
            throw failure(NOT_FOUND);
        }
        remove(c, "closed");
    }

    /**
     * The connection of a connected message, only on the session that opened it.
     *
     * @param otId    the connection id of the requests
     * @param session the TCP session of the message
     * @return the connection, or {@code null}
     */
    public Connection lookup(long otId, Object session) {
        Connection c = byId.get(otId);
        return c != null && c.session == session ? c : null;
    }

    private void remove(Connection c, String reason) {
        byId.remove(c.otId);
        context.diagnostics().emit(DiagnosticEvent.Type.CONNECTION_CLOSED, c.peer, reason);
    }

    /**
     * Closes the connections of a TCP session that ended.
     *
     * @param session the session
     */
    public void endSession(Object session) {
        List.copyOf(byId.values()).stream().filter(c -> c.session == session)
                .forEach(c -> remove(c, "session ended"));
    }

    /**
     * Closes the connections that received nothing for too long.
     *
     * @param nowNanos the {@link System#nanoTime()} of now
     */
    public void expire(long nowNanos) {
        List.copyOf(byId.values()).stream().filter(c -> nowNanos - c.lastActivity > c.timeoutNanos)
                .forEach(c -> remove(c, "timed out"));
    }

    /** {@return the number of open connections} */
    public int size() {
        return byId.size();
    }
}
