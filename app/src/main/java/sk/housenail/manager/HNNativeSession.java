package sk.housenail.manager;

import android.content.Context;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Native manager cookie, not WebView/website storage. No password is persisted. */
final class HNNativeSession {
    private static final String ALIAS = "hn.manager.native.session.v1";
    private static final String AAD = "HouseNail native session v1";
    private static File file;
    private static String token;
    private static String scope;
    private static long epoch = 0;
    private static boolean restoring;
    static synchronized boolean generationMatches(long value) { return epoch == value; }
    static synchronized boolean hasVerifiedIdentity() { return valid(token) && scope != null; }
    private HNNativeSession() {}

    static final class Ticket {
        final long epoch;
        final String cookie;
        Ticket(long epoch, String cookie) { this.epoch = epoch; this.cookie = cookie; }
    }

    static synchronized void initialize(Context context) {
        if (file != null) return;
        file = new File(context.getNoBackupFilesDir(), "hn_native_session.v1");
        try {
            byte[] data = HNSealedFiles.read(file, ALIAS, AAD);
            String candidate = data == null ? null : new String(data, StandardCharsets.UTF_8);
            if (valid(candidate)) { token = candidate; restoring = true; }
        } catch (Exception e) {
            HNSealedFiles.erase(file); token = null; restoring = false;
        }
    }
    static boolean valid(String t) { return t != null && t.matches("[A-Za-z0-9_-]{43}"); }
    static synchronized Ticket current() throws ApiClient.AuthException {
        if (!valid(token)) throw new ApiClient.AuthException();
        return new Ticket(epoch, "__Host-HNAdmin=" + token);
    }
    static synchronized boolean isCurrent(Ticket t) { return t != null && t.epoch == epoch && valid(token); }
    static synchronized boolean isCurrentCookie(Ticket t) {
        return isCurrent(t) && Objects.equals(t.cookie, "__Host-HNAdmin=" + token);
    }
    static synchronized String verifiedScope(Ticket t) {
        return isCurrent(t) ? scope : null;
    }
    static synchronized void verify(Ticket t, String identity) throws Exception {
        if (!isCurrent(t)) throw new Exception("Phiên đăng nhập đã thay đổi.");
        if (scope != null && !scope.equals(identity)) {
            invalidate();
            throw new ApiClient.AuthException();
        }
        scope = identity; restoring = false;
    }
    private static void eraseDisk() {
        if (file != null) HNSealedFiles.erase(file);
        try { HNSealedFiles.destroyKey(ALIAS); } catch (Exception ignored) {}
    }
    static synchronized void invalidate() {
        epoch++; token = null; scope = null; restoring = false; eraseDisk();
    }
    static synchronized long beginLogin() { invalidate(); return epoch; }
    static synchronized void cancelLogin(long generation) { if (epoch == generation) invalidate(); }
    static synchronized void finishLogin(long generation, String candidate) throws Exception {
        if (generation != epoch || !valid(candidate)) throw new Exception("Phiên đăng nhập không hợp lệ.");
        persist(candidate);
    }
    private static void persist(String value) throws Exception {
        if (file == null) throw new IllegalStateException("Local session storage unavailable");
        try {
            HNSealedFiles.write(file, ALIAS, AAD, value.getBytes(StandardCharsets.UTF_8));
            token = value;
        } catch (Exception e) {
            // Never restore a previous token from disk after a failed rotation.
            eraseDisk(); token = null; scope = null; epoch++;
            throw new Exception("Không lưu được phiên đăng nhập an toàn. Vui lòng đăng nhập lại.");
        }
    }
    static synchronized void renew(Ticket request, String value) throws Exception {
        if (!isCurrent(request)) throw new Exception("Phiên đăng nhập đã thay đổi.");
        if (isCurrentCookie(request) && valid(value) && !Objects.equals(token, value)) persist(value);
    }
    static synchronized Ticket detachIfCurrent(Ticket expected){
        if(!isCurrent(expected))return null;
        return detachForLogout();
    }
    static synchronized Ticket detachForLogout() {
        Ticket prior = valid(token) ? new Ticket(epoch, "__Host-HNAdmin=" + token) : null;
        invalidate();
        return prior;
    }
}
