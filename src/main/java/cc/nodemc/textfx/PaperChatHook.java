package cc.nodemc.textfx;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/** Adapts Paper's native Adventure types across their server class loaders. */
final class PaperChatHook implements Listener {
    private static final class Display {
        final Object animated;
        final Object still;

        Display(Object animated, Object still) {
            this.animated = animated;
            this.still = still;
        }
    }
    private final TextEffectsPlugin plugin;
    private final Method getMessage;
    private final Method getPlayer;
    private final Method getRenderer;
    private final Method setRenderer;
    private final Method encode;
    private final Method decode;
    private final Object codec;
    private final Class<?> rendererClass;
    private final AtomicBoolean diagnosed = new AtomicBoolean();

    private PaperChatHook(TextEffectsPlugin plugin, Class<? extends Event> type) throws ReflectiveOperationException {
        this.plugin = plugin;
        this.getMessage = type.getMethod("message");
        this.getPlayer = type.getMethod("getPlayer");
        this.getRenderer = type.getMethod("renderer");
        this.rendererClass = getRenderer.getReturnType();
        this.setRenderer = type.getMethod("renderer", rendererClass);
        Class<?> componentType = getMessage.getReturnType();
        Class<?> jsonType = Class.forName(componentType.getPackage().getName() + ".serializer.gson.GsonComponentSerializer",
                true, componentType.getClassLoader());
        this.codec = jsonType.getMethod("gson").invoke(null);
        this.encode = serializerMethod(jsonType, "serialize", componentType);
        this.decode = serializerMethod(jsonType, "deserialize", String.class);
    }

    private static Method serializerMethod(Class<?> type, String name, Class<?> param) throws NoSuchMethodException {
        for (Method method : type.getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == 1 && method.getParameterTypes()[0].equals(param)) {
                return method;
            }
        }
        return type.getMethod(name, Object.class);
    }

    static boolean register(TextEffectsPlugin plugin) {
        try {
            Class<? extends Event> type = Class.forName("io.papermc.paper.event.player.AsyncChatEvent", false,
                    Bukkit.class.getClassLoader()).asSubclass(Event.class);
            PaperChatHook hook = new PaperChatHook(plugin, type);
            Bukkit.getPluginManager().registerEvent(type, hook, EventPriority.HIGHEST,
                    (listener, event) -> hook.chat(event), plugin, true);
            return true;
        } catch (ClassNotFoundException absent) {
            return false;
        } catch (ReflectiveOperationException | LinkageError failure) {
            plugin.getLogger().log(Level.WARNING, "当前 Paper 聊天接口不匹配，尝试使用 Bukkit 聊天事件。", failure);
            return false;
        }
    }

    private void chat(Event event) {
        if (!plugin.chatEnabled()) return;
        try {
            Player player = (Player) getPlayer.invoke(event);
            if (!player.hasPermission("nodemctextfx.chat")) return;
            Object original = getMessage.invoke(event);
            String raw = (String) encode.invoke(codec, original);
            if (!EffectFormat.marked(raw) && !raw.contains("\\u003c")) return;
            EffectFormat format = plugin.format();
            ConcurrentMap<Object, Display> formattedMessages = new ConcurrentHashMap<>();
            Object next = getRenderer.invoke(event);
            Object renderer = Proxy.newProxyInstance(rendererClass.getClassLoader(), new Class<?>[]{rendererClass},
                    (proxy, method, args) -> {
                        if (method.getDeclaringClass() == Object.class) {
                            if (method.getName().equals("toString")) return "NodeMCTextEffectsChatRenderer";
                            if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
                            return proxy == args[0];
                        }
                        try {
                            // Viewer-unaware Paper renderers cache their first result, often for the console.
                            Object formatted = method.invoke(next, args);
                            if (!method.getName().equals("render") || !original.equals(args[2])) return formatted;
                            Display display = formattedMessages.computeIfAbsent(formatted, value -> decorate(value, format));
                            Player viewer = args[3] instanceof Player ? (Player) args[3] : null;
                            return viewer != null && plugin.packs().animated(viewer.getUniqueId())
                                    ? display.animated : display.still;
                        } catch (InvocationTargetException failure) {
                            throw failure.getCause();
                        }
                    });
            setRenderer.invoke(event, renderer);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            diagnose(failure);
        }
    }

    private Display decorate(Object formatted, EffectFormat format) {
        try {
            Component source = EffectFormat.JSON.deserialize((String) encode.invoke(codec, formatted));
            Component animated = format.chat(source, true, id -> true);
            Component still = format.chat(source, false, id -> true);
            return new Display(encodeVariant(formatted, source, animated), encodeVariant(formatted, source, still));
        } catch (ReflectiveOperationException | RuntimeException failure) {
            diagnose(failure);
            return new Display(formatted, formatted);
        }
    }

    private Object encodeVariant(Object unchanged, Component source, Component variant) throws ReflectiveOperationException {
        return source.equals(variant) ? unchanged : decode.invoke(codec, EffectFormat.JSON.serialize(variant));
    }

    private void diagnose(Exception failure) {
        if (diagnosed.compareAndSet(false, true)) {
            plugin.getLogger().log(Level.WARNING, "无法应用聊天文字特效。", failure);
        }
    }
}
