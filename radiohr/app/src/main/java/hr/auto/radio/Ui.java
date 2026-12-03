package hr.auto.radio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;

/** Colours, sizes and drawn icons (no icon fonts or emoji: they are missing on old head units). */
final class Ui {
    static int BG, CARD, CARD_ACTIVE, TEXT, MUTED, BAR, ACCENT, GOLD, RED, ON_ACCENT;
    static boolean light;
    static float textScale = 1f;

    static final int[] ACCENTS = {0xFF3FA9F5, 0xFF3FB950, 0xFFF0883E, 0xFFF85149, 0xFFA371F7, 0xFF2BB3A3, 0xFFE3B341};

    private Ui() {}

    static void load(Context c) {
        Prefs p = Prefs.get(c);
        String t = p.theme();
        light = t.equals("light");
        if (t.equals("black")) {
            BG = 0xFF000000; CARD = 0xFF121212; CARD_ACTIVE = 0xFF1A2A40; TEXT = 0xFFEDEDED; MUTED = 0xFF8E8E8E; BAR = 0xFF000000;
        } else if (light) {
            BG = 0xFFF3F5F8; CARD = 0xFFFFFFFF; CARD_ACTIVE = 0xFFD6E8FB; TEXT = 0xFF1B1F24; MUTED = 0xFF5B6570; BAR = 0xFFE6EAEF;
        } else {
            BG = 0xFF0D1117; CARD = 0xFF161B22; CARD_ACTIVE = 0xFF1F3A5F; TEXT = 0xFFE6EDF3; MUTED = 0xFF8B949E; BAR = 0xFF11161D;
        }
        ACCENT = ACCENTS[Math.max(0, Math.min(ACCENTS.length - 1, p.accent()))];
        GOLD = light ? 0xFFC08A00 : 0xFFF2C94C;
        RED = 0xFFF78166;
        ON_ACCENT = Color.WHITE;
        textScale = p.textScale() / 100f;
    }

    static int dialogTheme() {
        return light ? AlertDialog.THEME_DEVICE_DEFAULT_LIGHT : AlertDialog.THEME_DEVICE_DEFAULT_DARK;
    }

    static AlertDialog.Builder dialog(Context c) {
        return new AlertDialog.Builder(c, dialogTheme());
    }

    /** Window colours, keep-screen-on and full screen. */
    @SuppressWarnings("deprecation")
    static void window(Activity a) {
        Window w = a.getWindow();
        Prefs p = Prefs.get(a);
        boolean full = p.fullscreen();
        if (Build.VERSION.SDK_INT >= 21) {
            w.setStatusBarColor(BG);
            w.setNavigationBarColor(BG);
        }
        w.getDecorView().setBackgroundColor(BG);
        if (p.keepScreenOn()) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 30) {
            // Android 11+: modern API. On Android 15+ the app is always drawn edge-to-edge,
            // so the content is padded to stay clear of the status bar, nav bar and camera cut-out.
            Modern.apply(a, w, full);
            return;
        }
        if (full) {
            w.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            if (Build.VERSION.SDK_INT >= 19) {
                w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            }
        } else {
            w.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            if (Build.VERSION.SDK_INT >= 23 && light) {
                w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            } else if (Build.VERSION.SDK_INT >= 19) {
                w.getDecorView().setSystemUiVisibility(0);
            }
        }
    }

    @android.annotation.TargetApi(30)
    private static final class Modern {
        @SuppressWarnings("deprecation")
        static void apply(Activity a, Window w, final boolean full) {
            w.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            w.getDecorView().setSystemUiVisibility(0);
            android.view.WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                int lightBars = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                c.setSystemBarsAppearance(light ? lightBars : 0, lightBars);
                if (full) {
                    c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    c.hide(android.view.WindowInsets.Type.systemBars());
                } else {
                    c.show(android.view.WindowInsets.Type.systemBars());
                }
            }
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.layoutInDisplayCutoutMode = full
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
            w.setAttributes(lp);

            final View content = a.findViewById(android.R.id.content);
            if (content == null) return;
            content.setOnApplyWindowInsetsListener((v, in) -> {
                // Full screen: bars are hidden, only avoid the camera hole / notch.
                // Normal: keep everything between the status bar and the navigation bar.
                int types = full ? android.view.WindowInsets.Type.displayCutout()
                        : android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout();
                android.graphics.Insets i = in.getInsets(types);
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return in;
            });
            content.requestApplyInsets();
        }
    }

    static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    static GradientDrawable rounded(Context c, int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    @SuppressWarnings("deprecation")
    static void bg(View v, Drawable d) {
        if (Build.VERSION.SDK_INT >= 16) v.setBackground(d);
        else v.setBackgroundDrawable(d);
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * textScale);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    /** Button with a drawn icon, centred. */
    static ImageView iconButton(Context c, int icon, int bgColor, int fg, float radius, float iconDp) {
        ImageView b = new ImageView(c);
        b.setScaleType(ImageView.ScaleType.CENTER);
        bg(b, rounded(c, bgColor, radius));
        b.setImageDrawable(new Icon(icon, fg, dp(c, iconDp)));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    static void setIcon(ImageView b, int icon, int fg) {
        Drawable d = b.getDrawable();
        if (d instanceof Icon) ((Icon) d).set(icon, fg);
    }

    static TextView labelButton(Context c, String label, int icon) {
        TextView b = text(c, label, 15, TEXT, false);
        b.setGravity(Gravity.CENTER);
        bg(b, rounded(c, CARD, 10));
        int pad = dp(c, 12);
        b.setPadding(pad, 0, pad, 0);
        if (icon != 0) {
            int s = dp(c, 20);
            Icon d = new Icon(icon, TEXT, s);
            d.setBounds(0, 0, s, s);
            b.setCompoundDrawables(d, null, null, null);
            b.setCompoundDrawablePadding(label.length() > 0 ? dp(c, 6) : 0);
        }
        return b;
    }

    /** Vector icons drawn with Paths on a 24×24 grid. */
    static final class Icon extends Drawable {
        static final int PLAY = 1, STOP = 2, PREV = 3, NEXT = 4, STAR = 5, STAR_O = 6, GEAR = 7, EQ = 8,
                TIMER = 9, REFRESH = 10, SEARCH = 11, PLUS = 12, GLOBE = 13, MORE = 14;
        private int type, color;
        private final int size;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Icon(int type, int color, int sizePx) {
            this.type = type;
            this.color = color;
            this.size = sizePx;
        }

        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }

        void set(int type, int color) {
            this.type = type;
            this.color = color;
            invalidateSelf();
        }

        @Override
        public void draw(Canvas c) {
            float w = getBounds().width(), h = getBounds().height();
            float s = Math.min(w, h) / 24f;
            c.save();
            c.translate(getBounds().left + (w - 24 * s) / 2, getBounds().top + (h - 24 * s) / 2);
            c.scale(s, s);
            p.setColor(color);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            Path path = new Path();
            switch (type) {
                case PLAY:
                    fill();
                    path.moveTo(7, 4.5f); path.lineTo(19.5f, 12); path.lineTo(7, 19.5f); path.close();
                    c.drawPath(path, p);
                    break;
                case STOP:
                    fill();
                    c.drawRoundRect(new RectF(6, 6, 18, 18), 2, 2, p);
                    break;
                case PREV:
                    fill();
                    c.drawRect(5, 5.5f, 7.5f, 18.5f, p);
                    path.moveTo(19, 5.5f); path.lineTo(8.5f, 12); path.lineTo(19, 18.5f); path.close();
                    c.drawPath(path, p);
                    break;
                case NEXT:
                    fill();
                    c.drawRect(16.5f, 5.5f, 19, 18.5f, p);
                    path.moveTo(5, 5.5f); path.lineTo(15.5f, 12); path.lineTo(5, 18.5f); path.close();
                    c.drawPath(path, p);
                    break;
                case STAR:
                case STAR_O:
                    for (int i = 0; i < 10; i++) {
                        double a = Math.PI / 2 + i * Math.PI / 5;
                        float r = i % 2 == 0 ? 9.5f : 4f;
                        float x = 12 + (float) (Math.cos(a) * r), y = 12.8f - (float) (Math.sin(a) * r);
                        if (i == 0) path.moveTo(x, y);
                        else path.lineTo(x, y);
                    }
                    path.close();
                    if (type == STAR) fill();
                    else stroke(1.8f);
                    c.drawPath(path, p);
                    break;
                case GEAR:
                    stroke(2.6f);
                    c.drawCircle(12, 12, 5.5f, p);
                    for (int i = 0; i < 8; i++) {
                        double a = i * Math.PI / 4;
                        c.drawLine(12 + (float) Math.cos(a) * 8.2f, 12 + (float) Math.sin(a) * 8.2f,
                                12 + (float) Math.cos(a) * 10.4f, 12 + (float) Math.sin(a) * 10.4f, p);
                    }
                    break;
                case EQ:
                    stroke(2f);
                    c.drawLine(6, 4, 6, 20, p);
                    c.drawLine(12, 4, 12, 20, p);
                    c.drawLine(18, 4, 18, 20, p);
                    fill();
                    c.drawCircle(6, 15, 2.8f, p);
                    c.drawCircle(12, 8, 2.8f, p);
                    c.drawCircle(18, 12.5f, 2.8f, p);
                    break;
                case TIMER:
                    stroke(2f);
                    c.drawCircle(12, 13, 8, p);
                    c.drawLine(12, 13, 12, 8.5f, p);
                    c.drawLine(12, 13, 15.5f, 15, p);
                    c.drawLine(9.5f, 2.5f, 14.5f, 2.5f, p);
                    break;
                case REFRESH:
                    stroke(2.2f);
                    c.drawArc(new RectF(4.5f, 4.5f, 19.5f, 19.5f), -60, 300, false, p);
                    fill();
                    path.moveTo(15.5f, 2.5f); path.lineTo(21.5f, 6.5f); path.lineTo(15, 9.5f); path.close();
                    c.drawPath(path, p);
                    break;
                case SEARCH:
                    stroke(2.2f);
                    c.drawCircle(10, 10, 6, p);
                    c.drawLine(14.5f, 14.5f, 20, 20, p);
                    break;
                case PLUS:
                    stroke(2.4f);
                    c.drawLine(12, 5, 12, 19, p);
                    c.drawLine(5, 12, 19, 12, p);
                    break;
                case GLOBE:
                    stroke(1.8f);
                    c.drawCircle(12, 12, 8.5f, p);
                    c.drawOval(new RectF(8, 3.5f, 16, 20.5f), p);
                    c.drawLine(3.5f, 12, 20.5f, 12, p);
                    break;
                case MORE:
                    fill();
                    c.drawCircle(12, 5.5f, 2, p);
                    c.drawCircle(12, 12, 2, p);
                    c.drawCircle(12, 18.5f, 2, p);
                    break;
            }
            c.restore();
        }

        private void fill() {
            p.setStyle(Paint.Style.FILL);
        }

        private void stroke(float w) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(w);
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
