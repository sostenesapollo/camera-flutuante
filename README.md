# Câmera Flutuante

App Android que abre a câmera por cima dos outros apps. Dá para arrastar, redimensionar e trocar entre a câmera da frente e a de trás.

## Demo no simulador

Capturas do emulador Android.

| Início | Câmera com controles |
| --- | --- |
| ![Tela inicial](screenshots/01-inicio.png) | ![Câmera flutuante com botões](screenshots/02-camera-controles.png) |

| Controles ocultos | Câmera maior |
| --- | --- |
| ![Preview sem botões](screenshots/03-camera-limpa.png) | ![Câmera redimensionada](screenshots/04-camera-maior.png) |

## O que faz

- Mostra a câmera em uma janela flutuante sobre a tela inicial e outros apps
- Arrasta para mover
- Redimensiona pelo canto ou com dois dedos
- Troca frente e trás
- Controles: ocultar sozinho, sempre visíveis, ou remover da tela

## Permissões

Na primeira abertura, libere:

1. Câmera
2. Notificação
3. Sobrepor outros apps

## Build

```bash
./gradlew assembleRelease
```

O APK sai em `app/build/outputs/apk/release/app-release.apk`.

Requisitos: JDK 17+ e Android SDK 35+.
