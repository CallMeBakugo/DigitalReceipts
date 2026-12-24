package app.scanpost;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.util.AtomicFile;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;
import org.json.*;

final class Scans {
    static File draft(Context c){File d=new File(c.getFilesDir(),"pages"); d.mkdirs();return d;}
    static File queue(Context c){File d=new File(c.getFilesDir(),"outbox");d.mkdirs();return d;}
    static File[] pages(Context c){File[] pages=draft(c).listFiles((d,n)->n.endsWith(".jpg"));if(pages==null)return new File[0];Arrays.sort(pages);return pages;}
    static int nextPage(Context c) {
        File[] old=pages(c);
        return old.length==0?1:Integer.parseInt(old[old.length-1].getName().substring(0,6))+1;
    }
    static File pageFile(Context c, int index) {
        return new File(draft(c),String.format(Locale.ROOT,"%06d.jpg",index));
    }
    static void page(Context c, ImageDecoder.Source src, RectF crop, int index) throws Exception {
        if (pageFile(c,index).exists()) return;
        if (pages(c).length >= 24) throw new IOException("A scan holds up to 24 pages.");
        Bitmap bitmap=ImageDecoder.decodeBitmap(src,(decoder,info,s)->{
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            double longEdge = Math.max(w * (double)crop.width(), h * (double)crop.height());
            double scale = Math.min(1, 2600 / longEdge);
            // Some codecs allocate a full intermediate raster even for a small crop.
            double pixelBudget = Math.max(2600L * 2600, Math.min(24000000, Runtime.getRuntime().maxMemory() / 16));
            scale = Math.min(scale, Math.sqrt(pixelBudget / ((double)w * h)));
            int width = Math.max(1, (int)Math.round(w * scale));
            int height = Math.max(1, (int)Math.round(h * scale));
            int left = Math.min(width - 1, Math.max(0, Math.round(crop.left * width)));
            int top = Math.min(height - 1, Math.max(0, Math.round(crop.top * height)));
            int right = Math.min(width, Math.max(left + 1, Math.round(crop.right * width)));
            int bottom = Math.min(height, Math.max(top + 1, Math.round(crop.bottom * height)));
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            decoder.setTargetSize(width, height);
            decoder.setCrop(new Rect(left, top, right, bottom));
        });
        File pending = new File(draft(c), "page.tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(pending)) {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 89, out))
                    throw new IOException("Could not save page");
                out.getFD().sync();
            }
            Files.move(pending.toPath(), pageFile(c, index).toPath(), StandardCopyOption.ATOMIC_MOVE);
        } finally {
            bitmap.recycle();
            Files.deleteIfExists(pending.toPath());
        }
    }
    static void write(File f,JSONObject json)throws Exception {
        AtomicFile a=new AtomicFile(f);FileOutputStream out=a.startWrite();
        try{out.write(json.toString().getBytes("UTF-8"));a.finishWrite(out);}catch(Exception e){a.failWrite(out);throw e;}
    }
    static JSONObject read(File f)throws Exception{return new JSONObject(new String(new AtomicFile(f).readFully(),"UTF-8"));}
    static void remove(File f)throws IOException {
        if(f.isDirectory()){File[] children=f.listFiles();if(children==null)throw new IOException("Cannot read local queue");for(File child:children)remove(child);}
        Files.deleteIfExists(f.toPath());
    }
    static void clearDraft(Context c)throws IOException{remove(draft(c));Files.deleteIfExists(Capture.file(c).toPath());}
    private static final ReentrantLock staging=new ReentrantLock();
    static void cleanStaging(Context c)throws IOException{
        if(!staging.tryLock())return;
        try{
            File[] stale=queue(c).listFiles(f->f.isDirectory()&&f.getName().matches("\\.[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}"));
            if(stale==null)throw new IOException("Cannot read local queue");
            for(File dir:stale)remove(dir);
        }finally{staging.unlock();}
    }
    static void enqueue(Context c,String title,String tags,String server,long userId)throws Exception {
        if(server.isEmpty()||userId<=0)throw new IOException("Verify the connection first.");
        if(!staging.tryLock())throw new IOException("A scan is already being queued.");
        try{writeDraft(c,title,tags,server,userId);}finally{staging.unlock();}
    }
    private static void writeDraft(Context c,String title,String tags,String server,long userId)throws Exception {
        File[] pages=pages(c);if(pages.length==0)throw new IOException("Add a page first.");
        String id=c.getSharedPreferences("draft",0).getString("id",null);
        if(id==null){id=UUID.randomUUID().toString();if(!c.getSharedPreferences("draft",0).edit().putString("id",id).commit())throw new IOException("Could not save draft");}
        File ready=new File(queue(c),id), temp=new File(queue(c),"."+id);
        if(!ready.exists())try{
            temp.mkdirs(); File pdf=new File(temp,"scan.pdf");
            PdfPages.write(pages,pdf);
            if(pdf.length()>64L*1024*1024)throw new IOException("This PDF exceeds 64 MiB. Use fewer pages.");
            JSONObject state=new JSONObject().put("title",title).put("tags",tags).put("id",id).put("server",server).put("userId",userId);
            write(new File(temp,"state.json"),state);
            Files.move(temp.toPath(),ready.toPath(),StandardCopyOption.ATOMIC_MOVE);
        }finally{remove(temp);}
        finishDraft(c);
    }
    static void finishDraft(Context c)throws IOException{clearDraft(c);c.getSharedPreferences("draft",0).edit().clear().commit();}
}
