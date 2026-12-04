package cc.nodemc.textfx;

import com.google.gson.Gson;
import org.bukkit.configuration.ConfigurationSection;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class EffectCatalog {
    static final Pattern COLOR = Pattern.compile("#[0-9a-fA-F]{6}");

    static final class Effect {
        private String key;
        private String name;
        private String group;
        private String sample;
        private String color;
        private String fallback;

        String key() { return key; }
        String name() { return name; }
        String group() { return group; }
        String sample() { return sample; }
    }

    private final Map<String, Effect> effects;
    private final List<String> ids;
    private final Set<String> disabled;
    private final Map<String, String> overrides;

    private EffectCatalog(Map<String, Effect> effects, Set<String> disabled, Map<String, String> overrides) {
        this.effects = Collections.unmodifiableMap(effects);
        this.ids = Collections.unmodifiableList(new ArrayList<>(effects.keySet()));
        this.disabled = Collections.unmodifiableSet(disabled);
        this.overrides = Collections.unmodifiableMap(overrides);
    }

    static EffectCatalog load() {
        try (InputStream stream = EffectCatalog.class.getResourceAsStream("/effects.json")) {
            if (stream == null) throw new IllegalStateException("缺少随插件打包的特效预设。");
            Effect[] rows = new Gson().fromJson(new InputStreamReader(stream, StandardCharsets.UTF_8), Effect[].class);
            Map<String, Effect> effects = new LinkedHashMap<>();
            Set<String> codes = new HashSet<>();
            for (Effect effect : rows) {
                if (effect.key == null || !COLOR.matcher(effect.color).matches() || !COLOR.matcher(effect.fallback).matches()
                        || effects.put(effect.key, effect) != null || !codes.add(effect.color)) {
                    throw new IllegalStateException("特效预设数据无效。");
                }
            }
            if (effects.isEmpty()) throw new IllegalStateException("特效预设数据为空。");
            return new EffectCatalog(effects, Collections.emptySet(), Collections.emptyMap());
        } catch (java.io.IOException error) {
            throw new IllegalStateException("无法读取特效预设。", error);
        }
    }

    EffectCatalog configure(ConfigurationSection config) {
        Set<String> muted = new HashSet<>();
        for (String id : config.getStringList("effects.disabled")) muted.add(requireId(id));
        Map<String, String> mapped = new HashMap<>();
        ConfigurationSection colors = config.getConfigurationSection("effects.static-colors");
        if (colors != null) {
            for (String id : colors.getKeys(false)) {
                String color = colors.getString(id);
                if (color == null || !COLOR.matcher(color).matches()) {
                    throw new IllegalArgumentException("effects.static-colors." + id + " 需要 #RRGGBB 格式。");
                }
                mapped.put(requireId(id), color.toLowerCase(Locale.ROOT));
            }
        }
        return new EffectCatalog(effects, muted, mapped);
    }

    private String requireId(String id) {
        Effect effect = get(id);
        if (effect == null) throw new IllegalArgumentException("找不到文字特效 " + id + "。");
        return effect.key;
    }

    Effect get(String id) {
        if (id == null) return null;
        String key = id.toLowerCase(Locale.ROOT);
        if (key.startsWith("nodemc:")) key = key.substring("nodemc:".length());
        return effects.get(key);
    }

    List<String> ids() { return ids; }

    String color(Effect effect, boolean animated) {
        if (animated && !disabled.contains(effect.key)) return effect.color;
        return overrides.getOrDefault(effect.key, effect.fallback);
    }
}
