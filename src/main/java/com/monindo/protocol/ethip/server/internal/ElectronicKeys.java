package com.monindo.protocol.ethip.server.internal;

import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.server.KeyCheck;
import java.util.List;

/** The electronic key of a connection path, compared with the identity of the server. */
final class ElectronicKeys {

    private static final int KEY_SEGMENT = 0x34;

    private ElectronicKeys() {
    }

    /**
     * Removes the key that starts the application path, after checking it.
     *
     * @param segments the path without its port segment
     * @throws Refusal when the key does not match
     */
    static void take(ServerContext context, Caller caller, List<CipPath.Segment> segments) {
        if (!segments.isEmpty() && segments.get(0) instanceof CipPath.ElectronicKey key) {
            check(context, caller, key);
            segments.remove(0);
        }
    }

    /** The refusal of a path that does not decode: a path with a key names the key. */
    static Refusal unreadable(ServerContext context, Caller caller, CipData path, int otherwise) {
        // The key is the first segment, or it follows the two octets of a backplane port segment.
        boolean keyed = path.length() > 0 && path.unsigned(0, 1) == KEY_SEGMENT
                || path.length() > 2 && path.unsigned(0, 1) == 1 && path.unsigned(2, 1) == KEY_SEGMENT;
        if (!keyed) {
            return new Refusal(ConnectionManager.CONNECTION_FAILURE, otherwise);
        }
        context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_REFUSED, caller.address(),
                "connection refused: unreadable electronic key; only key format 4 is read, no setting accepts "
                        + "another one");
        return new Refusal(ConnectionManager.CONNECTION_FAILURE, ConnectionManager.INVALID_SEGMENT);
    }

    private static void check(ServerContext context, Caller caller, CipPath.ElectronicKey key) {
        DeviceIdentity own = context.config().device().identity();
        KeyCheck rule = context.config().compatibility().keyCheck();
        int status = mismatch(key, own, rule);
        if (status != 0) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_REFUSED, caller.address(),
                    "electronic key: wrong " + field(status) + "; " + remedy(status, key, own) + "; "
                            + describe(key, own));
            throw new Refusal(ConnectionManager.CONNECTION_FAILURE, status);
        }
        if (mismatch(key, own, KeyCheck.STRICT) != 0) {
            context.diagnostics().emit(DiagnosticEvent.Type.SECURITY_UNEXPECTED, caller.address(),
                    "electronic key accepted only by keyCheck(KeyCheck." + rule + "); " + describe(key, own));
        }
    }

    /** The extended status of the first field that does not match, or 0. */
    private static int mismatch(CipPath.ElectronicKey key, DeviceIdentity own, KeyCheck rule) {
        if (rule == KeyCheck.IGNORE) {
            return 0;
        }
        if (differs(key.vendorId(), own.vendorId()) || differs(key.productCode(), own.productCode())) {
            return ConnectionManager.KEY_WRONG_VENDOR_OR_PRODUCT;
        }
        if (differs(key.deviceType(), own.deviceType())) {
            return ConnectionManager.KEY_WRONG_DEVICE_TYPE;
        }
        return rule == KeyCheck.STRICT && wrongRevision(key, own) ? ConnectionManager.KEY_WRONG_REVISION : 0;
    }

    private static boolean wrongRevision(CipPath.ElectronicKey key, DeviceIdentity own) {
        if (key.compatible()) {
            return key.revisionMajor() != own.revisionMajor() || key.revisionMinor() > own.revisionMinor();
        }
        return differs(key.revisionMajor(), own.revisionMajor())
                || differs(key.revisionMinor(), own.revisionMinor());
    }

    private static boolean differs(int asked, int own) {
        return asked != 0 && asked != own;
    }

    private static String field(int status) {
        return switch (status) {
            case ConnectionManager.KEY_WRONG_VENDOR_OR_PRODUCT -> "vendor/product";
            case ConnectionManager.KEY_WRONG_DEVICE_TYPE -> "device type";
            default -> "revision";
        };
    }

    /** Vendor, type, product and revision of both. A diagnostic is cut after 160 characters: keep it short. */
    private static String describe(CipPath.ElectronicKey key, DeviceIdentity own) {
        return "key " + key.vendorId() + "/" + key.deviceType() + "/" + key.productCode() + " "
                + key.revisionMajor() + "." + key.revisionMinor() + (key.compatible() ? "c" : "") + ", device "
                + own.vendorId() + "/" + own.deviceType() + "/" + own.productCode() + " " + own.revisionMajor()
                + "." + own.revisionMinor();
    }

    private static String remedy(int status, CipPath.ElectronicKey key, DeviceIdentity own) {
        if (status == ConnectionManager.KEY_WRONG_REVISION && mismatch(key, own, KeyCheck.ANY_REVISION) == 0) {
            return "keyCheck(KeyCheck.ANY_REVISION) accepts it";
        }
        return "set identity(...) or keyCheck(KeyCheck.IGNORE)";
    }
}
