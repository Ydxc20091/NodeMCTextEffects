package cc.nodemc.textfx;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.TranslationArgument;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

final class EffectFormat {
    static final GsonComponentSerializer JSON = GsonComponentSerializer.gson();
    static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .hexColors().useUnusualXRepeatedCharacterHexFormat().build();
    private static final MiniMessage STANDARD = MiniMessage.miniMessage();
    private static final MiniMessage CLOSED = MiniMessage.builder().strict(true).build();
    private static final MiniMessage CHAT = MiniMessage.builder().tags(TagResolver.empty()).build();
    private final EffectCatalog catalog;

    EffectFormat(EffectCatalog catalog) {
        this.catalog = catalog;
    }

    Component component(String template, boolean animated) {
        if (!marked(template)) return STANDARD.deserialize(template);
        return STANDARD.deserialize(template, resolver(animated, key -> true));
    }

    String miniMessage(String template, boolean animated) {
        return CLOSED.serialize(component(template, animated));
    }

    String literal(String template) {
        return PlainTextComponentSerializer.plainText().serialize(STANDARD.deserialize(template));
    }

    static boolean marked(String value) {
        for (int index = value.indexOf('<'); index >= 0; index = value.indexOf('<', index + 1)) {
            if (value.regionMatches(true, index + 1, "fx:", 0, 3)) return true;
        }
        return false;
    }

    Component chat(Component original, boolean animated, Predicate<String> allowed) {
        return decorate(original, resolver(animated, allowed));
    }

    private static Component decorate(Component original, TagResolver resolver) {
        List<Component> originalChildren = original.children();
        List<Component> children = null;
        Component result = original;
        if (original instanceof TextComponent) {
            TextComponent text = (TextComponent) original;
            if (marked(text.content())) {
                Component parsed = CHAT.deserialize(text.content(), resolver);
                if (!parsed.equals(Component.text(text.content()))) {
                    children = new ArrayList<>(originalChildren.size() + 1);
                    children.add(parsed);
                    result = text.content("");
                }
            }
        } else if (original instanceof TranslatableComponent) {
            TranslatableComponent translated = (TranslatableComponent) original;
            List<TranslationArgument> arguments = new ArrayList<>(translated.arguments().size());
            for (TranslationArgument arg : translated.arguments()) {
                Object value = arg.value();
                arguments.add(value instanceof Component
                        ? TranslationArgument.component(decorate((Component) value, resolver)) : arg);
            }
            result = translated.arguments(arguments);
        }
        if (children == null && originalChildren.isEmpty()) return result;
        if (children == null) children = new ArrayList<>(originalChildren.size());
        for (Component child : originalChildren) children.add(decorate(child, resolver));
        return result.children(children);
    }

    private TagResolver resolver(boolean animated, Predicate<String> allowed) {
        return TagResolver.resolver("fx", (args, context) -> {
            if (!args.hasNext()) return null;
            String key = args.pop().value().toLowerCase(Locale.ROOT);
            if ("nodemc".equals(key) && args.hasNext()) key = args.pop().value();
            EffectCatalog.Effect effect = catalog.get(key);
            if (args.hasNext() || effect == null || !allowed.test(effect.key())) return null;
            TextColor color = TextColor.fromHexString(catalog.color(effect, animated));
            // Modern clients may use custom shadow colors; the legacy mask is handled by the shader.
            return animated ? Tag.styling(color, ShadowColor.none()) : Tag.styling(color);
        });
    }
}
