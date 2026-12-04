package cc.nodemc.textfx;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

final class PackSessions implements Listener {
    enum Motion {
        AUTO("自动"), ON("开启"), OFF("静态");
        final String label;
        Motion(String label) { this.label = label; }
    }

    private static final class Session {
        final Player player;
        final String bundle;
        volatile Motion motion;
        volatile UUID sent;
        volatile UUID loaded;

        Session(Player player, String bundle, Motion motion) {
            this.player = player;
            this.bundle = bundle;
            this.motion = motion;
        }
    }

    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final NamespacedKey modeKey;
    private final Supplier<PackPolicy> policy;
    private final Method eventId = optionalMethod(PlayerResourcePackStatusEvent.class, "getID");
    private final Method addPack = optionalMethod(Player.class, "addResourcePack", UUID.class, String.class, byte[].class,
            String.class, boolean.class);
    private final String serverBundle = PackPolicy.forGame(Bukkit.getBukkitVersion());
    private final Object via;
    private final Method viaProtocol;

    PackSessions(TextEffectsPlugin plugin, Supplier<PackPolicy> policy) {
        this.policy = policy;
        this.modeKey = new NamespacedKey(plugin, "motion");
        Object api = null;
        Method lookup = null;
        Plugin dependency = Bukkit.getPluginManager().getPlugin("ViaVersion");
        if (dependency != null && dependency.isEnabled()) {
            try {
                ClassLoader loader = dependency.getClass().getClassLoader();
                Class<?> bridge = Class.forName("com.viaversion.viaversion.api.Via", false, loader);
                Class<?> type = Class.forName("com.viaversion.viaversion.api.ViaAPI", false, loader);
                api = bridge.getMethod("getAPI").invoke(null);
                lookup = type.getMethod("getPlayerVersion", UUID.class);
            } catch (ReflectiveOperationException | LinkageError ignored) {
                plugin.getLogger().info("ViaVersion 客户端版本接口不可用，使用服务器版本选择资源包。");
            }
        }
        this.via = api;
        this.viaProtocol = lookup;
    }

    private static Method optionalMethod(Class<?> type, String name, Class<?>... parameters) {
        try {
            return type.getMethod(name, parameters);
        } catch (NoSuchMethodException unavailable) {
            return null;
        }
    }

    private Session session(Player player) {
        return sessions.compute(player.getUniqueId(), (id, prior) -> {
            if (prior != null && player == prior.player) return prior;
            String stored = player.getPersistentDataContainer().get(modeKey, PersistentDataType.STRING);
            Motion mode = Motion.AUTO;
            if ("ON".equals(stored)) mode = Motion.ON;
            if ("OFF".equals(stored)) mode = Motion.OFF;
            return new Session(player, bundle(player), mode);
        });
    }

    private String bundle(Player player) {
        if (viaProtocol == null || via == null) return serverBundle;
        try {
            int protocol = (int) viaProtocol.invoke(via, player.getUniqueId());
            // 1.18 and 1.18.1 share a protocol number but use different fog.
            if (protocol == 757 && ("8-0".equals(serverBundle) || "8-1".equals(serverBundle))) return serverBundle;
            return protocol < 0 ? serverBundle : PackPolicy.forProtocol(protocol);
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return serverBundle;
        }
    }

    boolean animated(UUID viewer) {
        if (viewer == null) return false;
        Session state = sessions.get(viewer);
        if (state == null || state.bundle == null || state.motion == Motion.OFF) return false;
        if (state.motion == Motion.ON) return true;
        UUID expected = policy.get().packId(state.bundle);
        return expected != null && expected.equals(state.loaded);
    }

    Motion motion(Player player) { return session(player).motion; }

    void motion(Player player, Motion mode) {
        Session state = session(player);
        if (mode == Motion.AUTO) player.getPersistentDataContainer().remove(modeKey);
        else player.getPersistentDataContainer().set(modeKey, PersistentDataType.STRING, mode.name());
        state.motion = mode;
    }

    String filename(Player player) {
        return policy.get().filename(session(player).bundle);
    }

    boolean send(Player player) {
        Session state = session(player);
        PackPolicy.Hosted bundle = policy.get().hosted(state.bundle);
        if (bundle == null) return false;
        state.loaded = null;
        state.sent = bundle.id;
        if (addPack != null) {
            try {
                addPack.invoke(player, bundle.id, bundle.url, bundle.sha1.clone(), "文字特效资源包", false);
                return true;
            } catch (ReflectiveOperationException failure) {
                state.sent = null;
                throw new IllegalStateException("无法向客户端发送资源包。", failure);
            }
        }
        player.setResourcePack(bundle.url, bundle.sha1.clone());
        return true;
    }

    @EventHandler
    public void join(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        session(player);
        if (policy.get().sendOnJoin()) send(player);
    }

    @EventHandler
    public void leave(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        sessions.computeIfPresent(player.getUniqueId(), (id, state) -> state.player == player ? null : state);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void status(PlayerResourcePackStatusEvent event) {
        Session state = session(event.getPlayer());
        UUID expected = policy.get().packId(state.bundle);
        if (expected == null) return;
        UUID reported = eventId == null ? state.sent : reportedId(event);
        if (!expected.equals(reported)) return;
        String status = event.getStatus().name();
        if ("SUCCESSFULLY_LOADED".equals(status)) state.loaded = reported;
        else if (!"ACCEPTED".equals(status) && !"DOWNLOADED".equals(status)) state.loaded = null;
    }

    private UUID reportedId(PlayerResourcePackStatusEvent event) {
        try {
            return (UUID) eventId.invoke(event);
        } catch (ReflectiveOperationException unavailable) {
            return null;
        }
    }
}
