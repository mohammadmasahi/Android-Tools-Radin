package app.naghola.proxy;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

final class TelegramSession {
    private static TelegramSession singleton;
    private final Context app;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ConcurrentHashMap<String,CompletableFuture<JSONObject>> requests=new ConcurrentHashMap<>();
    private TdLibrary.API nativeApi;
    private int id;
    private volatile String authorization="";
    private volatile boolean collecting;
    private volatile boolean cancelled;
    private volatile String notice="";
    private Consumer<String> callback;

    static synchronized TelegramSession get(Context context){
        if(singleton==null)singleton=new TelegramSession(context.getApplicationContext());
        return singleton;
    }

    private TelegramSession(Context context){app=context;}
    void observe(Consumer<String> listener){callback=listener;if(listener!=null)listener.accept(authorization);}
    String notice(){return notice;}
    boolean busy(){return collecting;}
    boolean active(){return "authorizationStateReady".equals(authorization);}

    synchronized void open() {
        if(nativeApi!=null)return;
        nativeApi=TdLibrary.load(app);
        id=nativeApi.td_create_client_id();
        send("getAuthorizationState",null);
        NetworkScope.threads("naghola-tdlib").newThread(this::receive).start();
    }

    void credentials(int api,String hash)throws Exception{
        if(api<1||!hash.matches("[0-9a-fA-F]{32}"))throw new IllegalArgumentException();
        SecureValues.set(app,"tg-app-id",Integer.toString(api));
        SecureValues.set(app,"tg-app-hash",hash);
        open();
        if(authorization.equals("authorizationStateWaitTdlibParameters"))parameters();
    }

    private void parameters() {
        try {
            String api=SecureValues.get(app,"tg-app-id","");
            String hash=SecureValues.get(app,"tg-app-hash","");
            if(api.isEmpty()||hash.isEmpty())return;
            String secret=SecureValues.get(app,"tg-database","");
            if(secret.isEmpty()){
                byte[] random=new byte[32];new java.security.SecureRandom().nextBytes(random);
                secret=java.util.Base64.getEncoder().encodeToString(random);
                SecureValues.set(app,"tg-database",secret);
            }
            java.io.File profile=new java.io.File(app.getNoBackupFilesDir(),"telegram-session");
            send("setTdlibParameters",new JSONObject().put("api_id",Integer.parseInt(api)).put("api_hash",hash)
                    .put("database_directory",profile.getAbsolutePath()).put("files_directory",new java.io.File(profile,"files").getAbsolutePath())
                    .put("database_encryption_key",secret).put("system_language_code","en")
                    .put("device_model",android.os.Build.MODEL).put("system_version",android.os.Build.VERSION.RELEASE)
                    .put("application_version","6.0.0").put("use_message_database",true)
                    .put("use_chat_info_database",true).put("use_file_database",false).put("use_secret_chats",false));
        }catch(Exception invalid){update("تنظیمات Telegram API نامعتبر است.");}
    }

    void answer(String text){
        try {
            switch(authorization){
                case "authorizationStateWaitPhoneNumber": send("setAuthenticationPhoneNumber",new JSONObject().put("phone_number",text));break;
                case "authorizationStateWaitCode": send("checkAuthenticationCode",new JSONObject().put("code",text));break;
                case "authorizationStateWaitPassword": send("checkAuthenticationPassword",new JSONObject().put("password",text));break;
                case "authorizationStateWaitEmailAddress": send("setAuthenticationEmailAddress",new JSONObject().put("email_address",text));break;
                case "authorizationStateWaitEmailCode": send("checkAuthenticationEmailCode",
                        new JSONObject().put("code",new JSONObject().put("@type","emailAddressAuthenticationCode").put("code",text)));break;
                default:break;
            }
        }catch(Exception invalid){update("دادهٔ ورود پذیرفته نشد.");}
    }

    String state(){return authorization;}

    void logout(){send("logOut",null);}

    private void receive(){
        while(true){
            try {
                String raw=nativeApi.td_receive(1.0);
                if(raw==null)continue;
                JSONObject event=new JSONObject(raw);
                String extra=event.optString("@extra");
                CompletableFuture<JSONObject> waiting=requests.remove(extra);
                if(waiting!=null){waiting.complete(event);continue;}
                String type=event.optString("@type");
                if(type.equals("updateAuthorizationState"))authorize(event.getJSONObject("authorization_state"));
                else if(type.startsWith("authorizationState"))authorize(event);
                else if(type.equals("error"))update("تلگرام درخواست ورود را نپذیرفت. وضعیت ورود را بررسی کنید.");
            }catch(Exception error){try{Thread.sleep(1000);}catch(InterruptedException stopped){return;}}
        }
    }

    private void authorize(JSONObject state){
        authorization=state.optString("@type");
        if(authorization.equals("authorizationStateWaitTdlibParameters"))parameters();
        if(authorization.equals("authorizationStateClosed")){
            id=nativeApi.td_create_client_id();
            send("getAuthorizationState",null);
        }
        update("");
    }

    private void update(String value){
        notice=value;
        ui.post(()->{if(callback!=null)callback.accept(authorization);});
    }

    private void send(String type,JSONObject args){
        try {
            JSONObject request=args==null?new JSONObject():args;
            nativeApi.td_send(id,request.put("@type",type).toString());
        }catch(Exception ignored){}
    }

    private JSONObject request(String type,JSONObject args)throws Exception{
        String tag=UUID.randomUUID().toString();
        CompletableFuture<JSONObject> promise=new CompletableFuture<>();
        requests.put(tag,promise);
        try {
            send(type,args.put("@extra",tag));
            JSONObject response=promise.get(23,TimeUnit.SECONDS);
            if(response.optString("@type").equals("error")&&response.optInt("code")==429)throw new IllegalStateException("flood-wait");
            return response;
        }finally{requests.remove(tag);}
    }

    void collect(int messages,int cap,Consumer<List<SeasonEntry>> result){
        if(collecting||!active())return;
        collecting=true;
        cancelled=false;
        NetworkScope.threads("naghola-telegram-history").newThread(()->{
            LinkedHashMap<String,SeasonEntry> dedup=new LinkedHashMap<>();
            boolean fail=false;
            try {
                JSONObject main=new JSONObject().put("@type","chatListMain");
                JSONObject archive=new JSONObject().put("@type","chatListArchive");
                for(JSONObject list:new JSONObject[]{main,archive}){
                    for(int i=0;i<10;i++){
                        if(!collecting)break;
                        JSONObject pulled=request("loadChats",new JSONObject().put("chat_list",list).put("limit",100));
                        if(pulled.optString("@type").equals("error"))break;
                    }
                    JSONArray chats=request("getChats",new JSONObject().put("chat_list",list).put("limit",1000)).optJSONArray("chat_ids");
                    if(chats==null)continue;
                    for(int i=0;i<chats.length()&&collecting&&dedup.size()<cap;i++)
                        readChannel(chats.getLong(i),messages,cap,dedup);
                }
            }catch(Exception error){fail=true;}
            finally{
                collecting=false;
                update(fail?"دریافت تلگرام کامل نشد. اگر تلگرام محدودیت زمانی داده، بعداً دوباره تلاش کنید.":"دریافت متن کانال‌ها پایان یافت.");
                if(!cancelled)ui.post(()->result.accept(new ArrayList<>(dedup.values())));
            }
        }).start();
    }

    private void readChannel(long id,int budget,int cap,LinkedHashMap<String,SeasonEntry> into)throws Exception{
        JSONObject chat=request("getChat",new JSONObject().put("chat_id",id));
        JSONObject kind=chat.optJSONObject("type");
        if(kind==null||!kind.optBoolean("is_channel"))return;
        long from=0;
        int read=0;
        String name=chat.optString("title","Telegram").replaceAll("[\\p{Cntrl}\\p{Cf}]","");
        while(collecting&&into.size()<cap&&(budget==0||read<budget)){
            JSONArray batch=request("getChatHistory",new JSONObject().put("chat_id",id).put("from_message_id",from)
                    .put("offset",0).put("limit",budget==0?100:Math.min(100,budget-read)).put("only_local",false)).optJSONArray("messages");
            if(batch==null||batch.length()==0)break;
            long previous=from;
            for(int i=0;i<batch.length()&&into.size()<cap;i++){
                JSONObject msg=batch.getJSONObject(i);
                long number=msg.optLong("id");
                if(number==previous)continue;
                from=number;
                read++;
                add(fromMessage(msg),name,into,cap);
            }
            if(previous==from)break;
        }
    }

    static String fromMessage(JSONObject msg)throws Exception{
        StringBuilder text=new StringBuilder();
        JSONObject content=msg.optJSONObject("content");
        JSONObject words=content==null?null:content.optJSONObject("text");
        if(words==null && content!=null)words=content.optJSONObject("caption");
        if(words!=null){text.append(words.optString("text"));appendEntities(text,words.optJSONArray("entities"));}
        JSONObject markup=msg.optJSONObject("reply_markup");
        JSONArray rows=markup==null?null:markup.optJSONArray("rows");
        if(rows!=null)for(int r=0;r<rows.length();r++){
            JSONArray buttons=rows.optJSONArray(r);if(buttons==null)continue;
            for(int i=0;i<buttons.length();i++){
                JSONObject type=buttons.getJSONObject(i).optJSONObject("type");
                if(type!=null&&type.optString("@type").equals("inlineKeyboardButtonTypeUrl"))appendUrl(text,type.optString("url"));
            }
        }
        return text.toString();
    }

    private static void appendUrl(StringBuilder text,String value) {
        text.append('\n').append(value);
        android.net.Uri uri=android.net.Uri.parse(value);
        if("t.me".equals(uri.getHost())&&"/share/url".equals(uri.getPath())){
            String actual=uri.getQueryParameter("url");
            if(actual!=null)text.append('\n').append(actual);
        }
    }

    private static void appendEntities(StringBuilder text,JSONArray entities)throws Exception{
        if(entities==null)return;
        for(int i=0;i<entities.length();i++){
            JSONObject type=entities.getJSONObject(i).optJSONObject("type");
            if(type!=null&&type.optString("@type").equals("textEntityTypeTextUrl"))appendUrl(text,type.optString("url"));
        }
    }

    private static void add(String raw,String provider,LinkedHashMap<String,SeasonEntry> matches,int size)throws Exception{
        ProxySources.Feed synthetic=new ProxySources.Feed(false,"SUB",provider,"https://t.me");
        for(SeasonEntry row:SeasonSources.parse(synthetic,raw)){
            if(matches.size()>=size)return;
            matches.putIfAbsent(EntryIdentity.key(row),row);
        }
    }

    void stopReading(){cancelled=true;collecting=false;}
}
