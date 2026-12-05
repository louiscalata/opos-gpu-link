package os.opos.launcher;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Where answer reports go: the developer's email address, sent through the phone's own email app. */
final class ReportEmail {
    /**
     * The developer's report address. Empty means not set: reports stay on the phone and
     * cannot be sent.
     */
    static final String DEVELOPER_EMAIL = "josephlouiscalata@gmail.com";

    private static final int MAX_ADDRESS_CHARS = 254;

    private ReportEmail() {}

    static boolean isSet(String address) {
        if (address == null || address.isEmpty() || address.length() > MAX_ADDRESS_CHARS) {
            return false;
        }
        int at = address.indexOf('@');
        if (at <= 0 || at != address.lastIndexOf('@') || at == address.length() - 1) return false;
        String domain = address.substring(at + 1);
        if (domain.startsWith(".") || domain.endsWith(".") || !domain.contains(".")) return false;
        for (int i = 0; i < address.length(); i++) {
            char c = address.charAt(i);
            if (c <= ' ' || c >= 0x7f || "<>()[]\\,;:\"?&#%/".indexOf(c) >= 0) return false;
        }
        return true;
    }

    static boolean canSend(int saved, String address) { return saved > 0 && isSet(address); }

    static void writeAttachment(File file, String text) throws IOException {
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    static void clearAttachments(File directory) throws IOException {
        if (!directory.exists()) return;
        File[] files = directory.listFiles();
        if (files == null) throw new IOException("Cannot list report attachments");
        for (File file : files) {
            if (!file.isFile() || !file.delete()) {
                throw new IOException("Cannot delete report attachment");
            }
        }
    }

    /** The mailto URI that limits the share sheet to email apps. */
    static String mailto(String address) {
        if (!isSet(address)) throw new IllegalArgumentException("report email not set");
        return "mailto:" + address;
    }
}
