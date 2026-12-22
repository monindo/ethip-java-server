package com.monindo.protocol.ethip.server.internal;

import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipStatus;
import java.io.Serial;

/** Ends the handling of a request with an error status. */
final class Refusal extends RuntimeException {

    static final int INVALID_PARAMETER_VALUE = 0x03;
    static final int PATH_SEGMENT_ERROR = 0x04;
    static final int PATH_UNKNOWN = 0x05;
    static final int PARTIAL_TRANSFER = 0x06;
    static final int SERVICE_NOT_SUPPORTED = 0x08;
    static final int ATTRIBUTE_LIST_ERROR = 0x0A;
    static final int NOT_SETTABLE = 0x0E;
    static final int PRIVILEGE_VIOLATION = 0x0F;
    static final int REPLY_TOO_LARGE = 0x11;
    static final int NOT_ENOUGH_DATA = 0x13;
    static final int ATTRIBUTE_NOT_SUPPORTED = 0x14;
    static final int TOO_MUCH_DATA = 0x15;
    static final int EMBEDDED_ERROR = 0x1E;
    static final int PATH_SIZE_INVALID = 0x26;
    static final int GENERAL_ERROR = 0xFF;

    @Serial
    private static final long serialVersionUID = 1L;

    private final transient CipStatus status;
    private final transient CipData data;

    Refusal(CipStatus status, CipData data) {
        super("refused", null, false, false);
        this.status = status;
        this.data = data;
    }

    Refusal(int general) {
        this(CipStatus.of(general), CipData.empty());
    }

    Refusal(int general, int extended) {
        this(CipStatus.of(general, extended), CipData.empty());
    }

    CipStatus status() {
        return status;
    }

    CipData data() {
        return data;
    }

    /** A refusal of the Connection Manager with its extended status. */
    static Refusal connectionFailure(int extended) {
        return new Refusal(ConnectionManager.CONNECTION_FAILURE, extended);
    }
}
