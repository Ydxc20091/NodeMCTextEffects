package cc.nodemc.textfx;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

final class TextFxCommand implements TabExecutor {
    private final TextEffectsPlugin plugin;

    TextFxCommand(TextEffectsPlugin plugin) { this.plugin = plugin; }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            send(sender, "§7/textfx list §f查看可用特效");
            send(sender, "§7/textfx preview <特效> [chat|title|actionbar] §f预览特效");
            send(sender, "§7/textfx motion [auto|on|off] §f选择动效显示");
            send(sender, "§7/textfx pack §f查询客户端资源包");
            if (sender.hasPermission("nodemctextfx.admin")) {
                send(sender, "§7/textfx export <特效> <文字> §f复制标准 MiniMessage 写法");
                send(sender, "§7/textfx reload §f重载配置");
            }
            return true;
        }
        String action = args[0].toLowerCase(Locale.ROOT);
        boolean admin = action.equals("export") || action.equals("reload");
        if (!sender.hasPermission(admin ? "nodemctextfx.admin" : "nodemctextfx.preview")) {
            send(sender, "§c你没有使用此命令的权限。");
            return true;
        }
        switch (action) {
            case "list":
                list(sender, args);
                break;
            case "preview":
                preview(sender, args);
                break;
            case "motion":
                motion(sender, args);
                break;
            case "pack":
                pack(sender, args);
                break;
            case "export":
                export(sender, args);
                break;
            case "reload":
                if (args.length != 1) { send(sender, "§7使用 /textfx reload。"); return true; }
                try {
                    plugin.reloadSettings();
                    send(sender, "§a文字特效配置已重载。");
                } catch (Exception failure) {
                    plugin.getLogger().warning("文字特效配置重载失败\n" + failure.getMessage());
                    send(sender, "§c配置无效，继续使用上一次生效的设置。请检查控制台。");
                }
                break;
            default:
                send(sender, "§7输入 /textfx 查看可用命令。");
        }
        return true;
    }

    private void list(CommandSender sender, String[] args) {
        String[] groups = {"motion", "colour", "material", "disrupt"};
        String[] labels = {"动态", "色彩", "材质", "扰动"};
        for (int i = 0; i < groups.length; i++) {
            String group = groups[i];
            if (args.length >= 2 && !group.equalsIgnoreCase(args[1])) continue;
            List<String> entries = plugin.catalog().ids().stream().map(plugin.catalog()::get)
                    .filter(effect -> group.equals(effect.group())).map(effect -> effect.name() + " §8(" + effect.key() + ")§f")
                    .collect(Collectors.toList());
            send(sender, "§6" + labels[i] + " §f" + String.join("  ", entries));
        }
    }

    private void preview(CommandSender sender, String[] args) {
        EffectCatalog.Effect effect = args.length >= 2 ? plugin.catalog().get(args[1]) : plugin.catalog().get("tremor");
        if (effect == null) {
            send(sender, "§c找不到这个特效。输入 /textfx list 查看。");
            return;
        }
        Player player = sender instanceof Player ? (Player) sender : null;
        boolean animated = player != null && plugin.packs().animated(player.getUniqueId());
        String markup = "<fx:" + effect.key() + ">" + effect.sample() + "</fx>";
        String preview = EffectFormat.LEGACY.serialize(plugin.format().component(markup, animated));
        String target = args.length >= 3 ? args[2].toLowerCase(Locale.ROOT) : "chat";
        switch (target) {
            case "title":
                if (player == null) { send(sender, "§c请在游戏内预览标题。"); return; }
                player.sendTitle(preview, "§7" + effect.name(), 5, 65, 10);
                break;
            case "actionbar":
                if (player == null) { send(sender, "§c请在游戏内预览动作栏。"); return; }
                player.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(preview));
                break;
            case "chat":
                send(sender, "§7" + effect.name() + " §f" + preview);
                break;
            default:
                send(sender, "§7可在 chat、title 或 actionbar 预览。");
                return;
        }
        if (player != null && !animated && plugin.packs().motion(player) == PackSessions.Motion.AUTO) {
            send(sender, "§7当前显示静态文字。输入 /textfx pack 查看资源包。");
        }
    }

    private void motion(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) { send(sender, "§c请在游戏内设置动效。"); return; }
        Player player = (Player) sender;
        if (args.length == 1) {
            send(sender, "§7动效显示 §f" + plugin.packs().motion(player).label);
            return;
        }
        try {
            PackSessions.Motion mode = PackSessions.Motion.valueOf(args[1].toUpperCase(Locale.ROOT));
            plugin.packs().motion(player, mode);
            send(sender, "§a动效显示已设为" + mode.label + "。");
        } catch (IllegalArgumentException unknown) {
            send(sender, "§7使用 /textfx motion auto、on 或 off。");
        }
    }

    private void pack(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) { send(sender, "§7资源包 ZIP 位于构建目录。详情见使用说明。"); return; }
        Player player = (Player) sender;
        if (args.length == 2 && "request".equalsIgnoreCase(args[1])) {
            if (plugin.packs().send(player)) send(sender, "§a资源包已发送。客户端加载完毕后可以预览。");
            else send(sender, "§7管理员还没有为你的客户端配置资源包下载地址。");
            return;
        }
        String file = plugin.packs().filename(player);
        if (file.isEmpty()) {
            send(sender, "§7当前客户端使用静态文字。");
            return;
        }
        send(sender, "§7资源包 §f" + file);
        send(sender, "§7可以输入 /textfx pack request 下载。手动加载后，用 /textfx motion on 开启动效。");
    }

    private void export(CommandSender sender, String[] args) {
        EffectCatalog.Effect effect = args.length >= 2 ? plugin.catalog().get(args[1]) : null;
        if (effect == null) { send(sender, "§7使用 /textfx export <特效> <文字>。"); return; }
        String value = args.length > 2 ? String.join(" ", Arrays.copyOfRange(args, 2, args.length)) : effect.sample();
        String text = plugin.format().miniMessage("<fx:" + effect.key() + ">" + value + "</fx>", true);
        if (sender instanceof Player) {
            TextComponent copy = new TextComponent("§a点此复制标准 MiniMessage 写法");
            copy.setClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, text));
            ((Player) sender).spigot().sendMessage(copy);
        }
        sender.sendMessage(text);
    }

    private static void send(CommandSender sender, String text) {
        if (sender instanceof Player) ((Player) sender).spigot().sendMessage(TextComponent.fromLegacyText(text));
        else sender.sendMessage(text);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> choices;
        if (args.length == 1) {
            choices = new ArrayList<>(Arrays.asList("list", "preview", "motion", "pack"));
            if (sender.hasPermission("nodemctextfx.admin")) choices.addAll(Arrays.asList("export", "reload"));
        } else if (args.length == 2 && ("preview".equalsIgnoreCase(args[0])
                || ("export".equalsIgnoreCase(args[0]) && sender.hasPermission("nodemctextfx.admin")))) {
            choices = plugin.catalog().ids();
        } else if (args.length == 3 && "preview".equalsIgnoreCase(args[0])) {
            choices = Arrays.asList("chat", "title", "actionbar");
        } else if (args.length == 2 && "motion".equalsIgnoreCase(args[0])) {
            choices = Arrays.asList("auto", "on", "off");
        } else if (args.length == 2 && "pack".equalsIgnoreCase(args[0])) {
            choices = Collections.singletonList("request");
        } else if (args.length == 2 && "list".equalsIgnoreCase(args[0])) {
            choices = Arrays.asList("motion", "colour", "material", "disrupt");
        } else return Collections.emptyList();
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return choices.stream().filter(value -> value.startsWith(prefix)).collect(Collectors.toList());
    }
}
