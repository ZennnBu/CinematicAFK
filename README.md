# CinematicAFK

A Paper 1.21.1 plugin with a private 360-degree cinematic AFK camera.

## Requirements
- Paper 1.21.1
- Java 21
- ProtocolLib 5.3.0 installed on the server

## Included features
- 10-second default AFK detection and personal AFK delay.
- Private continuous 360-degree orbit camera; other players keep seeing the real AFK player.
- Six camera choices: ORBIT, DRONE, LOW, PANORAMA, AUTO, SMART.
- AUTO mode automatically rotates through all four cinematic paths during an AFK session (interval configurable).
- SMART mode chooses a camera path from the local biome and terrain: panoramic for coasts/water, drone for elevated terrain, low-angle for dense vegetation, and orbit as the general fallback.
- Personal GUI for enable/disable, automatic/manual radius, radius, rotation speed, height, camera path, and duration.
- Automatic radius uses the player's view distance and block ray tracing to shorten the path around nearby obstructions.
- Biome-aware camera framing for ocean/river and forest/jungle environments.
- Personal settings and AFK totals persisted in players.yml.
- AFK leaderboard: /cafk top.
- Optional AFK milestone console commands, disabled by default.
- Permission bypass and configurable disabled worlds.
- Combat/activity exits cinematic mode.
- Low-TPS pause option.
- Admin controls: /cafk enable, /cafk disable, /cafk reload.
- GitHub Actions builds the plugin JAR on pushes to main.

## Commands
- /cafk — personal settings GUI
- /cafk top — AFK-time leaderboard
- /cafk enable — enable globally (admin)
- /cafk disable — disable globally (admin)
- /cafk reload — reload config (admin)

## Permissions
- cinematicafk.use — use personal settings (default true)
- cinematicafk.admin — global management (default op)
- cinematicafk.bypass — bypass cinematic AFK (default not granted)

## Honest client/server limits
- Iris shader packs and Minecraft FOV are client-side settings. A Paper server plugin cannot directly toggle a player's Iris shaders or change their client FOV. The GUI stores the Iris preference only.
- A plugin cannot force the client to render chunks outside its normal view distance. Automatic radius is capped by the server's configured/player view distance.
- Global world time and weather affect everyone. This plugin therefore does not change them just to create a private sunrise/sunset; scene framing is biome-aware instead.
- Cinematic paths use an invisible ArmorStand and ProtocolLib's camera packet. Install ProtocolLib on the server before enabling this plugin.

## Build
Java 21 and Gradle 8.10.2: `gradle clean build`. Output: `build/libs/CinematicAFK-1.0.0.jar`.
