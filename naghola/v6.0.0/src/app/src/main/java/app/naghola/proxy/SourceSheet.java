package app.naghola.proxy;

import android.util.Xml;
import org.xmlpull.v1.XmlPullParser;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class SourceSheet {
    static final String NAME = "Naghola-sources.xlsx";
    static final String TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    static final String[] FORMATS = {"SUB","CLASH","CONFIGS","LINKS","CHANNEL","LIST","SOCKS5","SOCKS4",
            "SOCKS4A","HTTP","CONNECT","HTTPS","MTJSON","WGFILE","OVPNFILE","VPNGATE","VPNDIRECTORY","WEB","TGCONFIG"};
    private static final Set<String> ALLOWED = new HashSet<>(java.util.Arrays.asList(FORMATS));

    static final class Import {
        final List<ProxySources.Feed> feeds = new ArrayList<>();
        int rejected;
    }

    static Import read(InputStream data) throws Exception {
        byte[] sheet = null, strings = null;
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(data)) {
            byte[] chunk = new byte[8192];
            int entries = 0;
            for (ZipEntry file; (file = zip.getNextEntry()) != null;) {
                if (++entries > 100) throw new IOException("workbook-entries");
                String name=file.getName();
                boolean first = name.equals("xl/worksheets/sheet1.xml");
                boolean references = name.equals("xl/sharedStrings.xml");
                ByteArrayOutputStream saved = first || references ? new ByteArrayOutputStream() : null;
                for (int n; (n=zip.read(chunk)) != -1;) {
                    total+=n;
                    if (total>9_000_000) throw new IOException("workbook-size");
                    if (saved!=null) saved.write(chunk,0,n);
                }
                if (first) sheet=saved.toByteArray();
                if (references) strings=saved.toByteArray();
            }
        }
        if (sheet==null) throw new IOException("missing-sheet");
        return rows(sheet, strings==null ? new ArrayList<>() : references(strings));
    }

    private static XmlPullParser parser(byte[] data) throws Exception {
        XmlPullParser parser=Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false);
        parser.setInput(new ByteArrayInputStream(data),"UTF-8");
        return parser;
    }

    private static List<String> references(byte[] data) throws Exception {
        List<String> list=new ArrayList<>();
        XmlPullParser xml=parser(data);
        StringBuilder text=null;
        for (int event; (event=xml.next())!=XmlPullParser.END_DOCUMENT;) {
            String tag=xml.getName();
            if (event==XmlPullParser.START_TAG && "si".equals(tag)) text=new StringBuilder();
            else if (event==XmlPullParser.START_TAG && "t".equals(tag) && text!=null) text.append(xml.nextText());
            else if (event==XmlPullParser.END_TAG && "si".equals(tag) && text!=null) {
                if (list.size()>=30_000) throw new IOException("workbook-strings");
                list.add(text.toString());
                text=null;
            }
        }
        return list;
    }

    private static Import rows(byte[] data,List<String> strings) throws Exception {
        XmlPullParser xml=parser(data);
        Import result=new Import();
        Set<String> found=new HashSet<>();
        int row=0, column=-1;
        String[] fields=null;
        boolean shared=false;
        for (int event; (event=xml.next())!=XmlPullParser.END_DOCUMENT;) {
            String tag=xml.getName();
            if (event==XmlPullParser.START_TAG && "row".equals(tag)) {
                if (++row>5001) throw new IOException("workbook-rows");
                fields=new String[]{"","",""};
            } else if (event==XmlPullParser.START_TAG && "c".equals(tag)) {
                String address=xml.getAttributeValue(null,"r");
                column=address!=null && address.matches("[ABC][0-9]+") ? address.charAt(0)-'A' : -1;
                shared="s".equals(xml.getAttributeValue(null,"t"));
            } else if (event==XmlPullParser.START_TAG && ("v".equals(tag)||"t".equals(tag)) && column>=0 && fields!=null) {
                String text=xml.nextText();
                if (shared) {
                    int i=Integer.parseInt(text);
                    if (i<0 || i>=strings.size()) throw new IOException("workbook-ref");
                    text=strings.get(i);
                }
                fields[column]+=text;
            } else if (event==XmlPullParser.END_TAG && "c".equals(tag)) column=-1;
            else if (event==XmlPullParser.END_TAG && "row".equals(tag) && fields!=null && row>1) {
                if (String.join("",fields).trim().isEmpty()) continue;
                try {
                    String format=fields[1].trim().toUpperCase(Locale.ROOT);
                    URI url=URI.create(fields[2].trim()).normalize();
                    String name=fields[0].trim().replaceAll("[\\p{Cntrl}\\p{Cf}]","");
                    if (!ALLOWED.contains(format)||!ProxySources.secureFeed(url)||url.getFragment()!=null
                            ||url.toString().length()>2000||!found.add(url.toString())) throw new IllegalArgumentException();
                    if (name.length()>90) name=name.substring(0,90);
                    result.feeds.add(new ProxySources.Feed(false,format,name.isEmpty()?url.getHost():name,url.toString()));
                } catch (IllegalArgumentException bad) { result.rejected++; }
            }
        }
        return result;
    }
}
