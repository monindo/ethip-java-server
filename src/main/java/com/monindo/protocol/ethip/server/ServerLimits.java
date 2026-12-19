package com.monindo.protocol.ethip.server;

import java.time.Duration;
import java.util.Objects;

/**
 * The bounds of one server. A peer that reaches a bound gets a refusal; the server never grows without limit. Each
 * refusal gives a diagnostic event that names the bound. Every value must be positive. The defaults suit a device
 * that a few clients use; {@link #defaults()} gives them.
 * {@snippet class=JavadocSnippetsTest region=configure}
 *
 * @param sessions                     TCP sessions in total, default 64
 * @param sessionsPerPeer              TCP sessions of one peer address, default 8
 * @param class3Connections            class 3 connections in total, default 32
 * @param requestsInFlightPerSession   requests of one session not yet answered, default 1
 * @param requestsInFlight             requests not yet answered, all sessions, default 128
 * @param encapsulationDataOctets      largest data part of a message that the server accepts, default 8192, at most
 *                                     {@link #MAX_ENCAPSULATION_DATA_OCTETS}
 * @param udpIdentityRepliesPerSecond  ListIdentity replies sent over UDP each second, all peers, default 20
 * @param udpIdentityRepliesPerPeer    ListIdentity replies sent over UDP each second to one peer address, default 5
 * @param idleTimeout                  time after which a silent session is closed, default 120 s
 * @param partialMessageTimeout        time to finish a message that has started, default 10 s
 * @param ioConnections                I/O connections (class 1) in total, default 16
 * @param minimumRpi                   shortest packet interval that an I/O connection may ask for, default 5 ms
 * @param ioDataOctets                 largest assembly that an I/O connection carries, default 1400; above 1 400 a
 *                                     datagram is fragmented on an Ethernet network
 */
public record ServerLimits(int sessions, int sessionsPerPeer, int class3Connections, int requestsInFlightPerSession,
        int requestsInFlight, int encapsulationDataOctets, int udpIdentityRepliesPerSecond,
        int udpIdentityRepliesPerPeer, Duration idleTimeout, Duration partialMessageTimeout, int ioConnections,
        Duration minimumRpi, int ioDataOctets) {

    /** Largest data part that fits an encapsulation message with its 24-octet header in 65535 octets. */
    public static final int MAX_ENCAPSULATION_DATA_OCTETS = 65_511;

    /**
     * Checks that every bound is positive and consistent.
     *
     * @throws IllegalArgumentException if a bound is 0 or negative, or if {@code encapsulationDataOctets} is above
     *                                  {@link #MAX_ENCAPSULATION_DATA_OCTETS}
     * @throws NullPointerException     if a duration is {@code null}
     */
    public ServerLimits {
        positive(sessions, "sessions");
        positive(sessionsPerPeer, "sessionsPerPeer");
        positive(class3Connections, "class3Connections");
        positive(requestsInFlightPerSession, "requestsInFlightPerSession");
        positive(requestsInFlight, "requestsInFlight");
        positive(encapsulationDataOctets, "encapsulationDataOctets");
        positive(udpIdentityRepliesPerSecond, "udpIdentityRepliesPerSecond");
        positive(udpIdentityRepliesPerPeer, "udpIdentityRepliesPerPeer");
        positive(idleTimeout, "idleTimeout");
        positive(partialMessageTimeout, "partialMessageTimeout");
        positive(ioConnections, "ioConnections");
        positive(minimumRpi, "minimumRpi");
        positive(ioDataOctets, "ioDataOctets");
        if (encapsulationDataOctets > MAX_ENCAPSULATION_DATA_OCTETS) {
            throw new IllegalArgumentException("encapsulationDataOctets must be at most "
                    + MAX_ENCAPSULATION_DATA_OCTETS);
        }
    }

    /**
     * Returns the default bounds.
     *
     * @return the defaults
     */
    public static ServerLimits defaults() {
        return new ServerLimits(64, 8, 32, 1, 128, 8_192, 20, 5, Duration.ofSeconds(120), Duration.ofSeconds(10),
                16, Duration.ofMillis(5), 1_400);
    }

    private static void positive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static void positive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
