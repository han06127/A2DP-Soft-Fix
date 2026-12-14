package com.example.a2dpfix;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

/** 一次 su 拿齐所有状态，再翻译成「人话」需要的字段。 */
final class StatusReader {
    private StatusReader() {}

    static final class S {
        String prop = "";      // persist.bluetooth.a2dp_offload.disabled
        String cfg = "";       // 加载的 audio policy 配置文件名
        String off = "";       // A2dpOffloadEnabled
        String desired = "";   // 用户选择：true=软编 false=硬件
        long hookedAt = 0;     // 模块注入设置进程时写的时间戳
        boolean rootOk = false;
        boolean scriptRunning = false;
        boolean scriptDeployed = false;
        String raw = "";

        /** 三项全对齐到软编。off 读不到（有些系统版本没有 A2dpOffloadEnabled 这行）时不算错。 */
        boolean aligned() {
            return "1".equals(prop)
                    && cfg.contains("offload_disabled")
                    && (off.isEmpty() || "false".equals(off));
        }
    }

    /** LSPosed 里的模块注册 / 启用 / 作用域，直接读它的配置库 */
    static final class Lspd {
        boolean dbOk = false;        // 能读到配置库
        boolean enabled = false;     // 模块已启用
        boolean settings = false;    // 作用域含 com.android.settings
        boolean misettings = false;  // 作用域含 com.xiaomi.misettings
        String err = "";

        boolean scopeOk() {
            return settings && misettings;
        }
    }

    /** 一次 su 调用搞定全部读取。 */
    static String readCmd() {
        return "F1=/data/user_de/0/com.android.settings/shared_prefs/a2dpfix.xml; "
                + "F2=/data/data/com.android.settings/shared_prefs/a2dpfix.xml; "
                + "P=$(getprop persist.bluetooth.a2dp_offload.disabled); "
                // 小米8（3.0.305）给的是 xml 路径，K90 这类 AIDL HAL 的机器给的是「AIDL HAL」这种描述
                + "C=$(dumpsys media.audio_policy 2>/dev/null | grep -m1 'Config source' | sed 's/.*Config source: //; s|.*/||'); "
                + "O=$(dumpsys bluetooth_manager 2>/dev/null | grep -m1 'A2dpOffloadEnabled' | awk '{print $NF}'); "
                + "D=$(cat /data/adb/a2dpfix_desired 2>/dev/null | head -1); "
                + "[ -n \"$D\" ] || D=$(sed -n 's/.*name=\"desired\" value=\"\\([a-z]*\\)\".*/\\1/p' \"$F1\" \"$F2\" 2>/dev/null | head -1); "
                + "H=$(cat /data/adb/a2dpfix_hooked_at 2>/dev/null | head -1); "
                + "S=0; if [ -f /data/adb/a2dpfix.pid ]; then pid=$(cat /data/adb/a2dpfix.pid 2>/dev/null); "
                + "[ -n \"$pid\" ] && [ -d \"/proc/$pid\" ] && S=1; fi; "
                + "F=$([ -f /data/adb/service.d/a2dp_soft_autofix.sh ] && echo 1 || echo 0); "
                + "R=$(id -u); "
                + "echo \"P=$P\"; echo \"C=$C\"; echo \"O=$O\"; echo \"D=$D\"; echo \"H=$H\"; "
                + "echo \"S=$S\"; echo \"F=$F\"; echo \"R=$R\"";
    }

    static S parse(String out) {
        S s = new S();
        if (out == null) return s;
        s.raw = out;
        for (String line : out.split("\n")) {
            int i = line.indexOf('=');
            if (i <= 0) continue;
            String k = line.substring(0, i).trim();
            String v = line.substring(i + 1).trim();
            switch (k) {
                case "P": s.prop = v; break;
                case "C": s.cfg = v; break;
                case "O": s.off = v; break;
                case "D": s.desired = v; break;
                case "H": s.hookedAt = parseLong(v); break;
                case "S": s.scriptRunning = !v.isEmpty() && !"0".equals(v); break;
                case "F": s.scriptDeployed = "1".equals(v); break;
                case "R": s.rootOk = "0".equals(v); break;
                default: break;
            }
        }
        return s;
    }

    private static long parseLong(String v) {
        try {
            return Long.parseLong(v);
        } catch (Exception e) {
            return 0;
        }
    }

    /** 读 LSPosed 的配置库：模块有没有启用、作用域有没有「设置」 */
    static Lspd readLspd(Context ctx, String pkg) {
        Lspd r = new Lspd();
        SQLiteDatabase db = null;
        try {
            File dst = new File(ctx.getCacheDir(), "lsp_modules.db");
            String p = dst.getAbsolutePath();
            // LSPosed 的配置库是 WAL 模式：主库可能只有 4KB 空页，数据都在 -wal 里。
            // 只复制 .db 会读到一个空库，所以三个文件一起拿。
            new File(p + "-wal").delete();
            new File(p + "-shm").delete();
            String out = exec("su", "-c",
                    "cp /data/adb/lspd/config/modules_config.db '" + p + "' 2>/dev/null; "
                            + "cp /data/adb/lspd/config/modules_config.db-wal '" + p + "-wal' 2>/dev/null; "
                            + "cp /data/adb/lspd/config/modules_config.db-shm '" + p + "-shm' 2>/dev/null; "
                            // SQLite 打开 WAL 库时，即使只读也要能写 -shm，所以三个文件都得放开
                            + "chmod 666 '" + p + "' '" + p + "-wal' '" + p + "-shm' 2>/dev/null; "
                            + "echo OK");
            if (!out.contains("OK")) {
                r.err = "读不到 LSPosed 配置库";
                return r;
            }
            db = SQLiteDatabase.openDatabase(p, null, SQLiteDatabase.OPEN_READONLY);
            try (Cursor c = db.rawQuery(
                    "select enabled from modules_state where module_pkg_name=? and user_id=0",
                    new String[]{pkg})) {
                if (c.moveToFirst()) r.enabled = c.getInt(0) == 1;
            }
            try (Cursor c = db.rawQuery(
                    "select app_pkg_name from scope where module_pkg_name=? and user_id=0",
                    new String[]{pkg})) {
                while (c.moveToNext()) {
                    String name = c.getString(0);
                    if ("com.android.settings".equals(name)) r.settings = true;
                    else if ("com.xiaomi.misettings".equals(name)) r.misettings = true;
                }
            }
            r.dbOk = true;
        } catch (Throwable t) {
            r.err = "解析 LSPosed 配置失败：" + t.getMessage();
            r.dbOk = false;
        } finally {
            if (db != null) {
                try {
                    db.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return r;
    }

    /** 跑 su -c，等不到结果就放弃（根授权弹窗没点的情况）。 */
    static String exec(String... cmd) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line).append('\n');
            }
            if (!p.waitFor(20, TimeUnit.SECONDS)) {
                p.destroy();
                return "";
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return "";
        }
    }
}
