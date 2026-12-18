package com.abdelama.mm7.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MainTest {

    @TempDir
    Path dir;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(Map<String, String> env, String... args) {
        return new Main(new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), env).run(args);
    }

    private String out() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String err() {
        return err.toString(StandardCharsets.UTF_8);
    }

    @Test
    void helpPrintsUsage() {
        assertEquals(Main.OK, run(Map.of(), "--help"));
        assertTrue(out().contains("mm7 submit"));
    }

    @Test
    void noArgumentsIsAUsageError() {
        assertEquals(Main.USAGE, run(Map.of()));
    }

    @Test
    void dryRunPrintsTheRequest() throws IOException {
        Path image = Files.write(dir.resolve("pic.jpg"), new byte[] {(byte) 0xFF, (byte) 0xD8});
        Path config = Files.writeString(dir.resolve("mm7.properties"), "vasp-id=4000\nrecipient=111, 222\n");

        int code = run(Map.of(), "submit", "-c", config.toString(), "--dry-run", "-s", "Subj", "--text=Body",
                "-a", image.toString());

        assertEquals(Main.OK, code, err());
        String request = out();
        assertTrue(request.contains("Content-Type: multipart/related"), request);
        assertTrue(request.contains("<VASPID>4000</VASPID>"), request);
        assertTrue(request.contains("<Number>111</Number><Number>222</Number>"), request);
        assertTrue(request.contains("<Subject>Subj</Subject>"), request);
        assertTrue(request.contains("Content-Type: image/jpeg"), request);
        assertTrue(request.contains("Body"), request);
    }

    @Test
    void environmentOverridesTheSettingsFile() throws IOException {
        Path config = Files.writeString(dir.resolve("mm7.properties"), "vasp-id=4000\n");

        int code = run(Map.of("MM7_VASP_ID", "5555", "MM7_RECIPIENT", "333"),
                "submit", "-c", config.toString(), "--dry-run", "-t", "x");

        assertEquals(Main.OK, code, err());
        assertTrue(out().contains("<VASPID>5555</VASPID>"), out());
        assertTrue(out().contains("<Number>333</Number>"), out());
    }

    @Test
    void usageErrorsAreExplained() {
        assertEquals(Main.USAGE, run(Map.of(), "submit", "--dry-run", "-c", dir.resolve("none").toString()));
        assertTrue(err().contains("Settings file not found"), err());

        assertEquals(Main.USAGE, run(Map.of(), "submit", "-c", "x", "--to"));
        assertTrue(err().contains("Missing value for --to"), err());

        assertEquals(Main.USAGE, run(Map.of(), "submit", "--frobnicate"));
        assertTrue(err().contains("Unknown option: --frobnicate"), err());

        assertEquals(Main.USAGE, run(Map.of(), "launch"));
        assertTrue(err().contains("Unknown command: launch"), err());
    }

    @Test
    void submitNeedsRecipientAndContent() throws IOException {
        Path config = Files.writeString(dir.resolve("mm7.properties"), "mmsc-url=http://localhost/mm7\n");

        assertEquals(Main.USAGE, run(Map.of(), "submit", "-c", config.toString(), "-t", "x"));
        assertTrue(err().contains("No recipient"), err());

        assertEquals(Main.USAGE, run(Map.of(), "submit", "-c", config.toString(), "--to", "1"));
        assertTrue(err().contains("Nothing to send"), err());

        assertEquals(Main.USAGE, run(Map.of(), "submit", "-c", config.toString(), "--to", "1",
                "-a", dir.resolve("missing.jpg").toString()));
        assertTrue(err().contains("Attachment not found"), err());
    }

    @Test
    void missingUrlIsReportedWhenActuallySending() throws IOException {
        Path config = Files.writeString(dir.resolve("mm7.properties"), "recipient=1\n");
        assertEquals(Main.USAGE, run(Map.of(), "submit", "-c", config.toString(), "-t", "x"));
        assertTrue(err().contains("mmsc-url is not set"), err());
    }
}
