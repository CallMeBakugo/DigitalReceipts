package app.scanpost;
import android.app.job.*;
import android.content.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class Delivery extends JobService {
    private static final ExecutorService WORK=Executors.newSingleThreadExecutor();
    static void schedule(Context c){
        JobInfo info=new JobInfo.Builder(9431,new ComponentName(c,Delivery.class))
          .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).setMinimumLatency(12000)
          .setBackoffCriteria(30000,JobInfo.BACKOFF_POLICY_EXPONENTIAL).build();
        c.getSystemService(JobScheduler.class).schedule(info);
    }
    private static final java.util.concurrent.atomic.AtomicBoolean checking=new java.util.concurrent.atomic.AtomicBoolean();
    static void check(Context c){
        if(!checking.compareAndSet(false,true))return;
        Context app=c.getApplicationContext();
        WORK.execute(()->{try{runQueue(app);}finally{checking.set(false);}});
    }
    static void kick(Context c){schedule(c);check(c);}
    public boolean onStartJob(JobParameters p){WORK.execute(()->{
        // A persisted job can start the process before Main opens.
        boolean retryCleanup=false;
        try{Scans.cleanStaging(this);}catch(IOException e){retryCleanup=true;}
        jobFinished(p,runQueue(this)||retryCleanup);
    });return true;}
    public boolean onStopJob(JobParameters p){return true;}
    static void signal(Context c){c.sendBroadcast(new Intent("app.scanpost.UPDATE").setPackage(c.getPackageName()));}
    static boolean runQueue(Context c){
        boolean pending=false;
        File[] dirs=Scans.queue(c).listFiles(f->f.isDirectory()&&!f.getName().startsWith("."));if(dirs==null)return false;
        for(File dir:dirs){
            File file=new File(dir,"state.json");
            try{if(!file.exists()&&!new File(dir,"scan.pdf").exists()){Scans.remove(dir);continue;}
                JSONObject s=Scans.read(file);if(s.optBoolean("held"))continue;
                try{
                    if(s.optBoolean("delivered")){History.finishDelivery(c,dir,s);continue;}
                    Access a=new Access(c);
                    if(!a.matches(s)){
                        s.put("held",true).put("identityHold",true);
                        throw new ScanError(Access.userId(s.opt("userId"))<=0
                            ? "No verified account for this PDF. It cannot be uploaded."
                            : "Reconnect to the original server and account, then retry.");
                    }
                    String filename="scanpost-"+s.getString("id")+".pdf";
                    if(s.has("attempt")){
                        String task=s.optString("task","");
                        JSONObject list=a.get("tasks/?"+(task.isEmpty()?"name="+filename:"task_id="+task));
                        JSONArray rows=list.getJSONArray("results");
                        for(int i=0;i<rows.length();i++){
                            JSONObject t=rows.getJSONObject(i);
                            if(!filename.equals(t.optJSONObject("input_data")==null?"":t.getJSONObject("input_data").optString("filename")))continue;
                            String status=t.getString("status");
                            if(status.equals("success")){
                                s.put("delivered",true);
                                History.finishDelivery(c,dir,s);
                                break;
                            }
                            s.put("task",t.getString("task_id"));
                            if(status.equals("failure")||status.equals("revoked")){
                                s.put("held",true).put("message","Paperless could not consume this PDF. Your copy is safe. Check the server task before retrying.");
                            }else{s.put("message","Paperless is processing the PDF.");}
                            break;
                        }
                        if(!s.optBoolean("delivered")&&!s.optBoolean("held")&&rows.length()==0&&System.currentTimeMillis()-s.getLong("attempt")>300000){
                            s.put("held",true).put("message","Upload receipt is missing. Check Paperless and Nextcloud before retrying.");
                        }
                    }else{
                        List<Integer> tags=a.tags(s.getString("tags"));
                        s.put("attempt",System.currentTimeMillis()).put("message","Waiting for the server receipt.");Scans.write(file,s);
                        s.put("task",a.upload(new File(dir,"scan.pdf"),s,tags));s.put("message","Paperless is processing the PDF.");
                    }
                }catch(Exception e){if(s.optBoolean("delivered")){pending=true;continue;}s.put("message",ScanError.describe(e,"Could not confirm delivery. Will retry automatically."));}
                if(!s.optBoolean("delivered")){Scans.write(file,s);pending|=!s.optBoolean("held");}
            }catch(Exception e){pending=true;}
        }
        signal(c);return pending;
    }
    static void retry(Context c,File dir){WORK.execute(()->{
        try{File f=new File(dir,"state.json");JSONObject s=Scans.read(f);
            if(!s.optBoolean("held"))return;
            // Rechecking identity must not turn a receipt lookup into a second upload.
            if(!s.optBoolean("identityHold")){s.remove("attempt");s.remove("task");}
            s.remove("identityHold");s.remove("held");Scans.write(f,s);kick(c);}
        catch(Exception ignored){signal(c);}
    });}
}
