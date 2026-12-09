# CinematicAFK

A Paper 1.21.1 plugin with a private 360-degree cinematic AFK camera.

## Requirements

- Paper 1.21.1
- Java 21
- ProtocolLib 5.3.0 installed on the server

## Features

- Cinematic mode starts after 10 seconds idle by default.
- Continuous 360-degree orbit camera.
- Personal GUI settings for radius, orbit speed, AFK delay, and personal enable/disable.
- Automatic radius respects the player's view distance and shortens when blocks obstruct the camera.
- The camera entity is hidden from other players; they continue seeing the AFK player's real character.
- Player movement, camera-look changes, interaction, dropping, offhand swap, damage, or world change exits cinematic mode.
- Personal settings persist in `plugins/CinematicAFK/players.yml`.
- Admin commands: `/cafk enable`, `/cafk disable`, `/cafk reload`.
- GitHub Actions builds a JAR on pushes to main.

## Commands

- `/cafk` — personal settings GUI
- `/cafk enable` — enable globally (admin)
- `/cafk disable` — disable globally (admin)
- `/cafk reload` — reload configuration and saved player settings (admin)

## Iris shader limitation

Iris shaders are controlled by each player's client. A server plugin cannot directly switch the client's shader pack on or off. The GUI's Iris ON/OFF value is saved as a preference only and does not change the actual client shader setting.

## Camera notes

The plugin uses an invisible ArmorStand camera entity and the Minecraft camera packet through ProtocolLib. It does not change the player's game mode. The orbit updates once per tick and uses block ray tracing to reduce its radius around nearby obstructions. It cannot force chunks beyond the player's normal server view distance to load.

## Build

Java 21 and Gradle 8.10.2: `gradle clean build`. Output: `build/libs/CinematicAFK-1.0.0.jar`.
