package io.github.abe238.reader.net;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import org.junit.Test;

public class GoogleTest {
    private static final List<String> NAMES = Arrays.asList("en-AU-Wavenet-A", "en-GB-Wavenet-B", "en-GB-Wavenet-A", "en-US-Wavenet-A", "en-US-Neural2-A", "cmn-CN-Wavenet-A", "cmn-TW-Wavenet-A",
        "nb-NO-Wavenet-E", "fil-PH-Wavenet-A", "he-IL-Wavenet-A", "id-ID-Wavenet-A", "ar-XA-Wavenet-A", "pt-BR-Wavenet-A", "pt-PT-Wavenet-A", "da-DK-Neural2-D", "sv-SE-wavenet-a");

    @Test public void languagesAndCountries() {
        String[] all = { "en-GB en-GB-Wavenet-A", "en_GB en-GB-Wavenet-A", "en en-US-Wavenet-A", "eng en-US-Wavenet-A", "en-ZA en-US-Wavenet-A", "und en-US-Wavenet-A", " en-US-Wavenet-A",
            "zh cmn-CN-Wavenet-A", "zh-CN cmn-CN-Wavenet-A", "zh-TW cmn-TW-Wavenet-A", "zh-Hant cmn-TW-Wavenet-A", "zh-Hans cmn-CN-Wavenet-A", "cmn cmn-CN-Wavenet-A", "zh-HK null",
            "no nb-NO-Wavenet-E", "nb nb-NO-Wavenet-E", "tl fil-PH-Wavenet-A", "fil fil-PH-Wavenet-A", "he he-IL-Wavenet-A", "iw he-IL-Wavenet-A", "in id-ID-Wavenet-A", "ar-EG ar-XA-Wavenet-A",
            "pt-PT pt-PT-Wavenet-A", "da null", "xx null", "sv sv-SE-wavenet-a" };
        for (String s : all) {
            List<String> mixed = new ArrayList<>(NAMES);
            Collections.shuffle(mixed, new Random(5));
            assertEquals(s, s.substring(s.lastIndexOf(' ') + 1), "" + Google.pick(mixed, s.substring(0, s.lastIndexOf(' ')), Locale.US));
        }
        assertEquals("en-AU-Wavenet-A", Google.pick(NAMES, "en", Locale.GERMANY));
        // With no country to go by, French is that of France and not that of Canada, which comes first by name.
        List<String> more = Arrays.asList("fr-CA-Wavenet-A", "fr-FR-Wavenet-B", "nl-BE-Wavenet-A", "nl-NL-Wavenet-B", "de-AT-Wavenet-A", "de-DE-Wavenet-B");
        for (String s : new String[] { "fr fr-FR-Wavenet-B", "fr-CH fr-FR-Wavenet-B", "fr-CA fr-CA-Wavenet-A", "nl nl-NL-Wavenet-B", "de de-DE-Wavenet-B" })
            assertEquals(s, s.substring(s.indexOf(' ') + 1), Google.pick(more, s.substring(0, s.indexOf(' ')), Locale.US));
        assertEquals("fr-CA-Wavenet-A", Google.pick(more, "fr", Locale.CANADA));
    }

    @Test public void base64() {
        Random r = new Random(1);
        for (int n = 0; n < 70; n++) {
            byte[] d = new byte[n];
            r.nextBytes(d);
            assertArrayEquals(d, Google.unbase64(Base64.getEncoder().encodeToString(d)));
        }
        for (String bad : new String[] { "A", "AA A", "AA-_", "====", "AAAAA" }) assertNull(bad, Google.unbase64(bad));
    }
}
