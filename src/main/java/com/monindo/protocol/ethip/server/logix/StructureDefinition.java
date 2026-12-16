package com.monindo.protocol.ethip.server.logix;

import com.monindo.protocol.ethip.CipType;
import java.util.List;
import java.util.Objects;

/**
 * The definition of a structure type. Members and padding follow the offsets that the application gives.
 *
 * @param templateId template instance id, 0x100 to 0xFFF
 * @param name       type name
 * @param handle     structure handle that read replies carry
 * @param size       size of one structure in octets, a multiple of 4
 * @param members    members in order
 */
public record StructureDefinition(int templateId, String name, int handle, int size, List<StructureMember> members) {

    /** The built-in string: a DINT length and 82 characters. */
    public static final StructureDefinition STRING = new StructureDefinition(0x0FCE, "STRING", 0x0FCE, 88, List.of(
            StructureMember.atomic("LEN", CipType.DINT, 0), StructureMember.array("DATA", CipType.SINT, 82, 4)));

    /** Checks the fields and that every member is inside the structure. */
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
