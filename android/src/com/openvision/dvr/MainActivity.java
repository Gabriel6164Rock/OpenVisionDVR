package com.openvision.dvr;

import android.app.Activity;
import android.app.Dialog;
import android.app.PictureInPictureParams;
import android.content.ContentValues;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Rational;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * OpenVision DVR — Cliente Mobile Nativo (Raysharp / E.C.D Mobile + Motor Rust JNI).
 * Suporta Nuvem P2P + Multi-DVR, Qualidade Dinâmica Auto + SD/HD, Pinça 1x..8x,
 * Gravação .MP4 Direct Stream Copy (-10s pré-evento), PiP, Ronda, Mosaicos Salvos e Galeria.
 */
public class MainActivity extends Activity implements CameraTileView.TileActionListener, DvrClient.StatusListener {

    private static final int TOTAL_CHANNELS = AppConfigManager.TOTAL_CHANNELS;
    private static final long FULLSCREEN_HUD_TIMEOUT_MS = 15000L;
    private static final long PERIODIC_TICK_MS = 500L;

    private AppConfigManager configManager;
    private DvrClient dvrClient;
    private final CameraTileView[] tiles = new CameraTileView[TOTAL_CHANNELS];
    private final boolean[] channelPaused = new boolean[TOTAL_CHANNELS];

    private int selectedSlot = 0;
    private int singleZoomSlot = -1;
    private boolean cameraListExpanded = false; // usado no painel lateral em paisagem
    private boolean fullscreenMode = false;
    private boolean inPipMode = false;
    private boolean activityStopped = false;
    private boolean lastKnownConnected = false;
    private String lastKnownStatusText = "";

    // Ronda automática
    private boolean tourRunning = false;
    private int[] preTourSlotsBackup = null;
    private int tourSingleChannelCursor = 0;
    private int tourGridPageOffset = 0;

    // Safe area insets (Status Bar, Navigation Bar, Cutout)
    private int safeTopInset = 0;
    private int safeBottomInset = 0;
    private int safeLeftInset = 0;
    private int safeRightInset = 0;

    // UI Containers
    private FrameLayout rootFrame;
    private LinearLayout mainVertical;
    private LinearLayout topBarContainer;
    private LinearLayout workspaceContainer;
    private LinearLayout gridRowsContainer;
    private LinearLayout cameraListPanel;
    private HorizontalScrollView savedMosaicsScroll;
    private LinearLayout savedMosaicsRow;
    private ScrollView cameraListScroll;
    private LinearLayout cameraListItemsContainer;
    private ImageView landscapeListCloseBtn;
    private LinearLayout landscapeListTogglePill;
    private View dvrStatusDot;
    private GradientDrawable dvrStatusDotDrawable;
    private TextView dvrStatusBadge;
    private LinearLayout bottomBarContainer;
    private SplashOverlayView splashOverlayView;

    // Share Quick Banner
    private LinearLayout shareQuickBanner;
    private TextView shareBannerText;
    private Uri lastCapturedUri;
    private String lastCapturedMime;

    // Layout mode buttons: 1, 4, 6, 1+5 (15), 9, 16
    private final int[] layoutModes = new int[]{
            AppConfigManager.LAYOUT_1,
            AppConfigManager.LAYOUT_4,
            AppConfigManager.LAYOUT_6,
            AppConfigManager.LAYOUT_1_PLUS_5,
            AppConfigManager.LAYOUT_9,
            AppConfigManager.LAYOUT_16
    };
    private final String[] layoutShortLabels = new String[]{
            "1", "4", "6", "1+5", "9", "16"
    };
    private final TextView[] layoutButtons = new TextView[6];

    // Top & Bottom interactive controls
    private ImageView btnTourIcon;
    private LinearLayout btnTourPill;
    private LinearLayout btnTelemetryPill;
    private TextView selectedInfoLabel;

    // Portrait Context Strip + Dock
    private LinearLayout btnPauseSinglePill;
    private LinearLayout btnQualitySinglePill;
    private TextView btnQualityAllPill;

    // Landscape-only controls
    private LinearLayout btnPauseAllPill;
    private LinearLayout btnRecordMp4Landscape;

    // Portrait Focal MP4 Record Trigger + Cache
    private LinearLayout recTriggerContainer;
    private FrameLayout recTriggerRing;
    private View recTriggerInner;
    private TextView recTriggerLabel;
    private Boolean lastRecVisualActive = null;
    private int lastRecVisualSec = -1;

    // Camera list row references (Landscape side panel)
    private final View[] listRowViews = new View[TOTAL_CHANNELS];
    private final View[] listRowDots = new View[TOTAL_CHANNELS];
    private final GradientDrawable[] listRowDotDrawables = new GradientDrawable[TOTAL_CHANNELS];
    private final TextView[] listRowTitles = new TextView[TOTAL_CHANNELS];
    private final TextView[] listRowBadges = new TextView[TOTAL_CHANNELS];
    private final ImageView[] listRowPauseBtns = new ImageView[TOTAL_CHANNELS];

    // Bottom sheet ativo da Lista de Câmeras (Portrait) para atualização ao vivo
    private Dialog activeCameraListDialog;
    private LinearLayout sheetSavedMosaicsRow;
    private HorizontalScrollView sheetSavedMosaicsScroll;
    private final View[] sheetRowViews = new View[TOTAL_CHANNELS];
    private final View[] sheetRowDots = new View[TOTAL_CHANNELS];
    private final GradientDrawable[] sheetRowDotDrawables = new GradientDrawable[TOTAL_CHANNELS];
    private final TextView[] sheetRowTitles = new TextView[TOTAL_CHANNELS];
    private final TextView[] sheetRowBadges = new TextView[TOTAL_CHANNELS];
    private final ImageView[] sheetRowPauseBtns = new ImageView[TOTAL_CHANNELS];

    // Fullscreen Floating HUD (Bottom-Right, Semi-Translucent, 15s Auto-Hide)
    private LinearLayout floatingHudContainer;
    private TextView floatingQualSdBtn;
    private TextView floatingQualHdBtn;
    private LinearLayout floatingQualAutoBtn;
    private LinearLayout floatingExitFullscreenBtn;

    private final Handler hudTimerHandler = new Handler(Looper.getMainLooper());
    private final Runnable hideFloatingHudRunnable = new Runnable() {
        @Override
        public void run() {
            if (fullscreenMode && !inPipMode && floatingHudContainer != null && floatingHudContainer.getVisibility() == View.VISIBLE) {
                floatingHudContainer.animate()
                        .alpha(0f)
                        .setDuration(220L)
                        .withEndAction(() -> {
                            if (fullscreenMode && floatingHudContainer != null) {
                                floatingHudContainer.setVisibility(View.GONE);
                            }
                        })
                        .start();
            }
        }
    };

    private final Runnable hideShareBannerRunnable = () -> {
        if (shareQuickBanner != null) {
            shareQuickBanner.setVisibility(View.GONE);
        }
    };

    private final Handler tourHandler = new Handler(Looper.getMainLooper());
    private final Runnable tourTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!tourRunning) return;
            advanceTourStep();
            tourHandler.postDelayed(this, configManager.getTourIntervalSec() * 1000L);
        }
    };

    private final Handler periodicHandler = new Handler(Looper.getMainLooper());
    private final Runnable periodicTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!activityStopped) {
                boolean motionOn = configManager.isMotionDetectionEnabled() && !inPipMode;
                int visibleLimit = (inPipMode || singleZoomSlot >= 0)
                        ? 1
                        : AppConfigManager.getVisibleSlotCountForLayout(configManager.getLayoutMode());
                for (int i = 0; i < TOTAL_CHANNELS; i++) {
                    boolean vis = (inPipMode || singleZoomSlot >= 0)
                            ? (i == getActiveSingleSlot())
                            : (i < visibleLimit);
                    if (vis) {
                        tiles[i].updateRecordingTick();
                        tiles[i].updateMotionBadgeTick(motionOn);
                    }
                }
                updateRecordButtonVisual();
                periodicHandler.postDelayed(this, PERIODIC_TICK_MS);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(UiKit.CHROME);
        getWindow().setNavigationBarColor(UiKit.CHROME);

        configManager = new AppConfigManager(this);
        AppConfigManager.DvrProfile activeProfile = configManager.getActiveDvrProfile();

        dvrClient = new DvrClient(this, activeProfile);
        dvrClient.setStatusListener(this);
        dvrClient.setRouteChangeListener((nowViaP2p, statusText) -> {
            if (!activityStopped) {
                for (int i = 0; i < TOTAL_CHANNELS; i++) {
                    if (tiles[i].getVisibility() == View.VISIBLE && !tiles[i].isPaused()) {
                        tiles[i].restartStream();
                    }
                }
                Toast.makeText(this,
                        nowViaP2p ? "Rota alterada para Nuvem P2P" : "Rota rápida: Rede Local (LAN)",
                        Toast.LENGTH_SHORT).show();
            }
        });
        dvrClient.setAutoFinalizeRecordingListener((uri, fileName, totalSeconds, err) -> {
            if (uri != null) {
                Toast.makeText(this, "Gravação automática salva (" + fileName + ")", Toast.LENGTH_SHORT).show();
            }
        });
        if (activeProfile.isConfigured()) {
            lastKnownStatusText = !activeProfile.p2pId.isEmpty()
                    ? ("Nuvem P2P · " + activeProfile.p2pId)
                    : ("LAN · " + activeProfile.host);
        } else {
            lastKnownStatusText = "Toque para configurar DVR";
        }

        for (int i = 0; i < TOTAL_CHANNELS; i++) {
            channelPaused[i] = false;
            tiles[i] = new CameraTileView(this, i, dvrClient, configManager, this);
            tiles[i].setPreserveAspectRatio(configManager.isPreserveAspectRatio());
            tiles[i].setShowTelemetry(configManager.isShowTelemetry());
        }

        View root = buildNativeUi();
        setContentView(root);

        setupWindowInsetsProtection();
        rebuildResponsiveChrome(getResources().getConfiguration().orientation);
        refreshAllViews();
        if (activeProfile.isConfigured()) {
            dvrClient.connectAsync();
        } else if (splashOverlayView != null) {
            splashOverlayView.setOnFinishedCallback(() -> {
                if (!activityStopped && !configManager.getActiveDvrProfile().isConfigured()) {
                    showMultiDvrDialog();
                }
            });
        }
    }

    private View buildNativeUi() {
        rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(UiKit.BG_OLED);

        mainVertical = new LinearLayout(this);
        mainVertical.setOrientation(LinearLayout.VERTICAL);
        rootFrame.addView(mainVertical, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 1. TOP BAR CONTAINER
        topBarContainer = new LinearLayout(this);
        topBarContainer.setOrientation(LinearLayout.VERTICAL);
        topBarContainer.setBackgroundColor(UiKit.CHROME);
        mainVertical.addView(topBarContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. WORKSPACE CONTAINER (Camera Grid + Collapsible Side Camera List em Paisagem)
        workspaceContainer = new LinearLayout(this);
        mainVertical.addView(workspaceContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        gridRowsContainer = new LinearLayout(this);
        gridRowsContainer.setOrientation(LinearLayout.VERTICAL);
        gridRowsContainer.setBackgroundColor(UiKit.BG_GRID);
        gridRowsContainer.setPadding(dp(4), dp(4), dp(4), dp(4));

        cameraListPanel = buildCollapsibleCameraListPanel();

        // 3. BOTTOM BAR CONTAINER
        bottomBarContainer = new LinearLayout(this);
        bottomBarContainer.setOrientation(LinearLayout.VERTICAL);
        bottomBarContainer.setBackgroundColor(UiKit.CHROME);
        mainVertical.addView(bottomBarContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 4. SHARE QUICK BANNER (exibido temporariamente após Foto ou MP4)
        shareQuickBanner = buildShareQuickBanner();
        FrameLayout.LayoutParams shareLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        shareLp.setMargins(dp(12), dp(8), dp(12), dp(112));
        rootFrame.addView(shareQuickBanner, shareLp);

        // 5. FLOATING FULLSCREEN HUD (Canto Inferior Direito, Meio Translúcido, Auto-Hide 15s)
        floatingHudContainer = buildFloatingFullscreenHud();
        FrameLayout.LayoutParams hudLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        hudLp.setMargins(dp(16), dp(16), dp(20), dp(20));
        rootFrame.addView(floatingHudContainer, hudLp);

        // 6. SPLASH OVERLAY ANIMATION (~2.55s na abertura, toque para pular)
        splashOverlayView = new SplashOverlayView(this);
        splashOverlayView.setDvrStatus(lastKnownConnected, dvrClient.getDvrP2pId());
        rootFrame.addView(splashOverlayView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        return rootFrame;
    }

    private void setupWindowInsetsProtection() {
        ensureMinimumSafeInsets();
        applySafePadding();

        rootFrame.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets sys = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                safeTopInset = sys.top;
                safeBottomInset = sys.bottom;
                safeLeftInset = sys.left;
                safeRightInset = sys.right;
            } else {
                safeTopInset = insets.getSystemWindowInsetTop();
                safeBottomInset = insets.getSystemWindowInsetBottom();
                safeLeftInset = insets.getSystemWindowInsetLeft();
                safeRightInset = insets.getSystemWindowInsetRight();
            }
            ensureMinimumSafeInsets();
            applySafePadding();
            return insets;
        });
    }

    private void ensureMinimumSafeInsets() {
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        int fallbackStatus = getSystemDimen("status_bar_height", dp(28));
        int fallbackNav = getSystemDimen("navigation_bar_height", dp(46));

        if (!landscape) {
            if (safeTopInset < fallbackStatus) safeTopInset = fallbackStatus;
            if (safeBottomInset < fallbackNav) safeBottomInset = fallbackNav;
        } else {
            if (safeTopInset < dp(20)) safeTopInset = dp(20);
            if (safeLeftInset == 0 && safeRightInset == 0 && safeBottomInset == 0) {
                safeRightInset = fallbackNav;
            }
        }
    }

    private void applySafePadding() {
        if (mainVertical == null) return;
        if (fullscreenMode || inPipMode) {
            mainVertical.setPadding(0, 0, 0, 0);
            gridRowsContainer.setPadding(inPipMode ? 0 : dp(2), inPipMode ? 0 : dp(2), inPipMode ? 0 : dp(2), inPipMode ? 0 : dp(2));
            if (floatingHudContainer != null) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) floatingHudContainer.getLayoutParams();
                lp.rightMargin = Math.max(dp(18), safeRightInset + dp(14));
                lp.bottomMargin = Math.max(dp(18), safeBottomInset + dp(14));
                floatingHudContainer.setLayoutParams(lp);
            }
        } else {
            mainVertical.setPadding(safeLeftInset, safeTopInset, safeRightInset, safeBottomInset);
            gridRowsContainer.setPadding(dp(4), dp(4), dp(4), dp(4));
        }

        if (shareQuickBanner != null) {
            FrameLayout.LayoutParams sLp = (FrameLayout.LayoutParams) shareQuickBanner.getLayoutParams();
            sLp.bottomMargin = fullscreenMode
                    ? Math.max(dp(68), safeBottomInset + dp(60))
                    : Math.max(dp(112), safeBottomInset + dp(104));
            shareQuickBanner.setLayoutParams(sLp);
        }
    }

    private int getSystemDimen(String name, int fallbackPx) {
        try {
            Resources res = Resources.getSystem();
            int id = res.getIdentifier(name, "dimen", "android");
            if (id > 0) {
                return res.getDimensionPixelSize(id);
            }
        } catch (Exception ignored) {}
        return fallbackPx;
    }

    private void rebuildResponsiveChrome(int orientation) {
        boolean landscape = (orientation == Configuration.ORIENTATION_LANDSCAPE);

        btnTourIcon = null;
        btnTourPill = null;
        btnPauseAllPill = null;
        btnRecordMp4Landscape = null;
        landscapeListTogglePill = null;
        recTriggerContainer = null;
        btnPauseSinglePill = null;
        btnQualitySinglePill = null;
        btnQualityAllPill = null;
        lastRecVisualActive = null;
        lastRecVisualSec = -1;

        topBarContainer.removeAllViews();
        if (landscape) {
            buildLandscapeTopBar(topBarContainer);
        } else {
            buildPortraitTopBar(topBarContainer);
        }

        bottomBarContainer.removeAllViews();
        if (landscape) {
            buildLandscapeBottomBar(bottomBarContainer);
        } else {
            buildPortraitBottomBar(bottomBarContainer);
        }

        workspaceContainer.removeAllViews();
        if (gridRowsContainer.getParent() != null) {
            ((ViewGroup) gridRowsContainer.getParent()).removeView(gridRowsContainer);
        }
        if (cameraListPanel.getParent() != null) {
            ((ViewGroup) cameraListPanel.getParent()).removeView(cameraListPanel);
        }

        if (landscape) {
            workspaceContainer.setOrientation(LinearLayout.HORIZONTAL);
            workspaceContainer.addView(cameraListPanel, new LinearLayout.LayoutParams(
                    dp(248), ViewGroup.LayoutParams.MATCH_PARENT));
            workspaceContainer.addView(gridRowsContainer, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        } else {
            workspaceContainer.setOrientation(LinearLayout.VERTICAL);
            workspaceContainer.addView(gridRowsContainer, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }

        updateCameraListVisibility();
        applySafePadding();
    }

    private View createHairline(int heightDp) {
        View v = new View(this);
        v.setBackgroundColor(UiKit.HAIRLINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(heightDp))));
        return v;
    }

    private void buildPortraitTopBar(LinearLayout parent) {
        // Linha 1 (54dp): Emblema MR + Título/Status P2P + 3 Ícones (PiP, Ronda, DVR)
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);
        row1.setMinimumHeight(dp(54));
        row1.setPadding(dp(12), dp(6), dp(12), dp(6));

        row1.addView(UiKit.createBrandEmblemView(this, 32));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(dp(9), 0, dp(6), 0);
        titleCol.setOnClickListener(v -> showMultiDvrDialog());

        TextView appTitle = new TextView(this);
        appTitle.setText("OpenVision DVR");
        appTitle.setTextColor(UiKit.INK);
        appTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        appTitle.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(appTitle);

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);

        dvrStatusDot = new View(this);
        dvrStatusDotDrawable = new GradientDrawable();
        dvrStatusDotDrawable.setShape(GradientDrawable.OVAL);
        dvrStatusDotDrawable.setColor(lastKnownConnected ? UiKit.EMERALD : UiKit.AMBER);
        dvrStatusDot.setBackground(dvrStatusDotDrawable);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(7), dp(7));
        dotLp.rightMargin = dp(5);
        statusRow.addView(dvrStatusDot, dotLp);

        dvrStatusBadge = new TextView(this);
        dvrStatusBadge.setText(lastKnownStatusText);
        dvrStatusBadge.setTextColor(lastKnownConnected ? UiKit.EMERALD : UiKit.AMBER);
        dvrStatusBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        dvrStatusBadge.setTypeface(Typeface.DEFAULT_BOLD);
        dvrStatusBadge.setSingleLine(true);
        dvrStatusBadge.setEllipsize(TextUtils.TruncateAt.END);
        statusRow.addView(dvrStatusBadge);

        titleCol.addView(statusRow);
        row1.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView pipBtn = UiKit.createIconButton(this, R.drawable.ic_pip, 40, false, v -> enterPipMode());
        addWithRightMargin(row1, pipBtn, dp(6));

        btnTourIcon = UiKit.createIconButton(this, R.drawable.ic_tour, 40, tourRunning, v -> toggleTourMode());
        addWithRightMargin(row1, btnTourIcon, dp(6));

        ImageView cfgBtn = UiKit.createIconButton(this, R.drawable.ic_sliders, 40, false, v -> showMultiDvrDialog());
        row1.addView(cfgBtn);

        parent.addView(row1);
        parent.addView(createHairline(1));

        // Linha 2 (42dp): Segmented Rail de Mosaicos (1, 4, 6, 1+5, 9, 16) + HUD
        LinearLayout railRow = new LinearLayout(this);
        railRow.setOrientation(LinearLayout.HORIZONTAL);
        railRow.setGravity(Gravity.CENTER_VERTICAL);
        railRow.setMinimumHeight(dp(42));
        railRow.setPadding(dp(10), dp(5), dp(10), dp(5));

        LinearLayout segContainer = new LinearLayout(this);
        segContainer.setOrientation(LinearLayout.HORIZONTAL);
        segContainer.setGravity(Gravity.CENTER_VERTICAL);
        segContainer.setPadding(dp(3), dp(3), dp(3), dp(3));
        segContainer.setBackground(UiKit.roundRect(UiKit.INPUT_BG, UiKit.HAIRLINE, dp(1), dp(10)));

        int currentLayout = configManager.getLayoutMode();
        for (int i = 0; i < layoutModes.length; i++) {
            final int mode = layoutModes[i];
            boolean active = (mode == currentLayout && singleZoomSlot < 0);
            TextView btn = createSegmentedLayoutButton(layoutShortLabels[i], active, v -> selectLayoutMode(mode));
            layoutButtons[i] = btn;
            LinearLayout.LayoutParams segBtnLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
            if (i < layoutModes.length - 1) segBtnLp.rightMargin = dp(2);
            segContainer.addView(btn, segBtnLp);
        }

        HorizontalScrollView segScroll = new HorizontalScrollView(this);
        segScroll.setHorizontalScrollBarEnabled(false);
        segScroll.addView(segContainer);
        LinearLayout.LayoutParams ssLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ssLp.rightMargin = dp(8);
        railRow.addView(segScroll, ssLp);

        btnTelemetryPill = UiKit.createPillWithIcon(
                this, R.drawable.ic_activity, "HUD",
                configManager.isShowTelemetry(), 10, 6, 11.5f,
                v -> toggleTelemetryOverlay());
        railRow.addView(btnTelemetryPill);

        parent.addView(railRow);
        parent.addView(createHairline(1));
    }

    private void buildLandscapeTopBar(LinearLayout parent) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(4), dp(10), dp(4));

        row.addView(UiKit.createBrandEmblemView(this, 28));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(dp(8), 0, dp(8), 0);
        titleCol.setOnClickListener(v -> showMultiDvrDialog());

        TextView appTitle = new TextView(this);
        appTitle.setText("OpenVision DVR");
        appTitle.setTextColor(UiKit.INK);
        appTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        appTitle.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(appTitle);

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);

        dvrStatusDot = new View(this);
        dvrStatusDotDrawable = new GradientDrawable();
        dvrStatusDotDrawable.setShape(GradientDrawable.OVAL);
        dvrStatusDotDrawable.setColor(lastKnownConnected ? UiKit.EMERALD : UiKit.AMBER);
        dvrStatusDot.setBackground(dvrStatusDotDrawable);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dotLp.rightMargin = dp(4);
        statusRow.addView(dvrStatusDot, dotLp);

        dvrStatusBadge = new TextView(this);
        dvrStatusBadge.setText(lastKnownStatusText);
        dvrStatusBadge.setTextColor(lastKnownConnected ? UiKit.EMERALD : UiKit.AMBER);
        dvrStatusBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        dvrStatusBadge.setSingleLine(true);
        dvrStatusBadge.setEllipsize(TextUtils.TruncateAt.END);
        statusRow.addView(dvrStatusBadge);

        titleCol.addView(statusRow);
        row.addView(titleCol, new LinearLayout.LayoutParams(dp(155), ViewGroup.LayoutParams.WRAP_CONTENT));

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setFillViewport(true);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout segContainer = new LinearLayout(this);
        segContainer.setOrientation(LinearLayout.HORIZONTAL);
        segContainer.setPadding(dp(3), dp(2), dp(3), dp(2));
        segContainer.setBackground(UiKit.roundRect(UiKit.INPUT_BG, UiKit.HAIRLINE, dp(1), dp(9)));
        int currentLayout = configManager.getLayoutMode();
        for (int i = 0; i < layoutModes.length; i++) {
            final int mode = layoutModes[i];
            TextView btn = createSegmentedLayoutButton(layoutShortLabels[i], mode == currentLayout && singleZoomSlot < 0, v -> selectLayoutMode(mode));
            layoutButtons[i] = btn;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(25));
            if (i < layoutModes.length - 1) lp.rightMargin = dp(2);
            segContainer.addView(btn, lp);
        }
        addWithRightMargin(actions, segContainer, dp(6));

        btnTelemetryPill = UiKit.createPillWithIcon(this, R.drawable.ic_activity, "HUD", configManager.isShowTelemetry(), 8, 5, 10.5f, v -> toggleTelemetryOverlay());
        addWithRightMargin(actions, btnTelemetryPill, dp(5));

        btnTourPill = UiKit.createPillWithIcon(this, R.drawable.ic_tour, "Ronda", tourRunning, 8, 5, 10.5f, v -> toggleTourMode());
        addWithRightMargin(actions, btnTourPill, dp(5));

        LinearLayout pipPill = UiKit.createPillWithIcon(this, R.drawable.ic_pip, "PiP", false, 8, 5, 10.5f, v -> enterPipMode());
        addWithRightMargin(actions, pipPill, dp(5));

        landscapeListTogglePill = UiKit.createPillWithIcon(this, R.drawable.ic_list, "Lista", cameraListExpanded, 8, 5, 10.5f, v -> toggleCameraList());
        addWithRightMargin(actions, landscapeListTogglePill, dp(5));

        LinearLayout dvrPill = UiKit.createPillWithIcon(this, R.drawable.ic_sliders, "DVR", false, 8, 5, 10.5f, v -> showMultiDvrDialog());
        actions.addView(dvrPill);

        hsv.addView(actions);
        row.addView(hsv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        parent.addView(row);
        parent.addView(createHairline(1));
    }

    private void buildPortraitBottomBar(LinearLayout parent) {
        parent.addView(createHairline(1));

        // Camada 1: Context Strip (36dp)
        LinearLayout ctxStrip = new LinearLayout(this);
        ctxStrip.setOrientation(LinearLayout.HORIZONTAL);
        ctxStrip.setGravity(Gravity.CENTER_VERTICAL);
        ctxStrip.setBackgroundColor(UiKit.CONTEXT_BAR);
        ctxStrip.setMinimumHeight(dp(36));
        ctxStrip.setPadding(dp(10), dp(5), dp(10), dp(5));

        selectedInfoLabel = new TextView(this);
        selectedInfoLabel.setTextColor(UiKit.EMERALD);
        selectedInfoLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        selectedInfoLabel.setTypeface(Typeface.DEFAULT_BOLD);
        selectedInfoLabel.setSingleLine(true);
        selectedInfoLabel.setEllipsize(TextUtils.TruncateAt.END);
        selectedInfoLabel.setOnClickListener(v -> showCameraContextMenu(selectedSlot));
        LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lblLp.rightMargin = dp(8);
        ctxStrip.addView(selectedInfoLabel, lblLp);

        btnPauseSinglePill = UiKit.createPillWithIcon(
                this, R.drawable.ic_pause, "Pausar", false, 8, 4, 10.5f,
                v -> toggleChannelPause(getSelectedChannel()));
        addWithRightMargin(ctxStrip, btnPauseSinglePill, dp(4));

        btnQualitySinglePill = UiKit.createPillWithIcon(
                this, R.drawable.ic_bolt, "Auto", true, 8, 4, 10.5f,
                v -> cycleChannelQualityMode(getSelectedChannel()));
        addWithRightMargin(ctxStrip, btnQualitySinglePill, dp(4));

        btnQualityAllPill = createCompactTextPill("Todas", false, v -> cycleAllChannelsQualityMode());
        ctxStrip.addView(btnQualityAllPill);

        parent.addView(ctxStrip);
        parent.addView(createHairline(1));

        // Camada 2: Action Dock (64dp)
        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setBackgroundColor(UiKit.CHROME);
        dock.setMinimumHeight(dp(64));
        dock.setPadding(dp(10), dp(7), dp(10), dp(7));

        LinearLayout listBtn = UiKit.createDockAction(this, R.drawable.ic_list, "Lista (16)", v -> showCameraListSheet());
        LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        b1Lp.rightMargin = dp(6);
        dock.addView(listBtn, b1Lp);

        LinearLayout photoBtn = UiKit.createDockAction(this, R.drawable.ic_camera, "Foto", v -> captureSnapshotOfSlot(selectedSlot));
        LinearLayout.LayoutParams b2Lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        b2Lp.rightMargin = dp(6);
        dock.addView(photoBtn, b2Lp);

        // Gatilho Central MP4 Focal
        recTriggerContainer = buildMp4RecordTrigger();
        LinearLayout.LayoutParams recLp = new LinearLayout.LayoutParams(dp(72), dp(50));
        recLp.rightMargin = dp(6);
        dock.addView(recTriggerContainer, recLp);

        LinearLayout galleryBtn = UiKit.createDockAction(this, R.drawable.ic_gallery, "Galeria", v -> MediaGalleryDialog.show(this));
        LinearLayout.LayoutParams b4Lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        b4Lp.rightMargin = dp(6);
        dock.addView(galleryBtn, b4Lp);

        LinearLayout fullBtn = UiKit.createDockAction(this, R.drawable.ic_fullscreen, "Cheia", v -> setFullscreenMode(true));
        dock.addView(fullBtn, new LinearLayout.LayoutParams(0, dp(48), 1f));

        parent.addView(dock);
    }

    private LinearLayout buildMp4RecordTrigger() {
        LinearLayout btn = new LinearLayout(this);
        btn.setOrientation(LinearLayout.VERTICAL);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(8), dp(4), dp(8), dp(4));
        btn.setOnClickListener(v -> toggleMp4RecordingForSlot(selectedSlot));

        recTriggerRing = new FrameLayout(this);
        recTriggerRing.setBackground(createRingDrawable(UiKit.INK));
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(dp(16), dp(16));
        rLp.bottomMargin = dp(2);

        recTriggerInner = new View(this);
        recTriggerRing.addView(recTriggerInner, new FrameLayout.LayoutParams(dp(8), dp(8), Gravity.CENTER));
        btn.addView(recTriggerRing, rLp);

        recTriggerLabel = new TextView(this);
        recTriggerLabel.setText("MP4");
        recTriggerLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        recTriggerLabel.setTypeface(Typeface.DEFAULT_BOLD);
        recTriggerLabel.setTextColor(UiKit.INK);
        btn.addView(recTriggerLabel);

        return btn;
    }

    private GradientDrawable createRingDrawable(int strokeColor) {
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(0x00000000);
        ring.setStroke(dp(1.5f), strokeColor);
        return ring;
    }

    private void buildLandscapeBottomBar(LinearLayout parent) {
        parent.addView(createHairline(1));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(5), dp(10), dp(6));

        selectedInfoLabel = new TextView(this);
        selectedInfoLabel.setTextColor(UiKit.EMERALD);
        selectedInfoLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        selectedInfoLabel.setTypeface(Typeface.DEFAULT_BOLD);
        selectedInfoLabel.setSingleLine(true);
        selectedInfoLabel.setEllipsize(TextUtils.TruncateAt.END);
        selectedInfoLabel.setOnClickListener(v -> showCameraContextMenu(selectedSlot));
        row.addView(selectedInfoLabel, new LinearLayout.LayoutParams(dp(140), ViewGroup.LayoutParams.WRAP_CONTENT));

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setFillViewport(true);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        btnPauseSinglePill = UiKit.createPillWithIcon(this, R.drawable.ic_pause, "Pausar", false, 8, 5, 10.5f, v -> toggleChannelPause(getSelectedChannel()));
        addWithRightMargin(actions, btnPauseSinglePill, dp(5));

        btnPauseAllPill = UiKit.createPillWithIcon(this, R.drawable.ic_pause, "Todas", false, 8, 5, 10.5f, v -> toggleAllChannelsPause());
        addWithRightMargin(actions, btnPauseAllPill, dp(5));

        btnQualityAllPill = createCompactTextPill("Todas: Auto", true, v -> cycleAllChannelsQualityMode());
        addWithRightMargin(actions, btnQualityAllPill, dp(5));

        btnQualitySinglePill = UiKit.createPillWithIcon(this, R.drawable.ic_bolt, "Esta: Auto", true, 8, 5, 10.5f, v -> cycleChannelQualityMode(getSelectedChannel()));
        addWithRightMargin(actions, btnQualitySinglePill, dp(5));

        LinearLayout btnPhoto = UiKit.createPillWithIcon(this, R.drawable.ic_camera, "Foto", false, 8, 5, 10.5f, v -> captureSnapshotOfSlot(selectedSlot));
        addWithRightMargin(actions, btnPhoto, dp(5));

        btnRecordMp4Landscape = UiKit.createPillWithIcon(this, R.drawable.ic_play, "MP4", false, 9, 5, 10.5f, v -> toggleMp4RecordingForSlot(selectedSlot));
        addWithRightMargin(actions, btnRecordMp4Landscape, dp(5));

        LinearLayout btnGallery = UiKit.createPillWithIcon(this, R.drawable.ic_gallery, "Galeria", false, 8, 5, 10.5f, v -> MediaGalleryDialog.show(this));
        actions.addView(btnGallery);

        hsv.addView(actions);
        row.addView(hsv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout btnFull = UiKit.createPillWithIcon(this, R.drawable.ic_fullscreen, "Tela Cheia", true, 9, 5, 10.5f, v -> setFullscreenMode(true));
        LinearLayout.LayoutParams fullLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fullLp.leftMargin = dp(6);
        row.addView(btnFull, fullLp);

        parent.addView(row);
    }

    private LinearLayout buildShareQuickBanner() {
        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setPadding(dp(12), dp(9), dp(10), dp(9));
        banner.setVisibility(View.GONE);
        banner.setBackground(UiKit.roundRect(0xF20B1813, UiKit.EMERALD, dp(1), dp(14)));
        banner.setElevation(dp(8));

        shareBannerText = new TextView(this);
        shareBannerText.setTextColor(UiKit.INK);
        shareBannerText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        shareBannerText.setTypeface(Typeface.DEFAULT_BOLD);
        shareBannerText.setSingleLine(true);
        shareBannerText.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.rightMargin = dp(8);
        banner.addView(shareBannerText, tLp);

        TextView sendBtn = new TextView(this);
        sendBtn.setText("WhatsApp");
        sendBtn.setTextColor(UiKit.EMERALD_INK);
        sendBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        sendBtn.setTypeface(Typeface.DEFAULT_BOLD);
        sendBtn.setGravity(Gravity.CENTER);
        sendBtn.setCompoundDrawablePadding(dp(5));
        sendBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        sendBtn.setCompoundDrawables(UiKit.tintedDrawable(this, R.drawable.ic_share, UiKit.EMERALD_INK, dp(14)), null, null, null);
        sendBtn.setBackground(UiKit.roundRect(UiKit.EMERALD, 0, 0, dp(8)));
        sendBtn.setOnClickListener(v -> {
            if (lastCapturedUri != null) {
                banner.setVisibility(View.GONE);
                MediaGalleryDialog.shareMediaUri(this, lastCapturedUri, lastCapturedMime);
            }
        });
        addWithRightMargin(banner, sendBtn, dp(6));

        ImageView closeBtn = UiKit.createIconButton(this, R.drawable.ic_close, 32, false, v -> banner.setVisibility(View.GONE));
        banner.addView(closeBtn);

        return banner;
    }

    private void showShareQuickBanner(String msg, Uri uri, String mimeType) {
        this.lastCapturedUri = uri;
        this.lastCapturedMime = mimeType;
        shareBannerText.setText(msg);
        shareQuickBanner.setVisibility(View.VISIBLE);
        hudTimerHandler.removeCallbacks(hideShareBannerRunnable);
        hudTimerHandler.postDelayed(hideShareBannerRunnable, 7000L);
    }

    /**
     * Bottom Sheet escuro "Câmeras (16) & Mosaicos" (Portrait).
     */
    private void showCameraListSheet() {
        if (activeCameraListDialog != null && activeCameraListDialog.isShowing()) {
            activeCameraListDialog.dismiss();
        }
        LinearLayout sheet = UiKit.createSheetContainer(this);

        sheet.addView(UiKit.createSheetHeader(
                this,
                "Câmeras (16) & Mosaicos",
                "Toque no canal para focar ou substituir o slot",
                R.drawable.ic_close,
                v -> { if (activeCameraListDialog != null) activeCameraListDialog.dismiss(); }));

        // Linha de Chips: Padrão (1–16) + Mosaicos Salvos + (+ Mosaico) + Pausar/Ativar Todas
        HorizontalScrollView chipsHsv = new HorizontalScrollView(this);
        chipsHsv.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams chWrapLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chWrapLp.bottomMargin = dp(10);

        LinearLayout chipsRow = new LinearLayout(this);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout presetChip = UiKit.createPillWithIcon(this, R.drawable.ic_star, "Padrão (1–16)", true, 10, 6, 11.5f, v -> {
            resetDefaultSlotsPreset();
            refreshCameraListSheetRows();
        });
        addWithRightMargin(chipsRow, presetChip, dp(6));

        sheetSavedMosaicsScroll = new HorizontalScrollView(this);
        sheetSavedMosaicsScroll.setHorizontalScrollBarEnabled(false);
        sheetSavedMosaicsRow = new LinearLayout(this);
        sheetSavedMosaicsRow.setOrientation(LinearLayout.HORIZONTAL);
        sheetSavedMosaicsScroll.addView(sheetSavedMosaicsRow);
        chipsRow.addView(sheetSavedMosaicsScroll);
        rebuildSheetSavedMosaicsBar();

        LinearLayout saveMosaicChip = UiKit.createPillWithIcon(this, R.drawable.ic_plus, "Mosaico", false, 10, 6, 11.5f, v -> {
            if (activeCameraListDialog != null) activeCameraListDialog.dismiss();
            promptSaveMosaic();
        });
        GradientDrawable dashedBg = UiKit.roundRect(UiKit.INPUT_BG, UiKit.EMERALD, dp(1), dp(9));
        saveMosaicChip.setBackground(dashedBg);
        addWithRightMargin(chipsRow, saveMosaicChip, dp(6));

        LinearLayout pauseAllChip = UiKit.createPillWithIcon(this, R.drawable.ic_pause, "Pausar/Ativar Todas", false, 10, 6, 11.5f, v -> {
            toggleAllChannelsPause();
            refreshCameraListSheetRows();
        });
        chipsRow.addView(pauseAllChip);

        chipsHsv.addView(chipsRow);
        sheet.addView(chipsHsv, chWrapLp);

        ScrollView scroll = new ScrollView(this);
        LinearLayout rowsContainer = new LinearLayout(this);
        rowsContainer.setOrientation(LinearLayout.VERTICAL);

        for (int ch = 0; ch < TOTAL_CHANNELS; ch++) {
            final int channelIdx = ch;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(44));
            row.setPadding(dp(10), dp(7), dp(8), dp(7));

            View dot = new View(this);
            GradientDrawable dotD = new GradientDrawable();
            dotD.setShape(GradientDrawable.OVAL);
            dot.setBackground(dotD);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(8), dp(8));
            dLp.rightMargin = dp(8);
            row.addView(dot, dLp);
            sheetRowDots[ch] = dot;
            sheetRowDotDrawables[ch] = dotD;

            TextView title = new TextView(this);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            sheetRowTitles[ch] = title;

            ImageView renameBtn = new ImageView(this);
            renameBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            renameBtn.setPadding(dp(8), dp(6), dp(8), dp(6));
            renameBtn.setImageDrawable(UiKit.tintedDrawable(this, R.drawable.ic_edit, UiKit.MUTED, dp(15)));
            renameBtn.setOnClickListener(v -> {
                if (activeCameraListDialog != null) activeCameraListDialog.dismiss();
                promptRenameChannel(channelIdx);
            });
            row.addView(renameBtn, new LinearLayout.LayoutParams(dp(32), dp(32)));

            TextView badge = new TextView(this);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setPadding(dp(7), dp(3), dp(7), dp(3));
            badge.setOnClickListener(v -> {
                cycleChannelQualityMode(channelIdx);
                refreshCameraListSheetRows();
            });
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.leftMargin = dp(3);
            bLp.rightMargin = dp(6);
            row.addView(badge, bLp);
            sheetRowBadges[ch] = badge;

            ImageView pBtn = new ImageView(this);
            pBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            pBtn.setPadding(dp(7), dp(6), dp(7), dp(6));
            pBtn.setOnClickListener(v -> {
                toggleChannelPause(channelIdx);
                refreshCameraListSheetRows();
            });
            row.addView(pBtn, new LinearLayout.LayoutParams(dp(32), dp(30)));
            sheetRowPauseBtns[ch] = pBtn;

            row.setOnClickListener(v -> {
                selectOrReplaceChannelFromList(channelIdx);
                refreshCameraListSheetRows();
            });

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = dp(6);
            rowsContainer.addView(row, rowLp);
            sheetRowViews[ch] = row;
        }

        scroll.addView(rowsContainer);
        int maxH = Math.round(getResources().getDisplayMetrics().heightPixels * 0.56f);
        sheet.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        refreshCameraListSheetRows();
        activeCameraListDialog = UiKit.createBottomSheetDialog(this, sheet);
        activeCameraListDialog.setOnDismissListener(d -> {
            for (int i = 0; i < TOTAL_CHANNELS; i++) {
                sheetRowViews[i] = null;
            }
            sheetSavedMosaicsRow = null;
            sheetSavedMosaicsScroll = null;
        });
        activeCameraListDialog.show();
    }

    private void rebuildSheetSavedMosaicsBar() {
        if (sheetSavedMosaicsRow == null || sheetSavedMosaicsScroll == null) return;
        sheetSavedMosaicsRow.removeAllViews();
        List<AppConfigManager.SavedMosaic> mosaics = configManager.getSavedMosaics();
        if (mosaics.isEmpty()) {
            sheetSavedMosaicsScroll.setVisibility(View.GONE);
            return;
        }
        sheetSavedMosaicsScroll.setVisibility(View.VISIBLE);
        for (int i = 0; i < mosaics.size(); i++) {
            final int idx = i;
            AppConfigManager.SavedMosaic m = mosaics.get(i);
            TextView chip = createCompactTextPill(m.name, false, v -> {
                applySavedMosaic(m);
                refreshCameraListSheetRows();
            });
            chip.setOnLongClickListener(v -> {
                confirmDeleteMosaic(idx, m.name, () -> {
                    rebuildSheetSavedMosaicsBar();
                    rebuildSavedMosaicsBar();
                });
                return true;
            });
            addWithRightMargin(sheetSavedMosaicsRow, chip, dp(6));
        }
    }

    private void refreshCameraListSheetRows() {
        if (sheetRowViews[0] == null) return;
        bindChannelRowWidgets(sheetRowViews, sheetRowDotDrawables, sheetRowTitles, sheetRowBadges, sheetRowPauseBtns);
    }

    /**
     * Painel lateral colapsável de câmeras usado apenas em modo Paisagem.
     */
    private LinearLayout buildCollapsibleCameraListPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(UiKit.CHROME);
        panel.setPadding(dp(8), dp(8), dp(8), dp(8));

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(dp(2), dp(2), dp(2), dp(6));

        TextView hdrTitle = new TextView(this);
        hdrTitle.setText("CÂMERAS (16)");
        hdrTitle.setTextColor(UiKit.MUTED);
        hdrTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        hdrTitle.setTypeface(Typeface.DEFAULT_BOLD);
        hdr.addView(hdrTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout presetBtn = UiKit.createPillWithIcon(this, R.drawable.ic_star, "Padrão", false, 7, 4, 10f, v -> resetDefaultSlotsPreset());
        addWithRightMargin(hdr, presetBtn, dp(4));

        LinearLayout saveMosaicBtn = UiKit.createPillWithIcon(this, R.drawable.ic_plus, "Mosaico", false, 7, 4, 10f, v -> promptSaveMosaic());
        addWithRightMargin(hdr, saveMosaicBtn, dp(4));

        landscapeListCloseBtn = UiKit.createIconButton(this, R.drawable.ic_close, 28, false, v -> toggleCameraList());
        hdr.addView(landscapeListCloseBtn);

        panel.addView(hdr);

        savedMosaicsScroll = new HorizontalScrollView(this);
        savedMosaicsScroll.setHorizontalScrollBarEnabled(false);
        savedMosaicsScroll.setPadding(0, 0, 0, dp(6));
        savedMosaicsRow = new LinearLayout(this);
        savedMosaicsRow.setOrientation(LinearLayout.HORIZONTAL);
        savedMosaicsScroll.addView(savedMosaicsRow);
        panel.addView(savedMosaicsScroll);
        rebuildSavedMosaicsBar();

        cameraListScroll = new ScrollView(this);
        cameraListItemsContainer = new LinearLayout(this);
        cameraListItemsContainer.setOrientation(LinearLayout.VERTICAL);

        for (int ch = 0; ch < TOTAL_CHANNELS; ch++) {
            final int channelIdx = ch;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(7), dp(6), dp(6), dp(6));

            View dot = new View(this);
            GradientDrawable dotD = new GradientDrawable();
            dotD.setShape(GradientDrawable.OVAL);
            dot.setBackground(dotD);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(7), dp(7));
            dLp.rightMargin = dp(6);
            row.addView(dot, dLp);
            listRowDots[ch] = dot;
            listRowDotDrawables[ch] = dotD;

            TextView title = new TextView(this);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            listRowTitles[ch] = title;

            ImageView renameBtn = new ImageView(this);
            renameBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            renameBtn.setPadding(dp(4), dp(3), dp(4), dp(3));
            renameBtn.setImageDrawable(UiKit.tintedDrawable(this, R.drawable.ic_edit, UiKit.MUTED, dp(13)));
            renameBtn.setOnClickListener(v -> promptRenameChannel(channelIdx));
            row.addView(renameBtn, new LinearLayout.LayoutParams(dp(22), dp(22)));

            TextView badge = new TextView(this);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setPadding(dp(5), dp(2), dp(5), dp(2));
            badge.setOnClickListener(v -> cycleChannelQualityMode(channelIdx));
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            badgeLp.leftMargin = dp(3);
            badgeLp.rightMargin = dp(4);
            row.addView(badge, badgeLp);
            listRowBadges[ch] = badge;

            ImageView pBtn = new ImageView(this);
            pBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            pBtn.setPadding(dp(5), dp(4), dp(5), dp(4));
            pBtn.setOnClickListener(v -> toggleChannelPause(channelIdx));
            row.addView(pBtn, new LinearLayout.LayoutParams(dp(26), dp(24)));
            listRowPauseBtns[ch] = pBtn;

            row.setOnClickListener(v -> selectOrReplaceChannelFromList(channelIdx));

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = dp(4);
            cameraListItemsContainer.addView(row, rowLp);
            listRowViews[ch] = row;
        }

        cameraListScroll.addView(cameraListItemsContainer);
        panel.addView(cameraListScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        return panel;
    }

    private void bindChannelRowWidgets(
            View[] rowViews,
            GradientDrawable[] rowDotDrawables,
            TextView[] rowTitles,
            TextView[] rowBadges,
            ImageView[] rowPauseBtns) {
        int[] slotChannels = configManager.getSlotChannels();
        int activeChannelInSelectedSlot = slotChannels[selectedSlot];
        int visibleLimit = (singleZoomSlot >= 0) ? 1 : AppConfigManager.getVisibleSlotCountForLayout(configManager.getLayoutMode());

        for (int ch = 0; ch < TOTAL_CHANNELS; ch++) {
            boolean inVisibleGrid = false;
            if (singleZoomSlot >= 0) {
                inVisibleGrid = (slotChannels[singleZoomSlot] == ch);
            } else {
                for (int s = 0; s < visibleLimit; s++) {
                    if (slotChannels[s] == ch) {
                        inVisibleGrid = true;
                        break;
                    }
                }
            }

            boolean isSelectedChannel = (ch == activeChannelInSelectedSlot);
            boolean isPaused = channelPaused[ch];
            int qMode = configManager.getChannelQualityMode(ch);

            rowTitles[ch].setText(configManager.getChannelDisplayName(ch, false));

            if (isSelectedChannel) {
                rowViews[ch].setBackground(UiKit.roundRect(UiKit.ROW_SEL_BG, UiKit.EMERALD, dp(1), dp(12)));
            } else if (inVisibleGrid) {
                rowViews[ch].setBackground(UiKit.roundRect(0xFF0E1B16, 0xFF243E35, dp(1), dp(12)));
            } else {
                rowViews[ch].setBackground(UiKit.roundRect(UiKit.ROW_BG, UiKit.HAIRLINE, dp(1), dp(12)));
            }

            if (isPaused) {
                rowDotDrawables[ch].setColor(0xFF6B7280);
            } else if (inVisibleGrid) {
                rowDotDrawables[ch].setColor(UiKit.EMERALD);
            } else {
                rowDotDrawables[ch].setColor(0xFF374151);
            }

            rowTitles[ch].setTextColor(inVisibleGrid ? UiKit.INK : UiKit.MUTED);
            rowTitles[ch].setTypeface(inVisibleGrid ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);

            if (qMode == AppConfigManager.QUALITY_FIXED_HD) {
                rowBadges[ch].setText("HD");
                rowBadges[ch].setTextColor(UiKit.HD_TEXT);
                rowBadges[ch].setBackground(UiKit.roundRect(UiKit.HD_BG, 0x8C60A5FA, dp(1), dp(5)));
            } else if (qMode == AppConfigManager.QUALITY_FIXED_SD) {
                rowBadges[ch].setText("SD");
                rowBadges[ch].setTextColor(UiKit.SD_TEXT);
                rowBadges[ch].setBackground(UiKit.roundRect(UiKit.SD_BG, 0x8034D399, dp(1), dp(5)));
            } else {
                rowBadges[ch].setText("Auto");
                rowBadges[ch].setTextColor(UiKit.SD_TEXT);
                rowBadges[ch].setBackground(UiKit.roundRect(UiKit.SD_BG, 0x8034D399, dp(1), dp(5)));
            }

            if (isPaused) {
                rowPauseBtns[ch].setImageDrawable(UiKit.tintedDrawable(this, R.drawable.ic_play, UiKit.EMERALD, dp(14)));
                rowPauseBtns[ch].setBackground(UiKit.roundRect(0x2834D399, UiKit.EMERALD, dp(1), dp(8)));
            } else {
                rowPauseBtns[ch].setImageDrawable(UiKit.tintedDrawable(this, R.drawable.ic_pause, UiKit.INK, dp(14)));
                rowPauseBtns[ch].setBackground(UiKit.roundRect(UiKit.SURFACE_2, UiKit.HAIRLINE, dp(1), dp(8)));
            }
        }
    }

    private void rebuildSavedMosaicsBar() {
        if (savedMosaicsRow == null || savedMosaicsScroll == null) return;
        savedMosaicsRow.removeAllViews();
        List<AppConfigManager.SavedMosaic> mosaics = configManager.getSavedMosaics();
        if (mosaics.isEmpty()) {
            savedMosaicsScroll.setVisibility(View.GONE);
            return;
        }
        savedMosaicsScroll.setVisibility(View.VISIBLE);
        for (int i = 0; i < mosaics.size(); i++) {
            final int idx = i;
            AppConfigManager.SavedMosaic m = mosaics.get(i);
            TextView chip = createCompactTextPill(m.name, false, v -> applySavedMosaic(m));
            chip.setOnLongClickListener(v -> {
                confirmDeleteMosaic(idx, m.name, this::rebuildSavedMosaicsBar);
                return true;
            });
            addWithRightMargin(savedMosaicsRow, chip, dp(5));
        }
    }

    private void confirmDeleteMosaic(int idx, String name, Runnable onRemoved) {
        LinearLayout sheet = UiKit.createSheetContainer(this);
        final Dialog[] dlgRef = new Dialog[1];
        sheet.addView(UiKit.createSheetHeader(
                this,
                "Excluir mosaico?",
                name,
                R.drawable.ic_close,
                v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); }));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = createSheetButton("Cancelar", false, v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        cLp.rightMargin = dp(8);
        row.addView(cancel, cLp);

        TextView del = new TextView(this);
        del.setText("Excluir");
        del.setTextColor(UiKit.RED_TEXT);
        del.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        del.setTypeface(Typeface.DEFAULT_BOLD);
        del.setGravity(Gravity.CENTER);
        del.setBackground(UiKit.roundRect(UiKit.RED_BG, UiKit.RED, dp(1), dp(12)));
        del.setOnClickListener(v -> {
            configManager.removeSavedMosaic(idx);
            if (onRemoved != null) onRemoved.run();
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        row.addView(del, new LinearLayout.LayoutParams(0, dp(44), 1f));
        sheet.addView(row);

        dlgRef[0] = UiKit.createBottomSheetDialog(this, sheet);
        dlgRef[0].show();
    }

    private LinearLayout buildFloatingFullscreenHud() {
        LinearLayout hud = new LinearLayout(this);
        hud.setOrientation(LinearLayout.HORIZONTAL);
        hud.setGravity(Gravity.CENTER_VERTICAL);
        hud.setVisibility(View.GONE);
        hud.setAlpha(0.88f);
        hud.setPadding(dp(6), dp(6), dp(6), dp(6));
        hud.setBackground(UiKit.roundRect(0xE009100E, 0x8834D399, dp(1), dp(14)));

        floatingQualSdBtn = createFloatingHudButton("SD", false, v -> applyFullscreenQualityMode(AppConfigManager.QUALITY_FIXED_SD));
        addWithRightMargin(hud, floatingQualSdBtn, dp(5));

        floatingQualHdBtn = createFloatingHudButton("HD", false, v -> applyFullscreenQualityMode(AppConfigManager.QUALITY_FIXED_HD));
        addWithRightMargin(hud, floatingQualHdBtn, dp(5));

        floatingQualAutoBtn = UiKit.createPillWithIcon(
                this, R.drawable.ic_bolt, "Auto", true, 10, 7, 11f,
                v -> applyFullscreenQualityMode(AppConfigManager.QUALITY_DYNAMIC_AUTO));
        addWithRightMargin(hud, floatingQualAutoBtn, dp(6));

        floatingExitFullscreenBtn = UiKit.createPillWithIcon(
                this, R.drawable.ic_minimize, "Sair", true, 10, 7, 11f,
                v -> setFullscreenMode(false));
        hud.addView(floatingExitFullscreenBtn);

        return hud;
    }

    private TextView createFloatingHudButton(String text, boolean active, View.OnClickListener onClick) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setPadding(dp(11), dp(7), dp(11), dp(7));
        styleFloatingHudPillButton(btn, active);
        btn.setOnClickListener(onClick);
        return btn;
    }

    private void styleFloatingHudPillButton(TextView btn, boolean active) {
        if (btn == null) return;
        if (active) {
            btn.setBackground(UiKit.roundRect(0xE01D4E3E, UiKit.EMERALD, dp(1), dp(9)));
            btn.setTextColor(UiKit.INK);
        } else {
            btn.setBackground(UiKit.roundRect(0xB8111916, UiKit.HAIRLINE, dp(1), dp(9)));
            btn.setTextColor(UiKit.MUTED);
        }
    }

    private void addWithRightMargin(LinearLayout row, View child, int rightMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = rightMarginPx;
        row.addView(child, lp);
    }

    private int getSelectedChannel() {
        return configManager.getSlotChannels()[selectedSlot];
    }

    private int getActiveSingleSlot() {
        return (singleZoomSlot >= 0) ? singleZoomSlot : selectedSlot;
    }

    private int resolveEffectiveStreamType(int slot) {
        int ch = configManager.getSlotChannels()[slot];
        int mode = configManager.getChannelQualityMode(ch);
        if (mode == AppConfigManager.QUALITY_FIXED_SD) return 1;
        if (mode == AppConfigManager.QUALITY_FIXED_HD) return 0;

        int layout = configManager.getLayoutMode();
        boolean isPrimarySingle = inPipMode
                || (singleZoomSlot == slot)
                || (layout == AppConfigManager.LAYOUT_1 && slot == 0)
                || (layout == AppConfigManager.LAYOUT_1_PLUS_5 && slot == 0);
        boolean isPinchZoomedHd = tiles[slot].getZoomFactor() >= 1.5f;
        return (isPrimarySingle || isPinchZoomedHd) ? 0 : 1;
    }

    private void selectLayoutMode(int mode) {
        singleZoomSlot = -1;
        configManager.setLayoutMode(mode);
        int visibleLimit = AppConfigManager.getVisibleSlotCountForLayout(mode);
        if (selectedSlot >= visibleLimit) {
            selectedSlot = 0;
        }
        refreshAllViews();
    }

    private void toggleCameraList() {
        cameraListExpanded = !cameraListExpanded;
        updateCameraListVisibility();
    }

    private void updateCameraListVisibility() {
        if (fullscreenMode || inPipMode) {
            cameraListPanel.setVisibility(View.GONE);
            return;
        }
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        if (!landscape) {
            cameraListPanel.setVisibility(View.GONE);
            return;
        }
        if (cameraListExpanded) {
            cameraListPanel.setVisibility(View.VISIBLE);
            cameraListScroll.setVisibility(View.VISIBLE);
            if (landscapeListTogglePill != null) {
                UiKit.stylePillWithIcon(landscapeListTogglePill, true);
            }
        } else {
            cameraListPanel.setVisibility(View.GONE);
            if (landscapeListTogglePill != null) {
                UiKit.stylePillWithIcon(landscapeListTogglePill, false);
            }
        }
    }

    private void selectOrReplaceChannelFromList(int targetChannel) {
        int[] slotChannels = configManager.getSlotChannels();
        int layout = configManager.getLayoutMode();
        int visibleCount = (singleZoomSlot >= 0) ? 1 : AppConfigManager.getVisibleSlotCountForLayout(layout);

        int existingSlot = -1;
        if (singleZoomSlot >= 0) {
            if (slotChannels[singleZoomSlot] == targetChannel) {
                existingSlot = singleZoomSlot;
            }
        } else {
            for (int i = 0; i < visibleCount; i++) {
                if (slotChannels[i] == targetChannel) {
                    existingSlot = i;
                    break;
                }
            }
        }

        if (existingSlot >= 0) {
            selectedSlot = existingSlot;
            channelPaused[targetChannel] = false;
        } else {
            int slotToReplace = (singleZoomSlot >= 0) ? singleZoomSlot : selectedSlot;
            int oldChannel = slotChannels[slotToReplace];
            for (int i = 0; i < TOTAL_CHANNELS; i++) {
                if (slotChannels[i] == targetChannel) {
                    slotChannels[i] = oldChannel;
                    break;
                }
            }
            slotChannels[slotToReplace] = targetChannel;
            selectedSlot = slotToReplace;
            channelPaused[targetChannel] = false;
            configManager.saveSlotChannels();
        }
        refreshAllViews();
    }

    private void resetDefaultSlotsPreset() {
        stopTourIfRunning(false);
        configManager.resetDefaultSlots();
        for (int i = 0; i < TOTAL_CHANNELS; i++) {
            channelPaused[i] = false;
        }
        singleZoomSlot = -1;
        selectedSlot = 0;
        refreshAllViews();
        Toast.makeText(this, "Ordem padrão (Canais 1 a 16) restaurada!", Toast.LENGTH_SHORT).show();
    }

    private void applySavedMosaic(AppConfigManager.SavedMosaic mosaic) {
        stopTourIfRunning(false);
        int[] slots = configManager.getSlotChannels();
        System.arraycopy(mosaic.slotChannels, 0, slots, 0, TOTAL_CHANNELS);
        configManager.saveSlotChannels();
        configManager.setLayoutMode(mosaic.layoutMode);
        singleZoomSlot = -1;
        selectedSlot = 0;
        refreshAllViews();
        Toast.makeText(this, "Mosaico \"" + mosaic.name + "\" aplicado!", Toast.LENGTH_SHORT).show();
    }

    private void toggleTourMode() {
        if (tourRunning) {
            stopTourIfRunning(true);
            Toast.makeText(this, "Ronda automática encerrada", Toast.LENGTH_SHORT).show();
        } else {
            int[] slots = configManager.getSlotChannels();
            preTourSlotsBackup = new int[TOTAL_CHANNELS];
            System.arraycopy(slots, 0, preTourSlotsBackup, 0, TOTAL_CHANNELS);
            tourRunning = true;
            tourSingleChannelCursor = getSelectedChannel();
            tourGridPageOffset = 0;
            tourHandler.removeCallbacks(tourTickRunnable);
            tourHandler.postDelayed(tourTickRunnable, configManager.getTourIntervalSec() * 1000L);
            if (btnTourIcon != null) UiKit.styleIconButton(btnTourIcon, true);
            if (btnTourPill != null) UiKit.stylePillWithIcon(btnTourPill, true);
            Toast.makeText(this, "Ronda iniciada (troca a cada " + configManager.getTourIntervalSec() + "s)", Toast.LENGTH_SHORT).show();
        }
    }

    private void stopTourIfRunning(boolean restoreOriginalSlots) {
        if (!tourRunning) return;
        tourRunning = false;
        tourHandler.removeCallbacks(tourTickRunnable);
        if (restoreOriginalSlots && preTourSlotsBackup != null) {
            System.arraycopy(preTourSlotsBackup, 0, configManager.getSlotChannels(), 0, TOTAL_CHANNELS);
            refreshAllViews();
        }
        preTourSlotsBackup = null;
        if (btnTourIcon != null) UiKit.styleIconButton(btnTourIcon, false);
        if (btnTourPill != null) UiKit.stylePillWithIcon(btnTourPill, false);
    }

    private void advanceTourStep() {
        int[] slots = configManager.getSlotChannels();
        int layout = configManager.getLayoutMode();
        if (singleZoomSlot >= 0 || layout == AppConfigManager.LAYOUT_1) {
            int activeSlot = (singleZoomSlot >= 0) ? singleZoomSlot : 0;
            tourSingleChannelCursor = (tourSingleChannelCursor + 1) % TOTAL_CHANNELS;
            slots[activeSlot] = tourSingleChannelCursor;
            channelPaused[tourSingleChannelCursor] = false;
            refreshAllViews();
        } else {
            int count = AppConfigManager.getVisibleSlotCountForLayout(layout);
            tourGridPageOffset = (tourGridPageOffset + count) % TOTAL_CHANNELS;
            for (int i = 0; i < count; i++) {
                int ch = (tourGridPageOffset + i) % TOTAL_CHANNELS;
                slots[i] = ch;
                channelPaused[ch] = false;
            }
            refreshAllViews();
        }
    }

    private void toggleTelemetryOverlay() {
        boolean next = !configManager.isShowTelemetry();
        configManager.setShowTelemetry(next);
        for (int i = 0; i < TOTAL_CHANNELS; i++) {
            tiles[i].setShowTelemetry(next);
        }
        if (btnTelemetryPill != null) {
            UiKit.stylePillWithIcon(btnTelemetryPill, next);
        }
        Toast.makeText(this, next ? "Telemetria HUD ativada" : "Telemetria HUD ocultada", Toast.LENGTH_SHORT).show();
    }

    private void toggleChannelPause(int channelIdx) {
        if (channelIdx < 0 || channelIdx >= TOTAL_CHANNELS) return;
        channelPaused[channelIdx] = !channelPaused[channelIdx];
        refreshAllViews();
    }

    private void toggleAllChannelsPause() {
        int[] slotChannels = configManager.getSlotChannels();
        int layout = configManager.getLayoutMode();
        int limit = (singleZoomSlot >= 0) ? 1 : AppConfigManager.getVisibleSlotCountForLayout(layout);

        boolean anyActive = false;
        for (int i = 0; i < limit; i++) {
            int slot = (singleZoomSlot >= 0) ? singleZoomSlot : i;
            if (!channelPaused[slotChannels[slot]]) {
                anyActive = true;
                break;
            }
        }

        if (anyActive) {
            for (int ch = 0; ch < TOTAL_CHANNELS; ch++) {
                channelPaused[ch] = true;
            }
        } else {
            for (int i = 0; i < limit; i++) {
                int slot = (singleZoomSlot >= 0) ? singleZoomSlot : i;
                channelPaused[slotChannels[slot]] = false;
            }
        }
        refreshAllViews();
    }

    private int nextQualityMode(int current) {
        if (current == AppConfigManager.QUALITY_DYNAMIC_AUTO) return AppConfigManager.QUALITY_FIXED_SD;
        if (current == AppConfigManager.QUALITY_FIXED_SD) return AppConfigManager.QUALITY_FIXED_HD;
        return AppConfigManager.QUALITY_DYNAMIC_AUTO;
    }

    private String qualityModeLabel(int mode) {
        if (mode == AppConfigManager.QUALITY_FIXED_SD) return "SD";
        if (mode == AppConfigManager.QUALITY_FIXED_HD) return "HD";
        return "Auto";
    }

    private void applyFullscreenQualityMode(int mode) {
        resetFullscreenHudTimer();
        boolean singleTarget = (singleZoomSlot >= 0 || configManager.getLayoutMode() == AppConfigManager.LAYOUT_1);
        if (singleTarget) {
            int slot = getActiveSingleSlot();
            int ch = configManager.getSlotChannels()[slot];
            configManager.setChannelQualityMode(ch, mode);
            refreshAllViews();
            Toast.makeText(this,
                    configManager.getChannelDisplayName(ch, true) + ": " + qualityModeLabel(mode),
                    Toast.LENGTH_SHORT).show();
        } else {
            configManager.setAllChannelsQualityMode(mode);
            refreshAllViews();
            String msg = (mode == AppConfigManager.QUALITY_FIXED_SD)
                    ? "Qualidade em Tela Cheia: SD Fixo"
                    : (mode == AppConfigManager.QUALITY_FIXED_HD
                        ? "Qualidade em Tela Cheia: HD Fixo"
                        : "Qualidade em Tela Cheia: Dinâmico Auto");
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        }
    }

    private void cycleChannelQualityMode(int channelIdx) {
        if (channelIdx < 0 || channelIdx >= TOTAL_CHANNELS) return;
        int next = nextQualityMode(configManager.getChannelQualityMode(channelIdx));
        configManager.setChannelQualityMode(channelIdx, next);
        refreshAllViews();
        Toast.makeText(this, configManager.getChannelDisplayName(channelIdx, true) + ": " + qualityModeLabel(next), Toast.LENGTH_SHORT).show();
    }

    private boolean areAllChannelsSameQuality() {
        int first = configManager.getChannelQualityMode(0);
        for (int i = 1; i < TOTAL_CHANNELS; i++) {
            if (configManager.getChannelQualityMode(i) != first) {
                return false;
            }
        }
        return true;
    }

    private void cycleAllChannelsQualityMode() {
        int next;
        if (!areAllChannelsSameQuality()) {
            next = AppConfigManager.QUALITY_DYNAMIC_AUTO;
        } else {
            next = nextQualityMode(configManager.getChannelQualityMode(0));
        }
        configManager.setAllChannelsQualityMode(next);
        refreshAllViews();

        String desc;
        if (next == AppConfigManager.QUALITY_DYNAMIC_AUTO) {
            desc = "Todas as câmeras em Dinâmico Auto (HD ao ampliar, SD na grade)";
        } else if (next == AppConfigManager.QUALITY_FIXED_SD) {
            desc = "Todas as câmeras em SD Fixo (Sub Stream leve)";
        } else {
            desc = "Todas as câmeras em HD Fixo (Main Stream alta definição)";
        }
        Toast.makeText(this, desc, Toast.LENGTH_SHORT).show();
    }

    private void enterPipMode() {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                PictureInPictureParams params = new PictureInPictureParams.Builder()
                        .setAspectRatio(new Rational(16, 9))
                        .build();
                enterPictureInPictureMode(params);
            } catch (Exception e) {
                Toast.makeText(this, "Modo PiP indisponível neste dispositivo.", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        this.inPipMode = isInPictureInPictureMode;
        if (splashOverlayView != null && isInPictureInPictureMode) {
            splashOverlayView.dismissImmediately();
        }
        if (isInPictureInPictureMode) {
            topBarContainer.setVisibility(View.GONE);
            bottomBarContainer.setVisibility(View.GONE);
            cameraListPanel.setVisibility(View.GONE);
            floatingHudContainer.setVisibility(View.GONE);
            shareQuickBanner.setVisibility(View.GONE);
        } else {
            if (!fullscreenMode) {
                topBarContainer.setVisibility(View.VISIBLE);
                bottomBarContainer.setVisibility(View.VISIBLE);
                updateCameraListVisibility();
            } else {
                showAndScheduleFloatingHud();
            }
        }
        for (int i = 0; i < TOTAL_CHANNELS; i++) {
            tiles[i].setPipMinimalMode(inPipMode);
        }
        applySafePadding();
        refreshAllViews();
    }

    private void setFullscreenMode(boolean enable) {
        this.fullscreenMode = enable;
        hudTimerHandler.removeCallbacks(hideFloatingHudRunnable);

        if (enable) {
            topBarContainer.setVisibility(View.GONE);
            bottomBarContainer.setVisibility(View.GONE);
            cameraListPanel.setVisibility(View.GONE);
            applySafePadding();
            enterSystemImmersiveFullscreen();
            showAndScheduleFloatingHud();
        } else {
            floatingHudContainer.animate().cancel();
            floatingHudContainer.setVisibility(View.GONE);
            topBarContainer.setVisibility(View.VISIBLE);
            bottomBarContainer.setVisibility(View.VISIBLE);
            exitSystemImmersiveFullscreen();
            applySafePadding();
            updateCameraListVisibility();
        }
        refreshAllViews();
    }

    private void showAndScheduleFloatingHud() {
        if (!fullscreenMode || inPipMode || floatingHudContainer == null) return;
        floatingHudContainer.animate().cancel();
        floatingHudContainer.setAlpha(0.88f);
        floatingHudContainer.setVisibility(View.VISIBLE);
        hudTimerHandler.removeCallbacks(hideFloatingHudRunnable);
        hudTimerHandler.postDelayed(hideFloatingHudRunnable, FULLSCREEN_HUD_TIMEOUT_MS);
    }

    private void resetFullscreenHudTimer() {
        if (fullscreenMode && !inPipMode) {
            showAndScheduleFloatingHud();
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (fullscreenMode && !inPipMode && (ev.getActionMasked() == MotionEvent.ACTION_DOWN
                || ev.getActionMasked() == MotionEvent.ACTION_MOVE)) {
            showAndScheduleFloatingHud();
        }
        return super.dispatchTouchEvent(ev);
    }

    private void enterSystemImmersiveFullscreen() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    private void exitSystemImmersiveFullscreen() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        }
    }

    private void refreshAllViews() {
        int currentLayout = configManager.getLayoutMode();
        for (int i = 0; i < layoutModes.length; i++) {
            boolean active = (singleZoomSlot < 0 && currentLayout == layoutModes[i]);
            styleSegmentedLayoutButton(layoutButtons[i], active);
        }

        rebuildCameraGridCells();

        int visibleLimit = AppConfigManager.getVisibleSlotCountForLayout(currentLayout);
        boolean useCompactTileHeader = !inPipMode && (singleZoomSlot < 0 && currentLayout >= 9);
        boolean isSingleFocus = inPipMode || singleZoomSlot >= 0 || currentLayout == AppConfigManager.LAYOUT_1 || fullscreenMode;
        int[] slotChannels = configManager.getSlotChannels();
        boolean preserveAspect = configManager.isPreserveAspectRatio();
        boolean showTele = configManager.isShowTelemetry();

        for (int slot = 0; slot < TOTAL_CHANNELS; slot++) {
            CameraTileView tile = tiles[slot];
            boolean isVisible;
            if (inPipMode || singleZoomSlot >= 0) {
                isVisible = (slot == getActiveSingleSlot());
            } else {
                isVisible = (slot < visibleLimit);
            }
            tile.setSelectedTile(slot == selectedSlot);
            tile.setCompactMode(useCompactTileHeader);
            tile.setSingleFocusMode(isSingleFocus);
            tile.setPreserveAspectRatio(preserveAspect);
            tile.setShowTelemetry(showTele);

            int ch = slotChannels[slot];
            int qMode = configManager.getChannelQualityMode(ch);
            int effType = resolveEffectiveStreamType(slot);
            boolean isPriority = (slot == getActiveSingleSlot());
            tile.bindChannel(ch, effType, qMode, channelPaused[ch], isVisible, isPriority);
        }

        updateCameraListRows();
        refreshCameraListSheetRows();
        updateBottomAndFloatingControls();
    }

    private void rebuildCameraGridCells() {
        gridRowsContainer.removeAllViews();
        for (int i = 0; i < TOTAL_CHANNELS; i++) {
            if (tiles[i].getParent() != null) {
                ((ViewGroup) tiles[i].getParent()).removeView(tiles[i]);
            }
        }

        if (inPipMode || singleZoomSlot >= 0) {
            CameraTileView singleTile = tiles[getActiveSingleSlot()];
            singleTile.setVisibility(View.VISIBLE);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            if (!inPipMode) {
                lp.setMargins(dp(2), dp(2), dp(2), dp(2));
            }
            gridRowsContainer.addView(singleTile, lp);
            return;
        }

        int layoutCount = configManager.getLayoutMode();
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        if (layoutCount == AppConfigManager.LAYOUT_1_PLUS_5) {
            buildOnePlusFiveGrid(landscape);
            return;
        }

        int rows;
        int cols;
        if (layoutCount == AppConfigManager.LAYOUT_1) {
            rows = 1; cols = 1;
        } else if (layoutCount == AppConfigManager.LAYOUT_4) {
            rows = 2; cols = 2;
        } else if (layoutCount == AppConfigManager.LAYOUT_6) {
            rows = landscape ? 2 : 3;
            cols = landscape ? 3 : 2;
        } else if (layoutCount == AppConfigManager.LAYOUT_9) {
            rows = 3; cols = 3;
        } else {
            rows = 4; cols = 4;
        }

        int slotIdx = 0;
        for (int r = 0; r < rows; r++) {
            LinearLayout rowLayout = new LinearLayout(this);
            rowLayout.setOrientation(LinearLayout.HORIZONTAL);
            gridRowsContainer.addView(rowLayout, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            for (int c = 0; c < cols; c++) {
                if (slotIdx < layoutCount && slotIdx < TOTAL_CHANNELS) {
                    CameraTileView tile = tiles[slotIdx++];
                    tile.setVisibility(View.VISIBLE);
                    LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                    cellLp.setMargins(dp(2), dp(2), dp(2), dp(2));
                    rowLayout.addView(tile, cellLp);
                }
            }
        }
    }

    private void buildOnePlusFiveGrid(boolean landscape) {
        if (landscape) {
            LinearLayout topRow = new LinearLayout(this);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            gridRowsContainer.addView(topRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 2.0f));

            tiles[0].setVisibility(View.VISIBLE);
            LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 2.0f);
            heroLp.setMargins(dp(2), dp(2), dp(2), dp(2));
            topRow.addView(tiles[0], heroLp);

            LinearLayout rightCol = new LinearLayout(this);
            rightCol.setOrientation(LinearLayout.VERTICAL);
            topRow.addView(rightCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f));
            for (int i = 1; i <= 2; i++) {
                tiles[i].setVisibility(View.VISIBLE);
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
                cLp.setMargins(dp(2), dp(2), dp(2), dp(2));
                rightCol.addView(tiles[i], cLp);
            }

            LinearLayout bottomRow = new LinearLayout(this);
            bottomRow.setOrientation(LinearLayout.HORIZONTAL);
            gridRowsContainer.addView(bottomRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));
            for (int i = 3; i <= 5; i++) {
                tiles[i].setVisibility(View.VISIBLE);
                LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                bLp.setMargins(dp(2), dp(2), dp(2), dp(2));
                bottomRow.addView(tiles[i], bLp);
            }
        } else {
            tiles[0].setVisibility(View.VISIBLE);
            LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.65f);
            heroLp.setMargins(dp(2), dp(2), dp(2), dp(2));
            gridRowsContainer.addView(tiles[0], heroLp);

            LinearLayout midRow = new LinearLayout(this);
            midRow.setOrientation(LinearLayout.HORIZONTAL);
            gridRowsContainer.addView(midRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));
            for (int i = 1; i <= 2; i++) {
                tiles[i].setVisibility(View.VISIBLE);
                LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                mLp.setMargins(dp(2), dp(2), dp(2), dp(2));
                midRow.addView(tiles[i], mLp);
            }

            LinearLayout botRow = new LinearLayout(this);
            botRow.setOrientation(LinearLayout.HORIZONTAL);
            gridRowsContainer.addView(botRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));
            for (int i = 3; i <= 5; i++) {
                tiles[i].setVisibility(View.VISIBLE);
                LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                bLp.setMargins(dp(2), dp(2), dp(2), dp(2));
                botRow.addView(tiles[i], bLp);
            }
        }
    }

    private void updateCameraListRows() {
        if (listRowViews[0] == null) return;
        bindChannelRowWidgets(listRowViews, listRowDotDrawables, listRowTitles, listRowBadges, listRowPauseBtns);
    }

    private void updateBottomAndFloatingControls() {
        if (selectedInfoLabel == null) return;
        int selCh = getSelectedChannel();
        boolean selPaused = channelPaused[selCh];
        int selMode = configManager.getChannelQualityMode(selCh);
        int effType = resolveEffectiveStreamType(selectedSlot);
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        String chLabel = configManager.getChannelDisplayName(selCh, true);
        String streamSuffix = selPaused
                ? " · Pausada"
                : (" · " + (selMode == AppConfigManager.QUALITY_DYNAMIC_AUTO ? "Auto " : "") + (effType == 0 ? "HD" : "SD"));
        selectedInfoLabel.setText(chLabel + streamSuffix);

        if (btnPauseSinglePill != null) {
            btnPauseSinglePill.setTag(selPaused ? R.drawable.ic_play : R.drawable.ic_pause);
            UiKit.updatePillText(btnPauseSinglePill, selPaused ? "Ativar" : "Pausar");
            UiKit.stylePillWithIcon(btnPauseSinglePill, selPaused);
        }

        if (btnPauseAllPill != null) {
            int[] slotChannels = configManager.getSlotChannels();
            int limit = (singleZoomSlot >= 0) ? 1 : AppConfigManager.getVisibleSlotCountForLayout(configManager.getLayoutMode());
            boolean anyActive = false;
            for (int i = 0; i < limit; i++) {
                int slot = (singleZoomSlot >= 0) ? singleZoomSlot : i;
                if (!channelPaused[slotChannels[slot]]) {
                    anyActive = true;
                    break;
                }
            }
            btnPauseAllPill.setTag(anyActive ? R.drawable.ic_pause : R.drawable.ic_play);
            UiKit.updatePillText(btnPauseAllPill, "Todas");
            UiKit.stylePillWithIcon(btnPauseAllPill, !anyActive);
        }

        if (btnQualitySinglePill != null) {
            btnQualitySinglePill.setTag(selMode == AppConfigManager.QUALITY_DYNAMIC_AUTO ? R.drawable.ic_bolt : 0);
            UiKit.updatePillText(btnQualitySinglePill, landscape ? ("Esta: " + qualityModeLabel(selMode)) : qualityModeLabel(selMode));
            UiKit.stylePillWithIcon(btnQualitySinglePill, selMode != AppConfigManager.QUALITY_FIXED_SD);
        }

        boolean allSame = areAllChannelsSameQuality();
        int globalMode = allSame ? configManager.getChannelQualityMode(0) : selMode;
        if (btnQualityAllPill != null) {
            if (landscape) {
                btnQualityAllPill.setText(allSame ? ("Todas: " + qualityModeLabel(globalMode)) : "Todas: Misto");
                styleCompactTextPill(btnQualityAllPill, allSame && globalMode != AppConfigManager.QUALITY_FIXED_SD);
            } else {
                btnQualityAllPill.setText(allSame ? ("Todas: " + qualityModeLabel(globalMode)) : "Todas");
                styleCompactTextPill(btnQualityAllPill, allSame && globalMode != AppConfigManager.QUALITY_FIXED_SD);
            }
        }

        if (floatingQualSdBtn != null && floatingQualHdBtn != null && floatingQualAutoBtn != null) {
            int[] slotChannels = configManager.getSlotChannels();
            boolean singleTarget = (singleZoomSlot >= 0 || configManager.getLayoutMode() == AppConfigManager.LAYOUT_1);
            int targetSlot = singleTarget ? getActiveSingleSlot() : selectedSlot;
            int hudMode = singleTarget
                    ? configManager.getChannelQualityMode(slotChannels[targetSlot])
                    : globalMode;
            int hudEffType = resolveEffectiveStreamType(targetSlot);

            styleFloatingHudPillButton(floatingQualSdBtn, hudMode == AppConfigManager.QUALITY_FIXED_SD);
            styleFloatingHudPillButton(floatingQualHdBtn, hudMode == AppConfigManager.QUALITY_FIXED_HD);
            UiKit.updatePillText(
                    floatingQualAutoBtn,
                    hudMode == AppConfigManager.QUALITY_DYNAMIC_AUTO
                            ? ("Auto (" + (hudEffType == 0 ? "HD" : "SD") + ")")
                            : "Auto");
            UiKit.stylePillWithIcon(floatingQualAutoBtn, hudMode == AppConfigManager.QUALITY_DYNAMIC_AUTO);
        }

        lastRecVisualActive = null;
        lastRecVisualSec = -1;
        updateRecordButtonVisual();
    }

    private void updateRecordButtonVisual() {
        CameraTileView tile = tiles[selectedSlot];
        boolean rec = tile.isRecordingMp4();
        int elapsed = rec ? tile.getRecordingElapsedSecondsIfRecording() : -1;

        if (lastRecVisualActive != null && lastRecVisualActive == rec && (!rec || elapsed == lastRecVisualSec)) {
            return;
        }
        lastRecVisualActive = rec;
        lastRecVisualSec = elapsed;

        if (recTriggerContainer != null) {
            if (rec) {
                GradientDrawable bg = new GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{0xFF7F1D1D, 0xFF450A0A});
                bg.setCornerRadius(dp(25));
                bg.setStroke(dp(1.5f), UiKit.RED);
                recTriggerContainer.setBackground(bg);

                recTriggerRing.setBackground(createRingDrawable(UiKit.RED_TEXT));
                FrameLayout.LayoutParams inLp = (FrameLayout.LayoutParams) recTriggerInner.getLayoutParams();
                inLp.width = dp(7);
                inLp.height = dp(7);
                recTriggerInner.setLayoutParams(inLp);
                recTriggerInner.setBackground(UiKit.roundRect(UiKit.RED_TEXT, 0, 0, dp(2)));

                int sec = Math.max(0, elapsed);
                recTriggerLabel.setText(String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60));
                recTriggerLabel.setTextColor(UiKit.RED_TEXT);
            } else {
                GradientDrawable bg = new GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{0xFF132A22, 0xFF0C1C16});
                bg.setCornerRadius(dp(25));
                bg.setStroke(dp(1.5f), 0x8C34D399);
                recTriggerContainer.setBackground(bg);

                recTriggerRing.setBackground(createRingDrawable(UiKit.INK));
                FrameLayout.LayoutParams inLp = (FrameLayout.LayoutParams) recTriggerInner.getLayoutParams();
                inLp.width = dp(8);
                inLp.height = dp(8);
                recTriggerInner.setLayoutParams(inLp);
                GradientDrawable dot = new GradientDrawable();
                dot.setShape(GradientDrawable.OVAL);
                dot.setColor(UiKit.RED);
                recTriggerInner.setBackground(dot);

                recTriggerLabel.setText("MP4");
                recTriggerLabel.setTextColor(UiKit.INK);
            }
        }

        if (btnRecordMp4Landscape != null) {
            if (rec) {
                int sec = Math.max(0, elapsed);
                btnRecordMp4Landscape.setTag(0);
                UiKit.updatePillText(btnRecordMp4Landscape, String.format(Locale.US, "Parar %02d:%02d", sec / 60, sec % 60));
                btnRecordMp4Landscape.setBackground(UiKit.roundRect(UiKit.RED_BG, UiKit.RED, dp(1), dp(9)));
                TextView lbl = btnRecordMp4Landscape.findViewWithTag("label");
                if (lbl != null) lbl.setTextColor(UiKit.RED_TEXT);
            } else {
                btnRecordMp4Landscape.setTag(R.drawable.ic_play);
                UiKit.updatePillText(btnRecordMp4Landscape, "MP4");
                UiKit.stylePillWithIcon(btnRecordMp4Landscape, false);
            }
        }
    }

    private void captureSnapshotOfSlot(int slotIdx) {
        if (slotIdx < 0 || slotIdx >= TOTAL_CHANNELS) return;
        CameraTileView tile = tiles[slotIdx];
        Bitmap bmp = tile.captureSnapshotBitmap();
        if (bmp == null) {
            Toast.makeText(this, "Aguarde a câmera estar ao vivo para capturar foto.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            int ch = configManager.getSlotChannels()[slotIdx];
            String timeStamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            String fileName = "OpenVision_CH" + (ch + 1) + "_" + timeStamp + ".jpg";

            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            if (Build.VERSION.SDK_INT >= 29) {
                values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/OpenVisionDVR");
            }

            Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri != null) {
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out != null) {
                        bmp.compress(Bitmap.CompressFormat.JPEG, 95, out);
                    }
                }
                showShareQuickBanner("Foto salva · CH" + (ch + 1), uri, "image/jpeg");
            }
        } catch (Exception e) {
            Toast.makeText(this, "Erro ao salvar foto: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        } finally {
            bmp.recycle();
        }
    }

    private void toggleMp4RecordingForSlot(int slotIdx) {
        if (slotIdx < 0 || slotIdx >= TOTAL_CHANNELS) return;
        CameraTileView tile = tiles[slotIdx];
        if (tile.isRecordingMp4()) {
            tile.stopMp4RecordingAsync((uri, fileName, totalSeconds, err) -> {
                lastRecVisualActive = null;
                updateRecordButtonVisual();
                if (uri != null) {
                    int ch = configManager.getSlotChannels()[slotIdx];
                    showShareQuickBanner("MP4 salvo · CH" + (ch + 1) + " (" + totalSeconds + "s)", uri, "video/mp4");
                } else {
                    Toast.makeText(this, err != null ? err : "Erro ao salvar MP4", Toast.LENGTH_SHORT).show();
                }
            });
        } else {
            boolean started = tile.startMp4Recording();
            lastRecVisualActive = null;
            updateRecordButtonVisual();
            if (started) {
                Toast.makeText(this, "Gravando MP4 (com os últimos 10s incluídos)...", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Aguarde o vídeo conectar antes de gravar MP4.", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void showCameraContextMenu(int slotIdx) {
        int ch = configManager.getSlotChannels()[slotIdx];
        String name = configManager.getChannelDisplayName(ch, false);
        boolean isZoomed = (singleZoomSlot == slotIdx);
        boolean isRec = tiles[slotIdx].isRecordingMp4();
        boolean isPaused = channelPaused[ch];
        boolean preserve = configManager.isPreserveAspectRatio();

        LinearLayout sheet = UiKit.createSheetContainer(this);
        final Dialog[] dlgRef = new Dialog[1];

        sheet.addView(UiKit.createSheetHeader(
                this,
                name,
                "Ações rápidas do canal",
                R.drawable.ic_close,
                v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); }));

        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);

        addContextActionRow(list, R.drawable.ic_zoom, isZoomed ? "Restaurar Grade" : "Ampliar Câmera Única", () -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            onTileDoubleTapped(slotIdx);
        });
        addContextActionRow(list, fullscreenMode ? R.drawable.ic_minimize : R.drawable.ic_fullscreen,
                fullscreenMode ? "Sair da Tela Cheia" : "Entrar em Tela Cheia", () -> {
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    setFullscreenMode(!fullscreenMode);
                });
        addContextActionRow(list, R.drawable.ic_bolt, "Qualidade: Dinâmico Auto (HD ao ampliar)", () -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            configManager.setChannelQualityMode(ch, AppConfigManager.QUALITY_DYNAMIC_AUTO);
            refreshAllViews();
        });
        addContextActionRow(list, R.drawable.ic_sliders, "Qualidade: SD Fixo (Leve 4G)", () -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            configManager.setChannelQualityMode(ch, AppConfigManager.QUALITY_FIXED_SD);
            refreshAllViews();
        });
        addContextActionRow(list, R.drawable.ic_sliders, "Qualidade: HD Fixo (Alta Definição)", () -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            configManager.setChannelQualityMode(ch, AppConfigManager.QUALITY_FIXED_HD);
            refreshAllViews();
        });
        addContextActionRow(list, R.drawable.ic_camera, "Capturar Foto e Compartilhar", () -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            captureSnapshotOfSlot(slotIdx);
        });
        addContextActionRow(list, R.drawable.ic_play, isRec ? "Parar Gravação MP4" : "Gravar MP4 (-10s pré-evento)", () -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            toggleMp4RecordingForSlot(slotIdx);
        });
        addContextActionRow(list, R.drawable.ic_edit, "Renomear Câmera", () -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            promptRenameChannel(ch);
        });
        addContextActionRow(list, R.drawable.ic_fullscreen,
                preserve ? "Proporção: Preencher Tela" : "Proporção: Original (Sem Distorção)", () -> {
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    configManager.setPreserveAspectRatio(!preserve);
                    refreshAllViews();
                });
        addContextActionRow(list, isPaused ? R.drawable.ic_play : R.drawable.ic_pause,
                isPaused ? "Ativar Câmera" : "Pausar Câmera", () -> {
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    toggleChannelPause(ch);
                });

        scroll.addView(list);
        int maxH = Math.round(getResources().getDisplayMetrics().heightPixels * 0.62f);
        sheet.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        dlgRef[0] = UiKit.createBottomSheetDialog(this, sheet);
        dlgRef[0].show();
    }

    private void addContextActionRow(LinearLayout parent, int iconRes, String label, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(44));
        row.setPadding(dp(12), dp(9), dp(12), dp(9));
        row.setBackground(UiKit.roundRect(UiKit.ROW_BG, UiKit.HAIRLINE, dp(1), dp(11)));

        ImageView ico = new ImageView(this);
        ico.setImageDrawable(UiKit.tintedDrawable(this, iconRes, UiKit.EMERALD, dp(17)));
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        iLp.rightMargin = dp(10);
        row.addView(ico, iLp);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(UiKit.INK);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rLp.bottomMargin = dp(6);
        parent.addView(row, rLp);
    }

    private void promptRenameChannel(int chIdx) {
        LinearLayout sheet = UiKit.createSheetContainer(this);
        final Dialog[] dlgRef = new Dialog[1];

        sheet.addView(UiKit.createSheetHeader(
                this,
                "Renomear Canal " + (chIdx + 1),
                "Nome exibido na grade e na lista",
                R.drawable.ic_close,
                v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); }));

        EditText input = createStyledInput(configManager.getCustomChannelName(chIdx), "Ex: Caixa, Entrada, Depósito...", InputType.TYPE_CLASS_TEXT);
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        inLp.bottomMargin = dp(12);
        sheet.addView(input, inLp);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView resetBtn = createSheetButton("Padrão", false, v -> {
            configManager.setCustomChannelName(chIdx, "");
            for (int i = 0; i < TOTAL_CHANNELS; i++) tiles[i].refreshChannelTitleAndBadges();
            updateCameraListRows();
            updateBottomAndFloatingControls();
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        rLp.rightMargin = dp(8);
        btnRow.addView(resetBtn, rLp);

        TextView saveBtn = createSheetButton("Salvar", true, v -> {
            configManager.setCustomChannelName(chIdx, input.getText().toString());
            for (int i = 0; i < TOTAL_CHANNELS; i++) tiles[i].refreshChannelTitleAndBadges();
            updateCameraListRows();
            updateBottomAndFloatingControls();
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        btnRow.addView(saveBtn, new LinearLayout.LayoutParams(0, dp(44), 1.4f));

        sheet.addView(btnRow);
        dlgRef[0] = UiKit.createBottomSheetDialog(this, sheet);
        dlgRef[0].show();
    }

    private void promptSaveMosaic() {
        LinearLayout sheet = UiKit.createSheetContainer(this);
        final Dialog[] dlgRef = new Dialog[1];

        sheet.addView(UiKit.createSheetHeader(
                this,
                "Salvar Mosaico Atual",
                "Salva a ordem atual dos canais e o layout",
                R.drawable.ic_close,
                v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); }));

        EditText input = createStyledInput("", "Ex: Entrada e Garagem", InputType.TYPE_CLASS_TEXT);
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        inLp.bottomMargin = dp(12);
        sheet.addView(input, inLp);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView cancelBtn = createSheetButton("Cancelar", false, v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        cLp.rightMargin = dp(8);
        btnRow.addView(cancelBtn, cLp);

        TextView saveBtn = createSheetButton("Salvar Mosaico", true, v -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) name = "Mosaico " + (configManager.getSavedMosaics().size() + 1);
            configManager.addSavedMosaic(name, configManager.getLayoutMode(), configManager.getSlotChannels());
            rebuildSavedMosaicsBar();
            Toast.makeText(this, "Mosaico \"" + name + "\" salvo!", Toast.LENGTH_SHORT).show();
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        btnRow.addView(saveBtn, new LinearLayout.LayoutParams(0, dp(44), 1.4f));

        sheet.addView(btnRow);
        dlgRef[0] = UiKit.createBottomSheetDialog(this, sheet);
        dlgRef[0].show();
    }

    private void showMultiDvrDialog() {
        List<AppConfigManager.DvrProfile> profiles = configManager.getDvrProfiles();
        AppConfigManager.DvrProfile active = configManager.getActiveDvrProfile();

        LinearLayout sheet = UiKit.createSheetContainer(this);
        final Dialog[] dlgRef = new Dialog[1];

        LinearLayout header = UiKit.createSheetHeader(
                this,
                "Multi-DVR & Sistema",
                "Nuvem P2P + Fallback LAN",
                R.drawable.ic_close,
                v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); });

        TextView connBadge = new TextView(this);
        connBadge.setText(lastKnownConnected ? "● Conectado" : "● Conectando");
        connBadge.setTextColor(lastKnownConnected ? UiKit.SD_TEXT : UiKit.AMBER_TEXT);
        connBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        connBadge.setTypeface(Typeface.DEFAULT_BOLD);
        connBadge.setPadding(dp(8), dp(4), dp(8), dp(4));
        connBadge.setBackground(UiKit.roundRect(
                lastKnownConnected ? UiKit.SD_BG : UiKit.AMBER_BG,
                lastKnownConnected ? UiKit.EMERALD : UiKit.AMBER,
                dp(1), dp(999)));
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cbLp.rightMargin = dp(8);
        header.addView(connBadge, Math.max(0, header.getChildCount() - 1), cbLp);
        sheet.addView(header);

        ScrollView scroll = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);

        // Chips de perfis Multi-DVR
        HorizontalScrollView profHsv = new HorizontalScrollView(this);
        profHsv.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams phLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        phLp.bottomMargin = dp(10);

        LinearLayout profRow = new LinearLayout(this);
        profRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < profiles.size(); i++) {
            final int idx = i;
            AppConfigManager.DvrProfile p = profiles.get(i);
            TextView pChip = createCompactTextPill(p.name, i == configManager.getActiveDvrIndex(), v -> {
                configManager.setActiveDvrIndex(idx);
                AppConfigManager.DvrProfile chosen = configManager.getActiveDvrProfile();
                dvrClient.applyProfile(chosen, true);
                dvrClient.connectAsync();
                for (int s = 0; s < TOTAL_CHANNELS; s++) {
                    if (tiles[s].getVisibility() == View.VISIBLE) {
                        tiles[s].restartStream();
                    }
                }
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                Toast.makeText(this, "Trocado para " + chosen.name, Toast.LENGTH_SHORT).show();
            });
            if (profiles.size() > 1) {
                pChip.setOnLongClickListener(v -> {
                    if (configManager.removeDvrProfile(idx)) {
                        if (dlgRef[0] != null) dlgRef[0].dismiss();
                        Toast.makeText(this, "Perfil removido.", Toast.LENGTH_SHORT).show();
                        showMultiDvrDialog();
                    }
                    return true;
                });
            }
            addWithRightMargin(profRow, pChip, dp(6));
        }
        profHsv.addView(profRow);
        form.addView(profHsv, phLp);

        EditText nameInput = addDialogField(form, "Nome do DVR", active.name, "Ex: Casa, Escritório...", InputType.TYPE_CLASS_TEXT);
        EditText p2pInput = addDialogField(form, "Código Nuvem P2P (opcional)", active.p2pId, "Ex: RSV0000000000000", InputType.TYPE_CLASS_TEXT);

        LinearLayout rowCreds = new LinearLayout(this);
        rowCreds.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout colUser = new LinearLayout(this);
        colUser.setOrientation(LinearLayout.VERTICAL);
        EditText userInput = addDialogField(colUser, "Usuário", active.user, "admin", InputType.TYPE_CLASS_TEXT);
        LinearLayout.LayoutParams cuLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cuLp.rightMargin = dp(8);
        rowCreds.addView(colUser, cuLp);

        LinearLayout colPass = new LinearLayout(this);
        colPass.setOrientation(LinearLayout.VERTICAL);
        EditText passInput = addDialogField(colPass, "Senha", active.pass, "Senha do DVR", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        rowCreds.addView(colPass, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        form.addView(rowCreds);

        LinearLayout rowNet = new LinearLayout(this);
        rowNet.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout colHost = new LinearLayout(this);
        colHost.setOrientation(LinearLayout.VERTICAL);
        EditText hostInput = addDialogField(colHost, "IP / Host Local (opcional)", active.host, "Ex: 192.168.1.100", InputType.TYPE_CLASS_TEXT);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f);
        chLp.rightMargin = dp(8);
        rowNet.addView(colHost, chLp);

        LinearLayout colPort = new LinearLayout(this);
        colPort.setOrientation(LinearLayout.VERTICAL);
        EditText portInput = addDialogField(colPort, "Porta", String.valueOf(active.port), "9000", InputType.TYPE_CLASS_NUMBER);
        rowNet.addView(colPort, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f));
        form.addView(rowNet);

        // Switches modernos em pílula
        UiKit.PillSwitchControl p2pSwitch = UiKit.createToggleRow(this, "Priorizar Nuvem P2P (4G/5G)", active.preferP2p, null);
        LinearLayout.LayoutParams sw1Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sw1Lp.topMargin = dp(4);
        sw1Lp.bottomMargin = dp(6);
        form.addView(p2pSwitch.row, sw1Lp);

        UiKit.PillSwitchControl motionSwitch = UiKit.createToggleRow(this, "Detector de movimento (MOV)", configManager.isMotionDetectionEnabled(), null);
        LinearLayout.LayoutParams sw2Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sw2Lp.bottomMargin = dp(6);
        form.addView(motionSwitch.row, sw2Lp);

        UiKit.PillSwitchControl aspectSwitch = UiKit.createToggleRow(this, "Preservar proporção original", configManager.isPreserveAspectRatio(), null);
        LinearLayout.LayoutParams sw3Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sw3Lp.bottomMargin = dp(12);
        form.addView(aspectSwitch.row, sw3Lp);

        // Botões: + Novo DVR (secundário) | Salvar e Conectar DVR (primário esmeralda)
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        TextView addNewBtn = createSheetButton("+ Novo DVR", false, v -> {
            int port = parsePort(portInput.getText().toString());
            AppConfigManager.DvrProfile novo = new AppConfigManager.DvrProfile(
                    nameInput.getText().toString().trim().isEmpty()
                            ? ("DVR " + (profiles.size() + 1))
                            : nameInput.getText().toString(),
                    p2pInput.getText().toString(),
                    hostInput.getText().toString(),
                    port,
                    userInput.getText().toString(),
                    passInput.getText().toString(),
                    p2pSwitch.isChecked()
            );
            configManager.addDvrProfile(novo);
            dvrClient.applyProfile(novo, true);
            dvrClient.connectAsync();
            for (int i = 0; i < TOTAL_CHANNELS; i++) {
                if (tiles[i].getVisibility() == View.VISIBLE) tiles[i].restartStream();
            }
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            Toast.makeText(this, "Novo DVR adicionado e ativado!", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(0, dp(46), 0.9f);
        addLp.rightMargin = dp(8);
        actions.addView(addNewBtn, addLp);

        TextView saveBtn = createSheetButton("Salvar e Conectar", true, v -> {
            int port = parsePort(portInput.getText().toString());
            AppConfigManager.DvrProfile updated = new AppConfigManager.DvrProfile(
                    nameInput.getText().toString(),
                    p2pInput.getText().toString(),
                    hostInput.getText().toString(),
                    port,
                    userInput.getText().toString(),
                    passInput.getText().toString(),
                    p2pSwitch.isChecked()
            );
            configManager.updateActiveDvrProfile(updated);
            configManager.setMotionDetectionEnabled(motionSwitch.isChecked());
            configManager.setPreserveAspectRatio(aspectSwitch.isChecked());

            dvrClient.applyProfile(updated, true);
            dvrClient.connectAsync();
            refreshAllViews();
            for (int i = 0; i < TOTAL_CHANNELS; i++) {
                if (tiles[i].getVisibility() == View.VISIBLE) tiles[i].restartStream();
            }
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            String targetInfo = !updated.p2pId.isEmpty() ? updated.p2pId : updated.host;
            Toast.makeText(this, updated.isConfigured() ? ("Conectando: " + updated.name + " (" + targetInfo + ")") : "Informe um Código P2P ou IP local do DVR", Toast.LENGTH_SHORT).show();
        });
        actions.addView(saveBtn, new LinearLayout.LayoutParams(0, dp(46), 1.3f));

        form.addView(actions);
        scroll.addView(form);

        int maxH = Math.round(getResources().getDisplayMetrics().heightPixels * 0.72f);
        sheet.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        dlgRef[0] = UiKit.createBottomSheetDialog(this, sheet);
        dlgRef[0].show();
    }

    private int parsePort(String raw) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (Exception ignored) {
            return 9000;
        }
    }

    private EditText createStyledInput(String initial, String hint, int inputType) {
        EditText edt = new EditText(this);
        edt.setText(initial);
        edt.setHint(hint);
        edt.setInputType(inputType);
        edt.setTextColor(UiKit.INK);
        edt.setHintTextColor(0xFF64748B);
        edt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        edt.setSingleLine(true);
        edt.setPadding(dp(12), dp(8), dp(12), dp(8));
        edt.setBackground(UiKit.roundRect(UiKit.INPUT_BG, UiKit.HAIRLINE, dp(1), dp(10)));
        return edt;
    }

    private EditText addDialogField(LinearLayout parent, String labelText, String initialValue, String hint, int inputType) {
        TextView lbl = new TextView(this);
        lbl.setText(labelText);
        lbl.setTextColor(UiKit.MUTED);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        lbl.setTypeface(Typeface.DEFAULT_BOLD);
        lbl.setPadding(0, dp(2), 0, dp(4));
        parent.addView(lbl);

        EditText edt = createStyledInput(initialValue, hint, inputType);
        LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        eLp.bottomMargin = dp(8);
        parent.addView(edt, eLp);
        return edt;
    }

    private TextView createSheetButton(String label, boolean primary, View.OnClickListener onClick) {
        TextView btn = new TextView(this);
        btn.setText(label);
        btn.setTextColor(primary ? UiKit.EMERALD_INK : UiKit.INK);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(primary
                ? UiKit.roundRect(UiKit.EMERALD, UiKit.EMERALD, dp(1), dp(12))
                : UiKit.roundRect(UiKit.SURFACE_2, UiKit.HAIRLINE, dp(1), dp(12)));
        btn.setOnClickListener(onClick);
        return btn;
    }

    @Override
    public void onTileSelected(int slotIndex) {
        this.selectedSlot = slotIndex;
        for (int i = 0; i < TOTAL_CHANNELS; i++) {
            tiles[i].setSelectedTile(i == selectedSlot);
        }
        updateCameraListRows();
        refreshCameraListSheetRows();
        updateBottomAndFloatingControls();
    }

    @Override
    public void onTileDoubleTapped(int slotIndex) {
        this.selectedSlot = slotIndex;
        if (singleZoomSlot == slotIndex) {
            singleZoomSlot = -1;
        } else {
            singleZoomSlot = slotIndex;
        }
        refreshAllViews();
    }

    @Override
    public void onTileLongPressed(int slotIndex) {
        if (!inPipMode) {
            showCameraContextMenu(slotIndex);
        }
    }

    @Override
    public void onTileTogglePause(int slotIndex) {
        toggleChannelPause(configManager.getSlotChannels()[slotIndex]);
    }

    @Override
    public void onTileToggleQuality(int slotIndex) {
        cycleChannelQualityMode(configManager.getSlotChannels()[slotIndex]);
    }

    @Override
    public void onTileZoomChanged(int slotIndex, float zoomFactor) {
        int ch = configManager.getSlotChannels()[slotIndex];
        if (configManager.getChannelQualityMode(ch) == AppConfigManager.QUALITY_DYNAMIC_AUTO) {
            int eff = resolveEffectiveStreamType(slotIndex);
            if (tiles[slotIndex].getStreamType() != eff) {
                refreshAllViews();
            }
        }
    }

    @Override
    public void onDvrConnectionState(boolean connected, String statusText) {
        this.lastKnownConnected = connected;
        this.lastKnownStatusText = statusText;
        if (dvrStatusBadge != null) {
            dvrStatusBadge.setText(statusText);
            dvrStatusBadge.setTextColor(connected ? UiKit.EMERALD : UiKit.AMBER);
        }
        if (dvrStatusDotDrawable != null) {
            dvrStatusDotDrawable.setColor(connected ? UiKit.EMERALD : UiKit.AMBER);
        }
        if (splashOverlayView != null) {
            splashOverlayView.setDvrStatus(connected, dvrClient.getDvrP2pId());
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        ensureMinimumSafeInsets();
        if (!inPipMode) {
            if (activeCameraListDialog != null && activeCameraListDialog.isShowing()) {
                activeCameraListDialog.dismiss();
            }
            rebuildResponsiveChrome(newConfig.orientation);
            if (fullscreenMode) {
                topBarContainer.setVisibility(View.GONE);
                bottomBarContainer.setVisibility(View.GONE);
                cameraListPanel.setVisibility(View.GONE);
                applySafePadding();
                enterSystemImmersiveFullscreen();
                showAndScheduleFloatingHud();
            }
        }
        refreshAllViews();
    }

    @Override
    public void onBackPressed() {
        if (fullscreenMode) {
            setFullscreenMode(false);
            return;
        }
        if (singleZoomSlot >= 0) {
            singleZoomSlot = -1;
            refreshAllViews();
            return;
        }
        if (tourRunning) {
            stopTourIfRunning(true);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onStart() {
        super.onStart();
        activityStopped = false;
        dvrClient.startNetworkMonitoring();
        periodicHandler.removeCallbacks(periodicTickRunnable);
        periodicHandler.postDelayed(periodicTickRunnable, PERIODIC_TICK_MS);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (fullscreenMode && !inPipMode) {
            enterSystemImmersiveFullscreen();
        }
        refreshAllViews();
    }

    @Override
    protected void onStop() {
        super.onStop();
        activityStopped = true;
        dvrClient.stopNetworkMonitoring();
        periodicHandler.removeCallbacks(periodicTickRunnable);
        stopTourIfRunning(false);
        for (int i = 0; i < TOTAL_CHANNELS; i++) {
            tiles[i].stopStream();
        }
        dvrClient.invalidateSession(false);
    }

    private TextView createSegmentedLayoutButton(String text, boolean active, View.OnClickListener onClick) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setMinWidth(dp(30));
        btn.setSingleLine(true);
        btn.setPadding(dp(8), 0, dp(8), 0);
        styleSegmentedLayoutButton(btn, active);
        if (onClick != null) {
            btn.setOnClickListener(onClick);
        }
        return btn;
    }

    private void styleSegmentedLayoutButton(TextView btn, boolean active) {
        if (btn == null) return;
        if (active) {
            btn.setBackground(UiKit.roundRect(UiKit.EMERALD, 0, 0, dp(7)));
            btn.setTextColor(UiKit.EMERALD_INK);
        } else {
            GradientDrawable tr = new GradientDrawable();
            tr.setColor(0x00000000);
            btn.setBackground(tr);
            btn.setTextColor(UiKit.MUTED);
        }
    }

    private TextView createCompactTextPill(String text, boolean active, View.OnClickListener onClick) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setPadding(dp(9), dp(5), dp(9), dp(5));
        styleCompactTextPill(btn, active);
        if (onClick != null) {
            btn.setOnClickListener(onClick);
        }
        return btn;
    }

    private void styleCompactTextPill(TextView btn, boolean active) {
        if (btn == null) return;
        if (active) {
            btn.setBackground(UiKit.roundRect(0x2834D399, UiKit.EMERALD, dp(1), dp(8)));
            btn.setTextColor(UiKit.EMERALD);
        } else {
            btn.setBackground(UiKit.roundRect(UiKit.SURFACE, UiKit.HAIRLINE, dp(1), dp(8)));
            btn.setTextColor(UiKit.INK);
        }
    }

    private int dp(float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }
}
