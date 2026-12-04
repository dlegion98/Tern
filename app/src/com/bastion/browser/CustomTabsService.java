package com.bastion.browser;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;

/**
 * Lets apps (Gmail, Reddit, Discord, Telegram…) see Bastion as a Custom Tabs browser, so links they open come
 * to Bastion instead of falling back to Chrome. Calls are accepted (warmup, sessions, prefetch hints) so apps treat Tern as a working Custom Tabs
 * browser; the link itself then arrives as a normal intent, which Tern opens in its quick link view.
 */
public class CustomTabsService extends Service {
    static final String DESCRIPTOR = "android.support.customtabs.ICustomTabsService";

    private final Binder binder = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(DESCRIPTOR);
                return true;
            }
            try { data.enforceInterface(DESCRIPTOR); } catch (Exception ignored) {}
            if (reply != null) {
                reply.writeNoException();
                // ICustomTabsService: 4 = extraCommand (returns a Bundle: write null), 7 = postMessage (returns an
                // int: RESULT_SUCCESS = 0). Everything else returns a boolean, and we say yes: some apps (and the
                // Custom Tabs library) treat a browser that refuses warmup / newSession as broken and fall back
                // to Chrome.
                if (code == 4 || code == 7) reply.writeInt(0);
                else reply.writeInt(1);
            }
            return true;
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        binder.attachInterface(null, DESCRIPTOR);
        return binder;
    }
}
