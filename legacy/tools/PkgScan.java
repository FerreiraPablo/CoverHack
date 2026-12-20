import java.io.*;
import java.lang.reflect.*;
import java.util.*;

public class PkgScan {
    public static void main(String[] args) throws Exception {
        Object pm = Class.forName("android.app.AppGlobals").getMethod("getPackageManager").invoke(null);
        Method getPkgInfo = null;
        for (Method m : pm.getClass().getMethods()) {
            if (m.getName().equals("getPackageInfo") && m.getParameterCount() == 3) { getPkgInfo = m; break; }
        }
        List<String> lines = new ArrayList<>();
        BufferedReader br = new BufferedReader(new FileReader("/data/local/tmp/coverhack/pkgs.txt"));
        String s;
        while ((s = br.readLine()) != null) { s = s.trim(); if (!s.isEmpty()) lines.add(s); }
        br.close();
        List<String> withAct = new ArrayList<>();
        for (String pkg : lines) {
            try {
                Object pi = getPkgInfo.invoke(pm, pkg, 0x0001, 0);
                Object acts = pi.getClass().getField("activities").get(pi);
                int n = (acts instanceof Object[]) ? ((Object[]) acts).length : 0;
                if (n > 0) withAct.add(pkg);
            } catch (Throwable t) { }
        }
        Collections.sort(withAct);
        System.out.println("TOTAL=" + lines.size() + " WITH_ACTIVITIES=" + withAct.size());
        for (String p : withAct) System.out.println("A " + p);
    }
}
