package cc.nodemc.textfx.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Bukkit service for integrations with their own MiniMessage or Adventure version. */
public interface TextEffects {
    List<String> ids();

    /** Exact RGB color for a tag resolver. A disabled preset returns its still color. */
    Optional<String> color(String id, boolean animated);

    boolean isAnimatedFor(UUID viewer);

    /** Expand the template to standard MiniMessage syntax for another parser. */
    String miniMessage(String template, boolean animated);

    /** Serialize a template for the recipient as an Adventure-compatible JSON component. */
    String componentJson(String template, UUID viewer);

    String legacy(String template, boolean animated);
}
