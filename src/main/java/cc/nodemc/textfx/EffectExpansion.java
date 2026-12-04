package cc.nodemc.textfx;

import cc.nodemc.textfx.api.TextEffects;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;

final class EffectExpansion extends PlaceholderExpansion {
    private final TextEffects effects;

    EffectExpansion(TextEffects effects) { this.effects = effects; }

    @Override public String getIdentifier() { return "nodemctextfx"; }
    @Override public String getAuthor() { return "NodeMC"; }
    @Override public String getVersion() { return "1.0.0"; }
    @Override public boolean persist() { return true; }

    @Override
    public String onRequest(OfflinePlayer player, String key) {
        if ("end".equalsIgnoreCase(key)) return "</color>";
        if (!key.regionMatches(true, 0, "start_", 0, 6)) return null;
        boolean animated = player != null && effects.isAnimatedFor(player.getUniqueId());
        return effects.color(key.substring(6), animated).map(hex -> "<color:" + hex + ">").orElse(null);
    }
}
