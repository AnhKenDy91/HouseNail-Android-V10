package sk.housenail.manager;

import android.content.Context;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.UUID;
import org.json.JSONObject;

/** One unresolved manual award per installation. Do not clear this on cache clear or logout.
 * No card ID, phone, QR or authentication secret is stored in this journal.
 */
final class R93VisitJournal {
    private static final String ALIAS="hn.manager.visit-journal.v1";
    private static final String AAD="hn-visit-journal-v1";
    private static File file;
    private static Pending active;
    static final class Pending {
        final String requestId,accountHash;
        Pending(String id,String hash){requestId=id;accountHash=hash;}
        boolean same(Pending other){return other!=null&&requestId.equals(other.requestId)&&accountHash.equals(other.accountHash);}
    }
    static synchronized void initialize(Context context){file=new File(context.getNoBackupFilesDir(),"hn_visit_pending_v1.bin");}
    private static boolean uuid(String value){try{return UUID.fromString(value).toString().equals(value);}catch(Exception e){return false;}}
    private static String hash(HNNativeSession.Ticket t)throws Exception{
        String identity=HNNativeSession.verifiedScope(t);
        if(identity==null||!HNNativeSession.isCurrent(t))throw new ApiClient.AuthException();
        byte[] raw=MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));
        StringBuilder b=new StringBuilder();for(byte v:raw)b.append(String.format(Locale.ROOT,"%02x",v&255));return b.toString();
    }
    static synchronized Pending read()throws Exception{
        if(file==null)throw new IllegalStateException("Nhật ký giao dịch chưa sẵn sàng.");
        if(!file.exists()&&!new File(file.getPath()+".bak").exists())return null;
        try{
            byte[] raw=HNSealedFiles.read(file,ALIAS,AAD);
            if(raw==null)throw new IllegalStateException();
            JSONObject j=new JSONObject(new String(raw,StandardCharsets.UTF_8));
            String id=j.getString("requestId"),hash=j.getString("accountHash");
            if(!uuid(id)||!hash.matches("[0-9a-f]{64}"))throw new IllegalStateException();
            return new Pending(id,hash);
        }catch(Exception e){throw new IllegalStateException("Không đọc được nhật ký giao dịch. Liên hệ chủ tiệm để kiểm tra; không ghi thêm lượt.");}
    }
    static synchronized boolean requiresRecovery(){try{return active!=null||read()!=null;}catch(Exception e){return true;}}
    static synchronized Pending begin(HNNativeSession.Ticket t)throws Exception{
        if(active!=null||read()!=null)throw new IllegalStateException("Đối chiếu giao dịch tích điểm trước khi ghi thêm.");
        Pending value=new Pending(UUID.randomUUID().toString(),hash(t));
        byte[] bytes=new JSONObject().put("requestId",value.requestId).put("accountHash",value.accountHash).toString().getBytes(StandardCharsets.UTF_8);
        HNSealedFiles.write(file,ALIAS,AAD,bytes);active=value;return value;
    }
    static synchronized Pending beginRecovery(HNNativeSession.Ticket t)throws Exception{
        if(active!=null)throw new IllegalStateException("Đang kiểm tra giao dịch trước đó.");
        Pending value=read();if(value==null)return null;
        if(!value.accountHash.equals(hash(t)))throw new IllegalStateException("Đăng nhập đúng tài khoản đã gửi giao dịch trước để đối chiếu.");
        active=value;return value;
    }
    static synchronized void finish(Pending p)throws Exception{
        if(p==null||!p.same(active)||!p.same(read()))throw new IllegalStateException("Nhật ký đã thay đổi. Hãy đối chiếu lại.");
        HNSealedFiles.erase(file);
        if(read()!=null)throw new IllegalStateException("Chưa đóng được nhật ký giao dịch.");
    }
    static synchronized void end(Pending p){if(p!=null&&p.same(active))active=null;}
}
