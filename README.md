# Lyricscord (Minecraft 26.2, Fabric)

Shows what the **Sonora** desktop app (https://github.com/sonorahq/sonora) is playing, plus live synced lyrics, at the top of your screen. No login, no API key.

Needs: Minecraft 26.2, Fabric Loader 0.19.3+, Fabric API 0.154.2+26.2, Java 25, and Sonora running.

## How it works
The mod talks to Sonora's local control socket (the same one `sonora watch` / `sonora lyrics` use):
- Windows: named pipe `sonora.sock`
- Linux / macOS: Unix socket `sonora.sock` (also finds the Flatpak path)

Lyrics come from Sonora itself (time-synced). If Sonora has none, the mod falls back to LRCLIB.

## Build it on GitHub (no installs needed)
1. Create a GitHub repository and upload everything in this folder, including `.github`.
2. Open the **Actions** tab, run "Build mod".
3. Download **lyricscord-jar** from the run's Artifacts, put the `.jar` in `.minecraft/mods` with Fabric API.

## Use
Open Sonora, play a song, join a world. That's it.

## Commands
`/lyricscord toggle | lyrics | offset <ms> | status | play | pause | playpause | next | prev`

Config: `.minecraft/config/lyricscord.json` (`socketName` only needs changing for a Sonora debug build: `sonora-dev.sock`).
