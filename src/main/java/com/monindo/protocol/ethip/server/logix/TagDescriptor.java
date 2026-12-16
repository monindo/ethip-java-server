package com.monindo.protocol.ethip.server.logix;

/**
 * The description of one tag, as the Symbol object gives it.
 *
 * @param name        tag name; {@code Program:<program>.<tag>} for a program tag
 * @param instanceId  Symbol instance id in the scope of the tag
 * @param symbolType  symbol type word
 * @param elementSize size of one element in octets
 * @param count       number of elements, 1 for a single value
 * @param array       whether the tag is an array
 * @param structure   definition of a structure tag, or {@code null}
 */
public record TagDescriptor(String name, int instanceId, int symbolType, int elementSize, int count, boolean array,
        StructureDefinition structure) {
}
