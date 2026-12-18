package app.naghola.proxy;

import android.content.Context;
import org.json.JSONObject;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

final class TelegramPublish {
    static int verified(Context context,Season session,NetworkRoute route,WorkLog log) {
        String token=SecureValues.get(context,"tg-bot","");
        String channel=SecureValues.get(context,"tg-target","");
        if(!token.matches("[0-9]{5,20}:[A-Za-z0-9_-]{20,100}")||!channel.matches("-[0-9]{5,22}"))return 0;
        var ledger=context.getSharedPreferences("published-configs",Context.MODE_PRIVATE);
        if(ledger.getLong("pausedUntil",0)>System.currentTimeMillis())return 0;
        int confirmed=0;
        long before=0;
        for(SeasonEntry item:session.rows){
            if(!item.reachable()||!item.protocolChecked()||item.isFile()||item.payload.isEmpty()||item.payload.length()>3500)continue;
            if(!session.policy.region.isEmpty()&&!session.policy.region.equals(item.region))continue;
            String identity=channel+"_"+EntryIdentity.hash(item);
            if(ledger.contains(identity))continue;
            long elapsed=android.os.SystemClock.elapsedRealtime();
            try{
                if(Thread.currentThread().isInterrupted())break;
                if(before>elapsed)Thread.sleep(before-elapsed);
                if(!route.unchanged(NetworkRoute.read(context,false),false))break;
                String operator=route.carrier.label;
                if(route.transport==NetworkRoute.Transport.MOBILE) {
                    android.telephony.TelephonyManager phone=context.getSystemService(android.telephony.TelephonyManager.class);
                    try {
                        String observed=phone==null?"":phone.getNetworkOperatorName();
                        if(observed!=null&&!observed.isBlank())operator=observed.replaceAll("[\\p{Cntrl}\\p{Cf}]","");
                    }catch(RuntimeException ignored){}
                }
                String radio=route.radio==0?"":route.radio+"G";
                String text="کانفیگ فعال\n"+item.type+"\nمسیر "+route.label()+"\nاپراتور "+operator+" "+radio
                        +(item.region.isEmpty()?"":"\nریجن "+item.region)+"\n\n"+item.payload;
                if(text.length()>4000)continue;
                JSONObject payload=new JSONObject().put("chat_id",channel).put("text",text)
                        .put("link_preview_options",new JSONObject().put("is_disabled",true));
                // Reserve the identity before sending. Ambiguous transport errors must not cause another post.
                if(!ledger.edit().putString(identity,"pending").commit())break;
                JSONObject reply=send(token,payload);
                if(reply.optBoolean("ok")){
                    ledger.edit().putString(identity,"sent").apply();
                    confirmed++;
                    before=android.os.SystemClock.elapsedRealtime()+3200;
                }else{
                    ledger.edit().remove(identity).apply();
                    if(reply.optInt("error_code")==429){
                        JSONObject limits=reply.optJSONObject("parameters");
                        int seconds=limits==null?60:Math.min(86400,Math.max(1,limits.optInt("retry_after",60)));
                        context.getSharedPreferences("published-configs",Context.MODE_PRIVATE).edit()
                                .putLong("pausedUntil",System.currentTimeMillis()+seconds*1000L).apply();
                        log.event("BOT_RATE_LIMIT","seconds="+seconds);
                    }
                    break;
                }
            }catch(InterruptedException stopped){Thread.currentThread().interrupt();break;}
            catch(Exception ambiguous){log.event("BOT_UNCONFIRMED","");break;}
        }
        log.event("BOT_POSTS","count="+confirmed);
        return confirmed;
    }

    private static JSONObject send(String token,JSONObject request)throws Exception{
        java.net.URL endpoint=new java.net.URL("https://api.telegram.org/bot"+token+"/sendMessage");
        java.net.HttpURLConnection connection=(java.net.HttpURLConnection)endpoint.openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(11000);
        connection.setReadTimeout(17000);
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type","application/json; charset=utf-8");
        connection.setDoOutput(true);
        try{
            byte[] data=request.toString().getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(data.length);
            try(java.io.OutputStream out=connection.getOutputStream()){out.write(data);}
            int status=connection.getResponseCode();
            InputStream source=status>=400?connection.getErrorStream():connection.getInputStream();
            if(source==null)throw new java.io.IOException("No Bot API response");
            try(InputStream input=source; java.io.ByteArrayOutputStream body=new java.io.ByteArrayOutputStream()){
                byte[] part=new byte[4096];int n;
                while((n=input.read(part))!=-1){if(body.size()+n>100_000)throw new java.io.IOException("Bot API response size");body.write(part,0,n);}
                return new JSONObject(new String(body.toByteArray(),StandardCharsets.UTF_8));
            }
        }finally{connection.disconnect();}
    }
}
