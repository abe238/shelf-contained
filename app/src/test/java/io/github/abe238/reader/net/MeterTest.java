package io.github.abe238.reader.net;

import static org.junit.Assert.*;

import java.util.HashMap;
import java.util.Map;

import org.junit.Test;

public class MeterTest {
    private final Map<String, String> disk = new HashMap<>();
    private long now = java.time.Instant.parse("2026-12-20T12:00:00Z").toEpochMilli();

    /** A new one each time, as after a restart. */
    private Meter meter() {
        return new Meter(new Cloud.Memory() {
            @Override public String get(String key) { return disk.get(key); }

            @Override public boolean put(String key, String value) {
                disk.put(key, value);
                return true;
            }
        }, () -> now);
    }

    private void at(String utc) { now = java.time.Instant.parse(utc).toEpochMilli(); }

    @Test public void survivesARestart() {
        assertEquals(3500000, meter().limit());
        assertEquals("", meter().take(400));
        assertEquals("", meter().take(300));
        assertEquals(700, meter().used());
    }

    @Test public void theMonthIsCalifornian() {
        meter().take(400);
        at("2027-01-01T07:59:00Z");
        assertEquals(400, meter().used());
        at("2027-01-01T08:00:00Z");
        assertEquals(0, meter().used());
        at("2027-07-01T06:59:00Z");
        meter().take(5);
        at("2027-07-01T07:00:00Z");
        assertEquals(0, meter().used());
    }

    @Test public void aClockSetBackFreesNothing() {
        meter().limit(1000);
        at("2027-01-05T00:00:00Z");
        assertEquals("", meter().take(900));
        at("2026-11-05T00:00:00Z");
        assertEquals(900, meter().used());
        assertEquals("limit", meter().take(101));
        assertEquals("", meter().take(100));
        assertEquals("limit", meter().take(1));
    }

    @Test public void theBrakeLooksAtAnyHour() {
        for (int i = 0; i < 60; i++) {
            assertEquals("", meter().take(2000));
            now += 30000;
        }
        assertEquals("brake", meter().take(1));
        now += 29 * 60000;
        assertEquals("brake", meter().take(1));
        now += 2 * 60000;
        assertEquals("", meter().take(1000));
        assertEquals(121000, meter().used());
        now -= 86400000;
        assertEquals("brake", meter().take(120000));
        now += 61 * 60000;
        assertEquals("a wrong clock does not block for ever", "", meter().take(100));
    }

    /** The record has whole minutes. So the minute in which a request went out counts until that hour is over for its last second too. */
    @Test public void anHourIsAWholeHour() {
        at("2026-12-20T12:00:59Z");
        assertEquals("", meter().take(120000));
        at("2026-12-20T13:00:00Z");
        assertEquals("59 minutes and one second", "brake", meter().take(1));
        at("2026-12-20T13:00:58Z");
        assertEquals("brake", meter().take(1));
        at("2026-12-20T13:01:00Z");
        assertEquals("", meter().take(1));
    }

    /** The whole brake was used on a clock that was a day ahead. Nothing can be counted until it ends, so it has to end by itself. */
    @Test public void aClockSetBackBlocksForAnHourAtMost() {
        assertEquals("", meter().take(120000));
        now -= 86400000;
        assertEquals("brake", meter().take(1));
        now += 59 * 60000;
        assertEquals("brake", meter().take(1));
        now += 2 * 60000;
        assertEquals("", meter().take(120000));
        assertEquals(240000, meter().used());
    }

    @Test public void theLimitOnlyGoesDown() {
        meter().limit(99999999);
        assertEquals(3900000, meter().limit());
        meter().limit(-5);
        assertEquals(0, meter().limit());
        assertEquals("limit", meter().take(1));
        disk.put("limit", "99999999");
        assertEquals(3900000, meter().limit());
        disk.put("limit", "x");
        assertEquals(0, meter().limit());
    }

    @Test public void aDamagedRecordEndsTheMonth() {
        for (String bad : new String[] { "", "x", "1;2", "24323;-5;", "24323;5;9", "24323;5;9:-4", "24323;5;;", "24323;9223372036854775807;", "24323;3900001;", "24323;5;29696000:9223372036854775807", "24323;5;29696000:120001" }) {
            at("2026-12-20T12:00:00Z");
            disk.put("count", bad);
            assertEquals(bad, "limit", meter().take(1));
            at("2027-01-20T12:00:00Z");
            assertEquals(bad, "", meter().take(1));
        }
    }
}
