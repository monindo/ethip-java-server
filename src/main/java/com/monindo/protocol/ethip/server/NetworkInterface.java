package com.monindo.protocol.ethip.server;

import com.monindo.protocol.ethip.CipData;
import java.util.Objects;

/**
 * What the Ethernet Link object reports. The library does not read the host: the application gives the values with
 * {@link EthipServer.Builder#networkInterface(NetworkInterface)}.
 *
 * @param speedMbps  link speed in Mbit/s, 0 to 4294967295
 * @param flags      interface flags, 0 to 0xFFFF_FFFF; bit 0 link active, bit 1 full duplex
 * @param macAddress 6 octets
 */
public record NetworkInterface(long speedMbps, long flags, CipData macAddress) {

    /**
     * Checks the fields.
     *
     * @throws IllegalArgumentException if a number is out of range, or if {@code macAddress} is not 6 octets
     * @throws NullPointerException     if {@code macAddress} is {@code null}
     */
    public NetworkInterface {
        Objects.requireNonNull(macAddress, "macAddress");
        if (speedMbps < 0 || speedMbps > 0xFFFF_FFFFL || flags < 0 || flags > 0xFFFF_FFFFL
                || macAddress.length() != 6) {
            throw new IllegalArgumentException("invalid interface values");
        }
    }

    /**
     * An active full-duplex link of 100 Mbit/s with an all-zero address.
     *
     * @return the default values
     */
    public static NetworkInterface unspecified() {
        return new NetworkInterface(100, 3, CipData.of(new byte[6]));
    }
}
