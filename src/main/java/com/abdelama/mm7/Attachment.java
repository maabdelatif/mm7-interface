package com.abdelama.mm7;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * A media object (image, audio, video, …) to include in an MMS.
 *
 * @param name        file name, sent as the part's {@code Content-Location}
 * @param contentType MIME type, for example {@code image/jpeg}
 * @param data        the raw bytes
 */
public record Attachment(String name, String contentType, byte[] data) {

    private static final Map<String, String> TYPES_BY_EXTENSION = Map.ofEntries(
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("png", "image/png"),
            Map.entry("bmp", "image/bmp"),
            Map.entry("wbmp", "image/vnd.wap.wbmp"),
            Map.entry("mp3", "audio/mpeg"),
            Map.entry("amr", "audio/amr"),
            Map.entry("aac", "audio/aac"),
            Map.entry("mid", "audio/midi"),
            Map.entry("midi", "audio/midi"),
            Map.entry("wav", "audio/wav"),
            Map.entry("mpg", "video/mpeg"),
            Map.entry("mpeg", "video/mpeg"),
            Map.entry("mp4", "video/mp4"),
            Map.entry("3gp", "video/3gpp"),
            Map.entry("txt", "text/plain"),
            Map.entry("smil", "application/smil"),
            Map.entry("smi", "application/smil"),
            Map.entry("vcf", "text/x-vcard"));

    public Attachment {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(contentType, "contentType");
        Objects.requireNonNull(data, "data");
    }

    /** Read a file, working out its MIME type from the extension. */
    public static Attachment fromFile(Path file) throws IOException {
        return new Attachment(file.getFileName().toString(), detectContentType(file), Files.readAllBytes(file));
    }

    /** Read a file with an explicit MIME type. */
    public static Attachment fromFile(Path file, String contentType) throws IOException {
        return new Attachment(file.getFileName().toString(), contentType, Files.readAllBytes(file));
    }

    static String detectContentType(Path file) throws IOException {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        if (dot >= 0) {
            String type = TYPES_BY_EXTENSION.get(name.substring(dot + 1).toLowerCase(Locale.ROOT));
            if (type != null) {
                return type;
            }
        }
        String probed = Files.probeContentType(file);
        return probed != null ? probed : "application/octet-stream";
    }
}
