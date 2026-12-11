package com.example.a2dpfix;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.AndroidAppHelper;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemProperties;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class Hook implements IXposedHookLoadPackage {
    private static final String TARGET =
            "com.android.settings.development.BluetoothA2dpHwOffloadPreferenceController";
    private static final String PROP = "persist.bluetooth.a2dp_offload.disabled";
    private static final String PREFS = "a2dpfix";
    private static final String KEY_DESIRED = "desired";

    private static Context sCtx;
    // 最近一次 updateState 的 controller 和 preference，供弹窗「取消」时恢复开关用
    private static Object sController;
    private static Object sPref;

    /**
     * 拿设置进程自己的 Context。
     * 不能用 ActivityThread.getSystemContext()——那个 Context 的包名是 "android"，
     * 写 SharedPreferences 会报 "No data directory found for package android"。
     */
    private static Context ctx() {
        if (sCtx != null) return sCtx;
        try {
            Object app = AndroidAppHelper.currentApplication();
            if (app instanceof Context) {
                sCtx = (Context) app;
                return sCtx;
            }
        } catch (Throwable t) {
            XposedBridge.log("a2dpfix: AndroidAppHelper unavailable: " + t);
        }
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object thread = at.getMethod("currentActivityThread").invoke(null);
            Object app = at.getMethod("getApplication").invoke(thread);
            if (app instanceof Context) {
                sCtx = (Context) app;
            }
        } catch (Throwable t) {
            XposedBridge.log("a2dpfix: no context: " + t);
        }
        return sCtx;
    }

    /** 用户最后的选择；没存过就当软编（true）。拿不到 Context 时返回 null，表示「不知道」 */
    private static Boolean desiredOrNull() {
        try {
            Context c = ctx();
            if (c == null) return null;
            return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_DESIRED, true);
        } catch (Throwable t) {
            XposedBridge.log("a2dpfix: read desired error: " + t);
            return null;
        }
    }

    private static void saveDesired(boolean want) {
        try {
            Context c = ctx();
            if (c == null) {
                XposedBridge.log("a2dpfix: save desired skipped, no context");
                return;
            }
            boolean ok = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_DESIRED, want).commit();
            XposedBridge.log("a2dpfix: saved desired=" + want + " ok=" + ok);
        } catch (Throwable t) {
            XposedBridge.log("a2dpfix: save desired error: " + t);
        }
    }

    /** 值没变就不写，免得页面刷新时反复触发 property 监听 */
    private static void setPropIfNeeded(boolean want) {
        String v = want ? "1" : "0";
        try {
            if (!v.equals(SystemProperties.get(PROP))) {
                SystemProperties.set(PROP, v);
            }
        } catch (Throwable t) {
            XposedBridge.log("a2dpfix: setprop error: " + t);
        }
    }

    /**
     * 切模式后要让三方对齐：属性 / 音频策略（audioserver）/ 蓝牙栈（A2dpOffloadEnabled）。
     * 设置进程没有 root，只能试着借 su；拿不到就算了，留给 App 里的「重启音频+蓝牙」按钮。
     */
    private static void restartServices() {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{
                    "su", "-c", "killall audioserver; killall com.android.bluetooth"});
            p.waitFor();
            XposedBridge.log("a2dpfix: restart services via su, exit=" + p.exitValue());
        } catch (Throwable t) {
            XposedBridge.log("a2dpfix: su restart unavailable: " + t);
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!"com.android.settings".equals(lp.packageName)) return;
        try {
            Class<?> cls = XposedHelpers.findClass(TARGET, lp.classLoader);

            // 页面加载/刷新：MIUI 会把属性重置，这里改成恢复「用户最后的选择」
            XposedBridge.hookAllMethods(cls, "updateState", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Object pref = param.args.length > 0 ? param.args[0] : null;
                        if (pref == null) return;
                        // 记下来，弹窗点「取消」时用它把开关恢复成软编
                        sController = param.thisObject;
                        sPref = pref;
                        Boolean want = desiredOrNull();
                        if (want == null) {
                            // 读不到意图就别猜，宁可让页面显示真实属性
                            XposedBridge.log("a2dpfix: updateState skipped, no desired");
                            return;
                        }
                        setPropIfNeeded(want);
                        XposedHelpers.callMethod(pref, "setEnabled", true);
                        XposedHelpers.callMethod(pref, "setChecked", want);
                        // 留个「模块真的跑起来了」的戳，App 的首次引导靠它判断
                        Context hc = ctx();
                        if (hc != null) {
                            hc.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                                    .putLong("hooked_at", System.currentTimeMillis()).apply();
                        }
                    } catch (Throwable t) {
                        XposedBridge.log("a2dpfix: updateState hook error: " + t);
                    }
                }
            });

            // 拨向软编（true）：软编路径重启蓝牙是安全的，直接接管，不弹窗
            // 拨向 offload（false）：放行 MIUI 原逻辑，让它弹「要重启设备吗」
            //   —— 运行中重启蓝牙会把 ADSP 的 A2DP 状态机搞乱（实测直接没声音），
            //      所以 offload 方向只能靠用户重启手机，DSP 干净启动才不会坏
            XposedBridge.hookAllMethods(cls, "onPreferenceChange", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        Object v = param.args.length > 1 ? param.args[1] : null;
                        boolean want = (v instanceof Boolean) && (Boolean) v;
                        saveDesired(want);
                        setPropIfNeeded(want);
                        XposedBridge.log("a2dpfix: user set desired=" + want);
                        if (want) {
                            restartServices();
                            param.setResult(Boolean.TRUE);
                        } else {
                            XposedBridge.log("a2dpfix: offload switch, letting MIUI show reboot dialog");
                        }
                    } catch (Throwable t) {
                        XposedBridge.log("a2dpfix: onPreferenceChange hook error: " + t);
                    }
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    // 不管哪个方向，开关视觉都要跟用户意图一致。
                    // offload 方向放行原逻辑后，MIUI 会把 checked 回滚成旧值（"重启后生效"的语义），
                    // 那样开关显示的是「开」而属性已经是 0，用户下次点它反而会拨向 offload。
                    try {
                        Object pref = param.args.length > 0 ? param.args[0] : null;
                        Boolean want = desiredOrNull();
                        if (pref != null && want != null) {
                            XposedHelpers.callMethod(pref, "setChecked", want);
                        }
                    } catch (Throwable t) {
                        XposedBridge.log("a2dpfix: resync switch error: " + t);
                    }
                }
            });

            XposedBridge.log("a2dpfix: hooked " + TARGET);
        } catch (Throwable t) {
            XposedBridge.log("a2dpfix: hook failed: " + t);
        }

        hookRebootDialog(lp.classLoader);
    }

    /**
     * 把 MIUI 的「要重启设备吗」（取消 / 重启）换成三选一：
     *   取消     → 撤销，回到软编（脚本 10 秒内对齐）
     *   稍后重启 → 保留 offload 意图，用户自己找时间重启
     *   立即重启 → PowerManager.reboot
     * 原弹窗只有「取消」，语义模糊（其实等于「稍后」），用户容易以为取消是撤销。
     */
    private static void hookRebootDialog(ClassLoader cl) {
        final String cls = "com.android.settings.development.BluetoothRebootDialog";
        try {
            Class<?> dlg = XposedHelpers.findClass(cls, cl);
            XposedHelpers.findAndHookMethod(dlg, "onCreateDialog", Bundle.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!cls.equals(param.thisObject.getClass().getName())) return;
                    try {
                        final Object frag = param.thisObject;
                        final Activity act = (Activity) XposedHelpers.callMethod(frag, "getActivity");
                        if (act == null) return;
                        AlertDialog d = new AlertDialog.Builder(act)
                                .setTitle("要重启设备吗？")
                                .setMessage("您需要重启设备才能让这项设置更改生效。")
                                .setPositiveButton("重启", new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        // 开关已经是关的（offload 意图已记录），直接重启
                                        try {
                                            PowerManager pm = (PowerManager) act.getSystemService(
                                                    Context.POWER_SERVICE);
                                            pm.reboot(null);
                                        } catch (Throwable t) {
                                            XposedBridge.log("a2dpfix: reboot failed: " + t);
                                        }
                                    }
                                })
                                .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        // 撤销：开关保持原样（软编），让 controller 重新跑一次
                                        // updateState，它读 desired=true 会把开关扳回「开」
                                        saveDesired(true);
                                        setPropIfNeeded(true);
                                        try {
                                            if (sController != null && sPref != null) {
                                                XposedHelpers.callMethod(sController, "updateState", sPref);
                                            }
                                        } catch (Throwable t) {
                                            XposedBridge.log("a2dpfix: restore switch error: " + t);
                                        }
                                        XposedBridge.log("a2dpfix: canceled, switch kept");
                                    }
                                })
                                .create();
                        param.setResult(d);
                        XposedBridge.log("a2dpfix: custom reboot dialog injected");
                    } catch (Throwable t) {
                        XposedBridge.log("a2dpfix: dialog inject error: " + t);
                    }
                }
            });
            XposedBridge.log("a2dpfix: reboot dialog hooked");
        } catch (Throwable t) {
            XposedBridge.log("a2dpfix: reboot dialog hook skipped: " + t);
        }
    }

}
