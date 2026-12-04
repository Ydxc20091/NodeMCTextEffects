# NodeMC Text Effects

[中文使用说明](使用说明.md)

NodeMC Text Effects brings 32 animated text styles from MineJournal to Minecraft Java Edition. The plugin sends styled text and the vanilla client plays the effect through a resource pack.

```xml
<gray>The sign says <fx:tremor><bold>Don't go down</bold></fx>.</gray>
```

CraftEngine can resolve `<fx:…>` in item names and lore. Plugins using standard MiniMessage can use the markup from `/textfx export`, PlaceholderAPI, or the Bukkit `TextEffects` service. On Paper, chat can show the effect to players who loaded the pack and a still color to other players.

## Build and install

Use JDK 21 or newer, Maven, and Python 3. Run `mvn package` from this checkout. On systems with a `python3` executable, pass `-Dtextfx.python=python3`. The build includes the shader sources and creates these files under `target/`.

- `NodeMCTextEffects-1.0.0.jar` goes in the server's `plugins/` folder.
- `NodeMCTextEffects-resourcepack.zip` supports Java Edition clients from 1.20.2 through 26.3.
- `legacy-packs/` contains the packs for Java Edition 1.17 through 1.20.1. See the [client version table](使用说明.md#安装与预览) to choose a file.

After loading the pack manually, run `/textfx motion on` and `/textfx preview tremor`. `/textfx list` shows available effects. See the [configuration and integration guide](使用说明.md#配置与命令) for hosted packs, optional chat permissions, CraftEngine, and PlaceholderAPI.

## Compatibility and testing

Offscreen OpenGL checks cover the shaders for 34 Minecraft releases from 1.17 through 26.3. Paper 1.21.11 and 26.1.2 passed resource-pack delivery, command, and two-client chat checks. The Paper 26.1.2 check also exercised CraftEngine 26.10 and PlaceholderAPI 2.12.3. Paper 26.3 and Folia 26.2 passed startup checks. Spigot 1.16.5 is the compile-time API baseline and uses still colors.

Maven runs the parser and configuration tests. To reproduce the shader checks, install `moderngl` and `numpy`, run `python verification/download_clients.py` to cache the official clients, and run `python verification/verify_shaders.py` on a machine with OpenGL. The server fixtures are available under `verification/` for registered test runtimes. See `python verification/smoke.py --help` for inputs.

See [LICENSE](LICENSE) and [Third-party notices](THIRD_PARTY_NOTICES.md) for the source licenses and shader provenance.
