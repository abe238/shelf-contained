package io.github.abe238.reader;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** The states of reading aloud and the choice of a voice, against a fake engine. Nothing here can make a sound. */
public class SpeakerTest {
    /** An engine that does only what the test tells it to. */
    private class Fake implements Speaker.Engine {
        final Speaker.Events events;
        final List<String> said = new ArrayList<>();
        Speaker.Opened pending;
        String lang;
        int closed;
        boolean locked;
        Speaker.Mark at;

        Fake(Speaker.Events events) { this.events = events; }

        @Override public void open(String lang, Speaker.Opened done) { this.lang = lang; pending = done; }
        @Override public void say(String id, String text, long ms, String key) { said.add(id + "=" + text); }
        @Override public Speaker.Mark at() { return at; }
        @Override public void close() { closed++; locked |= Thread.holdsLock(speaker); }
    }

    private final List<Fake> engines = new ArrayList<>();
    private final List<JSONObject> heard = new ArrayList<>();
    private Speaker speaker;
    private boolean only;  // The last engine had to be the voice of the device.

    @Before public void setUp() {
        speaker = new Speaker((e, how) -> { only = how == Speaker.DEVICE; Fake f = new Fake(e); engines.add(f); return f; }, json -> { try { heard.add(new JSONObject(json)); } catch (Exception x) { throw new AssertionError(x); } });
        speaker.screen(true);
        speaker.book(true);
    }

    private Fake last() { return engines.get(engines.size() - 1); }

    private String lastEvent() { return heard.isEmpty() ? "" : heard.get(heard.size() - 1).toString(); }

    private int ready(String lang, int max) {
        int s = speaker.start(lang, Speaker.BEST);
        last().pending.result("", "Voice A", max);
        return s;
    }

    // ---- the session

    @Test public void nothingIsCreatedBeforeTheFirstStart() {
        assertTrue(engines.isEmpty());
        assertFalse(speaker.active());
        speaker.stop("book");
        speaker.say(1, "a", "text", 0, "");
        assertTrue(heard.isEmpty() && engines.isEmpty());
    }

    /** Off the screen: only a voice that may, only while the service holds the app, and never a new one. */
    @Test public void theVoiceOfTheDeviceGoesOnWithoutTheScreen() {
        final long[] clock = { 1000 };
        final boolean[] may = { true };
        final int[] news = { 0 };
        final List<String> events = new ArrayList<>();
        final List<Speaker.Events> to = new ArrayList<>();
        Speaker s = new Speaker((e, how) -> { to.add(e); final boolean m = may[0]; return new Fake(e) {
            @Override public boolean dark() { return m; }
            @Override public void open(String lang, Speaker.Opened done) { done.result("", "v", 400); }
        }; }, new Speaker.Sink() {
            @Override public void event(String json) { events.add(json.replaceAll(".*\"stopped\":\"([a-z]*)\".*", "$1")); }
            @Override public void changed() { news[0]++; }
        }) { @Override long now() { return clock[0]; } };
        s.screen(true);
        s.book(true);
        s.start("en", Speaker.BEST);
        assertTrue(s.dark() && news[0] == 1);
        s.screen(false);
        assertFalse("nobody holds the app", s.active());
        s.screen(true);

        s.start("en", Speaker.BEST);
        s.held(true);
        s.screen(false);
        assertTrue("it goes on", s.active() && s.goesOn());
        s.say(2, "1:0", "One.", 0, "");
        for (int i = 0; i < 5; i++) { clock[0] += Speaker.SILENT_MS - 1; s.tick(); assertTrue("news keeps it", s.active()); to.get(1).started("1:0", 0); }
        clock[0] += Speaker.SILENT_MS;
        s.tick();
        assertFalse("a voice that says nothing for so long is stuck", s.active());
        assertEquals("screen", events.get(events.size() - 1));
        assertEquals("no reading starts in the dark", 0, s.start("en", Speaker.BEST));
        s.screen(true);

        s.start("en", Speaker.BEST);
        s.screen(false);
        to.get(2).fallback("", "damaged");
        assertEquals("not after a voice that failed either", 0, s.start("en", Speaker.PLAIN));
        s.screen(true);

        s.start("en", Speaker.BEST);
        s.screen(false);
        s.held(false);
        assertFalse("the service is gone", s.active());
        s.held(true);
        s.screen(true);

        s.start("en", Speaker.BEST);
        s.until(900_000);
        s.screen(false);
        clock[0] += 100_000; to.get(4).done("x"); s.say(5, "1:0", "One.", 0, ""); to.get(4).started("1:0", 0);
        clock[0] += 799_999; to.get(4).started("1:0", 0); s.tick();
        assertTrue(s.active());
        clock[0] += Speaker.LATE_MS + 1; s.tick();
        assertFalse("the page missed the sleep timer", s.active());
        assertEquals("timer", events.get(events.size() - 1));
        s.screen(true);

        may[0] = false;
        s.until(0);
        s.start("en", Speaker.BEST);
        assertFalse(s.dark());
        s.screen(false);
        assertFalse("the Google voice ends with the screen, whoever holds the app", s.active());
    }

    @Test public void theVolumeButtonsBelongToTheVoiceUntilAMomentAfterIt() {
        final long[] clock = { 0 };
        Speaker s = new Speaker((e, how) -> new Fake(e), json -> { }) { @Override long now() { return clock[0] + 1; } };
        s.screen(true);
        s.book(true);
        assertFalse("nothing was read", s.hasButtons());
        s.start("en", Speaker.BEST);
        clock[0] = 60_000;
        assertTrue(s.hasButtons());
        s.stop("pause");
        clock[0] += 1999;
        assertTrue("whoever wanted it softer does not want another page", s.hasButtons());
        clock[0] += 1;
        assertFalse(s.hasButtons());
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
        speaker.start(null, Speaker.BEST);
        assertEquals("", last().lang);
    }

    @Test public void piecesWaitForTheEngineAndKeepTheirOrder() {
        int s = speaker.start("en", Speaker.BEST);
        speaker.say(s, "a", "early", 0, "");
        assertTrue(last().said.isEmpty());
        last().pending.result("", "v", 100);
        speaker.say(s, "a", "one", 0, "");
        speaker.say(s, "b", "two", 0, "");
        assertEquals(Arrays.asList("a=one", "b=two"), last().said);
    }

    @Test public void aPieceThatIsTooLongOrEmptyIsRefusedNotCut() {
        int s = ready("en", 10);
        speaker.say(s, "a", "1234567890", 0, "");
        speaker.say(s, "b", "12345678901", 0, "");
        speaker.say(s, "c", "after it", 0, "");
        assertEquals(Collections.singletonList("a=1234567890"), last().said);
        assertEquals("b", heard.get(1).optString("err"));
        assertEquals("and the engine is let go", 1, last().closed);
        s = ready("en", 10);
        speaker.say(s, "a", "", 0, "");
        assertEquals("a", heard.get(heard.size() - 1).optString("err"));
        assertTrue(last().said.isEmpty());
    }

    @Test public void aFaultLetsGoOfTheEngineBeforeThePageAnswers() {
        int s = ready("en", 100);
        for (String id : new String[] { "1:0", "1:1", "1:2" }) speaker.say(s, id, "words", 0, "");
        last().events.failed("1:1");
        assertEquals("so the third piece is never heard", 1, last().closed);
        assertFalse(speaker.active());
        assertFalse("and not with the lock held", last().locked);
        assertEquals("1:1", heard.get(1).optString("err"));
        last().events.started("1:2", 0);
        last().events.failed("1:2");
        speaker.stop("pause");  // What the page does when it hears.
        assertEquals("nothing after it", 2, heard.size());
        assertEquals(1, last().closed);
    }

    @Test public void aLateFaultOfAPieceThatIsOverEndsNothing() {
        int s = ready("en", 100);
        for (String id : new String[] { "1:0", "1:1" }) speaker.say(s, id, "words", 0, "");
        last().events.done("1:1");  // Of the one before, the engine said nothing.
        last().events.failed("1:0");
        last().events.failed("1:1");
        speaker.say(s, "3:0", "The next chapter.", 0, "");
        last().events.failed("1:0");
        assertTrue(speaker.active());
        assertEquals("the page hears nothing of it", 2, heard.size());
        last().events.failed("3:0");
        assertFalse(speaker.active());
    }

    @Test public void startAndDoneComeThroughWithTheSession() {
        int s = ready("en", 100);
        speaker.say(s, "a", "one", 0, "");
        speaker.say(s, "b", "two", 0, "");
        last().events.started("a", 0);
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
        old.events.started("a", 0);
        old.events.done("a");
        old.events.failed("a");
        old.events.interrupted("focus");
        speaker.say(s, "b", "late", 0, "");
        assertTrue(heard.isEmpty());
        assertTrue(old.said.isEmpty());
        assertEquals(1, old.closed);
    }

    @Test public void stoppingWhileTheEngineStartsIsFinalAndNeedsNoAnswerFromIt() {
        int s = speaker.start("en", Speaker.BEST);
        Fake f = last();
        speaker.stop("book");
        assertEquals(1, f.closed);
        f.pending.result("", "v", 100);  // The engine answers anyway, later.
        speaker.say(s, "a", "x", 0, "");
        assertTrue(f.said.isEmpty());
        assertEquals(1, heard.size());
        assertEquals("book", heard.get(0).optString("stopped"));
    }

    @Test public void aSecondStartReplacesTheFirstAndIgnoresItsNews() {
        int a = speaker.start("en", Speaker.BEST);
        Fake first = last();
        int b = speaker.start("fr", Speaker.BEST);
        assertEquals(a + 1, b);
        assertEquals(1, first.closed);
        first.pending.result("", "old", 100);
        first.events.done("x");
        assertTrue(heard.isEmpty());
        last().pending.result("", "new", 100);
        assertEquals(b, heard.get(0).optInt("s"));
        assertEquals("new", heard.get(0).optString("voice"));
        speaker.say(a, "x", "for the first one", 0, "");
        assertTrue(last().said.isEmpty());
    }

    @Test public void aRefusedLanguageEndsTheSessionAndSaysWhy() {
        for (String code : new String[] { "no_engine", "no_voice", "network_only", "engine" }) {
            engines.clear();
            heard.clear();
            int s = speaker.start("en", Speaker.BEST);
            last().pending.result(code, "", 0);
            assertEquals(code, 1, last().closed);
            assertFalse(speaker.active());
            assertEquals(code, heard.get(0).optString("fail"));
            assertEquals(s, heard.get(0).optInt("s"));
            assertFalse(heard.get(0).has("ready"));
        }
    }

    // ---- the Google voice gives up

    @Test public void aFallbackEndsTheEngineAndNamesThePiece() throws Exception {
        int s = ready("en", 100);
        assertFalse(only);
        last().events.fallback("2:7", "billing");
        assertEquals(new JSONObject().put("s", s).put("fallback", "billing").put("id", "2:7").toString(), lastEvent());
        assertEquals(1, last().closed);
        assertFalse(last().locked || speaker.active());
        int n = heard.size();
        last().events.fallback("2:8", "billing");
        last().events.done("2:7");
        last().events.interrupted("focus");
        assertEquals("nothing more is heard of it", n, heard.size());
        assertEquals(s + 1, speaker.start("en", Speaker.DEVICE));
        assertTrue(only);
    }

    @Test public void aStopBetweenTwoVoicesStopsTheSecondOne() {
        ready("en", 100);
        last().events.fallback("2:7", "damaged");
        speaker.stop("remote");
        assertEquals("headphones said stop before the page went on", 0, speaker.start("en", Speaker.PLAIN));
        assertTrue("Play does", speaker.start("en", Speaker.BEST) > 0);
        assertEquals("no voice gave up", 0, speaker.start("en", Speaker.PLAIN));
    }

    @Test public void aFallbackCanComeBeforeTheEngineIsReady() {
        int s = speaker.start("en", Speaker.BEST);
        last().events.fallback("", "offline");
        assertEquals("offline", heard.get(0).optString("fallback"));
        assertEquals(s, heard.get(0).optInt("s"));
        last().pending.result("", "late", 100);
        assertEquals(1, heard.size());
        assertEquals(1, last().closed);
    }

    @Test public void aFallbackAfterAStopIsNotHeard() {
        ready("en", 100);
        speaker.book(false);
        int n = heard.size();
        last().events.fallback("1:0", "server");
        assertEquals(n, heard.size());
    }

    // ---- only while a book is open and on the screen

    @Test public void nothingStartsBeforeThereIsABookOnTheScreen() {
        Speaker fresh = new Speaker((e, device) -> { throw new AssertionError("an engine was made"); }, json -> fail(json));
        assertEquals(0, fresh.start("en", Speaker.BEST));
        fresh.screen(true);
        assertEquals(0, fresh.start("en", Speaker.BEST));
        fresh.screen(false);
        fresh.book(true);
        assertEquals(0, fresh.start("en", Speaker.BEST));
        assertFalse(fresh.active());
    }

    @Test public void aStartThatComesAfterTheAppLeftTheScreenIsRefused() {
        speaker.screen(false);
        assertEquals(0, speaker.start("en", Speaker.BEST));
        assertTrue(engines.isEmpty() && heard.isEmpty());
        speaker.screen(true);
        assertEquals("back on the screen", 1, speaker.start("en", Speaker.BEST));
    }

    @Test public void aStartThatComesAfterTheBookWasClosedIsRefused() {
        speaker.book(false);
        assertEquals(0, speaker.start("en", Speaker.BEST));
        speaker.book(true);
        assertEquals(1, speaker.start("en", Speaker.BEST));
    }

    @Test public void leavingTheScreenOrTheBookEndsTheReadingInTheSameStep() {
        ready("en", 100);
        speaker.screen(false);
        assertEquals(1, last().closed);
        assertTrue(lastEvent().contains("\"screen\""));
        speaker.screen(true);
        ready("en", 100);
        speaker.book(false);
        assertEquals(1, last().closed);
        assertTrue(lastEvent().contains("\"book\""));
        assertFalse(speaker.active());
    }

    /** Starts and leavings from two threads, many times: whatever the order, no engine is left when the app is away. */
    @Test public void noEngineSurvivesARace() throws Exception {
        for (int i = 0; i < 2000; i++) {
            speaker.screen(true);
            Thread t = new Thread(() -> speaker.start("en", Speaker.BEST));
            t.start();
            speaker.screen(false);
            t.join();
            assertFalse(speaker.active());
        }
        for (Fake f : engines) assertEquals(1, f.closed);
    }

    @Test public void anEngineIsNeverClosedWithTheLockHeld() {
        ready("en", 100); speaker.stop("pause");
        ready("en", 100); speaker.screen(false); speaker.screen(true);
        ready("en", 100); speaker.book(false); speaker.book(true);
        ready("en", 100); last().events.interrupted("focus");
        speaker.start("en", Speaker.BEST); last().pending.result("no_voice", "", 0);
        speaker.start("en", Speaker.BEST); speaker.start("fr", Speaker.BEST); speaker.stop("pause");
        assertEquals(7, engines.size());
        for (Fake f : engines) { assertEquals(1, f.closed); assertFalse(f.locked); }
    }

    // ---- the voice

    private static Speaker.Voice v(String name, String lang, String country, boolean network, boolean missing) { return new Speaker.Voice(name, lang, country, network, missing); }

    private static String pick(String tag, Speaker.Voice... all) {
        return pick(tag, null, Locale.US, all);
    }

    private static String pick(String tag, String preferred, Locale device, Speaker.Voice... all) {
        Speaker.Pick p = Speaker.pick(Arrays.asList(all), tag, preferred, device);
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
        for (String tag : new String[] { "", null, "und", "x-garbage" })
            assertEquals("de", pick(tag, null, Locale.GERMANY, v("en", "en", "US", false, false), v("de", "de", "DE", false, false)));
    }

    @Test public void theVoiceThePersonChoseComesFirstWhenItFits() {
        Speaker.Voice[] all = { v("a-gb", "en", "GB", false, false), v("b-au", "en", "AU", false, false), v("c-fr", "fr", "FR", false, false), v("d-net", "en", "US", true, false), v("e-gone", "en", "US", false, true) };
        assertEquals("b-au", pick("en-GB", "b-au", Locale.US, all));
        assertEquals("another language", "a-gb", pick("en-GB", "c-fr", Locale.US, all));
        assertEquals("an online one", "a-gb", pick("en-GB", "d-net", Locale.US, all));
        assertEquals("one that is not there", "a-gb", pick("en-GB", "e-gone", Locale.US, all));
        assertEquals("unknown", "a-gb", pick("en-GB", "zzz", Locale.US, all));
    }

    @Test public void thenTheCountryOfTheBookThenOfTheDeviceThenTheName() {
        Speaker.Voice[] all = { v("a-au", "en", "AU", false, false), v("b-none", "en", "", false, false), v("c-us", "en", "US", false, false), v("d-gb", "en", "GB", false, false) };
        assertEquals("d-gb", pick("en-GB", null, Locale.US, all));
        assertEquals("c-us", pick("en", null, Locale.US, all));
        assertEquals("c-us", pick("en-IN", null, Locale.US, all));
        assertEquals("a-au", pick("en", null, Locale.GERMANY, all));
    }

    @Test public void threeLetterAndTwoLetterCountriesAreOne() {
        assertEquals("b", pick("en-US", null, Locale.UK, v("a", "eng", "GBR", false, false), v("b", "eng", "USA", false, false)));
        assertEquals("b", pick("en_us", null, Locale.UK, v("a", "eng", "GBR", false, false), v("b", "eng", "usa", false, false)));
        assertEquals("an invented country", "a", pick("en-QQ", null, Locale.UK, v("b", "en", "US", false, false), v("a", "en", "QQ", false, false)));
    }

    @Test public void aVoiceWithNoLanguageIsNeverChosen() {
        assertEquals("no_voice", pick("en", v("a", "", "", false, false)));
        assertEquals("no_voice", pick("en", v("a", null, null, false, false)));
    }

    @Test public void whoeverStopsItTheMomentIsTold() throws Exception {
        assertEquals("", speaker.at());
        int s = speaker.start("en", Speaker.BEST);
        last().at = new Speaker.Mark("1:0", 5, "k");
        assertEquals("not ready", "", speaker.at());
        last().pending.result("", "Voice A", 100);
        speaker.say(s, "1:0", "Text.", 7, "key");
        assertEquals("1:0=Text.", last().said.get(0));
        last().events.started("1:0", 7);
        assertEquals(7, heard.get(heard.size() - 1).getInt("ms"));
        last().at = new Speaker.Mark("1:0", 4321, "abc");
        JSONObject at = new JSONObject(speaker.at());
        assertEquals("1:0 4321 abc", at.getString("id") + " " + at.getLong("ms") + " " + at.getString("key"));
        last().events.interrupted("focus");
        JSONObject e = heard.get(heard.size() - 1);
        assertEquals("focus 1:0 4321 abc", e.getString("stopped") + " " + e.getString("id") + " " + e.getLong("ms") + " " + e.getString("key"));
        assertEquals("", speaker.at());
        assertEquals("a tap on Stop before the page has heard of it", 4321, new JSONObject(speaker.stop("pause")).getLong("ms"));
        ready("en", 100);
        last().at = new Speaker.Mark("2:0", 99, "abc");
        assertEquals(99, new JSONObject(speaker.stop("pause")).getLong("ms"));
        ready("en", 100);
        assertEquals("an engine that does not know", "", speaker.stop("pause"));
        assertFalse(heard.get(heard.size() - 1).has("ms"));
    }
}
