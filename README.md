# Local LLM Chat

Native iOS and Android apps for chatting with local large language models — fully on-device or against an Ollama server on your local network.

## Features

- **Three inference engines per platform**
  - **On-device Hugging Face models:** MLX-Swift (iOS) / LiteRT-LM (Android) with built-in model downloads and storage management.
  - **System built-in model:** Apple Foundation Model (iOS) / Gemini Nano via AICore (Android) with nothing to download on supported devices.
  - **Ollama (LAN):** Connect to an Ollama server on your network for larger or vision-capable models.
- **Multimodal input:** Attach images (for vision-capable Ollama models) and PDF or text files (extracted and added to the prompt).
- **Reasoning models:** Separates `<think>` traces into a collapsible section with elapsed thinking time, plus Markdown and TeX formatting.
- **Persistent history:** Conversations, attachments, and settings are stored locally across launches.

## Repository Structure

```
ios/       SwiftUI app (MLX-Swift, Apple Foundation Models, Ollama)
android/   Jetpack Compose app (LiteRT-LM, Gemini Nano, Ollama)
```

## Getting Started

### iOS (`ios/`)

**Requirements:** iOS 26+, Xcode 26+, [XcodeGen](https://github.com/yonaskolb/XcodeGen)

```bash
cd ios
xcodegen generate
open LocalLLMChat.xcodeproj
```

Run tests:

```bash
cd ios
xcodebuild test -project LocalLLMChat.xcodeproj -scheme LocalLLMChat -destination 'platform=iOS Simulator,name=iPhone 17 Pro'
```

*(Do not pass `-sdk iphonesimulator`; it breaks Swift macro plugin resolution.)*

### Android (`android/`)

**Requirements:** Android 12+ (API 31+), Android Studio with JDK 17+

Open `android/` in Android Studio, or build and test from the command line:

```bash
cd android
./gradlew testDebugUnitTest
./gradlew installDebug
```

## Configuration

- **Ollama:** Run `OLLAMA_HOST=0.0.0.0 ollama serve` on your machine, then enter its LAN IP in **Settings → Ollama** (e.g. `http://192.168.1.10:11434`). Use an IP or `.local` hostname on iOS so ATS allows plain HTTP.
- **On-device downloads:**
  - **iOS (MLX):** Settings → MLX → Manage Models → enter a Hugging Face repo id (e.g. `mlx-community/Llama-3.2-1B-Instruct-4bit`).
  - **Android (LiteRT-LM):** Settings → LiteRT → Manage Models → enter a Hugging Face repo id containing a `.litertlm` file (e.g. `litert-community/Qwen2.5-1.5B-Instruct`).
- **System model:** Select **Apple** (iOS, requires Apple Intelligence) or **Gemini Nano** (Android, requires AICore on supported flagships).
