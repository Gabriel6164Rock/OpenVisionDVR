package com.openvision.dvr;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * Gerenciador persistente de configurações do OpenVision DVR:
 * - Modos de Qualidade (SD Fixo / HD Fixo / Dinâmico Auto)
 * - Nomes personalizados de canais
 * - Perfis Multi-DVR (Nuvem P2P + fallback LAN)
 * - Mosaicos salvos e preferências visuais/ronda
 */
public final class AppConfigManager {

    public static final int TOTAL_CHANNELS = 16;

    public static final int QUALITY_FIXED_SD = 0;
    public static final int QUALITY_FIXED_HD = 1;
    public static final int QUALITY_DYNAMIC_AUTO = 2;

    public static final int LAYOUT_1 = 1;
    public static final int LAYOUT_4 = 4;
    public static final int LAYOUT_6 = 6;
    public static final int LAYOUT_1_PLUS_5 = 15; // 1 principal grande + 5 secundárias
    public static final int LAYOUT_9 = 9;
    public static final int LAYOUT_16 = 16;

    private static final String PREFS_PRO = "openvision_dvr_cfg_v1";

    private static final int[] DEFAULT_SLOTS = new int[]{
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15
    };

    public static final class DvrProfile {
        public String name;
        public String p2pId;
        public String host;
        public int port;
        public String user;
        public String pass;
        public boolean preferP2p;

        public DvrProfile(String name, String p2pId, String host, int port, String user, String pass, boolean preferP2p) {
            this.name = cleanText(name, "Meu DVR");
            this.p2pId = cleanText(p2pId, "");
            this.host = cleanText(host, "");
            this.port = (port > 0 && port <= 65535) ? port : 9000;
            this.user = cleanText(user, "admin");
            this.pass = (pass == null) ? "" : cleanPipe(pass);
            this.preferP2p = preferP2p;
        }

        public boolean isConfigured() {
            return !p2pId.isEmpty() || !host.isEmpty();
        }
    }

    public static final class SavedMosaic {
        public final String name;
        public final int layoutMode;
        public final int[] slotChannels;

        public SavedMosaic(String name, int layoutMode, int[] slotChannels) {
            this.name = cleanText(name, "Mosaico");
            this.layoutMode = layoutMode;
            this.slotChannels = new int[TOTAL_CHANNELS];
            for (int i = 0; i < TOTAL_CHANNELS; i++) {
                this.slotChannels[i] = (slotChannels != null && i < slotChannels.length) ? slotChannels[i] : i;
            }
        }
    }

    private final Context appContext;
    private final SharedPreferences prefs;

    private final int[] channelQualityMode = new int[TOTAL_CHANNELS];
    private final int[] slotChannels = new int[TOTAL_CHANNELS];
    private final String[] customChannelNames = new String[TOTAL_CHANNELS];

    private int layoutMode = LAYOUT_4;
    private boolean showTelemetry = false;
    private boolean motionDetectionEnabled = true;
    private boolean preserveAspectRatio = true;
    private int tourIntervalSec = 8;

    private final ArrayList<DvrProfile> dvrProfiles = new ArrayList<>();
    private int activeDvrIndex = 0;
    private final ArrayList<SavedMosaic> savedMosaics = new ArrayList<>();

    public AppConfigManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_PRO, Context.MODE_PRIVATE);
        loadAll();
    }

    private void loadAll() {
        System.arraycopy(DEFAULT_SLOTS, 0, slotChannels, 0, TOTAL_CHANNELS);
        String slotsStr = prefs.getString("slot_channels", "");
        if (!slotsStr.isEmpty()) {
            String[] parts = slotsStr.split(",");
            for (int i = 0; i < Math.min(parts.length, TOTAL_CHANNELS); i++) {
                try {
                    int val = Integer.parseInt(parts[i].trim());
                    if (val >= 0 && val < TOTAL_CHANNELS) {
                        slotChannels[i] = val;
                    }
                } catch (NumberFormatException ignored) {}
            }
        }

        for (int i = 0; i < TOTAL_CHANNELS; i++) {
            channelQualityMode[i] = prefs.getInt("ch_quality_" + i, QUALITY_DYNAMIC_AUTO);
            customChannelNames[i] = prefs.getString("ch_name_" + i, "");
        }

        layoutMode = prefs.getInt("layout_mode", LAYOUT_4);
        if (layoutMode != LAYOUT_1 && layoutMode != LAYOUT_4 && layoutMode != LAYOUT_6
                && layoutMode != LAYOUT_1_PLUS_5 && layoutMode != LAYOUT_9 && layoutMode != LAYOUT_16) {
            layoutMode = LAYOUT_4;
        }

        showTelemetry = prefs.getBoolean("show_telemetry", false);
        motionDetectionEnabled = prefs.getBoolean("motion_enabled", true);
        preserveAspectRatio = prefs.getBoolean("preserve_aspect", true);
        tourIntervalSec = Math.max(5, Math.min(60, prefs.getInt("tour_interval_sec", 8)));

        loadDvrProfiles();
        loadSavedMosaics();
    }

    private void loadDvrProfiles() {
        dvrProfiles.clear();
        String raw = prefs.getString("dvr_profiles_v1", "");
        if (!raw.isEmpty()) {
            String[] lines = raw.split("\n");
            for (String line : lines) {
                if (line.trim().isEmpty()) continue;
                String[] f = line.split("\\|", -1);
                if (f.length >= 7) {
                    int port = 9000;
                    try {
                        port = Integer.parseInt(f[3]);
                    } catch (NumberFormatException ignored) {}
                    dvrProfiles.add(new DvrProfile(
                            f[0], f[1], f[2], port, f[4], f[5], "1".equals(f[6])
                    ));
                }
            }
        }
        if (dvrProfiles.isEmpty()) {
            dvrProfiles.add(new DvrProfile("Meu DVR", "", "", 9000, "admin", "", true));
            saveDvrProfiles();
        }
        activeDvrIndex = Math.max(0, Math.min(dvrProfiles.size() - 1, prefs.getInt("active_dvr_idx", 0)));
    }

    private void saveDvrProfiles() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < dvrProfiles.size(); i++) {
            DvrProfile p = dvrProfiles.get(i);
            if (i > 0) sb.append('\n');
            sb.append(cleanPipe(p.name)).append('|')
                    .append(cleanPipe(p.p2pId)).append('|')
                    .append(cleanPipe(p.host)).append('|')
                    .append(p.port).append('|')
                    .append(cleanPipe(p.user)).append('|')
                    .append(cleanPipe(p.pass)).append('|')
                    .append(p.preferP2p ? "1" : "0");
        }
        prefs.edit()
                .putString("dvr_profiles_v1", sb.toString())
                .putInt("active_dvr_idx", activeDvrIndex)
                .apply();
    }

    private void loadSavedMosaics() {
        savedMosaics.clear();
        String raw = prefs.getString("saved_mosaics_v1", "");
        if (!raw.isEmpty()) {
            String[] lines = raw.split("\n");
            for (String line : lines) {
                if (line.trim().isEmpty()) continue;
                String[] f = line.split("\\|", -1);
                if (f.length >= 3) {
                    int mode = LAYOUT_4;
                    try {
                        mode = Integer.parseInt(f[1]);
                    } catch (NumberFormatException ignored) {}
                    int[] slots = new int[TOTAL_CHANNELS];
                    System.arraycopy(DEFAULT_SLOTS, 0, slots, 0, TOTAL_CHANNELS);
                    String[] sp = f[2].split(",");
                    for (int i = 0; i < Math.min(sp.length, TOTAL_CHANNELS); i++) {
                        try {
                            int v = Integer.parseInt(sp[i].trim());
                            if (v >= 0 && v < TOTAL_CHANNELS) slots[i] = v;
                        } catch (NumberFormatException ignored) {}
                    }
                    savedMosaics.add(new SavedMosaic(f[0], mode, slots));
                }
            }
        }
    }

    private void saveMosaics() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < savedMosaics.size(); i++) {
            SavedMosaic m = savedMosaics.get(i);
            if (i > 0) sb.append('\n');
            sb.append(cleanPipe(m.name)).append('|').append(m.layoutMode).append('|');
            for (int s = 0; s < TOTAL_CHANNELS; s++) {
                if (s > 0) sb.append(',');
                sb.append(m.slotChannels[s]);
            }
        }
        prefs.edit().putString("saved_mosaics_v1", sb.toString()).apply();
    }

    // ---- Quality Mode API ----

    public int getChannelQualityMode(int ch) {
        if (ch < 0 || ch >= TOTAL_CHANNELS) return QUALITY_DYNAMIC_AUTO;
        return channelQualityMode[ch];
    }

    public void setChannelQualityMode(int ch, int mode) {
        if (ch < 0 || ch >= TOTAL_CHANNELS) return;
        channelQualityMode[ch] = sanitizeQualityMode(mode);
        prefs.edit().putInt("ch_quality_" + ch, channelQualityMode[ch]).apply();
    }

    public void setAllChannelsQualityMode(int mode) {
        int m = sanitizeQualityMode(mode);
        SharedPreferences.Editor ed = prefs.edit();
        for (int i = 0; i < TOTAL_CHANNELS; i++) {
            channelQualityMode[i] = m;
            ed.putInt("ch_quality_" + i, m);
        }
        ed.apply();
    }

    private static int sanitizeQualityMode(int m) {
        if (m == QUALITY_FIXED_SD || m == QUALITY_FIXED_HD || m == QUALITY_DYNAMIC_AUTO) {
            return m;
        }
        return QUALITY_DYNAMIC_AUTO;
    }

    // ---- Custom Channel Name API ----

    public String getCustomChannelName(int ch) {
        if (ch < 0 || ch >= TOTAL_CHANNELS) return "";
        return customChannelNames[ch];
    }

    public void setCustomChannelName(int ch, String name) {
        if (ch < 0 || ch >= TOTAL_CHANNELS) return;
        String clean = (name == null) ? "" : name.trim().replace("|", "").replace("\n", "");
        customChannelNames[ch] = clean;
        prefs.edit().putString("ch_name_" + ch, clean).apply();
    }

    public String getChannelDisplayName(int ch, boolean compact) {
        if (ch < 0 || ch >= TOTAL_CHANNELS) return "Sem Câmera";
        int num = ch + 1;
        String custom = customChannelNames[ch];
        if (custom != null && !custom.isEmpty()) {
            return compact ? ("CH" + num + " • " + custom) : ("Canal " + num + " • " + custom);
        }
        return compact ? ("CH" + num) : ("Canal " + num);
    }

    // ---- Layout & Slots API ----

    public int getLayoutMode() { return layoutMode; }

    public void setLayoutMode(int mode) {
        this.layoutMode = mode;
        prefs.edit().putInt("layout_mode", mode).apply();
    }

    public static int getVisibleSlotCountForLayout(int layoutMode) {
        if (layoutMode == LAYOUT_1_PLUS_5) return 6;
        return Math.max(1, Math.min(TOTAL_CHANNELS, layoutMode));
    }

    public int[] getSlotChannels() {
        return slotChannels;
    }

    public void saveSlotChannels() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < TOTAL_CHANNELS; i++) {
            if (i > 0) sb.append(',');
            sb.append(slotChannels[i]);
        }
        prefs.edit().putString("slot_channels", sb.toString()).apply();
    }

    public void resetDefaultSlots() {
        System.arraycopy(DEFAULT_SLOTS, 0, slotChannels, 0, TOTAL_CHANNELS);
        saveSlotChannels();
    }

    // ---- Multi-DVR API ----

    public List<DvrProfile> getDvrProfiles() {
        return dvrProfiles;
    }

    public int getActiveDvrIndex() {
        return activeDvrIndex;
    }

    public DvrProfile getActiveDvrProfile() {
        if (dvrProfiles.isEmpty()) {
            loadDvrProfiles();
        }
        return dvrProfiles.get(activeDvrIndex);
    }

    public void setActiveDvrIndex(int index) {
        if (index >= 0 && index < dvrProfiles.size()) {
            activeDvrIndex = index;
            prefs.edit().putInt("active_dvr_idx", activeDvrIndex).apply();
        }
    }

    public void updateActiveDvrProfile(DvrProfile updated) {
        if (activeDvrIndex >= 0 && activeDvrIndex < dvrProfiles.size()) {
            dvrProfiles.set(activeDvrIndex, updated);
            saveDvrProfiles();
        }
    }

    public int addDvrProfile(DvrProfile profile) {
        dvrProfiles.add(profile);
        activeDvrIndex = dvrProfiles.size() - 1;
        saveDvrProfiles();
        return activeDvrIndex;
    }

    public boolean removeDvrProfile(int index) {
        if (dvrProfiles.size() <= 1 || index < 0 || index >= dvrProfiles.size()) {
            return false;
        }
        dvrProfiles.remove(index);
        if (activeDvrIndex >= dvrProfiles.size()) {
            activeDvrIndex = dvrProfiles.size() - 1;
        }
        saveDvrProfiles();
        return true;
    }

    // ---- Saved Mosaics API ----

    public List<SavedMosaic> getSavedMosaics() {
        return savedMosaics;
    }

    public void addSavedMosaic(String name, int layoutMode, int[] slots) {
        savedMosaics.add(new SavedMosaic(name, layoutMode, slots));
        saveMosaics();
    }

    public void removeSavedMosaic(int index) {
        if (index >= 0 && index < savedMosaics.size()) {
            savedMosaics.remove(index);
            saveMosaics();
        }
    }

    // ---- Preferences API ----

    public boolean isShowTelemetry() { return showTelemetry; }

    public void setShowTelemetry(boolean show) {
        this.showTelemetry = show;
        prefs.edit().putBoolean("show_telemetry", show).apply();
    }

    public boolean isMotionDetectionEnabled() { return motionDetectionEnabled; }

    public void setMotionDetectionEnabled(boolean enabled) {
        this.motionDetectionEnabled = enabled;
        prefs.edit().putBoolean("motion_enabled", enabled).apply();
    }

    public boolean isPreserveAspectRatio() { return preserveAspectRatio; }

    public void setPreserveAspectRatio(boolean preserve) {
        this.preserveAspectRatio = preserve;
        prefs.edit().putBoolean("preserve_aspect", preserve).apply();
    }

    public int getTourIntervalSec() { return tourIntervalSec; }

    public void setTourIntervalSec(int sec) {
        this.tourIntervalSec = Math.max(5, Math.min(60, sec));
        prefs.edit().putInt("tour_interval_sec", this.tourIntervalSec).apply();
    }

    private static String cleanText(String val, String def) {
        if (val == null || val.trim().isEmpty()) return def;
        return val.trim().replace("|", "").replace("\n", "");
    }

    private static String cleanPipe(String val) {
        return val == null ? "" : val.replace("|", "").replace("\n", "");
    }
}
