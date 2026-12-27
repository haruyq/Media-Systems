## Optional client tools

This 2.0.0 build bundles FFmpeg playback and capture libraries, screen and DJ audio capture, and WebRTC for Windows, Linux and macOS on x64 and ARM64. Replace the previous 2.0.0 JAR on clients and servers. Dedicated servers need no additional tools.

- **Video pages** use [official yt-dlp](https://github.com/yt-dlp/yt-dlp/releases) to resolve media links. Some sites also require [Deno](https://deno.com/) to run JavaScript. The in-game setup screen explains how to install the official programs for this build. Manual installation from their official releases is also supported. Use external programs at your own risk. Browser cookies, third-party plugins and remote code components are disabled.
- Put the extracted programs in your Minecraft instance’s `media_systems/deps` folder. Use `yt-dlp.exe` and `deno.exe` on Windows, or `yt-dlp` and `deno` with execute permission on Linux and macOS. The official platform-specific yt-dlp filenames are also recognized. The mod checks absolute overrides in `config/cms-client.toml` (`ytDlpPath` and `denoPath`), then this folder, then PATH.
- Screen and microphone capture require the corresponding OS permissions. For disc sharing use an unencrypted disc. Leave `discFfmpegPath` and `discFfprobePath` at their defaults to use the bundled reader.

**Privacy** — Media links contact external sites. Sharing sends the selected window, display, audio input or disc directly to viewers over WebRTC. Peers can see each other's IP addresses. The bundled native libraries support these connections. Clients only use the built-in Cloudflare STUN address when enabled by the server. Screen audio and microphone capture are off initially. Select your sources before going live and check the live indicator. Share only with people you trust and stop sharing when finished. Never put passwords or tokens in media links.

## クライアントの外部ツール

以前の 2.0.0 の JAR はクライアントとサーバーの両方で入れ替えてください。Windows・Linux・macOS の x64／ARM64 用に、FFmpeg・画面共有と DJ の音声キャプチャ・WebRTC のライブラリを同梱しています。専用サーバーへの追加導入は不要です。

- 動画サイトの URL の解決には公式の yt-dlp、一部サイトの JavaScript の実行には Deno が必要です。ゲーム内のセットアップ画面で、この配布版に対応した導入方法を案内します。上記の公式配布元から手動で配置する方法にも対応しています。外部プログラムは自己責任で使用してください。ブラウザーの Cookie の読み取りは行いません。
- Minecraft の実行フォルダ内の `media_systems/deps` に、展開した `yt-dlp.exe` と `deno.exe` を置いてください。Linux・macOS では `yt-dlp` と `deno` に実行権限を付けてください。yt-dlp は公式の OS 別ファイル名でも認識します。`config/cms-client.toml` の `ytDlpPath`・`denoPath` で指定した絶対パス、このフォルダ、PATH の順に探します。
- 画面やマイクの収録には OS の許可が必要です。ディスク共有には暗号化されていないディスクを使用し、同梱の読み取り機能を使う場合は `discFfmpegPath` と `discFfprobePath` を初期値のままにしてください。
- メディアの再生時は外部サイトに接続します。共有を始めると選んだ画面や音声、ディスクの内容が視聴者に直接送られ、相手に IP アドレスが伝わります。マイクと画面共有の音声は初期状態でオフです。送信対象と配信中の表示を確認し、使い終わったら共有を停止してください。
