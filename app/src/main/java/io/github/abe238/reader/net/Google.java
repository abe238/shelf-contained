package io.github.abe238.reader.net;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.MissingResourceException;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Speaks the language of Google's Text-to-Speech service: WaveNet voices only, plain text only. What the service says about an error is
 * turned into a code here and then dropped, because it can repeat what was sent.
 */
final class Google {
    static final int MAX_BYTES = 5000, MAX_MS = 20000;
    static final String RATE = "1", FORM = "MP3";
    /** Other kinds of voices cost more and have a smaller free amount, so a name has to look exactly like this. */
    private static final Pattern WAVENET = Pattern.compile("[a-z]{2,3}-[a-z0-9]{2,3}-Wavenet-[a-z0-9]{1,20}", Pattern.CASE_INSENSITIVE);

    private final Fetcher fetcher;
    private final String app, cert;

    Google(Fetcher fetcher, String app, String cert) {
        this.fetcher = fetcher;
        this.app = app;
        this.cert = cert;
    }

    /** The names of all WaveNet voices. Costs nothing. */
    List<String> voices(String key, Fetcher.Gate gate, Call call) throws Failure {
        JSONArray all = ask(null, key, gate, call).optJSONArray("voices");
        List<String> names = new ArrayList<>();
        for (int i = 0; all != null && i < all.length(); i++) {
            JSONObject v = all.optJSONObject(i);
            String name = v == null ? "" : v.optString("name");
            if (wavenet(name)) names.add(name);
        }
        if (names.isEmpty()) throw new Failure("server");
        return names;
    }

    /** One piece of text as MP3. This is the request that Google counts. */
    byte[] say(String voice, String text, String key, Fetcher.Gate gate, Call call) throws Failure {
        if (!wavenet(voice) || text.isEmpty() || text.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) throw new Failure("failed");
        byte[] body;
        try {
            body = new JSONObject()
                .put("input", new JSONObject().put("text", text))
                .put("voice", new JSONObject().put("languageCode", voice.substring(0, voice.indexOf('-', voice.indexOf('-') + 1))).put("name", voice))
                .put("audioConfig", new JSONObject().put("audioEncoding", FORM).put("speakingRate", Integer.parseInt(RATE)))
                .toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException e) {
            throw new Failure("failed");
        }
        byte[] sound = unbase64(ask(body, key, gate, call).optString("audioContent"));
        boolean mp3 = sound != null && sound.length > 3 && (sound[0] == 'I' && sound[1] == 'D' && sound[2] == '3' || sound[0] == -1 && (sound[1] & 0xe0) == 0xe0);
        if (!mp3) throw new Failure("server");
        return sound;
    }

    private JSONObject ask(byte[] body, String key, Fetcher.Gate gate, Call call) throws Failure {
        Fetcher.Answer a = fetcher.speech(body, key, app, cert, MAX_MS, gate, call);
        if (a.status != 200) throw new Failure(code(a));
        try { return new JSONObject(new String(a.data, StandardCharsets.UTF_8)); }
        catch (JSONException e) { throw new Failure("server"); }
    }

    /** key, key_app, api_off, billing, quota, refused or server. */
    static String code(Fetcher.Answer a) {
        String status = "", reason = "";
        try {
            JSONObject e = new JSONObject(new String(a.data, StandardCharsets.UTF_8)).getJSONObject("error");
            status = e.optString("status");
            JSONArray details = e.optJSONArray("details");
            for (int i = 0; details != null && reason.isEmpty() && i < details.length(); i++) {
                JSONObject d = details.optJSONObject(i);
                if (d != null) reason = d.optString("reason");
            }
        } catch (JSONException unknown) { }  // The status of the answer still says enough.
        switch (reason) {
            case "API_KEY_INVALID": case "API_KEY_EXPIRED": case "CREDENTIALS_MISSING": return "key";
            case "API_KEY_ANDROID_APP_BLOCKED": case "API_KEY_IOS_APP_BLOCKED": case "API_KEY_HTTP_REFERRER_BLOCKED": case "API_KEY_IP_ADDRESS_BLOCKED": return "key_app";
            case "SERVICE_DISABLED": case "API_KEY_SERVICE_BLOCKED": return "api_off";
            case "BILLING_DISABLED": return "billing";
            case "RATE_LIMIT_EXCEEDED": return "quota";
        }
        if (a.status == 429 || status.equals("RESOURCE_EXHAUSTED")) return "quota";
        if (a.status == 401 || a.status == 403) return "key";
        return a.status >= 400 && a.status < 500 ? "refused" : "server";
    }

    static boolean wavenet(String name) { return WAVENET.matcher(name).matches(); }

    // Choosing a voice

    /**
     * The voice for a book, or null. The country of the book comes first, then the country of the device,
     * as for the voices of the device. After those comes the country that shares its letters with the language, as in fr-FR and nl-NL, then the name.
     */
    static String pick(List<String> names, String tag, final Locale device) {
        Locale parsed = Locale.forLanguageTag(tag == null ? "" : tag.trim().replace('_', '-'));
        Locale want = parsed.getLanguage().isEmpty() ? device : parsed;
        final String language = language(want), country = want.getCountry().isEmpty() && want.getScript().equals("Hant") ? "TW" : want.getCountry();
        List<String> same = new ArrayList<>();
        for (String n : names) if (wavenet(n) && three(n.substring(0, n.indexOf('-')).toLowerCase(Locale.ROOT)).equals(language)) same.add(n);
        if (same.isEmpty()) return null;
        return Collections.min(same, (a, b) -> {
            int x = rank(a, country, device.getCountry()) - rank(b, country, device.getCountry());
            return x != 0 ? x : a.compareTo(b);
        });
    }

    private static int rank(String name, String book, String here) {
        String[] n = name.split("-");
        return n[1].equalsIgnoreCase(book) ? 0 : n[1].equalsIgnoreCase(here) ? 1 : n[1].equalsIgnoreCase(n[0]) ? 2 : 3;
    }

    /** Google says cmn for Chinese, nb for Norwegian and fil for Tagalog. Cantonese is another language when read aloud. */
    private static String language(Locale l) {
        String s = three(l.getLanguage());
        switch (s) {
            case "zho": case "chi": return l.getCountry().equals("HK") || l.getCountry().equals("MO") ? "yue" : "cmn";
            case "nor": return "nob";
            case "tgl": return "fil";
            default: return s;
        }
    }

    private static String three(String language) {
        try { return new Locale(language).getISO3Language(); } catch (MissingResourceException unknown) { return language; }
    }

    // java.util.Base64 is missing before Android 8. Null when it is not base64.
    static byte[] unbase64(String s) {
        int n = s.length();
        while (n > 0 && s.charAt(n - 1) == '=' && s.length() - n < 2) n--;
        if (n % 4 == 1) return null;
        byte[] out = new byte[(int) (n * 3L / 4)];
        int bits = 0, have = 0, at = 0;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            int v = c >= 'A' && c <= 'Z' ? c - 'A' : c >= 'a' && c <= 'z' ? c - 'a' + 26 : c >= '0' && c <= '9' ? c - '0' + 52 : c == '+' ? 62 : c == '/' ? 63 : -1;
            if (v < 0) return null;
            bits = bits << 6 | v;
            if ((have += 6) >= 8) out[at++] = (byte) (bits >> (have -= 8));
        }
        return out;
    }
}
