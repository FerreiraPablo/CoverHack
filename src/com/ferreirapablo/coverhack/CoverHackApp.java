package com.ferreirapablo.coverhack;

import android.app.Application;

public class CoverHackApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        ShizukuClient.init(this);
        AutoStart.attach(this);
    }
}
