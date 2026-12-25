package com.monindo.protocol.ethip.server.internal;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipStatus;
import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.EPath;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.MultipleService;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.codec.TagCodec;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.server.WriteRequest;
import com.monindo.protocol.ethip.server.AssemblyObject;
import com.monindo.protocol.ethip.server.NetworkInterface;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The Message Router: finds the object that a request names and runs the service. Loop thread only. */
public final class Dispatcher {

    private static final int GET_ATTRIBUTES_ALL = 0x01;
    private static final int GET_ATTRIBUTE_LIST = 0x03;
    private static final int RESET = 0x05;
    private static final int GET_ATTRIBUTE_SINGLE = 0x0E;
    private static final int SET_ATTRIBUTE_SINGLE = 0x10;
    private static final int IDENTITY = 0x01;
    private static final int MESSAGE_ROUTER = 0x02;
    private static final int ASSEMBLY = 0x04;
    private static final int CONNECTION_MANAGER = 0x06;
    private static final int TCP_IP = 0xF5;
    private static final int ETHERNET_LINK = 0xF6;
    private static final int PROGRAM_NAME = 0x64;
    /** Octets of a reply that has a status only. */
    private static final int ERROR_REPLY = 4;

    private final ServerContext context;
    private final Connections connections;
    private final LogixService logix;
    private IoConnections io;

    /**
     * A dispatcher with the objects of one server.
     *
     * @param context the configuration of the server
     */
    public Dispatcher(ServerContext context) {
        this.context = context;
        this.connections = new Connections(context, t -> io != null && io.has(t));
        this.logix = new LogixService(context);
    }

    /** Sets the adapter, for a server that declares I/O connection points. */
    void io(IoConnections adapter) {
        this.io = adapter;
    }

    /** Whether an I/O connection needs this TCP session to stay. */
    boolean holdsIo(Object session) {
        return io != null && io.holds(session);
    }

    void closeIo() {
        if (io != null) {
            io.close();
        }
    }

    /** The connection of a connected message, only on the session that opened it. */
    Connections.Connection connection(long otId, Object session) {
        return connections.lookup(otId, session);
    }

    void endSession(Object session) {
        connections.endSession(session);
    }

    void expireConnections(long nowNanos) {
        connections.expire(nowNanos);
    }

    /**
     * Handles one Message Router request.
     *
     * @return the encoded reply, or {@code null} when the request must be dropped without reply
     * @param request the request
     * @param caller  the client that sent it
     */
    public CipData handle(CipData request, Caller caller) {
        if (request.length() < 2) {
            return drop(caller, "request without header");
        }
        int service = (int) request.unsigned(0, 1);
        // A request with the reply bit set is not answered, so that two devices cannot answer each other.
        if ((service & MessageRouter.REPLY_BIT) != 0) {
            return drop(caller, "request with the reply bit set");
        }
        if (!caller.gate().countedBefore()) {
            context.diagnostics().count(DiagnosticEvent.Type.REQUEST);
        }
        MessageRouter.Reply reply;
        try {
            if (2 + 2 * request.unsigned(1, 1) > request.length()) {
                malformed(caller, "request path longer than the request");
                throw new Refusal(Refusal.PATH_SIZE_INVALID);
            }
            MessageRouter.Request parsed = MessageRouter.parseRequest(request);
            reply = route(service, path(parsed.path(), caller), parsed.data(), caller, 0);
            if (reply == null) {
                return null;
            }
        } catch (Refusal e) {
            reply = new MessageRouter.Reply(service, e.status(), e.data());
        } catch (MalformedMessageException e) {
            // The data of the service did not have its full size.
            malformed(caller, "request data too short");
            reply = new MessageRouter.Reply(service, CipStatus.of(Refusal.NOT_ENOUGH_DATA), CipData.empty());
        }
        CipData octets = MessageRouter.reply(reply);
        if (octets.length() > caller.replyRoom()) {
            octets = MessageRouter.reply(new MessageRouter.Reply(reply.service(),
                    CipStatus.of(Refusal.REPLY_TOO_LARGE), CipData.empty()));
        }
        context.diagnostics().count(reply.status().isSuccess() ? DiagnosticEvent.Type.SUCCESS
                : DiagnosticEvent.Type.FAILURE);
        return octets;
    }

    private CipData drop(Caller caller, String why) {
        malformed(caller, why);
        return null;
    }

    /** A request that does not follow the protocol: refused or dropped, and reported. */
    private void malformed(Caller caller, String why) {
        context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_MALFORMED, caller.address(), why);
    }

    private List<CipPath.Segment> path(CipData octets, Caller caller) {
        try {
            return EPath.decode(octets.bytes()).segments();
        } catch (MalformedMessageException e) {
            malformed(caller, "request path does not decode");
            throw new Refusal(Refusal.PATH_SEGMENT_ERROR);
        }
    }

    private static boolean logical(CipPath.Segment s, CipPath.LogicalType type) {
        return s instanceof CipPath.Logical l && l.type() == type;
    }

    private MessageRouter.Reply route(int service, List<CipPath.Segment> path, CipData data, Caller caller,
            int depth) {
        if (!path.isEmpty() && path.get(0) instanceof CipPath.Symbol) {
            String program = LogixService.programScope(path);
            // The tag list of one program: its symbol, then the Symbol class and the first instance.
            if (service == TagCodec.INSTANCE_LIST && !program.isEmpty() && path.size() == 3
                    && logical(path.get(1), CipPath.LogicalType.CLASS)
                    && ((CipPath.Logical) path.get(1)).value() == TagCodec.SYMBOL_CLASS
                    && logical(path.get(2), CipPath.LogicalType.INSTANCE)) {
                return logix.symbols(program, ((CipPath.Logical) path.get(2)).value(), data, caller);
            }
            return logix.tag(service, path, data, caller);
        }
        if (path.size() < 2 || !logical(path.get(0), CipPath.LogicalType.CLASS)
                || !logical(path.get(1), CipPath.LogicalType.INSTANCE)) {
            throw new Refusal(Refusal.PATH_UNKNOWN);
        }
        long cls = ((CipPath.Logical) path.get(0)).value();
        long instance = ((CipPath.Logical) path.get(1)).value();
        if (cls == TagCodec.SYMBOL_CLASS) {
            if (service == TagCodec.INSTANCE_LIST) {
                return logix.symbols("", instance, data, caller);
            }
            return logix.tag(service, path, data, caller);
        }
        if (cls == TagCodec.TEMPLATE_CLASS) {
            return switch (service) {
                case GET_ATTRIBUTE_LIST -> logix.templateAttributes(instance, data);
                case TagCodec.READ -> logix.readTemplate(instance, data, caller);
                default -> throw new Refusal(Refusal.SERVICE_NOT_SUPPORTED);
            };
        }
        if (cls == PROGRAM_NAME && context.config().tags().isPresent()) {
            return programName(service, path, instance);
        }
        if (cls == TagCodec.CHANGE_CLASS && instance == 1 && service == GET_ATTRIBUTE_LIST) {
            return logix.changeCounters(data);
        }
        Long attribute = null;
        if (path.size() > 2) {
            if (path.size() > 3 || !logical(path.get(2), CipPath.LogicalType.ATTRIBUTE)) {
                throw new Refusal(Refusal.PATH_UNKNOWN);
            }
            attribute = ((CipPath.Logical) path.get(2)).value();
        }
        return switch ((int) cls) {
            case IDENTITY -> identity(service, instance, attribute, data, caller);
            case MESSAGE_ROUTER -> router(service, instance, data, caller, depth);
            case ASSEMBLY -> assembly(service, instance, attribute, data, caller);
            case CONNECTION_MANAGER -> connectionManager(service, instance, data, caller, depth);
            case TCP_IP -> attributes(service, instance, attribute, data, tcpIp(), Map.of());
            case ETHERNET_LINK -> attributes(service, instance, attribute, data, ethernetLink(), Map.of());
            default -> throw new Refusal(Refusal.PATH_UNKNOWN);
        };
    }

    /** The Program Name object of a Logix controller: a STRING with a 16-bit length. */
    private MessageRouter.Reply programName(int service, List<CipPath.Segment> path, long instance) {
        if (instance != 1 || path.size() != 2) {
            throw new Refusal(Refusal.PATH_UNKNOWN);
        }
        if (service != GET_ATTRIBUTES_ALL) {
            throw new Refusal(Refusal.SERVICE_NOT_SUPPORTED);
        }
        String name = context.config().device().programName();
        return ok(service, new Octets.Writer().u16(name.length()).latin1(name).toData());
    }

    // ---- generic attribute services

    /** A writable attribute. */
    private interface Setter {
        void set(CipData value);
    }

    private static MessageRouter.Reply ok(int service, CipData data) {
        return new MessageRouter.Reply(service, CipStatus.SUCCESS, data);
    }

    private MessageRouter.Reply attributes(int service, long instance, Long attribute, CipData data,
            Map<Integer, CipData> values, Map<Integer, Setter> setters) {
        if (instance != 1) {
            throw new Refusal(Refusal.PATH_UNKNOWN);
        }
        return instanceServices(service, attribute, data, values, setters);
    }

    private MessageRouter.Reply instanceServices(int service, Long attribute, CipData data,
            Map<Integer, CipData> values, Map<Integer, Setter> setters) {
        switch (service) {
            case GET_ATTRIBUTES_ALL -> {
                Octets.Writer w = new Octets.Writer();
                values.values().forEach(w::data);
                return ok(service, w.toData());
            }
            case GET_ATTRIBUTE_SINGLE -> {
                return ok(service, value(values, attribute));
            }
            case GET_ATTRIBUTE_LIST -> {
                return attributeList(data, values);
            }
            case SET_ATTRIBUTE_SINGLE -> {
                value(values, attribute);
                Setter setter = setters.get(attribute.intValue());
                if (setter == null) {
                    throw new Refusal(Refusal.NOT_SETTABLE);
                }
                setter.set(data);
                return ok(service, CipData.empty());
            }
            default -> throw new Refusal(Refusal.SERVICE_NOT_SUPPORTED);
        }
    }

    private static CipData value(Map<Integer, CipData> values, Long attribute) {
        CipData v = attribute == null ? null : values.get(attribute.intValue());
        if (v == null) {
            throw new Refusal(Refusal.ATTRIBUTE_NOT_SUPPORTED);
        }
        return v;
    }

    private static MessageRouter.Reply attributeList(CipData data, Map<Integer, CipData> values) {
        Octets.Reader r = Octets.Reader.of(data);
        int count = r.u16();
        if (count > 64) {
            throw new Refusal(Refusal.TOO_MUCH_DATA);
        }
        Octets.Writer w = new Octets.Writer().u16(count);
        boolean failed = false;
        for (int i = 0; i < count; i++) {
            int id = r.u16();
            CipData v = values.get(id);
            w.u16(id).u16(v == null ? Refusal.ATTRIBUTE_NOT_SUPPORTED : 0);
            if (v == null) {
                failed = true;
            } else {
                w.data(v);
            }
        }
        return new MessageRouter.Reply(GET_ATTRIBUTE_LIST,
                failed ? CipStatus.of(Refusal.ATTRIBUTE_LIST_ERROR) : CipStatus.SUCCESS, w.toData());
    }

    private static CipData u16(int v) {
        return new Octets.Writer().u16(v).toData();
    }

    private static CipData u32(long v) {
        return new Octets.Writer().u32(v).toData();
    }

    // ---- objects

    private MessageRouter.Reply identity(int service, long instance, Long attribute, CipData data, Caller caller) {
        if (instance == 0) {
            // Class attribute 1: revision of the object.
            return instanceServices(service, attribute, data, Map.of(1, u16(1)), Map.of());
        }
        if (instance != 1) {
            throw new Refusal(Refusal.PATH_UNKNOWN);
        }
        if (service == RESET) {
            return reset(data, caller);
        }
        DeviceIdentity id = context.config().device().identity();
        Map<Integer, CipData> values = new LinkedHashMap<>();
        values.put(1, u16(id.vendorId()));
        values.put(2, u16(id.deviceType()));
        values.put(3, u16(id.productCode()));
        values.put(4, new Octets.Writer().u8(id.revisionMajor()).u8(id.revisionMinor()).toData());
        values.put(5, u16(id.status()));
        values.put(6, u32(id.serialNumber()));
        values.put(7, new Octets.Writer().u8(id.productName().length()).latin1(id.productName()).toData());
        return instanceServices(service, attribute, data, values, Map.of());
    }

    private MessageRouter.Reply reset(CipData data, Caller caller) {
        if (!context.config().policy().allowsReset()) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_REFUSED, caller.address(),
                    "reset refused; WritePolicy.Builder.allowReset() allows it");
            throw new Refusal(Refusal.PRIVILEGE_VIOLATION);
        }
        if (data.length() > 1 || data.length() == 1 && data.unsigned(0, 1) != 0) {
            throw new Refusal(Refusal.INVALID_PARAMETER_VALUE);
        }
        context.callApplication(context.config().actions().onReset());
        return ok(RESET, CipData.empty());
    }

    /** The reply to one service of a Multiple Service Packet. */
    private CipData embedded(CipData request, Caller caller) {
        // The services before this one already ran: a malformed one gets its own error, like any other failure.
        int service = request.length() == 0 ? 0 : (int) request.unsigned(0, 1);
        MessageRouter.Reply reply;
        try {
            if (service == MultipleService.SERVICE || (service & MessageRouter.REPLY_BIT) != 0) {
                throw new Refusal(Refusal.SERVICE_NOT_SUPPORTED);
            }
            if (request.length() >= 2 && 2 + 2 * request.unsigned(1, 1) > request.length()) {
                malformed(caller, "request path longer than the request");
                throw new Refusal(Refusal.PATH_SIZE_INVALID);
            }
            MessageRouter.Request parsed = MessageRouter.parseRequest(request);
            reply = route(service, path(parsed.path(), caller), parsed.data(), caller, 2);
        } catch (Refusal e) {
            reply = new MessageRouter.Reply(service, e.status(), e.data());
        } catch (MalformedMessageException e) {
            malformed(caller, "request data too short");
            reply = new MessageRouter.Reply(service, CipStatus.of(Refusal.NOT_ENOUGH_DATA), CipData.empty());
        }
        return MessageRouter.reply(reply);
    }

    private MessageRouter.Reply router(int service, long instance, CipData data, Caller caller, int depth) {
        if (instance != 1) {
            throw new Refusal(Refusal.PATH_UNKNOWN);
        }
        if (service != MultipleService.SERVICE || depth > 1) {
            throw new Refusal(Refusal.SERVICE_NOT_SUPPORTED);
        }
        List<CipData> requests = MultipleService.decode(data);
        List<CipData> replies = new ArrayList<>(requests.size());
        int room = caller.replyRoom() - 6 - 2 * requests.size();
        boolean failed = false;
        List<CipData> done = caller.gate().done();
        for (int i = 0; i < requests.size(); i++) {
            if (i == done.size()) {
                // Room for an error of each service that follows, so that a large read does not take their answers.
                int others = ERROR_REPLY * (requests.size() - i - 1);
                done.add(embedded(requests.get(i), caller.withRoom(room - others)));
            }
            CipData octets = done.get(i);
            room -= octets.length();
            if (room < 0) {
                // The services already ran; only the answer is too large.
                throw new Refusal(Refusal.REPLY_TOO_LARGE);
            }
            failed |= octets.unsigned(2, 1) != 0;
            replies.add(octets);
        }
        return new MessageRouter.Reply(service,
                failed ? CipStatus.of(Refusal.EMBEDDED_ERROR) : CipStatus.SUCCESS, MultipleService.encode(replies));
    }

    private MessageRouter.Reply assembly(int service, long instance, Long attribute, CipData data, Caller caller) {
        AssemblyObject a = context.config().assemblies().get((int) Math.min(instance, 0x10000));
        if (a == null) {
            throw new Refusal(Refusal.PATH_UNKNOWN);
        }
        Map<Integer, CipData> values = new LinkedHashMap<>();
        values.put(3, a.data());
        values.put(4, u16(a.size()));
        Setter setter = value -> {
            if (!context.config().policy().allowsAssembly(a.instance())) {
                context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_REFUSED, caller.address(),
                        "assembly write refused; WritePolicy.Builder.allowAssembly("
                        + a.instance() + ") allows it");
                throw new Refusal(Refusal.PRIVILEGE_VIOLATION);
            }
            if (value.length() != a.size()) {
                throw new Refusal(value.length() < a.size() ? Refusal.NOT_ENOUGH_DATA : Refusal.TOO_MUCH_DATA);
            }
            caller.gate().check(() -> new WriteRequest.Assembly(caller.peer(), a.instance(), value));
            a.data(value);
            context.callApplication(() -> context.config().actions().onAssemblyWrite().accept(a.instance()));
        };
        return instanceServices(service, attribute, data, values, Map.of(3, setter));
    }

    private Map<Integer, CipData> tcpIp() {
        Map<Integer, CipData> values = new LinkedHashMap<>();
        // Configured, no configuration protocol offered, address set by the host.
        values.put(1, u32(1));
        values.put(2, u32(0));
        values.put(3, u32(0));
        values.put(13, u16((int) Math.min(0xFFFF, context.config().limits().idleTimeout().toSeconds())));
        return values;
    }

    private Map<Integer, CipData> ethernetLink() {
        NetworkInterface n = context.config().device().networkInterface();
        Map<Integer, CipData> values = new LinkedHashMap<>();
        values.put(1, u32(n.speedMbps()));
        values.put(2, u32(n.flags()));
        values.put(3, n.macAddress());
        return values;
    }

    private MessageRouter.Reply connectionManager(int service, long instance, CipData data, Caller caller,
            int depth) {
        if (instance != 1) {
            throw new Refusal(Refusal.PATH_UNKNOWN);
        }
        return switch (service) {
            case ConnectionManager.FORWARD_OPEN -> open(service, data, false, caller);
            case ConnectionManager.LARGE_FORWARD_OPEN -> open(service, data, true, caller);
            case ConnectionManager.FORWARD_CLOSE -> close(service, data, caller);
            case ConnectionManager.UNCONNECTED_SEND -> routed(data, caller, depth);
            default -> throw new Refusal(Refusal.SERVICE_NOT_SUPPORTED);
        };
    }

    private MessageRouter.Reply open(int service, CipData data, boolean large, Caller caller) {
        ConnectionManager.ForwardOpen request = ConnectionManager.decodeForwardOpen(data, large);
        try {
            ConnectionManager.Opened opened = request.transportClass() == 1 && io != null
                    ? io.open(caller, request, connections::has) : connections.open(caller, request);
            return ok(service, ConnectionManager.encode(opened));
        } catch (Refusal e) {
            throw new Refusal(e.status(), ConnectionManager.failure(request.triad()));
        }
    }

    private MessageRouter.Reply close(int service, CipData data, Caller caller) {
        ConnectionManager.Triad triad = ConnectionManager.decodeForwardClose(data);
        try {
            if (io != null && io.has(triad)) {
                io.close(caller, triad);
            } else {
                connections.close(caller, triad);
            }
        } catch (Refusal e) {
            throw new Refusal(e.status(), ConnectionManager.failure(triad));
        }
        return ok(service, ConnectionManager.forwardCloseReply(triad));
    }

    /** Unconnected_Send: this device is the end of the route, or the request fails. */
    private MessageRouter.Reply routed(CipData data, Caller caller, int depth) {
        if (depth > 0) {
            throw new Refusal(Refusal.SERVICE_NOT_SUPPORTED);
        }
        ConnectionManager.Routed r = ConnectionManager.decodeUnconnectedSend(data);
        byte[] route = r.routePath().bytes();
        if (route.length != 0 && !(route.length == 2 && route[0] == 1
                && (route[1] & 0xFF) == context.config().device().slot())) {
            throw Refusal.connectionFailure(ConnectionManager.LINK_NOT_AVAILABLE);
        }
        MessageRouter.Request inner = MessageRouter.parseRequest(r.request());
        if ((inner.service() & MessageRouter.REPLY_BIT) != 0) {
            drop(caller, "embedded request with the reply bit set");
            return null;
        }
        try {
            return route(inner.service(), path(inner.path(), caller), inner.data(), caller, 1);
        } catch (Refusal e) {
            return new MessageRouter.Reply(inner.service(), e.status(), e.data());
        }
    }
}
