package app.scanpost;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.graphics.Insets;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class CropActivity extends Activity {
    static final String IMAGES = "images", FIRST_PAGE = "firstPage";
    private static final ExecutorService images = Executors.newSingleThreadExecutor();
    private ArrayList<Uri> sources;
    private int index, firstPage;
    private final RectF selection = new RectF(0, 0, 1, 1);
    private CropView editor;
    private TextView heading;
    private Button add, reset;
    private boolean saving;

    @Override public void onCreate(Bundle state) {
        Palette palette = Palette.apply(this);
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        sources = getIntent().getParcelableArrayListExtra(IMAGES, Uri.class);
        firstPage = getIntent().getIntExtra(FIRST_PAGE, 0);
        if (sources == null || sources.isEmpty() || firstPage < 1) { finish(); return; }
        if (state != null) {
            index = state.getInt("index");
            RectF saved = state.getParcelable("selection", RectF.class);
            if (saved != null) selection.set(saved);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(palette.background);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        heading = new TextView(this);
        heading.setTextColor(palette.foreground);
        heading.setTextSize(22);
        int pad = Math.round(12 * getResources().getDisplayMetrics().density);
        heading.setPadding(pad, pad, pad, 0);
        root.addView(heading);
        TextView hint = new TextView(this);
        hint.setText("Drag the edges or corners around the receipt.");
        hint.setTextColor(palette.secondaryText);
        hint.setPadding(pad, 0, pad, pad);
        root.addView(hint);
        editor = new CropView(this, selection, palette);
        root.addView(editor, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END);
        root.addView(actions);
        Button cancel = new Button(this);
        cancel.setText("Cancel");
        cancel.setAllCaps(false);
        cancel.setOnClickListener(v -> finish());
        actions.addView(cancel);
        reset = new Button(this);
        reset.setText("Reset crop");
        reset.setAllCaps(false);
        reset.setOnClickListener(v -> editor.reset());
        actions.addView(reset);
        add = new Button(this);
        add.setText("Add page");
        add.setAllCaps(false);
        add.setOnClickListener(v -> savePage());
        actions.addView(add);
        setContentView(root);
        loadPage();
    }

    private ImageDecoder.Source source(Uri uri) {
        if (Capture.URI.equals(uri)) return ImageDecoder.createSource(Capture.file(this));
        return ImageDecoder.createSource(getContentResolver(), uri);
    }

    private boolean closed() { return isFinishing() || isDestroyed(); }

    private void loadPage() {
        // A committed page can outlive the activity if Android interrupts its callback.
        while (index < sources.size() && Scans.pageFile(this, firstPage + index).exists()) {
            index++;
            editor.reset();
        }
        if (index == sources.size()) { finish(); return; }
        heading.setText(sources.size() == 1 ? "Crop page" : "Crop page " + (index + 1) + " of " + sources.size());
        editor.show(null);
        add.setEnabled(false);
        reset.setEnabled(false);
        Uri uri = sources.get(index);
        images.execute(() -> {
            try {
                Bitmap preview = ImageDecoder.decodeBitmap(source(uri), (decoder, info, src) -> {
                    int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                    double scale = Math.min(1, 1400.0 / Math.max(w, h));
                    decoder.setTargetSize(Math.max(1, (int)Math.round(w * scale)), Math.max(1, (int)Math.round(h * scale)));
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
                runOnUiThread(() -> {
                    if (closed()) return;
                    if (Scans.pageFile(this, firstPage + index).exists()) {
                        loadPage();
                        return;
                    }
                    editor.show(preview);
                    reset.setEnabled(true);
                    add.setEnabled(true);
                });
            } catch (Exception e) { showError(false); }
        });
    }

    private void savePage() {
        if (saving) return;
        saving = true;
        add.setEnabled(false);
        reset.setEnabled(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        RectF crop = new RectF(selection);
        Uri uri = sources.get(index);
        int page = firstPage + index;
        images.execute(() -> {
            try {
                Scans.page(this, source(uri), crop, page);
                runOnUiThread(() -> {
                    if (closed()) return;
                    endSave();
                    index++;
                    editor.reset();
                    loadPage();
                });
            } catch (Exception e) { showError(true); }
        });
    }

    private void endSave() {
        saving = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
    }

    private void showError(boolean wasSaving) {
        runOnUiThread(() -> {
            if (closed()) return;
            endSave();
            AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("Could not add page")
                .setMessage(wasSaving ? "Could not save this page. Check available storage." : "Could not read this image. Check file access.").setCancelable(false)
                .setNegativeButton("Return to draft", (d, w) -> finish())
                .setPositiveButton("Retry", (d, w) -> { if (wasSaving) savePage(); else loadPage(); });
            if (index + 1 < sources.size()) dialog.setNeutralButton("Skip", (d, w) -> {
                index++; editor.reset(); loadPage();
            });
            Main.showSecure(dialog.create());
        });
    }

    @Override public void onBackPressed() { if (!saving) super.onBackPressed(); }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("index", index);
        state.putParcelable("selection", new RectF(selection));
    }
}
