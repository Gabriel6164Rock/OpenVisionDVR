package com.openvision.dvr;

import android.app.Activity;
import android.app.Dialog;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.Size;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Galeria nativa de Fotos (.jpg) e Vídeos (.mp4 Direct Stream Copy) capturados pelo OpenVision DVR.
 * Apresentação em Bottom Sheet escuro "Obsidian Tactical Optics" com botões vetoriais e envio 1-toque para WhatsApp.
 */
public final class MediaGalleryDialog {

    private static final int FILTER_ALL = 0;
    private static final int FILTER_PHOTOS = 1;
    private static final int FILTER_VIDEOS = 2;

    private static final class MediaItem {
        final Uri uri;
        final String displayName;
        final String mimeType;
        final boolean isVideo;
        final long dateAddedSec;
        final long sizeBytes;
        final long durationMs;

        MediaItem(Uri uri, String displayName, String mimeType, boolean isVideo, long dateAddedSec, long sizeBytes, long durationMs) {
            this.uri = uri;
            this.displayName = displayName;
            this.mimeType = mimeType;
            this.isVideo = isVideo;
            this.dateAddedSec = dateAddedSec;
            this.sizeBytes = sizeBytes;
            this.durationMs = durationMs;
        }
    }

    private final Activity activity;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private int currentFilter = FILTER_ALL;
    private List<MediaItem> allItems = new ArrayList<>();

    private Dialog activeDialog;
    private TextView tabAll;
    private TextView tabPhotos;
    private TextView tabVideos;
    private LinearLayout listContainer;
    private TextView summaryLabel;

    private MediaGalleryDialog(Activity activity) {
        this.activity = activity;
    }

    public static void show(Activity activity) {
        new MediaGalleryDialog(activity).openDialog();
    }

    public static void shareMediaUri(Activity activity, Uri uri, String mimeType) {
        if (activity == null || uri == null) return;
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType(mimeType != null ? mimeType : "*/*");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.putExtra(Intent.EXTRA_TEXT, "Captura • OpenVision DVR");
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser = Intent.createChooser(send, "Compartilhar mídia OpenVision DVR");
            activity.startActivity(chooser);
        } catch (Exception e) {
            Toast.makeText(activity, "Nenhum aplicativo encontrado para compartilhar.", Toast.LENGTH_SHORT).show();
        }
    }

    public static void openMediaUri(Activity activity, Uri uri, String mimeType) {
        if (activity == null || uri == null) return;
        try {
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setDataAndType(uri, mimeType != null ? mimeType : "*/*");
            view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(view);
        } catch (Exception e) {
            Toast.makeText(activity, "Não há reprodutor instalado para abrir este arquivo.", Toast.LENGTH_SHORT).show();
        }
    }

    private void openDialog() {
        LinearLayout sheet = UiKit.createSheetContainer(activity);

        LinearLayout header = UiKit.createSheetHeader(
                activity,
                "Galeria OpenVision DVR",
                "Carregando capturas recentes...",
                R.drawable.ic_close,
                v -> {
                    if (activeDialog != null) activeDialog.dismiss();
                });
        sheet.addView(header);

        // Encontra o subtítulo criado dentro do header para atualizar a contagem dinamicamente
        LinearLayout textCol = (LinearLayout) header.getChildAt(0);
        if (textCol.getChildCount() > 1 && textCol.getChildAt(1) instanceof TextView) {
            summaryLabel = (TextView) textCol.getChildAt(1);
        }

        // Controle Segmentado (Todos / Fotos / Vídeos MP4)
        LinearLayout tabsBar = new LinearLayout(activity);
        tabsBar.setOrientation(LinearLayout.HORIZONTAL);
        tabsBar.setPadding(dp(3), dp(3), dp(3), dp(3));
        tabsBar.setBackground(UiKit.roundRect(UiKit.CONTEXT_BAR, UiKit.HAIRLINE, dp(1), UiKit.dpF(activity, 11)));

        tabAll = createTabButton("Todos", true, v -> setFilter(FILTER_ALL));
        tabPhotos = createTabButton("Fotos", false, v -> setFilter(FILTER_PHOTOS));
        tabVideos = createTabButton("Vídeos MP4", false, v -> setFilter(FILTER_VIDEOS));

        LinearLayout.LayoutParams tLp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp1.rightMargin = dp(4);
        tabsBar.addView(tabAll, tLp1);

        LinearLayout.LayoutParams tLp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp2.rightMargin = dp(4);
        tabsBar.addView(tabPhotos, tLp2);

        tabsBar.addView(tabVideos, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));

        LinearLayout.LayoutParams tabsWrapLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabsWrapLp.bottomMargin = dp(10);
        sheet.addView(tabsBar, tabsWrapLp);

        ScrollView scroll = new ScrollView(activity);
        listContainer = new LinearLayout(activity);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listContainer);

        int maxListH = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.56f);
        sheet.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxListH));

        activeDialog = UiKit.createBottomSheetDialog(activity, sheet);
        activeDialog.show();

        reloadItemsAsync();
    }

    private void setFilter(int filter) {
        this.currentFilter = filter;
        styleTabButton(tabAll, filter == FILTER_ALL);
        styleTabButton(tabPhotos, filter == FILTER_PHOTOS);
        styleTabButton(tabVideos, filter == FILTER_VIDEOS);
        renderFilteredList();
    }

    private void reloadItemsAsync() {
        Thread loader = new Thread(() -> {
            List<MediaItem> fetched = queryMediaStoreItems();
            mainHandler.post(() -> {
                allItems = fetched;
                renderFilteredList();
            });
        }, "OVGalleryQuery");
        loader.setDaemon(true);
        loader.start();
    }

    private List<MediaItem> queryMediaStoreItems() {
        List<MediaItem> combined = new ArrayList<>();
        ContentResolver cr = activity.getContentResolver();

        queryTable(cr, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false, combined);
        queryTable(cr, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, combined);

        Collections.sort(combined, (a, b) -> Long.compare(b.dateAddedSec, a.dateAddedSec));
        if (combined.size() > 60) {
            return new ArrayList<>(combined.subList(0, 60));
        }
        return combined;
    }

    private void queryTable(ContentResolver cr, Uri baseUri, boolean isVideo, List<MediaItem> out) {
        ArrayList<String> cols = new ArrayList<>();
        cols.add(MediaStore.MediaColumns._ID);
        cols.add(MediaStore.MediaColumns.DISPLAY_NAME);
        cols.add(MediaStore.MediaColumns.MIME_TYPE);
        cols.add(MediaStore.MediaColumns.DATE_ADDED);
        cols.add(MediaStore.MediaColumns.SIZE);
        if (isVideo) {
            cols.add(MediaStore.Video.VideoColumns.DURATION);
        }

        String selection = MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?";
        String[] args = new String[]{"OpenVision_%"};
        String sort = MediaStore.MediaColumns.DATE_ADDED + " DESC";

        try (Cursor c = cr.query(baseUri, cols.toArray(new String[0]), selection, args, sort)) {
            if (c == null) return;
            int idxId = c.getColumnIndex(MediaStore.MediaColumns._ID);
            int idxName = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME);
            int idxMime = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE);
            int idxDate = c.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED);
            int idxSize = c.getColumnIndex(MediaStore.MediaColumns.SIZE);
            int idxDur = isVideo ? c.getColumnIndex(MediaStore.Video.VideoColumns.DURATION) : -1;

            int count = 0;
            while (c.moveToNext() && count < 45) {
                long id = c.getLong(idxId);
                String name = idxName >= 0 ? c.getString(idxName) : "OpenVision";
                String mime = idxMime >= 0 ? c.getString(idxMime) : (isVideo ? "video/mp4" : "image/jpeg");
                long date = idxDate >= 0 ? c.getLong(idxDate) : 0L;
                long size = idxSize >= 0 ? c.getLong(idxSize) : 0L;
                long dur = (idxDur >= 0) ? c.getLong(idxDur) : 0L;

                Uri itemUri = ContentUris.withAppendedId(baseUri, id);
                out.add(new MediaItem(itemUri, name, mime, isVideo, date, size, dur));
                count++;
            }
        } catch (Exception ignored) {}
    }

    private void renderFilteredList() {
        listContainer.removeAllViews();
        List<MediaItem> filtered = new ArrayList<>();
        int photosCount = 0;
        int videosCount = 0;
        for (MediaItem item : allItems) {
            if (item.isVideo) videosCount++;
            else photosCount++;

            if (currentFilter == FILTER_ALL
                    || (currentFilter == FILTER_PHOTOS && !item.isVideo)
                    || (currentFilter == FILTER_VIDEOS && item.isVideo)) {
                filtered.add(item);
            }
        }

        if (summaryLabel != null) {
            summaryLabel.setText(String.format(Locale.US,
                    "%d captura(s) • %d fotos JPG • %d vídeos MP4",
                    filtered.size(), photosCount, videosCount));
        }

        if (filtered.isEmpty()) {
            TextView empty = new TextView(activity);
            empty.setText("Nenhuma captura encontrada ainda.\nUse Foto ou MP4 na barra inferior das câmeras.");
            empty.setTextColor(UiKit.MUTED);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(36), dp(16), dp(36));
            listContainer.addView(empty);
            return;
        }

        SimpleDateFormat sdf = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US);

        for (MediaItem item : filtered) {
            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(9), dp(9), dp(9), dp(9));
            card.setBackground(UiKit.roundRect(UiKit.ROW_BG, UiKit.HAIRLINE, dp(1), UiKit.dpF(activity, 13)));

            // Frame da Miniatura + Badge MP4/JPG no canto inferior esquerdo
            FrameLayout thumbFrame = new FrameLayout(activity);
            thumbFrame.setBackground(UiKit.roundRect(0xFF070B09, 0xFF21312A, dp(1), UiKit.dpF(activity, 8)));
            thumbFrame.setClipToOutline(true);

            ImageView thumb = new ImageView(activity);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumbFrame.addView(thumb, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            TextView typeBadge = new TextView(activity);
            typeBadge.setText(item.isVideo ? "MP4" : "JPG");
            typeBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
            typeBadge.setTypeface(Typeface.DEFAULT_BOLD);
            typeBadge.setTextColor(item.isVideo ? UiKit.RED_TEXT : UiKit.SD_TEXT);
            typeBadge.setPadding(dp(5), dp(1), dp(5), dp(1));
            typeBadge.setBackground(UiKit.roundRect(
                    item.isVideo ? UiKit.RED_BG : UiKit.SD_BG,
                    item.isVideo ? UiKit.RED : UiKit.EMERALD,
                    dp(1), UiKit.dpF(activity, 4)));
            FrameLayout.LayoutParams tbLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.START);
            tbLp.setMargins(dp(4), 0, 0, dp(4));
            thumbFrame.addView(typeBadge, tbLp);

            LinearLayout.LayoutParams thLp = new LinearLayout.LayoutParams(dp(82), dp(56));
            thLp.rightMargin = dp(10);
            card.addView(thumbFrame, thLp);
            loadThumbnailAsync(item, thumb);

            // Metadados + Linha de Ações Vetoriais
            LinearLayout infoCol = new LinearLayout(activity);
            infoCol.setOrientation(LinearLayout.VERTICAL);

            TextView title = new TextView(activity);
            title.setText(item.displayName);
            title.setTextColor(UiKit.INK);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            infoCol.addView(title);

            String dateStr = item.dateAddedSec > 0 ? sdf.format(new Date(item.dateAddedSec * 1000L)) : "";
            String sizeStr = formatBytes(item.sizeBytes);
            String durStr = (item.isVideo && item.durationMs > 0)
                    ? String.format(Locale.US, " • %ds", Math.max(1L, item.durationMs / 1000L))
                    : "";

            TextView meta = new TextView(activity);
            meta.setText(dateStr + " • " + sizeStr + durStr);
            meta.setTextColor(UiKit.MUTED);
            meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            meta.setPadding(0, dp(2), 0, dp(6));
            infoCol.addView(meta);

            LinearLayout actionsRow = new LinearLayout(activity);
            actionsRow.setOrientation(LinearLayout.HORIZONTAL);
            actionsRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView shareBtn = createActionPill(
                    R.drawable.ic_share, "WhatsApp",
                    UiKit.EMERALD, UiKit.EMERALD, UiKit.EMERALD_INK,
                    v -> shareMediaUri(activity, item.uri, item.mimeType));
            LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            shLp.rightMargin = dp(6);
            actionsRow.addView(shareBtn, shLp);

            TextView openBtn = createActionPill(
                    R.drawable.ic_play, "Abrir",
                    UiKit.SURFACE_2, UiKit.HAIRLINE, UiKit.INK,
                    v -> openMediaUri(activity, item.uri, item.mimeType));
            LinearLayout.LayoutParams opLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            opLp.rightMargin = dp(6);
            actionsRow.addView(openBtn, opLp);

            ImageView delBtn = new ImageView(activity);
            delBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            delBtn.setPadding(dp(7), dp(6), dp(7), dp(6));
            delBtn.setImageDrawable(UiKit.tintedDrawable(activity, R.drawable.ic_trash, 0xFFFCA5A5, dp(15)));
            delBtn.setBackground(UiKit.roundRect(0x26EF4444, 0x59EF4444, dp(1), UiKit.dpF(activity, 8)));
            delBtn.setOnClickListener(v -> confirmDeleteItem(item));
            actionsRow.addView(delBtn, new LinearLayout.LayoutParams(dp(32), dp(30)));

            infoCol.addView(actionsRow);
            card.addView(infoCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cardLp.bottomMargin = dp(8);
            listContainer.addView(card, cardLp);
        }
    }

    private void confirmDeleteItem(MediaItem item) {
        LinearLayout sheet = UiKit.createSheetContainer(activity);
        final Dialog[] dlgRef = new Dialog[1];

        sheet.addView(UiKit.createSheetHeader(
                activity,
                "Excluir captura?",
                item.displayName,
                R.drawable.ic_close,
                v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); }));

        LinearLayout btnsRow = new LinearLayout(activity);
        btnsRow.setOrientation(LinearLayout.HORIZONTAL);
        btnsRow.setPadding(0, dp(4), 0, dp(4));

        TextView cancelBtn = new TextView(activity);
        cancelBtn.setText("Cancelar");
        cancelBtn.setTextColor(UiKit.INK);
        cancelBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        cancelBtn.setTypeface(Typeface.DEFAULT_BOLD);
        cancelBtn.setGravity(Gravity.CENTER);
        cancelBtn.setBackground(UiKit.roundRect(UiKit.SURFACE_2, UiKit.HAIRLINE, dp(1), UiKit.dpF(activity, 12)));
        cancelBtn.setOnClickListener(v -> { if (dlgRef[0] != null) dlgRef[0].dismiss(); });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        cLp.rightMargin = dp(8);
        btnsRow.addView(cancelBtn, cLp);

        TextView delBtn = new TextView(activity);
        delBtn.setText("Excluir arquivo");
        delBtn.setTextColor(UiKit.RED_TEXT);
        delBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        delBtn.setTypeface(Typeface.DEFAULT_BOLD);
        delBtn.setGravity(Gravity.CENTER);
        delBtn.setBackground(UiKit.roundRect(0xCC991B1B, UiKit.RED, dp(1), UiKit.dpF(activity, 12)));
        delBtn.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            try {
                int deleted = activity.getContentResolver().delete(item.uri, null, null);
                if (deleted > 0) {
                    Toast.makeText(activity, "Arquivo excluído.", Toast.LENGTH_SHORT).show();
                    reloadItemsAsync();
                } else {
                    Toast.makeText(activity, "Não foi possível excluir.", Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                Toast.makeText(activity, "Erro ao excluir: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
        btnsRow.addView(delBtn, new LinearLayout.LayoutParams(0, dp(44), 1f));

        sheet.addView(btnsRow);
        dlgRef[0] = UiKit.createBottomSheetDialog(activity, sheet);
        dlgRef[0].show();
    }

    private void loadThumbnailAsync(MediaItem item, ImageView target) {
        target.setTag(item.uri);
        Thread t = new Thread(() -> {
            Bitmap bmp = null;
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    bmp = activity.getContentResolver().loadThumbnail(item.uri, new Size(180, 120), null);
                } else {
                    long id = ContentUris.parseId(item.uri);
                    if (item.isVideo) {
                        bmp = MediaStore.Video.Thumbnails.getThumbnail(
                                activity.getContentResolver(), id, MediaStore.Video.Thumbnails.MICRO_KIND, null);
                    } else {
                        bmp = MediaStore.Images.Thumbnails.getThumbnail(
                                activity.getContentResolver(), id, MediaStore.Images.Thumbnails.MINI_KIND, null);
                    }
                }
            } catch (Exception ignored) {}
            final Bitmap finalBmp = bmp;
            mainHandler.post(() -> {
                if (finalBmp != null && item.uri.equals(target.getTag())) {
                    target.setImageBitmap(finalBmp);
                }
            });
        }, "OVThumb");
        t.setDaemon(true);
        t.start();
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.0f KB", bytes / 1024f);
        return String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f));
    }

    private TextView createTabButton(String text, boolean active, View.OnClickListener click) {
        TextView btn = new TextView(activity);
        btn.setText(text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(8), dp(8), dp(8), dp(8));
        styleTabButton(btn, active);
        btn.setOnClickListener(click);
        return btn;
    }

    private void styleTabButton(TextView btn, boolean active) {
        if (active) {
            btn.setBackground(UiKit.roundRect(UiKit.SURFACE_2, 0x6634D399, dp(1), UiKit.dpF(activity, 8)));
            btn.setTextColor(UiKit.EMERALD);
        } else {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0x00000000);
            btn.setBackground(bg);
            btn.setTextColor(UiKit.MUTED);
        }
    }

    private TextView createActionPill(int iconRes, String text, int fillColor, int strokeColor, int textColor, View.OnClickListener click) {
        TextView btn = new TextView(activity);
        btn.setText(text);
        btn.setTextColor(textColor);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setCompoundDrawablePadding(dp(5));
        btn.setPadding(dp(10), 0, dp(10), 0);
        Drawable d = UiKit.tintedDrawable(activity, iconRes, textColor, dp(14));
        btn.setCompoundDrawables(d, null, null, null);
        btn.setBackground(UiKit.roundRect(fillColor, strokeColor, dp(1), UiKit.dpF(activity, 8)));
        btn.setOnClickListener(click);
        return btn;
    }

    private int dp(int value) {
        return UiKit.dp(activity, value);
    }
}
