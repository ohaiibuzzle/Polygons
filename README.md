# Polygons

[![CI](https://github.com/ohaiibuzzle/Polygons/actions/workflows/ci.yml/badge.svg)](https://github.com/ohaiibuzzle/Polygons/actions/workflows/ci.yml)

A local AI agent app for Android. Models run on the phone's Qualcomm Hexagon NPU through [GenieX](https://central.sonatype.com/artifact/com.qualcomm.qti/geniex-android) and its llama.cpp runtime. Chats, memories and models stay on the device; only the web tools go online.

## Features

- **Any GGUF model from Hugging Face.** Search the Hub, see whether each quant fits the phone's RAM and runs on the NPU, and download it. A short catalog covers LFM3, Qwen3, Gemma 4, Granite, Ministral and Phi-4 mini.
- **Reasoning and tool calls in each model's own format.** The app reads the markers from the model's chat template, so LFM3, Qwen3 and Gemma 4 work without per-model code.
- **Tools.** Long-term memory (search, remember, forget), web search and page reading.
- **Agents.** Each agent has its own system prompt, thinking and temperature settings, and memory.
- **Long chats.** Context usage is shown as you go, and the model can summarize older messages to free up room.
- **Quality of life.** Automatic chat titles, chat search, edit and resend, regenerate, voice input, and "Ask Polygons" from the text selection menu or share sheet.

## Requirements

- An arm64 Android phone on Android 12 (API 31) or newer.
- For NPU speed, a Snapdragon with a Hexagon NPU that GenieX supports (HTP v73 or newer, which is Snapdragon 8 Gen 2 and later). Quants the NPU can't run fall back to the CPU.
- Enough RAM and storage for the model you pick. The model screen estimates both before you download.

## Install

Download the APK from [Releases](https://github.com/ohaiibuzzle/Polygons/releases) and install it.

Releases are signed with the same key, so a new one installs over the old and keeps your chats, memories and models. Debug builds you make yourself use a different key, so switch between the two only after uninstalling.

## Build

You need JDK 25 and the Android SDK (platform 37).

```sh
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug           # build and install on a connected phone
./gradlew testDebugUnitTest      # unit tests
```

## Project layout

Everything lives in `app/src/main/java/dev/ohaiibuzzle/polygons/`:

| File | What it does |
| --- | --- |
| `ChatViewModel.kt` | Model loading, generation, tool rounds, chats and agents |
| `ChatFormat.kt` | Reads a model's reasoning and tool-call markers from its chat template and parses its output |
| `Tools.kt` | Tool definitions, memory store, web search and page fetch |
| `Store.kt` | Chat and agent storage as JSON files |
| `Gguf.kt`, `Fit.kt` | GGUF header reading, Hugging Face search, RAM and context estimates |
| `Voice.kt` | Speech input |
| `*Ui.kt` | Compose screens |

## Releasing

Push a tag starting with `v`. The release workflow runs the tests, builds the release APK signed with the release key and attaches it to a GitHub Release. It needs four repository secrets: `RELEASE_KEYSTORE` (the keystore, base64-encoded), `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD`.

```sh
git tag v0.2 && git push origin v0.2
```

The version comes from the tag: `v1.2.3` becomes version name `1.2.3` and version code `10203`, so tags must look like `vMAJOR.MINOR[.PATCH]` with minor and patch under 100. Builds without a tag are version `0.1` (code 1).

## License

[GPL-3.0-or-later](LICENSE), with an [additional permission](LICENSE-EXCEPTION) to link with and ship the Qualcomm GenieX SDK and its runtime libraries, whose own licenses aren't all GPL-compatible.
