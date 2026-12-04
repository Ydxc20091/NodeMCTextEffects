package cc.nodemc.textfx;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;

final class LegacyChatHook implements Listener {
    private final TextEffectsPlugin plugin;

    LegacyChatHook(TextEffectsPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void chat(AsyncPlayerChatEvent event) {
        if (!plugin.chatEnabled() || !EffectFormat.marked(event.getMessage())
                || !event.getPlayer().hasPermission("nodemctextfx.chat")) return;
        // The Bukkit event has one message for the whole audience.
        boolean animated = !event.getRecipients().isEmpty();
        for (Player viewer : event.getRecipients()) {
            if (!plugin.packs().animated(viewer.getUniqueId())) {
                animated = false;
                break;
            }
        }
        Component literal = Component.text(event.getMessage());
        Component result = plugin.chat(literal, animated);
        if (!result.equals(literal)) event.setMessage(EffectFormat.LEGACY.serialize(result));
    }
}
