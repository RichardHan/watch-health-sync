package dev.watchhealth.sync;

import java.nio.charset.StandardCharsets;
import org.junit.Test;
import static org.junit.Assert.*;

public class OAuthClientInfoTest {
    @Test public void fingerprintMatchesKeytoolFormat() {
        assertEquals("A9:99:3E:36:47:06:81:6A:BA:3E:25:71:78:50:C2:6C:9C:D0:D8:9D",
                OAuthClientInfo.fingerprint("abc".getBytes(StandardCharsets.US_ASCII)));
    }
}
