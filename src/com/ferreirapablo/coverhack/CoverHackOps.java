package com.ferreirapablo.coverhack;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Port of the on-device parts of coverhack.ps1 (allow list, density, nav/taskbar, daemon control). */
final class CoverHackOps {
    private static final String REPO_KEY = "multistar_setting_repository";
    private static final String POLICY_KEY = "multistar_cover_widget_policy_list";
    private static final String BACKUP_POLICY = "backup_policy_orig";
    private static final String BACKUP_REPO = "backup_repo_orig";
    private static final String DENSITY_PREF = "cover_app_density";

    private static final String MULTISTAR_KEY_TEXT = "goodlock_multist";
    private static final byte[] MULTISTAR_IV = {
            1, 2, 3, 4, 5, 6, 7, 8, 9, 16, 17, 18, 19, 20, 21, 22
    };

    private static final Pattern PACKAGE_LINE =
            Pattern.compile("^\\s*package:([A-Za-z0-9_.]+)\\s*$");
    private static final Pattern ACTIVITY_LINE =
            Pattern.compile("^\\s*([A-Za-z0-9_.]+)/[A-Za-z0-9_.$]+\\s*$");
    private static final Pattern COMPONENT_LINE =
            Pattern.compile("^\\s*([A-Za-z0-9_.]+/[A-Za-z0-9_.$]+)\\s*$");

    static final class LauncherOption {
        final String component;
        final String label;

        LauncherOption(String component, String label) {
            this.component = component;
            this.label = label;
        }
    }

    static final class AllowSummary {
        final int total;
        final int launchable;
        final List<String> extras;

        AllowSummary(int total, int launchable, List<String> extras) {
            this.total = total;
            this.launchable = launchable;
            this.extras = extras;
        }
    }

    private CoverHackOps() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE);
    }

    private static String sh(String command) throws Exception {
        String out = ShizukuClient.exec(command);
        return out == null ? "" : out;
    }

    private static String shTrim(String command) throws Exception {
        return sh(command).trim();
    }

    private static String getSecureSetting(String key) throws Exception {
        String value = shTrim("settings get secure " + key);
        if ("null".equals(value)) {
            return "";
        }
        return value;
    }

    static List<String> readListAsset(Context context, String name) throws Exception {
        List<String> result = new ArrayList<>();
        String text = AssetDeployer.readAssetText(context, name);
        for (String line : text.split("\\r?\\n")) {
            String t = line.trim();
            if (!t.isEmpty() && !t.startsWith("#")) {
                result.add(t);
            }
        }
        return result;
    }

    /**
     * Explicit exclusions plus the current default HOME launcher package. Allowing the default
     * HOME package on the cover screen makes system_server redirect HOME intents to display 1,
     * which crashes singleTask launchers. One UI Launcher stays allowed because cover Recents
     * depends on it.
     */
    private static List<String> getExcludedPackages(Context context) throws Exception {
        List<String> excluded = new ArrayList<>(readListAsset(context, "allow_exclude.txt"));
        String defaultHome = resolveDefaultHomeLauncher(context);
        if (validComponent(defaultHome)) {
            String pkg = defaultHome.substring(0, defaultHome.indexOf('/'));
            if (!pkg.equals("com.sec.android.app.launcher") && !excluded.contains(pkg)) {
                excluded.add(pkg);
            }
        }
        return excluded;
    }

    static List<String> getInstalledPackages() throws Exception {
        String out = sh("pm list packages --user 0");
        TreeSet<String> result = new TreeSet<>();
        for (String line : out.split("\\r?\\n")) {
            Matcher m = PACKAGE_LINE.matcher(line);
            if (m.matches()) {
                result.add(m.group(1));
            }
        }
        return new ArrayList<>(result);
    }

    static List<String> getLaunchablePackages() throws Exception {
        String out = sh("cmd package query-activities --brief --user 0 "
                + "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER");
        TreeSet<String> result = new TreeSet<>();
        for (String line : out.split("\\r?\\n")) {
            Matcher m = ACTIVITY_LINE.matcher(line);
            if (m.matches()) {
                result.add(m.group(1));
            }
        }
        return new ArrayList<>(result);
    }

    private static String[] readMultiStarParts() throws Exception {
        String raw = getSecureSetting(REPO_KEY);
        if (raw.isEmpty()) {
            throw new IllegalStateException("multistar_setting_repository is empty/unset. "
                    + "Open MultiStar once on the phone so it creates its settings.");
        }
        String[] parts = raw.split("/", -1);
        if (parts.length < 26) {
            throw new IllegalStateException("Unexpected multistar_setting_repository format "
                    + "(parts=" + parts.length + ").");
        }
        return parts;
    }

    static List<String> getCurrentAllowList() throws Exception {
        String[] parts = readMultiStarParts();
        TreeSet<String> result = new TreeSet<>();
        if (!parts[20].isEmpty()) {
            for (String pkg : parts[20].split(";")) {
                if (!pkg.isEmpty()) {
                    result.add(pkg);
                }
            }
        }
        return new ArrayList<>(result);
    }

    private static String protectPackageName(String pkg) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        SecretKeySpec key = new SecretKeySpec(
                MULTISTAR_KEY_TEXT.getBytes(StandardCharsets.US_ASCII), "AES");
        cipher.init(Cipher.ENCRYPT_MODE, key, new IvParameterSpec(MULTISTAR_IV));
        return Base64.encodeToString(
                cipher.doFinal(pkg.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
    }

    private static String unprotectPackageName(String b64) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        SecretKeySpec key = new SecretKeySpec(
                MULTISTAR_KEY_TEXT.getBytes(StandardCharsets.US_ASCII), "AES");
        cipher.init(Cipher.DECRYPT_MODE, key, new IvParameterSpec(MULTISTAR_IV));
        return new String(cipher.doFinal(Base64.decode(b64, Base64.DEFAULT)), StandardCharsets.UTF_8);
    }

    static int getDensity(Context context) {
        return prefs(context).getInt(DENSITY_PREF, 0);
    }

    private static void backupOnce(Context context, String key, String value) {
        if (value == null || value.isEmpty() || "null".equals(value)) {
            return;
        }
        SharedPreferences sp = prefs(context);
        if (!sp.contains(key)) {
            sp.edit().putString(key, value).apply();
        }
    }

    static void writeCoverPolicyList(Context context, List<String> allowed, int density)
            throws Exception {
        String raw = getSecureSetting(POLICY_KEY);
        backupOnce(context, BACKUP_POLICY, raw);

        Map<String, String> entries = new LinkedHashMap<>();
        if (!raw.isEmpty()) {
            for (String entry : raw.split(";")) {
                if (entry.isEmpty()) {
                    continue;
                }
                String[] p = entry.split(",", -1);
                if (p.length < 3) {
                    continue;
                }
                try {
                    String pkg = unprotectPackageName(p[0]);
                    entries.put(pkg, entry);
                } catch (Throwable ignored) {
                    // Keep unknown/corrupt entries out, just like the PowerShell script.
                }
            }
        }

        for (String pkg : new TreeSet<>(allowed)) {
            String densityPart;
            if (pkg.equals(Constants.SYSTEMUI) || pkg.startsWith(Constants.SYSTEMUI + ".")) {
                // SystemUI cover home / lock screen must stay at native 340 dpi.
                densityPart = "-1,1";
            } else if (density > 0) {
                densityPart = density + ",1";
            } else {
                densityPart = "-1,1";
            }
            entries.put(pkg, protectPackageName(pkg) + "," + densityPart);
        }

        TreeSet<String> sorted = new TreeSet<>(entries.values());
        String policy = android.text.TextUtils.join(";", sorted);
        ShizukuClient.writeTextFile(Constants.POLICY_FILE, policy);
        sh("settings put secure " + POLICY_KEY + " \"$(cat " + Constants.POLICY_FILE + ")\"");
    }

    static int writeMultiStarPackages(Context context, List<String> packages) throws Exception {
        List<String> all = new ArrayList<>(new TreeSet<>(packages));
        String[] parts = readMultiStarParts();
        backupOnce(context, BACKUP_REPO, String.join("/", parts));

        TreeSet<String> sorted = new TreeSet<>(all);
        parts[20] = android.text.TextUtils.join(";", sorted);
        StringBuilder field25 = new StringBuilder();
        for (String pkg : sorted) {
            if (field25.length() > 0) {
                field25.append(';');
            }
            field25.append(pkg).append(",0");
        }
        parts[25] = field25.toString();

        String repo = android.text.TextUtils.join("/", parts);
        ShizukuClient.writeTextFile(Constants.REPO_FILE, repo);
        sh("settings put secure " + REPO_KEY + " \"$(cat " + Constants.REPO_FILE + ")\"");
        writeCoverPolicyList(context, all, getDensity(context));
        return all.size();
    }

    static String allowCurated(Context context) throws Exception {
        List<String> installed = getInstalledPackages();
        if (installed.isEmpty()) {
            throw new IllegalStateException("Could not read the installed package list.");
        }
        List<String> launchable = getLaunchablePackages();
        if (launchable.isEmpty()) {
            throw new IllegalStateException("Could not read launchable activities.");
        }
        List<String> extras = readListAsset(context, "allow_extra.txt");
        List<String> excluded = getExcludedPackages(context);

        TreeSet<String> all = new TreeSet<>();
        all.addAll(launchable);
        all.addAll(extras);
        all.removeIf(pkg -> !installed.contains(pkg) || excluded.contains(pkg));
        if (all.size() > 280) {
            throw new IllegalStateException("Curated list has " + all.size()
                    + " entries (limit 280 for MultiStar's 288-icon widget budget).");
        }
        int n = writeMultiStarPackages(context, new ArrayList<>(all));
        sh("rm -f " + Constants.FULL_ALLOW_MARKER + "; pm enable --user 0 " + Constants.MULTISTAR);
        long launchCount = launchable.stream().filter(all::contains).count();
        return "Curated mode: " + n + " packages allowed (" + launchCount + " launchable + "
                + (n - launchCount) + " extras; " + n + "/288 MultiStar icon budget). "
                + "MultiStar re-enabled.";
    }

    static String allowAdd(Context context, List<String> add) throws Exception {
        if (add.isEmpty()) {
            throw new IllegalArgumentException("Enter at least one package name.");
        }
        List<String> installed = getInstalledPackages();
        List<String> current = getCurrentAllowList();
        if (current.size() > 288) {
            throw new IllegalStateException("Current list has " + current.size()
                    + " entries (full allow-all-apps mode). Run Curated first.");
        }
        List<String> missing = new ArrayList<>();
        for (String pkg : add) {
            if (!installed.contains(pkg)) {
                missing.add(pkg);
            }
        }
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("Not installed: " + String.join(", ", missing));
        }
        List<String> excluded = getExcludedPackages(context);
        List<String> blocked = new ArrayList<>();
        for (String pkg : add) {
            if (excluded.contains(pkg)) {
                blocked.add(pkg);
            }
        }
        if (!blocked.isEmpty()) {
            throw new IllegalArgumentException("Kept out of the allow list (default HOME launcher / "
                    + "allow_exclude.txt): " + String.join(", ", blocked));
        }
        TreeSet<String> next = new TreeSet<>(current);
        next.addAll(add);
        if (next.size() > 280) {
            throw new IllegalStateException("Adding these would make " + next.size()
                    + " entries; limit is 280 (widget cap is 288 icons).");
        }
        int n = writeMultiStarPackages(context, new ArrayList<>(next));
        sh("rm -f " + Constants.FULL_ALLOW_MARKER + "; pm enable --user 0 " + Constants.MULTISTAR);
        return "Added. Allow list now has " + n + " packages (" + n + "/288 icon budget).";
    }

    static String allowRemove(Context context, List<String> remove) throws Exception {
        if (remove.isEmpty()) {
            throw new IllegalArgumentException("Enter at least one package name.");
        }
        TreeSet<String> next = new TreeSet<>(getCurrentAllowList());
        next.removeAll(remove);
        int n = writeMultiStarPackages(context, new ArrayList<>(next));
        return "Removed. Allow list now has " + n + " packages (" + n + "/288 icon budget).";
    }

    static String allowAllApps(Context context) throws Exception {
        List<String> installed = getInstalledPackages();
        if (installed.isEmpty()) {
            throw new IllegalStateException("Could not read the installed package list.");
        }
        List<String> excluded = getExcludedPackages(context);
        TreeSet<String> all = new TreeSet<>();
        for (String pkg : installed) {
            if (!excluded.contains(pkg)) {
                all.add(pkg);
            }
        }
        int n = writeMultiStarPackages(context, new ArrayList<>(all));
        sh("pm disable-user --user 0 " + Constants.MULTISTAR);
        sh("touch " + Constants.FULL_ALLOW_MARKER);
        return "Full mode: " + n + " packages allowed. MultiStar disabled + guarded.";
    }

    static String setDensity(Context context, int dpi) throws Exception {
        if (dpi != 0 && (dpi < 200 || dpi > 560)) {
            throw new IllegalArgumentException("Density must be between 200 and 560, or default.");
        }
        List<String> current = getCurrentAllowList();
        prefs(context).edit().putInt(DENSITY_PREF, dpi).apply();
        if (dpi == 0) {
            sh("rm -f " + Constants.DENSITY_FILE);
        } else {
            ShizukuClient.writeTextFile(Constants.DENSITY_FILE, String.valueOf(dpi));
        }
        writeCoverPolicyList(context, current, dpi);
        if (dpi == 0) {
            return "Cover app density reset to native 340 dpi for " + current.size()
                    + " packages.";
        }
        String effect = dpi < 340 ? "smaller UI / more content"
                : dpi > 340 ? "bigger UI / less content" : "stock size";
        return "Cover apps set to " + dpi + " dpi (" + effect + ") for " + current.size()
                + " packages. Reopen running cover apps to apply.";
    }

    static AllowSummary getAllowSummary(Context context) throws Exception {
        List<String> current = getCurrentAllowList();
        List<String> launchable = getLaunchablePackages();
        List<String> extras = new ArrayList<>();
        int launchCount = 0;
        for (String pkg : current) {
            if (launchable.contains(pkg)) {
                launchCount++;
            } else {
                extras.add(pkg);
            }
        }
        Collections.sort(extras);
        return new AllowSummary(current.size(), launchCount, extras);
    }

    static String startDaemon(Context context) throws Exception {
        AssetDeployer.ensureDeployed(context, false);
        sh("sh " + Constants.DIR + "/start.sh");
        return DaemonClient.ping() ? "Daemon started" : "Daemon did not respond";
    }

    static String stopDaemon() throws Exception {
        DaemonClient.send("stop", 800);
        try {
            sh("sh " + Constants.DIR + "/stop.sh");
        } catch (Throwable ignored) {
        }
        return "Daemon stopped";
    }

    static String recents() throws Exception {
        if (DaemonClient.ping()) {
            String reply = DaemonClient.send("recents", 900);
            if (reply != null) return "Recents opened";
        }
        sh("am start -n " + Constants.RECENTS_ACTIVITY + " --display 1");
        return "Recents opened";
    }

    static String launcher(Context context) throws Exception {
        if (DaemonClient.ping()) {
            String reply = DaemonClient.send("launcher", 900);
            if (reply != null && reply.startsWith("ok")) return "Launcher opened";
        }
        String component = getSelectedLauncher(context);
        if (component == null || component.isEmpty()) {
            throw new IllegalStateException("No cover launcher selected. Choose an installed HOME launcher.");
        }
        sh("am start --display 1 -n " + component);
        return "Launcher opened";
    }

    private static boolean fallbackHomeComponent(String component) {
        if (component == null || component.isEmpty()) return true;
        return component.equals("com.android.settings/.FallbackHome")
                || component.contains("ResolverActivity")
                || component.startsWith("android/");
    }

    private static String lastHomeComponentLine(String out) {
        String found = "";
        if (out == null) return found;
        for (String line : out.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (COMPONENT_LINE.matcher(trimmed).matches() && !fallbackHomeComponent(trimmed)) {
                found = trimmed;
            }
        }
        return found;
    }

    private static String firstHomeComponentLine(String out) {
        if (out == null) return "";
        for (String line : out.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (COMPONENT_LINE.matcher(trimmed).matches() && !fallbackHomeComponent(trimmed)) {
                return trimmed;
            }
        }
        return "";
    }

    private static String resolveDefaultHomeLauncherLocal(Context context) {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            PackageManager pm = context.getPackageManager();
            ResolveInfo info = pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            if (info != null && info.activityInfo != null) {
                String component = info.activityInfo.packageName + "/"
                        + info.activityInfo.name;
                if (validComponent(component) && !fallbackHomeComponent(component)) {
                    return component;
                }
            }
            for (ResolveInfo candidate : pm.queryIntentActivities(home, 0)) {
                if (candidate.activityInfo != null) {
                    String component = candidate.activityInfo.packageName + "/"
                            + candidate.activityInfo.name;
                    if (validComponent(component) && !fallbackHomeComponent(component)) {
                        return component;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    static String resolveDefaultHomeLauncher(Context context) {
        try {
            String out = sh("cmd package resolve-activity --brief --user 0 "
                    + "-a android.intent.action.MAIN -c android.intent.category.HOME");
            String component = lastHomeComponentLine(out);
            if (validComponent(component)) return component;
        } catch (Throwable ignored) {
        }
        try {
            String out = sh("cmd package query-activities --brief --user 0 "
                    + "-a android.intent.action.MAIN -c android.intent.category.HOME");
            String component = firstHomeComponentLine(out);
            if (validComponent(component)) return component;
        } catch (Throwable ignored) {
        }
        return resolveDefaultHomeLauncherLocal(context);
    }

    private static String getDaemonLauncher() {
        try {
            if (!DaemonClient.ping()) return "";
            String reply = DaemonClient.send("launcher get", 500);
            if (reply == null) return "";
            int idx = reply.indexOf("launcher=");
            if (idx < 0) return "";
            String component = reply.substring(idx + "launcher=".length()).trim();
            return validComponent(component) ? component : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** Local (no Shizuku) launcher lookup for widgets: daemon -> prefs -> default HOME. */
    static String getSelectedLauncherLocal(Context context) {
        String component = getDaemonLauncher();
        if (validComponent(component)) return component;
        component = prefs(context).getString("launcher_component", "");
        if (validComponent(component)) return component;
        return resolveDefaultHomeLauncherLocal(context);
    }

    static String getSelectedLauncher(Context context) throws Exception {
        String component = getDaemonLauncher();
        if (validComponent(component)) return component;
        try {
            component = sh("cat " + Constants.LAUNCHER_CONFIG + " 2>/dev/null").trim();
        } catch (Throwable ignored) {
            component = "";
        }
        if (validComponent(component)) return component;
        component = prefs(context).getString("launcher_component", "");
        if (validComponent(component)) return component;
        return resolveDefaultHomeLauncher(context);
    }

    static void setLauncher(Context context, String component) throws Exception {
        if (!validComponent(component)) {
            throw new IllegalArgumentException("Invalid launcher component: " + component);
        }
        prefs(context).edit().putString("launcher_component", component).apply();
        if (DaemonClient.ping()) {
            String reply = DaemonClient.send("launcher set " + component, 900);
            if (reply != null && reply.startsWith("ok")) {
                return;
            }
        }
        ShizukuClient.writeTextFile(Constants.LAUNCHER_CONFIG, component + "\n");
    }

    private static boolean validComponent(String component) {
        if (component == null || component.isEmpty() || component.length() > 240) return false;
        int slash = component.indexOf('/');
        if (slash <= 0 || slash == component.length() - 1) return false;
        for (int i = 0; i < component.length(); i++) {
            char c = component.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == '.' || c == '_' || c == '/'
                    || c == '$' || c == '-')) {
                return false;
            }
        }
        return true;
    }

    private static String resolveLauncherLabel(Context context, String component) {
        try {
            ComponentName cn = ComponentName.unflattenFromString(component);
            if (cn != null) {
                PackageManager pm = context.getPackageManager();
                CharSequence label = pm.getActivityInfo(cn, 0).loadLabel(pm);
                if (label != null && label.length() > 0) {
                    return label.toString();
                }
            }
        } catch (Throwable ignored) {
        }
        return component;
    }

    static String getLauncherLabel(Context context, String component) {
        return resolveLauncherLabel(context, component);
    }

    static List<LauncherOption> getAvailableLaunchers(Context context) throws Exception {
        TreeSet<String> components = new TreeSet<>();
        try {
            String out = sh("cmd package query-activities --brief --user 0 "
                    + "-a android.intent.action.MAIN -c android.intent.category.HOME");
            for (String line : out.split("\\r?\\n")) {
                Matcher m = COMPONENT_LINE.matcher(line.trim());
                if (m.matches()) {
                    String component = m.group(1);
                    if (!fallbackHomeComponent(component)) {
                        components.add(component);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        // Fallback to PackageManager in case the shell query is unavailable.
        if (components.isEmpty()) {
            try {
                Intent home = new Intent(Intent.ACTION_MAIN);
                home.addCategory(Intent.CATEGORY_HOME);
                List<ResolveInfo> infos = context.getPackageManager().queryIntentActivities(home, 0);
                for (ResolveInfo info : infos) {
                    if (info.activityInfo != null) {
                        String component = info.activityInfo.packageName + "/"
                                + info.activityInfo.name;
                        if (!fallbackHomeComponent(component)) {
                            components.add(component);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        components.removeIf(CoverHackOps::fallbackHomeComponent);

        List<LauncherOption> options = new ArrayList<>();
        for (String component : components) {
            options.add(new LauncherOption(component, resolveLauncherLabel(context, component)));
        }
        options.sort((a, b) -> {
            int cmp = a.label.compareToIgnoreCase(b.label);
            return cmp != 0 ? cmp : a.component.compareTo(b.component);
        });
        return options;
    }

    static String rotate(int rotation) throws Exception {
        rotation = ((rotation % 4) + 4) % 4;
        if (DaemonClient.ping()) {
            String reply = DaemonClient.send("rotate " + rotation, 900);
            if (reply != null) return "Cover rotation " + rotation + " (" + rotation * 90 + "°)";
        }
        sh("wm fixed-to-user-rotation -d 1 enabled; wm user-rotation -d 1 lock " + rotation);
        return "Cover rotation " + rotation + " (" + rotation * 90 + "°)";
    }

    static String resetRotation() throws Exception {
        if (DaemonClient.ping()) {
            String reply = DaemonClient.send("reset", 900);
            if (reply != null) return "Cover rotation reset to 0°";
        }
        sh("wm fixed-to-user-rotation -d 1 enabled; wm user-rotation -d 1 lock 0");
        return "Cover rotation reset to 0°";
    }

    static String navGesture() throws Exception {
        sh("cmd overlay enable-exclusive --user 0 --category "
                + "com.android.internal.systemui.navbar.gestural");
        return "Gesture navigation enabled";
    }

    static String navButtons() throws Exception {
        sh("cmd overlay disable --user 0 com.android.internal.systemui.navbar.gestural; "
                + "cmd overlay disable --user 0 com.samsung.internal.systemui.navbar.sec_gestural; "
                + "cmd overlay disable --user 0 com.samsung.internal.systemui.navbar.sec_gestural_no_hint; "
                + "cmd overlay disable --user 0 com.samsung.internal.systemui.navbar.gestural_no_hint; "
                + "settings put secure navigation_mode 0");
        return "Button navigation restored";
    }

    static String taskbar(boolean on) throws Exception {
        int value = on ? 1 : 0;
        sh("settings put global task_bar " + value
                + "; am force-stop com.sec.android.app.launcher");
        return "Taskbar " + (on ? "restored" : "disabled");
    }

    static String samsungKeyboard(boolean on) throws Exception {
        if (on) {
            sh("pm enable --user 0 " + Constants.HONEYBOARD);
            return "Samsung Keyboard enabled";
        }
        sh("pm disable-user --user 0 " + Constants.HONEYBOARD);
        return "Samsung Keyboard disabled";
    }

    static String quickPanel() throws Exception {
        if (DaemonClient.ping()) {
            String reply = DaemonClient.send("quick_panel", 900);
            if (reply != null) return "Quick panel opened";
        }
        sh("cmd statusbar expand-settings");
        return "Quick panel opened";
    }

    static String collapsePanel() throws Exception {
        if (DaemonClient.ping()) {
            String reply = DaemonClient.send("collapse_panel", 900);
            if (reply != null) return "Quick panel closed";
        }
        sh("cmd statusbar collapse");
        return "Quick panel closed";
    }

    static String setAutoHome(Context context, boolean on) throws Exception {
        if (DaemonClient.ping()) {
            String reply = DaemonClient.send("auto_home " + (on ? "on" : "off"), 900);
            if (reply != null) return "Auto launcher " + (on ? "on" : "off");
        }
        if (on) {
            sh("rm -f " + Constants.AUTO_HOME_OFF_MARKER + " "
                    + Constants.LEGACY_NIAGARA_OFF_MARKER);
        } else {
            sh("touch " + Constants.AUTO_HOME_OFF_MARKER);
        }
        return "Auto launcher " + (on ? "on" : "off");
    }

    static String getRotationHotkeys() throws Exception {
        String mode = "";
        try {
            mode = sh("cat " + Constants.HOTKEYS_CONFIG + " 2>/dev/null").trim();
        } catch (Throwable ignored) {
        }
        if (Constants.HOTKEYS_VOLUME.equals(mode)) {
            return Constants.HOTKEYS_VOLUME;
        }
        if (Constants.HOTKEYS_AUTO.equals(mode)) {
            return Constants.HOTKEYS_AUTO;
        }
        return Constants.HOTKEYS_KEYBOARD;
    }

    private static String rotationModeMessage(String mode, boolean pendingStart) {
        String suffix = pendingStart ? " (applies on next daemon start)" : "";
        if (Constants.HOTKEYS_VOLUME.equals(mode)) {
            return "Rotation mode: volume keys (hold Up +90°, hold Down −90°)" + suffix;
        }
        if (Constants.HOTKEYS_AUTO.equals(mode)) {
            return "Rotation mode: auto-rotate from device orientation" + suffix;
        }
        return "Rotation mode: keyboard Cmd+1–4" + suffix;
    }

    static String setRotationHotkeys(String mode) throws Exception {
        if (!Constants.HOTKEYS_KEYBOARD.equals(mode)
                && !Constants.HOTKEYS_VOLUME.equals(mode)
                && !Constants.HOTKEYS_AUTO.equals(mode)) {
            throw new IllegalArgumentException("Rotation mode must be 'keyboard', 'volume' or 'auto'.");
        }
        if (DaemonClient.ping()) {
            String reply = DaemonClient.send("rotation_hotkeys " + mode, 900);
            if (reply != null && reply.startsWith("ok")) {
                return rotationModeMessage(mode, false);
            }
        }
        ShizukuClient.writeTextFile(Constants.HOTKEYS_CONFIG, mode + "\n");
        return rotationModeMessage(mode, true);
    }

    static String setRecentsTrigger(Context context, boolean on) throws Exception {
        if (DaemonClient.ping()) {
            String reply = DaemonClient.send("recents " + (on ? "on" : "off"), 900);
            if (reply != null) return "Swipe-up-hold Recents " + (on ? "on" : "off");
        }
        if (on) {
            sh("rm -f " + Constants.RECENTS_OFF_MARKER);
        } else {
            sh("touch " + Constants.RECENTS_OFF_MARKER);
        }
        return "Swipe-up-hold Recents " + (on ? "on" : "off");
    }

    static String grantKeyboardGuardPermissions(Context context) throws Exception {
        String pkg = context.getPackageName();
        sh("pm grant " + pkg + " android.permission.WRITE_SECURE_SETTINGS; "
                + "pm grant " + pkg + " android.permission.POST_NOTIFICATIONS; "
                + "dumpsys deviceidle whitelist +" + pkg);
        return "Permissions granted via Shizuku";
    }

    static String daemonLog() throws Exception {
        String out = sh("tail -n 120 " + Constants.DIR + "/daemon.log 2>/dev/null "
                + "|| echo 'No daemon log yet.'");
        return out.trim();
    }

    static List<String> splitPackages(String text) {
        List<String> result = new ArrayList<>();
        if (text == null) return result;
        for (String part : text.trim().split("[\\s,]+")) {
            String t = part.trim();
            if (!t.isEmpty()) result.add(t);
        }
        return result;
    }
}
