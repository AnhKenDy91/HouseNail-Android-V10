package sk.housenail.manager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;

/** Pure account and notification guards. No network, Android state or mutation authority. */
final class R107ParityGuard {
    private R107ParityGuard() {}
    static String printOwnerKey(String scope){
        if(scope==null||!scope.startsWith("owner\n")||scope.substring(6).trim().isEmpty())return null;
        try{
            byte[] bytes=MessageDigest.getInstance("SHA-256")
                .digest(("hn.manager.print.pending.v1\n"+scope).getBytes(StandardCharsets.UTF_8));
            StringBuilder key=new StringBuilder();
            for(byte b:bytes)key.append(String.format(Locale.ROOT,"%02x",b&255));
            return key.toString();
        }catch(Exception e){return null;}
    }
    static boolean pendingLot(String id,int count){
        if(id==null||count<1||count>2000)return false;
        try{return UUID.fromString(id).toString().equalsIgnoreCase(id);}catch(RuntimeException e){return false;}
    }
    static boolean recentEvent(long createdAtSeconds,long nowSeconds){
        if(createdAtSeconds<=0||nowSeconds<=0)return false;
        return createdAtSeconds<=nowSeconds?nowSeconds-createdAtSeconds<=1800:
            createdAtSeconds-nowSeconds<=60;
    }
    private static boolean day(String value){
        if(value==null||!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))return false;
        try{return LocalDate.parse(value).toString().equals(value);}catch(RuntimeException e){return false;}
    }
    static boolean sameNewBooking(String expectedId,String eventId,String eventDay,String actualId,String actualDay,String status,boolean displayOnly){
        return !displayOnly&&expectedId!=null&&!expectedId.trim().isEmpty()&&expectedId.length()<=120&&
            expectedId.equals(eventId)&&expectedId.equals(actualId)&&day(eventDay)&&eventDay.equals(actualDay)&&"active".equals(status);
    }
}
