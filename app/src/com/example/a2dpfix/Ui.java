package com.example.a2dpfix;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 手写的 MIUIX 风格小控件集。
 * 工程没有 Gradle，引不了 miuix/AndroidX，所以圆角卡、状态环、图标全部用 Canvas + GradientDrawable 自己画。
 */
final class Ui {
    private Ui() {}

    // 背景 / 文字（运行时按浅色 / 深色切换，见 applyTheme）
    static int BG = 0xFFF6F6F8;
    static int CARD = 0xFFFFFFFF;
    static int TEXT = 0xFF1C1C1E;
    static int TEXT2 = 0xFF8A8A8E;
    static int TEXT3 = 0xFFB6B6BB;
    static int HAIR = 0x12000000;

    // 状态色（底 / 字 / 环）
    static int OK_BG = 0xFFE4F6E8, OK_FG = 0xFF1E7B3C, OK_RING = 0xFF35BC6A;
    static int WARN_BG = 0xFFFDF2E2, WARN_FG = 0xFF8A5A12, WARN_RING = 0xFFF0A02C;
    static int BAD_BG = 0xFFFDE9E9, BAD_FG = 0xFF9B2C2C, BAD_RING = 0xFFE05656;
    static int NEUT_BG = 0xFFEFEFF3, NEUT_FG = 0xFF5C5C64, NEUT_RING = 0xFF9A9AA0;

    static int DARK_BTN = 0xFF1E7B3C;
    static boolean isDark = false;

    /** 应用浅色 / 深色调色板；Activity 重建时调用。 */
    static void applyTheme(boolean dark) {
        isDark = dark;
        if (dark) {
            BG = 0xFF0F1115;
            CARD = 0xFF1C1F25;
            TEXT = 0xFFF2F3F5;
            TEXT2 = 0xFFA2A5AD;
            TEXT3 = 0xFF747780;
            HAIR = 0x24FFFFFF;
            OK_BG = 0xFF173323; OK_FG = 0xFF6EDC93; OK_RING = 0xFF45C773;
            WARN_BG = 0xFF3A2C16; WARN_FG = 0xFFF2B45C; WARN_RING = 0xFFF0A02C;
            BAD_BG = 0xFF3B1D20; BAD_FG = 0xFFFF9B9B; BAD_RING = 0xFFE05656;
            NEUT_BG = 0xFF272930; NEUT_FG = 0xFFB4B6BD; NEUT_RING = 0xFF9A9AA0;
            DARK_BTN = 0xFF2A8C4A;
        } else {
            BG = 0xFFF6F6F8;
            CARD = 0xFFFFFFFF;
            TEXT = 0xFF1C1C1E;
            TEXT2 = 0xFF8A8A8E;
            TEXT3 = 0xFFB6B6BB;
            HAIR = 0x12000000;
            OK_BG = 0xFFE4F6E8; OK_FG = 0xFF1E7B3C; OK_RING = 0xFF35BC6A;
            WARN_BG = 0xFFFDF2E2; WARN_FG = 0xFF8A5A12; WARN_RING = 0xFFF0A02C;
            BAD_BG = 0xFFFDE9E9; BAD_FG = 0xFF9B2C2C; BAD_RING = 0xFFE05656;
            NEUT_BG = 0xFFEFEFF3; NEUT_FG = 0xFF5C5C64; NEUT_RING = 0xFF9A9AA0;
            DARK_BTN = 0xFF1E7B3C;
        }
    }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static TextView text(Context c, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(dp(c, 3), 1f);
        return t;
    }

    static GradientDrawable round(Context c, int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(round(c, CARD, 22));
        int p = dp(c, 18);
        l.setPadding(p, p, p, p);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(-2, -2);
    }

    static LinearLayout.LayoutParams full() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    static LinearLayout.LayoutParams mb(Context c, float v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(c, v);
        return lp;
    }

    static LinearLayout.LayoutParams mt(Context c, float v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, v);
        return lp;
    }

    /** 药丸按钮：实心填充 + 白字 / 浅灰底 + 深字 */
    static TextView pill(Context c, String s, int bg, int fg, float sp) {
        TextView t = text(c, s, sp, fg, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(round(c, bg, 26));
        t.setPadding(dp(c, 18), dp(c, 15), dp(c, 18), dp(c, 15));
        return t;
    }

    /** 点击 + 按下变淡的反馈 */
    static void tap(View v, final Runnable r) {
        v.setClickable(true);
        v.setFocusable(true);
        v.setOnClickListener(x -> r.run());
        v.setOnTouchListener((x, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x.setAlpha(0.6f);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    x.setAlpha(1f);
                    break;
            }
            return false;
        });
    }

    /** 状态环：OK=勾 WARN=橙圈横杠 BAD=叹号 NEUT=灰圈横杠 */
    static final class Ring extends View {
        static final int OK = 0, WARN = 1, BAD = 2, NEUT = 3;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int mode = OK;

        Ring(Context c) {
            super(c);
        }

        void setMode(int m) {
            if (mode != m) {
                mode = m;
                invalidate();
            }
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int s = MeasureSpec.getSize(widthSpec);
            setMeasuredDimension(s, s);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f;
            float r = Math.min(w, h) / 2f * 0.86f;
            int col = mode == OK ? OK_RING : mode == WARN ? WARN_RING
                    : mode == BAD ? BAD_RING : NEUT_RING;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(Math.max(2f, w * 0.10f));
            p.setColor(col);
            cv.drawArc(new RectF(cx - r, cy - r, cx + r, cy + r), -90, 360, false, p);

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(2f, w * 0.12f));
            if (mode == BAD) {
                // 圆圈 + 叉
                float d = r * 0.36f;
                cv.drawLine(cx - d, cy - d, cx + d, cy + d, p);
                cv.drawLine(cx + d, cy - d, cx - d, cy + d, p);
            } else if (mode == WARN || mode == NEUT) {
                // 「圆圈一横」= 还没生效 / 未对齐
                cv.drawLine(cx - r * 0.46f, cy, cx + r * 0.46f, cy, p);
            } else {
                Path path = new Path();
                path.moveTo(cx - r * 0.40f, cy + r * 0.02f);
                path.lineTo(cx - r * 0.10f, cy + r * 0.32f);
                path.lineTo(cx + r * 0.44f, cy - r * 0.34f);
                cv.drawPath(path, p);
            }
        }
    }

    /** 底部导航图标：HOME=主页 BOOK=说明 INFO=关于 SETTINGS=设置 */
    static final class Icon extends View {
        static final int HOME = 0, BOOK = 1, INFO = 2, SETTINGS = 3;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int mode = HOME;
        private int color = TEXT3;

        Icon(Context c, int mode) {
            super(c);
            this.mode = mode;
        }

        void setTint(int c) {
            if (color != c) {
                color = c;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float s = Math.min(w, h);
            float l = (w - s) / 2f, t = (h - s) / 2f;
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(s * 0.085f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            Path path = new Path();
            if (mode == HOME) {
                path.moveTo(l + s * 0.50f, t + s * 0.15f);
                path.lineTo(l + s * 0.85f, t + s * 0.44f);
                path.lineTo(l + s * 0.78f, t + s * 0.44f);
                path.lineTo(l + s * 0.78f, t + s * 0.84f);
                path.lineTo(l + s * 0.22f, t + s * 0.84f);
                path.lineTo(l + s * 0.22f, t + s * 0.44f);
                path.lineTo(l + s * 0.15f, t + s * 0.44f);
                path.close();
                cv.drawPath(path, p);
            } else if (mode == BOOK) {
                RectF rf = new RectF(l + s * 0.15f, t + s * 0.14f, l + s * 0.85f, t + s * 0.74f);
                path.addRoundRect(rf, s * 0.16f, s * 0.16f, Path.Direction.CW);
                cv.drawPath(path, p);
                path.reset();
                path.moveTo(l + s * 0.36f, t + s * 0.73f);
                path.lineTo(l + s * 0.31f, t + s * 0.92f);
                path.lineTo(l + s * 0.54f, t + s * 0.73f);
                cv.drawPath(path, p);
            } else if (mode == INFO) {
                path.addCircle(l + s * 0.50f, t + s * 0.50f, s * 0.36f, Path.Direction.CW);
                cv.drawPath(path, p);
                p.setStyle(Paint.Style.FILL);
                float cx = l + s * 0.50f, cy = t + s * 0.50f;
                cv.drawCircle(cx, cy - s * 0.17f, s * 0.045f, p);
                RectF bar = new RectF(cx - s * 0.042f, cy - s * 0.04f, cx + s * 0.042f, cy + s * 0.22f);
                cv.drawRoundRect(bar, s * 0.042f, s * 0.042f, p);
            } else {
                // 设置：三条滑块
                p.setStrokeWidth(s * 0.075f);
                cv.drawLine(l + s * 0.16f, t + s * 0.28f, l + s * 0.84f, t + s * 0.28f, p);
                cv.drawLine(l + s * 0.16f, t + s * 0.50f, l + s * 0.84f, t + s * 0.50f, p);
                cv.drawLine(l + s * 0.16f, t + s * 0.72f, l + s * 0.84f, t + s * 0.72f, p);
                p.setStyle(Paint.Style.FILL);
                p.setColor(color);
                cv.drawCircle(l + s * 0.36f, t + s * 0.28f, s * 0.085f, p);
                cv.drawCircle(l + s * 0.64f, t + s * 0.50f, s * 0.085f, p);
                cv.drawCircle(l + s * 0.44f, t + s * 0.72f, s * 0.085f, p);
            }
        }
    }

    /** 环境检测右侧的勾 / 圈横杠 / 叉 */
    static final class Mark extends View {
        static final int OK = 0, WARN = 1, BAD = 2, NEUT = 3;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int mode = OK;

        Mark(Context c) {
            super(c);
        }

        void setMode(int m) {
            if (mode != m) {
                mode = m;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float s = Math.min(w, h);
            float l = (w - s) / 2f, t = (h - s) / 2f;
            float cx = l + s * 0.50f, cy = t + s * 0.50f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(s * 0.13f);
            Path path = new Path();
            if (mode == OK) {
                p.setColor(OK_RING);
                path.moveTo(l + s * 0.22f, t + s * 0.52f);
                path.lineTo(l + s * 0.42f, t + s * 0.72f);
                path.lineTo(l + s * 0.78f, t + s * 0.30f);
                cv.drawPath(path, p);
            } else if (mode == BAD) {
                p.setColor(BAD_RING);
                cv.drawLine(l + s * 0.26f, t + s * 0.26f, l + s * 0.74f, t + s * 0.74f, p);
                cv.drawLine(l + s * 0.74f, t + s * 0.26f, l + s * 0.26f, t + s * 0.74f, p);
            } else {
                // 圆圈一横：没生效 / 没对齐
                p.setColor(mode == NEUT ? NEUT_RING : WARN_RING);
                p.setStrokeWidth(s * 0.075f);
                cv.drawCircle(cx, cy, s * 0.38f, p);
                p.setStrokeWidth(s * 0.10f);
                cv.drawLine(cx - s * 0.20f, cy, cx + s * 0.20f, cy, p);
            }
        }
    }

    /** 首次引导顶部的六边形图标（纯装饰，示意「模块」） */
    static final class Hex extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Hex(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float s = Math.min(w, h);
            float cx = w / 2f, cy = h / 2f;
            float r = s * 0.44f;
            Path path = new Path();
            for (int i = 0; i < 6; i++) {
                double a = Math.toRadians(-90 + 60 * i);
                float x = cx + (float) (r * Math.cos(a));
                float y = cy + (float) (r * Math.sin(a));
                if (i == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            path.close();
            p.setColor(OK_RING);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(s * 0.075f);
            p.setStrokeJoin(Paint.Join.ROUND);
            cv.drawPath(path, p);
            cv.drawCircle(cx, cy, r * 0.44f, p);
        }
    }
}
