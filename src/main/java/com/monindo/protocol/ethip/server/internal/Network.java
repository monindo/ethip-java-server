package com.monindo.protocol.ethip.server.internal;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.codec.Cpf;
import com.monindo.protocol.ethip.codec.Encapsulation;
import com.monindo.protocol.ethip.codec.IdentityItem;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.server.WriteHandler;
import com.monindo.protocol.ethip.server.WriteRequest;
import com.monindo.protocol.ethip.server.IpNetwork;
import com.monindo.protocol.ethip.support.MessageRedaction;
import com.monindo.protocol.ethip.support.RateLimiter;
import com.monindo.protocol.ethip.transport.EventLoop;
import com.monindo.protocol.ethip.transport.FramedTcp;
import com.monindo.protocol.ethip.transport.UdpSocket;
import java.io.IOException;
import java.net.BindException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.StandardSocketOptions;
import java.nio.channels.SelectionKey;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

/** The sockets and the encapsulation layer of one server. Loop thread only, except {@link #open}. */
public final class Network {

    private static final int RR_HEADER = 16;
    private static final int UNCONNECTED_ROOM = 504;
    private static final int MAX_DELAY_MILLIS = 2_000;
    private static final Duration SWEEP = Duration.ofMillis(100);
    private static final int MAX_PENDING_SEND = 1 << 18;
    /** Accepts that may fail one after the other before the listener rests, for example without file descriptors. */
    private static final int ACCEPT_FAILURES = 8;
    private static final Duration ACCEPT_REST = Duration.ofMillis(100);

    private final EventLoop loop;
    private final ServerContext context;
    private final List<IpNetwork> allowed;
    private final Dispatcher dispatcher;
    private final SecureRandom random = new SecureRandom();
    private final Set<Peer> peers = new LinkedHashSet<>();
    private final RateLimiter udpRate;
    private ServerSocketChannel listener;
    private SelectionKey accepting;
    private int acceptFailures;
    private UdpSocket udp;
    private UdpSocket io;
    private InetSocketAddress tcpAddress;

    private Network(EventLoop loop, ServerContext context, List<IpNetwork> allowed) {
        this.loop = loop;
        this.context = context;
        this.allowed = List.copyOf(allowed);
        this.dispatcher = new Dispatcher(context);
        this.udpRate = new RateLimiter(context.config().limits().udpIdentityRepliesPerSecond(),
                context.config().limits().udpIdentityRepliesPerPeer());
    }

    private static final int PORT_ATTEMPTS = 16;

    /**
     * Binds TCP and UDP on one port. Call on the loop thread.
     *
     * @param loop    the loop that owns the sockets
     * @param context the configuration of the server
     * @param allowed the networks that may connect; empty for all
     * @param bind    the local address; port 0 for a free port, for tests
     * @return the network, serving
     * @throws IOException if a socket cannot be opened or bound
     */
    public static Network open(EventLoop loop, ServerContext context, List<IpNetwork> allowed,
            InetSocketAddress bind) throws IOException {
        // With port 0 the free TCP port can be taken on UDP: take another one.
        int attempts = bind.getPort() == 0 ? PORT_ATTEMPTS : 1;
        while (true) {
            try {
                return openOnce(loop, context, allowed, bind);
            } catch (BindException e) {
                if (--attempts == 0) {
                    throw e;
                }
            }
        }
    }

    private static Network openOnce(EventLoop loop, ServerContext context, List<IpNetwork> allowed,
            InetSocketAddress bind) throws IOException {
        Network n = new Network(loop, context, allowed);
        ServerSocketChannel channel = ServerSocketChannel.open();
        boolean ok = false;
        try {
            channel.configureBlocking(false);
            channel.setOption(StandardSocketOptions.SO_REUSEADDR, true);
            channel.bind(bind);
            n.listener = channel;
            n.tcpAddress = (InetSocketAddress) channel.getLocalAddress();
            n.udp = UdpSocket.open(loop, new InetSocketAddress(bind.getAddress(), n.tcpAddress.getPort()), false,
                    n::datagram);
            ServerContext.IoConfig config = context.config().io();
            if (!config.points().isEmpty()) {
                IoConnections[] adapter = new IoConnections[1];
                n.io = UdpSocket.open(loop, new InetSocketAddress(bind.getAddress(), config.localPort()), false,
                        (from, octets) -> {
                            if (n.allows(from.getAddress())) {
                                adapter[0].datagram(from, octets);
                            }
                        });
                adapter[0] = new IoConnections(context, loop, n.io);
                n.dispatcher.io(adapter[0]);
            }
            n.accepting = loop.register(channel, SelectionKey.OP_ACCEPT, new EventLoop.Handler() {
                @Override
                public void ready(SelectionKey key) {
                    n.accept();
                }

                @Override
                public void abort(String reason) {
                    n.close();
                }
            });
            loop.schedule(SWEEP, n::sweep);
            ok = true;
            return n;
        } finally {
            if (!ok) {
                channel.close();
                if (n.udp != null) {
                    n.udp.close();
                }
                if (n.io != null) {
                    n.io.close();
                }
            }
        }
    }

    /** {@return the address of the TCP socket} */
    public InetSocketAddress address() {
        return tcpAddress;
    }

    /**
     * The address of the I/O socket, or {@code null} without I/O connection points.
     *
     * @return the address, or {@code null}
     */
    public InetSocketAddress ioAddress() {
        return io == null ? null : io.localAddress();
    }

    private boolean allows(InetAddress peer) {
        return allowed.isEmpty() || allowed.stream().anyMatch(n -> n.contains(peer));
    }

    /** Takes one connection. A failure concerns that connection only: the listener serves every other peer. */
    private void accept() {
        SocketChannel channel;
        try {
            channel = listener.accept();
            acceptFailures = 0;
        } catch (IOException e) {
            context.diagnostics().count(DiagnosticEvent.Type.NETWORK_ERROR);
            if (++acceptFailures >= ACCEPT_FAILURES) {
                rest(e);
            }
            return;
        }
        if (channel == null) {
            return;
        }
        boolean ok = false;
        try {
            admit(channel);
            ok = true;
        } catch (IOException e) {
            // Usually a peer that already closed its side.
            context.diagnostics().count(DiagnosticEvent.Type.NETWORK_ERROR);
        } catch (RuntimeException e) {
            context.diagnostics().emit(DiagnosticEvent.Type.HANDLER_ERROR, "", "accept failed: " + e);
        } finally {
            if (!ok) {
                discard(channel);
            }
        }
    }

    /** The connection stays ready while accept fails: wait, so that the loop does not spin. */
    private void rest(IOException cause) {
        acceptFailures = 0;
        context.diagnostics().emit(DiagnosticEvent.Type.NETWORK_ERROR, "", "accept failed: " + cause.getMessage());
        accepting.interestOps(0);
        loop.schedule(ACCEPT_REST, () -> {
            if (accepting.isValid()) {
                accepting.interestOps(SelectionKey.OP_ACCEPT);
            }
        });
    }

    private void discard(SocketChannel channel) {
        try {
            channel.close();
        } catch (IOException e) {
            context.diagnostics().count(DiagnosticEvent.Type.NETWORK_ERROR);
        }
    }

    private void admit(SocketChannel channel) throws IOException {
        InetSocketAddress remote = (InetSocketAddress) channel.getRemoteAddress();
        InetAddress from = remote.getAddress();
        int limit = context.config().limits().sessions();
        int perPeer = context.config().limits().sessionsPerPeer();
        long samePeer = peers.stream().filter(p -> p.address.equals(from)).count();
        // Twice the session bounds, so that a refused RegisterSession can still be answered.
        boolean allowed = allows(from);
        if (!allowed || peers.size() >= 2L * limit || samePeer >= 2L * perPeer) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_REFUSED, remote.toString(), allowed
                    ? "connection refused: too many; see ServerLimits sessions, sessionsPerPeer"
                    : "connection refused: peer outside EthipServer.Builder.allowPeers");
            channel.close();
            return;
        }
        Peer peer = new Peer(remote, (InetSocketAddress) channel.getLocalAddress());
        peer.tcp = FramedTcp.accepted(loop, channel,
                new FramedTcp.Bounds(context.config().limits().encapsulationDataOctets(), MAX_PENDING_SEND,
                        context.config().limits().partialMessageTimeout()), peer);
        peers.add(peer);
    }

    private void sweep() {
        // First, so that a failure below does not end the sweeps.
        loop.schedule(SWEEP, this::sweep);
        long now = System.nanoTime();
        long idle = context.config().limits().idleTimeout().toNanos();
        dispatcher.expireConnections(now);
        for (Peer p : new ArrayList<>(peers)) {
            // A scanner sends nothing on TCP while its I/O connection runs.
            if (now - p.tcp.lastReceivedNanos() > idle && !dispatcher.holdsIo(p)) {
                p.tcp.close("idle");
            }
        }
    }

    /** Ends the I/O connections, closes the sockets and the TCP connections of the clients. */
    public void close() {
        dispatcher.closeIo();
        if (io != null) {
            io.close();
        }
        for (Peer p : new ArrayList<>(peers)) {
            p.tcp.close("server closed");
        }
        try {
            listener.close();
        } catch (IOException e) {
            context.diagnostics().count(DiagnosticEvent.Type.NETWORK_ERROR);
        }
        udp.close();
    }

    // ---- the encapsulation layer

    private static CipData items(Cpf.Item... items) {
        return Cpf.encode(List.of(items));
    }

    private static boolean sessionless(int command) {
        return command == Encapsulation.LIST_IDENTITY || command == Encapsulation.LIST_SERVICES
                || command == Encapsulation.LIST_INTERFACES;
    }

    /** The reply to the three commands that need no session, or {@code null} for another command. */
    private Encapsulation anonymous(Encapsulation m, InetSocketAddress local) {
        CipData data;
        switch (m.command()) {
            case Encapsulation.LIST_IDENTITY -> data = items(new Cpf.Item(Cpf.LIST_IDENTITY,
                    IdentityItem.encode(local, context.config().device().identity())));
            case Encapsulation.LIST_SERVICES -> data = items(new Cpf.Item(Cpf.LIST_SERVICES,
                    IdentityItem.services(!context.config().io().points().isEmpty())));
            case Encapsulation.LIST_INTERFACES -> data = items();
            default -> {
                return null;
            }
        }
        return m.reply(m.session(), Encapsulation.SUCCESS, data);
    }

    private void datagram(InetSocketAddress from, byte[] octets) {
        context.receive(from, () -> octets, MessageRedaction.Layer.ENCAPSULATION, "udp",
                () -> handleDatagram(from, octets));
    }

    private void handleDatagram(InetSocketAddress from, byte[] octets) {
        if (!allows(from.getAddress())) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_REFUSED, from.toString(),
                    "datagram dropped: peer outside EthipServer.Builder.allowPeers");
            return;
        }
        if (from.getPort() == 0) {
            context.diagnostics().count(DiagnosticEvent.Type.SECURITY_REFUSED);
            return;
        }
        Encapsulation m;
        try {
            m = Encapsulation.decode(octets);
        } catch (MalformedMessageException e) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_MALFORMED, from.toString(), "datagram");
            return;
        }
        if (m.status() != 0 || !sessionless(m.command())) {
            return;
        }
        try {
            // Before the reply is made: finding the local address opens a socket.
            if (!udpRate.acquire(from.getAddress(), System.nanoTime())) {
                context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_RATE_LIMITED, from.toString(),
                        "UDP reply dropped; see ServerLimits udpIdentityRepliesPerSecond, udpIdentityRepliesPerPeer");
                return;
            }
            byte[] out = anonymous(m, reachableAt(from)).encode();
            // The first two octets of the context: the longest delay that the sender accepts.
            int longest = (int) Math.min(MAX_DELAY_MILLIS, m.senderContext() & 0xFFFF);
            if (m.command() != Encapsulation.LIST_IDENTITY || longest == 0) {
                send(out, from);
            } else {
                loop.schedule(Duration.ofMillis(random.nextInt(longest)), () -> send(out, from));
            }
        } catch (IOException e) {
            context.diagnostics().emit(DiagnosticEvent.Type.NETWORK_ERROR, from.toString(), e.getMessage());
        }
    }

    private void send(byte[] octets, InetSocketAddress to) {
        try {
            udp.send(octets, to);
        } catch (IOException e) {
            context.diagnostics().emit(DiagnosticEvent.Type.NETWORK_ERROR, to.toString(), e.getMessage());
        }
    }

    /** The address of this device as that peer reaches it. Connecting a datagram socket sends nothing. */
    private InetSocketAddress reachableAt(InetSocketAddress peer) throws IOException {
        InetSocketAddress bound = udp.localAddress();
        if (!bound.getAddress().isAnyLocalAddress()) {
            return bound;
        }
        try (DatagramSocket probe = new DatagramSocket()) {
            probe.connect(peer);
            return new InetSocketAddress(probe.getLocalAddress(), bound.getPort());
        }
    }

    /** One TCP connection of a client. */
    private final class Peer implements FramedTcp.Listener {

        private final InetSocketAddress remote;
        private final InetAddress address;
        private final String name;
        private final InetSocketAddress local;
        private FramedTcp tcp;
        private long handle;
        private boolean waiting;
        private boolean closed;
        private final Deque<Encapsulation> held = new ArrayDeque<>();

        private Peer(InetSocketAddress remote, InetSocketAddress local) {
            this.remote = remote;
            this.address = remote.getAddress();
            this.name = remote.toString();
            this.local = local;
        }

        @Override
        public void message(Encapsulation m) {
            if (waiting) {
                // A write waits for its handler: keep the order of the requests of this connection.
                if (held.size() >= context.config().limits().requestsInFlightPerSession()) {
                    tcp.close("too many requests while a write waits; see ServerLimits requestsInFlightPerSession");
                } else {
                    held.add(m);
                }
                return;
            }
            context.receive(remote, m::encode, MessageRedaction.Layer.ENCAPSULATION, "tcp", () -> handle(m));
        }

        private void handle(Encapsulation m) {
            if (m.options() != 0) {
                context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_UNEXPECTED, name, "non-zero options");
            }
            if (m.status() != 0) {
                context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_UNEXPECTED, name, "request with a status");
                return;
            }
            Encapsulation anonymous = anonymous(m, local);
            if (anonymous != null) {
                tcp.send(anonymous);
                return;
            }
            switch (m.command()) {
                case Encapsulation.NOP -> {
                    // No reply.
                }
                case Encapsulation.REGISTER_SESSION -> register(m);
                case Encapsulation.UNREGISTER_SESSION -> tcp.close("unregistered");
                case Encapsulation.SEND_RR_DATA, Encapsulation.SEND_UNIT_DATA -> data(m);
                default -> error(m, m.session(), Encapsulation.INVALID_COMMAND);
            }
        }

        private void error(Encapsulation m, long session, long status) {
            tcp.send(m.reply(session, status, CipData.empty()));
        }

        private void register(Encapsulation m) {
            if (m.data().length() != 4) {
                error(m, 0, Encapsulation.INCORRECT_DATA);
            } else if (m.data().unsigned(0, 2) != IdentityItem.PROTOCOL_VERSION || m.data().unsigned(2, 2) != 0) {
                tcp.send(m.reply(0, Encapsulation.UNSUPPORTED_PROTOCOL,
                        new Octets.Writer().u16(IdentityItem.PROTOCOL_VERSION).u16(0).toData()));
            } else if (handle != 0) {
                error(m, handle, Encapsulation.INVALID_COMMAND);
            } else if (full()) {
                context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_OVERLOAD, name,
                        "session refused; see ServerLimits sessions, sessionsPerPeer");
                error(m, 0, Encapsulation.INSUFFICIENT_MEMORY);
            } else {
                handle = newHandle();
                context.diagnostics().emit(DiagnosticEvent.Type.SESSION_OPENED, name, "");
                tcp.send(m.reply(handle, Encapsulation.SUCCESS, m.data()));
            }
        }

        private boolean full() {
            long total = peers.stream().filter(p -> p.handle != 0).count();
            long same = peers.stream().filter(p -> p.handle != 0 && p.address.equals(address)).count();
            return total >= context.config().limits().sessions()
                    || same >= context.config().limits().sessionsPerPeer();
        }

        private long newHandle() {
            while (true) {
                long candidate = random.nextInt() & 0xFFFF_FFFFL;
                if (candidate != 0 && peers.stream().noneMatch(p -> p.handle == candidate)) {
                    return candidate;
                }
            }
        }

        private void data(Encapsulation m) {
            if (handle == 0 || m.session() != handle) {
                error(m, m.session(), Encapsulation.INVALID_SESSION);
                return;
            }
            try {
                if (m.command() == Encapsulation.SEND_RR_DATA) {
                    unconnected(m);
                } else {
                    connected(m);
                }
            } catch (MalformedMessageException e) {
                context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_MALFORMED, name, e.getMessage());
                error(m, handle, Encapsulation.INCORRECT_DATA);
            }
        }

        private void unconnected(Encapsulation m) {
            CipData request = Cpf.unconnectedData(Cpf.parseMessage(m.data()));
            List<Cpf.Item> extra = new ArrayList<>(1);
            dispatch(request, caller(UNCONNECTED_ROOM, extra), reply -> {
                List<Cpf.Item> items = new ArrayList<>(List.of(new Cpf.Item(Cpf.NULL_ADDRESS, CipData.empty()),
                        new Cpf.Item(Cpf.UNCONNECTED_DATA, reply)));
                items.addAll(extra);
                tcp.send(m.reply(handle, Encapsulation.SUCCESS, Cpf.message(0, items)));
            });
        }

        private void connected(Encapsulation m) {
            Cpf.Connected c = Cpf.connectedData(Cpf.parseMessage(m.data()));
            Connections.Connection connection = dispatcher.connection(c.connectionId(), this);
            if (connection == null) {
                context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_UNMATCHED, name, "unknown connection");
                return;
            }
            Consumer<CipData> send = reply -> tcp.send(m.reply(handle, Encapsulation.SUCCESS,
                    Cpf.connected(connection.toId(), c.sequence(), reply)));
            CipData before = connection.duplicate(c.sequence());
            if (before != null) {
                send.accept(before);
                return;
            }
            int room = Math.min(connection.replyRoom(),
                    context.config().limits().encapsulationDataOctets() - RR_HEADER);
            dispatch(c.messageRouter(), caller(room, null), reply -> {
                connection.answered(c.sequence(), reply);
                send.accept(reply);
            });
        }

        private Caller caller(int room, List<Cpf.Item> items) {
            return new Caller(this, remote, room, local.getAddress(), items,
                    new WriteGate(context.config().actions().writeHandler().isPresent()));
        }

        /** Runs a request and sends its reply, now or after the write handler answered. */
        private void dispatch(CipData request, Caller caller, Consumer<CipData> send) {
            CipData reply;
            try {
                reply = dispatcher.handle(request, caller);
            } catch (WriteGate.Undecided e) {
                waiting = true;
                decide(e.request(), accepted -> {
                    if (closed) {
                        return;
                    }
                    waiting = false;
                    caller.gate().answer(accepted);
                    try {
                        dispatch(request, caller, send);
                    } catch (MalformedMessageException x) {
                        context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_MALFORMED, name, x.getMessage());
                    }
                    while (!waiting && !closed && !held.isEmpty()) {
                        handle(held.remove());
                    }
                });
                return;
            }
            if (reply != null) {
                send.accept(reply);
            }
        }

        /** Asks the write handler on the callback executor; the answer comes back once, on the loop. */
        private void decide(WriteRequest write, Consumer<Boolean> then) {
            WriteHandler handler = context.config().actions().writeHandler().orElseThrow();
            CompletableFuture<Boolean> answer = new CompletableFuture<>();
            EventLoop.Timer timer = loop.schedule(context.config().actions().writeHandlerTimeout(), () -> {
                if (answer.complete(false)) {
                    refused("no answer of the write handler in time; see EthipServer.Builder.writeHandlerTimeout");
                    then.accept(false);
                }
            });
            boolean queued = context.callAlways(() -> {
                CompletionStage<Boolean> stage;
                try {
                    stage = handler.accept(write);
                } catch (RuntimeException e) {
                    stage = CompletableFuture.failedFuture(e);
                }
                if (stage == null) {
                    stage = CompletableFuture.completedFuture(false);
                }
                stage.whenComplete((ok, error) -> loop.execute(() -> {
                    if (answer.complete(error == null && Boolean.TRUE.equals(ok))) {
                        timer.cancel();
                        if (error != null) {
                            context.diagnostics().emit(DiagnosticEvent.Type.HANDLER_ERROR, name,
                                    "write handler failed: " + error);
                        }
                        boolean accepted = answer.join();
                        if (!accepted) {
                            refused("write refused by the write handler");
                        }
                        then.accept(accepted);
                    }
                }));
            });
            if (!queued) {
                loop.execute(() -> {
                    if (answer.complete(false)) {
                        timer.cancel();
                        refused("write refused: the callback executor takes no task");
                        then.accept(false);
                    }
                });
            }
        }

        private void refused(String why) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_REFUSED, name, why);
        }

        /** Adds the setting that avoids a close by a bound. The texts are those of the framed transport. */
        private static String hint(String reason) {
            return switch (reason) {
                case FramedTcp.TOO_LONG -> reason + "; see ServerLimits encapsulationDataOctets";
                case FramedTcp.NOT_COMPLETED -> reason + "; see ServerLimits partialMessageTimeout";
                default -> reason;
            };
        }

        @Override
        public void closed(String reason) {
            closed = true;
            held.clear();
            peers.remove(this);
            dispatcher.endSession(this);
            if (handle != 0) {
                context.diagnostics().emit(DiagnosticEvent.Type.SESSION_CLOSED, name, hint(reason));
            }
        }
    }
}
