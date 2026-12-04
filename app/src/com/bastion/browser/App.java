package com.bastion.browser;

import android.app.Application;

/** Starts before any screen, so even a crash while the app is opening leaves a report to share. */
public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                MainActivity.writeCrash(App.this, t, e);
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
    }
}
