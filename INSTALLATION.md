## Optional client tools

This build uses locally installed tools. If you already installed the original 2.0.0 JAR, replace it on clients and servers. The version shown in Minecraft is unchanged. Lighting and instruments work without these tools.

Install only the programs you need, manually and at your own risk. Use trusted, unmodified releases matching your system and restart Minecraft after installation. The mod does not install or update programs. Server owners do not need these client tools on dedicated servers.

- **Playback** requires [VLC 3](https://www.videolan.org/vlc/) with the same architecture as Java. Use the default VideoLAN installation under Program Files on Windows, VLC.app in Applications on macOS, or system libvlc 3 on Linux.
- **Web video pages** use the current [official yt-dlp](https://github.com/yt-dlp/yt-dlp/releases) on PATH. Some sites also need [Deno](https://deno.com/) on PATH. Browser cookies, third-party plugins and remote code components are disabled. Sign-in-only videos and some other streams may be unavailable.
- **Disc sharing** requires [official FFmpeg and FFprobe](https://ffmpeg.org/download.html) on PATH or absolute paths in `discFfmpegPath` and `discFfprobePath` in `config/cms-client.toml`. On Windows use a linked BtbN or gyan.dev build. DVD access needs the dvdvideo demuxer. Windows screen capture needs an FFmpeg build with gfxcapture. Feature availability depends on your build.
- **Screen and DJ audio capture** requires the optional [cms-screen-audio helper](tools/screen-audio/bin). Download the file for your OS and CPU manually. Use `cms-screen-audio.exe` on Windows. For Linux or macOS, give that file execute permission. Set `screenAudioPath` to its absolute path in `config/cms-client.toml`. Leave it empty to disable capture. Video-only screen sharing works without the helper.

**Privacy** — Media links contact external sites. Sharing sends the selected window, display, audio input or disc directly to viewers over WebRTC. Peers can see each other's IP addresses. The bundled native libraries support these connections. Clients only use the built-in Cloudflare STUN address when enabled by the server. Screen audio and microphone capture are off initially. Select your sources before going live and check the live indicator. Share only with people you trust and stop sharing when finished. Never put passwords or tokens in media links.

## クライアントの外部ツール

初回公開版の 2.0.0 をお使いの場合は、同じバージョン番号の修正版に入れ替えてください。照明や楽器には外部ツールは不要です。再生・共有に必要なものだけを上記の公式配布元から自己責任で手動導入し、Minecraft を再起動してください。専用サーバーへの導入は不要です。

- 再生には VLC 3、動画サイトには最新版の公式 yt-dlp と必要に応じて Deno を使います。ブラウザーの Cookie は受け取らないため、ログインが必要な動画などは再生できない場合があります。
- ディスク共有には公式 FFmpeg と FFprobe、Windows の画面共有には gfxcapture 対応の FFmpeg が必要です。PATH または `config/cms-client.toml` の `discFfmpegPath` と `discFfprobePath` で指定します。
- 画面共有や DJ の音声を送るときだけ、上記の cms-screen-audio を手動で入手し、同じ設定ファイルの `screenAudioPath` に絶対パスを指定します。空欄のままでも映像のみの共有はできます。
- メディアの再生時は外部サイトに接続します。共有を始めると選んだ画面や音声、ディスクの内容が視聴者に直接送られ、相手に IP アドレスが伝わります。マイクと画面共有の音声は初期状態でオフです。送信対象と配信中の表示を確認し、使い終わったら共有を停止してください。
