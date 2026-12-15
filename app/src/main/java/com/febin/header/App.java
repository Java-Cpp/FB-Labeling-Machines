package com.febin.header;

import android.app.Application;

public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Session.init(this);
        Db.get(this);
    }
}
