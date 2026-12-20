package com.ferreirapablo.coverhack;

final class Constants {
    static final String PREFS = "coverhack_prefs";
    static final String DIR = "/data/local/tmp/coverhack";
    static final String DAEMON = DIR + "/coverhackd";
    static final String POLICY_FILE = DIR + "/multistar_policy.txt";
    static final String REPO_FILE = DIR + "/multistar_list.txt";
    static final String DENSITY_FILE = DIR + "/app_density.txt";
    static final String LAUNCHER_CONFIG = DIR + "/launcher.conf";
    static final String HOTKEYS_CONFIG = DIR + "/rotation_hotkeys.conf";
    static final String FULL_ALLOW_MARKER = DIR + "/full_allow_list";
    static final String AUTO_HOME_OFF_MARKER = DIR + "/auto_home_off";
    static final String LEGACY_NIAGARA_OFF_MARKER = DIR + "/niagara_off";
    static final String RECENTS_OFF_MARKER = DIR + "/recents_off";

    static final String MULTISTAR = "com.samsung.android.multistar";
    static final String HONEYBOARD = "com.samsung.android.honeyboard";
    static final String SYSTEMUI = "com.android.systemui";
    static final String RECENTS_ACTIVITY =
            "com.sec.android.app.launcher/com.android.quickstep.RecentsActivity";
    static final String DEFAULT_LAUNCHER = "bitpit.launcher/.ui.HomeActivity";
    static final String HOTKEYS_KEYBOARD = "keyboard";
    static final String HOTKEYS_VOLUME = "volume";
    static final String HOTKEYS_AUTO = "auto";

    private Constants() {
    }
}
