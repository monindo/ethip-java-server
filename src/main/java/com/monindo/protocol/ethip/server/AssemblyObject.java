package com.monindo.protocol.ethip.server;

import com.monindo.protocol.ethip.CipData;
import java.util.Objects;

/** One instance of the Assembly object: a block of data that the application and clients share. Thread-safe. */
public final class AssemblyObject {

    /** Largest assembly size. */
    public static final int MAX_SIZE = 4_000;

    private final int instance;
    private final int size;
    private CipData data;

    /**
     * Creates an assembly filled with zeros.
     *
     * @param instance instance id, 1 to 0xFFFF
     * @param size     size in octets
     */
    public AssemblyObject(int instance, int size) {
        if (instance < 1 || instance > 0xFFFF || size < 0 || size > MAX_SIZE) {
            throw new IllegalArgumentException("assembly out of range");
        }
        this.instance = instance;
        this.size = size;
        this.data = CipData.of(new byte[size]);
    }

    /**
     * Returns the instance id.
     *
     * @return the id
     */
    public int instance() {
        return instance;
    }

    /**
     * Returns the size.
     *
     * @return the size in octets
     */
    public int size() {
        return size;
    }

    /**
     * Returns the data.
     *
     * @return the current value
     */
    public synchronized CipData data() {
        return data;
    }

    /**
     * Replaces the data.
     *
     * @param value new value with the size of the assembly
     */
    public synchronized void data(CipData value) {
        Objects.requireNonNull(value, "value");
        if (value.length() != size) {
            throw new IllegalArgumentException("assembly " + instance + " holds " + size + " octets");
        }
        this.data = value;
    }
}
