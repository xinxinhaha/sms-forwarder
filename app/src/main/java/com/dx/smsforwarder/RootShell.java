package com.dx.smsforwarder;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/** root shell 执行器 */
public class RootShell {

    public static boolean available() {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "id"});
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line = r.readLine();
            p.waitFor();
            return line != null && line.contains("uid=0");
        } catch (Exception e) {
            return false;
        }
    }

    /** 以 root 执行命令，返回完整 stdout */
    public static String exec(String cmd) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            BufferedReader e = new BufferedReader(new InputStreamReader(p.getErrorStream()));
            StringBuilder out = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) out.append(line).append('\n');
            while ((line = e.readLine()) != null) out.append("[ERR]").append(line).append('\n');
            p.waitFor();
            return out.toString();
        } catch (Exception ex) {
            return "[EXC] " + ex.getMessage();
        }
    }
}
