package cc.nodemc.textfx;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import org.bukkit.configuration.ConfigurationSection;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class PackPolicy {
    private static final Pattern SHA1 = Pattern.compile("[a-fA-F0-9]{40}");
    private static final Pattern GAME_VERSION = Pattern.compile(
            "^(1|26)\\.(\\d+)(?:\\.(\\d+))?(?:-R.+|\\.build\\.\\d+(?:-[a-zA-Z0-9.\\-]+)?)?$");

    enum Mode { MANUAL, HOSTED, EXTERNAL }

    static final class Bundle {
        private String file;
        private String sha1;
    }

    static final class Hosted {
        final String url;
        final byte[] sha1;
        final UUID id;

        Hosted(String url, String hash, String bundle) {
            this.url = url;
            this.sha1 = new byte[20];
            for (int i = 0; i < sha1.length; i++) sha1[i] = (byte) Integer.parseInt(hash.substring(i * 2, i * 2 + 2), 16);
            this.id = UUID.nameUUIDFromBytes(("NodeMCTextEffects/" + bundle + "/" + hash).getBytes(StandardCharsets.UTF_8));
        }
    }

    private final Map<String, Bundle> bundles;
    private final Map<String, Hosted> hosted;
    private final Mode mode;
    private final boolean sendOnJoin;
    private final UUID externalId;

    private PackPolicy(Map<String, Bundle> bundles, Map<String, Hosted> hosted, Mode mode, boolean sendOnJoin, UUID externalId) {
        this.bundles = Collections.unmodifiableMap(bundles);
        this.hosted = Collections.unmodifiableMap(hosted);
        this.mode = mode;
        this.sendOnJoin = sendOnJoin;
        this.externalId = externalId;
    }

    static PackPolicy load(ConfigurationSection config) {
        Map<String, Bundle> bundles;
        try (InputStream stream = PackPolicy.class.getResourceAsStream("/packs.json")) {
            if (stream == null) throw new IllegalStateException("缺少随插件打包的资源包清单。");
            bundles = new Gson().fromJson(new InputStreamReader(stream, StandardCharsets.UTF_8),
                    new TypeToken<Map<String, Bundle>>() {}.getType());
        } catch (IOException error) {
            throw new IllegalStateException("无法读取资源包清单。", error);
        }
        Mode mode;
        try {
            mode = Mode.valueOf(config.getString("resource-pack.mode", "manual").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("resource-pack.mode 应为 manual、hosted 或 external。", error);
        }

        Map<String, Hosted> hosted = new HashMap<>();
        ConfigurationSection definitions = config.getConfigurationSection("resource-pack.bundles");
        if (definitions != null) {
            for (String key : definitions.getKeys(false)) {
                Bundle bundle = bundles.get(key);
                if (bundle == null) throw new IllegalArgumentException("未知资源包档位 " + key + "。");
                String path = "resource-pack.bundles." + key;
                String url = config.getString(path + ".url", "").trim();
                if (url.isEmpty()) continue;
                URI uri = URI.create(url);
                if (uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null
                        || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
                    throw new IllegalArgumentException(path + ".url 须为公开的 HTTP 或 HTTPS 地址。");
                }
                String hash = config.getString(path + ".sha1", "").trim().toLowerCase(Locale.ROOT);
                if (hash.isEmpty()) hash = bundle.sha1;
                if (!SHA1.matcher(hash).matches()) throw new IllegalArgumentException(path + ".sha1 格式无效。");
                hosted.put(key, new Hosted(url, hash, key));
            }
        }
        String external = config.getString("resource-pack.external-id", "").trim();
        UUID externalId = external.isEmpty() ? null : UUID.fromString(external);
        return new PackPolicy(bundles, hosted, mode, config.getBoolean("resource-pack.send-on-join", false), externalId);
    }

    Hosted hosted(String bundle) {
        return mode == Mode.HOSTED ? hosted.get(bundle) : null;
    }

    UUID packId(String bundle) {
        Hosted configured = hosted(bundle);
        if (configured != null) return configured.id;
        return mode == Mode.EXTERNAL ? externalId : null;
    }

    boolean sendOnJoin() { return mode == Mode.HOSTED && sendOnJoin; }

    String filename(String bundle) {
        Bundle result = bundles.get(bundle);
        return result == null ? "" : result.file;
    }

    static String forProtocol(int protocol) {
        if (protocol >= 764 && protocol <= 777) return "modern";
        switch (protocol) {
            case 755: case 756: return "7";
            case 757: return "8-0";
            case 758: return "8";
            case 759: case 760: return "9";
            case 761: return "12";
            case 762: return "13";
            case 763: return "15";
            default: return null;
        }
    }

    static String forGame(String version) {
        Matcher found = GAME_VERSION.matcher(version);
        if (!found.matches()) return null;
        int line = Integer.parseInt(found.group(1));
        int minor = Integer.parseInt(found.group(2));
        int patch = found.group(3) == null ? 0 : Integer.parseInt(found.group(3));
        if (line == 26) return minor >= 1 && minor <= 3 ? "modern" : null;
        switch (minor) {
            case 17: return "7";
            case 18: return patch >= 2 ? "8" : patch == 1 ? "8-1" : "8-0";
            case 19: return patch >= 4 ? "13" : patch == 3 ? "12" : "9";
            case 20: return patch < 2 ? "15" : "modern";
            case 21: return "modern";
            default: return null;
        }
    }
}
