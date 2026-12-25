package app.scanpost;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import org.json.*;

public final class Main extends Activity {
    private Palette palette;
    private LinearLayout body, pageList, outbox;
    private TextView count, serverLabel, accountLabel;
    private long nextIdentityCheck;
    private String checkingIdentity = "", identityStatus = "";
    private EditText title,tags;
    private Button send;
    private boolean busy;
    private final BroadcastReceiver updates=new BroadcastReceiver(){public void onReceive(Context c,Intent i){refreshOutbox();}};
    private int dp(int n){return Math.round(getResources().getDisplayMetrics().density*n);}
    @Override public void onCreate(Bundle state){
        palette = Palette.apply(this);
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        try{Scans.cleanStaging(this);}catch(IOException e){toast(e);}
        String id=getSharedPreferences("draft",0).getString("id","");
        if(!id.isEmpty()&&new File(Scans.queue(this),id).isDirectory()){
            try{Scans.finishDraft(this);}catch(Exception e){toast(e);}
        }
        build();registerReceiver(updates,new IntentFilter("app.scanpost.UPDATE"),Context.RECEIVER_NOT_EXPORTED);
        if(new File(Scans.queue(this),"").list().length>0)Delivery.kick(this);
    }
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable receipts=new Runnable(){public void run(){
        File[] ready=Scans.queue(Main.this).listFiles(f->f.isDirectory()&&!f.getName().startsWith("."));
        if(ready!=null&&ready.length>0)Delivery.check(Main.this);
        refreshIdentity();
        handler.postDelayed(this,15000);
    }};
    @Override protected void onStart(){super.onStart();nextIdentityCheck = 0;handler.post(receipts);}
    @Override protected void onStop(){handler.removeCallbacks(receipts);super.onStop();}
    @Override public void onDestroy(){unregisterReceiver(updates);super.onDestroy();}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private TextView label(String text,int size,int color){
        TextView v=new TextView(this);v.setText(text);v.setTextSize(size);v.setTextColor(color);v.setGravity(Gravity.CENTER_VERTICAL);return v;
    }
    private void gap(LinearLayout l,int h){View v=new View(this);l.addView(v,new LinearLayout.LayoutParams(1,dp(h)));}
    private GradientDrawable bg(int color,int edge){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(12));if(edge!=0)d.setStroke(dp(1),edge);return d;}
    private Button button(String text,boolean primary,View.OnClickListener click){
        Button b=new Button(this);b.setText(text);b.setAllCaps(false);b.setTextSize(15);b.setTextColor(primary?palette.onAccent:palette.foreground);
        b.setBackground(bg(primary?palette.accent:palette.button,0));b.setPadding(dp(14),0,dp(14),0);b.setOnClickListener(click);return b;
    }
    private void buttons(LinearLayout parent,Button first,Button second){
        LinearLayout row=new LinearLayout(this);parent.addView(row);
        row.addView(first,new LinearLayout.LayoutParams(0,dp(48),1));row.addView(new View(this),new LinearLayout.LayoutParams(dp(8),1));
        row.addView(second,new LinearLayout.LayoutParams(0,dp(48),1));
    }
    private EditText input(String hint,String value){
        EditText e=new EditText(this);e.setHint(hint);e.setSingleLine();e.setTextSize(16);e.setTextColor(palette.foreground);
        e.setText(value);e.setPadding(dp(12),0,dp(12),0);e.setMinHeight(dp(48));e.setBackground(bg(palette.surface,palette.border));return e;
    }
    private void bind(EditText e,String key,int limit){
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        e.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}
          public void onTextChanged(CharSequence s,int start,int before,int count){getSharedPreferences("draft",0).edit().putString(key,s.toString()).apply();}
          public void afterTextChanged(Editable s){}});
    }
    private void build(){
        ScrollView sc=new ScrollView(this);sc.setBackgroundColor(palette.background);sc.setFillViewport(true);
        sc.setOnApplyWindowInsetsListener((v,in)->{android.graphics.Insets b=in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());v.setPadding(b.left,b.top,b.right,b.bottom);return in;});
        body=column();body.setFocusableInTouchMode(true);body.setPadding(dp(20),dp(16),dp(20),dp(36));sc.addView(body);setContentView(sc);
        LinearLayout head=new LinearLayout(this);head.setGravity(Gravity.CENTER_VERTICAL);body.addView(head);
        TextView brand=label(getTitle().toString(),30,palette.foreground);
        brand.setTypeface(Typeface.SERIF,Typeface.BOLD);
        brand.setMaxLines(1);
        brand.setAutoSizeTextTypeUniformWithConfiguration(14,30,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        head.addView(brand,new LinearLayout.LayoutParams(0,dp(54),1));
        head.addView(button("Theme", false, v -> chooseTheme()));
        serverLabel = label("", 15, palette.foreground);
        body.addView(serverLabel);
        accountLabel = label("", 15, palette.secondaryText);
        body.addView(accountLabel);
        gap(body, 8);
        buttons(body, button("Connection", false, v -> connection()),
            button("History", false, v -> startActivity(new Intent(this, HistoryActivity.class))));
        gap(body,20);TextView heading=label("New scan",22,palette.foreground);body.addView(heading);gap(body,8);
        buttons(body,button("Scan a page",true,v->camera()),button("Add images",false,v->pick()));
        gap(body,15);count=label("",14,palette.secondaryText);body.addView(count);pageList=column();body.addView(pageList);
        gap(body,14);body.addView(label("Document title",14,palette.secondaryText));gap(body,5);
        SharedPreferences p=getSharedPreferences("draft",0);title=input("Untitled scan",p.getString("title",""));body.addView(title);bind(title,"title",100);
        gap(body,12);body.addView(label("Tags",14,palette.secondaryText));gap(body,5);tags=input("e.g. receipts, home",p.getString("tags",""));body.addView(tags);bind(tags,"tags",200);
        gap(body,16);send=button("Send to inbox",true,v->submit());body.addView(send,new LinearLayout.LayoutParams(-1,dp(52)));
        gap(body,20);outbox=column();body.addView(outbox);refreshPages();refreshOutbox();
    }
    private void refreshPages(){
        File[] files=Scans.pages(this);count.setText(files.length==0?"No pages yet":files.length+(files.length==1?" page":" pages")+" · PDF order");
        send.setEnabled(files.length>0&&!busy);send.setAlpha(send.isEnabled()?1f:.45f);pageList.removeAllViews();
        int n=0;
        for(File f:files){
            LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);pageList.addView(row);
            ImageView preview=new ImageView(this);BitmapFactory.Options opt=new BitmapFactory.Options();opt.inSampleSize=16;
            preview.setImageBitmap(BitmapFactory.decodeFile(f.getPath(),opt));preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
            row.addView(preview,new LinearLayout.LayoutParams(dp(54),dp(60)));row.addView(label("Page "+(++n),15,palette.foreground),new LinearLayout.LayoutParams(0,dp(48),1));
            preview.setOnClickListener(v->{ImageView full=new ImageView(this);BitmapFactory.Options o=new BitmapFactory.Options();o.inSampleSize=2;full.setImageBitmap(BitmapFactory.decodeFile(f.getPath(),o));full.setAdjustViewBounds(true);showSecure(new AlertDialog.Builder(this).setView(full).setPositiveButton("Done",null).create());});
            row.addView(button("Remove",false,v->{if(busy)return;new AlertDialog.Builder(this).setMessage("Remove this page from the draft?").setNegativeButton("Keep",null).setPositiveButton("Remove",(d,w)->{if(f.delete())refreshPages();}).show();}),new LinearLayout.LayoutParams(-2,dp(44)));
        }
    }
    private void refreshOutbox(){
        if(outbox==null)return;outbox.removeAllViews();File[] dirs=Scans.queue(this).listFiles(f->f.isDirectory()&&!f.getName().startsWith("."));
        if(dirs!=null&&dirs.length>0){outbox.addView(label("Outbox",21,palette.foreground));
            for(File dir:dirs){try{JSONObject s=Scans.read(new File(dir,"state.json"));gap(outbox,8);
                outbox.addView(label(s.getString("title"),16,palette.foreground));outbox.addView(label(s.optString("message","Queued for upload"),14,palette.secondaryText));
                if(s.optBoolean("held")){buttons(outbox,button("Retry upload",false,v->new AlertDialog.Builder(this).setMessage("Retry this PDF after checking that it is missing from Nextcloud and Paperless?").setNegativeButton("Cancel",null).setPositiveButton("Retry",(d,w)->Delivery.retry(this,dir)).show()),
                    button("Clear copy",false,v->new AlertDialog.Builder(this).setMessage("Permanently remove this queued PDF from this phone?").setNegativeButton("Keep",null).setPositiveButton("Remove",(d,w)->{try{Scans.remove(dir);refreshOutbox();}catch(Exception e){toast(e);}}).show()));}
            }catch(Exception ignored){}}
        }

    }
    private void showIdentity(SharedPreferences prefs) {
        String base = Access.base(this);
        String server = base.replaceFirst("^https://", "");
        String name = prefs.getString("serverTitle", "");
        serverLabel.setText(base.isEmpty() ? "No server configured" :
            "Server · " + (name.isEmpty() ? server : name + " (" + server + ")"));
        String username = prefs.getString("username", "");
        String account = username.isEmpty() ? "" : "Account · " + username;
        String separator = account.isEmpty() ? "" : " · ";
        accountLabel.setText(account + (identityStatus.isEmpty() ? "" : separator + identityStatus));
        accountLabel.setVisibility(base.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void refreshIdentity() {
        SharedPreferences prefs = getSharedPreferences("connection", 0);
        String pairing = prefs.getString("iv", "");
        if (pairing.isEmpty()) { showIdentity(prefs); return; }
        android.net.ConnectivityManager net = getSystemService(android.net.ConnectivityManager.class);
        if (net.getActiveNetwork() == null) {
            identityStatus = "Offline";
            nextIdentityCheck = 0;
            showIdentity(prefs);
            return;
        }
        if (checkingIdentity.equals(pairing) || SystemClock.elapsedRealtime() < nextIdentityCheck) return;
        checkingIdentity = pairing;
        identityStatus = prefs.contains("username") ? "" : "Checking account…";
        showIdentity(prefs);
        new Thread(() -> {
            String username = null, serverTitle = "", message = "Server unavailable";
            long id = 0;
            boolean rejected = false;
            try {
                java.net.HttpURLConnection request = new Access(this).open("ui_settings/", "GET");
                try {
                    int status = request.getResponseCode();
                    if (status == 401 || status == 403) {
                        rejected = true;
                        message = status == 401 ? "Token rejected" : "Account details permission required";
                    } else {
                        JSONObject data = new JSONObject(Access.response(request));
                        JSONObject account = data.getJSONObject("user");
                        id = Access.userId(account.opt("id"));
                        String verified = account.getString("username");
                        if (id <= 0 || verified.trim().isEmpty()) {
                            rejected = true;
                            throw new IOException("Missing account");
                        }
                        JSONObject settings = data.optJSONObject("settings");
                        if (settings != null && !settings.isNull("app_title")) serverTitle = settings.getString("app_title");
                        username = verified;
                        message = "";
                    }
                } finally { request.disconnect(); }
            } catch (JSONException e) {
                rejected = true;
                message = "Missing account details";
            } catch (Exception ignored) { /* Retain the last verified name for an unreachable server. */ }
            final long userId = id;
            final String user = username, title = serverTitle, status = message;
            final boolean clear = rejected;
            runOnUiThread(() -> {
                if (isDestroyed() || !pairing.equals(prefs.getString("iv", ""))) return;
                checkingIdentity = "";
                if (user != null) prefs.edit().putLong("userId", userId).putString("username", user).putString("serverTitle", title).apply();
                else if (clear) prefs.edit().remove("userId").remove("username").remove("serverTitle").apply();
                identityStatus = status;
                nextIdentityCheck = SystemClock.elapsedRealtime() + (user == null ? 30000 : 600000);
                showIdentity(prefs);
            });
        }).start();
    }

    static void showSecure(AlertDialog dialog){
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
    }

    private void chooseTheme() {
        Palette.Theme[] themes = Palette.Theme.values();
        String[] labels = new String[themes.length];
        for (int i = 0; i < themes.length; i++) labels[i] = themes[i].label;
        showSecure(new AlertDialog.Builder(this).setTitle("Theme")
            .setSingleChoiceItems(labels, palette.theme.ordinal(), (dialog, which) -> {
                dialog.dismiss();
                if (themes[which] == palette.theme) return;
                themes[which].save(this);
                palette = Palette.apply(this);
                // Before edge-to-edge, the existing window keeps its original bar colors.
                if (Build.VERSION.SDK_INT < 35) {
                    android.content.res.TypedArray bars = obtainStyledAttributes(
                        new int[]{android.R.attr.statusBarColor, android.R.attr.navigationBarColor});
                    getWindow().setStatusBarColor(bars.getColor(0, palette.background));
                    getWindow().setNavigationBarColor(bars.getColor(1, palette.background));
                    bars.recycle();
                }
                build();
                showIdentity(getSharedPreferences("connection", 0));
            }).setNegativeButton("Cancel", null).create());
    }

    private void connection(){
        LinearLayout box=column();box.setPadding(dp(20),dp(12),dp(20),0);
        box.addView(label("Paperless server",14,palette.secondaryText));EditText url=input("https://paperless.example.com",Access.base(this));url.setInputType(17);box.addView(url);
        gap(box,12);box.addView(label("DigitalReceipts API token",14,palette.secondaryText));EditText token=input("Paste token","");token.setInputType(129);box.addView(token);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Connection").setView(box).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
        dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(b->{try{Access.save(this,url.getText().toString(),token.getText().toString());dialog.dismiss();nextIdentityCheck=0;refreshIdentity();Delivery.kick(this);}catch(Exception e){toast(e);}}));showSecure(dialog);
    }
    private void camera(){
        if(busy)return;
        try{File f=Capture.file(this);java.nio.file.Files.deleteIfExists(f.toPath());
            Intent intent=new Intent(MediaStore.ACTION_IMAGE_CAPTURE);intent.putExtra(MediaStore.EXTRA_OUTPUT,Capture.URI);
            intent.setClipData(ClipData.newRawUri("DigitalReceipts page",Capture.URI));
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent,10);
        }catch(Exception e){toast(e);}
    }
    private void pick(){if(busy)return;Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.addCategory(Intent.CATEGORY_OPENABLE);i.setType("image/*");i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);startActivityForResult(i,11);}
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==10){revokeUriPermission(Capture.URI,Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION);}
        if (request == 12 || request == 13) {
            if (request == 12) Capture.file(this).delete();
            refreshPages();
            return;
        }
        if (result != RESULT_OK) { if (request == 10) Capture.file(this).delete(); return; }
        ArrayList<Uri> images = new ArrayList<>();
        if (request == 10) images.add(Capture.URI);
        else if (request == 11 && data != null) {
            ClipData items = data.getClipData();
            if (items != null) {
                for (int i = 0; i < items.getItemCount(); i++) images.add(items.getItemAt(i).getUri());
            } else if (data.getData() != null) images.add(data.getData());
        }
        if (images.isEmpty()) return;
        if (Scans.pages(this).length + images.size() > 24) {
            if (request == 10) Capture.file(this).delete();
            toast(new ScanError("A scan holds up to 24 pages. Select fewer images."));
            return;
        }
        Intent editor = new Intent(this, CropActivity.class);
        editor.putParcelableArrayListExtra(CropActivity.IMAGES, images);
        editor.putExtra(CropActivity.FIRST_PAGE, Scans.nextPage(this));
        startActivityForResult(editor, request == 10 ? 12 : 13);
    }
    private void submit(){
        if(busy)return;
        SharedPreferences prefs=getSharedPreferences("connection",0);
        String server=Access.base(this);
        if(server.isEmpty()){connection();return;}
        long userId=prefs.getLong("userId",0);
        if(userId<=0){toast(new ScanError("Wait for account verification before sending. Your draft is safe."));return;}
        String text=title.getText().toString().trim(),labels=tags.getText().toString().trim();
        String name=text.isEmpty()?"Scan "+new SimpleDateFormat("yyyy-MM-dd HH.mm",Locale.ROOT).format(new Date()):text;
        task(()->{Scans.enqueue(this,name,labels,server,userId);Delivery.kick(this);});
    }
    interface Work{void run()throws Exception;}
    private void task(Work w){
        if(busy)return;busy=true;setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);send.setText("Working…");send.setEnabled(false);
        new Thread(()->{try{w.run();}catch(Exception e){runOnUiThread(()->toast(e));}
            finally{runOnUiThread(()->{if(isDestroyed())return;busy=false;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
                setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                if(Scans.pages(this).length==0){title.setText("");tags.setText("");}
                send.setText("Send to inbox");refreshPages();refreshOutbox();});}}).start();
    }
    private void toast(Exception e){Toast.makeText(this,ScanError.describe(e,"Operation failed. Check the connection and available storage."),Toast.LENGTH_LONG).show();}
}
