package cn.localkit.room604;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Standalone client for the school's lock H5 service (mscard.xcvtc.edu.cn).
 *
 * v0.3.0 deliberately does NOT call jhcard's userLogin/binding API (openid binding):
 * that API is single-binding and logging in with a non-WeChat openid kicks the
 * WeChat mini-program. Instead this client uses the lock H5's own "一卡通登录"
 * (student id + password + picture captcha, logintype=wx). That issues a door
 * token without touching the WeChat 校e通 binding.
 */
final class UnlockEngine {
    static final String LOCK = "https://mscard.xcvtc.edu.cn/api";
    static final int POLL_MAX = 30;
    static final long POLL_INTERVAL_MS = 1000L;
    static final int AUTO_FETCH_MAX = 12;
    static final int AUTO_SUBMIT_MAX = 3;

    interface Stage { void on(String text); }

    static final class Outcome {
        final boolean ok;
        final String message;
        final boolean needLogin;
        /** After the user logs in again, retry the unlock automatically (only when no order was sent yet). */
        final boolean retryAfterLogin;
        Outcome(boolean ok, String message) { this(ok, message, false, false); }
        Outcome(boolean ok, String message, boolean needLogin) { this(ok, message, needLogin, false); }
        Outcome(boolean ok, String message, boolean needLogin, boolean retryAfterLogin) {
            this.ok = ok; this.message = message; this.needLogin = needLogin; this.retryAfterLogin = retryAfterLogin;
        }
    }

    static final class Captcha {
        final String randomcode;
        final byte[] image;
        Captcha(String randomcode, byte[] image) { this.randomcode = randomcode; this.image = image; }
    }

    static final class Failure extends Exception {
        Failure(String message) { super(message); }
    }

    /** Door token expired or was rejected: try refreshtoken, otherwise ask the user for a new picture captcha. */
    private static final class TokenExpired extends Exception {}

    private static final SecureRandom RNG = new SecureRandom();

    private UnlockEngine() {}

    // ------------------------------------------------------------------ public API

    /** Downloads one picture captcha from the lock H5. Does not touch any account binding. */
    static Captcha fetchCaptcha() throws Exception {
        String randomcode = now() + String.format(Locale.ROOT, "%07d", RNG.nextInt(10000000));
        LinkedHashMap<String, String> f = new LinkedHashMap<>();
        f.put("randomcode", randomcode);
        f.put("logintype", "wx");
        byte[] bytes = postBytes(LOCK + "/login/login/getverificode", f);
        boolean png = bytes.length > 8 && (bytes[0] & 0xff) == 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4e && bytes[3] == 0x47;
        boolean jpg = bytes.length > 3 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8;
        if (!png && !jpg) throw new Failure("图形验证码加载失败，请点图片重试");
        return new Captcha(randomcode, bytes);
    }

    /**
     * Generic "一卡通登录": student id + password + picture captcha -> door token -> all authorized rooms.
     * One room is selected provisionally (previous room of the same account if still present, otherwise the first);
     * the UI offers a room picker when the account has more than one room. Never calls jhcard's binding API.
     */
    static Outcome setup(Context ctx, String account, String password, String randomcode, String captcha, Stage stage) {
        account = account == null ? "" : account.trim();
        password = password == null ? "" : password;
        captcha = captcha == null ? "" : captcha.trim();
        if (account.isEmpty()) return new Outcome(false, "请输入学号");
        if (password.isEmpty()) return new Outcome(false, "请输入密码");
        if (randomcode == null || randomcode.isEmpty()) return new Outcome(false, "图形验证码未加载，请点图片刷新");
        if (captcha.isEmpty()) return new Outcome(false, "请输入图形验证码");
        try {
            if (stage != null) stage.on("正在验证学号、密码与验证码…");
            String[] tokens = h5Login(account, password, randomcode, captcha);
            Session s = new Session();
            s.account = account;
            s.password = password;
            s.lockToken = tokens[0];
            s.refreshToken = tokens[1];
            if (stage != null) stage.on("正在读取授权房间…");
            java.util.List<Session.Room> rooms = getRooms(s.lockToken);
            if (rooms.isEmpty()) throw new Failure("该账号名下没有可授权的门锁房间");
            s.rooms = new java.util.ArrayList<>(rooms);
            Session old = Store.load(ctx);
            Session.Room chosen = old == null ? null : findRoom(rooms, old.roomId);
            if (chosen == null) chosen = rooms.get(0);
            s.roomId = chosen.id;
            s.roomName = chosen.name;
            s.tokenAt = System.currentTimeMillis();
            Store.save(ctx, s);
            return new Outcome(true, s.roomName);
        } catch (Failure f) {
            return new Outcome(false, f.getMessage());
        } catch (Exception e) {
            return new Outcome(false, networkMessage(e));
        }
    }

    /** Called when the app opens. Reuses a valid door token; if it expired, tries a silent auto-login (offline captcha solver). */
    static Outcome warmup(Context ctx, Stage stage) {
        Session s = Store.load(ctx);
        if (s == null || s.account == null || s.account.isEmpty())
            return new Outcome(false, "请登录校园一卡通", true);
        try {
            if (s.lockToken != null && !s.lockToken.isEmpty()) {
                try {
                    if (!syncRooms(s, s.lockToken)) {
                        Store.save(ctx, s);
                        return new Outcome(false, "原房间已不在授权列表，请重新登录并选择房间", true);
                    }
                    Store.save(ctx, s);
                    return new Outcome(true, "已连接");
                } catch (TokenExpired te) {
                    if (tryRefresh(s)) {
                        try {
                            if (!syncRooms(s, s.lockToken)) {
                                Store.save(ctx, s);
                                return new Outcome(false, "原房间已不在授权列表，请重新登录并选择房间", true);
                            }
                            Store.save(ctx, s);
                            return new Outcome(true, "已连接");
                        } catch (TokenExpired again) {
                            // fall through to auto-login
                        }
                    }
                }
            }
            if (stage != null) stage.on("登录已过期，正在自动重新登录…");
            if (autoLogin(s, ctx, stage)) {
                Store.save(ctx, s);
                return new Outcome(true, "已连接");
            }
            return new Outcome(false, "自动登录未成功，请输入图形验证码重新登录", true);
        } catch (Failure f) {
            return new Outcome(false, f.getMessage());
        } catch (Exception e) {
            return new Outcome(false, networkMessage(e));
        }
    }

    /** One real unlock request for the currently selected room. Blocking; call from a worker thread. */
    static Outcome unlock(Context ctx, Stage stage) {
        Session s = Store.load(ctx);
        if (s == null || s.account == null || s.account.isEmpty())
            return new Outcome(false, "请先登录校园一卡通", true, true);
        try {
            if (s.lockToken == null || s.lockToken.isEmpty() || s.roomId == null || s.roomId.isEmpty()
                    || s.roomName == null || s.roomName.isEmpty()) {
                if (stage != null) stage.on("登录已过期，正在自动重新登录…");
                if (!autoLogin(s, ctx, stage))
                    return new Outcome(false, "自动登录未成功或房间不可用，请输入图形验证码登录", true, true);
                Store.save(ctx, s);
            }
            String orderid;
            try {
                orderid = remoteOpen(s, stage);
            } catch (TokenExpired te) {
                boolean ok = false;
                if (tryRefresh(s)) {
                    ok = true;
                    Store.save(ctx, s);
                } else {
                    if (stage != null) stage.on("登录已过期，正在自动重新登录…");
                    if (autoLogin(s, ctx, stage)) {
                        ok = true;
                        Store.save(ctx, s);
                    }
                }
                if (!ok) return new Outcome(false, "自动登录未成功，请输入图形验证码登录", true, true);
                orderid = remoteOpen(s, stage);
            }
            Store.save(ctx, s);
            if (stage != null) stage.on("正在等待门锁回执…");
            try {
                Outcome o = waitResult(s, ctx, orderid, stage);
                Store.save(ctx, s);
                return o;
            } catch (TokenExpired te) {
                return new Outcome(false, "已发送开门指令，但登录已过期，无法确认回执", true, false);
            }
        } catch (Failure f) {
            return new Outcome(false, f.getMessage());
        } catch (TokenExpired te) {
            return new Outcome(false, "自动登录未成功，请输入图形验证码登录", true, true);
        } catch (Exception e) {
            return new Outcome(false, networkMessage(e));
        }
    }

    // ------------------------------------------------------------------ H5 protocol

    private static final class LoginAttempt {
        final String[] tokens;
        final String code;
        final String msg;
        LoginAttempt(String[] tokens, String code, String msg) { this.tokens = tokens; this.code = code; this.msg = msg; }
    }

    private static LoginAttempt loginAttempt(String account, String password, String randomcode, String verificode) throws Exception {
        LinkedHashMap<String, String> f = new LinkedHashMap<>();
        f.put("logintype", "wx");
        f.put("userlogin", account);
        f.put("password", password);
        f.put("randomcode", randomcode);
        f.put("verificode", verificode);
        JSONObject j = postJson(LOCK + "/app/login/1/gettoken", f);
        String code = j.optString("resultCode");
        JSONObject res = j.optJSONObject("result");
        if (("0".equals(code) || "000000".equals(code)) && res != null && !res.optString("token").isEmpty())
            return new LoginAttempt(new String[]{res.optString("token"), res.optString("reflashtoken", "")}, code, "");
        String msg = j.optString("resultMsg", "");
        if (msg.isEmpty()) msg = "登录失败（" + code + "）";
        return new LoginAttempt(null, code, msg);
    }

    /** POST /app/login/1/gettoken with the H5's 一卡通登录 form. Returns {token, reflashtoken} or throws Failure. */
    private static String[] h5Login(String account, String password, String randomcode, String verificode) throws Exception {
        LoginAttempt r = loginAttempt(account, password, randomcode, verificode);
        if (r.tokens != null) return r.tokens;
        throw new Failure(r.msg);
    }

    /**
     * Automatic re-login after a door token expires: fetch captchas, solve them offline (CaptchaSolver),
     * and submit the password login only when the solver is confident. Captchas the solver is unsure
     * about are simply skipped (the server never sees a guess); at most AUTO_SUBMIT_MAX captcha guesses
     * are submitted, and only a "验证码" rejection triggers another automatic attempt.
     * Returns true when a fresh door token and a valid selected room were obtained (s is updated but not yet saved).
     */
    private static boolean autoLogin(Session s, Context ctx, Stage stage) throws Exception {
        if (s.account == null || s.account.isEmpty() || s.password == null || s.password.isEmpty()) return false;
        int fetches = 0, submits = 0;
        while (fetches < AUTO_FETCH_MAX && submits < AUTO_SUBMIT_MAX) {
            fetches++;
            Captcha cap = fetchCaptcha();
            if (stage != null) stage.on("正在自动识别图形验证码…");
            String code = CaptchaSolver.solve(ctx, cap.image);
            if (code == null) continue; // not confident: try another captcha, do not submit a guess
            submits++;
            LoginAttempt r = loginAttempt(s.account, s.password, cap.randomcode, code);
            if (r.tokens != null) {
                s.lockToken = r.tokens[0];
                s.refreshToken = r.tokens[1];
                s.tokenAt = System.currentTimeMillis();
                if (stage != null) stage.on("自动登录成功，正在读取授权房间…");
                return syncRooms(s, s.lockToken);
            }
            // Only a captcha rejection gets another automatic attempt; account/throttle errors fall back to manual input.
            if ("000001".equals(r.code) || r.msg.contains("验证码")) {
                if (stage != null) stage.on("换一张验证码再试…");
                continue;
            }
            return false;
        }
        return false;
    }

    /**
     * Optional silent refresh (the H5 page calls /app/login/2/refreshentoken every 10 minutes).
     * The axios interceptor also sends the current token field. If the endpoint is unavailable,
     * returns false and the UI will ask for a new picture captcha.
     */
    private static boolean tryRefresh(Session s) {
        if (s.refreshToken == null || s.refreshToken.isEmpty() || s.lockToken == null || s.lockToken.isEmpty()) return false;
        try {
            LinkedHashMap<String, String> f = new LinkedHashMap<>();
            f.put("refreshentoken", s.refreshToken);
            f.put("logintype", "wx");
            f.put("token", s.lockToken);
            JSONObject j = postJson(LOCK + "/app/login/2/refreshentoken", f);
            String code = j.optString("resultCode");
            String nt = j.optString("result", "");
            if (("0".equals(code) || "000000".equals(code)) && nt.length() >= 16 && !nt.contains(" ") && !nt.startsWith("{")) {
                s.lockToken = nt;
                s.tokenAt = System.currentTimeMillis();
                return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    /** Reads all rooms authorized to this account from getroom. */
    private static java.util.List<Session.Room> getRooms(String token) throws Exception {
        LinkedHashMap<String, String> f = new LinkedHashMap<>();
        f.put("logintype", "wx");
        f.put("token", token);
        JSONObject j = postJson(LOCK + "/app/build/1/getroom", f);
        String code = j.optString("resultCode");
        String msg = j.optString("resultMsg", "");
        if (!"0".equals(code)) {
            if (isTokenError(code, msg)) throw new TokenExpired();
            throw new Failure(msg.isEmpty() ? "读取门锁列表失败（" + code + "）" : msg);
        }
        JSONArray arr = j.optJSONArray("result");
        java.util.ArrayList<Session.Room> rooms = new java.util.ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject r = arr.optJSONObject(i);
                if (r == null) continue;
                String name = r.optString("roomname", "");
                String id = r.optString("roomid", "");
                if (id.isEmpty()) continue;
                rooms.add(new Session.Room(id, name));
            }
        }
        return rooms;
    }

    private static Session.Room findRoom(java.util.List<Session.Room> rooms, String id) {
        if (id == null || id.isEmpty()) return null;
        for (Session.Room r : rooms) if (id.equals(r.id)) return r;
        return null;
    }

    /** Updates s.rooms and the selected room from the server list. Returns false when the saved room disappeared and a choice is required. */
    private static boolean syncRooms(Session s, String token) throws Exception {
        java.util.List<Session.Room> rooms = getRooms(token);
        if (rooms.isEmpty()) throw new Failure("该账号名下没有可授权的门锁房间");
        s.rooms = new java.util.ArrayList<>(rooms);
        Session.Room cur = findRoom(rooms, s.roomId);
        if (cur == null) {
            if (rooms.size() == 1) {
                cur = rooms.get(0);
                s.roomId = cur.id;
                s.roomName = cur.name;
                return true;
            }
            return false;
        }
        s.roomId = cur.id;
        s.roomName = cur.name;
        return true;
    }

    /** Sends the remote-open order. Throws TokenExpired only when no order was created. */
    private static String remoteOpen(Session s, Stage stage) throws Exception {
        if (stage != null) stage.on("正在向门锁发送开门指令…");
        LinkedHashMap<String, String> f = new LinkedHashMap<>();
        f.put("logintype", "wx");
        f.put("token", s.lockToken);
        f.put("roomid", s.roomId);
        JSONObject j = postJson(LOCK + "/app/order/1/remoteopenbyid", f);
        String code = j.optString("resultCode");
        String msg = j.optString("resultMsg", "");
        if (!"0".equals(code)) {
            if (isTokenError(code, msg)) throw new TokenExpired();
            throw new Failure(msg.isEmpty() ? "开门请求被拒绝（" + code + "）" : msg);
        }
        JSONObject res = j.optJSONObject("result");
        String orderid = res == null ? "" : res.optString("orderid", "");
        if (orderid.isEmpty()) {
            String om = res == null ? "" : res.optString("ordermsg", "");
            throw new Failure(om.isEmpty() ? "开门请求被拒绝" : om);
        }
        return orderid;
    }

    /** Polls until resultstate == 1 (success) or -1 (failure). A silent refresh/auto-login keeps the same order. */
    private static Outcome waitResult(Session s, Context ctx, String orderid, Stage stage) throws Exception {
        boolean triedRefresh = false;
        for (int i = 0; i < POLL_MAX; i++) {
            Thread.sleep(POLL_INTERVAL_MS);
            LinkedHashMap<String, String> f = new LinkedHashMap<>();
            f.put("logintype", "wx");
            f.put("token", s.lockToken);
            f.put("orderid", orderid);
            JSONObject j = postJson(LOCK + "/app/order/3/getremoteopenresult", f);
            String code = j.optString("resultCode");
            String msg = j.optString("resultMsg", "");
            if ("0".equals(code)) {
                JSONObject res = j.optJSONObject("result");
                if (res != null) {
                    int state = res.optInt("resultstate", -99);
                    String rmsg = res.optString("resultmsg", "");
                    if (state == 1) return new Outcome(true, rmsg.isEmpty() ? "远程开门成功" : rmsg);
                    if (state == -1) return new Outcome(false, rmsg.isEmpty() ? "门锁拒绝开门" : rmsg);
                }
            } else if (isTokenError(code, msg)) {
                if (!triedRefresh) {
                    if (tryRefresh(s)) {
                        triedRefresh = true;
                    } else {
                        if (stage != null) stage.on("登录已过期，正在自动重新登录…");
                        if (autoLogin(s, ctx, stage)) triedRefresh = true;
                        else throw new TokenExpired();
                    }
                } else {
                    throw new TokenExpired();
                }
            }
            // state 0 / transient server message: keep polling until POLL_MAX
        }
        return new Outcome(false, "等待门锁回执超时，请确认门是否已打开");
    }

    // ------------------------------------------------------------------ helpers

    private static boolean isTokenError(String code, String msg) {
        if ("-1".equals(code)) return true;
        String m = msg == null ? "" : msg.toLowerCase(Locale.ROOT);
        return m.contains("token") || m.contains("登录过期") || m.contains("登陆过期");
    }

    private static String now() { return String.valueOf(System.currentTimeMillis()); }

    private static String networkMessage(Exception e) {
        if (e instanceof UnknownHostException) return "无法连接学校服务器，请检查网络";
        if (e instanceof SocketTimeoutException) return "网络超时，请稍后重试";
        if (e instanceof javax.net.ssl.SSLException) return "安全连接失败，请检查系统时间或网络";
        if (e instanceof JSONException) return "学校服务返回异常，请稍后重试";
        if (e instanceof IOException) return "网络异常，请检查网络后重试";
        return "操作失败，请稍后重试";
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static JSONObject postJson(String url, Map<String, String> form) throws Exception {
        byte[] b = postBytes(url, form);
        return new JSONObject(new String(b, StandardCharsets.UTF_8).trim());
    }

    private static byte[] postBytes(String url, Map<String, String> form) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : form.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(enc(e.getKey())).append('=').append(enc(e.getValue()));
        }
        byte[] body = sb.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(9000);
            c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            try (OutputStream os = c.getOutputStream()) { os.write(body); }
            int status = c.getResponseCode();
            InputStream is = status >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            if (is != null) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) >= 0) bo.write(buf, 0, n);
                is.close();
            }
            if (status != 200) throw new IOException("HTTP " + status);
            return bo.toByteArray();
        } finally {
            c.disconnect();
        }
    }
}
