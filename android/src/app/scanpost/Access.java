package app.scanpost;
import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import org.json.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import java.security.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

final class Access {
    static final String MARKER="Scanpost Inbox";
    static String base(Context c){return c.getSharedPreferences("connection",0).getString("base","");}
    static Key key()throws Exception{
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
        if(!store.containsAlias("scanpost-token")){
            KeyGenerator g=KeyGenerator.getInstance("AES","AndroidKeyStore");
            g.init(new KeyGenParameterSpec.Builder("scanpost-token",KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());g.generateKey();
        }
        return store.getKey("scanpost-token",null);
    }
    static void save(Context c,String url,String token)throws Exception {
        URI uri;
        try{uri=new URI(url.trim());}catch(URISyntaxException invalid){throw new ScanError("Enter the HTTPS address of Paperless.");}
        if(!"https".equals(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null||uri.getQuery()!=null||uri.getFragment()!=null)
            throw new ScanError("Enter the HTTPS address of Paperless.");
        if(!token.trim().matches("[A-Za-z0-9._~-]{12,256}"))throw new ScanError("Enter the DigitalReceipts account token.");
        String base=url.trim().replaceAll("/+$","");
        if(!base(c).isEmpty()&&!base(c).equals(base)&&Scans.queue(c).list().length!=0)throw new ScanError("Finish pending uploads before changing servers.");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());
        if(!c.getSharedPreferences("connection",0).edit().putString("base",base)
          .remove("userId").remove("username").remove("serverTitle").putString("iv",Base64.encodeToString(cipher.getIV(),2)).putString("secret",Base64.encodeToString(cipher.doFinal(token.trim().getBytes("UTF-8")),2)).commit())
            throw new ScanError("Could not save the connection.");
    }
    private final String base,token;
    Access(Context c)throws Exception{
        // Read the server and encrypted credential from the same pairing.
        Map<String,?> p=c.getSharedPreferences("connection",0).getAll();
        base=(String)p.get("base");if(base==null||base.isEmpty())throw new ScanError("Connect to Paperless first.");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode((String)p.get("iv"),2)));
        token=new String(cipher.doFinal(Base64.decode((String)p.get("secret"),2)),"UTF-8");
    }
    static long userId(Object value){
        return value instanceof Integer || value instanceof Long ? ((Number)value).longValue() : 0;
    }
    boolean matches(JSONObject state)throws Exception{
        long expected=userId(state.opt("userId"));
        if(expected<=0||!base.equals(state.opt("server")))return false;
        HttpURLConnection c=open("ui_settings/","GET");
        try{
            int status=c.getResponseCode();
            if(status==401||status==403)return false;
            JSONObject user=new JSONObject(response(c)).optJSONObject("user");
            return user!=null&&userId(user.opt("id"))==expected;
        }catch(JSONException e){return false;}
        finally{c.disconnect();}
    }
    HttpURLConnection open(String path,String method)throws Exception{
        HttpURLConnection conn=(HttpURLConnection)new URL(base+"/api/"+path).openConnection();
        conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(15000);conn.setReadTimeout(90000);conn.setRequestMethod(method);
        conn.setRequestProperty("Authorization","Token "+token);conn.setRequestProperty("Accept","application/json; version=10");
        return conn;
    }
    static String response(HttpURLConnection c)throws Exception{
        int code=c.getResponseCode();
        if(code<200||code>299)throw new ScanError("Paperless returned HTTP "+code+(code==401||code==403?". Check the DigitalReceipts token.":"."));
        try(InputStream in=c.getInputStream()){return new String(in.readAllBytes(),"UTF-8");}
    }
    JSONObject get(String path)throws Exception{
        HttpURLConnection c=open(path,"GET");try{return new JSONObject(response(c));}finally{c.disconnect();}
    }
    List<Integer> tags(String names)throws Exception{
        Map<String,Integer> visible=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for(int page=1;;page++){
            JSONObject list=get("tags/?page_size=100&page="+page);JSONArray rows=list.getJSONArray("results");
            for(int i=0;i<rows.length();i++){
                JSONObject t=rows.getJSONObject(i);
                visible.putIfAbsent(t.getString("name"),t.getInt("id"));
            }
            if(list.isNull("next"))break;
        }
        if(!visible.containsKey(MARKER))throw new ScanError("The routing tag \"Scanpost Inbox\" is missing. Check the paired account.");
        Set<Integer> ids=new LinkedHashSet<>();ids.add(visible.get(MARKER));
        for(String name:names.split(",")){
            name=name.trim();if(name.isEmpty())continue;
            if(!visible.containsKey(name))visible.put(name,createTag(name));
            ids.add(visible.get(name));
        }
        return new ArrayList<>(ids);
    }
    private int createTag(String name)throws Exception{
        HttpURLConnection c=open("tags/","POST");
        try{c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");
            try(OutputStream o=c.getOutputStream()){o.write(new JSONObject().put("name",name).toString().getBytes("UTF-8"));}
            return new JSONObject(response(c)).getInt("id");
        }finally{c.disconnect();}
    }
    static void field(OutputStream o,String boundary,String name,String value)throws IOException{
        o.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\""+name+"\"\r\n\r\n"+value+"\r\n").getBytes(StandardCharsets.UTF_8));
    }
    String upload(File pdf,JSONObject s,List<Integer> tags)throws Exception {
        String boundary="Scanpost"+UUID.randomUUID();
        ByteArrayOutputStream pre=new ByteArrayOutputStream();
        field(pre,boundary,"title",s.getString("title"));
        for(int tag:tags)field(pre,boundary,"tags",Integer.toString(tag));
        pre.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\"document\"; filename=\"scanpost-"+s.getString("id")+".pdf\"\r\nContent-Type: application/pdf\r\n\r\n").getBytes("UTF-8"));
        byte[] end=("\r\n--"+boundary+"--\r\n").getBytes("UTF-8");
        HttpURLConnection c=open("documents/post_document/","POST");
        try{c.setRequestProperty("Content-Type","multipart/form-data; boundary="+boundary);c.setDoOutput(true);
            c.setFixedLengthStreamingMode(pre.size()+pdf.length()+end.length);
            try(OutputStream o=c.getOutputStream()){pre.writeTo(o);Files.copy(pdf.toPath(),o);o.write(end);}
            return UUID.fromString((String)new JSONTokener(response(c)).nextValue()).toString();
        }finally{c.disconnect();}
    }
}
