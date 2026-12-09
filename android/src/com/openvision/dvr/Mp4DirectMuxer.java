package com.openvision.dvr;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Gravador .MP4 Direct Stream Copy + Buffer Circular Pré-Evento de 10s.
 * Encapsula pacotes H.264 Annex-B diretamente em ISO BMFF (ftyp + mdat + moov) com 0% de reencodificação na CPU.
 */
public final class Mp4DirectMuxer {

    private Mp4DirectMuxer() {}

    public static final class RawH264Packet {
        public final boolean isKeyframe;
        public final long timestampMs;
        public final int width;
        public final int height;
        public final byte[] annexB;

        public RawH264Packet(boolean isKeyframe, long timestampMs, int width, int height, byte[] annexB) {
            this.isKeyframe = isKeyframe;
            this.timestampMs = timestampMs;
            this.width = width;
            this.height = height;
            this.annexB = annexB;
        }
    }

    /**
     * Buffer circular que armazena os últimos ~10 segundos de vídeo H.264 em RAM,
     * mantendo sempre o pacote mais antigo alinhado em um Keyframe IDR ('I').
     */
    public static final class H264PreEventBuffer {
        private final ArrayDeque<RawH264Packet> packets = new ArrayDeque<>(256);
        private int totalBytes = 0;
        private final long maxWindowMs;
        private final int maxBytes;

        public H264PreEventBuffer(long maxWindowMs, int maxBytes) {
            this.maxWindowMs = maxWindowMs;
            this.maxBytes = maxBytes;
        }

        public synchronized void push(RawH264Packet pkt) {
            if (pkt == null || pkt.annexB == null || pkt.annexB.length == 0) {
                return;
            }
            totalBytes += pkt.annexB.length;
            long newestTs = pkt.timestampMs;
            packets.addLast(pkt);

            while (packets.size() >= 2) {
                int kfIdx = -1;
                long nextKfTs = 0L;
                int idx = 0;
                for (RawH264Packet p : packets) {
                    if (idx >= 1 && p.isKeyframe) {
                        kfIdx = idx;
                        nextKfTs = p.timestampMs;
                        break;
                    }
                    idx++;
                }

                if (kfIdx < 0) {
                    if (totalBytes > maxBytes * 2) {
                        clear();
                    }
                    break;
                }

                long remainingSpan = Math.max(0L, newestTs - nextKfTs);
                boolean overTime = remainingSpan >= maxWindowMs;
                boolean overBytes = totalBytes > maxBytes;
                if (overTime || overBytes) {
                    for (int i = 0; i < kfIdx; i++) {
                        RawH264Packet removed = packets.pollFirst();
                        if (removed != null && removed.annexB != null) {
                            totalBytes = Math.max(0, totalBytes - removed.annexB.length);
                        }
                    }
                } else {
                    break;
                }
            }
        }

        public synchronized void clear() {
            packets.clear();
            totalBytes = 0;
        }

        public synchronized List<RawH264Packet> snapshotPackets() {
            return new ArrayList<>(packets);
        }
    }

    private static final class Mp4Sample {
        final int size;
        final int duration90khz;
        final boolean isSync;

        Mp4Sample(int size, int duration90khz, boolean isSync) {
            this.size = size;
            this.duration90khz = duration90khz;
            this.isSync = isSync;
        }
    }

    public static final class Mp4DirectRecorder {
        private final File tempFile;
        private final RandomAccessFile raf;
        private int width;
        private int height;
        private final long mdatSizePos;
        private final long firstChunkOffset;
        private byte[] sps = new byte[0];
        private byte[] pps = new byte[0];
        private final ArrayList<Mp4Sample> samples = new ArrayList<>(2048);
        private Long lastTsMs = null;
        private boolean finished = false;

        private Mp4DirectRecorder(File file, int width, int height) throws IOException {
            this.tempFile = file;
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            this.raf = new RandomAccessFile(file, "rw");
            this.raf.setLength(0L);
            this.width = Math.max(16, width);
            this.height = Math.max(16, height);

            // 1. ftyp box (32 bytes)
            ByteArrayOutputStream ftypBody = new ByteArrayOutputStream(24);
            ftypBody.write("isom".getBytes(StandardCharsets.US_ASCII));
            writeBe32(ftypBody, 512);
            ftypBody.write("isom".getBytes(StandardCharsets.US_ASCII));
            ftypBody.write("iso2".getBytes(StandardCharsets.US_ASCII));
            ftypBody.write("avc1".getBytes(StandardCharsets.US_ASCII));
            ftypBody.write("mp41".getBytes(StandardCharsets.US_ASCII));
            byte[] ftypBox = makeBox("ftyp", ftypBody.toByteArray());
            raf.write(ftypBox);

            // 2. mdat header placeholder
            this.mdatSizePos = raf.getFilePointer();
            writeBe32Raf(raf, 8);
            raf.write("mdat".getBytes(StandardCharsets.US_ASCII));
            this.firstChunkOffset = raf.getFilePointer();
        }

        public static Mp4DirectRecorder start(Context ctx, int channelIndex, int width, int height) throws IOException {
            File tmp = new File(ctx.getCacheDir(), "rec_temp_ch" + (channelIndex + 1) + "_" + System.nanoTime() + ".mp4");
            return new Mp4DirectRecorder(tmp, width, height);
        }

        public static Mp4DirectRecorder startToFile(File outFile, int width, int height) throws IOException {
            return new Mp4DirectRecorder(outFile, width, height);
        }

        public synchronized int getSampleCount() {
            return samples.size();
        }

        public File getFile() {
            return tempFile;
        }

        public synchronized void writePacket(RawH264Packet pkt) throws IOException {
            if (finished || pkt == null || pkt.annexB == null || pkt.annexB.length == 0) {
                return;
            }
            if (pkt.width > 0 && pkt.height > 0 && samples.isEmpty()) {
                this.width = pkt.width;
                this.height = pkt.height;
            }

            List<byte[]> nals = splitAnnexBNals(pkt.annexB);
            ByteArrayOutputStream sampleBytes = new ByteArrayOutputStream(pkt.annexB.length + 32);

            for (byte[] nal : nals) {
                if (nal.length == 0) continue;
                int nalType = nal[0] & 0x1F;
                if (nalType == 7) {
                    if (sps.length == 0) {
                        sps = nal;
                    }
                    continue;
                } else if (nalType == 8) {
                    if (pps.length == 0) {
                        pps = nal;
                    }
                    continue;
                } else if (nalType == 9) {
                    continue; // Skip AUD
                }
                writeBe32(sampleBytes, nal.length);
                sampleBytes.write(nal, 0, nal.length);
            }

            if (sampleBytes.size() == 0) {
                return;
            }
            if (sps.length == 0 || pps.length == 0) {
                // Wait until SPS & PPS have been seen (first keyframe) before writing samples
                return;
            }

            byte[] outSample = sampleBytes.toByteArray();
            raf.write(outSample);

            long durMs;
            if (lastTsMs != null) {
                long diff = pkt.timestampMs - lastTsMs;
                durMs = Math.max(16L, Math.min(250L, diff));
            } else {
                durMs = 66L;
            }
            lastTsMs = pkt.timestampMs;
            int duration90khz = (int) (durMs * 90L);

            samples.add(new Mp4Sample(outSample.length, duration90khz, pkt.isKeyframe));
        }

        public synchronized boolean finish() throws IOException {
            if (finished) {
                return !samples.isEmpty();
            }
            finished = true;

            try {
                long mdatEnd = raf.getFilePointer();
                long mdatTotal = mdatEnd - mdatSizePos;
                raf.seek(mdatSizePos);
                writeBe32Raf(raf, (int) mdatTotal);
                raf.seek(mdatEnd);

                byte[] moov = buildMoovBox(width, height, firstChunkOffset, sps, pps, samples);
                raf.write(moov);
            } finally {
                try {
                    raf.close();
                } catch (IOException ignored) {}
            }
            return !samples.isEmpty();
        }

        public synchronized void abortAndDelete() {
            if (!finished) {
                finished = true;
                try {
                    raf.close();
                } catch (IOException ignored) {}
            }
            if (tempFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tempFile.delete();
            }
        }

        public Uri finishAndExportToMediaStore(Context ctx, String displayFileName) throws IOException {
            boolean hasSamples = finish();
            if (!hasSamples || !tempFile.exists() || tempFile.length() < 64) {
                if (tempFile.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    tempFile.delete();
                }
                return null;
            }

            ContentResolver resolver = ctx.getApplicationContext().getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.Video.Media.DISPLAY_NAME, displayFileName);
            values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            if (Build.VERSION.SDK_INT >= 29) {
                values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/OpenVisionDVR");
                values.put(MediaStore.Video.Media.IS_PENDING, 1);
            }

            Uri uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) {
                throw new IOException("MediaStore retornou URI nula ao salvar vídeo MP4");
            }

            try {
                try (OutputStream out = resolver.openOutputStream(uri);
                     FileInputStream in = new FileInputStream(tempFile)) {
                    if (out == null) {
                        throw new IOException("Falha ao abrir OutputStream do MediaStore");
                    }
                    byte[] buffer = new byte[65536];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                    out.flush();
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.Video.Media.IS_PENDING, 0);
                    resolver.update(uri, done, null, null);
                }
                return uri;
            } catch (IOException | RuntimeException e) {
                try {
                    resolver.delete(uri, null, null);
                } catch (Exception ignored) {}
                throw e;
            } finally {
                if (tempFile.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    tempFile.delete();
                }
            }
        }
    }

    private static List<byte[]> splitAnnexBNals(byte[] data) {
        ArrayList<byte[]> nals = new ArrayList<>();
        int len = data.length;
        int i = 0;
        while (i < len) {
            int sc = startCodeLen(data, i);
            if (sc > 0) {
                int nalStart = i + sc;
                int next = nalStart;
                while (next < len) {
                    if (startCodeLen(data, next) > 0) {
                        break;
                    }
                    next++;
                }
                if (nalStart < next) {
                    nals.add(Arrays.copyOfRange(data, nalStart, next));
                }
                i = next;
            } else {
                i++;
            }
        }
        return nals;
    }

    private static int startCodeLen(byte[] b, int pos) {
        if (pos + 3 < b.length && b[pos] == 0 && b[pos + 1] == 0 && b[pos + 2] == 0 && b[pos + 3] == 1) {
            return 4;
        }
        if (pos + 2 < b.length && b[pos] == 0 && b[pos + 1] == 0 && b[pos + 2] == 1) {
            return 3;
        }
        return 0;
    }

    private static byte[] buildMoovBox(
            int width,
            int height,
            long firstChunkOffset,
            byte[] sps,
            byte[] pps,
            List<Mp4Sample> samples) throws IOException {

        final int timescale = 90_000;
        long totalDur90k = 0L;
        for (Mp4Sample s : samples) {
            totalDur90k += s.duration90khz;
        }
        int durClamped = (int) Math.max(timescale / 15, totalDur90k);

        // mvhd
        ByteArrayOutputStream mvhdBody = new ByteArrayOutputStream(96);
        writeBe32(mvhdBody, 0);
        writeBe32(mvhdBody, 0);
        writeBe32(mvhdBody, timescale);
        writeBe32(mvhdBody, durClamped);
        writeBe32(mvhdBody, 0x0001_0000);
        writeBe16(mvhdBody, 0x0100);
        mvhdBody.write(new byte[10]);
        writeUnityMatrix(mvhdBody);
        mvhdBody.write(new byte[24]);
        writeBe32(mvhdBody, 2);
        byte[] mvhd = makeFullBox("mvhd", 0, 0, mvhdBody.toByteArray());

        // tkhd
        ByteArrayOutputStream tkhdBody = new ByteArrayOutputStream(80);
        writeBe32(tkhdBody, 0);
        writeBe32(tkhdBody, 0);
        writeBe32(tkhdBody, 1);
        writeBe32(tkhdBody, 0);
        writeBe32(tkhdBody, durClamped);
        tkhdBody.write(new byte[8]);
        writeBe16(tkhdBody, 0);
        writeBe16(tkhdBody, 0);
        writeBe16(tkhdBody, 0);
        writeBe16(tkhdBody, 0);
        writeUnityMatrix(tkhdBody);
        writeBe32(tkhdBody, width << 16);
        writeBe32(tkhdBody, height << 16);
        byte[] tkhd = makeFullBox("tkhd", 0, 0x0000_0007, tkhdBody.toByteArray());

        // mdhd
        ByteArrayOutputStream mdhdBody = new ByteArrayOutputStream(24);
        writeBe32(mdhdBody, 0);
        writeBe32(mdhdBody, 0);
        writeBe32(mdhdBody, timescale);
        writeBe32(mdhdBody, durClamped);
        writeBe16(mdhdBody, 0x55C4);
        writeBe16(mdhdBody, 0);
        byte[] mdhd = makeFullBox("mdhd", 0, 0, mdhdBody.toByteArray());

        // hdlr
        ByteArrayOutputStream hdlrBody = new ByteArrayOutputStream(48);
        writeBe32(hdlrBody, 0);
        hdlrBody.write("vide".getBytes(StandardCharsets.US_ASCII));
        hdlrBody.write(new byte[12]);
        hdlrBody.write("OpenVision H264 Handler\0".getBytes(StandardCharsets.US_ASCII));
        byte[] hdlr = makeFullBox("hdlr", 0, 0, hdlrBody.toByteArray());

        // vmhd
        byte[] vmhd = makeFullBox("vmhd", 0, 1, new byte[8]);

        // dinf
        byte[] urlBox = makeFullBox("url ", 0, 1, new byte[0]);
        ByteArrayOutputStream drefBody = new ByteArrayOutputStream(16);
        writeBe32(drefBody, 1);
        drefBody.write(urlBox);
        byte[] dref = makeFullBox("dref", 0, 0, drefBody.toByteArray());
        byte[] dinf = makeBox("dinf", dref);

        // avcC
        byte[] spsSafe = (sps != null && sps.length >= 4) ? sps : new byte[]{0x67, 0x42, 0x00, 0x1E};
        byte[] ppsSafe = (pps != null && pps.length > 0) ? pps : new byte[]{0x68, (byte) 0xCE, 0x3C, (byte) 0x80};
        ByteArrayOutputStream avccBody = new ByteArrayOutputStream(16 + spsSafe.length + ppsSafe.length);
        avccBody.write(1);
        avccBody.write(spsSafe[1]);
        avccBody.write(spsSafe[2]);
        avccBody.write(spsSafe[3]);
        avccBody.write(0xFF);
        avccBody.write(0xE1);
        writeBe16(avccBody, spsSafe.length);
        avccBody.write(spsSafe);
        avccBody.write(1);
        writeBe16(avccBody, ppsSafe.length);
        avccBody.write(ppsSafe);
        byte[] avcc = makeBox("avcC", avccBody.toByteArray());

        // avc1
        ByteArrayOutputStream avc1Body = new ByteArrayOutputStream(96 + avcc.length);
        avc1Body.write(new byte[6]);
        writeBe16(avc1Body, 1);
        avc1Body.write(new byte[16]);
        writeBe16(avc1Body, width);
        writeBe16(avc1Body, height);
        writeBe32(avc1Body, 0x0048_0000);
        writeBe32(avc1Body, 0x0048_0000);
        writeBe32(avc1Body, 0);
        writeBe16(avc1Body, 1);
        avc1Body.write(new byte[32]);
        writeBe16(avc1Body, 0x0018);
        writeBe16(avc1Body, 0xFFFF);
        avc1Body.write(avcc);
        byte[] avc1 = makeBox("avc1", avc1Body.toByteArray());

        // stsd
        ByteArrayOutputStream stsdBody = new ByteArrayOutputStream(8 + avc1.length);
        writeBe32(stsdBody, 1);
        stsdBody.write(avc1);
        byte[] stsd = makeFullBox("stsd", 0, 0, stsdBody.toByteArray());

        // stts
        ArrayList<int[]> sttsRuns = new ArrayList<>();
        for (Mp4Sample s : samples) {
            if (!sttsRuns.isEmpty()) {
                int[] last = sttsRuns.get(sttsRuns.size() - 1);
                if (last[1] == s.duration90khz) {
                    last[0]++;
                    continue;
                }
            }
            sttsRuns.add(new int[]{1, s.duration90khz});
        }
        ByteArrayOutputStream sttsBody = new ByteArrayOutputStream(4 + sttsRuns.size() * 8);
        writeBe32(sttsBody, sttsRuns.size());
        for (int[] r : sttsRuns) {
            writeBe32(sttsBody, r[0]);
            writeBe32(sttsBody, r[1]);
        }
        byte[] stts = makeFullBox("stts", 0, 0, sttsBody.toByteArray());

        // stss
        ArrayList<Integer> syncIndices = new ArrayList<>();
        for (int i = 0; i < samples.size(); i++) {
            if (samples.get(i).isSync) {
                syncIndices.add(i + 1);
            }
        }
        ByteArrayOutputStream stssBody = new ByteArrayOutputStream(4 + syncIndices.size() * 4);
        writeBe32(stssBody, syncIndices.size());
        for (int idx : syncIndices) {
            writeBe32(stssBody, idx);
        }
        byte[] stss = makeFullBox("stss", 0, 0, stssBody.toByteArray());

        // stsc
        ByteArrayOutputStream stscBody = new ByteArrayOutputStream(16);
        if (samples.isEmpty()) {
            writeBe32(stscBody, 0);
        } else {
            writeBe32(stscBody, 1);
            writeBe32(stscBody, 1);
            writeBe32(stscBody, samples.size());
            writeBe32(stscBody, 1);
        }
        byte[] stsc = makeFullBox("stsc", 0, 0, stscBody.toByteArray());

        // stsz
        ByteArrayOutputStream stszBody = new ByteArrayOutputStream(8 + samples.size() * 4);
        writeBe32(stszBody, 0);
        writeBe32(stszBody, samples.size());
        for (Mp4Sample s : samples) {
            writeBe32(stszBody, s.size);
        }
        byte[] stsz = makeFullBox("stsz", 0, 0, stszBody.toByteArray());

        // co64
        ByteArrayOutputStream co64Body = new ByteArrayOutputStream(12);
        if (samples.isEmpty()) {
            writeBe32(co64Body, 0);
        } else {
            writeBe32(co64Body, 1);
            writeBe64(co64Body, firstChunkOffset);
        }
        byte[] co64 = makeFullBox("co64", 0, 0, co64Body.toByteArray());

        // stbl
        ByteArrayOutputStream stblBody = new ByteArrayOutputStream();
        stblBody.write(stsd);
        stblBody.write(stts);
        if (!samples.isEmpty()) {
            stblBody.write(stss);
        }
        stblBody.write(stsc);
        stblBody.write(stsz);
        stblBody.write(co64);
        byte[] stbl = makeBox("stbl", stblBody.toByteArray());

        // minf -> mdia -> trak -> moov
        ByteArrayOutputStream minfBody = new ByteArrayOutputStream();
        minfBody.write(vmhd);
        minfBody.write(dinf);
        minfBody.write(stbl);
        byte[] minf = makeBox("minf", minfBody.toByteArray());

        ByteArrayOutputStream mdiaBody = new ByteArrayOutputStream();
        mdiaBody.write(mdhd);
        mdiaBody.write(hdlr);
        mdiaBody.write(minf);
        byte[] mdia = makeBox("mdia", mdiaBody.toByteArray());

        ByteArrayOutputStream trakBody = new ByteArrayOutputStream();
        trakBody.write(tkhd);
        trakBody.write(mdia);
        byte[] trak = makeBox("trak", trakBody.toByteArray());

        ByteArrayOutputStream moovBody = new ByteArrayOutputStream();
        moovBody.write(mvhd);
        moovBody.write(trak);
        return makeBox("moov", moovBody.toByteArray());
    }

    private static byte[] makeBox(String fourcc, byte[] body) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(8 + body.length);
        writeBe32(out, 8 + body.length);
        out.write(fourcc.getBytes(StandardCharsets.US_ASCII), 0, 4);
        out.write(body);
        return out.toByteArray();
    }

    private static byte[] makeFullBox(String fourcc, int version, int flags, byte[] body) throws IOException {
        ByteArrayOutputStream fullBody = new ByteArrayOutputStream(4 + body.length);
        fullBody.write(version & 0xFF);
        fullBody.write((flags >>> 16) & 0xFF);
        fullBody.write((flags >>> 8) & 0xFF);
        fullBody.write(flags & 0xFF);
        fullBody.write(body);
        return makeBox(fourcc, fullBody.toByteArray());
    }

    private static void writeUnityMatrix(ByteArrayOutputStream out) {
        writeBe32(out, 0x0001_0000);
        writeBe32(out, 0);
        writeBe32(out, 0);
        writeBe32(out, 0);
        writeBe32(out, 0x0001_0000);
        writeBe32(out, 0);
        writeBe32(out, 0);
        writeBe32(out, 0);
        writeBe32(out, 0x4000_0000);
    }

    private static void writeBe16(ByteArrayOutputStream out, int v) {
        out.write((v >>> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void writeBe32(ByteArrayOutputStream out, int v) {
        out.write((v >>> 24) & 0xFF);
        out.write((v >>> 16) & 0xFF);
        out.write((v >>> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void writeBe64(ByteArrayOutputStream out, long v) {
        writeBe32(out, (int) (v >>> 32));
        writeBe32(out, (int) v);
    }

    private static void writeBe32Raf(RandomAccessFile raf, int v) throws IOException {
        raf.write((v >>> 24) & 0xFF);
        raf.write((v >>> 16) & 0xFF);
        raf.write((v >>> 8) & 0xFF);
        raf.write(v & 0xFF);
    }
}
