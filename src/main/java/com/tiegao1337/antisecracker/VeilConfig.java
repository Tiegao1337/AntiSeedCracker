package com.tiegao1337.antisecracker;

import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** 插件配置 (对应 config.yml 的 secure-seed 节). */
public final class VeilConfig {

    public enum Mode { AUTO, AGENT, SWAP }

    public boolean enabled = true;
    public Mode mode = Mode.AUTO;
    public String featureLevelSeed = "";
    public String secret = "";
    public boolean debug = false;
    public final Map<String, Boolean> worldOverrides = new HashMap<>();

    public void load(FileConfiguration cfg) {
        enabled = cfg.getBoolean("secure-seed.enabled", true);
        String m = cfg.getString("secure-seed.mode", "auto");
        try {
            mode = Mode.valueOf(m.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            mode = Mode.AUTO;
        }
        featureLevelSeed = cfg.getString("secure-seed.feature-level-seed", "").trim();
        secret = cfg.getString("secure-seed.secret", "");
        debug = cfg.getBoolean("debug", false);
        worldOverrides.clear();
        ConfigurationSection worlds = cfg.getConfigurationSection("secure-seed.worlds");
        if (worlds != null) {
            for (String key : worlds.getKeys(false)) {
                worldOverrides.put(key, worlds.getBoolean(key + ".enabled", true));
            }
        }
    }

    public boolean enabledFor(World world) {
        Boolean override = worldOverrides.get(world.getName());
        return override != null ? override : enabled;
    }
}
