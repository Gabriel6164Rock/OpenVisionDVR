# Arquitetura — OpenVision DVR

## Visão Geral dos Componentes

```mermaid
flowchart LR
    UI["MainActivity + CameraTileView\n(UI Nativa Android + Zoom/Pan)"] --> CFG["AppConfigManager\n(Perfis Multi-DVR & Mosaicos)"]
    UI --> DVR["DvrClient\n(Watchdog + Smart LAN + P2P)"]
    DVR -->|"LAN 450ms / Fallback"| TCP["Socket TCP :9000"]
    DVR -->|"4G/5G P2P"| T2U["com.vveye.T2u\n(libt2u.so)"]
    T2U --> CLOUD["Nuvem P2P (:8000)"]
    DVR --> CIPHER["RaysharpCipher\n(Handshake & Pacotes)"]
    CIPHER -->|"JNI"| RUST["RustNativeCore\n(libopenvision_rust.so)"]
    DVR -->|"H.264 Annex-B"| DEC["MediaCodec AVC\n(Threads OVNet / OVIn / OVOut)"]
    DVR -->|"Direct Stream Copy"| MUX["Mp4DirectMuxer\n(Pré-Buffer 10s + ISO BMFF)"]
```

## Fluxo de Vídeo em 3 Threads por Câmera

1. **`OVNet-CH<n>` (Rede & Desmontagem RSFm):** lê blocos TCP em buffer de `64 KB`, localiza quadros `RSFm` (via Rust JNI), calcula a taxa de bits/FPS de telemetria, detecta picos de movimento Zero-GPU nos tamanhos de P-frames e alimenta simultaneamente o pré-buffer circular de 10s (`Mp4DirectMuxer`) e a fila do decodificador.
2. **`OVIn-CH<n>` (Entrada do Codec):** envia quadros I/P ao `MediaCodec` sem descartar P-frames intermediários; se houver atraso extremo de rede (`> 28` quadros), salta de forma limpa para o Keyframe IDR mais recente.
3. **`OVOut-CH<n>` (Saída Sincronizada):** drena o `MediaCodec` direto para o `Surface` do `TextureView` com controle adaptativo de cadência para evitar travamentos ou efeito câmera rápida.
