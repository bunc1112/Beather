package hr.auto.radio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity implements RadioService.Listener, WarmPool.Listener {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newFixedThreadPool(2);
    private final ExecutorService logos = Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> logoCache = new LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override
        protected int sizeOf(String k, Bitmap b) {
            return b.getRowBytes() * b.getHeight();
        }
    };
    private final Map<String, Boolean> logoFailed = new HashMap<>();
    private final Map<String, List<Station>> loaded = new HashMap<>();
    private final List<Station> shown = new ArrayList<>();
    private final List<TextView> tabViews = new ArrayList<>();
    private List<Station> webResults;

    private StationRepo repo;
    private Prefs prefs;
    private StationAdapter adapter;
    private GridView grid;
    private TextView info, npName, npStatus, npExtra, updateBtn;
    private ImageView btnFav, btnPlay, npLogo;
    private EditText search;
    private ProgressBar spinner;
    private LinearLayout tabRow;
    private String tab = "HR";
    private boolean updating;
    private String themeKey;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle b) {
        Lang.apply(this);
        super.onCreate(b);
        repo = new StationRepo(this);
        prefs = Prefs.get(this);
        Ui.load(this);
        themeKey = themeKey();
        Ui.window(this);
        setContentView(buildUi());
        tab = repo.lastTab();
        if (!validTab(tab)) tab = prefs.countries().get(0);
        rebuildTabs();
        selectTab(tab);
        Station last = repo.last();
        if (last != null && RadioService.current == null) {
            RadioService.current = last;
            if (repo.autoplay() && !RadioService.isActive()) {
                RadioService.play(this, last, repo.loadCache(tab));
            }
        }
        refreshNowPlaying();
        if (repo.updateDue()) main.postDelayed(() -> runUpdate(true), 4000);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED
                && !prefs.raw().getBoolean("asked_notif", false)) {
            prefs.put("asked_notif", true);
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        if (prefs.raw().getBoolean("auto_update_check", true)) Updater.checkQuietly(this);
    }

    private String themeKey() {
        return prefs.theme() + prefs.accent() + prefs.textScale() + prefs.tileSize() + prefs.lang() + prefs.showLogos()
                + prefs.countries();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!themeKey.equals(themeKey())) {
            recreate();
            return;
        }
        Ui.window(this);
        RadioService.listener = this;
        WarmPool.listener = this;
        startWarmUp();
        refreshNowPlaying();
        if ("FAV".equals(tab) || "MY".equals(tab)) {
            loaded.put(tab, repo.loadCache(tab));
            applyFilter();
        } else if (adapter != null) adapter.notifyDataSetChanged();
    }

    @Override
    protected void onPause() {
        if (RadioService.listener == this) RadioService.listener = null;
        if (WarmPool.listener == this) WarmPool.listener = null;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        net.shutdownNow();
        logos.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        // phone rotated: rebuild the layout (wide = one top row, narrow = two rows)
        String q = search == null ? "" : search.getText().toString();
        setContentView(buildUi());
        search.setText(q);
        rebuildTabs();
        selectTab(tab);
        refreshNowPlaying();
    }

    @Override
    public void onStateChanged() {
        refreshNowPlaying();
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    @Override
    public void onWarmChanged() {
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    /** Hardware keys on head units: media keys and the D-pad / rotary knob. */
    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        switch (code) {
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                RadioService.skip(this, 1);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                RadioService.skip(this, -1);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                togglePlay();
                return true;
        }
        return super.onKeyDown(code, e);
    }

    // ------------------------------------------------------------------ layout

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private boolean narrow() {
        return getResources().getConfiguration().screenWidthDp < 600;
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(8), dp(6), dp(8), dp(6));

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(tabRow);

        if (narrow()) {
            top.addView(hs, new LinearLayout.LayoutParams(-1, -2));
            root.addView(top, new LinearLayout.LayoutParams(-1, -2));
            top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.setPadding(dp(8), 0, dp(8), dp(6));
        } else {
            top.addView(hs, new LinearLayout.LayoutParams(0, -2, 1f));
        }

        search = new EditText(this);
        search.setHint(R.string.search_hint);
        search.setSingleLine(true);
        search.setTextColor(Ui.TEXT);
        search.setHintTextColor(Ui.MUTED);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16 * Ui.textScale);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        Ui.bg(search, Ui.rounded(this, Ui.CARD, 10));
        search.setPadding(dp(12), 0, dp(12), 0);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable e) {
                if (!"WEB".equals(tab)) applyFilter();
            }
        });
        search.setOnEditorActionListener((v, id, ev) -> {
            hideKeyboard();
            if (shown.isEmpty() || "WEB".equals(tab)) searchOnline();
            return true;
        });
        LinearLayout.LayoutParams slp = narrow() ? new LinearLayout.LayoutParams(0, dp(44), 1f)
                : new LinearLayout.LayoutParams(dp(220), dp(44));
        slp.leftMargin = narrow() ? 0 : dp(6);
        top.addView(search, slp);

        ImageView web = Ui.iconButton(this, Ui.Icon.GLOBE, Ui.CARD, Ui.TEXT, 10, 22);
        web.setContentDescription(getString(R.string.search_online));
        web.setOnClickListener(v -> searchOnline());
        addTopButton(top, web);

        updateBtn = Ui.labelButton(this, narrow() ? "" : getString(R.string.update), Ui.Icon.REFRESH);
        updateBtn.setContentDescription(getString(R.string.update));
        updateBtn.setOnClickListener(v -> runUpdate(false));
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(narrow() ? dp(44) : -2, dp(44));
        ulp.leftMargin = dp(6);
        if (narrow()) updateBtn.setPadding(dp(11), 0, 0, 0);
        top.addView(updateBtn, ulp);

        ImageView eq = Ui.iconButton(this, Ui.Icon.EQ, Ui.CARD, Ui.TEXT, 10, 22);
        eq.setContentDescription(getString(R.string.eq_title));
        eq.setOnClickListener(v -> startActivity(new Intent(this, EqualizerActivity.class)));
        addTopButton(top, eq);

        ImageView sleep = Ui.iconButton(this, Ui.Icon.TIMER, Ui.CARD, Ui.TEXT, 10, 22);
        sleep.setContentDescription(getString(R.string.sleep_title));
        sleep.setOnClickListener(v -> showSleep());
        addTopButton(top, sleep);

        ImageView gear = Ui.iconButton(this, Ui.Icon.GEAR, Ui.CARD, Ui.TEXT, 10, 22);
        gear.setContentDescription(getString(R.string.settings));
        gear.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        addTopButton(top, gear);

        root.addView(top, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout mid = new FrameLayout(this);
        grid = new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT);
        int[] col = {200, 260, 340};
        grid.setColumnWidth(dp(col[Math.max(0, Math.min(2, prefs.tileSize()))]));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(dp(8));
        grid.setVerticalSpacing(dp(8));
        grid.setPadding(dp(8), dp(2), dp(8), dp(8));
        grid.setClipToPadding(false);
        grid.setSelector(android.R.color.transparent);
        adapter = new StationAdapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, pos, id) -> {
            hideKeyboard();
            Station s = shown.get(pos);
            List<Station> list = new ArrayList<>(shown);
            if (RadioService.current != null && RadioService.current.uuid.equals(s.uuid) && RadioService.isActive()) return;
            RadioService.play(this, s, list);
            repo.saveLast(s, "WEB".equals(tab) ? repo.lastTab() : tab);
            refreshNowPlaying();
        });
        grid.setOnItemLongClickListener((p, v, pos, id) -> {
            showActions(shown.get(pos));
            return true;
        });
        mid.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        info = Ui.text(this, "", 17, Ui.MUTED, false);
        info.setGravity(Gravity.CENTER);
        info.setPadding(dp(32), 0, dp(32), 0);
        mid.addView(info, new FrameLayout.LayoutParams(-1, -1));
        spinner = new ProgressBar(this);
        spinner.setVisibility(View.GONE);
        mid.addView(spinner, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));
        root.addView(mid, new LinearLayout.LayoutParams(-1, 0, 1f));

        // now playing bar
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(8), dp(12), dp(8));
        npLogo = new ImageView(this);
        npLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Ui.bg(npLogo, Ui.rounded(this, Ui.CARD, 8));
        npLogo.setPadding(dp(4), dp(4), dp(4), dp(4));
        bar.addView(npLogo, new LinearLayout.LayoutParams(dp(60), dp(60)));
        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        txt.setPadding(dp(14), 0, dp(8), 0);
        npName = Ui.text(this, "", 20, Ui.TEXT, true);
        npName.setSingleLine(true);
        npName.setEllipsize(TextUtils.TruncateAt.END);
        npStatus = Ui.text(this, "", 15, Ui.MUTED, false);
        npStatus.setSingleLine(true);
        npStatus.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        npStatus.setMarqueeRepeatLimit(-1);
        npStatus.setSelected(true);
        npExtra = Ui.text(this, "", 12, Ui.MUTED, false);
        npExtra.setSingleLine(true);
        txt.addView(npName);
        txt.addView(npStatus);
        txt.addView(npExtra);
        bar.addView(txt, new LinearLayout.LayoutParams(0, -2, 1f));
        View.OnClickListener links = v -> {
            if (RadioService.current != null) showLinks(RadioService.current);
        };
        txt.setOnClickListener(links);
        npLogo.setOnClickListener(links);

        btnFav = Ui.iconButton(this, Ui.Icon.STAR_O, Ui.CARD, Ui.TEXT, 20, 30);
        btnFav.setContentDescription(getString(R.string.fav));
        btnFav.setOnClickListener(v -> {
            if (RadioService.current != null) toggleFav(RadioService.current);
        });
        ImageView prev = Ui.iconButton(this, Ui.Icon.PREV, Ui.CARD, Ui.TEXT, 20, 30);
        prev.setContentDescription(getString(R.string.n_prev));
        prev.setOnClickListener(v -> RadioService.skip(this, -1));
        btnPlay = Ui.iconButton(this, Ui.Icon.PLAY, Ui.ACCENT, Ui.ON_ACCENT, 20, 34);
        btnPlay.setContentDescription(getString(R.string.n_play));
        btnPlay.setOnClickListener(v -> togglePlay());
        ImageView next = Ui.iconButton(this, Ui.Icon.NEXT, Ui.CARD, Ui.TEXT, 20, 30);
        next.setContentDescription(getString(R.string.n_next));
        next.setOnClickListener(v -> RadioService.skip(this, 1));

        if (!narrow()) {
            bar.setBackgroundColor(Ui.BAR);
            addBarButton(bar, btnFav, 72);
            addBarButton(bar, prev, 80);
            addBarButton(bar, btnPlay, 80);
            addBarButton(bar, next, 80);
            root.addView(bar, new LinearLayout.LayoutParams(-1, dp(96)));
        } else {
            LinearLayout wrap = new LinearLayout(this);
            wrap.setOrientation(LinearLayout.VERTICAL);
            wrap.setBackgroundColor(Ui.BAR);
            wrap.addView(bar, new LinearLayout.LayoutParams(-1, dp(84)));
            LinearLayout btns = new LinearLayout(this);
            btns.setOrientation(LinearLayout.HORIZONTAL);
            btns.setPadding(dp(8), 0, dp(8), dp(10));
            for (View v : new View[]{btnFav, prev, btnPlay, next}) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(60), 1f);
                lp.leftMargin = dp(4);
                lp.rightMargin = dp(4);
                btns.addView(v, lp);
            }
            wrap.addView(btns);
            root.addView(wrap, new LinearLayout.LayoutParams(-1, -2));
        }
        return root;
    }

    private void addTopButton(LinearLayout row, View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(44), dp(44));
        lp.leftMargin = dp(6);
        row.addView(v, lp);
    }

    private void addBarButton(LinearLayout bar, View v, int w) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(w), dp(72));
        lp.leftMargin = dp(8);
        bar.addView(v, lp);
    }

    // ------------------------------------------------------------------ tabs

    private boolean validTab(String t) {
        return "FAV".equals(t) || "MY".equals(t) || prefs.countries().contains(t);
    }

    private static String countryName(Context c, String cc) {
        int id = c.getResources().getIdentifier("cc_" + cc.toLowerCase(Locale.ROOT), "string", c.getPackageName());
        return id != 0 ? c.getString(id) : cc;
    }

    private void rebuildTabs() {
        tabRow.removeAllViews();
        tabViews.clear();
        List<String[]> tabs = new ArrayList<>();
        tabs.add(new String[]{"FAV", getString(R.string.tab_fav)});
        if (!repo.customStations().isEmpty()) tabs.add(new String[]{"MY", getString(R.string.tab_my)});
        for (String cc : prefs.countries()) tabs.add(new String[]{cc, countryName(this, cc)});
        if (webResults != null) tabs.add(new String[]{"WEB", getString(R.string.tab_web)});
        for (final String[] t : tabs) {
            TextView v = Ui.text(this, t[1], 17, Ui.TEXT, true);
            v.setTag(t[0]);
            v.setGravity(Gravity.CENTER);
            v.setPadding(dp(16), 0, dp(16), 0);
            v.setOnClickListener(x -> selectTab(t[0]));
            if ("FAV".equals(t[0])) {
                v.setOnLongClickListener(x -> {
                    showWarmSettings();
                    return true;
                });
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(44));
            lp.rightMargin = dp(6);
            tabRow.addView(v, lp);
            tabViews.add(v);
        }
        paintTabs();
    }

    private void paintTabs() {
        for (TextView v : tabViews) {
            boolean sel = tab.equals(v.getTag());
            Ui.bg(v, Ui.rounded(this, sel ? Ui.ACCENT : Ui.CARD, 22));
            v.setTextColor(sel ? Ui.ON_ACCENT : Ui.TEXT);
        }
    }

    private void selectTab(String t) {
        tab = t;
        paintTabs();
        if ("FAV".equals(t) || "MY".equals(t)) {
            loaded.put(t, repo.loadCache(t));
            applyFilter();
        } else if ("WEB".equals(t)) {
            loaded.put("WEB", webResults == null ? new ArrayList<Station>() : webResults);
            applyFilter();
        } else {
            loadTab(t, false);
        }
    }

    private void loadTab(final String cc, boolean force) {
        if (loaded.get(cc) != null && !force) {
            applyFilter();
            return;
        }
        List<Station> cached = repo.loadCache(cc);
        if (!cached.isEmpty()) {
            loaded.put(cc, cached);
            applyFilter();
        } else {
            shown.clear();
            adapter.notifyDataSetChanged();
            info.setText("");
        }
        // Countries without a bundled list are fetched the first time they are opened.
        if (cached.isEmpty() || force) {
            spinner.setVisibility(View.VISIBLE);
            net.execute(() -> {
                List<Station> l = null;
                try {
                    l = repo.fetchCountry(cc);
                } catch (Exception ignored) {
                }
                final List<Station> res = l;
                main.post(() -> {
                    spinner.setVisibility(View.GONE);
                    if (res != null) loaded.put(cc, res);
                    if (cc.equals(tab)) {
                        if (res == null && shown.isEmpty()) info.setText(R.string.no_internet);
                        else applyFilter();
                    }
                });
            });
        }
    }

    private void applyFilter() {
        List<Station> src = loaded.get(tab);
        String q = search == null ? "" : search.getText().toString().trim().toLowerCase(Locale.ROOT);
        Set<String> hidden = repo.hidden();
        shown.clear();
        if (src != null) {
            for (Station s : src) {
                if (!"FAV".equals(tab) && !"WEB".equals(tab) && hidden.contains(s.uuid)) continue;
                if ("WEB".equals(tab) || q.length() == 0 || s.name.toLowerCase(Locale.ROOT).contains(q)
                        || s.tags.toLowerCase(Locale.ROOT).contains(q)) {
                    shown.add(s);
                }
            }
        }
        adapter.notifyDataSetChanged();
        grid.setSelection(0);
        if (!shown.isEmpty()) info.setText("");
        else if ("FAV".equals(tab) && q.length() == 0) info.setText(R.string.no_favs);
        else if (q.length() > 0) info.setText(getString(R.string.no_results, q));
        else if ("WEB".equals(tab)) info.setText(R.string.web_empty);
        else if (src != null && src.isEmpty()) info.setText("");
    }

    private void searchOnline() {
        final String q = search.getText().toString().trim();
        if (q.length() < 2) {
            Toast.makeText(this, R.string.search_type_more, Toast.LENGTH_SHORT).show();
            return;
        }
        hideKeyboard();
        spinner.setVisibility(View.VISIBLE);
        net.execute(() -> {
            List<Station> r = null;
            try {
                r = repo.searchOnline(q);
            } catch (Exception ignored) {
            }
            final List<Station> res = r;
            main.post(() -> {
                spinner.setVisibility(View.GONE);
                if (res == null) {
                    Toast.makeText(this, R.string.no_internet, Toast.LENGTH_LONG).show();
                    return;
                }
                webResults = res;
                rebuildTabs();
                selectTab("WEB");
            });
        });
    }

    // ------------------------------------------------------------------ now playing

    private void refreshNowPlaying() {
        if (npName == null) return;
        Station s = RadioService.current;
        if (s == null) {
            npName.setText(R.string.pick_station);
            npStatus.setText(R.string.pick_hint);
            npStatus.setTextColor(Ui.MUTED);
            npExtra.setText("");
            npLogo.setImageDrawable(null);
            Ui.setIcon(btnPlay, Ui.Icon.PLAY, Ui.ON_ACCENT);
            Ui.setIcon(btnFav, Ui.Icon.STAR_O, Ui.TEXT);
            return;
        }
        npName.setText(s.name);
        String st;
        int color;
        switch (RadioService.state) {
            case RadioService.LOADING:
                st = RadioService.error.length() > 0 ? RadioService.error : getString(R.string.st_connecting);
                color = Ui.MUTED;
                break;
            case RadioService.PLAYING:
                String t = RadioService.title;
                st = t.length() > 0 ? "♪ " + t : "● " + getString(R.string.st_playing) + "  ·  "
                        + (RadioService.error.length() > 0 ? RadioService.error : s.subtitle());
                color = Ui.ACCENT;
                break;
            case RadioService.ERROR:
                st = "⚠ " + RadioService.error + " — " + getString(R.string.try_other);
                color = Ui.RED;
                break;
            default:
                st = getString(R.string.st_stopped);
                color = Ui.MUTED;
        }
        if (!st.equals(npStatus.getText().toString())) npStatus.setText(st);
        npStatus.setTextColor(color);
        StringBuilder ex = new StringBuilder();
        if (RadioService.state == RadioService.PLAYING && RadioService.kbps > 0) ex.append(RadioService.kbps).append(" kbps");
        if (RadioService.state == RadioService.PLAYING && RadioService.title.length() > 0) {
            if (ex.length() > 0) ex.append("  ·  ");
            ex.append(s.subtitle());
        }
        if (RadioService.sleepAt > 0) {
            long left = Math.max(0, RadioService.sleepAt - System.currentTimeMillis());
            if (ex.length() > 0) ex.append("  ·  ");
            ex.append(getString(R.string.sleep_left, (int) (left / 60000), (int) (left / 1000 % 60)));
        }
        npExtra.setText(ex.toString());
        npExtra.setVisibility(ex.length() > 0 ? View.VISIBLE : View.GONE);
        Ui.setIcon(btnPlay, RadioService.isActive() ? Ui.Icon.STOP : Ui.Icon.PLAY, Ui.ON_ACCENT);
        boolean fav = repo.isFavourite(s);
        Ui.setIcon(btnFav, fav ? Ui.Icon.STAR : Ui.Icon.STAR_O, fav ? Ui.GOLD : Ui.TEXT);
        bindLogo(npLogo, s);
    }

    private void togglePlay() {
        if (RadioService.isActive()) {
            RadioService.stop(this);
        } else if (RadioService.current != null) {
            List<Station> list;
            synchronized (RadioService.playlist) {
                list = RadioService.playlist.isEmpty() ? new ArrayList<>(shown) : new ArrayList<>(RadioService.playlist);
            }
            RadioService.play(this, RadioService.current, list);
        } else if (!shown.isEmpty()) {
            RadioService.play(this, shown.get(0), new ArrayList<>(shown));
            repo.saveLast(shown.get(0), tab);
        }
        refreshNowPlaying();
    }

    private void toggleFav(Station s) {
        boolean now = repo.toggleFavourite(s);
        startWarmUp();
        Toast.makeText(this, now ? getString(R.string.fav_added, s.name) : getString(R.string.fav_removed), Toast.LENGTH_SHORT).show();
        if ("FAV".equals(tab)) {
            loaded.put("FAV", repo.favourites());
            applyFilter();
        } else adapter.notifyDataSetChanged();
        refreshNowPlaying();
    }

    private void startWarmUp() {
        WarmPool.warmUp(this, repo.favourites());
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.clearFocus();
    }

    // ------------------------------------------------------------------ logos

    private void bindLogo(final ImageView iv, Station s) {
        final String url = s.favicon == null ? "" : s.favicon;
        iv.setTag(url);
        Bitmap b = url.length() > 0 ? logoCache.get(url) : null;
        if (b != null) {
            iv.setImageBitmap(b);
            return;
        }
        iv.setImageDrawable(new Ui.Icon(Ui.Icon.PLAY, Ui.MUTED, dp(22)));
        if (!prefs.showLogos() || url.length() < 8 || logoFailed.containsKey(url)) return;
        logos.execute(() -> {
            final Bitmap bm = StationRepo.loadLogo(url, dp(96));
            main.post(() -> {
                if (bm == null) logoFailed.put(url, true);
                else logoCache.put(url, bm);
                if (url.equals(iv.getTag()) && bm != null) iv.setImageBitmap(bm);
            });
        });
    }

    // ------------------------------------------------------------------ station actions

    private void showActions(final Station s) {
        final List<String> labels = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        final boolean fav = repo.isFavourite(s);
        labels.add(getString(R.string.act_links));
        acts.add(() -> showLinks(s));
        labels.add(getString(fav ? R.string.act_unfav : R.string.act_fav));
        acts.add(() -> toggleFav(s));
        if (fav && "FAV".equals(tab)) {
            labels.add(getString(R.string.act_up));
            acts.add(() -> moveFav(s, -1));
            labels.add(getString(R.string.act_down));
            acts.add(() -> moveFav(s, 1));
        }
        labels.add(getString(R.string.act_add_link));
        acts.add(() -> addOwnLink(s));
        labels.add(getString(R.string.act_test));
        acts.add(() -> testLinks(s));
        if (s.custom) {
            labels.add(getString(R.string.act_edit));
            acts.add(() -> editCustom(this, s, this::afterCustomChange));
            labels.add(getString(R.string.act_delete));
            acts.add(() -> {
                repo.deleteCustom(s);
                afterCustomChange();
            });
        } else {
            labels.add(getString(R.string.act_copy_mine));
            acts.add(() -> {
                Station c = Station.fromApi(s.toJson());
                c.uuid = "";
                editCustom(this, c, this::afterCustomChange);
            });
        }
        if (!"FAV".equals(tab) && !"WEB".equals(tab)) {
            labels.add(getString(R.string.act_hide));
            acts.add(() -> {
                repo.setHidden(s, true);
                applyFilter();
                Toast.makeText(this, R.string.hidden_toast, Toast.LENGTH_LONG).show();
            });
        }
        if (s.homepage != null && s.homepage.startsWith("http")) {
            labels.add(getString(R.string.act_homepage));
            acts.add(() -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(s.homepage)));
                } catch (Exception ignored) {
                }
            });
        }
        Ui.dialog(this).setTitle(s.name)
                .setItems(labels.toArray(new String[0]), (d, w) -> acts.get(w).run())
                .setNegativeButton(R.string.close, null).show();
    }

    private void moveFav(Station s, int d) {
        repo.moveFavourite(s, d);
        loaded.put("FAV", repo.favourites());
        applyFilter();
        startWarmUp();
    }

    private void afterCustomChange() {
        rebuildTabs();
        if ("MY".equals(tab) || "FAV".equals(tab)) {
            if ("MY".equals(tab) && repo.customStations().isEmpty()) tab = "FAV";
            selectTab(tab);
        }
    }

    /** Add / edit one of "My stations": name + stream link (+ optional logo). */
    static void editCustom(final Activity a, final Station s, final Runnable done) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(a, 20);
        box.setPadding(p, p / 2, p, 0);
        final EditText name = new EditText(a);
        name.setHint(R.string.my_name);
        name.setText(s.name);
        name.setSingleLine(true);
        final EditText url = new EditText(a);
        url.setHint(R.string.my_url);
        url.setText(s.url);
        url.setSingleLine(true);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        final EditText logo = new EditText(a);
        logo.setHint(R.string.my_logo);
        logo.setText(s.favicon);
        logo.setSingleLine(true);
        logo.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        box.addView(name);
        box.addView(url);
        box.addView(logo);
        Ui.dialog(a).setTitle(s.uuid.length() == 0 ? R.string.my_add : R.string.act_edit).setView(box)
                .setPositiveButton(R.string.save, (d, w) -> {
                    String n = name.getText().toString().trim();
                    String u = url.getText().toString().trim();
                    if (n.length() == 0 || !(u.startsWith("http://") || u.startsWith("https://"))) {
                        Toast.makeText(a, R.string.my_invalid, Toast.LENGTH_LONG).show();
                        return;
                    }
                    s.name = n;
                    if (!u.equals(s.url)) {
                        if (s.url.length() > 0) s.addAlt(s.url);
                        s.alts.remove(u);
                        s.url = u;
                    }
                    s.favicon = logo.getText().toString().trim();
                    new StationRepo(a).saveCustom(s);
                    Toast.makeText(a, a.getString(R.string.my_saved, n), Toast.LENGTH_SHORT).show();
                    if (done != null) done.run();
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void addOwnLink(final Station s) {
        final EditText e = new EditText(this);
        e.setHint("https://…");
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(20), dp(8), dp(20), 0);
        f.addView(e);
        Ui.dialog(this).setTitle(getString(R.string.act_add_link) + " — " + s.name)
                .setMessage(R.string.add_link_msg).setView(f)
                .setPositiveButton(R.string.add_and_play, (d, w) -> {
                    String u = e.getText().toString().trim();
                    if (!(u.startsWith("http://") || u.startsWith("https://"))) {
                        Toast.makeText(this, R.string.my_invalid, Toast.LENGTH_LONG).show();
                        return;
                    }
                    repo.addUserLink(s, u);
                    RadioService.playLink(this, s, new ArrayList<>(shown), u);
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private static String linkLabel(String link) {
        String l = link.endsWith("#video") ? link.substring(0, link.length() - 6) : link;
        try {
            java.net.URL u = new java.net.URL(l);
            String path = u.getPath();
            if (path.length() > 28) path = "…" + path.substring(path.length() - 27);
            return (u.getProtocol().equals("https") ? "https  " : "http  ") + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "") + path;
        } catch (Exception e) {
            return l;
        }
    }

    private void showLinks(final Station s) {
        final List<String> links = repo.candidates(s);
        final String pinned = repo.getPinned(s);
        final String working = repo.lastWorking(s);
        final List<String> own = repo.userLinks(s);
        boolean isCur = RadioService.current != null && RadioService.current.uuid.equals(s.uuid);
        final String playing = isCur && RadioService.state == RadioService.PLAYING ? RadioService.nowLink : null;
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < links.size(); i++) {
            String l = links.get(i);
            StringBuilder sb = new StringBuilder();
            sb.append(i + 1).append(". ").append(linkLabel(l));
            StringBuilder tags = new StringBuilder();
            if (l.equals(playing)) tags.append("  ▶ ").append(getString(R.string.link_playing));
            if (l.equals(pinned)) tags.append("  • ").append(getString(R.string.link_pinned));
            else if (l.equals(working)) tags.append("  ✓ ").append(getString(R.string.link_worked));
            if (own.contains(l)) tags.append("  + ").append(getString(R.string.link_own));
            if (l.endsWith("#video")) tags.append("  ").append(getString(R.string.link_video));
            if (tags.length() > 0) sb.append("\n").append(tags.toString().trim());
            rows.add(sb.toString());
        }
        ArrayAdapter<String> ad = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, rows) {
            @Override
            public View getView(int pos, View cv, ViewGroup parent) {
                TextView t = (TextView) super.getView(pos, cv, parent);
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                t.setSingleLine(false);
                String l = links.get(pos);
                t.setTypeface(null, l.equals(playing) || l.equals(pinned) ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                return t;
            }
        };
        boolean fav = repo.isFavourite(s);
        AlertDialog.Builder b = Ui.dialog(this).setTitle(getString(R.string.pick_link_title, s.name))
                .setAdapter(ad, (d, w) -> {
                    String l = links.get(w);
                    repo.setPinned(s, l);
                    List<Station> list;
                    synchronized (RadioService.playlist) {
                        list = RadioService.playlist.isEmpty() ? new ArrayList<>(shown) : new ArrayList<>(RadioService.playlist);
                    }
                    RadioService.playLink(this, s, list, l);
                    Toast.makeText(this, R.string.link_pinned_toast, Toast.LENGTH_SHORT).show();
                })
                .setPositiveButton(fav ? R.string.act_unfav : R.string.act_fav, (d, w) -> toggleFav(s))
                .setNegativeButton(R.string.close, null);
        if (pinned != null) {
            b.setNeutralButton(R.string.link_auto, (d, w) -> {
                repo.setPinned(s, null);
                Toast.makeText(this, R.string.link_auto_toast, Toast.LENGTH_SHORT).show();
            });
        } else {
            b.setNeutralButton(R.string.act_add_link, (d, w) -> addOwnLink(s));
        }
        b.show();
    }

    /** Diagnostics: probe every link of a station and show which ones work. */
    private void testLinks(final Station s) {
        final List<String> links = repo.candidates(s);
        final TextView out = Ui.text(this, getString(R.string.testing), 14, Ui.light ? 0xFF222222 : 0xFFDDDDDD, false);
        out.setPadding(dp(20), dp(10), dp(20), dp(10));
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(out);
        final AlertDialog d = Ui.dialog(this).setTitle(getString(R.string.test_title, s.name)).setView(sv)
                .setPositiveButton(R.string.close, null).show();
        net.execute(() -> {
            final StringBuilder sb = new StringBuilder();
            int ok = 0;
            String firstOk = null;
            for (int i = 0; i < links.size(); i++) {
                if (!d.isShowing()) return;
                String l = links.get(i);
                StreamResolver.Result r = StreamResolver.probe(l);
                if (r.playUrl != null) {
                    ok++;
                    if (firstOk == null) firstOk = l;
                }
                sb.append(r.playUrl != null ? "✓ " : "✗ ").append(linkLabel(l));
                if (r.playUrl == null) sb.append("\n     ").append(r.error);
                else if (r.hls) sb.append("  (HLS)");
                sb.append("\n");
                final String now = sb.toString() + "\n" + getString(R.string.testing_n, i + 1, links.size());
                main.post(() -> out.setText(now));
            }
            final int okN = ok;
            final String best = firstOk;
            main.post(() -> {
                out.setText(sb + "\n" + getString(R.string.test_done, okN, links.size()));
                if (best != null && repo.getPinned(s) == null) repo.markWorking(s, best);
                adapter.notifyDataSetChanged();
            });
        });
    }

    private void showWarmSettings() {
        final boolean on = WarmPool.enabled(this);
        Ui.dialog(this).setTitle(R.string.warm_title)
                .setMessage(getString(on ? R.string.on : R.string.off) + "\n\n" + getString(R.string.warm_msg, prefs.warmCount()))
                .setPositiveButton(on ? R.string.turn_off : R.string.turn_on, (d, w) -> {
                    WarmPool.setEnabled(this, !on);
                    if (!on) startWarmUp();
                    adapter.notifyDataSetChanged();
                })
                .setNegativeButton(R.string.close, null).show();
    }

    private void showSleep() {
        final int[] mins = {0, 10, 15, 20, 30, 45, 60, 90, 120};
        String[] labels = new String[mins.length];
        labels[0] = getString(R.string.sleep_off);
        for (int i = 1; i < mins.length; i++) labels[i] = getString(R.string.sleep_min, mins[i]);
        Ui.dialog(this).setTitle(R.string.sleep_title).setItems(labels, (d, w) -> {
            RadioService.setSleep(this, mins[w]);
            Toast.makeText(this, w == 0 ? getString(R.string.sleep_off) : getString(R.string.sleep_set, mins[w]), Toast.LENGTH_SHORT).show();
            refreshNowPlaying();
        }).setNegativeButton(R.string.close, null).show();
    }

    // ------------------------------------------------------------------ update

    private void runUpdate(final boolean quiet) {
        if (updating) return;
        updating = true;
        updateBtn.setEnabled(false);
        if (!narrow()) updateBtn.setText(R.string.updating);
        if (!quiet) spinner.setVisibility(View.VISIBLE);
        net.execute(() -> {
            final StationRepo.UpdateResult r = repo.updateAll();
            main.post(() -> {
                updating = false;
                updateBtn.setEnabled(true);
                if (!narrow()) updateBtn.setText(R.string.update);
                spinner.setVisibility(View.GONE);
                loaded.clear();
                selectTab(tab);
                showUpdateResult(r, quiet);
            });
        });
    }

    private void showUpdateResult(StationRepo.UpdateResult r, boolean quiet) {
        boolean allFailed = r.failedCountries == r.countries;
        if (quiet) {
            if (!allFailed && r.added + r.removed + r.favsUpdated > 0) {
                String msg = getString(R.string.upd_toast, r.added, r.removed)
                        + (r.favsUpdated > 0 ? getString(R.string.upd_toast_favs, r.favsUpdated) : "");
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            }
            return;
        }
        String msg = allFailed ? getString(R.string.upd_no_net)
                : getString(R.string.upd_summary, r.total, r.added, r.removed, r.changedUrls, r.favsUpdated)
                + "\n\n" + r.perCountry.toString().trim()
                + (r.failedCountries > 0 ? "\n\n" + getString(R.string.upd_some_failed) : "");
        Ui.dialog(this).setTitle(allFailed ? R.string.upd_failed_title : R.string.upd_ok_title)
                .setMessage(msg).setPositiveButton(R.string.ok, null).show();
    }

    // ------------------------------------------------------------------ grid adapter

    private static final class Holder {
        ImageView logo;
        TextView name, sub;
        ImageView star;
    }

    private final class StationAdapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int p) { return shown.get(p); }
        @Override public long getItemId(int p) { return p; }

        @Override
        public View getView(int pos, View v, ViewGroup parent) {
            Holder h;
            int size = prefs.tileSize();
            if (v == null) {
                h = new Holder();
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                row.setMinimumHeight(dp(new int[]{56, 72, 92}[size]));
                h.logo = new ImageView(MainActivity.this);
                h.logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
                int ls = new int[]{36, 48, 64}[size];
                if (prefs.showLogos()) row.addView(h.logo, new LinearLayout.LayoutParams(dp(ls), dp(ls)));
                LinearLayout col = new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setPadding(dp(10), 0, dp(4), 0);
                float ts = new float[]{14, 16, 19}[size];
                h.name = Ui.text(MainActivity.this, "", ts, Ui.TEXT, true);
                h.name.setMaxLines(2);
                h.name.setEllipsize(TextUtils.TruncateAt.END);
                h.sub = Ui.text(MainActivity.this, "", ts - 3, Ui.MUTED, false);
                h.sub.setSingleLine(true);
                h.sub.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(h.name);
                col.addView(h.sub);
                row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
                h.star = new ImageView(MainActivity.this);
                h.star.setImageDrawable(new Ui.Icon(Ui.Icon.STAR, Ui.GOLD, dp(20)));
                h.star.setScaleType(ImageView.ScaleType.CENTER);
                row.addView(h.star, new LinearLayout.LayoutParams(dp(24), dp(24)));
                row.setTag(h);
                v = row;
            } else {
                h = (Holder) v.getTag();
            }
            Station s = shown.get(pos);
            boolean cur = RadioService.current != null && RadioService.current.uuid.equals(s.uuid);
            Ui.bg(v, Ui.rounded(MainActivity.this, cur ? Ui.CARD_ACTIVE : Ui.CARD, 12));
            h.name.setText(s.name);
            boolean fav = repo.isFavourite(s);
            String pre = "";
            if (fav && !cur) {
                if (WarmPool.isHot(s)) pre = "⚡ " + getString(R.string.warm_ready) + " · ";
                else if (WarmPool.isResolved(s)) pre = "✓ " + getString(R.string.warm_link) + " · ";
            }
            if (cur && RadioService.state == RadioService.PLAYING && RadioService.title.length() > 0) {
                h.sub.setText("♪ " + RadioService.title);
                h.sub.setTextColor(Ui.ACCENT);
            } else {
                h.sub.setText(pre + s.subtitle());
                h.sub.setTextColor(Ui.MUTED);
            }
            h.star.setVisibility(fav ? View.VISIBLE : View.INVISIBLE);
            boolean failed = !cur && repo.recentlyFailed(s);
            v.setAlpha(failed ? 0.55f : 1f);
            if (failed) h.sub.setText("⚠ " + getString(R.string.failed_last) + " · " + s.subtitle());
            if (prefs.showLogos()) bindLogo(h.logo, s);
            return v;
        }
    }
}
