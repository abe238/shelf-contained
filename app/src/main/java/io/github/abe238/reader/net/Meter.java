package io.github.abe238.reader.net;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * Counts the characters sent to Google, because Google charges for them above a free amount each month. A count is on the disk before the
 * request goes out. Whatever is wrong, a damaged record or a clock that was set back, leads to fewer requests and never to more.
 * In any hour no more than HOUR characters go out, about twice what a voice can say, against a loop that nobody sees.
 * The month is Google's, which starts at midnight in California. It counts this app on this device only.
 */
final class Meter {
    static final long DEFAULT = 3500000, MAX = 3900000, HOUR = 120000;
    private static final String COUNT = "count", LIMIT = "limit";

    interface Clock { long now(); }

    private final Cloud.Memory memory;
    private final Clock clock;

    // The record as read last: month;used;minute:characters,minute:characters
    private int month;
    private long used;
    private String minutes;

    Meter(Cloud.Memory memory, Clock clock) {
        this.memory = memory;
        this.clock = clock;
    }

    /** Counts a request. Empty when it may go out now, else limit, brake or failed. */
    synchronized String take(int characters) {
        String no = look(characters);
        if (!no.isEmpty()) return no;
        long minute = clock.now() / 60000;
        return memory.put(COUNT, month + ";" + (used + characters) + ";" + (minutes.isEmpty() ? "" : minutes + ",") + minute + ":" + characters) ? "" : "failed";
    }

    /** The same answer without counting, to save a connection that could not be used. */
    synchronized String look(int characters) {
        read();
        if (characters > limit() - used) return "limit";
        long hour = 0;
        for (String m : minutes.split(",")) if (!m.isEmpty()) hour += Long.parseLong(m.substring(m.indexOf(':') + 1));
        return characters > HOUR - hour ? "brake" : "";
    }

    synchronized long used() {
        read();
        return used;
    }

    synchronized long limit() {
        String s = memory.get(LIMIT);
        if (s == null) return DEFAULT;
        try { return clamp(Long.parseLong(s)); } catch (NumberFormatException e) { return 0; }
    }

    synchronized boolean limit(long characters) { return memory.put(LIMIT, "" + clamp(characters)); }

    private static long clamp(long n) { return Math.max(0, Math.min(MAX, n)); }

    private void read() {
        long now = clock.now() / 60000;
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("America/Los_Angeles"));
        c.setTimeInMillis(now * 60000);
        int current = c.get(Calendar.YEAR) * 12 + c.get(Calendar.MONTH);
        month = current;
        used = 0;
        minutes = "";
        String s = memory.get(COUNT);
        if (s == null) return;
        try {
            String[] p = s.split(";", -1);
            int was = Integer.parseInt(p[0]);
            long n = Long.parseLong(p[1]);
            StringBuilder b = new StringBuilder();
            boolean ahead = false;
            for (String m : p[2].split(",")) {
                if (m.isEmpty()) continue;
                int colon = m.indexOf(':');
                long then = Long.parseLong(m.substring(0, colon)), at = Math.min(now, then), count = Long.parseLong(m.substring(colon + 1));  // Set back: it counts from now.
                if (count < 0 || count > HOUR) throw new NumberFormatException();
                if (then > now) ahead = true;
                if (at >= now - 60) b.append(b.length() == 0 ? "" : ",").append(at).append(':').append(count);
            }
            if (n < 0 || n > MAX || p.length != 3) throw new NumberFormatException();
            minutes = b.toString();
            month = Math.max(was, current);
            if (was >= current) used = n;
            if (ahead) memory.put(COUNT, month + ";" + used + ";" + minutes);  // So the hour begins now, and not again at every look.
        } catch (RuntimeException damaged) {
            // How much was used is not known any more, so this month is over.
            used = MAX;
            memory.put(COUNT, current + ";" + MAX + ";");
        }
    }
}
