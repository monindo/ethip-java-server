package com.monindo.protocol.ethip.server.internal;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.IoDatagram;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.codec.SockaddrInfo;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.server.AssemblyObject;
import com.monindo.protocol.ethip.server.IoListener;
import com.monindo.protocol.ethip.support.MessageRedaction;
import com.monindo.protocol.ethip.transport.Cycle;
import com.monindo.protocol.ethip.transport.EventLoop;
import com.monindo.protocol.ethip.transport.UdpSocket;
import com.monindo.protocol.ethip.transport.Watchdog;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The adapter: the class 1 connections of a server, their producers and their timeouts. Loop thread only.
 *
 * <p>Input data goes only to the address of the TCP peer that opened the connection, or to a multicast group of the
 * configuration. No request names a destination.
 */
final class IoConnections {

    private static final int ASSEMBLY_CLASS = 4;
    private static final int IO_PORT = 2222;
    private static final int SEQUENCE_OCTETS = 2;
    private static final int MULTICAST_TTL = 1;
    private static final Duration LONGEST_RPI = Duration.ofSeconds(10);
    private static final Duration FIRST_DATAGRAM = Duration.ofSeconds(1);


    /** What one producer sends, to one originator or to one group. */
    private static final class Production {

        private final long id;
        private final AssemblyObject input;
        private final InetSocketAddress destination;
        private final NetworkInterface multicastOn;
        private final long rpiMicros;
        private final List<Io> members = new ArrayList<>(1);
        private Cycle cycle;
        private long sequence;

        private Production(long id, AssemblyObject input, InetSocketAddress destination,
                NetworkInterface multicastOn, long rpiMicros) {
            this.id = id;
            this.input = input;
            this.destination = destination;
            this.multicastOn = multicastOn;
            this.rpiMicros = rpiMicros;
        }
    }

    /** One connection. */
    private static final class Io {

        private final ConnectionManager.Triad triad;
        private final Object session;
        private final InetAddress peer;
        private final long otId;
        private final ServerContext.IoPoint point;
        private final IoListener.Connection view;
        private final int otBody;
        private final boolean runIdleHeader;
        private final Production production;
        private final Watchdog watchdog;
        private long sequence;
        private boolean received;
        /** Whether a task that tells the listener waits or runs: one at a time, so that the calls keep their order. */
        private final AtomicBoolean telling = new AtomicBoolean();
        /** Whether the listener does not know everything yet: at first, it does not know the connection. */
        private volatile boolean news = true;
        private volatile boolean run;
        private volatile String endReason;
        // Used by the task that tells the listener; elsewhere only while no such task waits or runs.
        private volatile boolean announced;
        private boolean endTold;
        private boolean deliveredRun;
        private CipData deliveredOutput;

        private Io(Caller caller, ConnectionManager.ForwardOpen open, long otId, ServerContext.IoPoint point,
                Production production, int otBody, boolean runIdleHeader, Function<Io, Watchdog> watch) {
            this.triad = open.triad();
            this.session = caller.session();
            this.peer = caller.remote();
            this.otId = otId;
            this.point = point;
            this.view = new IoListener.Connection(caller.address(), point.type(), point.outputPoint(),
                    point.input().instance(), production.multicastOn != null);
            this.otBody = otBody;
            this.runIdleHeader = runIdleHeader;
            this.production = production;
            this.watchdog = watch.apply(this);
        }
    }

    /** The parts of a connection path. */
    private record Path(long config, long output, long input, CipData configData) {
    }

    private final ServerContext context;
    private final EventLoop loop;
    private final UdpSocket socket;
    private final SecureRandom random = new SecureRandom();
    private final Map<Long, Io> byId = new LinkedHashMap<>();
    private final Map<Integer, Production> groups = new HashMap<>();
    private NetworkInterface sendingOn;

    IoConnections(ServerContext context, EventLoop loop, UdpSocket socket) {
        this.context = context;
        this.loop = loop;
        this.socket = socket;
    }

    boolean has(ConnectionManager.Triad triad) {
        return find(triad) != null;
    }

    boolean holds(Object session) {
        return byId.values().stream().anyMatch(c -> c.session == session);
    }

    private Io find(ConnectionManager.Triad triad) {
        return byId.values().stream().filter(c -> c.triad.equals(triad)).findFirst().orElse(null);
    }

    // ---- Forward_Open

    ConnectionManager.Opened open(Caller caller, ConnectionManager.ForwardOpen request,
            Predicate<ConnectionManager.Triad> otherHolds) {
        int trigger = request.transportTrigger() >>> 4 & 7;
        if (trigger > 1) {
            throw Refusal.connectionFailure(ConnectionManager.TRANSPORT_NOT_SUPPORTED);
        }
        Path path = path(caller, request.connectionPath());
        ServerContext.IoPoint point = point(path);
        if (request.otType() != ConnectionManager.POINT_TO_POINT || request.redundantOwner()) {
            throw Refusal.connectionFailure(ConnectionManager.INVALID_PARAMETER);
        }
        boolean multicast = multicast(caller, request, point);
        boolean owner = point.type() == IoListener.Type.EXCLUSIVE_OWNER;
        int data = owner ? point.output().size() : 0;
        int body = request.otSize() - SEQUENCE_OCTETS;
        if (body != data && body != data + IoDatagram.RUN_IDLE_OCTETS) {
            throw Refusal.connectionFailure(ConnectionManager.INVALID_OT_SIZE);
        }
        if (request.toSize() != SEQUENCE_OCTETS + point.input().size()) {
            throw Refusal.connectionFailure(ConnectionManager.INVALID_TO_SIZE);
        }
        checkIntervals(caller, request);
        if (has(request.triad()) || otherHolds.test(request.triad())) {
            throw Refusal.connectionFailure(ConnectionManager.CONNECTION_IN_USE);
        }
        if (owner && byId.values().stream().anyMatch(c -> c.point.type() == IoListener.Type.EXCLUSIVE_OWNER
                && c.point.outputPoint() == point.outputPoint())) {
            throw Refusal.connectionFailure(ConnectionManager.OWNERSHIP_CONFLICT);
        }
        Production shared = multicast ? groups.get(point.input().instance()) : null;
        if (point.type() == IoListener.Type.LISTEN_ONLY && shared == null) {
            throw Refusal.connectionFailure(ConnectionManager.NO_OWNER);
        }
        if (shared != null && shared.rpiMicros != request.toRpiMicros()) {
            throw Refusal.connectionFailure(ConnectionManager.RPI_NOT_ACCEPTABLE);
        }
        if (byId.size() >= context.config().limits().ioConnections()) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_OVERLOAD, caller.address(),
                    "I/O connection table full; see ServerLimits ioConnections");
            throw Refusal.connectionFailure(ConnectionManager.OUT_OF_CONNECTIONS);
        }
        checkPolicy(caller, point, path.configData());

        long otId = newId();
        Production p = shared != null ? shared : production(caller, request, point, multicast);
        Duration timeout = Duration.ofNanos(request.otRpiMicros() * 1_000 * (4L << request.timeoutMultiplier()));
        Duration first = timeout.compareTo(FIRST_DATAGRAM) > 0 ? timeout : FIRST_DATAGRAM;
        Io c = new Io(caller, request, otId, point, p, body, body != data,
                io -> Watchdog.start(loop, first, timeout, () -> remove(io, "timed out")));
        p.members.add(c);
        byId.put(otId, c);
        applyConfiguration(point, path.configData());
        if (p.cycle == null) {
            p.cycle = Cycle.start(loop, Duration.ofNanos(p.rpiMicros * 1_000), () -> produce(p));
        }
        if (multicast) {
            caller.add(new Cpf.Item(Cpf.SOCKADDR_T_O, SockaddrInfo.encode(p.destination)));
        }
        context.diagnostics().emit(DiagnosticEvent.Type.CONNECTION_OPENED, caller.address(),
                "class 1 " + point.type());
        context.opened(caller.remote(), request.triad().vendorId());
        inform(c);
        return new ConnectionManager.Opened(otId, p.id, request.triad(), request.otRpiMicros(),
                request.toRpiMicros());
    }

    private long newId() {
        long id;
        do {
            id = random.nextInt() & 0xFFFF_FFFFL;
        } while (id == 0 || byId.containsKey(id));
        return id;
    }

    /**
     * An optional backplane hop and electronic key, then class 4, configuration instance, output point, input point
     * and optional configuration data. Some originators leave the configuration instance out when they send no
     * configuration data: that means the same as instance 0.
     */
    private Path path(Caller caller, CipData octets) {
        List<CipPath.Segment> segments = ConnectionPaths.application(context, caller, octets);
        CipData data = CipData.empty();
        if (segments.size() == 5 && segments.get(4) instanceof CipPath.Data d) {
            data = d.data();
            segments.remove(4);
        } else if (segments.size() == 3) {
            // Only without configuration data: data needs the instance that names its target.
            segments.add(1, new CipPath.Logical(CipPath.LogicalType.INSTANCE, 0));
        }
        if (segments.size() != 4
                || value(segments.get(0), CipPath.LogicalType.CLASS) != ASSEMBLY_CLASS) {
            throw Refusal.connectionFailure(ConnectionManager.INVALID_PATH);
        }
        return new Path(value(segments.get(1), CipPath.LogicalType.INSTANCE),
                value(segments.get(2), CipPath.LogicalType.CONNECTION_POINT),
                value(segments.get(3), CipPath.LogicalType.CONNECTION_POINT), data);
    }

    private static long value(CipPath.Segment segment, CipPath.LogicalType type) {
        if (segment instanceof CipPath.Logical l && l.type() == type) {
            return l.value();
        }
        throw Refusal.connectionFailure(ConnectionManager.INVALID_PATH);
    }

    private ServerContext.IoPoint point(Path path) {
        return context.config().io().points().stream()
                .filter(p -> p.outputPoint() == path.output() && p.input().instance() == path.input()
                        && (path.config() == 0 || p.config() != null && p.config().instance() == path.config()))
                .findFirst().orElseThrow(() -> Refusal.connectionFailure(ConnectionManager.INVALID_PATH));
    }

    private boolean multicast(Caller caller, ConnectionManager.ForwardOpen request, ServerContext.IoPoint point) {
        if (request.toType() == ConnectionManager.POINT_TO_POINT && point.type() != IoListener.Type.LISTEN_ONLY) {
            return false;
        }
        if (request.toType() != ConnectionManager.MULTICAST || !caller.canAdd()) {
            throw Refusal.connectionFailure(ConnectionManager.INVALID_PARAMETER);
        }
        if (context.config().io().multicast() == null) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_REFUSED, caller.address(),
                    "multicast refused; EthipServer.Builder.multicast(group) allows it");
            throw Refusal.connectionFailure(ConnectionManager.INVALID_PARAMETER);
        }
        return true;
    }

    private void checkIntervals(Caller caller, ConnectionManager.ForwardOpen request) {
        long shortest = context.config().limits().minimumRpi().toNanos() / 1_000;
        long longest = LONGEST_RPI.toNanos() / 1_000;
        for (long rpi : new long[] {request.otRpiMicros(), request.toRpiMicros()}) {
            if (rpi < shortest || rpi > longest) {
                context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_REFUSED, caller.address(),
                        "packet interval refused; see ServerLimits minimumRpi");
                throw Refusal.connectionFailure(ConnectionManager.RPI_NOT_SUPPORTED);
            }
        }
        if (request.timeoutMultiplier() > 7) {
            throw Refusal.connectionFailure(ConnectionManager.RPI_NOT_SUPPORTED);
        }
    }

    /** The output and the configuration are writes: the application allows each by name. */
    private void checkPolicy(Caller caller, ServerContext.IoPoint point, CipData configData) {
        if (point.output() != null) {
            allow(caller, point.output());
        }
        if (configData.length() != 0) {
            if (point.config() == null || configData.length() != point.config().size()) {
                throw Refusal.connectionFailure(ConnectionManager.INVALID_CONFIGURATION);
            }
            allow(caller, point.config());
        }
    }

    private void allow(Caller caller, AssemblyObject assembly) {
        if (!context.config().policy().allowsAssembly(assembly.instance())) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_REFUSED, caller.address(),
                    "I/O connection refused: it writes assembly " + assembly.instance()
                            + "; WritePolicy.Builder.allowAssembly(" + assembly.instance() + ") allows it");
            throw new Refusal(Refusal.PRIVILEGE_VIOLATION);
        }
    }

    private void applyConfiguration(ServerContext.IoPoint point, CipData data) {
        if (data.length() != 0) {
            AssemblyObject config = point.config();
            config.data(data);
            context.callApplication(() -> context.config().actions().onAssemblyWrite().accept(config.instance()));
        }
    }

    private Production production(Caller caller, ConnectionManager.ForwardOpen request,
            ServerContext.IoPoint point, boolean multicast) {
        if (!multicast) {
            return new Production(request.toConnectionId(), point.input(),
                    new InetSocketAddress(caller.remote(), context.config().io().peerPort()), null,
                    request.toRpiMicros());
        }
        NetworkInterface on;
        try {
            on = NetworkInterface.getByInetAddress(caller.local());
        } catch (IOException e) {
            on = null;
        }
        if (on == null) {
            throw Refusal.connectionFailure(ConnectionManager.INVALID_PARAMETER);
        }
        Production p = new Production(newId(), point.input(),
                new InetSocketAddress(group(point.input().instance()), IO_PORT), on, request.toRpiMicros());
        groups.put(point.input().instance(), p);
        return p;
    }

    /** One group for each input assembly, counted from the configured first group. */
    private InetAddress group(int input) {
        List<Integer> inputs = context.config().io().points().stream().map(p -> p.input().instance()).distinct()
                .toList();
        int first = ByteBuffer.wrap(context.config().io().multicast().getAddress().getAddress()).getInt();
        try {
            return InetAddress.getByAddress(ByteBuffer.allocate(4).putInt(first + inputs.indexOf(input)).array());
        } catch (java.net.UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- data

    private void produce(Production p) {
        CipData data = p.input.data();
        p.sequence = p.sequence + 1 & 0xFFFF_FFFFL;
        try {
            if (p.multicastOn != null && !p.multicastOn.equals(sendingOn)) {
                socket.multicastThrough(p.multicastOn, MULTICAST_TTL);
                sendingOn = p.multicastOn;
            }
            socket.send(new IoDatagram(p.id, p.sequence, (int) (p.sequence & 0xFFFF), data).encode(), p.destination);
        } catch (IOException e) {
            context.diagnostics().count(DiagnosticEvent.Type.NETWORK_ERROR);
        }
    }

    /** One O->T datagram. Anything that does not match a connection exactly is dropped. */
    void datagram(InetSocketAddress from, byte[] octets) {
        context.receive(from, () -> octets, MessageRedaction.Layer.IO, "udp", () -> handle(from, octets));
    }

    private void handle(InetSocketAddress from, byte[] octets) {
        IoDatagram d;
        try {
            d = IoDatagram.decode(octets);
        } catch (MalformedMessageException e) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_MALFORMED, from.toString(), "I/O datagram");
            return;
        }
        Io c = byId.get(d.connectionId());
        if (c == null || !c.peer.equals(from.getAddress())) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_UNMATCHED, from.toString(),
                    "I/O datagram of no connection");
            return;
        }
        if (d.body().length() != c.otBody) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_MALFORMED, from.toString(), "I/O data size");
            return;
        }
        if (c.received && !IoDatagram.isAfter(d.sequence(), c.sequence)) {
            context.diagnostics().count(DiagnosticEvent.Type.SECURITY_UNEXPECTED);
            return;
        }
        c.received = true;
        c.sequence = d.sequence();
        c.watchdog.kick();
        consume(c, d.body());
    }

    private void consume(Io c, CipData body) {
        boolean run = true;
        CipData data = body;
        if (c.runIdleHeader) {
            run = (body.unsigned(0, 4) & 1) != 0;
            Octets.Reader r = Octets.Reader.of(body);
            r.skip(IoDatagram.RUN_IDLE_OCTETS);
            data = r.rest();
        }
        if (run != c.run) {
            c.run = run;
            c.news = true;
        }
        AssemblyObject output = c.point.output();
        // Idle data is not applied: the outputs keep their last run data.
        if (run && output != null && !output.data().equals(data)) {
            output.data(data);
            c.news = true;
        }
        inform(c);
    }

    /**
     * Tells the listener what it does not know yet. When too many calls wait, the news stay, and the next datagram of
     * the connection tries again.
     */
    private void inform(Io c) {
        if (c.news && c.telling.compareAndSet(false, true) && !context.callApplication(() -> tell(c))) {
            c.telling.set(false);
        }
    }

    /** Callback executor. */
    private void tell(Io c) {
        boolean again = true;
        while (again) {
            try {
                tellOnce(c);
            } finally {
                c.telling.set(false);
                // A new task, so that a slow listener does not keep the thread from the other calls. An executor that
                // stops takes none: go on here, because the end of the connection must reach the listener.
                again = c.news && c.telling.compareAndSet(false, true) && !context.callAlways(() -> tell(c));
            }
        }
    }

    private void tellOnce(Io c) {
        // Before the values are read: a later change sets it again.
        c.news = false;
        if (c.endTold) {
            return;
        }
        String reason = c.endReason;
        IoListener listener = context.config().io().listener();
        if (!c.announced) {
            c.announced = true;
            context.guard(() -> listener.opened(c.view));
        }
        boolean run = c.run;
        if (run != c.deliveredRun) {
            c.deliveredRun = run;
            context.guard(() -> listener.runChanged(c.view, run));
        }
        AssemblyObject output = c.point.output();
        if (run && output != null) {
            CipData data = output.data();
            if (!data.equals(c.deliveredOutput)) {
                c.deliveredOutput = data;
                context.guard(() -> listener.outputChanged(c.view, data));
            }
        }
        if (reason != null) {
            c.endTold = true;
            context.guard(() -> listener.ended(c.view, reason));
        }
    }

    // ---- the end

    void close(Caller caller, ConnectionManager.Triad triad) {
        Io c = find(triad);
        if (c == null || !c.peer.equals(caller.remote())) {
            throw Refusal.connectionFailure(ConnectionManager.CONNECTION_NOT_FOUND);
        }
        remove(c, "closed");
    }

    private void remove(Io c, String reason) {
        if (!byId.remove(c.otId, c)) {
            return;
        }
        c.watchdog.cancel();
        Production p = c.production;
        p.members.remove(c);
        context.diagnostics().emit(DiagnosticEvent.Type.CONNECTION_CLOSED, c.view.peer(), "class 1 " + reason);
        c.endReason = reason;
        c.news = true;
        // A task that waits or runs tells the end too. A listener that does not know the connection needs no end.
        if (c.telling.compareAndSet(false, true) && (!c.announced || !context.callAlways(() -> tell(c)))) {
            c.telling.set(false);
        }
        // Listeners do not keep a production alive.
        if (p.members.stream().allMatch(m -> m.point.type() == IoListener.Type.LISTEN_ONLY)) {
            List.copyOf(p.members).forEach(m -> remove(m, "no producing connection left"));
            if (p.cycle != null) {
                p.cycle.cancel();
            }
            groups.values().remove(p);
        }
    }

    void close() {
        List.copyOf(byId.values()).forEach(c -> remove(c, "server closed"));
    }
}
