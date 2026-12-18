package app.naghola.proxy;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

final class DnsProfiles {
    static final String CLOUDFLARE="https://cloudflare-dns.com/dns-query";
    static final String GOOGLE="https://dns.google/dns-query";
    static final String QUAD9="https://dns.quad9.net/dns-query";

    static URI endpoint(String text) {
        URI uri=URI.create(text.trim());
        if (!ProxySources.secureFeed(uri)||uri.getRawQuery()!=null||uri.getRawFragment()!=null) throw new IllegalArgumentException("DNS URL");
        return uri;
    }

    static InetAddress[] resolve(NetworkScope io,String host,String url) throws java.io.IOException {
        List<InetAddress> saved=new ArrayList<>();
        IOExceptionHolder last=new IOExceptionHolder();
        for(int type:new int[]{1,28}){
            try {
                byte[] query=query(host,type);
                String encoded=Base64.getUrlEncoder().withoutPadding().encodeToString(query);
                byte[] response=io.fetchDns(url+"?dns="+encoded,4096,1800);
                answers(response,query,type,saved);
            }catch(java.io.IOException|RuntimeException failure){last.cause=failure;}
        }
        if(saved.isEmpty()){
            UnknownHostException problem=new UnknownHostException("DNS lookup failed");
            if(last.cause!=null)problem.initCause(last.cause);
            throw problem;
        }
        return saved.toArray(new InetAddress[0]);
    }

    private static final class IOExceptionHolder { Throwable cause; }

    private static byte[] query(String hostname,int type) throws java.io.IOException {
        ByteArrayOutputStream result=new ByteArrayOutputStream();
        try(DataOutputStream bytes=new DataOutputStream(result)){
            bytes.writeShort(new java.security.SecureRandom().nextInt(65536));
            bytes.writeShort(0x100); bytes.writeShort(1); bytes.writeInt(0);bytes.writeShort(0);
            for(String label:java.net.IDN.toASCII(hostname).split("\\.")){
                byte[] raw=label.getBytes(StandardCharsets.US_ASCII);
                if(raw.length==0||raw.length>63)throw new UnknownHostException();
                bytes.writeByte(raw.length);bytes.write(raw);
            }
            bytes.writeByte(0);bytes.writeShort(type);bytes.writeShort(1);
        }
        return result.toByteArray();
    }

    private static void answers(byte[] data,byte[] query,int kind,List<InetAddress> ips) throws java.io.IOException {
        if(data.length<12 || data[0]!=query[0] || data[1]!=query[1])throw new UnknownHostException();
        ByteBuffer bytes=ByteBuffer.wrap(data);
        bytes.getShort();
        int flags=bytes.getShort()&65535;
        int questions=bytes.getShort()&65535;
        int count=bytes.getShort()&65535;
        bytes.position(12);
        if((flags&0x820f)!=0x8000||questions!=1||count>120)throw new UnknownHostException();
        skipName(bytes);bytes.getInt();
        for(int i=0;i<count;i++){
            skipName(bytes);
            int type=bytes.getShort()&65535;
            int recordClass=bytes.getShort()&65535;
            bytes.getInt();
            int length=bytes.getShort()&65535;
            if(length>bytes.remaining())throw new UnknownHostException();
            if(type==kind&&recordClass==1&&length==(kind==1?4:16)){
                byte[] address=new byte[length];bytes.get(address);
                ips.add(InetAddress.getByAddress(address));
            }else bytes.position(bytes.position()+length);
        }
    }

    private static void skipName(ByteBuffer bytes) throws java.io.IOException {
        while(true){
            int length=bytes.get()&255;
            if(length==0)return;
            if((length&192)==192){bytes.get();return;}
            if(length>63||length>bytes.remaining())throw new UnknownHostException();
            bytes.position(bytes.position()+length);
        }
    }
}
