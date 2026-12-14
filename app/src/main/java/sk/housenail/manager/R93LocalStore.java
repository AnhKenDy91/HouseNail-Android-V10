package sk.housenail.manager;

import android.app.KeyguardManager;
import android.content.Context;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Account-scoped, bounded encrypted storage for transport candidates and sanitized display snapshots.
 *  Transport reads always require a verified online scope. Offline grants are local, not API credentials.
 */
final class R93LocalStore {
    private static final String ALIAS="hn.manager.r93.snapshots.v1";
    private static final String GRANT_ALIAS="hn.manager.r93.offline.grant.v1";
    private static final long GRANT_AGE=R107SnapshotPolicy.GRANT_AGE;
    private static File dir,grantFile;
    private static Context app;
    private static long generation=0L;
    static final class Grant {
        final String scope,digest;
        final long at;
        Grant(String scope,String digest,long at){this.scope=scope;this.digest=digest;this.at=at;}
        long expiresAt(){return at+GRANT_AGE;}
        boolean staff(){return scope.startsWith("staff\n");}
        boolean same(Grant other){return other!=null&&scope.equals(other.scope)&&digest.equals(other.digest)&&at==other.at;}
    }
    static synchronized void initialize(Context context){
        app=context.getApplicationContext();
        dir=new File(app.getNoBackupFilesDir(),"hn_r93_snapshots_v1");
        grantFile=new File(app.getNoBackupFilesDir(),"hn_r93_offline_grant_v1");
    }
    static synchronized long generation(){return generation;}
    private static boolean secureDevice(){
        KeyguardManager kg=app==null?null:(KeyguardManager)app.getSystemService(Context.KEYGUARD_SERVICE);
        return kg!=null&&kg.isDeviceSecure();
    }
    private static boolean validScope(String scope){
        return scope!=null&&(scope.startsWith("owner\n")||scope.startsWith("staff\n"))&&scope.indexOf('\n')<scope.length()-1;
    }
    private static String hash(String material)throws Exception{
        byte[] raw=MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8));
        StringBuilder text=new StringBuilder();for(byte b:raw)text.append(String.format(Locale.ROOT,"%02x",b&255));return text.toString();
    }
    private static String digest(HNNativeSession.Ticket t)throws Exception{
        return hash("hn-offline-display-v1:"+t.cookie);
    }
    private static Grant rawGrant(){
        if(grantFile==null)return null;
        try{
            byte[] data=HNSealedFiles.read(grantFile,GRANT_ALIAS,"hn-r93-offline-grant");
            if(data==null)return null;
            JSONObject j=new JSONObject(new String(data,StandardCharsets.UTF_8));
            return new Grant(j.getString("scope"),j.getString("digest"),j.getLong("at"));
        }catch(Exception e){return null;}
    }
    static synchronized void verified(HNNativeSession.Ticket expected,String scope){
        if(!HNNativeSession.isCurrent(expected)||!scope.equals(HNNativeSession.verifiedScope(expected)))return;
        if(!secureDevice()||!validScope(scope)||grantFile==null){invalidateGrant();return;}
        try{
            HNNativeSession.Ticket actual=HNNativeSession.current();
            if(!HNNativeSession.isCurrent(expected)||!scope.equals(HNNativeSession.verifiedScope(actual)))return;
            String value=digest(actual);long now=System.currentTimeMillis();Grant previous=rawGrant();
            if(previous!=null&&previous.scope.equals(scope)&&previous.digest.equals(value)&&now-previous.at>=0&&now-previous.at<300000)return;
            HNSealedFiles.write(grantFile,GRANT_ALIAS,"hn-r93-offline-grant",
                new JSONObject().put("scope",scope).put("digest",value).put("at",now).toString().getBytes(StandardCharsets.UTF_8));
        }catch(Exception e){invalidateGrant();}
    }
    static synchronized void invalidateGrant(){
        if(grantFile!=null)HNSealedFiles.erase(grantFile);
        try{HNSealedFiles.destroyKey(GRANT_ALIAS);}catch(Exception ignored){}
    }
    static synchronized Grant grant(){
        if(!secureDevice())return null;
        try{
            Grant g=rawGrant();HNNativeSession.Ticket ticket=HNNativeSession.current();
            if(g==null||!validScope(g.scope)||!g.digest.equals(digest(ticket)))return null;
            long age=System.currentTimeMillis()-g.at;
            if(age<0||age>=GRANT_AGE)return null;
            String verified=HNNativeSession.verifiedScope(ticket);
            if(verified!=null&&!verified.equals(g.scope))return null;
            return g;
        }catch(Exception e){return null;}
    }
    private static String slot(String scope,String key)throws Exception{return hash(scope+"\n"+key);}
    private static JSONObject read(String scope,String key){
        if(dir==null)return null;
        try{
            String id=slot(scope,key);
            File f=new File(dir,R107SnapshotPolicy.fileName(id,key));
            // Legacy snapshots retain their original seven-day policy until a verified refresh.
            // Never fall back to older data when a new-format record exists but fails validation.
            if(!f.isFile()&&R107SnapshotPolicy.longDisplay(key))f=new File(dir,id+".bin");
            byte[] data=HNSealedFiles.read(f,ALIAS,id);
            if(data==null)return null;
            JSONObject j=new JSONObject(new String(data,StandardCharsets.UTF_8));
            long now=System.currentTimeMillis();
            JSONObject value=j.getJSONObject("value");
            long maxAge=R107SnapshotPolicy.longDisplay(key)?R107SnapshotPolicy.fileAge(f.getName()):R107SnapshotPolicy.SHORT_AGE;
            if(!R107SnapshotPolicy.fresh(j.getLong("at"),now,maxAge)||!HNVerifiedCache.safeForDisk(value,0)){
                HNSealedFiles.erase(f);return null;
            }
            // Derived for UI expiry, not a persisted authority or server response.
            j.put("expiresAt",j.getLong("at")+maxAge);
            return j;
        }catch(Exception e){return null;}
    }
    static synchronized JSONObject transport(HNNativeSession.Ticket ticket,String key){
        String scope=HNNativeSession.verifiedScope(ticket);
        if(!validScope(scope))return null;
        JSONObject j=read(scope,"transport:"+key);
        return HNNativeSession.isCurrent(ticket)&&j!=null?j.optJSONObject("value"):null;
    }
    static synchronized JSONObject display(Grant grant,String key){
        if(grant==null||!grant.same(grant())||key==null)return null;
        if(grant.staff()&&(key.startsWith("report:")||key.startsWith("history:")))return null;
        if(!grant.staff()&&key.startsWith("staff-report:"))return null;
        JSONObject result=read(grant.scope,"display:"+key);
        // A logout or cookie rotation can occur while encrypted data is read.
        // Recheck the local grant before exposing any previous-account data.
        return grant.same(grant())?result:null;
    }
    static synchronized void saveTransport(HNNativeSession.Ticket ticket,long expectedGeneration,String key,JSONObject value){
        save(ticket,expectedGeneration,"transport:"+key,value);
    }
    static synchronized void saveDisplay(HNNativeSession.Ticket ticket,long expectedGeneration,String key,JSONObject value){
        if(generation!=expectedGeneration||!HNNativeSession.isCurrent(ticket))return;
        String scope=HNNativeSession.verifiedScope(ticket);
        if(!validScope(scope))return;
        boolean staff=scope.startsWith("staff\n");
        if(staff&&(key.startsWith("report:")||key.startsWith("history:")))return;
        if(!staff&&key.startsWith("staff-report:"))return;
        // A successful save already authenticated the existing bytes or sealed
        // the new record. Avoid decrypting and parsing that same payload again.
        if(!save(ticket,expectedGeneration,"display:"+key,value))return;
        if(R107OfflineCatalog.allowed(key,staff))try{
            if(generation!=expectedGeneration||!HNNativeSession.isCurrent(ticket))return;
            List<String> previous=new ArrayList<>();
            JSONObject entry=read(scope,"display:catalog");
            JSONArray entries=entry==null?null:entry.getJSONObject("value").optJSONArray("slots");
            if(entries!=null)for(int i=0;i<Math.min(entries.length(),R107OfflineCatalog.LIMIT);i++)previous.add(entries.optString(i));
            List<String> next=R107OfflineCatalog.update(previous,key,staff);
            save(ticket,expectedGeneration,"display:catalog",new JSONObject().put("slots",new JSONArray(next)));
        }catch(Exception ignored){}
    }
    static synchronized List<String> savedSlots(Grant g,String prefix){
        List<String> result=new ArrayList<>();
        if(g==null||!g.same(grant())||prefix==null)return result;
        if(!Arrays.asList("calendar:","members:","report:","staff-report:").contains(prefix))return result;
        if((g.staff()&&prefix.equals("report:"))||(!g.staff()&&prefix.equals("staff-report:")))return result;
        try{
            JSONObject index=read(g.scope,"display:catalog");
            JSONArray entries=index==null?null:index.getJSONObject("value").optJSONArray("slots");
            if(entries!=null)for(int i=0;i<Math.min(entries.length(),R107OfflineCatalog.LIMIT);i++){
                String key=entries.optString(i);
                if(!key.startsWith(prefix)||!R107OfflineCatalog.allowed(key,g.staff()))continue;
                String diskKey="display:"+key;
                String id=slot(g.scope,diskKey);
                File f=new File(dir,R107SnapshotPolicy.fileName(id,diskKey));
                if(!f.isFile()&&R107SnapshotPolicy.longDisplay(diskKey))f=new File(dir,id+".bin");
                if(f.isFile()&&R107SnapshotPolicy.fresh(f.lastModified(),System.currentTimeMillis(),R107SnapshotPolicy.fileAge(f.getName())))result.add(key);
            }
        }catch(Exception ignored){}
        return g.same(grant())?result:new ArrayList<>();
    }
    // A member display row may link to an already saved owner history without storing a phone.
    static synchronized String historyReference(HNNativeSession.Ticket ticket,String normalized){
        String scope=HNNativeSession.verifiedScope(ticket);
        if(!HNNativeSession.isCurrent(ticket)||!validScope(scope)||!scope.startsWith("owner\n")||normalized==null||!normalized.matches("[0-9]{7,15}"))return null;
        try{return slot(scope,"display:history:"+normalized);}catch(Exception e){return null;}
    }
    static synchronized JSONObject historyByReference(Grant g,String reference){
        if(g==null||g.staff()||!g.same(grant())||!R107OfflineCatalog.historyRef(reference)||dir==null)return null;
        try{
            File f=new File(dir,reference+".long.bin");
            byte[] data=HNSealedFiles.read(f,ALIAS,reference);
            if(data==null)return null;
            JSONObject j=new JSONObject(new String(data,StandardCharsets.UTF_8));
            // New-format record must explicitly bind its history type and account to the ciphertext.
            if(!"owner-history".equals(j.optString("kind"))||!hash("hn-history-scope-v1:"+g.scope).equals(j.optString("scopeProof")))return null;
            if(!R107SnapshotPolicy.fresh(j.getLong("at"),System.currentTimeMillis(),R107SnapshotPolicy.DISPLAY_AGE)||
                !HNVerifiedCache.safeForDisk(j.getJSONObject("value"),0))return null;
            j.put("expiresAt",j.getLong("at")+R107SnapshotPolicy.DISPLAY_AGE);
            return g.same(grant())?j:null;
        }catch(Exception e){return null;}
    }
    // True means a fresh authenticated record survived the storage quota.
    private static boolean save(HNNativeSession.Ticket ticket,long expectedGeneration,String key,JSONObject value){
        if(dir==null||generation!=expectedGeneration||!HNNativeSession.isCurrent(ticket))return false;
        String scope=HNNativeSession.verifiedScope(ticket);if(!validScope(scope))return false;
        try{
            if(!HNVerifiedCache.safeForDisk(value,0)){remove(ticket,key);return false;}
            String id=slot(scope,key);File f=new File(dir,R107SnapshotPolicy.fileName(id,key));long now=System.currentTimeMillis();
            JSONObject envelope=new JSONObject().put("at",now).put("value",value);
            boolean ownerHistory=scope.startsWith("owner\n")&&key.matches("display:history:[0-9]{7,15}");
            if(ownerHistory)envelope.put("kind","owner-history").put("scopeProof",hash("hn-history-scope-v1:"+scope));
            byte[] raw=envelope.toString().getBytes(StandardCharsets.UTF_8);
            if(raw.length>HNSealedFiles.MAX_BYTES){remove(ticket,key);return false;}
            JSONObject prior=read(scope,key);
            if(prior!=null&&f.isFile()&&(!ownerHistory||"owner-history".equals(prior.optString("kind")))&&
                now-prior.optLong("at")<3600000&&prior.getJSONObject("value").toString().equals(value.toString()))
                return generation==expectedGeneration&&HNNativeSession.isCurrent(ticket);
            if(!HNNativeSession.isCurrent(ticket)||generation!=expectedGeneration)return false;
            HNSealedFiles.write(f,ALIAS,id,raw);
            if(R107SnapshotPolicy.longDisplay(key))HNSealedFiles.erase(new File(dir,id+".bin"));
            prune();
            return f.isFile()&&generation==expectedGeneration&&HNNativeSession.isCurrent(ticket);
        }catch(Exception ignored){return false;}
    }
    private static void remove(HNNativeSession.Ticket ticket,String key){
        String scope=HNNativeSession.verifiedScope(ticket);
        if(dir==null||!validScope(scope))return;
        try{
            String id=slot(scope,key);
            HNSealedFiles.erase(new File(dir,id+".bin"));
            if(R107SnapshotPolicy.longDisplay(key))HNSealedFiles.erase(new File(dir,R107SnapshotPolicy.fileName(id,key)));
        }catch(Exception ignored){}
    }
    static synchronized void discardTransport(HNNativeSession.Ticket ticket,long expectedGeneration,String key){
        if(generation==expectedGeneration)remove(ticket,"transport:"+key);
    }
    private static File[] files(){
        File[] list=dir==null?null:dir.listFiles(f->f.isFile()&&f.getName().endsWith(".bin"));return list==null?new File[0]:list;
    }
    private static void prune(){
        File[] files=files();Arrays.sort(files,Comparator.comparingLong(File::lastModified).reversed().thenComparing(File::getName));
        long sum=0;int count=0;long now=System.currentTimeMillis();
        for(File f:files){long n=f.length();
            if(!R107SnapshotPolicy.retain(f.lastModified(),now,f.getName(),n,sum,count))HNSealedFiles.erase(f);
            else{sum+=n;count++;}}
    }
    static synchronized long[] summary(){
        prune();long bytes=0,count=0,at=0;for(File f:files()){bytes+=f.length();count++;at=Math.max(at,f.lastModified());}
        return new long[]{bytes,count,at};
    }
    static synchronized void clearData(){
        generation++;for(File f:files())HNSealedFiles.erase(f);
        try{HNSealedFiles.destroyKey(ALIAS);}catch(Exception ignored){}
    }
}
