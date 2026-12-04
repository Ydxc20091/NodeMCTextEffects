package cc.nodemc.textfx;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.logging.Level;

/** Uses CE's documented resolver provider with the parser types from the installed CE JAR. */
final class CraftEngineHook {
    private final TextEffectsPlugin plugin;
    private volatile boolean enabled = true;

    private CraftEngineHook(TextEffectsPlugin plugin) {
        this.plugin = plugin;
    }

    static CraftEngineHook register(TextEffectsPlugin plugin) {
        Plugin ce = Bukkit.getPluginManager().getPlugin("CraftEngine");
        if (ce == null) return null;
        try {
            CraftEngineHook hook = new CraftEngineHook(plugin);
            hook.bind(ce.getClass().getClassLoader());
            plugin.getLogger().info("CraftEngine 已注册 <fx:效果名> 标签。");
            return hook;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            plugin.getLogger().log(Level.WARNING, "当前 CraftEngine 的文字标签接口不可用。", failure);
            return null;
        }
    }

    private void bind(ClassLoader loader) throws ReflectiveOperationException {
        String core = "net.momirealms.craftengine.core.";
        Class<?> engine = Class.forName(core + "plugin.CraftEngine", true, loader);
        Class<?> provider = Class.forName(core + "plugin.compatibility.TagResolverProvider", true, loader);
        Class<?> compatibility = Class.forName(core + "plugin.compatibility.CompatibilityManager", true, loader);
        Class<?> resolverType = provider.getMethod("getTagResolver").getReturnType();
        String resolverPackage = resolverType.getPackage().getName();
        String tagPackage = resolverPackage.substring(0, resolverPackage.lastIndexOf('.'));
        Class<?> tag = Class.forName(tagPackage + ".Tag", true, loader);
        Class<?> queue = Class.forName(resolverPackage + ".ArgumentQueue", true, loader);
        Method hasNext = queue.getMethod("hasNext");
        Method pop = queue.getMethod("pop");
        Method value = pop.getReturnType().getMethod("value");
        Method styling = tag.getMethod("styling", Consumer.class);
        Method styleColor = null;
        for (Method candidate : tag.getMethods()) {
            if (candidate.getName().equals("inserting") && candidate.getParameterCount() == 1
                    && candidate.getParameterTypes()[0].getSimpleName().equals("Component")) {
                String text = candidate.getParameterTypes()[0].getPackage().getName();
                Class<?> style = Class.forName(text + ".format.Style$Builder", true, loader);
                Class<?> color = Class.forName(text + ".format.TextColor", true, loader);
                styleColor = style.getMethod("color", color);
                break;
            }
        }
        if (styleColor == null) throw new NoSuchMethodException("CraftEngine Style.Builder.color");
        Method setter = styleColor;
        Method fromHex = setter.getParameterTypes()[0].getMethod("fromHexString", String.class);
        BiFunction<Object, Object, Object> parse = (args, context) -> {
            try {
                if (!(boolean) hasNext.invoke(args)) return null;
                String key = (String) value.invoke(pop.invoke(args));
                if ("nodemc".equalsIgnoreCase(key) && (boolean) hasNext.invoke(args)) {
                    key = (String) value.invoke(pop.invoke(args));
                }
                if ((boolean) hasNext.invoke(args)) return null;
                EffectCatalog catalog = plugin.catalog();
                EffectCatalog.Effect effect = catalog.get(key);
                if (effect == null) return null;
                Object color = fromHex.invoke(null, catalog.color(effect, enabled && plugin.craftEngineEnabled()));
                Consumer<Object> style = builder -> {
                    try {
                        setter.invoke(builder, color);
                    } catch (ReflectiveOperationException failure) {
                        throw new IllegalStateException(failure);
                    }
                };
                return styling.invoke(null, style);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException(failure);
            }
        };
        Object resolver = resolverType.getMethod("resolver", String.class, BiFunction.class).invoke(null, "fx", parse);
        Object extension = Proxy.newProxyInstance(provider.getClassLoader(), new Class<?>[]{provider},
                (proxy, method, arguments) -> {
                    switch (method.getName()) {
                        case "getTagResolver": return resolver;
                        case "name":
                        case "toString": return "nodemc_textfx";
                        case "equals": return proxy == arguments[0];
                        case "hashCode": return System.identityHashCode(proxy);
                        default: throw new UnsupportedOperationException(method.getName());
                    }
                });
        Class<?> helper = Class.forName(core + "util.AdventureHelper", true, loader);
        Method refresh = helper.getMethod("refreshExternalTagResolvers");
        Object instance = engine.getMethod("instance").invoke(null);
        Object manager = engine.getMethod("compatibilityManager").invoke(instance);
        compatibility.getMethod("registerTagResolverProvider", provider).invoke(manager, extension);
        refresh.invoke(null);
    }

    void disable() {
        enabled = false;
    }
}
