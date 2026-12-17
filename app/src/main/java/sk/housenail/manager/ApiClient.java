package sk.housenail.manager;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class ApiClient {
    static final String ORIGIN = "https://housenail.sk";
    static final String API = ORIGIN + "/api/admin";
    static final String AUTH = ORIGIN + "/api/hn-auth";
    static class AuthException extends Exception {
        AuthException() { super("LOGIN_REQUIRED"); }
    }
    static class RateLimitException extends Exception {
        final int seconds;
        RateLimitException(int seconds) { super("Tạm khóa đăng nhập vì thử quá nhiều lần."); this.seconds = seconds; }
    }

    String verifyOwnerSession() throws Exception { return verifiedSessionScope().split("\\n", 2)[0]; }
    String verifiedSessionScope() throws Exception {
        HNNativeSession.Ticket ticket = HNNativeSession.current();
        JSONObject response = authAction("session", new JSONObject(), ticket);
        Object email = response.opt("email"), role = response.opt("role");
        if (!(email instanceof String) || ((String)email).trim().isEmpty() ||
            !("owner".equals(role) || "staff".equals(role))) {
            throw new Exception("Máy chủ chưa xác nhận tài khoản và quyền truy cập.");
        }
        String scope = role + "\n" + ((String)email).trim().toLowerCase(Locale.ROOT);
        HNNativeSession.verify(ticket, scope);
        R93LocalStore.verified(ticket,scope);
        return scope;
    }

    void login(String email, String password, long generation) throws Exception {
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        if (!normalized.contains("@") || password.isEmpty()) throw new IllegalArgumentException("Vui lòng nhập email và mật khẩu.");
        String proof = makePasswordProof(normalized, password);
        HttpURLConnection conn = open(AUTH);
        try {
            write(conn, new JSONObject().put("action","login").put("email",normalized).put("password",proof));
            int code = conn.getResponseCode();
            if (code == 429) {
                int seconds = 0;
                try { seconds = new JSONObject(readAll(conn.getErrorStream())).optInt("retryAfterSeconds",0); } catch (Exception ignored) {}
                if (seconds < 1 || seconds > 900) {
                    try { seconds = Integer.parseInt(conn.getHeaderField("Retry-After")); } catch (Exception ignored) { seconds = 0; }
                }
                throw new RateLimitException(seconds >= 1 && seconds <= 900 ? seconds : 0);
            }
            if (code == 401) throw new Exception("Email hoặc mật khẩu không đúng.");
            if (code == 403) throw new Exception("Máy chủ từ chối yêu cầu đăng nhập.");
            if (code != 200) throw new Exception("Không thể đăng nhập HouseNail (HTTP " + code + ").");
            requireJson(conn);
            JSONObject response = new JSONObject(readAll(conn.getInputStream()));
            if (!Boolean.TRUE.equals(response.opt("ok"))) throw new Exception("Thông tin đăng nhập không hợp lệ.");
            String token = responseToken(conn);
            if (!HNNativeSession.valid(token)) throw new Exception("Máy chủ chưa cấp phiên đăng nhập native hợp lệ.");
            HNNativeSession.finishLogin(generation, token);
            String scope = verifiedSessionScope();
            if (!HNNativeSession.generationMatches(generation) || !scope.endsWith("\n" + normalized)) throw new Exception("Máy chủ trả tài khoản không đúng hoặc phiên đã thay đổi.");
        } finally { conn.disconnect(); }
    }

    boolean logoutOwnerSession() {
        HNNativeSession.Ticket ticket = HNNativeSession.detachForLogout();
        HNVerifiedCache.clear();
        R93LocalStore.invalidateGrant();
        R93LocalStore.clearData();
        return revokeDetached(ticket);
    }

    private boolean revokeDetached(HNNativeSession.Ticket ticket){
        if (ticket == null) return false;
        HttpURLConnection conn = null;
        try {
            conn = open(AUTH);
            conn.setRequestProperty("Cookie",ticket.cookie);
            write(conn,new JSONObject().put("action","logout"));
            if (conn.getResponseCode() != 200) return false;
            requireJson(conn);
            return Boolean.TRUE.equals(new JSONObject(readAll(conn.getInputStream())).opt("ok"));
        } catch (Exception ignored) { return false; }
        finally { if(conn!=null) conn.disconnect(); }
    }

    JSONObject call(String action, JSONArray args) throws Exception { return callInternal(action,args,true,null,null); }

    // Bind writes and their reconciliation reads to the initiating credential epoch.
    JSONObject callForSession(HNNativeSession.Ticket expected,String action,JSONArray args) throws Exception {
        if(expected==null)throw new AuthException();
        return callInternal(action,args,true,expected,null);
    }

    static class BookingRejected extends Exception {
        BookingRejected(String message) { super(message); }
    }

    static class ReportWarmingException extends Exception {
        ReportWarmingException(String message) { super(message); }
    }

    static class OptionalReadRejected extends Exception {
        OptionalReadRejected() { super("SMART_SYNC_INVALID"); }
    }

    JSONObject fullSmartRead(HNNativeSession.Ticket expected,String action,JSONArray args)throws Exception{
        if(expected==null||!HNCoreReadPolicyR105.supportsAction(action))
            throw new IllegalArgumentException("Invalid full read");
        return callInternal(action,args,false,expected,null);
    }

    // SmartSync is an explicit read-only wire protocol, never a mutation retry.
    JSONObject smartRead(HNNativeSession.Ticket expected,String action,JSONArray args,JSONArray tags)throws Exception{
        if(expected==null||!Arrays.asList("adminList","adminLoyaltyList","adminBookingConfig").contains(action)||tags==null||tags.length()>1000)
            throw new IllegalArgumentException("Invalid SmartSync request");
        HashSet<String> seen=new HashSet<>();
        for(int i=0;i<tags.length();i++){
            Object tag=tags.get(i);
            if(!(tag instanceof String)||!((String)tag).matches("[0-9a-f]{32}")||!seen.add((String)tag))
                throw new IllegalArgumentException("Invalid SmartSync tag");
        }
        return callInternal(action,args,false,expected,tags);
    }

    private JSONObject callInternal(String action, JSONArray args, boolean allowCache,HNNativeSession.Ticket expected,JSONArray tags) throws Exception {
        HNNativeSession.Ticket ticket = HNNativeSession.current();
        if(expected!=null&&!HNNativeSession.isCurrent(expected))throw new Exception("Phiên đăng nhập đã thay đổi.");
        JSONArray actual = args == null ? new JSONArray() : args;
        HNVerifiedCache.Ticket cache = allowCache ? HNVerifiedCache.begin(ticket,action,actual) : null;
        HttpURLConnection conn = open(API);
        boolean retryFull = false;
        try {
            conn.setRequestProperty("Cookie", ticket.cookie);
            JSONObject payload = new JSONObject().put("action",action).put("args",actual);
            if ("adminBookingCreateReceipt".equals(action)) {
                String prefix = "__Host-HNAdmin=";
                if (!ticket.cookie.startsWith(prefix)) throw new AuthException();
                payload.put("expectedManagementScope", HNBookingContractR10824.managementScope(ticket.cookie.substring(prefix.length())));
            }
            if (cache != null) payload.put("readCache", new JSONObject().put("version",1)
                .put("known",cache.version == null ? JSONObject.NULL : cache.version));
            if(tags!=null)payload.put("smartSync",new JSONObject().put("version",1).put("known",tags));
            ensureCurrent(ticket,200);
            write(conn,payload);
            int code=conn.getResponseCode();
            ensureCurrent(ticket,code);
            if (code==403) throw new Exception("Tài khoản không có quyền thực hiện yêu cầu này.");
            if (isAuthCode(code)) throw new AuthException();
            requireJson(conn);
            String body=readAll(code>=200 && code<300 ? conn.getInputStream() : conn.getErrorStream());
            ensureCurrent(ticket,code);
            JSONObject envelope=new JSONObject(body);
            if (code<200||code>=300||!Boolean.TRUE.equals(envelope.opt("ok"))) {
                String reason=envelope.optString("error","Máy chủ từ chối yêu cầu.");
                if(tags!=null&&HNCoreReadPolicyR105.optionalProtocolRejected(action,code,
                    envelope.optString("code",""),reason)) throw new OptionalReadRejected();
                String errorCode=envelope.optString("code","");
                if ("adminCreateBooking".equals(action) && Boolean.FALSE.equals(envelope.opt("ok")) &&
                    "SERVICE_DURATION_CHANGED".equals(errorCode) &&
                    ((code>=200 && code<300)||code==400||code==409||code==422))
                    throw new BookingRejected(reason);
                if(Arrays.asList("adminBusinessReportBundle","adminReportOverviewCompare").contains(action)&&
                    R105ReportRetry.INSTANCE.permits(errorCode,code))throw new ReportWarmingException(reason);
                if(errorCode.equals("PAPER_OPERATION_FAILED")){
                    String requestId=envelope.optString("requestId","");
                    if(requestId.matches("[0-9a-fA-F-]{36}"))reason += " · Mã lỗi: " + requestId;
                }
                throw new Exception(reason);
            }
            if (cache != null && code == 200) {
                try {
                    envelope=HNVerifiedCache.resolve(cache,envelope,conn.getHeaderField("X-HN-Read-Version"),
                        conn.getHeaderField("X-HN-Read-Unchanged"));
                } catch (HNVerifiedCache.InvalidCache e) {
                    HNVerifiedCache.discard(cache); retryFull=true;
                }
            }
            if (!retryFull) {
                if (!envelope.has("result")) throw new Exception("Máy chủ không trả dữ liệu.");
                renew(conn,ticket);
                ensureCurrent(ticket,code);
                Object result=envelope.get("result");
                return result instanceof JSONObject ? (JSONObject)result : new JSONObject().put("_value",result);
            }
        } finally { conn.disconnect(); if(cache!=null) HNVerifiedCache.end(cache); }
        // Only exact allowlisted reads can enter the full-read fallback.
        if (retryFull) { ensureCurrent(ticket,200); return callInternal(action,actual,false,ticket,null); }
        throw new Exception("Không đọc được phản hồi máy chủ.");
    }
    JSONArray callArray(String action, JSONArray args) throws Exception {
        JSONObject result=call(action,args);
        Object value=result.opt("_value");
        if(value instanceof JSONArray) return (JSONArray)value;
        throw new Exception("Dữ liệu API không phải danh sách.");
    }

    private static long passwordRetryUntil=0L;
    static synchronized int passwordRetryRemaining(){
        long left=passwordRetryUntil-android.os.SystemClock.elapsedRealtime();
        return (int)Math.max(0,Math.min(900,(left+999)/1000));
    }
    private static synchronized void passwordCooldown(int seconds){
        passwordRetryUntil=Math.max(passwordRetryUntil,android.os.SystemClock.elapsedRealtime()+seconds*1000L);
    }
    static class WrongPasswordException extends Exception {
        WrongPasswordException(){super("Mật khẩu hiện tại không đúng.");}
    }
    static class PasswordUncertainException extends Exception {
        PasswordUncertainException(){super("Chưa xác nhận được kết quả đổi mật khẩu. Hãy đăng nhập lại; không tự gửi lại yêu cầu.");}
    }

    JSONObject sessionManagement(HNNativeSession.Ticket expected,String action,JSONObject fields)throws Exception{
        if(expected==null||!Arrays.asList("listSessions","revokeSession","revokeOtherSessions").contains(action))
            throw new IllegalArgumentException("Invalid session action");
        ensureCurrent(expected,200);
        JSONObject data=fields==null?new JSONObject():new JSONObject(fields.toString());
        if("revokeSession".equals(action)&&!data.optString("sessionId").matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException("Invalid session ID");
        HNNativeSession.Ticket ticket=HNNativeSession.current();
        ensureCurrent(expected,200);
        return authAction(action,data,ticket);
    }

    void changeOwnPassword(HNNativeSession.Ticket expected,String current,String next)throws Exception{
        if(expected==null||current.isEmpty()||current.equals(next)||next.codePointCount(0,next.length())<12||next.codePointCount(0,next.length())>128)
            throw new IllegalArgumentException("Mật khẩu mới cần từ 12–128 ký tự và khác mật khẩu hiện tại.");
        if(passwordRetryRemaining()>0)throw new RateLimitException(passwordRetryRemaining());
        ensureCurrent(expected,200);
        String identity=verifiedSessionScope();
        ensureCurrent(expected,200);
        String[] parts=identity.split("\\n",2);
        if(parts.length!=2)throw new AuthException();
        JSONObject fields=new JSONObject().put("currentPassword",makePasswordProof(parts[1],current))
            .put("newPassword",makePasswordProof(parts[1],next));
        HNNativeSession.Ticket ticket=HNNativeSession.current();
        ensureCurrent(expected,200);
        try{
            JSONObject response=authAction("changePassword",fields,ticket);
            if(!parts[0].equals(response.opt("role"))||!parts[1].equals(response.optString("email").toLowerCase(Locale.ROOT)))
                throw new PasswordUncertainException();
            // Always detach immediately, including the older server's replacement credential.
            HNNativeSession.Ticket detached=HNNativeSession.detachIfCurrent(expected);
            if(detached==null)throw new PasswordUncertainException();
            if(!Boolean.TRUE.equals(response.opt("requiresLogin"))) revokeDetached(detached);
        }catch(WrongPasswordException|RateLimitException e){throw e;}
        catch(AuthException e){throw e;}
        catch(Exception e){
            HNNativeSession.detachIfCurrent(expected);
            throw new PasswordUncertainException();
        }
    }

    JSONObject staffAuthAction(String action, JSONObject fields) throws Exception {
        if (!Arrays.asList("staffList","staffAudit","staffActivity","staffCreate","staffSetDisabled","staffResetPassword").contains(action))
            throw new IllegalArgumentException("Unsupported staff action");
        return authAction(action,fields==null?new JSONObject():new JSONObject(fields.toString()),HNNativeSession.current());
    }

    private JSONObject authAction(String action,JSONObject payload,HNNativeSession.Ticket ticket) throws Exception {
        HttpURLConnection conn=open(AUTH);
        try {
            conn.setRequestProperty("Cookie",ticket.cookie);
            payload.put("action",action); ensureCurrent(ticket,200); write(conn,payload);
            int code=conn.getResponseCode();
            ensureCurrent(ticket,code);
            if("changePassword".equals(action)&&code==429){
                int seconds=0;
                try{seconds=new JSONObject(readAll(conn.getErrorStream())).optInt("retryAfterSeconds",0);}catch(Exception ignored){}
                if(seconds<1||seconds>900){try{seconds=Integer.parseInt(conn.getHeaderField("Retry-After"));}catch(Exception ignored){seconds=0;}}
                if(seconds<1||seconds>900)seconds=900;
                passwordCooldown(seconds);throw new RateLimitException(seconds);
            }
            if("changePassword".equals(action)&&code==401){
                JSONObject body=null;
                try{requireJson(conn);body=new JSONObject(readAll(conn.getErrorStream()));}catch(Exception ignored){}
                if(body!=null&&("CREDENTIALS".equals(body.optString("code"))||"Mật khẩu hiện tại không đúng.".equals(body.optString("error"))))throw new WrongPasswordException();
            }
            if(code==403)throw new Exception("Tài khoản không có quyền thực hiện yêu cầu này.");
            if(isAuthCode(code))throw new AuthException();
            requireJson(conn);
            JSONObject response=new JSONObject(readAll(code>=200&&code<300?conn.getInputStream():conn.getErrorStream()));
            ensureCurrent(ticket,code);
            if(code!=200||!Boolean.TRUE.equals(response.opt("ok"))) throw new Exception(response.optString("error","Chưa xác nhận được phiên HouseNail."));
            renew(conn,ticket);
            ensureCurrent(ticket,code);
            return response;
        } finally {conn.disconnect();}
    }
    static String makePasswordProof(String email, String password) throws Exception {
        String normalized = email.trim().toLowerCase(java.util.Locale.ROOT);
        if (password.isEmpty()) throw new IllegalArgumentException("Mật khẩu trống.");
        javax.crypto.spec.PBEKeySpec spec = new javax.crypto.spec.PBEKeySpec(password.toCharArray(),
            ("HouseNail-V265-client|" + normalized).getBytes(StandardCharsets.UTF_8), 310000, 256);
        byte[] bytes = null;
        try {
            bytes = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return android.util.Base64.encodeToString(bytes, android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
        } finally {
            spec.clearPassword();
            if (bytes != null) java.util.Arrays.fill(bytes, (byte) 0);
        }
    }


    private static void ensureCurrent(HNNativeSession.Ticket ticket,int code) throws Exception {
        if(!HNNativeSession.isCurrent(ticket) || (isAuthCode(code)&&!HNNativeSession.isCurrentCookie(ticket)))
            throw new Exception("Phiên đăng nhập đã thay đổi. Hãy tải lại dữ liệu.");
    }
    private static void renew(HttpURLConnection conn,HNNativeSession.Ticket ticket) throws Exception {
        String token=responseToken(conn);
        if(token!=null) HNNativeSession.renew(ticket,token);
    }
    private static String responseToken(HttpURLConnection conn) {
        for(Map.Entry<String,List<String>> h:conn.getHeaderFields().entrySet()) {
            if(h.getKey()==null||!h.getKey().equalsIgnoreCase("Set-Cookie")||h.getValue()==null)continue;
            for(String raw:h.getValue()){
                if(raw==null)continue;
                String[] parts=raw.split(";");
                if(!parts[0].trim().startsWith("__Host-HNAdmin="))continue;
                String value=parts[0].trim().substring("__Host-HNAdmin=".length());
                boolean secure=false,path=false,wrongDomain=false,expired=false;
                for(int i=1;i<parts.length;i++){
                    String attr=parts[i].trim();String lower=attr.toLowerCase(Locale.ROOT);
                    if(lower.equals("secure"))secure=true;
                    if(lower.equals("path=/"))path=true;
                    if(lower.startsWith("domain="))wrongDomain=true;
                    if(lower.startsWith("max-age="))try{expired=Long.parseLong(lower.substring(8))<=0;}catch(Exception e){expired=true;}
                }
                if(secure&&path&&!wrongDomain&&!expired&&HNNativeSession.valid(value))return value;
            }
        }
        return null;
    }
    private static HttpURLConnection open(String url)throws Exception{
        HttpURLConnection conn=(HttpURLConnection)new URL(url).openConnection();
        conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(25000);conn.setReadTimeout(35000);
        conn.setRequestMethod("POST");conn.setDoOutput(true);conn.setUseCaches(false);
        conn.setRequestProperty("Content-Type","application/json");conn.setRequestProperty("Accept","application/json");
        conn.setRequestProperty("Origin",ORIGIN);conn.setRequestProperty("X-HN-Client","android");
        return conn;
    }
    private static void requireJson(HttpURLConnection conn)throws Exception {
        String type=conn.getHeaderField("Content-Type");
        if(type==null||!type.toLowerCase(Locale.ROOT).contains("application/json"))throw new Exception("Máy chủ không trả dữ liệu JSON.");
    }
    private static boolean isAuthCode(int code){return code==301||code==302||code==303||code==307||code==308||code==401;}
    private static void write(HttpURLConnection conn,JSONObject payload)throws Exception{
        byte[] data=payload.toString().getBytes(StandardCharsets.UTF_8);
        try(OutputStream out=conn.getOutputStream()){out.write(data);}
    }
    private static String readAll(InputStream input)throws Exception{
        if(input==null)return "";
        try(InputStream in=input;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buffer=new byte[16384];int count,total=0;
            while((count=in.read(buffer))!=-1){total+=count;if(total>16*1024*1024)throw new IOException("Phản hồi quá lớn.");out.write(buffer,0,count);}
            return new String(out.toByteArray(),StandardCharsets.UTF_8);
        }
    }
}
