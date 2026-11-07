# Projeto Android Studio do re:Blue

Este projeto Gradle **não builda o C++** — ele só empacota o `.so` que o seu
preset CMake (`android-release`) já gera, dentro de uma Activity SDL3 de
verdade. Motivo: manter o CMake/NDK que já foi debugado por 30 rodadas
separado do Gradle/NDK evita empilhar dois sistemas de build brigando ao
mesmo tempo.

Faltam 2 coisas que só existem no seu PC (não vieram nesse zip porque são
submódulo/binário, não código do projeto):

## 1. Copiar a "cola" Java do SDL3

O SDL3 já vem com os arquivos Java prontos (`SDLActivity.java` e os
auxiliares dele) dentro do próprio checkout que você já tem. Copie a pasta
inteira:

```
thirdparty/rexglue-sdk/thirdparty/sdl3/android-project/app/src/main/java/org/libsdl/app/
```

para dentro de:

```
android/app/src/main/java/org/libsdl/app/
```

(cria os subdiretórios `org/libsdl/app/` — é o pacote Java que o
`MainActivity.java` já importa com `import org.libsdl.app.SDLActivity;`).

Copie a pasta **inteira**, não só o `SDLActivity.java` — tem vários arquivos
auxiliares (`SDLAudioManager`, `SDLControllerManager`, `HIDDeviceManager`,
etc.) que o `SDLActivity.java` depende.

## 2. Copiar as bibliotecas nativas já compiladas

Depois de rodar `cmake --build --preset android-release` normalmente (como
você já vem fazendo), copie os dois `.so` gerados:

```
out/build/android-release/libreblue.so
out/build/android-release/librexruntime.so
```

para dentro de:

```
android/app/src/main/jniLibs/arm64-v8a/
```

Vai precisar repetir esse copy toda vez que recompilar o C++ e quiser testar
a mudança no app — ainda não automatizei isso (dá pra fazer um Gradle task
depois que estiver tudo funcionando, sem pressa).

## 3. Abrir no Android Studio

Abra a pasta `android/` (não `reblue-main/` inteiro) como projeto no Android
Studio. Ele deve reconhecer como projeto Gradle/Android automaticamente. Se
reclamar do Gradle Wrapper faltando (`gradlew`/`gradlew.bat`), deixe ele
mesmo gerar — é um clique de "Fix" que o próprio Android Studio oferece.

## O que esperar nessa primeira tentativa

Isso é o primeiro contato do código com uma Activity de verdade — muito
provável que apareçam erros novos (do Gradle, do NDK, ou o app abrir e
fechar sozinho). É esperado, é exatamente o mesmo ritmo das 30 rodadas de
fix do C++: roda, manda o log/logcat, a gente ajusta.

Mesmo se abrir sem crashar, **não espere ver o jogo rodando ainda** — não
tem instalador/seletor de disco ligado nessa Activity ainda (isso é o
próximo passo, depois que confirmarmos que a `.so` carrega e `SDL_main`
começa a rodar). O esperado nessa fase é ver logs no Logcat, possivelmente
um crash controlado quando o código tentar achar os arquivos do jogo e não
achar nada.
