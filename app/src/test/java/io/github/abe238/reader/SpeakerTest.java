package io.github.abe238.reader;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The states of reading aloud and the choice of a voice, against a fake engine. Nothing here can make a sound. */
public class SpeakerTest {
    /** An engine that does only what the test tells it to. */
    private static final class Fake implements Speaker.Engine {
        final Speaker.Events events;
        final List<String> said = new ArrayList<>();
        Speaker.Opened pending;
        String lang;
        int closed;

        Fake(Speaker.Events events) { this.events = events; }

        @Override public void open(String lang, Speaker.Opened done) { this.lang = lang; pending = done; }
        @Override public void say(String id, String text) { said.add(id + "=" + text); }
        @Override public void close() { closed++; }
    }

    private final List<Fake> engines = new ArrayList<>();
    private final List<JSONObject> heard = new ArrayList<>();
    private Speaker speaker;

    @Before public void setUp() {
        speaker = new Speaker(e -> { Fake f = new Fake(e); engines.add(f); return f; }, json -> { try { heard.add(new JSONObject(json)); } catch (Exception x) { throw new AssertionError(x); } });
    }

    private Fake last() { return engines.get(engines.size() - 1); }

    private String lastEvent() { return heard.isEmpty() ? "" : heard.get(heard.size() - 1).toString(); }

    private int ready(String lang, int max) {
        int s = speaker.start(lang);
        last().pending.result("", "Voice A", max);
        return s;
    }

    // ---- the session

    @Test public void nothingIsCreatedBeforeTheFirstStart() {
        assertTrue(engines.isEmpty());
        assertFalse(speaker.active());
        speaker.stop("book");
        speaker.say(1, "a", "text");
        assertTrue(heard.isEmpty() && engines.isEmpty());
    }

    @Test public void startsAndHearsReady() {
        int s = ready("en-GB", 4000);
        assertEquals(1, s);
        assertEquals("en-GB", last().lang);
        JSONObject e = heard.get(0);
        assertEquals(1, e.optInt("s"));
        assertTrue(e.optBoolean("ready"));
        assertEquals(4000, e.optInt("max"));
        assertEquals("Voice A", e.optString("voice"));
        assertTrue(speaker.active());
    }

    @Test public void aMissingLanguageIsAnEmptyOne() {
        speaker.start(null);
        assertEquals("", last().lang);
    }

    @Test public void piecesWaitForTheEngineAndKeepTheirOrder() {
        int s = speaker.start("en");
        speaker.say(s, "a", "early");
        assertTrue(last().said.isEmpty());
        last().pending.result("", "v", 100);
        speaker.say(s, "a", "one");
        speaker.say(s, "b", "two");
        assertEquals(Arrays.asList("a=one", "b=two"), last().said);
    }

    @Test public void aPieceThatIsTooLongOrEmptyIsRefusedNotCut() {
        int s = ready("en", 10);
        speaker.say(s, "a", "12345678901");
        speaker.say(s, "b", "");
        speaker.say(s, "c", "1234567890");
        assertEquals(Collections.singletonList("c=1234567890"), last().said);
        assertEquals("a", heard.get(1).optString("err"));
        assertEquals("b", heard.get(2).optString("err"));
    }

    @Test public void startAndDoneComeThroughWithTheSession() {
        int s = ready("en", 100);
        last().events.started("a");
        last().events.done("a");
        last().events.failed("b");
        assertEquals(s, heard.get(1).optInt("s"));
        assertEquals("a", heard.get(1).optString("start"));
        assertEquals("a", heard.get(2).optString("done"));
        assertEquals("b", heard.get(3).optString("err"));
    }

    // ---- stopping

    @Test public void stopLetsGoOfTheEngineOnceAndSaysWhy() {
        int s = ready("en", 100);
        speaker.stop("screen");
        speaker.stop("book");
        assertEquals(1, last().closed);
        assertFalse(speaker.active());
        assertEquals(2, heard.size());
        assertEquals("screen", heard.get(1).optString("stopped"));
        assertEquals(s, heard.get(1).optInt("s"));
    }

    @Test public void everyReasonStopsAndReleases() {
        for (String why : new String[] { "screen", "book", "pause", "destroyed" }) {
            engines.clear();
            ready("en", 100);
            speaker.stop(why);
            assertEquals(why, 1, last().closed);
            assertEquals(why, lastEvent().contains("\"" + why + "\""), true);
        }
    }

    @Test public void focusAndHeadphonesEndTheReading() {
        ready("en", 100);
        last().events.interrupted("focus");
        assertEquals(1, last().closed);
        assertEquals("focus", heard.get(1).optString("stopped"));
        engines.clear();
        heard.clear();
        ready("en", 100);
        last().events.interrupted("noisy");
        assertEquals(1, last().closed);
        assertEquals("noisy", heard.get(1).optString("stopped"));
    }

    @Test public void nothingSaidAfterAStopReachesThePage() {
        int s = ready("en", 100);
        Fake old = last();
        speaker.stop("book");
        heard.clear();
        old.events.started("a");
        old.events.done("a");
        old.events.failed("a");
        old.events.interrupted("focus");
        speaker.say(s, "b", "late");
        assertTrue(heard.isEmpty());
        assertTrue(old.said.isEmpty());
        assertEquals(1, old.closed);
    }

    @Test public void stoppingWhileTheEngineStartsIsFinalAndNeedsNoAnswerFromIt() {
        int s = speaker.start("en");
        Fake f = last();
        speaker.stop("book");
        assertEquals(1, f.closed);
        f.pending.result("", "v", 100);  // The engine answers anyway, later.
        speaker.say(s, "a", "x");
        assertTrue(f.said.isEmpty());
        assertEquals(1, heard.size());
        assertEquals("book", heard.get(0).optString("stopped"));
    }

    @Test public void aSecondStartReplacesTheFirstAndIgnoresItsNews() {
        int a = speaker.start("en");
        Fake first = last();
        int b = speaker.start("fr");
        assertEquals(a + 1, b);
        assertEquals(1, first.closed);
        first.pending.result("", "old", 100);
        first.events.done("x");
        assertTrue(heard.isEmpty());
        last().pending.result("", "new", 100);
        assertEquals(b, heard.get(0).optInt("s"));
        assertEquals("new", heard.get(0).optString("voice"));
        speaker.say(a, "x", "for the first one");
        assertTrue(last().said.isEmpty());
    }

    @Test public void aRefusedLanguageEndsTheSessionAndSaysWhy() {
        for (String code : new String[] { "no_engine", "no_voice", "network_only", "engine" }) {
            engines.clear();
            heard.clear();
            int s = speaker.start("en");
            last().pending.result(code, "", 0);
            assertEquals(code, 1, last().closed);
            assertFalse(speaker.active());
            assertEquals(code, heard.get(0).optString("fail"));
            assertEquals(s, heard.get(0).optInt("s"));
            assertFalse(heard.get(0).has("ready"));
        }
    }

    // ---- the voice

    private static Speaker.Voice v(String name, String lang, String country, boolean network, boolean missing) { return new Speaker.Voice(name, lang, country, network, missing); }

    private static String pick(String tag, Speaker.Voice... all) {
        Speaker.Pick p = Speaker.pick(Arrays.asList(all), tag);
        return p.code.isEmpty() ? p.name : p.code;
    }

    @Test public void onlyAVoiceThatWorksOfflineIsChosen() {
        assertEquals("local", pick("en", v("net", "en", "US", true, false), v("local", "en", "US", false, false)));
        assertEquals("network_only", pick("en", v("net", "en", "US", true, false)));
        assertEquals("network_only", pick("en", v("net", "en", "US", true, false), v("gone", "en", "US", false, true)));
        assertEquals("no_voice", pick("en", v("gone", "en", "US", false, true)));
    }

    @Test public void theLanguageMustMatch() {
        assertEquals("no_voice", pick("fr"));
        assertEquals("no_voice", pick("fr", v("a", "en", "US", false, false), v("b", "de", "DE", false, false)));
        assertEquals("network_only", pick("fr", v("a", "en", "US", false, false), v("b", "fr", "FR", true, false)));
        assertEquals("b", pick("fr", v("a", "en", "US", false, false), v("b", "fr", "FR", false, false)));
    }

    @Test public void theCountryComesFirstThenTheName() {
        assertEquals("gb", pick("en-GB", v("us", "en", "US", false, false), v("gb", "en", "GB", false, false)));
        assertEquals("gb", pick("en_gb", v("us", "en", "US", false, false), v("gb", "en", "GB", false, false)));
        assertEquals("a-us", pick("en-AU", v("b-us", "en", "US", false, false), v("a-us", "en", "US", false, false)));
        assertEquals("us", pick("en", v("us", "en", "US", false, false)));
        assertEquals("pt-br", pick("pt-BR", v("pt-pt", "pt", "PT", false, false), v("pt-br", "pt", "BR", false, false)));
    }

    @Test public void theOrderOfTheListDoesNotMatter() {
        Speaker.Voice[] all = { v("c", "en", "US", false, false), v("a", "en", "US", false, false), v("b", "en", "US", true, false), v("d", "en", "GB", false, false) };
        String want = pick("en-US", all);
        assertEquals("a", want);
        for (int i = 0; i < 4; i++) {
            Collections.rotate(Arrays.asList(all), 1);
            assertEquals(want, pick("en-US", all));
        }
    }

    @Test public void threeLetterAndTwoLetterCodesAreOneLanguage() {
        assertEquals("a", pick("en", v("a", "eng", "USA", false, false)));
        assertEquals("a", pick("eng", v("a", "en", "US", false, false)));
        assertEquals("a", pick("fr", v("a", "fra", "FRA", false, false)));
        assertEquals("no_voice", pick("zzz", v("a", "en", "US", false, false)));
    }

    @Test public void aBlankLanguageIsTheLanguageOfTheDevice() {
        java.util.Locale was = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("de-DE"));
            assertEquals("de", pick("", v("en", "en", "US", false, false), v("de", "de", "DE", false, false)));
            assertEquals("de", pick(null, v("en", "en", "US", false, false), v("de", "de", "DE", false, false)));
            assertEquals("de", pick("und", v("en", "en", "US", false, false), v("de", "de", "DE", false, false)));
            assertEquals("de", pick("x-garbage", v("en", "en", "US", false, false), v("de", "de", "DE", false, false)));
        } finally { java.util.Locale.setDefault(was); }
    }

    @Test public void aVoiceWithNoLanguageIsNeverChosen() {
        assertEquals("no_voice", pick("en", v("a", "", "", false, false)));
        assertEquals("no_voice", pick("en", v("a", null, null, false, false)));
    }
}
