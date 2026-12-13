package sk.housenail.manager;

import android.content.Context;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

/** R93 authenticated conditional reads. Disk candidates are NEVER served without a current server response. */
final class HNVerifiedCache {
    private static final String ALIAS="hn.manager.readcache.v1";
    private static final long AGE=R107SnapshotPolicy.SHORT_AGE;
    private static final long BUDGET=R107SnapshotPolicy.VERIFIED_BUDGET;
    private static final Set<String> DISK=new HashSet<>(Arrays.asList(
        "adminList","adminLoyaltyList","adminNoShowCustomerInfo","adminLoyaltyAccounting",
        "adminConfig","adminServiceDurations","adminCapacityConfig","adminBookingControl",
        "adminWebsiteAccessStatus","adminWebsiteNotice","adminOwnManagerPushPref","adminNoticePrefs",
        "adminCustomerAppUsage","adminReportOverviewCompare"));
    private static final String[] SENSITIVE={"token","password","secret","cookie","credential","proof","authorization","qr","requestid","phonehash","salt","recoverycode","otpcode"};
    private static File dir;
    private static long generation=0, next=0;
    private static final Map<String,Long> latest=new HashMap<>();
    static final class InvalidCache extends Exception {}
    static final class Ticket {
        final HNNativeSession.Ticket session;
        final String key,version;
        final JSONObject prior;
        final long generation,request,at;
        Ticket(HNNativeSession.Ticket s,String key,String version,JSONObject prior,long g,long r,long at){
            this.session=s;this.key=key;this.version=version;this.prior=prior;this.generation=g;this.request=r;this.at=at;
        }
    }
    static synchronized void initialize(Context c){dir=new File(c.getNoBackupFilesDir(),"hn_verified_reads_v1");}
    private static String sha(String value)throws Exception{
        byte[] bytes=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder b=new StringBuilder();for(byte v:bytes)b.append(String.format(Locale.ROOT,"%02x",v&255));return b.toString();
    }
    private static Object canonical(Object o)throws Exception {
        if(o instanceof JSONObject){
            JSONObject obj=(JSONObject)o;TreeSet<String> keys=new TreeSet<>();obj.keys().forEachRemaining(keys::add);
            JSONObject ordered=new JSONObject();for(String k:keys)ordered.put(k,canonical(obj.get(k)));return ordered;
        }
        if(o instanceof JSONArray){
            JSONArray a=(JSONArray)o,b=new JSONArray();for(int i=0;i<a.length();i++)b.put(canonical(a.get(i)));return b;
        }
        return o;
    }
    static boolean safeForDisk(Object value,int depth)throws Exception{
        if(depth>40)return false;
        if(value instanceof JSONObject){
            JSONObject j=(JSONObject)value;Iterator<String> it=j.keys();
            while(it.hasNext()){String k=it.next();Object v=j.get(k);
                String lower=k.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");
                for(String forbidden:SENSITIVE)if(lower.contains(forbidden)&&v!=JSONObject.NULL)return false;
                if(!safeForDisk(v,depth+1))return false;
            }
        }else if(value instanceof JSONArray){JSONArray a=(JSONArray)value;for(int i=0;i<a.length();i++)if(!safeForDisk(a.get(i),depth+1))return false;}
        return true;
    }
    private static boolean validVersion(String v){return v!=null&&v.matches("[0-9a-f]{64}");}
    private static boolean full(JSONObject e){return e!=null&&Boolean.TRUE.equals(e.opt("ok"))&&e.has("result")&&!e.isNull("result");}
    private static File file(String key){return new File(dir,key+".bin");}
    static synchronized Ticket begin(HNNativeSession.Ticket session,String action,JSONArray args){
        if(dir==null||!DISK.contains(action))return null;
        String scope=HNNativeSession.verifiedScope(session);
        if(scope==null)return null;
        try{
            String key=sha(scope+"\n"+action+"\n"+canonical(args).toString());long now=System.currentTimeMillis();
            long request=++next;latest.put(key,request);
            String version=null;JSONObject prior=null;long at=0;
            try{
                byte[] bytes=HNSealedFiles.read(file(key),ALIAS,key);
                if(bytes!=null){
                    JSONObject stored=new JSONObject(new String(bytes,StandardCharsets.UTF_8));
                    long saved=stored.getLong("at");String v=stored.getString("version");JSONObject e=stored.getJSONObject("envelope");
                    if(now-saved>=0&&now-saved<AGE&&validVersion(v)&&full(e)&&safeForDisk(e,0)){version=v;prior=e;at=saved;}
                    else HNSealedFiles.erase(file(key));
                }
            }catch(Exception e){HNSealedFiles.erase(file(key));}
            return new Ticket(session,key,version,prior,generation,request,at);
        }catch(Exception ignored){return null;}
    }
    private static boolean current(Ticket t){return t.generation==generation&&HNNativeSession.isCurrent(t.session)&&Objects.equals(latest.get(t.key),t.request);}
    static synchronized JSONObject resolve(Ticket t,JSONObject e,String version,String unchanged)throws InvalidCache{
        if(!HNNativeSession.isCurrent(t.session))throw new InvalidCache();
        if(version==null&&unchanged==null){discard(t);return e;}
        if(!validVersion(version)||(!"0".equals(unchanged)&&!"1".equals(unchanged)))throw new InvalidCache();
        JSONObject resolved=e;
        if("1".equals(unchanged)){
            if(t.prior==null||!Objects.equals(version,t.version)||!Boolean.TRUE.equals(e.opt("ok"))||!e.has("result")||!e.isNull("result"))throw new InvalidCache();
            resolved=t.prior;
        }else if(!full(e))throw new InvalidCache();
        if(current(t)){
            try{
                if(safeForDisk(resolved,0)){
                    long now=System.currentTimeMillis();
                    if(!"1".equals(unchanged)||now-t.at>=3600000){
                        byte[] bytes=new JSONObject().put("at",now).put("version",version).put("envelope",resolved).toString().getBytes(StandardCharsets.UTF_8);
                        if(bytes.length<=HNSealedFiles.MAX_BYTES){HNSealedFiles.write(file(t.key),ALIAS,t.key,bytes);prune();}
                    }
                }else HNSealedFiles.erase(file(t.key));
            }catch(Exception ignored){HNSealedFiles.erase(file(t.key));}
            latest.remove(t.key);
        }
        return resolved;
    }
    static synchronized void discard(Ticket t){if(current(t)){HNSealedFiles.erase(file(t.key));latest.remove(t.key);}}
    static synchronized void end(Ticket t){if(Objects.equals(latest.get(t.key),t.request))latest.remove(t.key);}
    private static File[] records(){File[] files=dir==null?null:dir.listFiles(f->f.isFile()&&f.getName().endsWith(".bin"));return files==null?new File[0]:files;}
    private static void prune(){
        File[] files=records();Arrays.sort(files,Comparator.comparingLong(File::lastModified).reversed());
        long sum=0,now=System.currentTimeMillis();int count=0;
        for(File f:files){long n=f.length();
            if(!R107SnapshotPolicy.fresh(f.lastModified(),now,AGE)||n<=0||count>=R107SnapshotPolicy.VERIFIED_COUNT||n>BUDGET-sum)HNSealedFiles.erase(f);
            else{sum+=n;count++;}
        }
    }
    static synchronized long[] summary(){long bytes=0,last=0,count=0,now=System.currentTimeMillis();for(File f:records()){long at=f.lastModified();if(now-at>=0&&now-at<AGE){bytes+=f.length();last=Math.max(last,at);count++;}}return new long[]{bytes,count,last};}
    static synchronized void clear(){generation++;latest.clear();for(File f:records())HNSealedFiles.erase(f);try{HNSealedFiles.destroyKey(ALIAS);}catch(Exception ignored){}}
}
