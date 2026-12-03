package hr.auto.radio;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.view.KeyEvent;

/** Steering-wheel / Bluetooth media buttons when the player is not running (and on Android 4.x). */
public class MediaButtonReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (!Intent.ACTION_MEDIA_BUTTON.equals(i.getAction())) return;
        KeyEvent k = i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
        if (k == null || k.getAction() != KeyEvent.ACTION_DOWN) return;
        String a;
        switch (k.getKeyCode()) {
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                a = "NEXT";
                break;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                a = "PREV";
                break;
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                a = "RESUME";
                break;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                a = "PAUSE";
                break;
            case KeyEvent.KEYCODE_MEDIA_STOP:
                a = "STOP";
                break;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK:
                a = "TOGGLE";
                break;
            default:
                return;
        }
        if (RadioService.current == null) RadioService.current = new StationRepo(c).last();
        if (RadioService.current == null) return;
        if (a.equals("NEXT") || a.equals("PREV")) {
            synchronized (RadioService.playlist) {
                if (RadioService.playlist.isEmpty()) RadioService.playlist.addAll(new StationRepo(c).favourites());
            }
        }
        RadioService.start(c, a);
        if (isOrderedBroadcast()) abortBroadcast();
    }
}
