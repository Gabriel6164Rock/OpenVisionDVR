package com.openvision.dvr;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;

/**
 * Animação de abertura executada nos primeiros ~2.55s enquanto o DVR conecta em paralelo.
 */
public final class SplashOverlayView extends View {

    private static final float TOTAL_DURATION_S = 2.55f;
    private static final float FADE_OUT_S = 0.42f;

    private final long startUptimeMs;
    private boolean finished = false;
    private volatile boolean dvrReady = false;
    private volatile String p2pCode = "";
    private Runnable onFinishedCallback;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint coreFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stagePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tmpArcRect = new RectF();
    private final RectF tmpBarRect = new RectF();

    public SplashOverlayView(Context context) {
        super(context);
        this.startUptimeMs = SystemClock.uptimeMillis();
        setClickable(true);
        setFocusable(true);

        bgPaint.setStyle(Paint.Style.FILL);
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(dpF(1f));

        ringPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);

        coreFillPaint.setStyle(Paint.Style.FILL);

        titlePaint.setTextAlign(Paint.Align.CENTER);
        titlePaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        titlePaint.setLetterSpacing(0.14f);

        subPaint.setTextAlign(Paint.Align.CENTER);
        subPaint.setTypeface(Typeface.DEFAULT_BOLD);
        subPaint.setLetterSpacing(0.06f);

        stagePaint.setTextAlign(Paint.Align.CENTER);
        stagePaint.setTypeface(Typeface.DEFAULT_BOLD);

        hintPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setDvrStatus(boolean ready, String p2pId) {
        this.dvrReady = ready;
        this.p2pCode = (p2pId != null) ? p2pId.trim() : "";
    }

    public void setOnFinishedCallback(Runnable callback) {
        this.onFinishedCallback = callback;
    }

    public void dismissImmediately() {
        if (!finished) {
            finished = true;
            setVisibility(View.GONE);
            if (onFinishedCallback != null) {
                post(onFinishedCallback);
            }
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            dismissImmediately();
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (finished) {
            return;
        }
        float t = (SystemClock.uptimeMillis() - startUptimeMs) / 1000.0f;
        if (t >= TOTAL_DURATION_S) {
            dismissImmediately();
            return;
        }

        float fadeStart = TOTAL_DURATION_S - FADE_OUT_S;
        float masterAlpha;
        if (t <= 0.25f) {
            masterAlpha = smoothstep(t / 0.25f);
        } else if (t >= fadeStart) {
            masterAlpha = 1.0f - smoothstep((t - fadeStart) / FADE_OUT_S);
        } else {
            masterAlpha = 1.0f;
        }

        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            postInvalidateOnAnimation();
            return;
        }

        float progress = clamp01(t / (TOTAL_DURATION_S - FADE_OUT_S * 0.5f));
        float cx = w * 0.5f;
        float cy = h * 0.5f - dpF(34f);

        // 1. Fundo Dark Cibernético
        bgPaint.setColor(Color.argb(Math.round(252f * masterAlpha), 7, 9, 8));
        canvas.drawRect(0f, 0f, w, h, bgPaint);

        // 2. Grade técnica sutil
        gridPaint.setColor(Color.argb(Math.round(20f * masterAlpha), 52, 211, 153));
        float step = dpF(36f);
        for (float x = 0f; x < w; x += step) {
            canvas.drawLine(x, 0f, x, h, gridPaint);
        }
        for (float y = 0f; y < h; y += step) {
            canvas.drawLine(0f, y, w, y, gridPaint);
        }

        // 3. Pulsos concêntricos de radar
        for (int ring = 0; ring < 3; ring++) {
            float raw = (t * 0.65f) + (ring * 0.33f);
            float phase = raw - (float) Math.floor(raw);
            float radius = dpF(40f + phase * 105f);
            int a = Math.round((1.0f - phase) * 95f * masterAlpha);
            ringPaint.setStrokeWidth(dpF(1.2f));
            ringPaint.setColor(Color.argb(a, 52, 211, 153));
            canvas.drawCircle(cx, cy, radius, ringPaint);
        }

        // 4. Arco externo giratório de lente óptica (225 graus)
        float outerR = dpF(50f);
        tmpArcRect.set(cx - outerR, cy - outerR, cx + outerR, cy + outerR);
        arcPaint.setStrokeWidth(dpF(3.2f));
        arcPaint.setColor(Color.argb(Math.round(235f * masterAlpha), 52, 211, 153));
        float startDeg = (t * 120f) % 360f;
        canvas.drawArc(tmpArcRect, startDeg, 225f, false, arcPaint);

        // 5. 6 segmentos internos contra-rotativos
        float innerR = dpF(37f);
        tmpArcRect.set(cx - innerR, cy - innerR, cx + innerR, cy + innerR);
        arcPaint.setStrokeWidth(dpF(2.0f));
        arcPaint.setColor(Color.argb(Math.round(190f * masterAlpha), 16, 185, 129));
        for (int seg = 0; seg < 6; seg++) {
            float deg = (-t * 82f) + seg * 60f;
            canvas.drawArc(tmpArcRect, deg, 26f, false, arcPaint);
        }

        // 6. Núcleo óptico pulsante
        float coreScale = smoothstep(clamp01(t / 0.55f));
        float pulse = 1.0f + 0.08f * (float) Math.sin(t * 5.0);
        coreFillPaint.setColor(Color.argb(Math.round(235f * masterAlpha), 18, 38, 31));
        canvas.drawCircle(cx, cy, dpF(21f) * coreScale, coreFillPaint);

        ringPaint.setStrokeWidth(dpF(1.6f));
        ringPaint.setColor(Color.argb(Math.round(220f * masterAlpha), 52, 211, 153));
        canvas.drawCircle(cx, cy, dpF(21f) * coreScale, ringPaint);

        coreFillPaint.setColor(Color.argb(Math.round(245f * masterAlpha), 52, 211, 153));
        canvas.drawCircle(cx, cy, dpF(8.5f) * coreScale * pulse, coreFillPaint);

        coreFillPaint.setColor(Color.argb(Math.round(220f * masterAlpha), 241, 253, 248));
        canvas.drawCircle(cx - dpF(2.5f), cy - dpF(2.5f), dpF(2.4f) * coreScale, coreFillPaint);

        // 7. Título "OPEN VISION" + linha laser
        float titleAlpha = smoothstep(clamp01((t - 0.16f) / 0.45f)) * masterAlpha;
        float titleY = cy + dpF(84f);
        titlePaint.setTextSize(spF(26f));
        titlePaint.setColor(Color.argb(Math.round(255f * titleAlpha), 241, 245, 243));
        canvas.drawText("OPEN VISION", cx, titleY, titlePaint);

        float barW = Math.min(w * 0.72f, dpF(260f));
        float laserY = titleY + dpF(14f);
        float laserT = smoothstep(clamp01(t / 1.05f));
        float halfLaser = (barW * 0.5f) * laserT;
        ringPaint.setStrokeWidth(dpF(2.0f));
        ringPaint.setColor(Color.argb(Math.round(225f * masterAlpha), 52, 211, 153));
        canvas.drawLine(cx - halfLaser, laserY, cx + halfLaser, laserY, ringPaint);

        // 8. Subtítulo + barra de progresso + status ao vivo
        float subAlpha = smoothstep(clamp01((t - 0.30f) / 0.45f)) * masterAlpha;
        subPaint.setTextSize(spF(10f));
        subPaint.setColor(Color.argb(Math.round(230f * subAlpha), 52, 211, 153));
        canvas.drawText("CFTV MOBILE · MOTOR RUST & P2P", cx, laserY + dpF(20f), subPaint);

        float progTop = laserY + dpF(36f);
        float progH = dpF(6f);
        tmpBarRect.set(cx - barW * 0.5f, progTop, cx + barW * 0.5f, progTop + progH);
        coreFillPaint.setColor(Color.argb(Math.round(230f * masterAlpha), 23, 27, 25));
        canvas.drawRoundRect(tmpBarRect, dpF(3f), dpF(3f), coreFillPaint);

        tmpBarRect.set(cx - barW * 0.5f, progTop, (cx - barW * 0.5f) + barW * progress, progTop + progH);
        coreFillPaint.setColor(Color.argb(Math.round(245f * masterAlpha), 52, 211, 153));
        canvas.drawRoundRect(tmpBarRect, dpF(3f), dpF(3f), coreFillPaint);

        String stageMsg;
        if (progress < 0.30f) {
            stageMsg = RustNativeCore.isLoaded()
                    ? "Inicializando Motor Nativo Rust + Hardware AVC..."
                    : "Inicializando Decodificador Hardware AVC...";
        } else if (progress < 0.62f) {
            stageMsg = "Preparando Gravador MP4 e Buffer de 10s...";
        } else if (dvrReady) {
            stageMsg = "DVR Conectado · Abrindo Câmeras...";
        } else if (!p2pCode.isEmpty()) {
            stageMsg = "Conectando Nuvem P2P (" + p2pCode + ")...";
        } else {
            stageMsg = "Pronto · Configure seu DVR";
        }

        stagePaint.setTextSize(spF(10.5f));
        stagePaint.setColor(Color.argb(Math.round(235f * subAlpha), 52, 211, 153));
        canvas.drawText(stageMsg, cx, progTop + dpF(22f), stagePaint);

        String hintText = "Toque na tela para entrar agora";
        hintPaint.setTextSize(spF(10.5f));
        float hintY = h - dpF(28f);
        float pillW = hintPaint.measureText(hintText) + dpF(28f);
        float pillH = dpF(26f);
        tmpBarRect.set(cx - pillW * 0.5f, hintY - pillH * 0.64f, cx + pillW * 0.5f, hintY + pillH * 0.36f);
        coreFillPaint.setColor(Color.argb(Math.round(210f * subAlpha), 17, 25, 22));
        canvas.drawRoundRect(tmpBarRect, dpF(9f), dpF(9f), coreFillPaint);
        ringPaint.setStrokeWidth(dpF(1f));
        ringPaint.setColor(Color.argb(Math.round(180f * subAlpha), 30, 44, 38));
        canvas.drawRoundRect(tmpBarRect, dpF(9f), dpF(9f), ringPaint);

        hintPaint.setColor(Color.argb(Math.round(220f * subAlpha), 150, 168, 160));
        canvas.drawText(hintText, cx, hintY, hintPaint);

        postInvalidateOnAnimation();
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static float smoothstep(float x) {
        float t = clamp01(x);
        return t * t * (3.0f - 2.0f * t);
    }

    private float dpF(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private float spF(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, getResources().getDisplayMetrics());
    }
}
