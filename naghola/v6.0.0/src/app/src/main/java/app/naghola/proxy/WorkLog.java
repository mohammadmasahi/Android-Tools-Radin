package app.naghola.proxy;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

final class WorkLog {
    private static final int LIMIT=320;
    private final File path;
    private final SharedPreferences preferences;

    WorkLog(Context context){
        path=new File(context.getFilesDir(),"activity-log.txt");
        preferences=context.getSharedPreferences("naghola",Context.MODE_PRIVATE);
    }

    synchronized List<String> read(){
        try{
            if(!path.isFile())return new ArrayList<>();
            return Files.readAllLines(path.toPath(),StandardCharsets.UTF_8);
        }catch(Exception failure){return new ArrayList<>();}
    }

    synchronized void event(String code,String fields){
        if(!preferences.getBoolean("activityLog",true))return;
        if(!code.matches("[A-Z_]{1,28}")||!fields.matches("[a-zA-Z0-9_ =./%-]{0,135}"))return;
        try{
            List<String> log=read();
            String stamp=DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(ZonedDateTime.now().withNano(0));
            log.add(stamp+"  "+code+(fields.isEmpty()?"":"  "+fields));
            if(log.size()>LIMIT)log.subList(0,log.size()-LIMIT).clear();
            android.util.AtomicFile file=new android.util.AtomicFile(path);
            java.io.FileOutputStream out=file.startWrite();
            try{out.write(String.join("\n",log).getBytes(StandardCharsets.UTF_8));file.finishWrite(out);}
            catch(java.io.IOException failed){file.failWrite(out);}
        }catch(Exception ignored){}
    }

    synchronized void clear(){new android.util.AtomicFile(path).delete();}
}
