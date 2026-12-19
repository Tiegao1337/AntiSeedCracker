package com.tiegao1337.antisecracker.command;

import com.tiegao1337.antisecracker.FeatureSeedStore;
import com.tiegao1337.antisecracker.AntiSeedCrackerPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** /antisecracker 命令. */
public final class AntiSeedCrackerCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBS_ADMIN = Arrays.asList("help", "status", "reload", "seed", "probe");
    private static final List<String> SUBS_SECRET = List.of("featureseed");

    private final AntiSeedCrackerPlugin plugin;

    public AntiSeedCrackerCommand(AntiSeedCrackerPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            return help(sender);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "help" -> {
                return help(sender);
            }
            case "status" -> {
                if (!sender.hasPermission("antisecracker.admin")) {
                    return noPerm(sender);
                }
                return status(sender);
            }
            case "reload" -> {
                if (!sender.hasPermission("antisecracker.admin")) {
                    return noPerm(sender);
                }
                plugin.reload();
                sender.sendMessage(Component.text("[AntiSeedCracker] 配置已重载.", NamedTextColor.GREEN));
                return true;
            }
            case "seed" -> {
                if (!sender.hasPermission("antisecracker.admin")) {
                    return noPerm(sender);
                }
                return seed(sender, args);
            }
            case "featureseed" -> {
                if (!sender.hasPermission("antisecracker.secret")) {
                    return noPerm(sender);
                }
                return featureSeed(sender, args);
            }
            case "probe" -> {
                if (!sender.hasPermission("antisecracker.admin")) {
                    return noPerm(sender);
                }
                return probe(sender);
            }
            default -> {
                sender.sendMessage(Component.text("[AntiSeedCracker] 未知子命令, 使用 /antisecracker help 查看帮助.", NamedTextColor.RED));
                return true;
            }
        }
    }

    private boolean help(CommandSender sender) {
        sender.sendMessage(Component.text("=== AntiSeedCracker 安全种子 v" + plugin.getDescription().getVersion() + " ===", NamedTextColor.GOLD));
        sender.sendMessage(Component.text("/antisecracker status - 查看保护状态", NamedTextColor.YELLOW));
        sender.sendMessage(Component.text("/antisecracker reload - 重载配置", NamedTextColor.YELLOW));
        sender.sendMessage(Component.text("/antisecracker seed [世界] - 查看原始世界种子 (管理员)", NamedTextColor.YELLOW));
        sender.sendMessage(Component.text("/antisecracker featureseed [世界] - 查看 1024 位特征种子 (机密!)", NamedTextColor.YELLOW));
        sender.sendMessage(Component.text("/antisecracker probe - 诊断运行时注入状态 (管理员)", NamedTextColor.YELLOW));
        return true;
    }

    private boolean status(CommandSender sender) {
        sender.sendMessage(Component.text("=== AntiSeedCracker 状态 ===", NamedTextColor.GOLD));
        sender.sendMessage(Component.text("全局开关: " + plugin.veilConfig().enabled
            + " | 配置模式: " + plugin.veilConfig().mode
            + " | 实际模式: " + plugin.activeMode(), NamedTextColor.YELLOW));
        if (plugin.activeMode() == AntiSeedCrackerPlugin.ActiveMode.AGENT) {
            sender.sendMessage(Component.text("agent 模式: 矿物/结构/史莱姆区块/晶洞等由 1024 位种子经 BLAKE2b 派生, 与 Leaf 同等强度.", NamedTextColor.GREEN));
        } else if (plugin.activeMode() == AntiSeedCrackerPlugin.ActiveMode.SWAP) {
            sender.sendMessage(Component.text("swap 模式(降级): 原始世界种子受保护, 但派生种子理论上可被反推. 建议使用 JDK 以启用 agent 模式.", NamedTextColor.RED));
        } else {
            sender.sendMessage(Component.text("保护未生效.", NamedTextColor.RED));
        }
        for (World world : Bukkit.getWorlds()) {
            AntiSeedCrackerPlugin.ProtectedWorld pw = plugin.protectedWorlds().get(world.getName());
            if (pw != null) {
                sender.sendMessage(Component.text("  ✔ " + world.getName() + " [" + pw.mode + "] " + pw.detail, NamedTextColor.GREEN));
            } else {
                sender.sendMessage(Component.text("  ✘ " + world.getName() + " (未保护)", NamedTextColor.GRAY));
            }
        }
        return true;
    }

    private boolean seed(CommandSender sender, String[] args) {
        World world = resolveWorld(sender, args);
        if (world == null) {
            return true;
        }
        AntiSeedCrackerPlugin.ProtectedWorld pw = plugin.protectedWorlds().get(world.getName());
        long original = pw != null ? pw.originalSeed : world.getSeed();
        sender.sendMessage(Component.text("[AntiSeedCracker] 世界 " + world.getName() + " 的原始种子: " + original, NamedTextColor.GREEN));
        if (plugin.activeMode() == AntiSeedCrackerPlugin.ActiveMode.SWAP) {
            sender.sendMessage(Component.text("注意: swap 模式下 /seed 显示的是派生种子, 不是原始种子.", NamedTextColor.YELLOW));
        }
        return true;
    }

    private boolean featureSeed(CommandSender sender, String[] args) {
        World world = resolveWorld(sender, args);
        if (world == null) {
            return true;
        }
        AntiSeedCrackerPlugin.ProtectedWorld pw = plugin.protectedWorlds().get(world.getName());
        if (pw == null) {
            sender.sendMessage(Component.text("[AntiSeedCracker] 该世界未受保护, 无特征种子.", NamedTextColor.RED));
            return true;
        }
        sender.sendMessage(Component.text("[AntiSeedCracker] ⚠ 以下是核心机密, 泄露后保护失效! 请勿发给不可信的人.", NamedTextColor.RED));
        sender.sendMessage(Component.text(FeatureSeedStore.toBinaryString(pw.featureSeed), NamedTextColor.GRAY));
        return true;
    }

    private boolean probe(CommandSender sender) {
        if (plugin.agentInstaller() == null) {
            sender.sendMessage(Component.text("[AntiSeedCracker] agent 未安装 (当前模式: " + plugin.activeMode() + ").", NamedTextColor.YELLOW));
            return true;
        }
        for (String line : plugin.agentInstaller().probe()) {
            sender.sendMessage(Component.text("[probe] " + line, NamedTextColor.AQUA));
        }
        return true;
    }

    private World resolveWorld(CommandSender sender, String[] args) {
        if (args.length >= 2) {
            World world = Bukkit.getWorld(args[1]);
            if (world == null) {
                sender.sendMessage(Component.text("[AntiSeedCracker] 找不到世界: " + args[1], NamedTextColor.RED));
            }
            return world;
        }
        if (sender instanceof org.bukkit.entity.Player p) {
            return p.getWorld();
        }
        List<World> worlds = Bukkit.getWorlds();
        if (worlds.isEmpty()) {
            sender.sendMessage(Component.text("[AntiSeedCracker] 没有已加载的世界.", NamedTextColor.RED));
            return null;
        }
        return worlds.get(0);
    }

    private boolean noPerm(CommandSender sender) {
        sender.sendMessage(Component.text("[AntiSeedCracker] 你没有权限.", NamedTextColor.RED));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            for (String s : SUBS_ADMIN) {
                if (s.startsWith(prefix) && sender.hasPermission("antisecracker.admin")) {
                    out.add(s);
                }
            }
            for (String s : SUBS_SECRET) {
                if (s.startsWith(prefix) && sender.hasPermission("antisecracker.secret")) {
                    out.add(s);
                }
            }
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("seed") || args[0].equalsIgnoreCase("featureseed"))) {
            for (World w : Bukkit.getWorlds()) {
                if (w.getName().toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) {
                    out.add(w.getName());
                }
            }
        }
        return out;
    }
}
