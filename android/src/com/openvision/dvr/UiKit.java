package com.openvision.dvr;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Sistema de Design Tokens e Componentes Nativos "Obsidian Tactical Optics" para o OpenVision DVR.
 * Paleta OLED (#060807 / #34D399) e emblema óptico esmeralda.
 */
public final class UiKit {

    public static final int BG_OLED = 0xFF060807;
    public static final int BG_GRID = 0xFF040605;
    public static final int CHROME = 0xFF0C110F;
    public static final int CONTEXT_BAR = 0xFF090E0C;
    public static final int SURFACE = 0xFF111916;
    public static final int SURFACE_2 = 0xFF16211D;
    public static final int ROW_BG = 0xFF0B100E;
    public static final int ROW_SEL_BG = 0xFF10241D;
    public static final int INPUT_BG = 0xFF080C0A;
    public static final int HAIRLINE = 0xFF1E2C26;
    public static final int SHEET_STROKE = 0xFF2A3F36;

    public static final int EMERALD = 0xFF34D399;
    public static final int EMERALD_DEEP = 0xFF10B981;
    public static final int EMERALD_INK = 0xFF052E16;
    public static final int EMERALD_ACTIVE_BG = 0xFF132A22;

    public static final int INK = 0xFFECFDF5;
    public static final int MUTED = 0xFF96A8A0;

    public static final int HD_BLUE = 0xFF60A5FA;
    public static final int HD_TEXT = 0xFF93C5FD;
    public static final int HD_BG = 0xAA1E3A8A;
    public static final int SD_TEXT = 0xFF6EE7B7;
    public static final int SD_BG = 0xAD064E3B;

    public static final int AMBER = 0xFFF59E0B;
    public static final int AMBER_TEXT = 0xFFFCD34D;
    public static final int AMBER_BG = 0xB878350F;

    public static final int RED = 0xFFEF4444;
    public static final int RED_TEXT = 0xFFFEE2E2;
    public static final int RED_BG = 0xE0991B1B;

    public interface OnToggleListener {
        void onToggled(boolean isOn);
    }

    private UiKit() {}

    public static int dp(Context ctx, float val) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, val, ctx.getResources().getDisplayMetrics()));
    }

    public static float dpF(Context ctx, float val) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, val, ctx.getResources().getDisplayMetrics());
    }

    public static GradientDrawable roundRect(int fill, int stroke, int strokePx, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        if (strokePx > 0) {
            d.setStroke(strokePx, stroke);
        }
        return d;
    }

    public static GradientDrawable topRoundRect(int fill, int stroke, int strokePx, float topRadiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadii(new float[]{
                topRadiusPx, topRadiusPx,
                topRadiusPx, topRadiusPx,
                0f, 0f,
                0f, 0f
        });
        if (strokePx > 0) {
            d.setStroke(strokePx, stroke);
        }
        return d;
    }

    public static Drawable tintedDrawable(Context ctx, int resId, int color, int sizePx) {
        if (resId == 0) return null;
        Drawable d = ctx.getDrawable(resId);
        if (d == null) return null;
        d = d.mutate();
        d.setTint(color);
        d.setBounds(0, 0, sizePx, sizePx);
        return d;
    }

    /**
     * Emblema óptico esmeralda sobre squircle #090C0B.
     */
    public static View createBrandEmblemView(Context ctx, int sizeDp) {
        final int sizePx = dp(ctx, sizeDp);
        View v = new View(ctx) {
            private final Paint sqPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint sqStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint lensFill = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF rect = new RectF();

            {
                sqPaint.setStyle(Paint.Style.FILL);
                sqPaint.setColor(0xFF090C0B);

                sqStroke.setStyle(Paint.Style.STROKE);
                sqStroke.setColor(HAIRLINE);
                sqStroke.setStrokeWidth(Math.max(1f, sizePx * 0.025f));

                lensFill.setStyle(Paint.Style.FILL);
                lensFill.setColor(0xFF0D1C17);

                ringPaint.setStyle(Paint.Style.STROKE);
                ringPaint.setColor(EMERALD);
                ringPaint.setStrokeWidth(Math.max(2f, sizePx * 0.085f));

                textPaint.setColor(EMERALD);
                textPaint.setTextAlign(Paint.Align.CENTER);
                textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
                textPaint.setTextSize(sizePx * 0.31f);
                textPaint.setLetterSpacing(-0.04f);
            }

            @Override
            protected void onDraw(Canvas canvas) {
                float w = getWidth();
                float h = getHeight();
                float pad = Math.max(1f, w * 0.02f);
                float r = w * 0.22f;
                rect.set(pad, pad, w - pad, h - pad);
                canvas.drawRoundRect(rect, r, r, sqPaint);
                canvas.drawRoundRect(rect, r, r, sqStroke);

                float cx = w * 0.5f;
                float cy = h * 0.5f;
                float ringR = w * 0.35f;
                canvas.drawCircle(cx, cy, ringR, lensFill);
                canvas.drawCircle(cx, cy, ringR, ringPaint);

                textPaint.setStyle(Paint.Style.FILL);
                textPaint.setColor(EMERALD);
                canvas.drawCircle(cx, cy, w * 0.13f, textPaint);
                textPaint.setColor(0xFFF1FDF8);
                canvas.drawCircle(cx - w * 0.045f, cy - w * 0.045f, w * 0.04f, textPaint);
            }
        };
        v.setLayoutParams(new LinearLayout.LayoutParams(sizePx, sizePx));
        return v;
    }

    public static ImageView createIconButton(Context ctx, int iconResId, int sizeDp, boolean active, View.OnClickListener onClick) {
        ImageView iv = new ImageView(ctx);
        int sizePx = dp(ctx, sizeDp);
        int pad = dp(ctx, Math.max(8, (sizeDp - 19) / 2));
        iv.setLayoutParams(new LinearLayout.LayoutParams(sizePx, sizePx));
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iv.setPadding(pad, pad, pad, pad);
        iv.setTag(iconResId);
        styleIconButton(iv, active);
        if (onClick != null) {
            iv.setOnClickListener(onClick);
        }
        return iv;
    }

    public static void styleIconButton(ImageView iv, boolean active) {
        if (iv == null) return;
        Context ctx = iv.getContext();
        int resId = (iv.getTag() instanceof Integer) ? (Integer) iv.getTag() : 0;
        if (active) {
            iv.setBackground(roundRect(0x2934D399, EMERALD, dp(ctx, 1), dpF(ctx, 11)));
            if (resId != 0) {
                iv.setImageDrawable(tintedDrawable(ctx, resId, EMERALD, dp(ctx, 19)));
            }
        } else {
            iv.setBackground(roundRect(SURFACE, HAIRLINE, dp(ctx, 1), dpF(ctx, 11)));
            if (resId != 0) {
                iv.setImageDrawable(tintedDrawable(ctx, resId, INK, dp(ctx, 19)));
            }
        }
    }

    public static LinearLayout createPillWithIcon(
            Context ctx, int iconResId, String label, boolean active,
            int padHDp, int padVDp, float textSp, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(ctx, padHDp), dp(ctx, padVDp), dp(ctx, padHDp), dp(ctx, padVDp));

        ImageView ico = new ImageView(ctx);
        ico.setTag("icon");
        ico.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        LinearLayout.LayoutParams icoLp = new LinearLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14));
        icoLp.rightMargin = dp(ctx, 5);
        row.addView(ico, icoLp);

        TextView tv = new TextView(ctx);
        tv.setTag("label");
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(tv);

        row.setTag(iconResId);
        stylePillWithIcon(row, active);
        if (onClick != null) {
            row.setOnClickListener(onClick);
        }
        return row;
    }

    public static void updatePillText(LinearLayout pill, String text) {
        if (pill == null) return;
        TextView tv = pill.findViewWithTag("label");
        if (tv != null) tv.setText(text);
    }

    public static void stylePillWithIcon(LinearLayout pill, boolean active) {
        if (pill == null) return;
        Context ctx = pill.getContext();
        int resId = (pill.getTag() instanceof Integer) ? (Integer) pill.getTag() : 0;
        ImageView ico = pill.findViewWithTag("icon");
        TextView tv = pill.findViewWithTag("label");

        int fg = active ? EMERALD : INK;
        int fill = active ? 0x2834D399 : SURFACE;
        int stroke = active ? EMERALD : HAIRLINE;
        pill.setBackground(roundRect(fill, stroke, dp(ctx, 1), dpF(ctx, 9)));

        if (tv != null) {
            tv.setTextColor(active ? EMERALD : MUTED);
        }
        if (ico != null) {
            if (resId == 0) {
                ico.setVisibility(View.GONE);
            } else {
                ico.setVisibility(View.VISIBLE);
                ico.setImageDrawable(tintedDrawable(ctx, resId, fg, dp(ctx, 14)));
            }
        }
    }

    public static LinearLayout createDockAction(Context ctx, int iconResId, String label, View.OnClickListener onClick) {
        LinearLayout btn = new LinearLayout(ctx);
        btn.setOrientation(LinearLayout.VERTICAL);
        btn.setGravity(Gravity.CENTER);
        btn.setMinimumHeight(dp(ctx, 48));
        btn.setPadding(dp(ctx, 4), dp(ctx, 5), dp(ctx, 4), dp(ctx, 5));
        btn.setBackground(roundRect(SURFACE, HAIRLINE, dp(ctx, 1), dpF(ctx, 12)));

        ImageView ico = new ImageView(ctx);
        ico.setTag("icon");
        ico.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        ico.setImageDrawable(tintedDrawable(ctx, iconResId, INK, dp(ctx, 18)));
        LinearLayout.LayoutParams icoLp = new LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18));
        icoLp.bottomMargin = dp(ctx, 3);
        btn.addView(ico, icoLp);

        TextView tv = new TextView(ctx);
        tv.setTag("label");
        tv.setText(label);
        tv.setTextColor(INK);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        btn.addView(tv);

        if (onClick != null) {
            btn.setOnClickListener(onClick);
        }
        return btn;
    }

    /**
     * Toggle pill moderno (38x22dp) dentro de uma linha com alvo de toque >=46dp.
     */
    public static final class PillSwitchControl {
        public final LinearLayout row;
        private final FrameLayout track;
        private final View knob;
        private boolean checked;

        PillSwitchControl(Context ctx, String label, boolean initial, OnToggleListener listener) {
            this.checked = initial;
            row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(ctx, 44));
            row.setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8));
            row.setBackground(roundRect(ROW_BG, HAIRLINE, dp(ctx, 1), dpF(ctx, 11)));

            TextView tv = new TextView(ctx);
            tv.setText(label);
            tv.setTextColor(INK);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            track = new FrameLayout(ctx);
            int pad = dp(ctx, 2);
            track.setPadding(pad, pad, pad, pad);
            row.addView(track, new LinearLayout.LayoutParams(dp(ctx, 40), dp(ctx, 24)));

            knob = new View(ctx);
            track.addView(knob, new FrameLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18), Gravity.START | Gravity.CENTER_VERTICAL));

            applyVisual(ctx);

            row.setOnClickListener(v -> {
                checked = !checked;
                applyVisual(ctx);
                if (listener != null) {
                    listener.onToggled(checked);
                }
            });
        }

        public boolean isChecked() {
            return checked;
        }

        private void applyVisual(Context ctx) {
            track.setBackground(roundRect(checked ? EMERALD : HAIRLINE, 0, 0, dpF(ctx, 12)));
            knob.setBackground(roundRect(checked ? EMERALD_INK : INK, 0, 0, dpF(ctx, 9)));
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) knob.getLayoutParams();
            lp.gravity = (checked ? Gravity.END : Gravity.START) | Gravity.CENTER_VERTICAL;
            knob.setLayoutParams(lp);
        }
    }

    public static PillSwitchControl createToggleRow(Context ctx, String label, boolean initial, OnToggleListener listener) {
        return new PillSwitchControl(ctx, label, initial, listener);
    }

    public static View createGrabHandle(Context ctx) {
        View handle = new View(ctx);
        handle.setBackground(roundRect(0x5996A8A0, 0, 0, dpF(ctx, 2)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(ctx, 38), dp(ctx, 4));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = dp(ctx, 10);
        handle.setLayoutParams(lp);
        return handle;
    }

    public static LinearLayout createSheetContainer(Context ctx) {
        LinearLayout sheet = new LinearLayout(ctx);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(topRoundRect(SURFACE, SHEET_STROKE, dp(ctx, 1), dpF(ctx, 22)));
        sheet.setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 18));
        sheet.addView(createGrabHandle(ctx));
        return sheet;
    }

    public static LinearLayout createSheetHeader(Context ctx, String title, String subtitle, int closeIconRes, View.OnClickListener onClose) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, 0, 0, dp(ctx, 10));

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextColor(INK);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        textCol.addView(t);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = new TextView(ctx);
            sub.setText(subtitle);
            sub.setTextColor(MUTED);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            sub.setPadding(0, dp(ctx, 2), 0, 0);
            textCol.addView(sub);
        }

        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (onClose != null && closeIconRes != 0) {
            ImageView closeBtn = createIconButton(ctx, closeIconRes, 36, false, onClose);
            row.addView(closeBtn);
        }
        return row;
    }

    public static Dialog createBottomSheetDialog(Activity activity, View contentView) {
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(contentView);
        dialog.setCanceledOnTouchOutside(true);

        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(0x00000000));
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            win.setGravity(Gravity.BOTTOM);
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            win.setDimAmount(0.72f);
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        return dialog;
    }
}
