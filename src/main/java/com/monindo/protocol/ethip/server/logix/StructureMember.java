package com.monindo.protocol.ethip.server.logix;

import com.monindo.protocol.ethip.CipType;
import java.util.Objects;

/**
 * One member of a structure. Use the factories: {@link #atomic atomic}, {@link #array array}, {@link #bool bool}
 * and {@link #structure structure}.
 *
 * @param name      member name, 1 to 40 characters
 * @param type      symbol type word: the type code, bit 13 for an array, bit 15 and the template id for a structure
 * @param info      array size of an array, bit number of a BOOL, else 0; 0 to 0xFFFF
 * @param offset    offset in the structure, in octets
 * @param structure definition of a structure member, or {@code null}
 */
public record StructureMember(String name, int type, int info, int offset, StructureDefinition structure) {

    /**
     * Checks the fields.
     *
     * @throws IllegalArgumentException if {@code name}, {@code info} or {@code offset} is out of range
     * @throws NullPointerException     if {@code name} is {@code null}
     */
    public StructureMember {
        Objects.requireNonNull(name, "name");
        if (name.isEmpty() || name.length() > 40 || offset < 0 || info < 0 || info > 0xFFFF) {
            throw new IllegalArgumentException("invalid member " + name);
        }
    }

    /**
     * A single atomic value. Use {@link #bool bool} for a BOOL.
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
     * A BOOL: one bit of an octet of the structure. Up to 8 BOOL members can share one octet.
     *
     * <p>A read of the member answers the type code {@code 0x0nC1}, where n is the bit number, and one octet: 0 or
     * 1. For example, bit 3 answers {@code 0x03C1}. A write gives the same type code or {@code 0x00C1}, and one
     * octet: a non-zero value sets the bit.
     *
     * @param name   member name
     * @param bit    bit number, 0 to 7
     * @param offset offset of the octet
     * @return the member
     * @throws IllegalArgumentException if {@code bit} is out of range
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
