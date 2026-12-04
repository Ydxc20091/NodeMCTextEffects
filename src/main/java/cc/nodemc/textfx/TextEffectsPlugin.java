package cc.nodemc.textfx;

import cc.nodemc.textfx.api.TextEffects;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class TextEffectsPlugin extends JavaPlugin {
    private static final class Settings {
        final EffectCatalog catalog;
        final EffectFormat format;
        final PackPolicy policy;
        final boolean chat;
        final boolean craftEngine;
        final boolean placeholderApi;

        Settings(EffectCatalog catalog, YamlConfiguration config) {
            this.catalog = catalog;
            this.format = new EffectFormat(catalog);
            this.policy = PackPolicy.load(config);
            this.chat = config.getBoolean("chat.enabled", false);
            this.craftEngine = config.getBoolean("integrations.craft-engine", false);
            this.placeholderApi = config.getBoolean("integrations.placeholder-api", true);
        }
    }

    private volatile Settings settings;
    private EffectCatalog presets;
    private PackSessions packs;
    private TextEffects api;
    private CraftEngineHook craftEngine;
    private EffectExpansion placeholderApi;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        presets = EffectCatalog.load();
        try {
            readSettings();
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException failure) {
            getLogger().severe("配置加载失败。请检查 config.yml。 " + failure.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        packs = new PackSessions(this, () -> settings.policy);
        Bukkit.getPluginManager().registerEvents(packs, this);
        api = new TextEffects() {
            @Override public List<String> ids() { return catalog().ids(); }
            @Override public Optional<String> color(String id, boolean animated) {
                EffectCatalog current = catalog();
                EffectCatalog.Effect effect = current.get(id);
                return effect == null ? Optional.empty() : Optional.of(current.color(effect, animated));
            }
            @Override public boolean isAnimatedFor(UUID viewer) { return packs.animated(viewer); }
            @Override public String miniMessage(String template, boolean animated) {
                return format().miniMessage(template, animated);
            }
            @Override public String componentJson(String template, UUID viewer) {
                return EffectFormat.JSON.serialize(format().component(template, packs.animated(viewer)));
            }
            @Override public String legacy(String template, boolean animated) {
                return EffectFormat.LEGACY.serialize(format().component(template, animated));
            }
        };
        Bukkit.getServicesManager().register(TextEffects.class, api, this, ServicePriority.Normal);

        TextFxCommand handler = new TextFxCommand(this);
        PluginCommand command = Objects.requireNonNull(getCommand("textfx"));
        command.setExecutor(handler);
        command.setTabCompleter(handler);

        if (!PaperChatHook.register(this)) Bukkit.getPluginManager().registerEvents(new LegacyChatHook(this), this);
        reconcileIntegrations();
        getLogger().info("已加载 " + catalog().ids().size() + " 种文字特效。");
    }

    @Override
    public void onDisable() {
        Bukkit.getServicesManager().unregisterAll(this);
        if (placeholderApi != null) placeholderApi.unregister();
        if (craftEngine != null) craftEngine.disable();
    }

    void reloadSettings() throws IOException, InvalidConfigurationException {
        readSettings();
        reconcileIntegrations();
    }

    private void readSettings() throws IOException, InvalidConfigurationException {
        YamlConfiguration candidate = new YamlConfiguration();
        candidate.load(new File(getDataFolder(), "config.yml"));
        settings = new Settings(presets.configure(candidate), candidate);
    }

    private void reconcileIntegrations() {
        if (settings.craftEngine && craftEngine == null && Bukkit.getPluginManager().isPluginEnabled("CraftEngine")) {
            craftEngine = CraftEngineHook.register(this);
        }
        if (settings.placeholderApi && placeholderApi == null && Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            EffectExpansion expansion = new EffectExpansion(api);
            if (expansion.register()) placeholderApi = expansion;
        } else if (!settings.placeholderApi && placeholderApi != null) {
            placeholderApi.unregister();
            placeholderApi = null;
        }
    }

    boolean chatEnabled() { return settings.chat; }
    boolean craftEngineEnabled() { return isEnabled() && settings.craftEngine; }
    EffectCatalog catalog() { return settings.catalog; }
    EffectFormat format() { return settings.format; }
    PackSessions packs() { return packs; }

    Component chat(Component message, boolean animated) {
        return format().chat(message, animated, id -> true);
    }
}
