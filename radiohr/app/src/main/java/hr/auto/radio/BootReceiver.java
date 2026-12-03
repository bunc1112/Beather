package hr.auto.radio;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Car head units: start the last station when the car is switched on (boot / quick-boot / ACC on).
 * Settings → "Start with the car".
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        Prefs p = Prefs.get(c);
        Context app = c.getApplicationContext();
        if (p.bootOpenApp()) {
            try {
                app.startActivity(new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) {
                // Android 10+ may block opening apps from the background; playback still starts.
            }
        }
        if (p.bootStart() && new StationRepo(app).last() != null && !RadioService.isActive()) {
            RadioService.start(app, "BOOT");
        }
    }
}
