package com.monindo.protocol.ethip.server.internal;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.EPath;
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

    private static final int CONNECTION_IN_USE = 0x0100;
    private static final int TRANSPORT_NOT_SUPPORTED = 0x0103;
    private static final int OWNERSHIP_CONFLICT = 0x0106;
    private static final int NOT_FOUND = 0x0107;
    private static final int INVALID_PARAMETER = 0x0108;
    private static final int RPI_NOT_SUPPORTED = 0x0111;
    private static final int RPI_NOT_ACCEPTABLE = 0x0112;
    private static final int OUT_OF_CONNECTIONS = 0x0113;
    private static final int INVALID_PATH = 0x0117;
    private static final int NO_OWNER = 0x0119;
    private static final int INVALID_OT_SIZE = 0x0127;
    private static final int INVALID_TO_SIZE = 0x0128;
    private static final int INVALID_CONFIGURATION = 0x0129;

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
        private boolean announced;
        // Read on the callback executor.
        private volatile boolean run;
        private volatile boolean notificationPending;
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

    private static Refusal failure(int extended) {
        return new Refusal(Refusal.CONNECTION_FAILURE, extended);
    }

    // ---- Forward_Open

    ConnectionManager.Opened open(Caller caller, ConnectionManager.ForwardOpen request,
            Predicate<ConnectionManager.Triad> otherHolds) {
        int trigger = request.transportTrigger() >>> 4 & 7;
        if (trigger > 1) {
            throw failure(TRANSPORT_NOT_SUPPORTED);
        }
        Path path = path(caller, request.connectionPath());
        ServerContext.IoPoint point = point(path);
        if (request.otType() != ConnectionManager.POINT_TO_POINT || request.redundantOwner()) {
            throw failure(INVALID_PARAMETER);
        }
        boolean multicast = multicast(caller, request, point);
        boolean owner = point.type() == IoListener.Type.EXCLUSIVE_OWNER;
        int data = owner ? point.output().size() : 0;
        int body = request.otSize() - SEQUENCE_OCTETS;
        if (body != data && body != data + IoDatagram.RUN_IDLE_OCTETS) {
            throw failure(INVALID_OT_SIZE);
        }
        if (request.toSize() != SEQUENCE_OCTETS + point.input().size()) {
            throw failure(INVALID_TO_SIZE);
        }
        checkIntervals(request);
        if (has(request.triad()) || otherHolds.test(request.triad())) {
            throw failure(CONNECTION_IN_USE);
        }
        if (owner && byId.values().stream().anyMatch(c -> c.point.type() == IoListener.Type.EXCLUSIVE_OWNER
                && c.point.outputPoint() == point.outputPoint())) {
            throw failure(OWNERSHIP_CONFLICT);
        }
        Production shared = multicast ? groups.get(point.input().instance()) : null;
        if (point.type() == IoListener.Type.LISTEN_ONLY && shared == null) {
            throw failure(NO_OWNER);
        }
        if (shared != null && shared.rpiMicros != request.toRpiMicros()) {
            throw failure(RPI_NOT_ACCEPTABLE);
        }
        if (byId.size() >= context.config().limits().ioConnections()) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_OVERLOAD, caller.address(),
                    "I/O connection table full; see ServerLimits ioConnections");
            throw failure(OUT_OF_CONNECTIONS);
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
        c.announced = context.callApplication(() -> context.config().io().listener().opened(c.view));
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
     * and optional configuration data.
     */
    private Path path(Caller caller, CipData octets) {
        List<CipPath.Segment> segments;
        try {
            segments = new ArrayList<>(EPath.decode(octets.bytes()).segments());
        } catch (MalformedMessageException e) {
            throw ElectronicKeys.unreadable(context, caller, octets, INVALID_PATH);
        }
        if (!segments.isEmpty() && segments.get(0) instanceof CipPath.Port port) {
            if (port.port() != 1 || port.link().length() != 1
                    || port.link().unsigned(0, 1) != context.config().slot()) {
                throw failure(INVALID_PATH);
            }
            segments.remove(0);
        }
        ElectronicKeys.take(context, caller, segments);
        CipData data = CipData.empty();
        if (segments.size() == 5 && segments.get(4) instanceof CipPath.Data d) {
            data = d.data();
            segments.remove(4);
        }
        if (segments.size() != 4
                || value(segments.get(0), CipPath.LogicalType.CLASS) != ASSEMBLY_CLASS) {
            throw failure(INVALID_PATH);
        }
        return new Path(value(segments.get(1), CipPath.LogicalType.INSTANCE),
                value(segments.get(2), CipPath.LogicalType.CONNECTION_POINT),
                value(segments.get(3), CipPath.LogicalType.CONNECTION_POINT), data);
    }

    private static long value(CipPath.Segment segment, CipPath.LogicalType type) {
        if (segment instanceof CipPath.Logical l && l.type() == type) {
            return l.value();
        }
        throw failure(INVALID_PATH);
    }

    private ServerContext.IoPoint point(Path path) {
        return context.config().io().points().stream()
                .filter(p -> p.outputPoint() == path.output() && p.input().instance() == path.input()
                        && (path.config() == 0 || p.config() != null && p.config().instance() == path.config()))
                .findFirst().orElseThrow(() -> failure(INVALID_PATH));
    }

    private boolean multicast(Caller caller, ConnectionManager.ForwardOpen request, ServerContext.IoPoint point) {
        if (request.toType() == ConnectionManager.POINT_TO_POINT && point.type() != IoListener.Type.LISTEN_ONLY) {
            return false;
        }
        if (request.toType() != ConnectionManager.MULTICAST || !caller.canAdd()) {
            throw failure(INVALID_PARAMETER);
        }
        if (context.config().io().multicast() == null) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_REFUSED, caller.address(),
                    "multicast refused; EthipServer.Builder.multicast(group) allows it");
            throw failure(INVALID_PARAMETER);
        }
        return true;
    }

    private void checkIntervals(ConnectionManager.ForwardOpen request) {
        long shortest = context.config().limits().minimumRpi().toNanos() / 1_000;
        long longest = LONGEST_RPI.toNanos() / 1_000;
        for (long rpi : new long[] {request.otRpiMicros(), request.toRpiMicros()}) {
            if (rpi < shortest || rpi > longest) {
                context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_REFUSED, "",
                        "packet interval refused; see ServerLimits minimumRpi");
                throw failure(RPI_NOT_SUPPORTED);
            }
        }
        if (request.timeoutMultiplier() > 7) {
            throw failure(RPI_NOT_SUPPORTED);
        }
    }

    /** The output and the configuration are writes: the application allows each by name. */
    private void checkPolicy(Caller caller, ServerContext.IoPoint point, CipData configData) {
        if (point.output() != null) {
            allow(caller, point.output());
        }
        if (configData.length() != 0) {
            if (point.config() == null || configData.length() != point.config().size()) {
                throw failure(INVALID_CONFIGURATION);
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
            context.callApplication(() -> context.config().onAssemblyWrite().accept(config.instance()));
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
            throw failure(INVALID_PARAMETER);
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
        boolean changed = run != c.run;
        c.run = run;
        AssemblyObject output = c.point.output();
        // Idle data is not applied: the outputs keep their last run data.
        if (run && output != null && !output.data().equals(data)) {
            output.data(data);
            changed = true;
        }
        if (changed && !c.notificationPending) {
            c.notificationPending = true;
            if (!context.callApplication(() -> notifyState(c))) {
                c.notificationPending = false;
            }
        }
    }

    /** Callback executor. */
    private void notifyState(Io c) {
        c.notificationPending = false;
        IoListener listener = context.config().io().listener();
        boolean run = c.run;
        if (run != c.deliveredRun) {
            c.deliveredRun = run;
            listener.runChanged(c.view, run);
        }
        AssemblyObject output = c.point.output();
        if (run && output != null) {
            CipData data = output.data();
            if (!data.equals(c.deliveredOutput)) {
                c.deliveredOutput = data;
                listener.outputChanged(c.view, data);
            }
        }
    }

    // ---- the end

    void close(Caller caller, ConnectionManager.Triad triad) {
        Io c = find(triad);
        if (c == null || !c.peer.equals(caller.remote())) {
            throw failure(NOT_FOUND);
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
        if (c.announced) {
            context.callAlways(() -> context.config().io().listener().ended(c.view, reason));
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
