package app.ownit.android;

import android.content.Context;
import android.graphics.Typeface;

/** OwnIt's one typeface, Source Serif (bundled in res/font, free under the SIL Open Font License). */
final class Fonts {
    private static Typeface regular, medium;

    private Fonts() {}

    static Typeface regular(Context c) {
        if (regular == null) regular = load(c, R.font.source_serif_regular, Typeface.NORMAL);
        return regular;
    }

    static Typeface medium(Context c) {
        if (medium == null) medium = load(c, R.font.source_serif_medium, Typeface.BOLD);
        return medium;
    }

    private static Typeface load(Context c, int id, int fallbackStyle) {
        try {
            Typeface t = c.getResources().getFont(id);
            if (t != null) return t;
        } catch (Exception ignored) { }
        return Typeface.create(Typeface.SERIF, fallbackStyle);
    }
}
