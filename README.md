# Super Meat Boy (PS Vita) para Android

Porte por recompilação estática da versão de PS Vita (PCSE00769), feito sobre o Project Nativ (`nativ/`). O código do jogo é traduzido
para C e compilado para arm64; o vídeo passa por Vulkan. Este repositório não contém o jogo: é preciso ter a sua própria cópia.

- Pacote: `io.github.belmantegu.smbvita`
- Testado em: Samsung Galaxy A32 (Mali-G52, Android 13), 60 fps

## Montar

Requisitos: Linux x86_64, `clang`, Python 3, ffmpeg e o SDK, o NDK e o JDK do Android já instalados; `tools/setup-android-toolchain.sh` liga o projeto a eles e compila SDL3, zlib e FFmpeg.

1. Coloque o dump descriptografado em `dump-original/app/PCSE00769`.
2. `cd nativ && ./vitarecomp add ../dump-original/app/PCSE00769`: importa, analisa e recompila.
3. `tools/unpsarc.py` extrai o `data.arc` para `work/arc`; `tools/port_assets.py smb .` gera o launcher com a arte e o som do jogo.
4. `tools/build-apk.sh`: monta o APK e instala no aparelho ligado por USB.

## Pastas

| Pasta | O que tem |
|---|---|
| `nativ/packs/PCSE00769` | o que é só deste jogo: menu, conquistas, launcher, botões da tela |
| `nativ/runtime` | o runtime (vídeo, som, controles, arquivos) |
| `tools` | montagem, extração dos arquivos e medição |
| `dump-original`, `private`, `work` | cópia do jogo e o que sai dela; ficam fora do git |

## Medir no aparelho

`tools/phone.sh start`, `press`, `fps`, `shot` e `stop` controlam o jogo pelo adb (porta em `ANDROID_ADB_SERVER_PORT`, padrão 5038).
