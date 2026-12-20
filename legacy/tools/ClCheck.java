import java.lang.reflect.*;
import java.util.*;

public class ClCheck {
    public static void main(String[] args) throws Exception {
        Class<?> atm = Class.forName("android.app.ActivityTaskManager");
        Object svc = atm.getMethod("getService").invoke(null);
        String cmd = args.length > 0 ? args[0] : "isEnabled";
        if (cmd.equals("isEnabled")) {
            Method m = svc.getClass().getMethod("isPackageEnabledForCoverLauncher", String.class, int.class);
            for (int i = 1; i < args.length; i++) {
                boolean r = (Boolean) m.invoke(svc, args[i], 0);
                System.out.println(args[i] + " -> " + r);
            }
        } else if (cmd.equals("enabled")) {
            int type = args.length > 1 ? Integer.parseInt(args[1]) : 0;
            Method m = svc.getClass().getMethod("getCoverLauncherEnabledAppListByType", int.class, int.class);
            Map<?, ?> map = (Map<?, ?>) m.invoke(svc, 0, type);
            System.out.println("count=" + map.size());
            List<String> keys = new ArrayList<>();
            for (Object k : map.keySet()) keys.add(String.valueOf(k));
            Collections.sort(keys);
            for (String k : keys) System.out.println(k);
        } else if (cmd.equals("available")) {
            Method m = svc.getClass().getMethod("getCoverLauncherAvailableAppList", int.class);
            List<?> l = (List<?>) m.invoke(svc, 0);
            System.out.println("count=" + (l == null ? -1 : l.size()));
            if (l != null) for (Object o : l) System.out.println(o);
        } else if (cmd.equals("enableAll")) {
            Method avail = svc.getClass().getMethod("getCoverLauncherAvailableAppList", int.class);
            Method en = svc.getClass().getMethod("setCoverLauncherPackageEnabled", String.class, int.class);
            List<?> l = (List<?>) avail.invoke(svc, 0);
            System.out.println("available=" + (l == null ? -1 : l.size()));
            if (l != null) for (Object o : l) {
                int r = (Integer) en.invoke(svc, String.valueOf(o), 0);
                System.out.println("enable " + o + " -> " + r);
            }
        }
    }
}
