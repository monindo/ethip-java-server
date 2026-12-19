package com.monindo.protocol.ethip.server;

import com.monindo.protocol.ethip.CipData;
import java.util.Objects;

/**
 * One instance of the Assembly object: a block of data that the application and clients share. Add it to the
 * server with {@link EthipServer.Builder#assembly(AssemblyObject)}, and keep the reference to read and change the
 * data.
 *
 * <p>Clients read the data with Get_Attribute_Single (attribute 3) and receive it in I/O datagrams. They write it
 * only when the {@link WritePolicy} allows the instance. It is safe for use by many threads: a reader always gets
 * one whole value, never a mix of two writes.
 */
public final class AssemblyObject {

    /** Largest assembly size, in octets. An I/O connection carries at most {@link ServerLimits#ioDataOctets()}. */
    public static final int MAX_SIZE = 4_000;

    private final int instance;
    private final int size;
    private CipData data;

    /**
     * Creates an assembly filled with zeros.
     *
     * @param instance instance id, 1 to 0xFFFF; the id that clients name, for example 100 or 150
     * @param size     size in octets, 0 to {@link #MAX_SIZE}
     * @throws IllegalArgumentException if {@code instance} or {@code size} is out of range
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
     * Returns the data: the last value that the application or a client gave.
     *
     * @return the current value, a copy
     */
    public synchronized CipData data() {
        return data;
    }

    /**
     * Replaces the data. Clients see it at their next request; an I/O connection sends it in its next datagram.
     *
     * @param value new value with the size of the assembly
     * @throws IllegalArgumentException if the length of {@code value} is not the size
     * @throws NullPointerException     if {@code value} is {@code null}
     */
    public synchronized void data(CipData value) {
        Objects.requireNonNull(value, "value");
        if (value.length() != size) {
            throw new IllegalArgumentException("assembly " + instance + " holds " + size + " octets");
        }
        this.data = value;
    }
}
