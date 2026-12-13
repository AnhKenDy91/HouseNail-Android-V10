package sk.housenail.manager;

/** R107 offline retention is independent of the authenticated offline grant.
 *  Android splits the iOS 64 MiB/256-record budget across its two encrypted stores. */
final class R107SnapshotPolicy {
    private R107SnapshotPolicy() {}
    static final long DAY = 24L*60*60*1000;
    static final long SHORT_AGE=7*DAY;
    static final long DISPLAY_AGE=30*DAY;
    static final long GRANT_AGE=DAY;
    static final long TOTAL_BUDGET=64L*1024*1024;
    static final int TOTAL_COUNT=256;
    static final long VERIFIED_BUDGET=8L*1024*1024;
    static final int VERIFIED_COUNT=24;
    static final long LOCAL_BUDGET=TOTAL_BUDGET-VERIFIED_BUDGET;
    static final int LOCAL_COUNT=TOTAL_COUNT-VERIFIED_COUNT;
    static boolean longDisplay(String key){
        return key!=null&&(key.equals("display:catalog")||key.equals("display:members")||key.startsWith("display:members:")||
            key.startsWith("display:report:")||key.startsWith("display:staff-report:")||key.startsWith("display:history:"));
    }
    static String fileName(String hashedKey,String key){
        return hashedKey+(longDisplay(key)?".long.bin":".bin");
    }
    static long fileAge(String name){return name.endsWith(".long.bin")?DISPLAY_AGE:SHORT_AGE;}
    static boolean fresh(long saved,long now,long limit){
        return saved>0&&now>=saved&&now-saved<limit;
    }
    static boolean retain(long saved,long now,String name,long bytes,long used,int count){
        return fresh(saved,now,fileAge(name))&&bytes>0&&used>=0&&used<=LOCAL_BUDGET&&
            bytes<=LOCAL_BUDGET-used&&count>=0&&count<LOCAL_COUNT;
    }
}
