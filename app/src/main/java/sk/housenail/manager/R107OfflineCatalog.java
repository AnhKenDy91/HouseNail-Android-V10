package sk.housenail.manager;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Account-local discovery keys only. Never index a phone, card ID, or transport response. */
final class R107OfflineCatalog {
    private R107OfflineCatalog() {}
    static final int LIMIT=160;
    static boolean valid(String key){
        if(key==null||key.length()>60)return false;
        String[] parts=key.split(":",-1);
        try{
            if(parts.length==2&&parts[0].equals("calendar"))
                return LocalDate.parse(parts[1]).toString().equals(parts[1])&&parts[1].matches("[0-9]{4}-[0-9]{2}-[0-9]{2}");
            if(parts.length==2&&parts[0].equals("members"))
                return parts[1].matches("[1-9][0-9]{0,2}")&&Integer.parseInt(parts[1])<=100;
            if(parts.length==3&&(parts[0].equals("report")||parts[0].equals("staff-report"))){
                if(!parts[1].matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")||!parts[2].matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))return false;
                LocalDate from=LocalDate.parse(parts[1]),to=LocalDate.parse(parts[2]);
                long days=ChronoUnit.DAYS.between(from,to);
                return days>=0&&days<=365;
            }
        }catch(RuntimeException ignored){}
        return false;
    }
    static boolean allowed(String key,boolean staff){
        return valid(key)&&!(staff&&key.startsWith("report:"))&&!(!staff&&key.startsWith("staff-report:"));
    }
    static List<String> update(List<String> previous,String newest,boolean staff){
        LinkedHashSet<String> keys=new LinkedHashSet<>();
        if(allowed(newest,staff))keys.add(newest);
        for(String key:previous){
            if(keys.size()>=LIMIT)break;
            if(allowed(key,staff))keys.add(key);
        }
        return new ArrayList<>(keys);
    }
    static boolean historyRef(String value){return value!=null&&value.matches("[0-9a-f]{64}");}
}
