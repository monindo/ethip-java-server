package com.monindo.protocol.ethip.server.internal;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.server.WriteRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * The state of one request that a write handler can hold. A write without an answer stops the request before it
 * changes anything; the request runs again when the answer is there. The services of a Multiple Service Packet that
 * already ran are not run again: their replies are kept here.
 */
final class WriteGate {

    /** The request waits for the answer for this write. */
    static final class Undecided extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private final transient WriteRequest request;

        private Undecided(WriteRequest request) {
            super(null, null, false, false);
            this.request = request;
        }

        WriteRequest request() {
            return request;
        }
    }

    private final boolean active;
    private Boolean answer;
    private boolean counted;
    private final List<CipData> done = new ArrayList<>();

    WriteGate(boolean active) {
        this.active = active;
    }

    /** Lets the write go on, refuses it, or stops the request until {@link #answer(boolean)}. */
    void check(Supplier<WriteRequest> request) {
        if (!active) {
            return;
        }
        if (answer == null) {
            throw new Undecided(request.get());
        }
        boolean accepted = answer;
        answer = null;
        if (!accepted) {
            throw new Refusal(Refusal.PRIVILEGE_VIOLATION);
        }
    }

    void answer(boolean accepted) {
        answer = accepted;
    }

    /** Whether the request was already counted; marks it. */
    boolean countedBefore() {
        boolean before = counted;
        counted = true;
        return before;
    }

    /** The replies of the services of a Multiple Service Packet that already ran. */
    List<CipData> done() {
        return done;
    }
}
