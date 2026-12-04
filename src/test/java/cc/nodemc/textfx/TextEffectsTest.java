package cc.nodemc.textfx;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class TextEffectsTest {
    @Test
    void originalThirtyTwoEffectsKeepTheirColorsAndAllowStandardTags() {
        EffectCatalog catalog = EffectCatalog.load();
        EffectFormat formatter = new EffectFormat(catalog);
        assertEquals(32, catalog.ids().size());
        assertEquals("#fc0cf8", catalog.color(catalog.get("tremor"), true));
        String template = "<gray>甲<fx:tremor><bold>别下去</bold></fx>乙</gray>";
        String json = EffectFormat.JSON.serialize(formatter.component(template, true));
        assertTrue(json.toLowerCase(java.util.Locale.ROOT).contains("#fc0cf8"), json);
        assertTrue(json.contains("\"color\":\"gray\""), json);
        assertTrue(json.contains("\"bold\":true"), json);
        assertEquals("甲别下去乙", formatter.literal(formatter.miniMessage(template, true)));
        assertTrue(formatter.miniMessage("<fx:nodemc:tremor>字</fx>", true).toLowerCase(java.util.Locale.ROOT).contains("#fc0cf8"));
        assertEquals("<fx:unavailable>甲</fx>", formatter.literal(formatter.miniMessage("<fx:unavailable>甲</fx>", true)));
        assertTrue(formatter.miniMessage(template, false).toLowerCase(java.util.Locale.ROOT).contains("#9d2430"));
        String exported = formatter.miniMessage("<fx:tremor>字</fx>", true);
        assertTrue(exported.toLowerCase(java.util.Locale.ROOT).contains("</#fc0cf8>"));
        assertTrue(EffectFormat.JSON.serialize(formatter.component(exported + "正文", true)).contains("\"正文\""));
    }

    @Test
    void configMayDisableEffectsAndSupplyStillColors() {
        EffectCatalog base = EffectCatalog.load();
        YamlConfiguration config = new YamlConfiguration();
        config.set("effects.disabled", java.util.Collections.singletonList("tremor"));
        config.set("effects.static-colors.tremor", "#a1b2c3");
        EffectCatalog changed = base.configure(config);
        assertEquals("#a1b2c3", changed.color(changed.get("tremor"), true));
        assertEquals("#fc0cf8", base.color(base.get("tremor"), true));
        config.set("effects.static-colors.tremor", "#bad-hex");
        assertThrows(IllegalArgumentException.class, () -> changed.configure(config));
    }

    @Test
    void publicChatAddsEffectsWithoutParsingClicksFromPlayers() {
        EffectFormat format = new EffectFormat(EffectCatalog.load());
        Component source = Component.text("<click:run_command:'/example'>a</click> ")
                .append(Component.text("<FX:TREMOR>字</fx>", NamedTextColor.RED));
        Component decorated = format.chat(source, true, id -> true);
        String json = EffectFormat.JSON.serialize(decorated);
        assertTrue(json.toLowerCase(java.util.Locale.ROOT).contains("#fc0cf8"), json);
        assertTrue(json.contains("run_command"), json);
        assertFalse(json.contains("\"click_event\":"), json);
        assertFalse(json.contains("\"clickEvent\":"), json);
        assertTrue(json.contains("\"color\":\"red\""), json);
        assertEquals(source, format.chat(source, true, id -> false));
        Component rendered = Component.translatable("chat.type.text", Component.text("Player"), source);
        String translated = EffectFormat.JSON.serialize(format.chat(rendered, true, id -> true));
        assertTrue(translated.toLowerCase(java.util.Locale.ROOT).contains("#fc0cf8"), translated);
    }

    @Test
    void stableClientsSelectTheExpectedBundleAndExactPackId() {
        assertNull(PackPolicy.forGame("1.16.5-R0.1-SNAPSHOT"));
        assertEquals("7", PackPolicy.forGame("1.17.1-R0.1-SNAPSHOT"));
        assertEquals("15", PackPolicy.forGame("1.20.1-R0.1-SNAPSHOT"));
        assertEquals("12", PackPolicy.forProtocol(761));
        assertEquals("modern", PackPolicy.forProtocol(777));
        assertEquals("modern", PackPolicy.forGame("26.3-R0.1-SNAPSHOT"));
        assertEquals("modern", PackPolicy.forGame("26.1.2.build.74-stable"));
        assertEquals("modern", PackPolicy.forGame("26.2.build.7-beta"));
        assertEquals("modern", PackPolicy.forGame("26.3.build.140-beta"));
        assertNull(PackPolicy.forGame("26.4-rc-1"));
        assertNull(PackPolicy.forProtocol(1073742011));

        YamlConfiguration config = new YamlConfiguration();
        config.set("resource-pack.mode", "hosted");
        config.set("resource-pack.bundles.modern.url", "https://pack.example.com/textfx.zip");
        PackPolicy policy = PackPolicy.load(config);
        assertNotNull(policy.packId("modern"));
        assertEquals("NodeMCTextEffects-resourcepack.zip", policy.filename("modern"));
        assertNull(policy.packId("7"));
        config.set("resource-pack.bundles.modern.sha1", "0000000000000000000000000000000000000001");
        assertNotEquals(policy.packId("modern"), PackPolicy.load(config).packId("modern"));
    }
}
