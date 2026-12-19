package com.monindo.protocol.ethip.server.logix;

import com.monindo.protocol.ethip.CipType;
import java.util.List;
import java.util.Objects;

/**
 * The definition of a structure type. Members and padding follow the offsets that the application gives: the
 * server does not compute a layout. Clients read the definition through the Template object, and find each member
 * at its offset in the octets of a value.
 * {@snippet class=JavadocSnippetsTest region=structure}
 *
 * @param templateId template instance id, 0x100 to 0xFFF; unique in a {@link TagStore}
 * @param name       type name
 * @param handle     structure handle that read replies carry, 0 to 0xFFFF; a client gives it back when it writes
 * @param size       size of one structure in octets, 4 to 0x8000, a multiple of 4
 * @param members    members in order, 1 to 500
 */
public record StructureDefinition(int templateId, String name, int handle, int size, List<StructureMember> members) {

    /** The built-in string: a DINT length ({@code LEN}) and 82 characters ({@code DATA}), 88 octets. */
    public static final StructureDefinition STRING = new StructureDefinition(0x0FCE, "STRING", 0x0FCE, 88, List.of(
            StructureMember.atomic("LEN", CipType.DINT, 0), StructureMember.array("DATA", CipType.SINT, 82, 4)));

    /**
     * Checks the fields and that every member is inside the structure.
     *
     * @throws IllegalArgumentException if a field is out of range, or if a member ends after {@code size}
     * @throws NullPointerException     if {@code name}, {@code members} or one of its elements is {@code null}
     */
    public StructureDefinition {
        Objects.requireNonNull(name, "name");
        members = List.copyOf(members);
        if (templateId < 0x100 || templateId > 0xFFF || handle < 0 || handle > 0xFFFF || size < 4 || size > 0x8000
                || size % 4 != 0 || members.isEmpty() || members.size() > 500) {
            throw new IllegalArgumentException("invalid structure " + name);
        }
        for (StructureMember m : members) {
            if (m.offset() + octets(m) > size) {
                throw new IllegalArgumentException("member outside the structure: " + m.name());
            }
        }
    }

    private static int octets(StructureMember m) {
        int count = (m.type() & 0x2000) != 0 ? m.info() : 1;
        if (m.structure() != null) {
            return count * m.structure().size();
        }
        return count * CipType.ofCode(m.type() & 0xFF).map(CipType::size).orElseThrow();
    }
}
