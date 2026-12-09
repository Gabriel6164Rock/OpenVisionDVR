# Guia de Contribuição — OpenVision DVR

Contribuições são muito bem-vindas!

## Fluxo Recomendado

1. Faça um fork do repositório e crie uma branch para sua alteração (`git checkout -b feat/minha-melhoria`).
2. Instale os targets Android no Rust caso altere `rust-mobile-core`:
   ```powershell
   rustup target add aarch64-linux-android armv7-linux-androideabi
   ```
3. Execute os testes unitários do núcleo Rust:
   ```powershell
   cd rust-mobile-core
   cargo test
   ```
4. Compile o APK completo e valide que `apksigner verify` passa:
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\build-apk.ps1
   ```

## Regras de Privacidade no Git

Antes de abrir um Pull Request, garanta que você **não** incluiu:
- IPs reais da sua rede, IDs P2P (`RSV...`), usuários ou senhas de DVR.
- Arquivos `.keystore`, `.jks`, `.apk` ou caminhos locais absolutos da sua máquina.
