package com.openvision.dvr;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Surface;

import com.vveye.T2u;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Cliente nativo Raysharp / E.C.D Mobile (OpenVision DVR):
 * - Sessão controlSocket persistente protegida por OVCtrlWatch (nunca derruba fluxos de vídeo ativos)
 * - Smart LAN Fast-Path (450ms) + Nuvem P2P (via libt2u) + Fallback LAN
 * - Pipeline assíncrono de 3 threads por câmera (OVNet leitor TCP 64KB + OVIn sem descarte de P-frames + OVOut liberação imediata ao TextureView)
 * - Detecção de movimento Zero-GPU na thread de rede, Pré-Buffer 10s e Gravação .MP4 Direct Stream Copy
 */
public final class DvrClient {

    private static final String P2P_CLOUD_SERVER = "p2p.anlian.co";
    private static final char P2P_CLOUD_PORT = (char) 8000;

    public interface StatusListener {
        void onDvrConnectionState(boolean connected, String statusText);
    }

    public interface RouteChangeListener {
        void onRouteChanged(boolean nowViaP2p, String statusText);
    }

    public interface TileStreamListener {
        void onStreamConnecting();
        void onFirstFrameDecoded(int width, int height);
        void onStreamTelemetry(int width, int height, float fps, int kbps, boolean viaP2p);
        void onStreamMotionDetected();
        void onStreamError(String message);
    }

    public interface RecordingResultListener {
        void onRecordingSaved(Uri uri, String fileName, int totalSeconds, String errorMessage);
    }

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private StatusListener statusListener;
    private RouteChangeListener routeChangeListener;
    private RecordingResultListener autoFinalizeRecordingListener;

    private volatile String dvrName = "Meu DVR";
    private volatile String dvrP2pId = "";
    private volatile String dvrHost = "";
    private volatile int dvrPort = 9000;
    private volatile String dvrUser = "admin";
    private volatile String dvrPass = "";
    private volatile boolean preferCloudP2p = true;

    private volatile boolean t2uInitialized = false;
    private volatile int mappedP2pLocalPort = 0;
    private volatile String activeTargetHost = "127.0.0.1";
    private volatile int activeTargetPort = 0;
    private volatile boolean activeViaP2p = true;
    private volatile boolean hasConnectedOnce = false;

    private volatile int cachedUserKey = 0;
    private volatile Socket controlSocket;
    private final AtomicBoolean controlSocketDead = new AtomicBoolean(true);
    private final Object loginLock = new Object();
    private final AtomicInteger packetSeq = new AtomicInteger(2);
    private final AtomicLong nextStaggerDeadlineMs = new AtomicLong(0L);

    private volatile boolean monitoringActive = false;
    private Thread sessionWatchdogThread;

    public DvrClient(Context context, AppConfigManager.DvrProfile initialProfile) {
        this.appContext = context.getApplicationContext();
        if (initialProfile != null) {
            applyProfile(initialProfile, false);
        }
    }

    public void setStatusListener(StatusListener listener) {
        this.statusListener = listener;
    }

    public void setRouteChangeListener(RouteChangeListener listener) {
        this.routeChangeListener = listener;
    }

    public void setAutoFinalizeRecordingListener(RecordingResultListener listener) {
        this.autoFinalizeRecordingListener = listener;
    }

    public void applyProfile(AppConfigManager.DvrProfile profile, boolean resetSessionNow) {
        if (profile == null) return;
        this.dvrName = profile.name;
        this.dvrP2pId = profile.p2pId;
        this.dvrHost = profile.host;
        this.dvrPort = profile.port;
        this.dvrUser = profile.user;
        this.dvrPass = profile.pass;
        this.preferCloudP2p = profile.preferP2p;
        if (resetSessionNow) {
            invalidateSession(true);
        }
    }

    public String getDvrName() { return dvrName; }
    public String getDvrP2pId() { return dvrP2pId; }
    public String getDvrHost() { return dvrHost; }
    public int getDvrPort() { return dvrPort; }
    public String getDvrUser() { return dvrUser; }
    public String getDvrPass() { return dvrPass; }
    public boolean isConfigured() {
        return (dvrP2pId != null && !dvrP2pId.trim().isEmpty())
                || (dvrHost != null && !dvrHost.trim().isEmpty());
    }

    private String getTargetLabel() {
        if (dvrP2pId != null && !dvrP2pId.trim().isEmpty()) {
            return dvrP2pId.trim();
        }
        if (dvrHost != null && !dvrHost.trim().isEmpty()) {
            return dvrHost.trim();
        }
        return dvrName;
    }

    public boolean isPreferCloudP2p() { return preferCloudP2p; }
    public boolean isActiveViaP2p() { return activeViaP2p; }

    public void startNetworkMonitoring() {
        if (monitoringActive) return;
        monitoringActive = true;
        sessionWatchdogThread = new Thread(() -> {
            while (monitoringActive) {
                try {
                    Thread.sleep(15000L);
                } catch (InterruptedException ie) {
                    if (!monitoringActive) break;
                }
                if (!monitoringActive) break;

                if (isConfigured() && (controlSocketDead.get() || cachedUserKey == 0)) {
                    try {
                        ensureLoggedIn(false);
                    } catch (Exception ignored) {}
                }
            }
        }, "OVSessionWatchdog");
        sessionWatchdogThread.setDaemon(true);
        sessionWatchdogThread.start();
    }

    public void stopNetworkMonitoring() {
        monitoringActive = false;
        if (sessionWatchdogThread != null) {
            sessionWatchdogThread.interrupt();
            sessionWatchdogThread = null;
        }
    }

    public void invalidateSession(boolean resetP2pPort) {
        synchronized (loginLock) {
            cachedUserKey = 0;
            controlSocketDead.set(true);
            closeQuietly(controlSocket);
            controlSocket = null;
            if (resetP2pPort && mappedP2pLocalPort > 0 && T2u.isLibraryLoaded()) {
                try {
                    T2u.DelPort((char) mappedP2pLocalPort);
                } catch (Throwable ignored) {}
                mappedP2pLocalPort = 0;
            }
        }
    }

    public void connectAsync() {
        if (!isConfigured()) {
            notifyDvrStatus(false, "Toque para configurar DVR");
            return;
        }
        Thread t = new Thread(() -> {
            try {
                ensureLoggedIn(false);
            } catch (Exception e) {
                notifyDvrStatus(false, "Reconectando (" + getTargetLabel() + ")...");
            }
        }, "DvrP2pLoginWorker");
        t.setDaemon(true);
        t.start();
    }

    private long acquireConnectStaggerMs(boolean priority, int streamType) {
        if (priority) {
            return 0L;
        }
        long stepMs = (streamType == 0) ? 170L : 45L;
        long maxDelayMs = (streamType == 0) ? 750L : 400L;
        long now = SystemClock.uptimeMillis();
        while (true) {
            long prev = nextStaggerDeadlineMs.get();
            long scheduled = Math.min(now + maxDelayMs, Math.max(prev, now) + stepMs);
            if (nextStaggerDeadlineMs.compareAndSet(prev, scheduled)) {
                return Math.max(0L, scheduled - now);
            }
        }
    }

    private static boolean isTcpReachable(String host, int port, int timeoutMs) {
        if (host == null || host.trim().isEmpty() || port <= 0) {
            return false;
        }
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host.trim(), port), timeoutMs);
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            closeQuietly(s);
        }
    }

    private int ensureP2pTunnelOpen() throws IOException {
        if (!T2u.isLibraryLoaded()) {
            throw new IOException("Biblioteca P2P não carregada");
        }
        if (!t2uInitialized) {
            T2u.Init(P2P_CLOUD_SERVER, P2P_CLOUD_PORT, "");
            t2uInitialized = true;
        }

        if (mappedP2pLocalPort > 0) {
            int pst = T2u.PortStatus((char) mappedP2pLocalPort);
            if (pst == 1) {
                return mappedP2pLocalPort;
            }
            try {
                T2u.DelPort((char) mappedP2pLocalPort);
            } catch (Throwable ignored) {}
            mappedP2pLocalPort = 0;
        }

        notifyDvrStatus(false, "Nuvem P2P • Conectando " + dvrP2pId + "...");

        int svrStatus = T2u.Status();
        for (int i = 0; i < 35 && svrStatus != 1; i++) {
            if (svrStatus < 0) {
                T2u.Init(P2P_CLOUD_SERVER, P2P_CLOUD_PORT, "");
            }
            try {
                Thread.sleep(160);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrompido ao conectar P2P");
            }
            svrStatus = T2u.Status();
        }

        int localPort = T2u.AddPort(dvrP2pId, (char) dvrPort, (char) 0);
        if (localPort <= 0) {
            throw new IOException("Falha ao criar porta P2P para " + dvrP2pId);
        }

        for (int i = 0; i < 45; i++) {
            int pst = T2u.PortStatus((char) localPort);
            if (pst == 1) {
                mappedP2pLocalPort = localPort;
                return localPort;
            }
            if (pst < 0) {
                break;
            }
            try {
                Thread.sleep(160);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
        }

        try {
            T2u.DelPort((char) localPort);
        } catch (Throwable ignored) {}
        throw new IOException("Tempo esgotado no túnel P2P (" + dvrP2pId + ")");
    }

    public int ensureLoggedIn(boolean forceReset) throws IOException {
        if (!isConfigured()) {
            notifyDvrStatus(false, "Toque para configurar DVR");
            throw new IOException("DVR não configurado");
        }
        synchronized (loginLock) {
            if (!forceReset
                    && cachedUserKey != 0
                    && controlSocket != null
                    && controlSocket.isConnected()
                    && !controlSocket.isClosed()
                    && !controlSocketDead.get()
                    && activeTargetPort > 0) {
                return cachedUserKey;
            }

            boolean prevWasP2p = activeViaP2p;
            boolean hadConnectedBefore = hasConnectedOnce;

            closeQuietly(controlSocket);
            controlSocket = null;
            cachedUserKey = 0;
            controlSocketDead.set(true);

            IOException lastErr = null;

            // 1. Smart LAN Fast-Path (450ms): prioriza rede local direta se o celular estiver no mesmo Wi-Fi
            if (dvrHost != null && !dvrHost.trim().isEmpty() && isTcpReachable(dvrHost, dvrPort, 450)) {
                try {
                    int key = performTcpLogin(dvrHost, dvrPort, 3500);
                    this.activeTargetHost = dvrHost;
                    this.activeTargetPort = dvrPort;
                    this.activeViaP2p = false;
                    this.hasConnectedOnce = true;
                    String statusStr = "Online • " + dvrHost + " (LAN)";
                    notifyDvrStatus(true, statusStr);
                    if (hadConnectedBefore && prevWasP2p) {
                        notifyRouteChanged(false, statusStr);
                    }
                    return key;
                } catch (IOException lanFastEx) {
                    lastErr = lanFastEx;
                }
            }

            // 2. Nuvem P2P (4G/5G ou Wi-Fi externo)
            if (preferCloudP2p && dvrP2pId != null && !dvrP2pId.isEmpty() && T2u.isLibraryLoaded()) {
                try {
                    int p2pLocalPort = ensureP2pTunnelOpen();
                    int key = performTcpLogin("127.0.0.1", p2pLocalPort, 4500);
                    this.activeTargetHost = "127.0.0.1";
                    this.activeTargetPort = p2pLocalPort;
                    this.activeViaP2p = true;
                    this.hasConnectedOnce = true;
                    String statusStr = "Nuvem P2P • " + dvrP2pId;
                    notifyDvrStatus(true, statusStr);
                    if (hadConnectedBefore && !prevWasP2p) {
                        notifyRouteChanged(true, statusStr);
                    }
                    return key;
                } catch (IOException p2pEx) {
                    lastErr = p2pEx;
                    if (mappedP2pLocalPort > 0) {
                        try {
                            T2u.DelPort((char) mappedP2pLocalPort);
                        } catch (Throwable ignored) {}
                        mappedP2pLocalPort = 0;
                    }
                }
            }

            // 3. Fallback direto IP/Host se túnel P2P falhar
            if (dvrHost != null && !dvrHost.trim().isEmpty()) {
                try {
                    notifyDvrStatus(false, "Tentando rede local " + dvrHost + ":" + dvrPort + "...");
                    int key = performTcpLogin(dvrHost, dvrPort, 3500);
                    this.activeTargetHost = dvrHost;
                    this.activeTargetPort = dvrPort;
                    this.activeViaP2p = false;
                    this.hasConnectedOnce = true;
                    String statusStr = "Online • " + dvrHost + " (LAN)";
                    notifyDvrStatus(true, statusStr);
                    if (hadConnectedBefore && prevWasP2p) {
                        notifyRouteChanged(false, statusStr);
                    }
                    return key;
                } catch (IOException lanEx) {
                    if (lastErr == null) lastErr = lanEx;
                }
            }

            notifyDvrStatus(false, "Reconectando • " + getTargetLabel());
            throw (lastErr != null) ? lastErr : new IOException("Falha ao conectar ao DVR " + getTargetLabel());
        }
    }

    private int performTcpLogin(String targetHost, int targetPort, int connectTimeoutMs) throws IOException {
        Socket sock = new Socket();
        try {
            sock.setTcpNoDelay(true);
            sock.setKeepAlive(true);
            sock.setSoTimeout(5500);
            sock.connect(new InetSocketAddress(targetHost, targetPort), connectTimeoutMs);

            byte[] loginBody = new byte[80];
            byte[] userBytes = dvrUser.getBytes(StandardCharsets.US_ASCII);
            byte[] passBytes = dvrPass.getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(userBytes, 0, loginBody, 0, Math.min(userBytes.length, 35));
            System.arraycopy(passBytes, 0, loginBody, 36, Math.min(passBytes.length, 43));

            byte[] loginPkt = RaysharpCipher.buildPacket(0x1F, 1, loginBody);
            OutputStream out = sock.getOutputStream();
            out.write(loginPkt);
            out.flush();

            InputStream in = sock.getInputStream();
            byte[] respHdr = readExact(in, 16);
            byte[] decHdr = RaysharpCipher.decrypt(respHdr, 2, 14);
            int bodyLen = RaysharpCipher.readUint32LE(decHdr, 6);
            if (bodyLen <= 0 || bodyLen > 16384) {
                bodyLen = 1232;
            }

            byte[] respBody = readExact(in, bodyLen);
            byte[] decBody = RaysharpCipher.decrypt(respBody, 0, bodyLen);
            if (decBody.length < 164) {
                throw new IOException("Resposta de login inválida do DVR");
            }

            int key = RaysharpCipher.readUint32LE(decBody, 160);
            if (key == 0) {
                throw new IOException("Usuário ou senha incorretos no DVR");
            }

            // Mantém o controlSocket aberto indefinidamente sem timeout de leitura passiva
            sock.setSoTimeout(0);
            this.controlSocket = sock;
            this.cachedUserKey = key;
            this.controlSocketDead.set(false);
            startControlSocketWatcher(sock);
            return key;
        } catch (IOException ex) {
            closeQuietly(sock);
            throw ex;
        }
    }

    private void startControlSocketWatcher(final Socket watchedSock) {
        Thread watcher = new Thread(() -> {
            byte[] sink = new byte[256];
            try {
                InputStream watchIn = watchedSock.getInputStream();
                while (watchedSock == this.controlSocket && !watchedSock.isClosed()) {
                    int n = watchIn.read(sink);
                    if (n < 0) {
                        break;
                    }
                }
            } catch (IOException ignored) {
            } finally {
                if (watchedSock == this.controlSocket) {
                    controlSocketDead.set(true);
                }
            }
        }, "OVCtrlWatch");
        watcher.setDaemon(true);
        watcher.start();
    }

    private void notifyDvrStatus(boolean connected, String text) {
        StatusListener l = this.statusListener;
        if (l != null) {
            mainHandler.post(() -> l.onDvrConnectionState(connected, text));
        }
    }

    private void notifyRouteChanged(boolean nowViaP2p, String statusText) {
        RouteChangeListener l = this.routeChangeListener;
        if (l != null) {
            mainHandler.post(() -> l.onRouteChanged(nowViaP2p, statusText));
        }
    }

    public StreamWorker startChannelStream(
            int channelIndex,
            int streamType,
            boolean priority,
            Surface surface,
            TileStreamListener listener) {
        StreamWorker worker = new StreamWorker(channelIndex, streamType, priority, surface, listener);
        worker.start();
        return worker;
    }

    private static final class RsfmClockTracker {
        private boolean hasPts = false;
        private long lastPtsRaw = 0L;
        private boolean hasTime = false;
        private long lastTimeRaw = 0L;
        private long emaDurationUs = 66_667L;
        private boolean emaInitialized = false;

        long nextDurationUs(long ptsRaw, long timeRaw, int fpsHint) {
            long hintUs = (fpsHint >= 8 && fpsHint <= 60) ? (1_000_000L / fpsHint) : 66_667L;
            if (!emaInitialized) {
                emaDurationUs = hintUs;
                emaInitialized = true;
            }
            long resolved = -1L;

            if (hasPts && ptsRaw > lastPtsRaw) {
                long delta = ptsRaw - lastPtsRaw;
                if (delta >= 25_000L && delta <= 120_000L) {
                    resolved = delta;
                } else if (delta >= 25L && delta <= 120L) {
                    resolved = delta * 1000L;
                }
            }
            if (resolved < 0L && hasTime && timeRaw > lastTimeRaw) {
                long dt = timeRaw - lastTimeRaw;
                if (dt >= 25_000L && dt <= 120_000L) {
                    resolved = dt;
                }
            }

            hasPts = true;
            lastPtsRaw = ptsRaw;
            hasTime = true;
            lastTimeRaw = timeRaw;

            if (resolved > 0L) {
                emaDurationUs = Math.round(emaDurationUs * 0.85 + resolved * 0.15);
            }
            long lo = Math.max(25_000L, Math.round(emaDurationUs * 0.80));
            long hi = Math.min(100_000L, Math.round(emaDurationUs * 1.20));
            long candidate = (resolved > 0L) ? resolved : emaDurationUs;
            return Math.max(lo, Math.min(hi, candidate));
        }
    }

    private static final class EncodedFrame {
        final boolean isKeyframe;
        final int width;
        final int height;
        final long durationUs;
        final byte[] annexB;

        EncodedFrame(boolean isKeyframe, int width, int height, long durationUs, byte[] annexB) {
            this.isKeyframe = isKeyframe;
            this.width = width;
            this.height = height;
            this.durationUs = durationUs;
            this.annexB = annexB;
        }
    }

    public final class StreamWorker {
        private final int channelIndex;
        private final int streamType;
        private final boolean prioritySlot;
        private final Surface surface;
        private final TileStreamListener listener;
        private final AtomicBoolean running = new AtomicBoolean(true);
        private volatile Socket streamSocket;
        private Thread netThread;

        private final Mp4DirectMuxer.H264PreEventBuffer preBuffer =
                new Mp4DirectMuxer.H264PreEventBuffer(10_000L, 5 * 1024 * 1024);

        private final Object recordLock = new Object();
        private Mp4DirectMuxer.Mp4DirectRecorder activeRecorder = null;
        private long recordingStartMs = 0L;
        private int recordingCh = -1;
        private int currentW;
        private int currentH;

        StreamWorker(int channelIndex, int streamType, boolean prioritySlot, Surface surface, TileStreamListener listener) {
            this.channelIndex = channelIndex;
            this.streamType = streamType;
            this.prioritySlot = prioritySlot;
            this.surface = surface;
            this.listener = listener;
            this.currentW = (streamType == 0) ? 1280 : 352;
            this.currentH = (streamType == 0) ? 720 : 240;
        }

        public void start() {
            netThread = new Thread(this::netLoop, "OVNet-CH" + (channelIndex + 1));
            netThread.setDaemon(true);
            netThread.start();
        }

        public void stop() {
            running.set(false);
            finalizePendingRecordingSilently();
            closeQuietly(streamSocket);
            if (netThread != null) {
                netThread.interrupt();
            }
        }

        public boolean isRecordingMp4() {
            synchronized (recordLock) {
                return activeRecorder != null;
            }
        }

        public int getRecordingElapsedSeconds() {
            synchronized (recordLock) {
                if (activeRecorder == null) return 0;
                return (int) Math.max(0L, (SystemClock.elapsedRealtime() - recordingStartMs) / 1000L);
            }
        }

        public boolean startMp4Recording(int chIdx) {
            synchronized (recordLock) {
                if (activeRecorder != null) {
                    return true;
                }
                try {
                    Mp4DirectMuxer.Mp4DirectRecorder rec = Mp4DirectMuxer.Mp4DirectRecorder.start(
                            appContext, chIdx, currentW, currentH);
                    List<Mp4DirectMuxer.RawH264Packet> buffered = preBuffer.snapshotPackets();
                    for (Mp4DirectMuxer.RawH264Packet pkt : buffered) {
                        rec.writePacket(pkt);
                    }
                    activeRecorder = rec;
                    recordingCh = chIdx;
                    recordingStartMs = SystemClock.elapsedRealtime();
                    return true;
                } catch (IOException e) {
                    return false;
                }
            }
        }

        public void stopMp4RecordingAsync(RecordingResultListener callback) {
            final Mp4DirectMuxer.Mp4DirectRecorder recToFinish;
            final int ch;
            final int elapsedSec;
            synchronized (recordLock) {
                recToFinish = activeRecorder;
                activeRecorder = null;
                ch = (recordingCh >= 0) ? recordingCh : channelIndex;
                elapsedSec = (int) Math.max(1L, (SystemClock.elapsedRealtime() - recordingStartMs) / 1000L);
            }
            if (recToFinish == null) {
                if (callback != null) {
                    mainHandler.post(() -> callback.onRecordingSaved(null, "", 0, "Nenhuma gravação ativa"));
                }
                return;
            }
            exportRecorderInBackground(recToFinish, ch, elapsedSec, callback);
        }

        private void finalizePendingRecordingSilently() {
            final Mp4DirectMuxer.Mp4DirectRecorder recToFinish;
            final int ch;
            final int elapsedSec;
            synchronized (recordLock) {
                recToFinish = activeRecorder;
                activeRecorder = null;
                ch = (recordingCh >= 0) ? recordingCh : channelIndex;
                elapsedSec = (int) Math.max(1L, (SystemClock.elapsedRealtime() - recordingStartMs) / 1000L);
            }
            if (recToFinish != null) {
                exportRecorderInBackground(recToFinish, ch, elapsedSec, autoFinalizeRecordingListener);
            }
        }

        private void exportRecorderInBackground(
                Mp4DirectMuxer.Mp4DirectRecorder rec,
                int chIdx,
                int elapsedSec,
                RecordingResultListener callback) {
            Thread saver = new Thread(() -> {
                String timeStamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
                String fileName = "OpenVision_CH" + (chIdx + 1) + "_" + timeStamp + ".mp4";
                try {
                    Uri uri = rec.finishAndExportToMediaStore(appContext, fileName);
                    if (callback != null) {
                        mainHandler.post(() -> {
                            if (uri != null) {
                                callback.onRecordingSaved(uri, fileName, elapsedSec, null);
                            } else {
                                callback.onRecordingSaved(null, fileName, 0, "Aguarde pelo menos 1 quadro-chave para gravar vídeo");
                            }
                        });
                    }
                } catch (Exception e) {
                    rec.abortAndDelete();
                    if (callback != null) {
                        String msg = e.getMessage() != null ? e.getMessage() : "Falha ao salvar MP4";
                        mainHandler.post(() -> callback.onRecordingSaved(null, fileName, 0, msg));
                    }
                }
            }, "Mp4Exporter-CH" + (chIdx + 1));
            saver.setDaemon(true);
            saver.start();
        }

        /**
         * Sessão dedicada de MediaCodec com 2 threads paralelas:
         * - MRIn: alimenta entrada do codec sem descartar P-frames (espera buffer livre)
         * - MROut: drena e libera saída imediatamente ao Surface do TextureView
         */
        private final class DecoderSession {
            private final MediaCodec codec;
            private volatile boolean sessionRunning = true;
            private volatile boolean failed = false;
            private final boolean adaptiveSupported;
            private volatile int curW;
            private volatile int curH;
            private volatile boolean notifiedFirstFrame = false;

            private final Object queueLock = new Object();
            private final ArrayDeque<EncodedFrame> queue = new ArrayDeque<>(45);
            private final Thread inThread;
            private final Thread outThread;

            DecoderSession(EncodedFrame firstKeyFrame) throws IOException {
                this.curW = firstKeyFrame.width;
                this.curH = firstKeyFrame.height;

                MediaCodec mc = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
                boolean adaptive = supportsAdaptivePlayback(mc);
                this.adaptiveSupported = adaptive;

                MediaFormat format = MediaFormat.createVideoFormat(
                        MediaFormat.MIMETYPE_VIDEO_AVC, firstKeyFrame.width, firstKeyFrame.height);
                NalConfig nalCfg = extractSpsPps(firstKeyFrame.annexB);
                if (nalCfg.sps != null) {
                    format.setByteBuffer("csd-0", ByteBuffer.wrap(nalCfg.sps));
                }
                if (nalCfg.pps != null) {
                    format.setByteBuffer("csd-1", ByteBuffer.wrap(nalCfg.pps));
                }
                if (adaptive) {
                    try {
                        format.setInteger(MediaFormat.KEY_MAX_WIDTH, Math.max(1280, firstKeyFrame.width));
                        format.setInteger(MediaFormat.KEY_MAX_HEIGHT, Math.max(720, firstKeyFrame.height));
                    } catch (Exception ignored) {}
                }
                try {
                    format.setInteger(MediaFormat.KEY_PRIORITY, 0);
                } catch (Exception ignored) {}
                try {
                    format.setInteger(MediaFormat.KEY_OPERATING_RATE, 60);
                } catch (Exception ignored) {}
                if (Build.VERSION.SDK_INT >= 30) {
                    try {
                        format.setInteger("low-latency", 1);
                    } catch (Exception ignored) {}
                }
                format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Math.max(524288, firstKeyFrame.annexB.length * 2));

                try {
                    mc.configure(format, surface, null, 0);
                    mc.start();
                } catch (Exception e) {
                    releaseCodecQuietly(mc, false);
                    throw new IOException("Falha ao iniciar MediaCodec AVC: " + e.getMessage(), e);
                }

                this.codec = mc;
                enqueue(firstKeyFrame);

                this.outThread = new Thread(this::outputDrainLoop, "OVOut-CH" + (channelIndex + 1));
                this.outThread.setDaemon(true);
                this.outThread.start();

                this.inThread = new Thread(this::inputFeedLoop, "OVIn-CH" + (channelIndex + 1));
                this.inThread.setDaemon(true);
                this.inThread.start();
            }

            boolean isFailed() {
                return failed;
            }

            boolean needsResizeRecreate(EncodedFrame frame) {
                return !adaptiveSupported && frame.isKeyframe && (frame.width != curW || frame.height != curH);
            }

            int getPendingQueueSize() {
                synchronized (queueLock) {
                    return queue.size();
                }
            }

            void enqueue(EncodedFrame frame) {
                if (!sessionRunning || failed) return;
                synchronized (queueLock) {
                    if (queue.size() >= 45) {
                        int latestKfIdx = -1;
                        int idx = 0;
                        for (EncodedFrame f : queue) {
                            if (f.isKeyframe) latestKfIdx = idx;
                            idx++;
                        }
                        if (latestKfIdx > 0) {
                            for (int i = 0; i < latestKfIdx; i++) {
                                queue.pollFirst();
                            }
                        } else {
                            queue.clear();
                        }
                    }
                    queue.addLast(frame);
                    queueLock.notifyAll();
                }
            }

            private void inputFeedLoop() {
                long ptsUs = 0L;
                try {
                    while (sessionRunning && running.get()) {
                        EncodedFrame frame;
                        synchronized (queueLock) {
                            while (queue.isEmpty() && sessionRunning && running.get()) {
                                queueLock.wait(25L);
                            }
                            if (!sessionRunning || !running.get()) {
                                break;
                            }
                            // Se acumular > 28 frames de atraso extremo de rede, salta limpo para o Keyframe mais recente
                            if (queue.size() > 28) {
                                int latestKfIdx = -1;
                                int idx = 0;
                                for (EncodedFrame f : queue) {
                                    if (f.isKeyframe) latestKfIdx = idx;
                                    idx++;
                                }
                                if (latestKfIdx > 0) {
                                    for (int i = 0; i < latestKfIdx; i++) {
                                        queue.pollFirst();
                                    }
                                }
                            }
                            frame = queue.pollFirst();
                        }

                        if (frame == null) continue;

                        // Nunca descarta P-frames por INFO_TRY_AGAIN_LATER: aguarda MROut liberar saída
                        while (sessionRunning && running.get()) {
                            int inIdx = codec.dequeueInputBuffer(10_000L);
                            if (inIdx >= 0) {
                                ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                                if (inBuf != null) {
                                    inBuf.clear();
                                    int toWrite = Math.min(inBuf.remaining(), frame.annexB.length);
                                    inBuf.put(frame.annexB, 0, toWrite);
                                    int flags = frame.isKeyframe ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                                    codec.queueInputBuffer(inIdx, 0, toWrite, ptsUs, flags);
                                    ptsUs += frame.durationUs;
                                }
                                break;
                            }
                        }
                    }
                } catch (InterruptedException ignored) {
                } catch (Exception e) {
                    failed = true;
                } finally {
                    sessionRunning = false;
                    synchronized (queueLock) {
                        queueLock.notifyAll();
                    }
                }
            }

            private void outputDrainLoop() {
                MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
                long lastRenderNs = 0L;
                long lastOutPtsUs = -1L;
                try {
                    while (sessionRunning && running.get()) {
                        int outIdx = codec.dequeueOutputBuffer(bufferInfo, 15_000L);
                        if (outIdx >= 0) {
                            if (!notifiedFirstFrame) {
                                lastRenderNs = SystemClock.elapsedRealtimeNanos();
                                lastOutPtsUs = bufferInfo.presentationTimeUs;
                                codec.releaseOutputBuffer(outIdx, true);
                                notifiedFirstFrame = true;
                                final int fw = curW;
                                final int fh = curH;
                                if (listener != null) {
                                    mainHandler.post(() -> listener.onFirstFrameDecoded(fw, fh));
                                }
                            } else {
                                long ptsUs = bufferInfo.presentationTimeUs;
                                long nominalUs = (lastOutPtsUs >= 0L && ptsUs > lastOutPtsUs)
                                        ? (ptsUs - lastOutPtsUs)
                                        : 66_667L;
                                nominalUs = Math.max(25_000L, Math.min(100_000L, nominalUs));
                                lastOutPtsUs = ptsUs;

                                int backlog = getPendingQueueSize();
                                double factor;
                                if (backlog <= 0) {
                                    factor = 1.06;
                                } else if (backlog <= 2) {
                                    factor = 1.00;
                                } else if (backlog <= 6) {
                                    factor = 0.86;
                                } else if (backlog <= 12) {
                                    factor = 0.74;
                                } else {
                                    factor = 0.58;
                                }

                                long targetIntervalNs = Math.round(nominalUs * 1000.0 * factor);
                                long scheduledNs = lastRenderNs + targetIntervalNs;
                                long nowNs = SystemClock.elapsedRealtimeNanos();
                                long waitNs = scheduledNs - nowNs;

                                if (waitNs > 1_500_000L) {
                                    long sleepNs = Math.min(waitNs, 95_000_000L);
                                    try {
                                        Thread.sleep(sleepNs / 1_000_000L, (int) (sleepNs % 1_000_000L));
                                    } catch (InterruptedException ie) {
                                        Thread.currentThread().interrupt();
                                        codec.releaseOutputBuffer(outIdx, false);
                                        break;
                                    }
                                    if (!sessionRunning || !running.get()) {
                                        codec.releaseOutputBuffer(outIdx, false);
                                        break;
                                    }
                                    nowNs = SystemClock.elapsedRealtimeNanos();
                                }
                                // Re-âncora anti-câmera-rápida: impede acúmulo de dívida após engasgos de rede
                                lastRenderNs = Math.max(scheduledNs, nowNs - (nominalUs * 450L));
                                codec.releaseOutputBuffer(outIdx, true);
                            }
                        } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            try {
                                MediaFormat outFmt = codec.getOutputFormat();
                                int ow = outFmt.getInteger(MediaFormat.KEY_WIDTH);
                                int oh = outFmt.getInteger(MediaFormat.KEY_HEIGHT);
                                if (ow > 0 && oh > 0) {
                                    curW = ow;
                                    curH = oh;
                                }
                            } catch (Exception ignored) {}
                        }
                    }
                } catch (Exception e) {
                    failed = true;
                } finally {
                    sessionRunning = false;
                    synchronized (queueLock) {
                        queueLock.notifyAll();
                    }
                }
            }

            void close() {
                sessionRunning = false;
                synchronized (queueLock) {
                    queueLock.notifyAll();
                }
                try {
                    inThread.join(300L);
                } catch (InterruptedException ignored) {}
                try {
                    outThread.join(300L);
                } catch (InterruptedException ignored) {}
                releaseCodecQuietly(codec, true);
            }
        }

        private void netLoop() {
            if (!isConfigured()) {
                if (listener != null) {
                    mainHandler.post(() -> listener.onStreamError("Configure seu DVR no botão ⚙"));
                }
                return;
            }
            long staggerMs = acquireConnectStaggerMs(prioritySlot, streamType);
            if (staggerMs > 0L) {
                try {
                    Thread.sleep(staggerMs);
                } catch (InterruptedException ie) {
                    return;
                }
            }

            long backoffMs = 350L;

            while (running.get()) {
                Socket sock = null;
                DecoderSession decSession = null;
                try {
                    if (listener != null) {
                        mainHandler.post(listener::onStreamConnecting);
                    }

                    int userKey = ensureLoggedIn(false);
                    if (!running.get()) break;

                    String host = activeTargetHost;
                    int port = activeTargetPort;
                    final boolean viaP2pNow = activeViaP2p;
                    if (port <= 0) {
                        throw new IOException("Endpoint ainda não inicializado");
                    }

                    sock = new Socket();
                    this.streamSocket = sock;
                    sock.setTcpNoDelay(true);
                    sock.setKeepAlive(true);
                    sock.setReceiveBufferSize(524288); // Antes do SYN para Window Scaling
                    sock.setSoTimeout(8000);
                    sock.connect(new InetSocketAddress(host, port), 4500);

                    byte[] prevBody = new byte[12];
                    RaysharpCipher.writeUint32LE(prevBody, 0, channelIndex);
                    prevBody[4] = (byte) (streamType & 0xFF);
                    prevBody[5] = 1;
                    prevBody[6] = 0;
                    prevBody[7] = 0;
                    RaysharpCipher.writeUint32LE(prevBody, 8, userKey);

                    int seq = packetSeq.getAndIncrement();
                    byte[] prevPkt = RaysharpCipher.buildPacket(0x47, seq, prevBody);

                    OutputStream out = sock.getOutputStream();
                    out.write(prevPkt);
                    out.flush();

                    BufferedInputStream in = new BufferedInputStream(sock.getInputStream(), 65536);
                    readExact(in, 16); // Preview ACK

                    backoffMs = 350L;

                    byte[] chunkHdr = new byte[12];
                    ByteRingBuffer assembler = new ByteRingBuffer(262144);
                    byte[] rsfmHdr = new byte[40];
                    RsfmClockTracker clockTracker = new RsfmClockTracker();

                    long teleWindowStartMs = SystemClock.elapsedRealtime();
                    int teleFrames = 0;
                    long teleBytes = 0;

                    double emaPBytes = 0.0;
                    int pWarmup = 0;
                    long lastMotionNotifyMs = 0L;

                    while (running.get()) {
                        readExactInto(in, chunkHdr, 0, 12);
                        int chunkLen = RaysharpCipher.readUint16LE(chunkHdr, 10);
                        if (chunkLen <= 0 || chunkLen > 65535) {
                            throw new IOException("Bloco inválido: " + chunkLen);
                        }
                        assembler.readFromStream(in, chunkLen);

                        while (running.get() && assembler.available() >= 40) {
                            if (!assembler.startsWithRsfm()) {
                                int skipped = assembler.skipToRsfm();
                                if (skipped < 0 || assembler.available() < 40) {
                                    break;
                                }
                            }

                            assembler.peek(rsfmHdr, 40);
                            byte frameType = rsfmHdr[4];
                            int payloadLen = RaysharpCipher.readUint32LE(rsfmHdr, 12);
                            long timeRaw = RaysharpCipher.readUint64LE(rsfmHdr, 16);
                            long ptsRaw = RaysharpCipher.readUint64LE(rsfmHdr, 24);
                            int width = RaysharpCipher.readUint16LE(rsfmHdr, 32);
                            int height = RaysharpCipher.readUint16LE(rsfmHdr, 34);
                            int fpsHint = rsfmHdr[36] & 0xFF;

                            if (payloadLen <= 0 || payloadLen > 1048576) {
                                assembler.consume(4);
                                continue;
                            }

                            int totalFrameBytes = 40 + payloadLen;
                            if (assembler.available() < totalFrameBytes) {
                                break;
                            }

                            assembler.consume(40);
                            byte[] h264Data = assembler.take(payloadLen);

                            if (frameType != 'I' && frameType != 'P') {
                                continue;
                            }

                            if (width <= 0) width = (streamType == 0) ? 1280 : 352;
                            if (height <= 0) height = (streamType == 0) ? 720 : 240;
                            currentW = width;
                            currentH = height;

                            boolean isKey = (frameType == 'I');
                            long nowMs = SystemClock.elapsedRealtime();
                            long durationUs = clockTracker.nextDurationUs(ptsRaw, timeRaw, fpsHint);

                            // Movimento Zero-GPU na thread de rede (picos de P-frames)
                            if (!isKey) {
                                if (pWarmup < 5) {
                                    emaPBytes = (pWarmup == 0)
                                            ? payloadLen
                                            : (emaPBytes * 0.7 + payloadLen * 0.3);
                                    pWarmup++;
                                } else {
                                    boolean spike = payloadLen > (emaPBytes * 1.48) && payloadLen > (emaPBytes + 280.0);
                                    if (spike) {
                                        emaPBytes = emaPBytes * 0.92 + payloadLen * 0.08;
                                        if (nowMs - lastMotionNotifyMs >= 600L) {
                                            lastMotionNotifyMs = nowMs;
                                            if (listener != null) {
                                                mainHandler.post(listener::onStreamMotionDetected);
                                            }
                                        }
                                    } else {
                                        emaPBytes = emaPBytes * 0.88 + payloadLen * 0.12;
                                    }
                                }
                            }

                            // Alimenta Pré-Buffer 10s + Gravador .MP4 (zero perda)
                            Mp4DirectMuxer.RawH264Packet rawPkt =
                                    new Mp4DirectMuxer.RawH264Packet(isKey, nowMs, width, height, h264Data);
                            preBuffer.push(rawPkt);
                            synchronized (recordLock) {
                                if (activeRecorder != null) {
                                    try {
                                        activeRecorder.writePacket(rawPkt);
                                    } catch (IOException ignored) {}
                                }
                            }

                            teleFrames++;
                            teleBytes += payloadLen;
                            long elapsedTele = nowMs - teleWindowStartMs;
                            if (elapsedTele >= 1200L) {
                                final float fps = (teleFrames * 1000f) / (float) elapsedTele;
                                final int kbps = (int) ((teleBytes * 8L) / elapsedTele);
                                final int tw = width;
                                final int th = height;
                                teleFrames = 0;
                                teleBytes = 0;
                                teleWindowStartMs = nowMs;
                                if (listener != null) {
                                    mainHandler.post(() -> listener.onStreamTelemetry(tw, th, fps, kbps, viaP2pNow));
                                }
                            }

                            EncodedFrame ef = new EncodedFrame(isKey, width, height, durationUs, h264Data);
                            if (decSession == null || decSession.isFailed() || decSession.needsResizeRecreate(ef)) {
                                if (!isKey) {
                                    continue;
                                }
                                if (decSession != null) {
                                    decSession.close();
                                    decSession = null;
                                }
                                decSession = new DecoderSession(ef);
                            } else {
                                decSession.enqueue(ef);
                            }
                        }
                    }
                } catch (Exception e) {
                    if (!running.get()) {
                        break;
                    }
                    if (listener != null) {
                        mainHandler.post(() -> listener.onStreamError("Reconectando vídeo..."));
                    }
                    try {
                        Thread.sleep(backoffMs);
                        backoffMs = Math.min(3000L, backoffMs * 2L);
                    } catch (InterruptedException ie) {
                        break;
                    }
                } finally {
                    if (decSession != null) {
                        decSession.close();
                        decSession = null;
                    }
                    closeQuietly(sock);
                }
            }
        }
    }

    private static boolean supportsAdaptivePlayback(MediaCodec codec) {
        try {
            MediaCodecInfo info = codec.getCodecInfo();
            MediaCodecInfo.CodecCapabilities caps = info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC);
            return caps != null && caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_AdaptivePlayback);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static final class NalConfig {
        byte[] sps;
        byte[] pps;
    }

    private static NalConfig extractSpsPps(byte[] annexB) {
        NalConfig cfg = new NalConfig();
        int len = annexB.length;
        int i = 0;
        while (i < len - 4) {
            int scLen = startCodeLen(annexB, i);
            if (scLen > 0) {
                int nalStart = i;
                int hdrPos = i + scLen;
                if (hdrPos >= len) break;
                int nalType = annexB[hdrPos] & 0x1F;
                int next = hdrPos + 1;
                while (next < len - 3 && startCodeLen(annexB, next) == 0) {
                    next++;
                }
                int nalEnd = (next >= len - 3) ? len : next;
                if (nalType == 7 && cfg.sps == null) {
                    cfg.sps = Arrays.copyOfRange(annexB, nalStart, nalEnd);
                } else if (nalType == 8 && cfg.pps == null) {
                    cfg.pps = Arrays.copyOfRange(annexB, nalStart, nalEnd);
                }
                if (cfg.sps != null && cfg.pps != null) {
                    break;
                }
                i = nalEnd;
            } else {
                i++;
            }
        }
        return cfg;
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

    private static final class ByteRingBuffer {
        private byte[] buf;
        private int readPos = 0;
        private int writePos = 0;

        ByteRingBuffer(int initialCapacity) {
            this.buf = new byte[initialCapacity];
        }

        int available() {
            return writePos - readPos;
        }

        void ensureCapacity(int additionalBytes) {
            int avail = available();
            if (writePos + additionalBytes <= buf.length) {
                return;
            }
            if (avail + additionalBytes <= buf.length) {
                System.arraycopy(buf, readPos, buf, 0, avail);
                readPos = 0;
                writePos = avail;
                return;
            }
            int newCap = Math.max(buf.length * 2, avail + additionalBytes + 32768);
            byte[] next = new byte[newCap];
            System.arraycopy(buf, readPos, next, 0, avail);
            buf = next;
            readPos = 0;
            writePos = avail;
        }

        void readFromStream(InputStream in, int len) throws IOException {
            ensureCapacity(len);
            readExactInto(in, buf, writePos, len);
            writePos += len;
        }

        boolean startsWithRsfm() {
            return available() >= 4
                    && buf[readPos] == 'R'
                    && buf[readPos + 1] == 'S'
                    && buf[readPos + 2] == 'F'
                    && buf[readPos + 3] == 'm';
        }

        int skipToRsfm() {
            int found = RustNativeCore.findRsfm(buf, readPos, writePos);
            if (found >= readPos) {
                int skipped = found - readPos;
                readPos = found;
                return skipped;
            }
            int keep = Math.min(available(), 3);
            readPos = writePos - keep;
            return -1;
        }

        void peek(byte[] dst, int len) {
            System.arraycopy(buf, readPos, dst, 0, len);
        }

        void consume(int len) {
            readPos += len;
            if (readPos == writePos) {
                readPos = 0;
                writePos = 0;
            }
        }

        byte[] take(int len) {
            byte[] out = new byte[len];
            System.arraycopy(buf, readPos, out, 0, len);
            consume(len);
            return out;
        }
    }

    private static byte[] readExact(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        readExactInto(in, buf, 0, len);
        return buf;
    }

    private static void readExactInto(InputStream in, byte[] buf, int offset, int len) throws IOException {
        int total = 0;
        while (total < len) {
            int n = in.read(buf, offset + total, len - total);
            if (n < 0) {
                throw new EOFException("Conexão encerrada pelo DVR");
            }
            total += n;
        }
    }

    private static void releaseCodecQuietly(MediaCodec codec, boolean started) {
        if (codec == null) return;
        try {
            if (started) {
                codec.stop();
            }
        } catch (Exception ignored) {}
        try {
            codec.release();
        } catch (Exception ignored) {}
    }

    private static void closeQuietly(Socket sock) {
        if (sock == null) return;
        try {
            sock.close();
        } catch (Exception ignored) {}
    }
}
