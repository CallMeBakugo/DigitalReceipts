package app.scanpost;

import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;

final class Palette {
    enum Theme {
        HACKERMAN("hackerman", "Hackerman"),
        GREEN("green", "Green"),
        CATPPUCCIN("catppuccin", "Catppuccin");

        final String key, label;

        Theme(String key, String label) {
            this.key = key;
            this.label = label;
        }

        void save(Context context) {
            context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .edit().putString("theme", key).apply();
        }

        static Theme load(Context context) {
            String key = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .getString("theme", HACKERMAN.key);
            for (Theme theme : values()) if (theme.key.equals(key)) return theme;
            return HACKERMAN;
        }
    }

    final Theme theme;
    final int background, foreground, secondaryText, accent, onAccent, button, surface, border;
    final int canvas, scrim, frame, handle;

    // build.sh compiles Java without a generated R class. Resolve the palette once per screen.
    static Palette apply(Activity activity) {
        Theme theme = Theme.load(activity);
        Resources resources = activity.getResources();
        Resources.Theme style = resources.newTheme();
        style.applyStyle(resources.getIdentifier(theme.key, "style", activity.getPackageName()), true);
        activity.setTheme(style);
        return new Palette(activity, theme);
    }

    private Palette(Context context, Theme theme) {
        this.theme = theme;
        background = color(context, "background");
        foreground = color(context, "foreground");
        secondaryText = color(context, "secondary_text");
        accent = color(context, "accent");
        onAccent = color(context, "on_accent");
        button = color(context, "button");
        surface = color(context, "surface");
        border = color(context, "border");
        canvas = color(context, "canvas");
        // Keep the original 60% shading and a contrasting ring around each crop handle.
        scrim = theme == Theme.GREEN ? color(context, "scrim") : (canvas & 0x00ffffff) | 0x99000000;
        frame = theme == Theme.GREEN ? onAccent : accent;
        handle = theme == Theme.GREEN ? accent : onAccent;
    }

    private int color(Context context, String role) {
        int id = context.getResources().getIdentifier(theme.key + "_" + role, "color", context.getPackageName());
        return context.getColor(id);
    }
}
