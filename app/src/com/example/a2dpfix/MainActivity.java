package com.example.a2dpfix;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.UiModeManager;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * A2DP Soft Fix 主界面。
 * MIUIX 风格：顶部大标题 → 一张会变色的状态大卡 → 两张小卡 → 详情卡 → 操作区，底部三个 tab。
 */
public class MainActivity extends Activity {

    private final Handler main = new Handler(Looper.getMainLooper());

    private FrameLayout pages;
    private View pageHome, pageHelp, pageSettings, pageAbout, pageOobe;
    private LinearLayout navWrap;
    private int selectedTab = 0;
    private final Ui.Icon[] navIcons = new Ui.Icon[4];
    private final TextView[] navLabs = new TextView[4];

    // 首次引导
    private LinearLayout oobeList;
    private TextView oobeSub, oobeBtn;
    private boolean oobeAllOk = false;
    private boolean oobeDeploying = false;
    private long oobeDeployStart = 0;
    private static final long OOBE_DEPLOY_TIMEOUT_MS = 90000;

    // 主页控件
    private LinearLayout statusCard;
    private TextView stTitle, stSub;
    private Ui.Ring ring;
    private TextView miniScript, miniMode;
    private TextView rowPath, rowAccel, rowScript, rowBoot;
    private TextView rawProp, rawConfig, rawOffload;
    private TextView fixBtn, refreshBtn;
    private TextView banner;

    private StatusReader.S last;
    private boolean busy = false;
    private boolean fixing = false;
    private long fixStart = 0;
    private static final long FIX_TIMEOUT_MS = 60000;

    private final Runnable staleGuard = () -> {
        if (busy) {
            busy = false;
            refreshBtn.setText("刷新");
            Toast.makeText(this, "读取超时：检查 root 授权", Toast.LENGTH_LONG).show();
        }
    };

    // 还没对齐（或脚本还没跑）时，每 2 秒自动再查一次，直到对齐
    private final Runnable autoPoll = () -> {
        if (!busy && !fixing && pageHome != null && pageHome.getVisibility() == View.VISIBLE) refresh();
    };

    @Override
    protected void onResume() {
        super.onResume();
        if (pageHome != null && pageHome.getVisibility() == View.VISIBLE) refresh();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean dark = resolveDarkTheme();
        Ui.applyTheme(dark);
        setTheme(dark ? android.R.style.Theme_DeviceDefault_NoActionBar
                : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        super.onCreate(savedInstanceState);
        syncSystemNightMode(themeMode());

        // 状态栏 / 导航栏跟当前主题一致
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.CARD);
        int flags = 0;
        if (!Ui.isDark) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        getWindow().getDecorView().setSystemUiVisibility(flags);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        // 内容别钻到状态栏 / 手势条底下（HyperOS 上是 edge-to-edge）
        root.setFitsSystemWindows(true);

        pages = new FrameLayout(this);
        root.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1f));

        buildHome();
        buildHelp();
        buildSettings();
        buildAbout();
        buildOobe();
        pages.addView(pageHome);
        pages.addView(pageHelp);
        pages.addView(pageSettings);
        pages.addView(pageAbout);
        pages.addView(pageOobe);

        navWrap = buildNav();
        root.addView(navWrap);
        setContentView(root);

        boolean oobeDone = getSharedPreferences("ui", MODE_PRIVATE).getBoolean("oobe_done", false);
        if (oobeDone) {
            int tab = savedInstanceState != null ? savedInstanceState.getInt("selected_tab", 0) : 0;
            selectTab(Math.max(0, Math.min(3, tab)));
        } else {
            showOobe();
        }
        refresh();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("selected_tab", selectedTab);
    }

    private String themeMode() {
        String mode = getSharedPreferences("ui", MODE_PRIVATE).getString("theme_mode", "system");
        return "light".equals(mode) || "dark".equals(mode) ? mode : "system";
    }

    private boolean resolveDarkTheme() {
        String mode = themeMode();
        if ("dark".equals(mode)) return true;
        if ("light".equals(mode)) return false;
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private String themeModeLabel() {
        String mode = themeMode();
        if ("light".equals(mode)) return "关闭";
        if ("dark".equals(mode)) return "开启";
        return "跟随系统";
    }

    private void applyThemeMode(String mode) {
        if (mode == null || mode.equals(themeMode())) return;
        getSharedPreferences("ui", MODE_PRIVATE).edit().putString("theme_mode", mode).apply();
        syncSystemNightMode(mode);
        recreate();
    }

    /**
     * 把 App 内选的主题同步给系统的“应用级深色模式”，这样冷启动开屏和
     * Activity 重建时的窗口底色也能用对 values / values-night。
     * 仅 Android 12+ 有这个接口；更老的系统仍然只影响应用内界面。
     */
    private void syncSystemNightMode(String mode) {
        if (Build.VERSION.SDK_INT < 31) return;
        try {
            UiModeManager um = (UiModeManager) getSystemService(UI_MODE_SERVICE);
            if (um == null) return;
            int nightMode;
            if ("dark".equals(mode)) nightMode = UiModeManager.MODE_NIGHT_YES;
            else if ("light".equals(mode)) nightMode = UiModeManager.MODE_NIGHT_NO;
            else nightMode = UiModeManager.MODE_NIGHT_AUTO;
            um.setApplicationNightMode(nightMode);
        } catch (Throwable ignored) {
            // 个别 ROM 可能不支持/拒绝；不影响应用内手动主题
        }
    }

    private void chooseThemeMode() {
        final String[] values = {"system", "dark", "light"};
        final String[] labels = {"跟随系统", "开启", "关闭"};
        String current = themeMode();
        int checked = "dark".equals(current) ? 1 : "light".equals(current) ? 2 : 0;
        new AlertDialog.Builder(this)
                .setTitle("深色模式")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    applyThemeMode(values[which]);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ------------------------------------------------------------------ 主页

    private void buildHome() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout col = Ui.column(this);
        int hp = Ui.dp(this, 16);
        col.setPadding(hp, Ui.dp(this, 12), hp, Ui.dp(this, 28));
        sv.addView(col);

        // 标题行
        LinearLayout head = Ui.row(this);
        LinearLayout titleCol = Ui.column(this);
        titleCol.addView(Ui.text(this, "A2DP Soft Fix", 26, Ui.TEXT, true));
        titleCol.addView(Ui.text(this, "小米8 · 蓝牙音频修复", 12, Ui.TEXT2, false), Ui.mt(this, 2));
        head.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));
        refreshBtn = Ui.text(this, "刷新", 14, Ui.TEXT2, false);
        refreshBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        Ui.tap(refreshBtn, this::refresh);
        head.addView(refreshBtn);
        col.addView(head, Ui.mb(this, 14));

        // 状态大卡
        statusCard = Ui.row(this);
        statusCard.setPadding(Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 20));
        statusCard.setMinimumHeight(Ui.dp(this, 140));
        LinearLayout stCol = Ui.column(this);
        stTitle = Ui.text(this, "正在检查…", 23, Ui.NEUT_FG, true);
        stSub = Ui.text(this, "读取当前蓝牙音频状态", 13, Ui.NEUT_FG, false);
        stCol.addView(stTitle, Ui.wrap());
        stCol.addView(stSub, Ui.mt(this, 8));
        statusCard.addView(stCol, new LinearLayout.LayoutParams(0, -2, 1f));
        ring = new Ui.Ring(this);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 64));
        rlp.leftMargin = Ui.dp(this, 12);
        statusCard.addView(ring, rlp);
        col.addView(statusCard, Ui.mb(this, 12));

        // 条件提示条
        banner = Ui.text(this, "", 13, Ui.WARN_FG, false);
        banner.setBackground(Ui.round(this, Ui.WARN_BG, 16));
        banner.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        banner.setVisibility(View.GONE);
        Ui.tap(banner, this::showOobe);
        col.addView(banner, Ui.mb(this, 12));

        // 两张小卡
        LinearLayout minis = Ui.row(this);
        LinearLayout m1 = miniCard("当前模式", miniMode = Ui.text(this, "—", 17, Ui.TEXT, true));
        LinearLayout m2 = miniCard("自愈脚本", miniScript = Ui.text(this, "—", 17, Ui.TEXT, true));
        minis.addView(m1, new LinearLayout.LayoutParams(0, -2, 1f));
        View gap = new View(this);
        minis.addView(gap, new LinearLayout.LayoutParams(Ui.dp(this, 12), 1));
        minis.addView(m2, new LinearLayout.LayoutParams(0, -2, 1f));
        col.addView(minis, Ui.mb(this, 12));

        // 详细状态
        col.addView(buildDetailCard(), Ui.mb(this, 14));

        // 操作区
        fixBtn = Ui.pill(this, "一键修复", Ui.DARK_BTN, 0xFFFFFFFF, 16);
        Ui.tap(fixBtn, this::oneClickFix);
        col.addView(fixBtn, Ui.mb(this, 10));

        TextView revert = Ui.pill(this, "切回硬件加速", Ui.NEUT_BG, Ui.TEXT, 15);
        Ui.tap(revert, this::confirmRevert);
        col.addView(revert, Ui.mb(this, 8));
        col.addView(Ui.text(this, "切回硬件加速要重启手机才生效。软编状态下建议一直保持。",
                12, Ui.TEXT2, false), Ui.mb(this, 10));

        pageHome = sv;
    }

    private LinearLayout miniCard(String title, TextView value) {
        LinearLayout b = Ui.column(this);
        b.setBackground(Ui.round(this, Ui.CARD, 20));
        int p = Ui.dp(this, 16);
        b.setPadding(p, p, p, p);
        b.addView(Ui.text(this, title, 12, Ui.TEXT2, false));
        b.addView(value, Ui.mt(this, 6));
        return b;
    }

    private TextView val(String s) {
        TextView v = Ui.text(this, s, 15, Ui.TEXT2, false);
        v.setGravity(Gravity.END);
        return v;
    }

    private LinearLayout infoRow(String name, TextView value) {
        LinearLayout r = Ui.row(this);
        r.setPadding(0, Ui.dp(this, 11), 0, Ui.dp(this, 11));
        r.addView(Ui.text(this, name, 15, Ui.TEXT, false), new LinearLayout.LayoutParams(0, -2, 1f));
        r.addView(value, Ui.wrap());
        return r;
    }

    private View hair() {
        View v = new View(this);
        v.setBackgroundColor(Ui.HAIR);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, 1));
        return v;
    }

    // ------------------------------------------------------------------ 说明页

    private void buildHelp() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout col = Ui.column(this);
        int hp = Ui.dp(this, 16);
        col.setPadding(hp, Ui.dp(this, 16), hp, Ui.dp(this, 28));
        sv.addView(col);

        col.addView(Ui.text(this, "说明", 30, Ui.TEXT, true), Ui.mb(this, 14));

        LinearLayout c1 = Ui.card(this);
        c1.addView(Ui.text(this, "它解决什么问题", 16, Ui.TEXT, true), Ui.mb(this, 8));
        c1.addView(para("小米8 刷 HyperOS 3 后，蓝牙耳机默认把编码交给音频芯片（「硬件加速」）。"
                + "那部分固件有 bug：关蓝牙再开就没声音、开久了出杂音、看视频音画不同步。"));
        c1.addView(para("这个 App 把音频改到 CPU 编码（「软件编码」），绕开那个 bug。"
                + "代价是多耗一点点电，日常感觉不到。"));
        col.addView(c1, Ui.mb(this, 12));

        LinearLayout c2 = Ui.card(this);
        c2.addView(Ui.text(this, "状态卡怎么读", 16, Ui.TEXT, true), Ui.mb(this, 8));
        c2.addView(stateLine("绿", Ui.OK_FG, "软编已生效——正常，什么都不用管。"));
        c2.addView(stateLine("橙", Ui.WARN_FG, "还没对齐——音频或蓝牙服务没重启，点一键修复。"));
        c2.addView(stateLine("灰", Ui.NEUT_FG, "当前是硬件加速——不是修复状态，杂音会回来。"));
        c2.addView(stateLine("红", Ui.BAD_FG, "需要 root 权限——在 root 管理器里给这个 App 授权。"));
        col.addView(c2, Ui.mb(this, 12));

        LinearLayout c3 = Ui.card(this);
        c3.addView(Ui.text(this, "出问题怎么办", 16, Ui.TEXT, true), Ui.mb(this, 8));
        c3.addView(para("1. 点右上「刷新」，看状态卡颜色。"));
        c3.addView(para("2. 橙色或灰色 → 点「一键修复」，等 3 秒再看。"));
        c3.addView(para("3. 还不对 → 到「设置」里点「重启音频 + 蓝牙」，或者直接重启手机（开机后脚本会自动恢复）。"));
        c3.addView(para("4. 状态一直读不到 → 去 LSPosed 里确认模块已启用、作用域勾了「设置」。"));
        col.addView(c3, Ui.mb(this, 12));

        pageHelp = sv;
    }

    // ------------------------------------------------------------------ 设置页

    private void buildSettings() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout col = Ui.column(this);
        int hp = Ui.dp(this, 16);
        col.setPadding(hp, Ui.dp(this, 16), hp, Ui.dp(this, 28));
        sv.addView(col);

        col.addView(Ui.text(this, "设置", 30, Ui.TEXT, true), Ui.mb(this, 14));

        // 外观
        LinearLayout c0 = Ui.card(this);
        c0.addView(Ui.text(this, "外观", 16, Ui.TEXT, true), Ui.mb(this, 8));
        c0.addView(para("深色模式会改变背景、卡片、文字和状态色；开启强制深色，关闭强制浅色，跟随系统随系统外观切换。"));
        TextView bTheme = secondBtn("深色模式：" + themeModeLabel());
        Ui.tap(bTheme, this::chooseThemeMode);
        c0.addView(bTheme, Ui.mt(this, 10));
        col.addView(c0, Ui.mb(this, 12));

        // 高级操作
        LinearLayout c1 = Ui.card(this);
        c1.addView(Ui.text(this, "高级操作", 16, Ui.TEXT, true), Ui.mb(this, 8));
        TextView b0 = secondBtn("重新检测环境");
        Ui.tap(b0, this::showOobe);
        c1.addView(b0, Ui.mb(this, 8));
        TextView b1 = secondBtn("重启音频 + 蓝牙");
        Ui.tap(b1, () -> runSu("killall audioserver; killall com.android.bluetooth; echo OK", "音频和蓝牙已重启"));
        c1.addView(b1, Ui.mb(this, 8));
        TextView b2 = secondBtn("重启设置");
        Ui.tap(b2, () -> runSu("am force-stop com.android.settings; echo OK", "设置已重启"));
        c1.addView(b2);
        col.addView(c1, Ui.mb(this, 12));

        // 卸载
        LinearLayout c2 = Ui.card(this);
        c2.addView(Ui.text(this, "彻底卸载", 16, Ui.TEXT, true), Ui.mb(this, 8));
        c2.addView(para("1. 点下面「卸载自愈脚本」"));
        c2.addView(para("2. LSPosed 里禁用模块"));
        c2.addView(para("3. 卸载本 App"));
        c2.addView(para("4. 重启手机"));
        TextView b3 = Ui.pill(this, "卸载自愈脚本", Ui.BAD_BG, Ui.BAD_FG, 15);
        Ui.tap(b3, this::confirmUndeploy);
        c2.addView(b3, Ui.mt(this, 10));
        col.addView(c2, Ui.mb(this, 12));

        // 旧版那种原始值，默认折叠
        col.addView(buildRawCard());

        pageSettings = sv;
    }

    /** 主页的详细状态：四行人话 */
    private View buildDetailCard() {
        LinearLayout dc = Ui.card(this);
        dc.addView(Ui.text(this, "详细状态", 16, Ui.TEXT, true), Ui.mb(this, 2));

        rowPath = val("—");
        dc.addView(infoRow("音频通路", rowPath));
        dc.addView(hair());
        rowAccel = val("—");
        dc.addView(infoRow("蓝牙硬件加速", rowAccel));
        dc.addView(hair());
        rowScript = val("—");
        dc.addView(infoRow("自愈脚本", rowScript));
        dc.addView(hair());
        rowBoot = val("—");
        dc.addView(infoRow("开机恢复", rowBoot));
        return dc;
    }

    /** 设置页的旧版原始状态卡，点标题展开 / 收起 */
    private View buildRawCard() {
        LinearLayout dc = Ui.card(this);

        LinearLayout head = Ui.row(this);
        head.addView(Ui.text(this, "原始状态（旧版）", 16, Ui.TEXT, true),
                new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView arrow = Ui.text(this, "展开", 12, Ui.TEXT2, false);
        head.addView(arrow);
        dc.addView(head);

        final LinearLayout body = Ui.column(this);
        body.setVisibility(View.GONE);

        rawProp = raw("属性: —");
        rawConfig = raw("配置: —");
        rawOffload = raw("Offload: —");
        body.addView(rawProp, Ui.mt(this, 10));
        body.addView(rawConfig);
        body.addView(rawOffload);
        dc.addView(body);

        Ui.tap(head, () -> {
            boolean show = body.getVisibility() != View.VISIBLE;
            body.setVisibility(show ? View.VISIBLE : View.GONE);
            arrow.setText(show ? "收起" : "展开");
        });
        return dc;
    }

    private TextView raw(String s) {
        TextView t = Ui.text(this, s, 12, Ui.TEXT2, false);
        t.setTypeface(Typeface.MONOSPACE);
        return t;
    }

    private TextView para(String s) {
        TextView t = Ui.text(this, s, 14, Ui.TEXT, false);
        t.setLineSpacing(Ui.dp(this, 5), 1.1f);
        t.setPadding(0, 0, 0, Ui.dp(this, 10));
        return t;
    }

    /** HyperOS 的版本号在 ro.mi.os.version.incremental，Build.DISPLAY 是 build id。 */
    private String osVersion() {
        String v = StatusReader.exec("getprop", "ro.mi.os.version.incremental").trim();
        if (v.isEmpty()) v = StatusReader.exec("getprop", "ro.build.version.incremental").trim();
        if (v.isEmpty()) v = Build.DISPLAY;
        return v;
    }

    /** 实测通过的 HyperOS 3 版本：3.0.305 / 3.0.5.2 / 3.0.310 */
    private static boolean isKnownRom(String os) {
        if (os == null) return false;
        return os.contains("3.0.305") || os.contains("3.0.5.2") || os.contains("3.0.310");
    }

    private String rootMgrPkg, rootMgr;

    /** 认出手机上装的 root 管理器，返回包名（找不到返回 null） */
    private String rootManagerPackage() {
        String[][] known = {
                {"com.topjohnwu.magisk", "Magisk"},
                {"io.github.huskydg.magisk", "Magisk Delta"},
                {"me.weishu.kernelsu", "KernelSU"},
                {"com.resukisu.resukisu", "BakaSU"},
                {"com.sukisu.ultra", "SukiSU Ultra"},
                {"me.bmax.apatch", "APatch"},
        };
        for (String[] k : known) {
            try {
                getPackageManager().getPackageInfo(k[0], 0);
                rootMgrPkg = k[0];
                rootMgr = k[1];
                return rootMgrPkg;
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    /** root 管理器的显示名，认不出来就说「root 管理器」 */
    private String rootManagerName() {
        if (rootMgr != null) return rootMgr;
        rootManagerPackage();
        return rootMgr != null ? rootMgr : "root 管理器";
    }

    /** OOBE 点 Root 项：直接打开用户装的那个 root 管理器 */
    private void openRootManager() {
        String pkg = rootManagerPackage();
        if (pkg != null) {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) {
                startActivity(i);
                Toast.makeText(this, "在里面给「A2DP Soft Fix」授权，回来点「重新检测」", Toast.LENGTH_LONG).show();
                return;
            }
        }
        Toast.makeText(this, "没找到 root 管理器，手动打开一下", Toast.LENGTH_SHORT).show();
    }

    /** OOBE 点 LSPosed / 作用域项：打开 LSPosed 管理器 */
    private void openLsposed() {
        Intent i = getPackageManager().getLaunchIntentForPackage("org.lsposed.manager");
        if (i != null) {
            startActivity(i);
            Toast.makeText(this, "在「模块」里找到 A2DP Soft Fix，确认启用并勾选「设置」", Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(this, "没找到 LSPosed 管理器，去系统设置里打开", Toast.LENGTH_SHORT).show();
        }
    }

    /** OOBE 点「模块生效」项：先重启设置进程（保证模块重新注入、开关状态刷新），
     *  再打开开发者选项并提示开关位置。
     *  不做自动滚动：MIUI 上滑动手势的滚动量不可控，keyevent 翻页又会因为焦点
     *  落在某一项上变成「进入子页面」（实测直接跳进了「默认 USB 配置」）。 */
    private void openDeveloperSettings() {
        Toast.makeText(this, "打开开发者选项…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            StatusReader.exec("su", "-c", "am force-stop com.android.settings");
            main.post(() -> {
                try {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
                } catch (Exception e) {
                    Toast.makeText(this, "打不开开发者选项", Toast.LENGTH_SHORT).show();
                    return;
                }
                Toast.makeText(this, "往下滑，找「停用蓝牙 A2DP 硬件分流」，勾着就是生效",
                        Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    private static void sleepMs(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    private LinearLayout stateLine(String chip, int color, String text) {
        LinearLayout r = Ui.row(this);
        r.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        TextView dot = Ui.text(this, chip, 11, 0xFFFFFFFF, true);
        dot.setGravity(Gravity.CENTER);
        dot.setBackground(Ui.round(this, color, 6));
        dot.setPadding(Ui.dp(this, 6), Ui.dp(this, 1), Ui.dp(this, 6), Ui.dp(this, 1));
        r.addView(dot, Ui.wrap());
        TextView t = Ui.text(this, text, 13, Ui.TEXT, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.leftMargin = Ui.dp(this, 10);
        r.addView(t, lp);
        return r;
    }

    private TextView secondBtn(String s) {
        TextView t = Ui.text(this, s, 14, Ui.TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.round(this, Ui.NEUT_BG, 18));
        t.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        return t;
    }

    // ------------------------------------------------------------------ 关于页

    private void buildAbout() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout col = Ui.column(this);
        int hp = Ui.dp(this, 16);
        col.setPadding(hp, Ui.dp(this, 16), hp, Ui.dp(this, 28));
        sv.addView(col);

        col.addView(Ui.text(this, "关于", 30, Ui.TEXT, true), Ui.mb(this, 14));

        String ver;
        try {
            ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            ver = "?";
        }
        boolean dipper = Build.DEVICE.toLowerCase().contains("dipper");
        String os = osVersion();
        boolean osKnown = isKnownRom(os);

        LinearLayout c1 = Ui.card(this);
        c1.addView(Ui.text(this, "版本信息", 16, Ui.TEXT, true), Ui.mb(this, 2));
        c1.addView(infoRow("应用版本", val(ver)));
        c1.addView(hair());
        c1.addView(infoRow("系统版本", val(os)));
        c1.addView(hair());
        c1.addView(infoRow("Android", val(Build.VERSION.RELEASE)));
        c1.addView(hair());
        c1.addView(infoRow("机型", val(Build.MODEL + " / " + Build.DEVICE)));
        c1.addView(hair());
        c1.addView(infoRow("root 管理器", val(rootManagerName())));
        c1.addView(hair());
        c1.addView(infoRow("开发者", val("芜湖0612 × DeepSeek Harness")));
        col.addView(c1, Ui.mb(this, 12));

        LinearLayout c2 = Ui.card(this);
        c2.addView(Ui.text(this, "兼容性", 16, Ui.TEXT, true), Ui.mb(this, 6));
        boolean allOk = dipper && osKnown;
        String verdict = !dipper ? "未在小米8上运行，可能无效"
                : osKnown ? "小米8 + 已验证的系统，放心用"
                : "小米8，但这个系统版本没验证过";
        TextView tag = Ui.text(this, verdict, 14, allOk ? Ui.OK_FG : Ui.WARN_FG, true);
        c2.addView(tag, Ui.mb(this, 6));
        c2.addView(para("HyperOS 3 的 3.0.305、3.0.5.2、3.0.310 都实测通过，同一个 apk 通用。"));
        c2.addView(para("只验证过小米8。别的机型如果设置里那个开关的类名不一样，装了也不会有反应——"
                + "装完先看状态卡能不能读到。"));
        col.addView(c2, Ui.mb(this, 12));

        LinearLayout c3 = Ui.card(this);
        c3.addView(Ui.text(this, "技术摘要", 16, Ui.TEXT, true), Ui.mb(this, 6));
        c3.addView(para("LSPosed 模块负责开发者选项里「停用蓝牙 A2DP 硬件分流」这个开关，"
                + "并防止系统把选择重置；root 自愈脚本每 10 秒对齐一次属性、音频和蓝牙三处状态。"));
        col.addView(c3);

        pageAbout = sv;
    }

    // ------------------------------------------------------------------ 首次引导

    private static final class OItem {
        final String title, sub;
        final int mode;
        final Runnable action;

        OItem(String title, String sub, int mode, Runnable action) {
            this.title = title;
            this.sub = sub;
            this.mode = mode;
            this.action = action;
        }
    }

    private void buildOobe() {
        LinearLayout wrap = Ui.column(this);
        wrap.setBackgroundColor(Ui.BG);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout col = Ui.column(this);
        col.setPadding(Ui.dp(this, 20), Ui.dp(this, 22), Ui.dp(this, 20), Ui.dp(this, 8));
        sv.addView(col);

        Ui.Hex hex = new Ui.Hex(this);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 64));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(hex, hlp);

        TextView title = Ui.text(this, "环境检测", 30, Ui.TEXT, true);
        title.setGravity(Gravity.CENTER);
        col.addView(title, Ui.mt(this, 10));

        oobeSub = Ui.text(this, "确认模块权限与状态", 14, Ui.TEXT2, false);
        oobeSub.setGravity(Gravity.CENTER);
        col.addView(oobeSub, Ui.mt(this, 6));

        oobeList = Ui.column(this);
        col.addView(oobeList, Ui.mt(this, 16));

        wrap.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        // 跳过入口固定在按钮上面，不进滚动区 —— 列表长了也要一眼能看到
        TextView skip = Ui.text(this, "跳过检测，直接进入 ›", 13, Ui.TEXT2, false);
        skip.setGravity(Gravity.CENTER);
        skip.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        Ui.tap(skip, () -> {
            getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("oobe_done", true).apply();
            hideOobe();
            refresh();
        });
        wrap.addView(skip);

        LinearLayout btns = Ui.row(this);
        btns.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 16));
        TextView retry = Ui.pill(this, "重新检测", Ui.NEUT_BG, Ui.TEXT, 15);
        Ui.tap(retry, this::detect);
        btns.addView(retry, new LinearLayout.LayoutParams(0, -2, 1f));
        View gap = new View(this);
        btns.addView(gap, new LinearLayout.LayoutParams(Ui.dp(this, 12), 1));
        oobeBtn = Ui.pill(this, "检测中", Ui.DARK_BTN, 0xFFFFFFFF, 15);
        Ui.tap(oobeBtn, this::onOobeNext);
        btns.addView(oobeBtn, new LinearLayout.LayoutParams(0, -2, 1f));
        wrap.addView(btns);

        pageOobe = wrap;
    }

    private void showOobe() {
        pageOobe.setVisibility(View.VISIBLE);
        pageHome.setVisibility(View.GONE);
        pageHelp.setVisibility(View.GONE);
        pageSettings.setVisibility(View.GONE);
        pageAbout.setVisibility(View.GONE);
        navWrap.setVisibility(View.GONE);
        detect();
    }

    private void hideOobe() {
        pageOobe.setVisibility(View.GONE);
        navWrap.setVisibility(View.VISIBLE);
        selectTab(0);
    }

    private void detect() {
        oobeSub.setText(oobeDeploying ? "正在部署…" : "正在检测…");
        oobeBtn.setEnabled(false);
        oobeBtn.setText(oobeDeploying ? "部署中…" : "检测中");
        new Thread(() -> {
            StatusReader.S s = StatusReader.parse(StatusReader.exec("su", "-c", StatusReader.readCmd()));
            StatusReader.Lspd l = StatusReader.readLspd(this, getPackageName());
            final String os = osVersion();
            main.post(() -> renderOobe(s, l, os));
        }).start();
    }

    private void renderOobe(StatusReader.S s, StatusReader.Lspd l, String os) {
        oobeList.removeAllViews();

        java.util.List<OItem> items = new java.util.ArrayList<>();

        // 1. root
        items.add(new OItem("Root 权限",
                s.rootOk ? "已授权" : "没拿到 root，点这里去 " + rootManagerName() + " 授权",
                s.rootOk ? Ui.Mark.OK : Ui.Mark.BAD,
                s.rootOk ? null : this::openRootManager));

        // 2. LSPosed：激活 / 模块启用 / 作用域，三个状态合成一项
        String lspdSub;
        int lspdMode;
        Runnable lspdAction;
        if (!l.dbOk) {
            lspdSub = "读不到配置，点这里去确认";
            lspdMode = Ui.Mark.BAD;
            lspdAction = this::openLsposed;
        } else if (!l.enabled) {
            lspdSub = "已激活，但模块没启用，点这里去开";
            lspdMode = Ui.Mark.BAD;
            lspdAction = this::openLsposed;
        } else if (!l.scopeOk()) {
            lspdSub = "缺作用域，点这里去勾「设置」";
            lspdMode = Ui.Mark.BAD;
            lspdAction = this::openLsposed;
        } else {
            lspdSub = "已激活，作用域含「设置」";
            lspdMode = Ui.Mark.OK;
            lspdAction = null;
        }
        items.add(new OItem("LSPosed 模块", lspdSub, lspdMode, lspdAction));

        // 3. 模块生效
        items.add(new OItem("模块生效",
                s.hookedAt > 0 ? "设置进程已注入" : "点这里打开一次开发者选项即可确认",
                s.hookedAt > 0 ? Ui.Mark.OK : Ui.Mark.WARN,
                s.hookedAt > 0 ? null : this::openDeveloperSettings));

        // 4. 系统版本
        boolean romOk = isKnownRom(os);
        items.add(new OItem("系统版本",
                romOk ? os + "，已验证" : os + "，没验证过",
                romOk ? Ui.Mark.OK : Ui.Mark.WARN,
                null));

        // 5. 修复状态：自愈脚本 + 软编对齐，两个状态合成一项
        String fixSub;
        int fixMode;
        Runnable fixAction;
        if (oobeDeploying && !(s.scriptRunning && s.aligned())) {
            fixSub = "正在部署自愈脚本，等待生效…";
            fixMode = Ui.Mark.WARN;
            fixAction = null;
        } else if (s.scriptRunning && s.aligned()) {
            fixSub = "脚本运行中 · 三项已对齐";
            fixMode = Ui.Mark.OK;
            fixAction = null;
        } else if (!s.scriptDeployed && !s.scriptRunning) {
            fixSub = "还没部署，点这里一键配置";
            fixMode = Ui.Mark.BAD;
            fixAction = this::onOobeNext;
        } else if (!s.aligned()) {
            fixSub = "脚本没对齐，点这里一键修复";
            fixMode = Ui.Mark.BAD;
            fixAction = this::onOobeNext;
        } else {
            fixSub = "脚本没在跑，点这里重新部署";
            fixMode = Ui.Mark.WARN;
            fixAction = this::onOobeNext;
        }
        items.add(new OItem("修复状态", fixSub, fixMode, fixAction));

        for (OItem it : items) oobeList.addView(itemCard(it));

        oobeAllOk = s.rootOk && l.dbOk && l.enabled && l.scopeOk()
                && isKnownRom(os) && s.scriptRunning && s.aligned();
        if (oobeAllOk) {
            oobeDeploying = false;
        } else if (oobeDeploying) {
            long waited = SystemClock.elapsedRealtime() - oobeDeployStart;
            if (waited < OOBE_DEPLOY_TIMEOUT_MS) {
                oobeSub.setText("正在部署自愈脚本，等待生效…（已等 " + (waited / 1000) + " 秒）");
                oobeBtn.setEnabled(false);
                oobeBtn.setText("部署中…");
                main.postDelayed(this::detect, 1500);
                return;
            }
            oobeDeploying = false;
        }
        oobeSub.setText(oobeAllOk ? "全部就绪，可以开始用了" : "还有几项没准备好，可以点下面自动配置");
        oobeBtn.setEnabled(true);
        oobeBtn.setText(oobeAllOk ? "开始使用" : "一键配置");
    }

    private View itemCard(final OItem it) {
        LinearLayout card = Ui.row(this);
        card.setBackground(Ui.round(this, Ui.CARD, 18));
        int p = Ui.dp(this, 16);
        card.setPadding(p, Ui.dp(this, 13), p, Ui.dp(this, 13));

        LinearLayout col = Ui.column(this);
        col.addView(Ui.text(this, it.title, 16, Ui.TEXT, true));
        col.addView(Ui.text(this, it.sub, 12, Ui.TEXT2, false), Ui.mt(this, 3));
        card.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));

        Ui.Mark mark = new Ui.Mark(this);
        mark.setMode(it.mode);

        if (it.action != null) {
            // 能点：右侧加个小箭头提示「点这里能去处理」
            TextView arrow = Ui.text(this, "›", 20, Ui.TEXT3, false);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-2, -2);
            alp.rightMargin = Ui.dp(this, 8);
            card.addView(arrow, alp);
            Ui.tap(card, it.action);
        }
        card.addView(mark, new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22)));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Ui.dp(this, 9);
        card.setLayoutParams(lp);
        return card;
    }

    private void onOobeNext() {
        if (oobeAllOk) {
            getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("oobe_done", true).apply();
            hideOobe();
            refresh();
            return;
        }
        oobeBtn.setText("正在配置…");
        oobeBtn.setEnabled(false);
        oobeSub.setText("正在部署自愈脚本并切到软件编码…");
        new Thread(() -> {
            StatusReader.exec("su", "-c", buildFixCmd());
            main.post(() -> {
                oobeDeploying = true;
                oobeDeployStart = SystemClock.elapsedRealtime();
                main.postDelayed(this::detect, 1500);
            });
        }).start();
    }

    // ------------------------------------------------------------------ 底部导航

    private LinearLayout buildNav() {
        LinearLayout wrap = Ui.column(this);
        wrap.setBackgroundColor(Ui.CARD);

        View line = new View(this);
        line.setBackgroundColor(Ui.HAIR);
        wrap.addView(line, new LinearLayout.LayoutParams(-1, 1));

        LinearLayout nav = Ui.row(this);
        nav.setGravity(Gravity.CENTER);
        String[] labels = {"主页", "说明", "设置", "关于"};
        int[] icons = {Ui.Icon.HOME, Ui.Icon.BOOK, Ui.Icon.SETTINGS, Ui.Icon.INFO};
        for (int i = 0; i < 4; i++) {
            LinearLayout item = Ui.column(this);
            item.setGravity(Gravity.CENTER);
            item.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 10));
            Ui.Icon ic = new Ui.Icon(this, icons[i]);
            navIcons[i] = ic;
            item.addView(ic, new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24)));
            TextView lab = Ui.text(this, labels[i], 11, Ui.TEXT3, false);
            lab.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.topMargin = Ui.dp(this, 3);
            item.addView(lab, lp);
            navLabs[i] = lab;
            nav.addView(item, new LinearLayout.LayoutParams(0, -2, 1f));
            final int idx = i;
            Ui.tap(item, () -> selectTab(idx));
        }
        wrap.addView(nav);
        return wrap;
    }

    private void selectTab(int i) {
        selectedTab = i;
        if (pageOobe != null) pageOobe.setVisibility(View.GONE);
        if (navWrap != null) navWrap.setVisibility(View.VISIBLE);
        pageHome.setVisibility(i == 0 ? View.VISIBLE : View.GONE);
        pageHelp.setVisibility(i == 1 ? View.VISIBLE : View.GONE);
        pageSettings.setVisibility(i == 2 ? View.VISIBLE : View.GONE);
        pageAbout.setVisibility(i == 3 ? View.VISIBLE : View.GONE);
        for (int j = 0; j < 4; j++) {
            int c = j == i ? Ui.TEXT : Ui.TEXT3;
            navIcons[j].setTint(c);
            navLabs[j].setTextColor(c);
        }
    }

    // ------------------------------------------------------------------ 状态读取

    private void refresh() {
        if (busy) return;
        busy = true;
        refreshBtn.setText("检查中");
        main.removeCallbacks(staleGuard);
        main.postDelayed(staleGuard, 20000);
        new Thread(() -> {
            String out = StatusReader.exec("su", "-c", StatusReader.readCmd());
            final StatusReader.S s = StatusReader.parse(out);
            main.post(() -> applyStatus(s));
        }).start();
    }

    private void applyStatus(StatusReader.S s) {
        busy = false;
        main.removeCallbacks(staleGuard);
        refreshBtn.setText("刷新");
        last = s;

        if (!s.rootOk) {
            paint(Ui.BAD_BG, Ui.BAD_FG, Ui.Ring.BAD,
                    "需要 root 权限", "去" + rootManagerName() + "里给「A2DP Soft Fix」授权，再点刷新");
        } else if (s.aligned()) {
            paint(Ui.OK_BG, Ui.OK_FG, Ui.Ring.OK,
                    "软编已生效", "蓝牙音频走软件编码，开关蓝牙不会再断音");
        } else if ("false".equals(s.desired)) {
            paint(Ui.NEUT_BG, Ui.NEUT_FG, Ui.Ring.NEUT,
                    "当前是硬件加速", "系统原生状态，杂音问题会回来；点一键修复切回软编");
        } else {
            paint(Ui.WARN_BG, Ui.WARN_FG, Ui.Ring.WARN,
                    "还没对齐", "属性切了，但音频或蓝牙服务还没重启；点一键修复");
        }

        // 小卡
        String scriptVal;
        int scriptCol;
        if (s.scriptRunning) {
            scriptVal = "运行中";
            scriptCol = Ui.OK_FG;
        } else if (s.scriptDeployed) {
            scriptVal = "没在跑";
            scriptCol = Ui.WARN_FG;
        } else {
            scriptVal = "未部署";
            scriptCol = Ui.TEXT2;
        }
        miniScript.setText(scriptVal);
        miniScript.setTextColor(scriptCol);

        // 小卡：当前模式 = 实际跑着的通路，不是「用户选的」
        boolean pathSoft = s.cfg.contains("offload_disabled");
        if (s.cfg.isEmpty()) {
            miniMode.setText("—");
            miniMode.setTextColor(Ui.TEXT2);
        } else {
            miniMode.setText(pathSoft ? "软件编码" : "硬件加速");
            miniMode.setTextColor(pathSoft ? Ui.TEXT : Ui.WARN_FG);
        }

        // 详情行
        rowPath.setText(s.cfg.isEmpty() ? "—" : pathSoft ? "软件编码" : "硬件加速");
        rowPath.setTextColor(s.cfg.isEmpty() ? Ui.TEXT2 : pathSoft ? Ui.OK_FG : Ui.WARN_FG);

        if (s.off.isEmpty()) {
            rowAccel.setText("—");
            rowAccel.setTextColor(Ui.TEXT2);
        } else {
            boolean off = "true".equals(s.off);
            rowAccel.setText(off ? "已开启" : "已关闭");
            rowAccel.setTextColor(off ? Ui.WARN_FG : Ui.OK_FG);
        }

        rowScript.setText(scriptVal);
        rowScript.setTextColor(scriptCol);

        if ("true".equals(s.desired)) {
            rowBoot.setText("保持软编");
            rowBoot.setTextColor(Ui.OK_FG);
        } else if ("false".equals(s.desired)) {
            rowBoot.setText("保持硬件加速");
            rowBoot.setTextColor(Ui.WARN_FG);
        } else {
            rowBoot.setText("软编（默认）");
            rowBoot.setTextColor(Ui.TEXT2);
        }

        rawProp.setText("属性: " + (s.prop.isEmpty() ? "—" : s.prop));
        rawConfig.setText("配置: " + (s.cfg.isEmpty() ? "—" : s.cfg));
        rawOffload.setText("Offload: " + (s.off.isEmpty() ? "—" : s.off));

        // 提示条
        if (!s.rootOk) {
            showBanner(Ui.BAD_BG, Ui.BAD_FG, "还没拿到 root 权限，App 读不到状态也修不了。");
        } else if (!s.aligned() && !"false".equals(s.desired)) {
            showBanner(Ui.WARN_BG, Ui.WARN_FG, "三项没对齐，点下面的「一键修复」。");
        } else {
            banner.setVisibility(View.GONE);
        }

        // 一键修复后：等到脚本在跑、三项对齐才算完；期间保持「等待生效…」
        if (fixing) {
            if (s.aligned() && s.scriptRunning) {
                fixing = false;
                fixBtn.setText("一键修复");
                fixBtn.setEnabled(true);
                Toast.makeText(this, "软编已生效", Toast.LENGTH_SHORT).show();
            } else if (SystemClock.elapsedRealtime() - fixStart < FIX_TIMEOUT_MS) {
                fixBtn.setText("等待生效…");
                fixBtn.setEnabled(false);
                main.postDelayed(this::refresh, 1500);
            } else {
                fixing = false;
                fixBtn.setText("一键修复");
                fixBtn.setEnabled(true);
                Toast.makeText(this, "等了一会儿还没生效，可以点刷新看看", Toast.LENGTH_LONG).show();
            }
        }

        // 开机后脚本还没生效时，自动隔 2 秒再查，直到「脚本在跑 + 已对齐」
        main.removeCallbacks(autoPoll);
        boolean wantSoft = !"false".equals(s.desired);
        if (!fixing && wantSoft && pageHome != null && pageHome.getVisibility() == View.VISIBLE
                && !(s.aligned() && s.scriptRunning)) {
            main.postDelayed(autoPoll, 2000);
        }
    }

    private void paint(int bg, int fg, int ringMode, String title, String sub) {
        statusCard.setBackground(Ui.round(this, bg, 22));
        stTitle.setText(title);
        stTitle.setTextColor(fg);
        stSub.setText(sub);
        stSub.setTextColor(fg);
        stSub.setAlpha(0.85f);
        ring.setMode(ringMode);
    }

    private void showBanner(int bg, int fg, String text) {
        banner.setBackground(Ui.round(this, bg, 16));
        banner.setTextColor(fg);
        banner.setText(text);
        banner.setVisibility(View.VISIBLE);
    }

    // ------------------------------------------------------------------ 动作

    private void oneClickFix() {
        fixBtn.setText("正在修复…");
        fixBtn.setEnabled(false);
        new Thread(() -> {
            final String out = StatusReader.exec("su", "-c", buildFixCmd());
            main.post(() -> {
                String msg = out.isEmpty() || out.contains("deployed")
                        ? "已部署，等音频/蓝牙服务重启生效…" : "修复返回：" + out;
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                fixing = true;
                fixStart = SystemClock.elapsedRealtime();
                fixBtn.setText("等待生效…");
                fixBtn.setEnabled(false);
                main.postDelayed(this::refresh, 1500);
            });
        }).start();
    }

    private void confirmRevert() {
        new AlertDialog.Builder(this)
                .setTitle("切回硬件加速？")
                .setMessage("记录选择后会切回硬件 offload。\n\n"
                        + "当前会话不会立刻中断，但必须重启手机才真正生效。\n\n"
                        + "软编状态下蓝牙才稳定；切回后杂音、音画不同步会回来。")
                .setPositiveButton("切回（需重启）", (d, w) -> revertToHardware())
                .setNegativeButton("取消", null)
                .show();
    }

    private void revertToHardware() {
        new Thread(() -> {
            final String out = StatusReader.exec("su", "-c", intentHardCmd());
            main.post(() -> {
                String msg = out.isEmpty() ? "已记录，重启手机后生效" : "返回：" + out;
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                refresh();
            });
        }).start();
    }

    /**
     * 写「用户选择 = 硬件加速」+ 属性 0。
     * 文件不存在也必须建出来：自愈脚本读不到意图时按默认值（软编）处理，
     * 不写的话重启后会自己打回软编——这就是「切回硬件加速不生效」的那个 bug。
     */
    /** 写「用户选择 = 硬件加速」+ 属性 0。意图走 /data/adb 中转，由自愈脚本同步进设置进程。 */
    private String intentHardCmd() {
        return "echo false > /data/adb/a2dpfix_desired; "
                + "nsenter -t 1 -m -- sh /data/adb/a2dpfix_sync.sh 2>/dev/null; "
                + "setprop persist.bluetooth.a2dp_offload.disabled 0; "
                + "am force-stop com.android.settings; "
                + "echo OK";
    }

    private void confirmUndeploy() {
        new AlertDialog.Builder(this)
                .setTitle("卸载自愈脚本？")
                .setMessage("会删掉 /data/adb/service.d/ 里的脚本和状态文件。\n\n"
                        + "卸载后：开机不再自动恢复软编，切换模式也不再自动重启服务。\n"
                        + "想彻底回原状，卸载后重启手机。")
                .setPositiveButton("卸载", (d, w) -> undeployScript())
                .setNegativeButton("取消", null)
                .show();
    }

    private void undeployScript() {
        new Thread(() -> {
            StatusReader.exec("su", "-c",
                    "if [ -f /data/adb/a2dpfix.pid ]; then kill -9 \"$(cat /data/adb/a2dpfix.pid 2>/dev/null)\" 2>/dev/null; fi; "
                            + "rm -f /data/adb/service.d/a2dp_soft_autofix.sh "
                            + "/data/adb/a2dpfix_applied /data/adb/a2dpfix_last "
                            + "/data/adb/a2dpfix_desired /data/adb/a2dpfix.pid; echo OK");
            main.post(() -> {
                Toast.makeText(this, "已卸载，重启手机后恢复原样", Toast.LENGTH_LONG).show();
                refresh();
            });
        }).start();
    }

    private void runSu(String cmd, String okMsg) {
        new Thread(() -> {
            StatusReader.exec("su", "-c", cmd);
            main.post(() -> {
                Toast.makeText(this, okMsg, Toast.LENGTH_SHORT).show();
                refresh();
            });
        }).start();
    }

    /** 把打包进 assets 的文件落到私有缓存，供 su 复制。 */
    private String stageAsset(String name) throws Exception {
        File tmp = new File(getCacheDir(), name);
        try (InputStream is = getAssets().open(name);
             FileOutputStream fos = new FileOutputStream(tmp)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
        }
        return tmp.getAbsolutePath();
    }

    /** 部署自愈脚本 + nsenter 同步脚本，然后切到软编 */
    private String buildFixCmd() {
        try {
            String main = stageAsset("a2dp_soft_autofix.sh");
            String sync = stageAsset("a2dpfix_sync.sh");
            return deployCmd(main, sync) + "; " + intentSoftCmd();
        } catch (Exception e) {
            return intentSoftCmd();
        }
    }

    private String deployCmd(String mainSrc, String syncSrc) {
        // 注意：结尾不能是 & 后面接 ;，那是语法错误（&; 会让整行不执行）
        // 杀旧实例用 PID 文件：用 ps 匹配脚本路径会把执行这条命令的 shell 自己也匹配上
        return "if [ -f /data/adb/a2dpfix.pid ]; then kill -9 \"$(cat /data/adb/a2dpfix.pid 2>/dev/null)\" 2>/dev/null; rm -f /data/adb/a2dpfix.pid; fi; "
                + "mkdir -p /data/adb/service.d; "
                + "cp '" + mainSrc + "' /data/adb/service.d/a2dp_soft_autofix.sh; "
                + "chmod 755 /data/adb/service.d/a2dp_soft_autofix.sh; "
                + "cp '" + syncSrc + "' /data/adb/a2dpfix_sync.sh; "
                + "chmod 755 /data/adb/a2dpfix_sync.sh; "
                // 用 nsenter 进 init 的 namespace 启动：App 的 su 看不到设置进程的数据目录，
                // 脚本要在根 namespace 里跑才读写得了那个 SharedPreferences
                + "nohup setsid nsenter -t 1 -m -- sh /data/adb/service.d/a2dp_soft_autofix.sh >/dev/null 2>&1 & echo deployed";
    }

    /** 写「用户选择 = 软编」+ 属性 + 重启服务，三处一次到位。 */
    private String intentSoftCmd() {
        return "echo true > /data/adb/a2dpfix_desired; "
                + "nsenter -t 1 -m -- sh /data/adb/a2dpfix_sync.sh 2>/dev/null; "
                + "setprop persist.bluetooth.a2dp_offload.disabled 1; "
                + "am force-stop com.android.settings; "
                + "killall audioserver 2>/dev/null; "
                + "killall com.android.bluetooth 2>/dev/null; "
                + "echo OK";
    }
}
