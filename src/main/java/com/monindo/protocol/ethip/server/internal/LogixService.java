package com.monindo.protocol.ethip.server.internal;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.CipStatus;
import com.monindo.protocol.ethip.CipType;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.codec.TagCodec;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.server.WriteRequest;
import com.monindo.protocol.ethip.server.logix.StructureDefinition;
import com.monindo.protocol.ethip.server.logix.StructureMember;
import com.monindo.protocol.ethip.server.logix.TagDescriptor;
import com.monindo.protocol.ethip.server.logix.TagStore;
import java.util.function.Supplier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The tag, Symbol, Template and change-counter services. */
final class LogixService {

    private static final Set<Integer> SYMBOL_ATTRIBUTES = Set.of(1, 2, 3, 5, 6, 7, 8, 10);
    private static final int BEYOND_THE_TAG = 0x2105;
    private static final int OFFSET_BEYOND = 0x2104;
    private static final int TYPE_MISMATCH = 0x2107;
    private static final String PROGRAM = "Program:";
    /** Symbol type of the entry of a program in the controller list. The system bit marks that it is not a tag. */
    private static final int PROGRAM_TYPE = 0x1068;
    /** Service, reserved, status and status size of a reply. */
    private static final int REPLY_HEADER = 4;

    private final ServerContext context;

    LogixService(ServerContext context) {
        this.context = context;
    }

    /**
     * The octets that a tag path names.
     *
     * @param offset    first octet in the tag
     * @param element   size of one element
     * @param count     elements from there to the end of the array, 1 for a single value
     * @param structure definition of a structure, or {@code null}
     * @param type      type code of an atomic value
     * @param bit       bit of a BOOL member, or -1
     */
    private record Target(String tag, int offset, int element, int count, StructureDefinition structure, int type,
            int bit) {

        /** The type field of a reply. The field of a BOOL member gives the number of its bit in bits 8 to 10. */
        TagCodec.Type wireType() {
            if (structure != null) {
                return TagCodec.Type.structure(structure.handle());
            }
            return new TagCodec.Type(bit > 0 ? type | bit << 8 : type, 0);
        }

        /** Whether a write can carry this type field: the field of a reply, or a BOOL without a bit number. */
        boolean accepts(TagCodec.Type written) {
            return written.equals(wireType()) || bit >= 0 && written.equals(new TagCodec.Type(type, 0));
        }
    }

    private TagStore tags() {
        return context.config().tags().orElseThrow(() -> new Refusal(Refusal.PATH_UNKNOWN));
    }

    // ---- path resolution

    private Target resolve(List<CipPath.Segment> path) {
        TagDescriptor tag;
        String scope = programScope(path);
        int at = scope.isEmpty() ? 0 : 1;
        int next;
        if (at < path.size() && path.get(at) instanceof CipPath.Symbol symbol) {
            String name = scope.isEmpty() ? symbol.name() : scope + "." + symbol.name();
            tag = tags().find(name).orElseThrow(() -> new Refusal(Refusal.PATH_UNKNOWN));
            next = at + 1;
        } else {
            // Symbol instance addressing: class 0x6B, instance, then members and elements. The id is one of the scope.
            if (path.size() < at + 2 || !(path.get(at) instanceof CipPath.Logical c
                    && c.type() == CipPath.LogicalType.CLASS && c.value() == TagCodec.SYMBOL_CLASS)
                    || !(path.get(at + 1) instanceof CipPath.Logical i
                    && i.type() == CipPath.LogicalType.INSTANCE)) {
                throw new Refusal(Refusal.PATH_UNKNOWN);
            }
            tag = tags().tags().stream()
                    .filter(t -> t.instanceId() == i.value() && scopeOf(t.name()).equals(scope)).findFirst()
                    .orElseThrow(() -> new Refusal(Refusal.PATH_UNKNOWN));
            next = at + 2;
        }
        StructureDefinition structure = tag.structure();
        Target target = new Target(tag.name(), 0, tag.elementSize(), tag.count(), structure,
                tag.symbolType() & 0xFF, -1);
        boolean array = tag.array();
        for (CipPath.Segment segment : path.subList(next, path.size())) {
            if (segment instanceof CipPath.Logical l && l.type() == CipPath.LogicalType.MEMBER) {
                if (!array || l.value() >= target.count()) {
                    throw new Refusal(Refusal.PATH_UNKNOWN);
                }
                target = new Target(target.tag(), target.offset() + (int) l.value() * target.element(),
                        target.element(), target.count() - (int) l.value(), target.structure(), target.type(), -1);
                array = false;
            } else if (segment instanceof CipPath.Symbol name && target.structure() != null) {
                StructureMember m = target.structure().members().stream().filter(x -> x.name().equals(name.name()))
                        .findFirst().orElseThrow(() -> new Refusal(Refusal.PATH_UNKNOWN));
                array = (m.type() & 0x2000) != 0;
                int element = m.structure() != null ? m.structure().size()
                        : CipType.ofCode(m.type() & 0xFF).orElseThrow().size();
                boolean bool = (m.type() & 0xFF) == CipType.BOOL.code() && m.structure() == null;
                target = new Target(target.tag(), target.offset() + m.offset(), element, array ? m.info() : 1,
                        m.structure(), m.type() & 0xFF, bool ? m.info() : -1);
            } else {
                throw new Refusal(Refusal.PATH_UNKNOWN);
            }
        }
        return target;
    }

    /** The program that the first segment of a path names, or an empty text for the controller scope. */
    static String programScope(List<CipPath.Segment> path) {
        return !path.isEmpty() && path.get(0) instanceof CipPath.Symbol s && s.name().startsWith(PROGRAM)
                ? s.name() : "";
    }

    private static String scopeOf(String tagName) {
        return tagName.startsWith(PROGRAM) ? tagName.substring(0, tagName.indexOf('.')) : "";
    }

    /** The symbols of one scope in instance id order. The controller scope also lists each program. */
    private List<TagDescriptor> symbolsOf(String scope) {
        List<TagDescriptor> out = new ArrayList<>();
        Set<String> listed = new HashSet<>();
        List<TagDescriptor> all = tags().tags();
        // Read after the tags, so that it holds the program of each of them.
        Map<String, Integer> programs = tags().programs();
        for (TagDescriptor t : all) {
            String own = scopeOf(t.name());
            if (!scope.isEmpty()) {
                if (own.equals(scope)) {
                    out.add(new TagDescriptor(t.name().substring(scope.length() + 1), t.instanceId(), t.symbolType(),
                            t.elementSize(), t.count(), t.array(), t.structure()));
                }
            } else if (own.isEmpty()) {
                out.add(t);
            } else if (listed.add(own)) {
                out.add(new TagDescriptor(own, programs.get(own), PROGRAM_TYPE, 0, 1, false, null));
            }
        }
        return out;
    }

    // ---- tag services

    MessageRouter.Reply tag(int service, List<CipPath.Segment> path, CipData data, Caller caller) {
        Target target = resolve(path);
        Octets.Reader r = Octets.Reader.of(data);
        return switch (service) {
            case TagCodec.READ -> read(service, target, r.u16(), 0, r, caller);
            case TagCodec.READ_FRAGMENTED -> read(service, target, r.u16(), r.u32(), r, caller);
            case TagCodec.WRITE -> write(service, target, r, false, caller);
            case TagCodec.WRITE_FRAGMENTED -> write(service, target, r, true, caller);
            case TagCodec.READ_MODIFY_WRITE -> modify(service, target, r, caller);
            default -> throw new Refusal(Refusal.SERVICE_NOT_SUPPORTED);
        };
    }

    private MessageRouter.Reply read(int service, Target t, int count, long offset, Octets.Reader r, Caller caller) {
        r.end();
        if (count < 1 || count > t.count()) {
            throw new Refusal(Refusal.GENERAL_ERROR, BEYOND_THE_TAG);
        }
        long total = (long) count * t.element();
        if (offset > total) {
            throw new Refusal(Refusal.GENERAL_ERROR, BEYOND_THE_TAG);
        }
        Octets.Writer w = new Octets.Writer();
        t.wireType().write(w);
        int room = caller.replyRoom() - REPLY_HEADER - w.size();
        int length = (int) (total - offset);
        boolean partial = length > room;
        if (partial) {
            // Whole elements for atomic values, whole words for structures.
            int unit = t.structure() == null ? t.element() : 4;
            length = room / unit * unit;
            if (length <= 0) {
                throw new Refusal(Refusal.REPLY_TOO_LARGE);
            }
        }
        if (t.bit() >= 0) {
            w.u8((int) (tags().read(t.tag(), t.offset(), 1).unsigned(0, 1) >>> t.bit()) & 1);
        } else {
            w.data(tags().read(t.tag(), t.offset() + (int) offset, length));
        }
        return new MessageRouter.Reply(service,
                partial ? CipStatus.of(Refusal.PARTIAL_TRANSFER) : CipStatus.SUCCESS, w.toData());
    }

    private void requireWrite(Target t, Caller caller) {
        if (!context.config().policy().allowsTag(t.tag())) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_REFUSED, caller.address(),
                    "write refused: " + t.tag() + "; WritePolicy.Builder.allowTag or allowAllTags allows it");
            throw new Refusal(Refusal.PRIVILEGE_VIOLATION);
        }
    }

    private MessageRouter.Reply write(int service, Target t, Octets.Reader r, boolean fragmented,
            Caller caller) {
        TagCodec.Type type = TagCodec.Type.read(r);
        int count = r.u16();
        long offset = fragmented ? r.u32() : 0;
        requireWrite(t, caller);
        if (!t.accepts(type)) {
            throw new Refusal(Refusal.GENERAL_ERROR, TYPE_MISMATCH);
        }
        if (count < 1 || count > t.count()) {
            throw new Refusal(Refusal.GENERAL_ERROR, BEYOND_THE_TAG);
        }
        long total = (long) count * t.element();
        CipData values = r.rest();
        if (!fragmented && values.length() > total) {
            if (context.config().compatibility().ignoreDataAfterTagWrite()) {
                context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_UNEXPECTED, caller.address(),
                        "extra octets after a write of " + t.tag() + " ignored");
                values = CipData.of(Arrays.copyOf(values.bytes(), (int) total));
            } else {
                // The setting comes first: the sink cuts long texts.
                context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_MALFORMED, caller.address(),
                        "write refused, extra octets; EthipServer.Builder.ignoreDataAfterTagWrite(true) accepts: "
                                + t.tag());
            }
        }
        if (offset >= total) {
            throw new Refusal(Refusal.GENERAL_ERROR, OFFSET_BEYOND);
        }
        if (offset + values.length() > total) {
            throw fragmented ? new Refusal(Refusal.GENERAL_ERROR, BEYOND_THE_TAG)
                    : new Refusal(Refusal.TOO_MUCH_DATA);
        }
        if (values.length() == 0 || !fragmented && values.length() < total) {
            throw new Refusal(Refusal.NOT_ENOUGH_DATA);
        }
        if (t.bit() >= 0) {
            int mask = 1 << t.bit();
            boolean on = values.unsigned(0, 1) != 0;
            CipData set = CipData.of(new byte[] {(byte) (on ? mask : 0)});
            CipData keep = CipData.of(new byte[] {(byte) (on ? 0xFF : ~mask)});
            decide(caller, t, t.offset(), () -> result(t, set, keep));
            tags().modify(t.tag(), t.offset(), set, keep);
        } else {
            int at = t.offset() + (int) offset;
            CipData stored = values;
            decide(caller, t, at, () -> stored);
            tags().write(t.tag(), at, stored);
        }
        changed(t.tag());
        return new MessageRouter.Reply(service, CipStatus.SUCCESS, CipData.empty());
    }

    private MessageRouter.Reply modify(int service, Target t, Octets.Reader r, Caller caller) {
        int size = r.u16();
        requireWrite(t, caller);
        boolean valid = size == 1 || size == 2 || size == 4 || size == 8 || size == 12;
        if (!valid || size > t.element() || t.structure() != null || t.bit() >= 0
                || t.type() == CipType.REAL.code() || t.type() == CipType.LREAL.code()) {
            throw new Refusal(Refusal.INVALID_PARAMETER_VALUE);
        }
        CipData set = r.data(size);
        CipData keep = r.data(size);
        r.end();
        decide(caller, t, t.offset(), () -> result(t, set, keep));
        tags().modify(t.tag(), t.offset(), set, keep);
        changed(t.tag());
        return new MessageRouter.Reply(service, CipStatus.SUCCESS, CipData.empty());
    }

    private static void decide(Caller caller, Target t, int offset, Supplier<CipData> data) {
        caller.gate().check(() -> new WriteRequest.Tag(caller.peer(), t.tag(), offset, data.get()));
    }

    /** The octets that a masked write gives: the set bits added, then the bits outside the keep mask cleared. */
    private CipData result(Target t, CipData set, CipData keep) {
        byte[] out = tags().read(t.tag(), t.offset(), set.length()).bytes();
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) ((out[i] | set.unsigned(i, 1)) & keep.unsigned(i, 1));
        }
        return CipData.of(out);
    }

    private void changed(String tag) {
        context.callApplication(() -> context.config().actions().onTagWrite().accept(tag));
    }

    // ---- Symbol object

    MessageRouter.Reply symbols(String scope, long start, CipData data, Caller caller) {
        List<TagDescriptor> symbols = symbolsOf(scope);
        if (!scope.isEmpty() && symbols.isEmpty()) {
            throw new Refusal(Refusal.PATH_UNKNOWN);
        }
        Octets.Reader r = Octets.Reader.of(data);
        int count = r.u16();
        if (count > 16) {
            throw new Refusal(Refusal.TOO_MUCH_DATA);
        }
        int[] attributes = new int[count];
        for (int i = 0; i < count; i++) {
            attributes[i] = r.u16();
            if (!SYMBOL_ATTRIBUTES.contains(attributes[i])) {
                throw new Refusal(Refusal.ATTRIBUTE_NOT_SUPPORTED);
            }
        }
        Octets.Writer all = new Octets.Writer();
        boolean more = false;
        for (TagDescriptor t : symbols) {
            if (t.instanceId() < start) {
                continue;
            }
            Octets.Writer w = new Octets.Writer().u32(t.instanceId());
            for (int a : attributes) {
                switch (a) {
                    case 1 -> w.u16(t.name().length()).latin1(t.name());
                    case 2 -> w.u16(t.symbolType());
                    case 7 -> w.u16(t.elementSize());
                    case 8 -> w.u32(t.array() ? t.count() : 0).u32(0).u32(0);
                    // External access: 0, as the tag list of a controller gives for a tag that it serves.
                    case 10 -> w.u8(0);
                    // Addresses (3, 5) and software control (6) of a controller: this server has none.
                    default -> w.u32(0);
                }
            }
            if (REPLY_HEADER + all.size() + w.size() > caller.replyRoom()) {
                more = true;
                break;
            }
            all.bytes(w.toBytes());
        }
        if (more && all.size() == 0) {
            throw new Refusal(Refusal.REPLY_TOO_LARGE);
        }
        return new MessageRouter.Reply(TagCodec.INSTANCE_LIST,
                more ? CipStatus.of(Refusal.PARTIAL_TRANSFER) : CipStatus.SUCCESS, all.toData());
    }

    // ---- Template object

    private StructureDefinition template(long instance) {
        return tags().structure((int) Math.min(instance, 0x10000))
                .orElseThrow(() -> new Refusal(Refusal.PATH_UNKNOWN));
    }

    /** The definition padded to the size that the definition-size attribute announces. */
    private static byte[] definition(StructureDefinition s) {
        Octets.Writer w = new Octets.Writer();
        for (StructureMember m : s.members()) {
            w.u16(m.info()).u16(m.type()).u32(m.offset());
        }
        w.latin1(s.name()).latin1(";n").u8(0);
        for (StructureMember m : s.members()) {
            w.latin1(m.name()).u8(0);
        }
        int words = (w.size() + 23 + 3) / 4;
        return w.zeros(words * 4 - 23 - w.size()).toBytes();
    }

    MessageRouter.Reply templateAttributes(long instance, CipData data) {
        StructureDefinition s = template(instance);
        Octets.Reader r = Octets.Reader.of(data);
        int count = r.u16();
        if (count > 16) {
            throw new Refusal(Refusal.TOO_MUCH_DATA);
        }
        Octets.Writer w = new Octets.Writer().u16(count);
        boolean failed = false;
        for (int i = 0; i < count; i++) {
            int id = r.u16();
            w.u16(id);
            switch (id) {
                case 1 -> w.u16(0).u16(s.handle());
                case 2 -> w.u16(0).u16(s.members().size());
                case 4 -> w.u16(0).u32((definition(s).length + 23) / 4);
                case 5 -> w.u16(0).u32(s.size());
                default -> {
                    w.u16(Refusal.ATTRIBUTE_NOT_SUPPORTED);
                    failed = true;
                }
            }
        }
        return new MessageRouter.Reply(0x03,
                failed ? CipStatus.of(Refusal.ATTRIBUTE_LIST_ERROR) : CipStatus.SUCCESS, w.toData());
    }

    MessageRouter.Reply readTemplate(long instance, CipData data, Caller caller) {
        byte[] definition = definition(template(instance));
        Octets.Reader r = Octets.Reader.of(data);
        long offset = r.u32();
        int wanted = r.u16();
        r.end();
        if (offset > definition.length) {
            throw new Refusal(Refusal.GENERAL_ERROR, BEYOND_THE_TAG);
        }
        int available = Math.min(wanted, definition.length - (int) offset);
        int length = Math.max(0, Math.min(available, caller.replyRoom() - REPLY_HEADER));
        CipData part = CipData.of(java.util.Arrays.copyOfRange(definition, (int) offset, (int) offset + length));
        return new MessageRouter.Reply(TagCodec.READ,
                length < available ? CipStatus.of(Refusal.PARTIAL_TRANSFER) : CipStatus.SUCCESS, part);
    }

    // ---- change counters

    MessageRouter.Reply changeCounters(CipData data) {
        int revision = tags().revision();
        Octets.Reader r = Octets.Reader.of(data);
        int count = r.u16();
        if (count > 16) {
            throw new Refusal(Refusal.TOO_MUCH_DATA);
        }
        Octets.Writer w = new Octets.Writer().u16(count);
        for (int i = 0; i < count; i++) {
            int id = r.u16();
            w.u16(id);
            switch (id) {
                case 1, 2 -> w.u16(0).u16(revision);
                case 3, 4, 10 -> w.u16(0).u32(revision);
                default -> throw new Refusal(Refusal.ATTRIBUTE_NOT_SUPPORTED);
            }
        }
        return new MessageRouter.Reply(0x03, CipStatus.SUCCESS, w.toData());
    }
}
