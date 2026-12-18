package com.abdelama.mm7;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Mm7ConfigTest {

    @Test
    void readsPropertiesAndAppliesDefaults() {
        Properties p = new Properties();
        p.setProperty("mmsc-url", " https://mmsc.example.com/mm7 ");
        p.setProperty("mmsc-username", "bulkmms");
        p.setProperty("mmsc-password", "");
        p.setProperty("vasp-id", "4000");
        p.setProperty("charged-party-ID", "999"); // legacy spelling
        p.setProperty("read-reply", "false");
        p.setProperty("timeout-seconds", "5");

        Mm7Config c = Mm7Config.fromProperties(p);

        assertEquals("https://mmsc.example.com/mm7", c.endpoint().toString());
        assertEquals("bulkmms", c.username());
        assertNull(c.password(), "blank values become null");
        assertEquals("4000", c.vaspId());
        assertEquals("999", c.chargedPartyId());
        assertTrue(c.deliveryReport());
        assertFalse(c.readReply());
        assertEquals(Duration.ofSeconds(5), c.timeout());
        assertEquals(Mm7Config.DEFAULT_NAMESPACE, c.namespace());
        assertEquals(Mm7Config.DEFAULT_MM7_VERSION, c.mm7Version());
    }

    @Test
    void rejectsMissingOrBadValues() {
        assertThrows(IllegalArgumentException.class, () -> Mm7Config.fromProperties(new Properties()));

        Properties p = new Properties();
        p.setProperty("mmsc-url", "http://mmsc/mm7");
        p.setProperty("delivery-report", "maybe");
        assertThrows(IllegalArgumentException.class, () -> Mm7Config.fromProperties(p));
    }

    @Test
    void toStringHidesThePassword() {
        Properties p = new Properties();
        p.setProperty("mmsc-url", "http://mmsc/mm7");
        p.setProperty("mmsc-password", "hunter2");
        assertFalse(Mm7Config.fromProperties(p).toString().contains("hunter2"));
    }

    @Test
    void exampleConfigLoads() throws IOException {
        Properties p = new Properties();
        try (var in = Files.newInputStream(Path.of("config.example.properties"))) {
            p.load(in);
        }
        p.setProperty("mmsc-url", "http://mmsc/mm7");
        Mm7Config.fromProperties(p);
    }

    @Test
    void detectsContentTypesFromExtensions(@TempDir Path dir) throws IOException {
        assertEquals("image/jpeg", Attachment.fromFile(write(dir, "a.JPG")).contentType());
        assertEquals("audio/mpeg", Attachment.fromFile(write(dir, "a.mp3")).contentType());
        assertEquals("video/mpeg", Attachment.fromFile(write(dir, "a.mpg")).contentType());
        assertEquals("video/3gpp", Attachment.fromFile(write(dir, "a.3gp")).contentType());
        assertEquals("x/y", Attachment.fromFile(write(dir, "a.jpg"), "x/y").contentType());
    }

    private static Path write(Path dir, String name) throws IOException {
        return Files.write(dir.resolve(name), new byte[] {1, 2, 3});
    }
}
