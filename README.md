<p align="center">
  <img src="res/icon.png" width="72" alt="ResyGram">
</p>

<h1 align="center">ResyGram</h1>

<p align="center">
  <strong>Telegram for legacy Java / Symbian phones (MIDP 2.0 / CLDC 1.1).</strong><br>
  Direct MTProto connection — no proxy or relay required.
</p>

## Features

- Direct MTProto sign-in and chat (no proxy needed; auto-falls back from port 443 to 5222).
- Full-screen chat bubbles, emoji picker, reactions, and media/file upload & download.
- Search and join channels, groups, and users.
- Background notifications via [NotiHelper](https://github.com/resymbian/NotiHelper).

## How to install

1. **Install ResyGram:** Download `ResyGram-<version>.jar` from [Releases](../../releases), copy it to your phone (USB, Bluetooth, or memory card), and open it from the File Manager. *(For browser/OTA install, keep `.jad` and `.jar` in the same folder and open `.jad`.)*
2. **Background notifications (optional):** Install [NotiHelper](https://github.com/resymbian/NotiHelper) (`NotiHelper.sisx`). Requires a hacked Symbian phone (`installserver` / Open4All — a full guide will be published on our website soon).

## Build

Requires JDK 8 (`secrets/telegram.yaml` locally, or `TG_API_ID` / `TG_API_HASH` env vars):

```sh
./tools/bootstrap.ps1
JDK8_HOME=/path/to/jdk8 ./tools/build.sh -Target tg -Env production -Release -ArtifactName ResyGram-<version>
```

## Credits

Started from [J2MEgram](https://github.com/smbdsbrain/J2MEgram) (WTFPL). Emoji art: Noto Emoji (Apache 2.0).
