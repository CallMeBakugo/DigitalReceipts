package app.scanpost;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.os.Bundle;
import android.graphics.Insets;
import android.view.*;
import android.widget.*;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class HistoryActivity extends Activity {
    private final ExecutorService disk = Executors.newSingleThreadExecutor();
    private final ArrayList<History.Entry> rows = new ArrayList<>();
    private Button clearAll;
    private TextView empty;
    private BaseAdapter adapter;
    private int generation;
    private final BroadcastReceiver changes = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) { reload(); }
    };

    @Override public void onCreate(Bundle state) {
        Palette palette = Palette.apply(this);
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(palette.background);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            Insets bars = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left + pad, bars.top + pad, bars.right + pad, bars.bottom);
            return in;
        });
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(header);
        Button back = button("Back");
        back.setOnClickListener(v -> finish());
        header.addView(back);
        TextView title = new TextView(this);
        title.setText("History");
        title.setTextColor(palette.foreground);
        title.setTextSize(24);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        clearAll = button("Clear all");
        clearAll.setEnabled(false);
        clearAll.setOnClickListener(v -> confirm(new ArrayList<>(rows), true));
        header.addView(clearAll);
        empty = new TextView(this);
        empty.setGravity(Gravity.CENTER);
        root.addView(empty);
        ListView list = new ListView(this);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setEmptyView(empty);
        adapter = new BaseAdapter() {
            public int getCount() { return rows.size(); }
            public History.Entry getItem(int i) { return rows.get(i); }
            public long getItemId(int i) { return i; }
            public View getView(int i, View recycled, ViewGroup parent) {
                History.Entry entry = getItem(i);
                LinearLayout row = new LinearLayout(HistoryActivity.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, pad, 0, pad);
                LinearLayout text = new LinearLayout(HistoryActivity.this);
                text.setOrientation(LinearLayout.VERTICAL);
                row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
                TextView name = new TextView(HistoryActivity.this);
                name.setText(entry.title);
                name.setTextSize(18);
                name.setTextColor(palette.foreground);
                text.addView(name);
                String date = entry.time == 0 ? "Earlier delivery" : DateFormat.getDateTimeInstance().format(new Date(entry.time));
                TextView detail = new TextView(HistoryActivity.this);
                detail.setText(entry.server.isEmpty() ? date : date + "\n" + entry.server);
                text.addView(detail);
                Button clear = button("Clear");
                clear.setContentDescription("Clear history entry for " + entry.title);
                clear.setOnClickListener(v -> confirm(new ArrayList<>(Collections.singletonList(entry)), false));
                row.addView(clear);
                return row;
            }
        };
        list.setAdapter(adapter);
        setContentView(root);
    }

    private Button button(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        return b;
    }

    private void confirm(ArrayList<History.Entry> selected, boolean all) {
        Main.showSecure(new AlertDialog.Builder(this).setTitle(all ? "Clear delivery history?" : "Clear this history entry?")
            .setMessage(all ? "Remove these entries from this phone’s history?" : selected.get(0).title)
            .setNegativeButton("Cancel", null).setPositiveButton("Clear", (dialog, which) -> disk.execute(() -> {
                try { History.clear(selected); }
                catch (Exception e) { runOnUiThread(() -> Toast.makeText(this, "Could not clear history", Toast.LENGTH_LONG).show()); }
                runOnUiThread(() -> { if (!isDestroyed() && !isFinishing()) reload(); });
            })).create());
    }

    private void reload() {
        int request = ++generation;
        disk.execute(() -> {
            try {
                ArrayList<History.Entry> entries = History.entries(this);
                runOnUiThread(() -> {
                    if (isDestroyed() || request != generation) return;
                    rows.clear();
                    rows.addAll(entries);
                    empty.setText("No delivery history on this phone");
                    adapter.notifyDataSetChanged();
                    clearAll.setEnabled(!rows.isEmpty());
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Could not read delivery history", Toast.LENGTH_LONG).show());
            }
        });
    }

    @Override protected void onStart() {
        super.onStart();
        registerReceiver(changes, new IntentFilter(History.CHANGED), Context.RECEIVER_NOT_EXPORTED);
        reload();
    }
    @Override protected void onStop() { unregisterReceiver(changes); super.onStop(); }
    @Override protected void onDestroy() { disk.shutdown(); super.onDestroy(); }
}
