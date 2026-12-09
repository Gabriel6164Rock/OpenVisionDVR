package com.openvision.dvr;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Célula de câmera (Tile) Obsidian Tactical Optics:
 * - TextureView acelerada por Hardware com Matrix de Zoom por Pinça (1x..8x) + Pan por arraste
 * - Cantos 10dp, retícula óptica esmeralda no tile ativo e vinheta superior leve em degradê
 * - Badges vetoriais limpos (⚡HD / ⚡SD / HD / SD, ● REC tempo real, MOV, Telemetria)
 */
public final class CameraTileView extends FrameLayout implements TextureView.SurfaceTextureListener, DvrClient.TileStreamListener {

    public interface TileActionListener {
        void onTileSelected(int slotIndex);
        void onTileDoubleTapped(int slotIndex);
        void onTileLongPressed(int slotIndex);
        void onTileTogglePause(int slotIndex);
        void onTileToggleQuality(int slotIndex);
        void onTileZoomChanged(int slotIndex, float zoomFactor);
    }

    private final int slotIndex;
    private final DvrClient dvrClient;
    private final AppConfigManager configManager;
    private final TileActionListener actionListener;

    private final TextureView textureView;
    private final Matrix videoMatrix = new Matrix();
    private final ReticleOverlayView reticleOverlay;
    private final LinearLayout headerBar;
    private final TextView centerStatusView;
    private final View statusDotView;
    private final TextView titleTextView;
    private final TextView motionBadgeView;
    private final TextView recBadgeView;
    private final TextView qualityBadgeView;
    private final ImageView pauseBtnView;
    private final TextView telemetryPillView;
    private final TextView zoomResetPillView;

    private final GradientDrawable tileBorderDrawable;
    private final GradientDrawable statusDotDrawable;
    private final GradientDrawable qualityBadgeDrawable;
    private final GradientDrawable pauseBtnDrawable;

    private int channelIndex = -1;
    private int streamType = 1; // Efetivo: 0 = Main (HD), 1 = Sub (SD)
    private int configuredQualityMode = AppConfigManager.QUALITY_DYNAMIC_AUTO;
    private boolean paused = false;
    private boolean hibernated = false;
    private boolean prioritySlot = false;
    private boolean selected = false;
    private boolean compactMode = false;
    private boolean singleFocusMode = false;
    private boolean pipMinimalMode = false;
    private boolean preserveAspectRatio = true;
    private boolean showTelemetry = false;
    private boolean streamingLive = false;
    private boolean hasRenderedFrame = false;

    // Caches para evitar realocação em ticks de 500ms
    private int lastDotColor = 0;
    private int lastBadgeStream = -1;
    private boolean lastBadgeAuto = false;
    private Boolean lastPauseVisual = null;
    private int lastRecSecond = -1;

    // Video dimensions & Digital Zoom / Pan
    private int videoWidth = 1280;
    private int videoHeight = 720;
    private float zoomFactor = 1.0f;
    private float panX = 0f;
    private float panY = 0f;
    private float lastReportedZoom = 1.0f;

    // Motion & Telemetry state (Zero-GPU bitstream driven)
    private long motionUntilMs = 0L;
    private int lastTeleWidth = 0;
    private int lastTeleHeight = 0;
    private float lastTeleFps = 0f;
    private int lastTeleKbps = 0;
    private String lastTelemetryText = "";

    private Surface activeSurface;
    private DvrClient.StreamWorker currentWorker;

    // Touch Gesture Detectors
    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;
    private boolean isScalingOrPanning = false;
    private float lastTouchX = 0f;
    private float lastTouchY = 0f;
    private int activePointerId = MotionEvent.INVALID_POINTER_ID;

    /**
     * Cantoneiras ópticas esmeralda (7dp inset 3dp) visíveis quando o tile está selecionado.
     */
    private static final class ReticleOverlayView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float insetPx;
        private final float lenPx;
        private boolean active = false;

        ReticleOverlayView(Context ctx) {
            super(ctx);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(UiKit.EMERALD);
            paint.setStrokeWidth(UiKit.dpF(ctx, 2f));
            paint.setStrokeCap(Paint.Cap.SQUARE);
            this.insetPx = UiKit.dpF(ctx, 3f);
            this.lenPx = UiKit.dpF(ctx, 7f);
            setClickable(false);
            setFocusable(false);
        }

        void setActive(boolean show) {
            if (this.active != show) {
                this.active = show;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!active) return;
            float w = getWidth();
            float h = getHeight();
            float i = insetPx;
            float l = lenPx;
            if (w <= i * 2 + l || h <= i * 2 + l) return;

            // Top-Left
            canvas.drawLine(i, i, i + l, i, paint);
            canvas.drawLine(i, i, i, i + l, paint);
            // Top-Right
            canvas.drawLine(w - i - l, i, w - i, i, paint);
            canvas.drawLine(w - i, i, w - i, i + l, paint);
            // Bottom-Left
            canvas.drawLine(i, h - i, i + l, h - i, paint);
            canvas.drawLine(i, h - i - l, i, h - i, paint);
            // Bottom-Right
            canvas.drawLine(w - i - l, h - i, w - i, h - i, paint);
            canvas.drawLine(w - i, h - i - l, w - i, h - i, paint);
        }
    }

    public CameraTileView(Context context, int slotIndex, DvrClient dvrClient, AppConfigManager configManager, TileActionListener listener) {
        super(context);
        this.slotIndex = slotIndex;
        this.dvrClient = dvrClient;
        this.configManager = configManager;
        this.actionListener = listener;

        tileBorderDrawable = new GradientDrawable();
        tileBorderDrawable.setColor(UiKit.BG_OLED);
        tileBorderDrawable.setCornerRadius(dp(10));
        tileBorderDrawable.setStroke(dp(1), 0xFF18231F);
        setBackground(tileBorderDrawable);
        setClipChildren(true);
        setClipToPadding(true);
        setClipToOutline(true);

        // 1. Hardware Video TextureView
        textureView = new TextureView(context);
        textureView.setOpaque(true);
        textureView.setSurfaceTextureListener(this);
        LayoutParams texLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        texLp.setMargins(dp(1.5f), dp(1.5f), dp(1.5f), dp(1.5f));
        addView(textureView, texLp);

        // 2. Center Status Overlay (não consome cliques para permitir pinça/toque)
        centerStatusView = new TextView(context);
        centerStatusView.setGravity(Gravity.CENTER);
        centerStatusView.setTextColor(UiKit.MUTED);
        centerStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        centerStatusView.setPadding(dp(10), dp(10), dp(10), dp(10));
        centerStatusView.setBackgroundColor(0xD0050706);
        centerStatusView.setClickable(false);
        LayoutParams centerLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        centerLp.setMargins(dp(1.5f), dp(1.5f), dp(1.5f), dp(1.5f));
        addView(centerStatusView, centerLp);

        // 3. Top Header Overlay Bar (degradê leve em vez de faixa opaca pesada)
        headerBar = new LinearLayout(context);
        headerBar.setOrientation(LinearLayout.HORIZONTAL);
        headerBar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable headerGrad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xE0040706, 0x6B040706, 0x00040706});
        headerBar.setBackground(headerGrad);
        headerBar.setPadding(dp(9), dp(7), dp(8), dp(12));

        statusDotView = new View(context);
        statusDotDrawable = new GradientDrawable();
        statusDotDrawable.setShape(GradientDrawable.OVAL);
        statusDotDrawable.setColor(UiKit.AMBER);
        statusDotView.setBackground(statusDotDrawable);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dotLp.rightMargin = dp(5);
        headerBar.addView(statusDotView, dotLp);

        titleTextView = new TextView(context);
        titleTextView.setTextColor(UiKit.INK);
        titleTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        titleTextView.setTypeface(Typeface.DEFAULT_BOLD);
        titleTextView.setSingleLine(true);
        titleTextView.setEllipsize(TextUtils.TruncateAt.END);
        titleTextView.setShadowLayer(2f, 0f, 1f, 0xCC000000);
        headerBar.addView(titleTextView, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        // Motion Pill (MOV)
        motionBadgeView = new TextView(context);
        motionBadgeView.setText("MOV");
        motionBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        motionBadgeView.setTypeface(Typeface.DEFAULT_BOLD);
        motionBadgeView.setTextColor(UiKit.AMBER_TEXT);
        motionBadgeView.setPadding(dp(5), dp(1.5f), dp(5), dp(1.5f));
        motionBadgeView.setBackground(UiKit.roundRect(UiKit.AMBER_BG, UiKit.AMBER, dp(1), dp(5)));
        motionBadgeView.setVisibility(View.GONE);
        LinearLayout.LayoutParams movLp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        movLp.leftMargin = dp(3);
        headerBar.addView(motionBadgeView, movLp);

        // Recording Pill (● 00:05 / ● REC 00:05)
        recBadgeView = new TextView(context);
        recBadgeView.setText("● REC");
        recBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        recBadgeView.setTypeface(Typeface.DEFAULT_BOLD);
        recBadgeView.setTextColor(UiKit.RED_TEXT);
        recBadgeView.setPadding(dp(5), dp(1.5f), dp(5), dp(1.5f));
        recBadgeView.setBackground(UiKit.roundRect(UiKit.RED_BG, UiKit.RED, dp(1), dp(5)));
        recBadgeView.setVisibility(View.GONE);
        LinearLayout.LayoutParams recLp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        recLp.leftMargin = dp(3);
        headerBar.addView(recBadgeView, recLp);

        // Quality Badge (⚡HD / ⚡SD / HD / SD)
        qualityBadgeView = new TextView(context);
        qualityBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f);
        qualityBadgeView.setTypeface(Typeface.DEFAULT_BOLD);
        qualityBadgeView.setGravity(Gravity.CENTER_VERTICAL);
        qualityBadgeView.setCompoundDrawablePadding(dp(2));
        qualityBadgeView.setPadding(dp(5), dp(1.5f), dp(5), dp(1.5f));
        qualityBadgeDrawable = new GradientDrawable();
        qualityBadgeDrawable.setCornerRadius(dp(5));
        qualityBadgeView.setBackground(qualityBadgeDrawable);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        qLp.leftMargin = dp(3);
        qLp.rightMargin = dp(4);
        qualityBadgeView.setOnClickListener(v -> {
            if (actionListener != null) {
                actionListener.onTileSelected(this.slotIndex);
                actionListener.onTileToggleQuality(this.slotIndex);
            }
        });
        headerBar.addView(qualityBadgeView, qLp);

        // Individual Pause/Activate Vector Button
        pauseBtnView = new ImageView(context);
        pauseBtnView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        pauseBtnView.setPadding(dp(4), dp(4), dp(4), dp(4));
        pauseBtnDrawable = new GradientDrawable();
        pauseBtnDrawable.setCornerRadius(dp(5));
        pauseBtnView.setBackground(pauseBtnDrawable);
        pauseBtnView.setOnClickListener(v -> {
            if (actionListener != null) {
                actionListener.onTileSelected(this.slotIndex);
                actionListener.onTileTogglePause(this.slotIndex);
            }
        });
        LinearLayout.LayoutParams pauseLp = new LinearLayout.LayoutParams(dp(20), dp(20));
        headerBar.addView(pauseBtnView, pauseLp);

        LayoutParams headerLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP);
        addView(headerBar, headerLp);

        // 4. Bottom-Left Telemetry Pill (opcional via toggle HUD)
        telemetryPillView = new TextView(context);
        telemetryPillView.setTextColor(0xFFA7F3D0);
        telemetryPillView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        telemetryPillView.setTypeface(Typeface.MONOSPACE);
        telemetryPillView.setSingleLine(true);
        telemetryPillView.setEllipsize(TextUtils.TruncateAt.END);
        telemetryPillView.setPadding(dp(5), dp(2), dp(5), dp(2));
        telemetryPillView.setBackground(UiKit.roundRect(0xCC060908, 0x3D34D399, dp(1), dp(5)));
        telemetryPillView.setVisibility(View.GONE);
        LayoutParams teleLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
        teleLp.setMargins(dp(7), 0, dp(72), dp(7));
        addView(telemetryPillView, teleLp);

        // 5. Bottom-Right Pinch-Zoom Reset Pill (ic_zoom + 2.4× + ic_close)
        zoomResetPillView = new TextView(context);
        zoomResetPillView.setTextColor(UiKit.INK);
        zoomResetPillView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        zoomResetPillView.setTypeface(Typeface.DEFAULT_BOLD);
        zoomResetPillView.setGravity(Gravity.CENTER_VERTICAL);
        zoomResetPillView.setCompoundDrawablePadding(dp(4));
        zoomResetPillView.setPadding(dp(7), dp(3), dp(7), dp(3));
        zoomResetPillView.setBackground(UiKit.roundRect(0xEB0D1C17, UiKit.EMERALD, dp(1), dp(999)));
        Drawable zoomL = UiKit.tintedDrawable(context, R.drawable.ic_zoom, UiKit.INK, dp(11));
        Drawable zoomR = UiKit.tintedDrawable(context, R.drawable.ic_close, UiKit.INK, dp(10));
        zoomResetPillView.setCompoundDrawables(zoomL, null, zoomR, null);
        zoomResetPillView.setVisibility(View.GONE);
        zoomResetPillView.setOnClickListener(v -> resetZoom());
        LayoutParams zLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        zLp.setMargins(dp(6), 0, dp(7), dp(7));
        addView(zoomResetPillView, zLp);

        // 6. Optical Corner Reticle Overlay
        reticleOverlay = new ReticleOverlayView(context);
        addView(reticleOverlay, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // 7. Detectors de Gestos (Pinça Zoom + Pan + Toque + Duplo Toque + Toque Longo)
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector detector) {
                isScalingOrPanning = true;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (actionListener != null) {
                    actionListener.onTileSelected(CameraTileView.this.slotIndex);
                }
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float prevZoom = zoomFactor;
                float nextZoom = zoomFactor * detector.getScaleFactor();
                zoomFactor = Math.max(1.0f, Math.min(8.0f, nextZoom));
                if (zoomFactor <= 1.02f) {
                    zoomFactor = 1.0f;
                    panX = 0f;
                    panY = 0f;
                }
                applyTextureTransform();
                updateZoomPill();
                refreshFormattedTelemetry();
                maybeNotifyZoomThreshold(prevZoom);
                return true;
            }
        });

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (actionListener != null) {
                    actionListener.onTileSelected(CameraTileView.this.slotIndex);
                }
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (actionListener != null) {
                    actionListener.onTileSelected(CameraTileView.this.slotIndex);
                    actionListener.onTileDoubleTapped(CameraTileView.this.slotIndex);
                }
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                if (!isScalingOrPanning && actionListener != null) {
                    actionListener.onTileSelected(CameraTileView.this.slotIndex);
                    actionListener.onTileLongPressed(CameraTileView.this.slotIndex);
                }
            }
        });

        setClickable(true);
        updateUiDecorations();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        scaleDetector.onTouchEvent(ev);
        gestureDetector.onTouchEvent(ev);

        final int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                activePointerId = ev.getPointerId(0);
                lastTouchX = ev.getX();
                lastTouchY = ev.getY();
                isScalingOrPanning = false;
                if (zoomFactor > 1.03f && getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                break;
            }
            case MotionEvent.ACTION_POINTER_DOWN: {
                isScalingOrPanning = true;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                if (scaleDetector.isInProgress() || ev.getPointerCount() > 1) {
                    isScalingOrPanning = true;
                    break;
                }
                int ptrIdx = ev.findPointerIndex(activePointerId);
                if (ptrIdx >= 0 && zoomFactor > 1.03f) {
                    float x = ev.getX(ptrIdx);
                    float y = ev.getY(ptrIdx);
                    float dx = x - lastTouchX;
                    float dy = y - lastTouchY;
                    if (Math.abs(dx) > 2f || Math.abs(dy) > 2f) {
                        isScalingOrPanning = true;
                        panX += dx;
                        panY += dy;
                        applyTextureTransform();
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(true);
                        }
                    }
                    lastTouchX = x;
                    lastTouchY = y;
                }
                break;
            }
            case MotionEvent.ACTION_POINTER_UP: {
                int pointerIndex = ev.getActionIndex();
                int pointerId = ev.getPointerId(pointerIndex);
                if (pointerId == activePointerId) {
                    int newIdx = (pointerIndex == 0) ? 1 : 0;
                    if (newIdx < ev.getPointerCount()) {
                        lastTouchX = ev.getX(newIdx);
                        lastTouchY = ev.getY(newIdx);
                        activePointerId = ev.getPointerId(newIdx);
                    }
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                isScalingOrPanning = false;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                break;
            }
        }
        return true;
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (changed) {
            applyTextureTransform();
        }
    }

    public int getSlotIndex() { return slotIndex; }
    public int getChannelIndex() { return channelIndex; }
    public int getStreamType() { return streamType; }
    public boolean isPaused() { return paused; }
    public float getZoomFactor() { return zoomFactor; }

    public void resetZoom() {
        float prev = zoomFactor;
        zoomFactor = 1.0f;
        panX = 0f;
        panY = 0f;
        applyTextureTransform();
        updateZoomPill();
        refreshFormattedTelemetry();
        maybeNotifyZoomThreshold(prev);
    }

    private void maybeNotifyZoomThreshold(float prevZoom) {
        boolean wasZoomedHd = prevZoom >= 1.5f;
        boolean nowZoomedHd = zoomFactor >= 1.5f;
        if (wasZoomedHd != nowZoomedHd || Math.abs(zoomFactor - lastReportedZoom) >= 0.25f) {
            lastReportedZoom = zoomFactor;
            if (actionListener != null) {
                actionListener.onTileZoomChanged(slotIndex, zoomFactor);
            }
        }
    }

    public void setCompactMode(boolean compact) {
        if (this.compactMode != compact) {
            this.compactMode = compact;
            updateUiDecorations();
        }
    }

    public void setSingleFocusMode(boolean singleFocus) {
        if (this.singleFocusMode != singleFocus) {
            this.singleFocusMode = singleFocus;
            lastRecSecond = -1;
            updateRecBadge();
            refreshFormattedTelemetry();
        }
    }

    public void setPipMinimalMode(boolean pip) {
        if (this.pipMinimalMode != pip) {
            this.pipMinimalMode = pip;
            LayoutParams texLp = (LayoutParams) textureView.getLayoutParams();
            int margin = pip ? 0 : dp(1.5f);
            texLp.setMargins(margin, margin, margin, margin);
            textureView.setLayoutParams(texLp);
            updateUiDecorations();
        }
    }

    public void setPreserveAspectRatio(boolean preserve) {
        if (this.preserveAspectRatio != preserve) {
            this.preserveAspectRatio = preserve;
            applyTextureTransform();
        }
    }

    public void setShowTelemetry(boolean show) {
        if (this.showTelemetry != show) {
            this.showTelemetry = show;
            updateTelemetryVisibility();
        }
    }

    public void setSelectedTile(boolean sel) {
        if (this.selected != sel) {
            this.selected = sel;
            updateBorder();
        }
    }

    public void bindChannel(int newChannelIndex, int effectiveStreamType, int qualityMode, boolean newPaused, boolean visibleInGrid, boolean isPriority) {
        boolean channelChanged = (this.channelIndex != newChannelIndex);
        boolean activeChanged = channelChanged
                || (this.streamType != effectiveStreamType)
                || (this.paused != newPaused)
                || (this.hibernated != !visibleInGrid);

        this.channelIndex = newChannelIndex;
        this.streamType = effectiveStreamType;
        this.configuredQualityMode = qualityMode;
        this.paused = newPaused;
        this.hibernated = !visibleInGrid;
        this.prioritySlot = isPriority;

        if (channelChanged) {
            resetZoomQuietly();
            hasRenderedFrame = false;
            motionUntilMs = 0L;
            lastTelemetryText = "";
            lastTeleWidth = 0;
        }

        if (!visibleInGrid || newPaused) {
            stopStreamInternal();
            streamingLive = false;
            hasRenderedFrame = false;
            updateUiDecorations();
            return;
        }

        if (activeChanged) {
            stopStreamInternal();
            streamingLive = false;
            updateUiDecorations();
            startStreamIfReady();
        } else {
            updateUiDecorations();
            if (currentWorker == null) {
                startStreamIfReady();
            }
        }
    }

    private void resetZoomQuietly() {
        zoomFactor = 1.0f;
        panX = 0f;
        panY = 0f;
        lastReportedZoom = 1.0f;
        applyTextureTransform();
        updateZoomPill();
    }

    public void restartStream() {
        stopStreamInternal();
        streamingLive = false;
        updateUiDecorations();
        startStreamIfReady();
    }

    public void stopStream() {
        stopStreamInternal();
        streamingLive = false;
        hasRenderedFrame = false;
        motionUntilMs = 0L;
        lastRecSecond = -1;
        updateRecBadge();
    }

    private void startStreamIfReady() {
        if (paused || hibernated || channelIndex < 0 || getVisibility() != View.VISIBLE) {
            stopStreamInternal();
            return;
        }
        if (activeSurface == null || !activeSurface.isValid()) {
            SurfaceTexture st = textureView.getSurfaceTexture();
            if (st != null) {
                activeSurface = new Surface(st);
            }
        }
        if (activeSurface != null && activeSurface.isValid() && currentWorker == null) {
            currentWorker = dvrClient.startChannelStream(channelIndex, streamType, prioritySlot, activeSurface, this);
        }
    }

    private void stopStreamInternal() {
        if (currentWorker != null) {
            currentWorker.stop();
            currentWorker = null;
        }
    }

    public boolean isRecordingMp4() {
        DvrClient.StreamWorker w = currentWorker;
        return w != null && w.isRecordingMp4();
    }

    public int getRecordingElapsedSecondsIfRecording() {
        DvrClient.StreamWorker w = currentWorker;
        return (w != null && w.isRecordingMp4()) ? w.getRecordingElapsedSeconds() : -1;
    }

    public boolean startMp4Recording() {
        DvrClient.StreamWorker w = currentWorker;
        if (w == null || channelIndex < 0) {
            return false;
        }
        boolean ok = w.startMp4Recording(channelIndex);
        lastRecSecond = -1;
        updateRecBadge();
        return ok;
    }

    public void stopMp4RecordingAsync(DvrClient.RecordingResultListener cb) {
        DvrClient.StreamWorker w = currentWorker;
        if (w != null) {
            w.stopMp4RecordingAsync(cb);
        } else if (cb != null) {
            cb.onRecordingSaved(null, "", 0, "Câmera offline no momento");
        }
        lastRecSecond = -1;
        updateRecBadge();
    }

    public void updateRecordingTick() {
        updateRecBadge();
    }

    public Bitmap captureSnapshotBitmap() {
        if (!streamingLive || textureView == null || !textureView.isAvailable()) {
            return null;
        }
        return textureView.getBitmap();
    }

    /**
     * Atualiza visibilidade do badge de movimento (O(1), Zero-GPU na UI thread).
     */
    public void updateMotionBadgeTick(boolean enabled) {
        if (!enabled || hibernated || paused || !streamingLive || pipMinimalMode) {
            if (motionBadgeView.getVisibility() == View.VISIBLE) {
                motionBadgeView.setVisibility(View.GONE);
            }
            return;
        }
        boolean showMov = SystemClock.uptimeMillis() < motionUntilMs;
        int wantVis = showMov ? View.VISIBLE : View.GONE;
        if (motionBadgeView.getVisibility() != wantVis) {
            motionBadgeView.setVisibility(wantVis);
        }
    }

    private void applyTextureTransform() {
        if (textureView == null) return;
        float viewW = textureView.getWidth();
        float viewH = textureView.getHeight();
        if (viewW <= 1f || viewH <= 1f) return;

        float vidW = (videoWidth > 0) ? videoWidth : 1280f;
        float vidH = (videoHeight > 0) ? videoHeight : 720f;
        float viewAspect = viewW / viewH;
        float vidAspect = vidW / vidH;

        float baseSx = 1.0f;
        float baseSy = 1.0f;
        if (preserveAspectRatio) {
            if (vidAspect > viewAspect) {
                baseSy = viewAspect / vidAspect;
            } else {
                baseSx = vidAspect / viewAspect;
            }
        }

        float sx = baseSx * zoomFactor;
        float sy = baseSy * zoomFactor;
        float renderedW = viewW * sx;
        float renderedH = viewH * sy;
        float maxPanX = Math.max(0f, (renderedW - viewW) * 0.5f);
        float maxPanY = Math.max(0f, (renderedH - viewH) * 0.5f);

        panX = Math.max(-maxPanX, Math.min(maxPanX, panX));
        panY = Math.max(-maxPanY, Math.min(maxPanY, panY));

        videoMatrix.reset();
        videoMatrix.setScale(sx, sy, viewW * 0.5f, viewH * 0.5f);
        videoMatrix.postTranslate(panX, panY);
        textureView.setTransform(videoMatrix);
    }

    private void updateZoomPill() {
        if (pipMinimalMode || zoomFactor <= 1.04f) {
            zoomResetPillView.setVisibility(View.GONE);
        } else {
            zoomResetPillView.setText(String.format(Locale.US, "%.1f×", zoomFactor));
            zoomResetPillView.setVisibility(View.VISIBLE);
        }
    }

    private void updateRecBadge() {
        if (pipMinimalMode) {
            if (recBadgeView.getVisibility() != View.GONE) {
                recBadgeView.setVisibility(View.GONE);
            }
            return;
        }
        DvrClient.StreamWorker w = currentWorker;
        if (w != null && w.isRecordingMp4()) {
            int sec = w.getRecordingElapsedSeconds();
            if (sec != lastRecSecond || recBadgeView.getVisibility() != View.VISIBLE) {
                lastRecSecond = sec;
                int mm = sec / 60;
                int ss = sec % 60;
                String text = (!compactMode && singleFocusMode)
                        ? String.format(Locale.US, "● REC %02d:%02d", mm, ss)
                        : (compactMode ? "● REC" : String.format(Locale.US, "● %02d:%02d", mm, ss));
                recBadgeView.setText(text);
                recBadgeView.setVisibility(View.VISIBLE);
            }
        } else if (recBadgeView.getVisibility() != View.GONE) {
            lastRecSecond = -1;
            recBadgeView.setVisibility(View.GONE);
        }
    }

    private void updateTelemetryVisibility() {
        if (!pipMinimalMode && showTelemetry && !compactMode && streamingLive && !lastTelemetryText.isEmpty()) {
            telemetryPillView.setText(lastTelemetryText);
            if (telemetryPillView.getVisibility() != View.VISIBLE) {
                telemetryPillView.setVisibility(View.VISIBLE);
            }
        } else if (telemetryPillView.getVisibility() != View.GONE) {
            telemetryPillView.setVisibility(View.GONE);
        }
    }

    private void refreshFormattedTelemetry() {
        if (lastTeleWidth <= 0 || lastTeleHeight <= 0) return;
        String rateStr = lastTeleKbps >= 1000
                ? String.format(Locale.US, "%.1fM", lastTeleKbps / 1000f)
                : (lastTeleKbps + "k");
        if (zoomFactor > 1.04f && !singleFocusMode) {
            lastTelemetryText = String.format(Locale.US, "%dp · %.0ffps", lastTeleHeight, lastTeleFps);
        } else {
            lastTelemetryText = String.format(Locale.US, "%dp · %.0ffps · %s", lastTeleHeight, lastTeleFps, rateStr);
        }
        updateTelemetryVisibility();
    }

    private void setDotColor(int color) {
        if (lastDotColor != color) {
            lastDotColor = color;
            statusDotDrawable.setColor(color);
        }
    }

    private void updateBorder() {
        if (pipMinimalMode) {
            tileBorderDrawable.setStroke(0, 0x00000000);
            tileBorderDrawable.setCornerRadius(0f);
            reticleOverlay.setActive(false);
        } else if (selected) {
            tileBorderDrawable.setCornerRadius(dp(10));
            tileBorderDrawable.setStroke(dp(1.5f), UiKit.EMERALD);
            reticleOverlay.setActive(true);
        } else {
            tileBorderDrawable.setCornerRadius(dp(10));
            tileBorderDrawable.setStroke(dp(1), 0xFF18231F);
            reticleOverlay.setActive(false);
        }
    }

    public void refreshChannelTitleAndBadges() {
        updateUiDecorations();
    }

    private void updateUiDecorations() {
        updateBorder();
        updateZoomPill();
        updateRecBadge();
        updateTelemetryVisibility();

        if (pipMinimalMode) {
            headerBar.setVisibility(View.GONE);
            motionBadgeView.setVisibility(View.GONE);
            centerStatusView.setVisibility(paused ? View.VISIBLE : (streamingLive ? View.GONE : View.VISIBLE));
            return;
        }

        headerBar.setVisibility(View.VISIBLE);

        String chTitle = (channelIndex < 0)
                ? "Sem Câmera"
                : configManager.getChannelDisplayName(channelIndex, true);
        titleTextView.setText(chTitle);
        titleTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, compactMode ? 9.5f : 11f);

        boolean isAuto = (configuredQualityMode == AppConfigManager.QUALITY_DYNAMIC_AUTO);
        if (lastBadgeStream != streamType || lastBadgeAuto != isAuto) {
            lastBadgeStream = streamType;
            lastBadgeAuto = isAuto;
            if (streamType == 0) {
                qualityBadgeView.setText("HD");
                qualityBadgeView.setTextColor(UiKit.HD_TEXT);
                qualityBadgeDrawable.setColor(UiKit.HD_BG);
                qualityBadgeDrawable.setStroke(dp(1), 0x8C60A5FA);
                Drawable bolt = isAuto ? UiKit.tintedDrawable(getContext(), R.drawable.ic_bolt, UiKit.HD_TEXT, dp(10)) : null;
                qualityBadgeView.setCompoundDrawables(bolt, null, null, null);
            } else {
                qualityBadgeView.setText("SD");
                qualityBadgeView.setTextColor(UiKit.SD_TEXT);
                qualityBadgeDrawable.setColor(UiKit.SD_BG);
                qualityBadgeDrawable.setStroke(dp(1), 0x8034D399);
                Drawable bolt = isAuto ? UiKit.tintedDrawable(getContext(), R.drawable.ic_bolt, UiKit.SD_TEXT, dp(10)) : null;
                qualityBadgeView.setCompoundDrawables(bolt, null, null, null);
            }
        }

        if (lastPauseVisual == null || lastPauseVisual != paused) {
            lastPauseVisual = paused;
            if (paused) {
                pauseBtnView.setImageDrawable(UiKit.tintedDrawable(getContext(), R.drawable.ic_play, UiKit.EMERALD, dp(11)));
                pauseBtnDrawable.setColor(0x33065F46);
                pauseBtnDrawable.setStroke(dp(1), UiKit.EMERALD);
            } else {
                pauseBtnView.setImageDrawable(UiKit.tintedDrawable(getContext(), R.drawable.ic_pause, UiKit.INK, dp(11)));
                pauseBtnDrawable.setColor(0x88111916);
                pauseBtnDrawable.setStroke(dp(1), UiKit.HAIRLINE);
            }
        }

        if (paused) {
            setDotColor(UiKit.MUTED);
            centerStatusView.setVisibility(View.VISIBLE);
            centerStatusView.setText(chTitle + "\nCâmera pausada");
        } else if (streamingLive) {
            setDotColor(UiKit.EMERALD);
            centerStatusView.setVisibility(View.GONE);
        } else if (hasRenderedFrame) {
            setDotColor(UiKit.AMBER);
            centerStatusView.setVisibility(View.GONE);
        } else {
            setDotColor(UiKit.AMBER);
            centerStatusView.setVisibility(View.VISIBLE);
            centerStatusView.setText(dvrClient.isConfigured() ? (chTitle + "\nConectando ao DVR...") : (chTitle + "\nToque em ⚙ para configurar DVR"));
        }
    }

    @Override
    public void onStreamConnecting() {
        if (!paused && !streamingLive) {
            setDotColor(UiKit.AMBER);
            if (!hasRenderedFrame) {
                String chTitle = (channelIndex < 0)
                        ? "Canal"
                        : configManager.getChannelDisplayName(channelIndex, true);
                centerStatusView.setVisibility(View.VISIBLE);
                centerStatusView.setText(dvrClient.isConfigured() ? (chTitle + "\nConectando ao DVR...") : (chTitle + "\nToque em ⚙ para configurar DVR"));
            } else {
                centerStatusView.setVisibility(View.GONE);
            }
        }
    }

    @Override
    public void onFirstFrameDecoded(int width, int height) {
        if (width > 0 && height > 0) {
            this.videoWidth = width;
            this.videoHeight = height;
            applyTextureTransform();
        }
        if (!paused) {
            streamingLive = true;
            hasRenderedFrame = true;
            setDotColor(UiKit.EMERALD);
            centerStatusView.setVisibility(View.GONE);
            updateTelemetryVisibility();
        }
    }

    @Override
    public void onStreamTelemetry(int width, int height, float fps, int kbps, boolean viaP2p) {
        if (width > 0 && height > 0 && (width != this.videoWidth || height != this.videoHeight)) {
            this.videoWidth = width;
            this.videoHeight = height;
            applyTextureTransform();
        }
        this.lastTeleWidth = width;
        this.lastTeleHeight = height;
        this.lastTeleFps = fps;
        this.lastTeleKbps = kbps;
        refreshFormattedTelemetry();
        updateRecBadge();
    }

    @Override
    public void onStreamMotionDetected() {
        if (!paused && streamingLive && configManager.isMotionDetectionEnabled()) {
            motionUntilMs = SystemClock.uptimeMillis() + 2800L;
            if (!pipMinimalMode && motionBadgeView.getVisibility() != View.VISIBLE) {
                motionBadgeView.setVisibility(View.VISIBLE);
            }
        }
    }

    @Override
    public void onStreamError(String message) {
        if (!paused) {
            streamingLive = false;
            setDotColor(hasRenderedFrame ? UiKit.AMBER : UiKit.RED);
            if (!hasRenderedFrame) {
                String chTitle = (channelIndex < 0)
                        ? "Canal"
                        : configManager.getChannelDisplayName(channelIndex, true);
                centerStatusView.setVisibility(View.VISIBLE);
                centerStatusView.setText(chTitle + "\n" + message);
            } else {
                centerStatusView.setVisibility(View.GONE);
            }
            updateTelemetryVisibility();
            updateRecBadge();
        }
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
        releaseSurfaceQuietly();
        activeSurface = new Surface(surface);
        applyTextureTransform();
        startStreamIfReady();
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
        applyTextureTransform();
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        stopStreamInternal();
        releaseSurfaceQuietly();
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture surface) {}

    private void releaseSurfaceQuietly() {
        if (activeSurface != null) {
            try {
                activeSurface.release();
            } catch (Exception ignored) {}
            activeSurface = null;
        }
    }

    private int dp(float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }
}
