package app.scanpost;

import java.io.IOException;

/** Only app-authored messages may be shown or stored with a queued PDF. */
final class ScanError extends IOException {
    ScanError(String message) { super(message); }

    static String describe(Exception error, String fallback) {
        return error instanceof ScanError ? error.getMessage() : fallback;
    }
}
