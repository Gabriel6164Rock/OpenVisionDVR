<p align="center">
  <img src="docs/images/banner.png" alt="OpenVision DVR Banner" width="100%" />
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026--34)-34D399?style=for-the-badge&logo=android&logoColor=white" alt="Android 8+" />
  <img src="https://img.shields.io/badge/Java-11%20Nat%C3%ADvo-10B981?style=for-the-badge&logo=openjdk&logoColor=white" alt="Java 11" />
  <img src="https://img.shields.io/badge/Rust-JNI%20Core-059669?style=for-the-badge&logo=rust&logoColor=white" alt="Rust JNI" />
  <img src="https://img.shields.io/badge/Licen%C3%A7a-MIT-1E2C26?style=for-the-badge" alt="MIT License" />
</p>

**OpenVision DVR** é um cliente Android 100% nativo (**Java + Rust JNI**) para visualização ao vivo e gravação direta de câmeras em DVRs compatíveis com o protocolo **Raysharp / E.C.D Mobile (porta TCP 9000)** e túnel **Nuvem P2P (`libt2u`)**.

> **Privacidade por padrão:** este repositório não contém nenhum IP, código P2P, usuário, senha ou keystore privada. Na primeira abertura, o app solicita que você informe os dados do seu próprio DVR.

---

## Capturas de Tela

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/images/mobile-grid.png" alt="Grade Multi-Câmera OpenVision DVR" width="320" /><br />
      <sub><b>Grade 2×2 com HUD de telemetria, detecção MOV e gatilho MP4</b></sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/images/mobile-dvr-setup.png" alt="Configuração Multi-DVR" width="320" /><br />
      <sub><b>Painel Multi-DVR &amp; Sistema (Nuvem P2P + Fallback LAN)</b></sub>
    </td>
  </tr>
</table>

---

## Recursos Principais

- **Conexão Inteligente (LAN Fast-Path + Nuvem P2P):** verifica a rede local em até `450 ms` quando o celular está no mesmo Wi-Fi do DVR e alterna automaticamente para a nuvem P2P (`libt2u`) em redes 4G/5G ou externas.
- **Multi-DVR & Mosaicos Salvos:** cadastre múltiplos DVRs, alterne layouts (`1`, `4`, `6`, `1+5`, `9` e `16` canais), renomeie canais, salve mosaicos customizados e ative **Ronda Automática**.
- **Qualidade Dinâmica Auto + SD/HD:** escolha por câmera ou globalmente entre **SD Fixo** (Sub Stream leve), **HD Fixo** (Main Stream) ou **Dinâmico Auto** (sobe para HD automaticamente ao ampliar a câmera ou aplicar zoom digital `>= 1.5x`).
- **Pinça 1x–8x & Pan por Arraste:** aceleração por hardware via `TextureView` + `MediaCodec` AVC em pipeline assíncrono de 3 threads (`OVNet` / `OVIn` / `OVOut`).
- **Gravação MP4 Direct Stream Copy:** encapsula pacotes H.264 Annex-B direto em ISO BMFF (`.mp4`) sem reencodificação na CPU, incluindo **pré-buffer circular de 10 segundos** para não perder o início de um evento.
- **Foto, Galeria Integrada & PiP:** captura instantânea em `Pictures/OpenVisionDVR`, gravações em `Movies/OpenVisionDVR`, Picture-in-Picture (Android 8+) e tela cheia imersiva com HUD retrátil.
- **Motor Nativo Rust (`no_std` JNI):** permutação de bits do protocolo Raysharp, busca de quadros `RSFm` e análise de movimento compilados para `arm64-v8a` e `armeabi-v7a`, com fallback automático em Java puro.

---

## Compatibilidade

- **Protocolo:** DVRs Raysharp / E.C.D Mobile (porta TCP `9000` padrão).
- **Nuvem P2P:** dispositivos compatíveis com IDs `RSV...` via biblioteca `libt2u.so` (`p2p.anlian.co:8000`).
- **Sistema:** Android 8.0 Oreo (API 26) até Android 15 (targetSdk 34, alinhamento de 16 KB para dispositivos recentes).

---

## Instalação Rápida (APK)

1. Baixe `OpenVisionDVR.apk` na aba [**Releases**](../../releases).
2. Instale no Android (autorizando instalação de fontes confiáveis, se solicitado).
3. Ao abrir o app pela primeira vez, preencha o painel **Multi-DVR & Sistema**:
   - **Nome do DVR** (ex.: `Casa`, `Escritório`)
   - **Código Nuvem P2P** (opcional, para acesso externo 4G/5G)
   - **Usuário** e **Senha** do DVR
   - **IP / Host Local** e **Porta** (opcional, ex.: `192.168.1.100` e `9000`)
4. Toque em **Salvar e Conectar**.

---

## Segurança e Privacidade

O projeto passou por endurecimento de segurança antes da publicação:
- `android:allowBackup="false"` para impedir extração de credenciais salvas via ADB/backup em nuvem.
- `android:usesCleartextTraffic="false"` (toda comunicação com o DVR ocorre via socket TCP direto ou túnel P2P).
- Verificações contra overflow de índices no código Rust JNI (`lib.rs`).
- Permissões mínimas (`INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`).

Consulte os detalhes completos e recomendações de rede em [**SECURITY.md**](SECURITY.md).

---

## Como Compilar do Zero

### Pré-requisitos
- **Java JDK 11+** (`javac`, `keytool`)
- **Android SDK** (`platforms/android-34+/android.jar` e `build-tools` com `aapt2`, `d8.jar`, `zipalign`, `apksigner.jar`)
- **Rust + Cargo** com targets Android:
  ```powershell
  rustup target add aarch64-linux-android armv7-linux-androideabi
  ```
- **Python 3** (para gerar os ícones PNG em `android/res/mipmap-*`)

### Build Local

```powershell
powershell -ExecutionPolicy Bypass -File .\build-apk.ps1
```

Ou informando manualmente um diretório de toolchain:

```powershell
powershell -ExecutionPolicy Bypass -File .\build-apk.ps1 -ToolchainDir "C:\caminho\para\android-toolchain"
```

O APK verificado será gerado em `dist\OpenVisionDVR.apk` (assinado com keystore temporária de debug em `android\build\debug.keystore`).

### Assinatura de Release (Opcional)

```powershell
powershell -ExecutionPolicy Bypass -File .\build-apk.ps1 `
  -KeystorePath "C:\chaves\release.keystore" `
  -KeyAlias "meu-alias" `
  -StorePass "senha-keystore" `
  -KeyPass "senha-chave"
```

Também é possível usar as variáveis `OPENVISION_KEYSTORE`, `OPENVISION_KEY_ALIAS`, `OPENVISION_STORE_PASS` e `OPENVISION_KEY_PASS`.

---

## Documentação Adicional

- [**Arquitetura Técnica**](docs/ARCHITECTURE.md)
- [**Política de Segurança**](SECURITY.md)
- [**Guia de Contribuição**](CONTRIBUTING.md)
- [**Licença MIT**](LICENSE)
