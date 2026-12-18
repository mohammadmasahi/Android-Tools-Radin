package app.naghola.proxy;

import android.content.Context;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class UiText {
    static final String[] LANGUAGES={"فارسی","English","Русский","简体中文","العربية","Türkçe"};
    static final String[] TAGS={"fa","en","ru","zh-CN","ar","tr"};
    final Locale locale;
    final String tag;
    private final Map<String,String> strings=new HashMap<>();

    UiText(Context context,String tag) {
        this.tag=tag;
        locale=Locale.forLanguageTag(tag);
        int column=java.util.Arrays.asList(TAGS).indexOf(tag);
        if(column<=0)return;
        try(BufferedReader rows=new BufferedReader(new InputStreamReader(context.getAssets().open("interface.tsv"),StandardCharsets.UTF_8))){
            for(String line;(line=rows.readLine())!=null;){
                String[] parts=line.split("\\t",-1);
                if(parts.length<=1)continue;
                String value=parts.length>column&&!parts[column].isEmpty()?parts[column]:parts[1];
                strings.put(getKey(parts[0]),getKey(value));
            }
        }catch(java.io.IOException ignored){}
    }

    private static String getKey(String text){return text.replace("\\n","\n");}
    boolean rtl(){return tag.equals("fa")||tag.equals("ar");}
    String get(String text) {
        if(text==null)return "";
        String exact=strings.get(text);
        if(exact!=null)return exact;
        for(String suffix:new String[]{"  ›","…","."})if(text.endsWith(suffix)){
            String base=strings.get(text.substring(0,text.length()-suffix.length()));
            if(base!=null)return base+suffix;
        }
        return text;
    }
}
