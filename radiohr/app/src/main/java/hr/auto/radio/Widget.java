package hr.auto.radio;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.RemoteViews;

/** Home-screen widget: station, song / status and ⏮ ▶ ⏭ — handy on head-unit launchers. */
public class Widget extends AppWidgetProvider {
    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        render(c, m, ids);
    }

    static void updateAll(Context c) {
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            int[] ids = m.getAppWidgetIds(new ComponentName(c, Widget.class));
            if (ids != null && ids.length > 0) render(c, m, ids);
        } catch (Exception ignored) {
        }
    }

    private static PendingIntent svc(Context c, String action, int code) {
        Intent i = new Intent(c, RadioService.class).setAction(action);
        int f = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        if (Build.VERSION.SDK_INT >= 26) return PendingIntent.getForegroundService(c, 100 + code, i, f);
        return PendingIntent.getService(c, 100 + code, i, f);
    }

    private static void render(Context c, AppWidgetManager m, int[] ids) {
        Station s = RadioService.current != null ? RadioService.current : new StationRepo(c).last();
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        v.setTextViewText(R.id.w_name, s == null ? c.getString(R.string.app_name) : s.name);
        v.setTextViewText(R.id.w_status, RadioService.statusText(c));
        boolean active = RadioService.isActive();
        v.setImageViewResource(R.id.w_play, active ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play);
        v.setOnClickPendingIntent(R.id.w_prev, svc(c, "PREV", 1));
        v.setOnClickPendingIntent(R.id.w_play, svc(c, active ? "PAUSE" : "RESUME", 2));
        v.setOnClickPendingIntent(R.id.w_next, svc(c, "NEXT", 3));
        int f = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        v.setOnClickPendingIntent(R.id.w_text, PendingIntent.getActivity(c, 110,
                new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), f));
        m.updateAppWidget(ids, v);
    }
}
