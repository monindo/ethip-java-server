package com.monindo.protocol.ethip.server.logix;

/**
 * The description of one tag, as the Symbol object gives it. {@link TagStore#find(String)} and
 * {@link TagStore#tags()} give it; the store makes it when the application defines the tag.
 *
 * @param name        tag name; {@code Program:<program>.<tag>} for a program tag
 * @param instanceId  Symbol instance id in the scope of the tag; clients can name the tag by this id
 * @param symbolType  symbol type word: the type code, bit 13 for an array, bit 15 and the template id for a
 *                    structure
 * @param elementSize size of one element in octets
 * @param count       number of elements, 1 for a single value
 * @param array       whether the tag is an array
 * @param structure   definition of a structure tag, or {@code null}
 */
public record TagDescriptor(String name, int instanceId, int symbolType, int elementSize, int count, boolean array,
        StructureDefinition structure) {
}
