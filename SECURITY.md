# Política de Segurança — OpenVision DVR

## Endurecimento Aplicado

1. **Bloqueio de Backup (`android:allowBackup="false"`):** impede que o banco de preferências locais (`SharedPreferences` em `MODE_PRIVATE`), onde ficam os perfis de DVR do usuário, seja extraído via `adb backup` ou sincronizado automaticamente em backups de nuvem.
2. **Sem HTTP em Texto Puro (`android:usesCleartextTraffic="false"`):** bloqueia requisições HTTP cleartext na camada de aplicação Android.
3. **Validação de Limites no Rust JNI:** `rust-mobile-core/src/lib.rs` valida comprimentos e offsets sem aritmética sujeita a overflow de `i32` antes de copiar buffers entre JVM e memória nativa, com código `no_std` sem alocação dinâmica.
4. **Permissões Mínimas:** solicita apenas `INTERNET`, `ACCESS_NETWORK_STATE` e `ACCESS_WIFI_STATE`. Mídias capturadas são gravadas via `MediaStore` sem exigir permissão ampla de leitura/escrita do armazenamento.

## Considerações Importantes de Rede e Protocolo

- **Protocolo Raysharp legado (porta 9000):** o protocolo de dispositivos compatíveis utiliza permutação de bits (`RaysharpCipher`) para ofuscação do handshake/cabeçalhos, **não** TLS moderno.
  - **Nunca exponha a porta `9000` do seu DVR diretamente para a internet via Port Forwarding no roteador.**
  - Prefira conexão na **rede local (LAN)**, **VPN própria (WireGuard/OpenVPN)** ou pelo túnel **Nuvem P2P**.
- **Biblioteca nativa de terceiros (`libt2u.so`):** os binários pré-compilados em `android/lib/*/libt2u.so` pertencem ao SDK P2P VVEYE/Anlian usado pelos DVRs compatíveis para descoberta e travessia NAT via `p2p.anlian.co:8000`. Se você não usa Nuvem P2P e utiliza apenas LAN/VPN, é possível remover a inicialização P2P deixando o campo **Código Nuvem P2P** em branco.
- **Armazenamento local:** credenciais de DVR são armazenadas localmente no dispositivo em `MODE_PRIVATE` (acessível apenas ao aplicativo). Evite compartilhar screenshots ou arquivos de backup do aparelho com terceiros.

## Reportando Vulnerabilidades

Se você identificar alguma falha de segurança, abra uma **Issue** privada/responsável ou entre em contato pelos canais do repositório evitando publicar provas de conceito destrutivas antes da correção.
