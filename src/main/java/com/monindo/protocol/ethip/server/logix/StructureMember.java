package com.monindo.protocol.ethip.server.logix;

import com.monindo.protocol.ethip.CipType;
import java.util.Objects;

/**
 * One member of a structure.
 *
 * @param name      member name
 * @param type      symbol type word
 * @param info      array size of an array, bit number of a BOOL, else 0
 * @param offset    offset in the structure, in octets
 * @param structure definition of a structure member, or {@code null}
 */
public record StructureMember(String name, int type, int info, int offset, StructureDefinition structure) {

    /** Checks the fields. */
    public StructureMember {
        Objects.requireNonNull(name, "name");
        if (name.isEmpty() || name.length() > 40 || offset < 0 || info < 0 || info > 0xFFFF) {
            throw new IllegalArgumentException("invalid member " + name);
        }
    }

    /**
     * A single atomic value. Use {@link #bool} for a BOOL.
     *
     * @param name   member name
     * @param type   data type
     * @param offset offset in octets
     * @return the member
     */
    public static StructureMember atomic(String name, CipType type, int offset) {
        return new StructureMember(name, type.code(), 0, offset, null);
    }

    /**
     * An array of atomic values.
     *
     * @param name   member name
     * @param type   element type
     * @param count  number of elements
     * @param offset offset in octets
     * @return the member
     */
    public static StructureMember array(String name, CipType type, int count, int offset) {
        return new StructureMember(name, type.code() | 0x2000, count, offset, null);
    }

    /**
     * A BOOL: one bit of a hidden octet of the structure.
     *
     * @param name   member name
     * @param bit    bit number, 0 to 7
     * @param offset offset of the octet
     * @return the member
     */
    public static StructureMember bool(String name, int bit, int offset) {
        if (bit < 0 || bit > 7) {
            throw new IllegalArgumentException("bit out of range: " + bit);
        }
        return new StructureMember(name, CipType.BOOL.code(), bit, offset, null);
    }

    /**
     * A nested structure or an array of one.
     *
     * @param name      member name
     * @param structure definition
     * @param count     0 for a single structure, else the number of elements
     * @param offset    offset in octets
     * @return the member
     */
    public static StructureMember structure(String name, StructureDefinition structure, int count, int offset) {
        int word = 0x8000 | structure.templateId() | (count > 0 ? 0x2000 : 0);
        return new StructureMember(name, word, count, offset, structure);
    }
}
