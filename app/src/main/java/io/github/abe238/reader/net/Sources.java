package io.github.abe238.reader.net;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The saved book servers. Logins are stored only for https, and only encrypted. */
final class Sources {
    private static final String KEY = "sources";

    static final class Source {
        final String id, name;
        final Address address;
        /** The encrypted login as hex, or empty. */
        private final String login;

        private Source(String id, String name, Address address, String login) {
            this.id = id;
            this.name = name;
            this.address = address;
            this.login = login;
        }

        boolean hasLogin() { return !login.isEmpty(); }
    }

    private final Online.Store store;
    private final Online.Vault vault;
    private final Address.Rules rules;
    private final List<Source> all = new ArrayList<>();

    Sources(Online.Store store, Online.Vault vault, Address.Rules rules) {
        this.store = store;
        this.vault = vault;
        this.rules = rules;
        try {
            String saved = store.get(KEY);
            JSONArray a = new JSONArray(saved == null ? "[]" : saved);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Address at = Address.typed(o.getString("address"), rules);
                if (at != null) all.add(new Source(o.getString("id"), o.getString("name"), at, at.home() ? "" : o.optString("login")));
            }
        } catch (JSONException e) {
            // An unreadable list counts as empty. The person adds the server again.
            all.clear();
        }
    }

    synchronized List<Source> list() { return new ArrayList<>(all); }

    synchronized Source find(String id) {
        for (Source s : all) if (s.id.equals(id)) return s;
        return null;
    }

    /** Prepares a source without saving it. The same address keeps its id. Fails when the login cannot be encrypted. */
    synchronized Source make(String name, Address address, Fetcher.Login login) throws Failure {
        String id = null;
        for (Source s : all) if (s.address.toString().equals(address.toString())) id = s.id;
        if (id == null) id = "s" + hex(random());
        if (login == null) return new Source(id, name, address, "");
        if (address.home()) throw new Failure("login");
        try {
            String plain = new JSONArray().put(login.user()).put(login.password()).toString();
            return new Source(id, name, address, hex(vault.seal(id, plain.getBytes(StandardCharsets.UTF_8))));
        } catch (Exception e) {
            throw new Failure("failed");
        }
    }

    synchronized void save(Source s) {
        for (int i = 0; i < all.size(); i++)
            if (all.get(i).id.equals(s.id)) {
                all.set(i, s);
                write();
                return;
            }
        all.add(s);
        write();
    }

    synchronized boolean remove(String id) {
        Source s = find(id);
        if (s == null) return false;
        all.remove(s);
        write();
        return true;
    }

    /** The login of a source, or null when it has none. One that cannot be read is kept, because the Keystore can also fail for a moment. */
    synchronized Fetcher.Login login(Source s) throws Failure {
        if (s.address.home() || !s.hasLogin()) return null;
        try {
            JSONArray a = new JSONArray(new String(vault.open(s.id, unhex(s.login)), StandardCharsets.UTF_8));
            return new Fetcher.Login(a.getString(0), a.getString(1));
        } catch (Exception e) {
            throw new Failure("login");
        }
    }

    private void write() {
        try {
            JSONArray a = new JSONArray();
            for (Source s : all)
                a.put(new JSONObject().put("id", s.id).put("name", s.name).put("address", s.address.toString()).put("login", s.login));
            store.put(KEY, a.toString());
        } catch (JSONException e) {
            throw new IllegalStateException();
        }
    }

    private static byte[] random() {
        byte[] b = new byte[8];
        new SecureRandom().nextBytes(b);
        return b;
    }

    private static String hex(byte[] d) {
        StringBuilder b = new StringBuilder();
        for (byte x : d) b.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        return b.toString();
    }

    private static byte[] unhex(String s) {
        byte[] d = new byte[s.length() / 2];
        for (int i = 0; i < d.length; i++) d[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return d;
    }
}
