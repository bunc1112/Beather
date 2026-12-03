package hr.auto.radio;

import android.app.Application;
import android.content.Context;

/** Holds the application context, installs the TLS fixes and applies the chosen language. */
public class App extends Application {
    static Context ctx;

    @Override
    public void onCreate() {
        super.onCreate();
        ctx = getApplicationContext();
        Lang.apply(this);
        Net.init(this);
    }

    static String s(int id, Object... args) {
        return args.length == 0 ? ctx.getString(id) : ctx.getString(id, args);
    }
}
