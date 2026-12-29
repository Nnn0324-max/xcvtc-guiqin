package cn.localkit.room604;

/** Mutable session saved on this phone only. */
final class Session {
    static final class Room {
        final String id;
        final String name;
        Room(String id, String name) { this.id = id; this.name = name; }
    }

    String account = "";
    String password = "";
    String roomId = "";
    String roomName = "";
    String lockToken = "";
    String refreshToken = "";
    long tokenAt = 0L;
    java.util.ArrayList<Room> rooms = new java.util.ArrayList<>();

    /** Short headline label: the last dash/space separated segment of the room name (e.g. 某宿舍楼-3层-305 -> 305). */
    static String shortName(String roomName) {
        if (roomName == null) return "";
        String n = roomName.trim();
        if (n.isEmpty()) return "";
        int i = Math.max(n.lastIndexOf('-'), n.lastIndexOf(' '));
        String tail = (i >= 0 ? n.substring(i + 1) : n).trim();
        return tail.isEmpty() ? n : tail;
    }
}

/**
 * Stores the session encrypted with an Android Keystore AES-GCM key.
 * The blob never leaves the app's private SharedPreferences file.
 */
final class Store {
    private static final String PREFS = "room604_secure";
    private static final String ENTRY = "session_blob";
    private static final String ALIAS = "room604_session_key";

    private Store() {}

    static synchronized Session load(android.content.Context ctx) {
        try {
            String blob = ctx.getApplicationContext().getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getString(ENTRY, null);
            if (blob == null) return null;
            byte[] all = android.util.Base64.decode(blob, android.util.Base64.NO_WRAP);
            if (all.length < 13) return null;
            byte[] iv = java.util.Arrays.copyOfRange(all, 0, 12);
            byte[] ct = java.util.Arrays.copyOfRange(all, 12, all.length);
            javax.crypto.Cipher c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
            c.init(javax.crypto.Cipher.DECRYPT_MODE, key(), new javax.crypto.spec.GCMParameterSpec(128, iv));
            String json = new String(c.doFinal(ct), java.nio.charset.StandardCharsets.UTF_8);
            org.json.JSONObject o = new org.json.JSONObject(json);
            Session s = new Session();
            s.account = o.optString("account", "");
            s.password = o.optString("password", "");
            s.roomId = o.optString("roomId", "");
            s.roomName = o.optString("roomName", "");
            s.lockToken = o.optString("lockToken", "");
            s.refreshToken = o.optString("refreshToken", "");
            s.tokenAt = o.optLong("tokenAt", 0L);
            org.json.JSONArray arr = o.optJSONArray("rooms");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    org.json.JSONObject r = arr.optJSONObject(i);
                    if (r == null) continue;
                    String id = r.optString("id", ""), name = r.optString("name", "");
                    if (!id.isEmpty()) s.rooms.add(new Session.Room(id, name));
                }
            }
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    static synchronized void save(android.content.Context ctx, Session s) {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("account", s.account);
            o.put("password", s.password);
            o.put("roomId", s.roomId);
            o.put("roomName", s.roomName);
            o.put("lockToken", s.lockToken);
            o.put("refreshToken", s.refreshToken);
            o.put("tokenAt", s.tokenAt);
            org.json.JSONArray arr = new org.json.JSONArray();
            for (Session.Room r : s.rooms) {
                org.json.JSONObject ro = new org.json.JSONObject();
                ro.put("id", r.id);
                ro.put("name", r.name);
                arr.put(ro);
            }
            o.put("rooms", arr);
            javax.crypto.Cipher c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
            c.init(javax.crypto.Cipher.ENCRYPT_MODE, key());
            byte[] ct = c.doFinal(o.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            byte[] iv = c.getIV();
            byte[] all = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(ct, 0, all, iv.length, ct.length);
            String blob = android.util.Base64.encodeToString(all, android.util.Base64.NO_WRAP);
            ctx.getApplicationContext().getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putString(ENTRY, blob).commit();
        } catch (Exception ignored) {
            // If the keystore is unavailable the setup flow will simply ask again.
        }
    }

    static synchronized void clear(android.content.Context ctx) {
        ctx.getApplicationContext().getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().remove(ENTRY).commit();
    }

    static boolean hasAccount(android.content.Context ctx) {
        Session s = load(ctx);
        return s != null && s.account != null && !s.account.isEmpty();
    }

    private static javax.crypto.SecretKey key() throws Exception {
        android.security.keystore.KeyGenParameterSpec spec = new android.security.keystore.KeyGenParameterSpec.Builder(
                ALIAS, android.security.keystore.KeyProperties.PURPOSE_ENCRYPT | android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build();
        java.security.KeyStore ks = java.security.KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias(ALIAS)) {
            javax.crypto.KeyGenerator kg = javax.crypto.KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            kg.init(spec);
            kg.generateKey();
        }
        return ((java.security.KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
    }
}
