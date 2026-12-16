package com.monindo.protocol.ethip.server.logix;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipType;
import com.monindo.protocol.ethip.TagName;
import com.monindo.protocol.ethip.TagValue;
import com.monindo.protocol.ethip.codec.TagCodec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The tags of a server, held in memory. It is safe for use by many threads: the application reads and changes
 * values while the server answers clients. What clients may write is decided by the write policy of the server, not
 * here.
 *
 * <p>A tag is in the controller scope, or in the scope of one program. The name of a program tag is
 * {@code Program:<program>.<tag>}, for example {@code Program:Main.Count}. Give this full name to every method. A
 * program exists when it has at least one tag.
 */
public final class TagStore {

    /** Largest total size of the values. */
    public static final int MAX_OCTETS = 16 << 20;
    /** Largest number of tags. */
    public static final int MAX_TAGS = 10_000;

    private record Entry(TagDescriptor descriptor, byte[] octets) {
    }

    private final Map<String, Entry> tags = new LinkedHashMap<>();
    private final Map<Integer, StructureDefinition> structures = new LinkedHashMap<>();
    /** Number of tags of each program. */
    private final Map<String, Integer> programs = new LinkedHashMap<>();
    /** Controller tags and programs: they share one sequence of instance ids. */
    private int controllerSymbols;
    private int octets;
    private int revision = 1;

    /** Creates an empty store. */
    public TagStore() {
    }

    /**
     * Adds a single atomic tag with value zero.
     *
     * @param name tag name, or {@code Program:<program>.<tag>} for a program tag
     * @param type data type
     */
    public synchronized void define(String name, CipType type) {
        add(name, type.code(), type.size(), 1, false, null);
    }

    /**
     * Adds an array of atomic values. A BOOL array is an array of DWORD.
     *
     * @param name  tag name
     * @param type  element type, not BOOL
     * @param count number of elements
     */
    public synchronized void define(String name, CipType type, int count) {
        if (type == CipType.BOOL) {
            throw new IllegalArgumentException("define a BOOL array as DWORD");
        }
        add(name, type.code() | 0x2000, type.size(), count, true, null);
    }

    /**
     * Adds a structure tag, or an array of structures.
     *
     * @param name      tag name
     * @param structure definition
     * @param count     0 for a single structure, else the number of elements
     */
    public synchronized void define(String name, StructureDefinition structure, int count) {
        register(structure, 0);
        add(name, 0x8000 | structure.templateId() | (count > 0 ? 0x2000 : 0), structure.size(), Math.max(1, count),
                count > 0, structure);
    }

    private void register(StructureDefinition definition, int depth) {
        if (depth > 8) {
            throw new IllegalArgumentException("structures nested too deeply");
        }
        StructureDefinition known = structures.putIfAbsent(definition.templateId(), definition);
        if (known != null && !known.equals(definition)) {
            throw new IllegalArgumentException("two structures with template id " + definition.templateId());
        }
        definition.members().stream().map(StructureMember::structure).filter(Objects::nonNull)
                .forEach(s -> register(s, depth + 1));
    }

    private void add(String name, int symbolType, int elementSize, int count, boolean array,
            StructureDefinition structure) {
        new TagName(name);
        int dot = name.startsWith("Program:") ? name.indexOf('.') : -1;
        String program = dot < 0 ? null : name.substring(0, dot);
        String own = name.substring(dot + 1);
        if (own.indexOf('.') >= 0 || own.indexOf('[') >= 0 || own.indexOf(':') >= 0
                || program != null && program.indexOf('[') >= 0) {
            throw new IllegalArgumentException("not a tag name: " + name);
        }
        long size = (long) elementSize * count;
        if (count < 1 || count > TagValue.MAX_ELEMENTS || size > MAX_OCTETS - octets || tags.size() >= MAX_TAGS) {
            throw new IllegalArgumentException("tag too large or too many tags: " + name);
        }
        int instance = 1 + (program == null ? controllerSymbols : programs.getOrDefault(program, 0));
        TagDescriptor d = new TagDescriptor(name, instance, symbolType, elementSize, count, array, structure);
        if (tags.putIfAbsent(name, new Entry(d, new byte[(int) size])) != null) {
            throw new IllegalArgumentException("tag defined twice: " + name);
        }
        if (program == null || !programs.containsKey(program)) {
            // A controller tag, or the entry of a new program in the controller scope.
            controllerSymbols++;
        }
        if (program != null) {
            programs.put(program, instance);
        }
        octets += (int) size;
        revision++;
    }

    /**
     * Sets the value of a tag from its first element.
     *
     * @param name  tag name
     * @param value values of the tag type
     */
    public synchronized void set(String name, TagValue value) {
        Entry e = entry(name);
        TagCodec.Type type = TagCodec.typeOf(value);
        TagCodec.Type expected = typeOf(e.descriptor());
        if (!type.equals(expected)) {
            throw new IllegalArgumentException("type of " + name + " differs");
        }
        write(name, 0, TagCodec.encodeValues(value));
    }

    /**
     * Returns the whole value of a tag.
     *
     * @param name tag name
     * @return the values; a structure tag gives one value with the octets of all elements
     */
    public synchronized TagValue get(String name) {
        Entry e = entry(name);
        return TagCodec.decodeValues(typeOf(e.descriptor()), CipData.of(e.octets()));
    }

    private static TagCodec.Type typeOf(TagDescriptor d) {
        return d.structure() == null ? new TagCodec.Type(d.symbolType() & 0xFF, 0)
                : TagCodec.Type.structure(d.structure().handle());
    }

    /**
     * Returns octets of a tag.
     *
     * @param name   tag name
     * @param offset first octet
     * @param length number of octets
     * @return the octets
     */
    public synchronized CipData read(String name, int offset, int length) {
        Entry e = entry(name);
        Objects.checkFromIndexSize(offset, length, e.octets().length);
        return CipData.of(Arrays.copyOfRange(e.octets(), offset, offset + length));
    }

    /**
     * Replaces octets of a tag.
     *
     * @param name   tag name
     * @param offset first octet
     * @param data   new octets
     */
    public synchronized void write(String name, int offset, CipData data) {
        Entry e = entry(name);
        Objects.checkFromIndexSize(offset, data.length(), e.octets().length);
        System.arraycopy(data.bytes(), 0, e.octets(), offset, data.length());
    }

    /**
     * Sets bits, then clears bits, as one operation.
     *
     * @param name   tag name
     * @param offset first octet
     * @param set    bits to set
     * @param keep   bits to keep, same length as {@code set}
     */
    public synchronized void modify(String name, int offset, CipData set, CipData keep) {
        Entry e = entry(name);
        Objects.checkFromIndexSize(offset, set.length(), e.octets().length);
        byte[] or = set.bytes();
        byte[] and = keep.bytes();
        for (int i = 0; i < or.length; i++) {
            e.octets()[offset + i] = (byte) ((e.octets()[offset + i] | or[i]) & and[i]);
        }
    }

    /**
     * Returns the description of one tag.
     *
     * @param name tag name
     * @return the description, or empty when there is no such tag
     */
    public synchronized Optional<TagDescriptor> find(String name) {
        return Optional.ofNullable(tags.get(name)).map(Entry::descriptor);
    }

    /**
     * Returns the description of every tag, in the order of definition. The instance ids of a program tag belong
     * to its program: two tags of different scopes can have the same id.
     *
     * @return the tags
     */
    public synchronized List<TagDescriptor> tags() {
        List<TagDescriptor> out = new ArrayList<>(tags.size());
        tags.values().forEach(e -> out.add(e.descriptor()));
        return out;
    }

    /**
     * Returns a structure definition.
     *
     * @param templateId template id
     * @return the definition, or empty when there is none
     */
    public synchronized Optional<StructureDefinition> structure(int templateId) {
        return Optional.ofNullable(structures.get(templateId));
    }

    /**
     * Returns a number that changes when tags are added.
     *
     * @return the revision
     */
    public synchronized int revision() {
        return revision;
    }

    private Entry entry(String name) {
        Entry e = tags.get(name);
        if (e == null) {
            throw new IllegalArgumentException("no tag " + name);
        }
        return e;
    }
}
