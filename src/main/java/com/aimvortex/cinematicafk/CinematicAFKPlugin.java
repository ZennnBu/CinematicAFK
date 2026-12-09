package com.aimvortex.cinematicafk;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.events.PacketContainer;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.event.player.PlayerToggleSprintEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.*;

public final class CinematicAFKPlugin extends JavaPlugin implements Listener {
    private final Map<UUID, Long> lastActivity = new HashMap<>();
    private final Map<UUID, CameraSession> sessions = new HashMap<>();
    private final Map<UUID, PlayerSettings> playerSettings = new HashMap<>();
    private final Map<UUID, Long> afkTotals = new HashMap<>();
    private final Map<UUID, Long> rewardProgress = new HashMap<>();
    private YamlConfiguration playersData;
    private File playersFile;

    private enum CameraMode { ORBIT, DRONE, LOW, PANORAMA, AUTO, SMART }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        playersFile = new File(getDataFolder(), "players.yml");
        loadPlayers();
        getServer().getPluginManager().registerEvents(this, this);
        if (Bukkit.getPluginManager().getPlugin("ProtocolLib") == null) {
            getLogger().severe("ProtocolLib is required. CinematicAFK will be disabled.");
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) lastActivity.put(player.getUniqueId(), System.currentTimeMillis());

        new BukkitRunnable() {
            @Override public void run() {
                if (!getConfig().getBoolean("enabled", true)) return;
                long now = System.currentTimeMillis();
                for (Player player : Bukkit.getOnlinePlayers()) {
                    UUID id = player.getUniqueId();
                    PlayerSettings s = settings(player);
                    if (isExempt(player) || !s.enabled || sessions.containsKey(id)) continue;
                    int delay = Math.max(3, Math.min(300, s.afkSeconds));
                    long last = lastActivity.getOrDefault(id, now);
                    if (now - last >= delay * 1000L) startCinematic(player, s);
                }
            }
        }.runTaskTimer(this, 20L, 5L);

        long statsPeriod = Math.max(20L, getConfig().getLong("stats-save-period-ticks", 1200L));
        new BukkitRunnable() {
            @Override public void run() {
                updateAfkStats();
                savePlayers();
            }
        }.runTaskTimer(this, statsPeriod, statsPeriod);
        getLogger().info("CinematicAFK enabled.");
    }

    @Override public void onDisable() {
        for (UUID id : new ArrayList<>(sessions.keySet())) stopCinematic(Bukkit.getPlayer(id), id, false);
        savePlayers();
    }

    private void loadPlayers() {
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        if (!playersFile.exists()) try { playersFile.createNewFile(); }
        catch (IOException e) { getLogger().severe("Cannot create players.yml: " + e.getMessage()); }
        playersData = YamlConfiguration.loadConfiguration(playersFile);
        playerSettings.clear();
        for (String key : playersData.getConfigurationSection("players") == null
                ? Collections.<String>emptySet() : playersData.getConfigurationSection("players").getKeys(false)) {
            try {
                UUID id = UUID.fromString(key);
                afkTotals.put(id, playersData.getLong("players." + key + ".afk-total", 0L));
                rewardProgress.put(id, playersData.getLong("players." + key + ".reward-progress", 0L));
            } catch (IllegalArgumentException ignored) { }
        }
    }

    private void savePlayers() {
        if (playersData == null || playersFile == null) return;
        for (Map.Entry<UUID, Long> e : afkTotals.entrySet())
            playersData.set("players." + e.getKey() + ".afk-total", e.getValue());
        for (Map.Entry<UUID, Long> e : rewardProgress.entrySet())
            playersData.set("players." + e.getKey() + ".reward-progress", e.getValue());
        try { playersData.save(playersFile); }
        catch (IOException e) { getLogger().severe("Could not save players.yml: " + e.getMessage()); }
    }

    private PlayerSettings settings(Player player) {
        return playerSettings.computeIfAbsent(player.getUniqueId(), id -> {
            String p = "players." + id + ".";
            return new PlayerSettings(
                    playersData.getBoolean(p + "enabled", true),
                    playersData.getBoolean(p + "auto-radius", true),
                    playersData.getDouble(p + "radius", 12.0),
                    playersData.getDouble(p + "speed", 15.0),
                    playersData.getInt(p + "afk-seconds", 10),
                    playersData.getDouble(p + "height", 3.0),
                    playersData.getInt(p + "duration", 0),
                    parseMode(playersData.getString(p + "mode", "ORBIT")),
                    playersData.getBoolean(p + "iris-preference", false)
            );
        });
    }

    private CameraMode parseMode(String value) {
        try { return CameraMode.valueOf(value.toUpperCase(Locale.ROOT)); }
        catch (Exception ignored) { return CameraMode.ORBIT; }
    }

    private void saveSettings(Player player, PlayerSettings s) {
        playerSettings.put(player.getUniqueId(), s);
        String p = "players." + player.getUniqueId() + ".";
        playersData.set(p + "enabled", s.enabled);
        playersData.set(p + "auto-radius", s.autoRadius);
        playersData.set(p + "radius", s.radius);
        playersData.set(p + "speed", s.speed);
        playersData.set(p + "afk-seconds", s.afkSeconds);
        playersData.set(p + "height", s.height);
        playersData.set(p + "duration", s.duration);
        playersData.set(p + "mode", s.mode.name());
        playersData.set(p + "iris-preference", s.irisPreference);
        savePlayers();
    }

    private boolean isExempt(Player player) {
        if (player.hasPermission("cinematicafk.bypass")) return true;
        if (getConfig().getStringList("disabled-worlds").contains(player.getWorld().getName())) return true;
        return player.getGameMode() == GameMode.SPECTATOR || player.isInsideVehicle();
    }

    private void startCinematic(Player player, PlayerSettings s) {
        if (!getConfig().getBoolean("enabled", true) || !player.isOnline() || isExempt(player)) return;
        World world = player.getWorld();
        Location anchor = player.getLocation().clone();
        ArmorStand camera = world.spawn(anchor, ArmorStand.class, stand -> {
            stand.setInvisible(true); stand.setMarker(true); stand.setGravity(false);
            stand.setInvulnerable(true); stand.setSilent(true); stand.setCollidable(false);
            stand.setBasePlate(false); stand.setArms(false); stand.setPersistent(false);
        });
        for (Player viewer : Bukkit.getOnlinePlayers())
            if (!viewer.getUniqueId().equals(player.getUniqueId())) viewer.hideEntity(this, camera);

        CameraSession session = new CameraSession(camera, System.currentTimeMillis());
        sessions.put(player.getUniqueId(), session);
        try { sendCamera(player, camera.getEntityId()); }
        catch (Exception e) {
            getLogger().warning("Camera packet failed for " + player.getName() + ": " + e.getMessage());
            stopCinematic(player, player.getUniqueId(), true); return;
        }
        player.sendActionBar(Component.text("CinematicAFK • " + s.mode + " • Move or look to exit"));

        session.task = new BukkitRunnable() {
            private double angle;
            private int ticks;
            private int modeHoldTicks;
            private CameraMode activeMode = (s.mode == CameraMode.AUTO || s.mode == CameraMode.SMART) ? CameraMode.ORBIT : s.mode;
            @Override public void run() {
                if (!player.isOnline() || !camera.isValid() || !player.getWorld().equals(world)) {
                    stopCinematic(player, player.getUniqueId(), false); cancel(); return;
                }
                if (getConfig().getBoolean("performance.pause-on-low-tps", true)) {
                    double[] tps = Bukkit.getTPS();
                    if (tps.length > 0 && tps[0] < getConfig().getDouble("performance.minimum-tps", 17.0)) return;
                }
                CameraMode activeMode = effectiveMode(player, s.mode, ticks);
                if (s.mode == CameraMode.AUTO && modeHoldTicks++ >= 400) {
                    CameraMode[] paths = {CameraMode.ORBIT, CameraMode.DRONE, CameraMode.LOW, CameraMode.PANORAMA};
                    int current = Arrays.asList(paths).indexOf(activeMode);
                    activeMode = paths[(current + 1) % paths.length];
                    modeHoldTicks = 0;
                } else if (s.mode == CameraMode.SMART && modeHoldTicks++ >= 100) {
                    activeMode = selectSmartMode(player);
                    modeHoldTicks = 0;
                } else if (s.mode != CameraMode.AUTO && s.mode != CameraMode.SMART) {
                    activeMode = s.mode;
                }
                double radius = calculateRadius(player, s, angle);
                double baseHeight = s.height;
                double radians = Math.toRadians(angle);
                double x = Math.cos(radians) * radius;
                double z = Math.sin(radians) * radius;
                double y = baseHeight;
                switch (activeMode) {
                    case DRONE -> { y += 5.0 + Math.sin(radians * 0.5) * 2.0; radius *= 0.92; x = Math.cos(radians) * radius; z = Math.sin(radians) * radius; }
                    case LOW -> y = Math.max(0.8, baseHeight * 0.35);
                    case PANORAMA -> { y += Math.sin(radians * 1.5) * 0.7; radius *= 1.25; x = Math.cos(radians) * radius; z = Math.sin(radians) * radius; }
                    default -> y += Math.sin(radians * 2.0) * getConfig().getDouble("camera.vertical-wave", 0.45);
                }
                // Gentle environment-aware framing; never changes global world time or weather.
                String biome = player.getLocation().getBlock().getBiome().name();
                if (getConfig().getBoolean("scenes.biome-aware-height", true)) {
                    if (biome.contains("OCEAN") || biome.contains("RIVER")) y += 1.5;
                    else if (biome.contains("FOREST") || biome.contains("JUNGLE")) y -= 0.4;
                }
                Location focus = anchor.clone().add(0, 1.0, 0);
                Vector offset = new Vector(x, y, z);
                RayTraceResult hit = world.rayTraceBlocks(focus, offset.clone().normalize(), offset.length(),
                        org.bukkit.FluidCollisionMode.NEVER, true);
                if (hit != null && hit.getHitPosition() != null) {
                    double safe = Math.max(1.8, hit.getHitPosition().distance(focus.toVector()) - 0.55);
                    offset.multiply(Math.min(1.0, safe / offset.length()));
                }
                Location camLoc = focus.clone().add(offset);
                Vector look = focus.toVector().subtract(camLoc.toVector());
                double horizontal = Math.sqrt(look.getX()*look.getX() + look.getZ()*look.getZ());
                camLoc.setYaw((float)Math.toDegrees(Math.atan2(-look.getX(), look.getZ())));
                camLoc.setPitch((float)-Math.toDegrees(Math.atan2(look.getY(), horizontal)));
                camera.teleport(camLoc);
                angle = (angle + s.speed / 20.0) % 360.0;
                ticks++;
                if (s.duration > 0 && ticks >= s.duration * 20) {
                    stopCinematic(player, player.getUniqueId(), false);
                    lastActivity.put(player.getUniqueId(), System.currentTimeMillis());
                    cancel();
                }
            }
        }.runTaskTimer(this, 1L, 1L);
    }

    /**
     * AUTO rotates through every camera path during one AFK session.
     * SMART selects a path from the local biome and nearby terrain without
     * changing the server's world time, weather, or other players' view.
     */
    private CameraMode effectiveMode(Player player, CameraMode selected, int ticks) {
        if (selected == CameraMode.AUTO) {
            CameraMode[] paths = { CameraMode.ORBIT, CameraMode.DRONE, CameraMode.LOW, CameraMode.PANORAMA };
            int intervalTicks = Math.max(100, getConfig().getInt("camera.auto-mode-interval-seconds", 20) * 20);
            return paths[(ticks / intervalTicks) % paths.length];
        }
        if (selected != CameraMode.SMART) return selected;
        return chooseSmartMode(player);
    }

    private CameraMode chooseSmartMode(Player player) {
        Location at = player.getLocation();
        String biome = at.getBlock().getBiome().name();
        int highest = at.getWorld().getHighestBlockYAt(at);
        int terrainRelief = highest - at.getBlockY();

        if (biome.contains("OCEAN") || biome.contains("RIVER") || biome.contains("BEACH")) {
            return CameraMode.PANORAMA;
        }
        if (biome.contains("MOUNTAIN") || biome.contains("PEAK") || biome.contains("HILL")
                || terrainRelief >= 8) {
            return CameraMode.DRONE;
        }
        if (biome.contains("FOREST") || biome.contains("JUNGLE") || biome.contains("SWAMP")
                || biome.contains("MANGROVE")) {
            return CameraMode.LOW;
        }
        return CameraMode.ORBIT;
    }

    private CameraMode selectSmartMode(Player player) {
        String biome = player.getLocation().getBlock().getBiome().name();
        int surfaceY = player.getWorld().getHighestBlockYAt(player.getLocation());
        int playerY = player.getLocation().getBlockY();
        int terrainRise = surfaceY - playerY;
        if (biome.contains("OCEAN") || biome.contains("RIVER") || biome.contains("BEACH")) return CameraMode.PANORAMA;
        if (biome.contains("MOUNTAIN") || biome.contains("PEAK") || biome.contains("HILLS") || terrainRise > 12) return CameraMode.DRONE;
        if (biome.contains("FOREST") || biome.contains("JUNGLE") || biome.contains("SWAMP")) return CameraMode.LOW;
        return CameraMode.ORBIT;
    }

    private double calculateRadius(Player player, PlayerSettings s, double angle) {
        double min = getConfig().getDouble("camera.minimum-radius", 5.0);
        double max = getConfig().getDouble("camera.maximum-radius", 50.0);
        if (!s.autoRadius) return Math.max(min, Math.min(max, s.radius));
        double minAuto = getConfig().getDouble("camera.auto-radius-min", 6.0);
        double maxAuto = getConfig().getDouble("camera.auto-radius-max", 32.0);
        double viewLimit = Math.max(minAuto, player.getViewDistance() * 8.0 - 8.0);
        return Math.max(minAuto, Math.min(maxAuto, Math.min(viewLimit, max)));
    }

    private void sendCamera(Player player, int entityId) throws Exception {
        PacketContainer packet = ProtocolLibrary.getProtocolManager().createPacket(PacketType.Play.Server.CAMERA);
        packet.getIntegers().write(0, entityId);
        ProtocolLibrary.getProtocolManager().sendServerPacket(player, packet);
    }

    private void stopCinematic(Player player, UUID id, boolean message) {
        CameraSession session = sessions.remove(id);
        if (session == null) return;
        if (session.task != null) session.task.cancel();
        if (player != null && player.isOnline()) {
            try { sendCamera(player, player.getEntityId()); }
            catch (Exception e) { getLogger().warning("Camera restore failed for " + player.getName() + ": " + e.getMessage()); }
            if (message) player.sendActionBar(Component.text("Cinematic view stopped"));
        }
        if (session.camera.isValid()) session.camera.remove();
    }

    private void activity(Player player) {
        UUID id = player.getUniqueId();
        lastActivity.put(id, System.currentTimeMillis());
        stopCinematic(player, id, true);
    }

    private boolean movedOrLooked(Location from, Location to) {
        if (to == null || from.getWorld() != to.getWorld()) return true;
        float yawDelta = Math.abs(((to.getYaw() - from.getYaw() + 540) % 360) - 180);
        return from.distanceSquared(to) > 0.000001 || yawDelta > 0.01f || Math.abs(from.getPitch()-to.getPitch()) > 0.01f;
    }

    @EventHandler public void onMove(PlayerMoveEvent e) {
        // While the client is viewing the remote camera entity, its camera position can
        // generate movement packets. Do not mistake those packets for real player activity.
        if (sessions.containsKey(e.getPlayer().getUniqueId())) return;
        if (movedOrLooked(e.getFrom(), e.getTo())) activity(e.getPlayer());
    }
    // Explicit input still lets the player leave cinematic mode while camera movement is ignored.
    @EventHandler public void onSneak(PlayerToggleSneakEvent e) { activity(e.getPlayer()); }
    @EventHandler public void onSprint(PlayerToggleSprintEvent e) { activity(e.getPlayer()); }
    @EventHandler public void onHotbarChange(PlayerItemHeldEvent e) { activity(e.getPlayer()); }
    @EventHandler public void onInteract(PlayerInteractEvent e) { activity(e.getPlayer()); }
    @EventHandler public void onDrop(PlayerDropItemEvent e) { activity(e.getPlayer()); }
    @EventHandler public void onSwap(PlayerSwapHandItemsEvent e) { activity(e.getPlayer()); }
    @EventHandler public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) activity(p);
    }
    @EventHandler public void onAttack(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p) activity(p);
        else if (e.getDamager() instanceof org.bukkit.entity.Projectile projectile
                && projectile.getShooter() instanceof Player p) activity(p);
    }
    @EventHandler public void onWorldChange(PlayerChangedWorldEvent e) { activity(e.getPlayer()); }
    @EventHandler public void onJoin(PlayerJoinEvent e) {
        Player joining = e.getPlayer();
        lastActivity.put(joining.getUniqueId(), System.currentTimeMillis());
        for (CameraSession s : sessions.values()) if (s.camera.isValid()) joining.hideEntity(this, s.camera);
    }
    @EventHandler public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        stopCinematic(e.getPlayer(), id, false);
        lastActivity.remove(id);
    }

    private void updateAfkStats() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            if (sessions.containsKey(id)) {
                long seconds = Math.max(1L, getConfig().getLong("stats-save-period-ticks", 1200L) / 20L);
                afkTotals.merge(id, seconds, Long::sum);
                rewardProgress.merge(id, seconds, Long::sum);
                long interval = getConfig().getLong("rewards.interval-seconds", 0L);
                if (interval > 0 && rewardProgress.getOrDefault(id, 0L) >= interval) {
                    rewardProgress.put(id, rewardProgress.get(id) - interval);
                    for (String command : getConfig().getStringList("rewards.commands"))
                        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command.replace("%player%", p.getName()));
                    p.sendMessage(Component.text("CinematicAFK reward milestone reached!"));
                }
            }
        }
    }

    private void openGui(Player player) {
        PlayerSettings s = settings(player);
        CinematicMenuHolder holder = new CinematicMenuHolder();
        Inventory gui = Bukkit.createInventory(holder, 54, Component.text("CinematicAFK PRO"));
        holder.inventory = gui;
        gui.setItem(10, item(s.enabled ? Material.LIME_DYE : Material.GRAY_DYE, "Personal: " + (s.enabled ? "ENABLED" : "DISABLED"), "Click to toggle your cinematic camera."));
        gui.setItem(11, item(Material.COMPASS, "Radius: " + (s.autoRadius ? "AUTO" : (int)s.radius + " blocks"), "Click to toggle AUTO / MANUAL."));
        gui.setItem(12, item(Material.SPYGLASS, "Radius value: " + (int)s.radius, "Click to cycle 5 to 50 blocks."));
        gui.setItem(13, item(Material.CLOCK, "Orbit speed: " + (int)s.speed + "°/sec", "Click to cycle rotation speed."));
        gui.setItem(14, item(Material.REPEATER, "AFK delay: " + s.afkSeconds + " sec", "Click to cycle AFK delay."));
        gui.setItem(15, item(Material.ARMOR_STAND, "Camera height: " + String.format(Locale.US,"%.1f",s.height), "Click to cycle camera height."));
        gui.setItem(16, item(Material.SUNFLOWER, "Camera path: " + s.mode, "Click to cycle ORBIT / DRONE / LOW / PANORAMA / AUTO / SMART."));
        gui.setItem(19, item(Material.CLOCK, "Cinematic view time: " + (s.duration == 0 ? "Unlimited" : s.duration + " sec"), "Left-click: increase time. Right-click: decrease time. 0 = Unlimited."));
        gui.setItem(21, item(s.irisPreference ? Material.LIME_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE,
                "Iris preference: " + (s.irisPreference ? "ON" : "OFF"), "Preference only; client shader toggle is not server-accessible."));
        gui.setItem(23, item(Material.FILLED_MAP, "Scene: " + sceneName(player), "Biome-aware framing; does not change world time/weather."));
        gui.setItem(25, item(Material.BOOK, "AFK time: " + afkTotals.getOrDefault(player.getUniqueId(),0L) + " sec", "Your accumulated cinematic AFK time."));
        if (player.hasPermission("cinematicafk.admin")) {
            boolean global = getConfig().getBoolean("enabled", true);
            gui.setItem(31, item(global ? Material.EMERALD_BLOCK : Material.REDSTONE_BLOCK,
                    "GLOBAL PLUGIN: " + (global ? "ENABLED" : "DISABLED"), "Admin: click to toggle the whole plugin."));
        }
        gui.setItem(49, item(Material.PAPER, "AFK Leaderboard", "Use /cafk top to see top AFK players."));
        player.openInventory(gui);
    }

    private String sceneName(Player p) {
        return p.getLocation().getBlock().getBiome().name().toLowerCase(Locale.ROOT).replace('_',' ');
    }

    private ItemStack item(Material material, String name, String lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(Component.text(name));
        meta.lore(List.of(Component.text(lore)));
        stack.setItemMeta(meta);
        return stack;
    }

    @EventHandler public void onInventoryClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (!(e.getView().getTopInventory().getHolder() instanceof CinematicMenuHolder)) return;
        e.setCancelled(true);
        if (e.getClickedInventory() == null || e.getClickedInventory() != e.getView().getTopInventory()) return;
        PlayerSettings s = settings(p);
        switch (e.getRawSlot()) {
            case 10 -> s.enabled = !s.enabled;
            case 11 -> s.autoRadius = !s.autoRadius;
            case 12 -> s.radius = s.radius >= 50 ? 5 : s.radius + 5;
            case 13 -> s.speed = s.speed >= 40 ? 5 : s.speed + 5;
            case 14 -> s.afkSeconds = s.afkSeconds >= 60 ? 5 : s.afkSeconds + 5;
            case 15 -> s.height = s.height >= 12 ? 1 : s.height + 1;
            case 16 -> s.mode = CameraMode.values()[(s.mode.ordinal()+1) % CameraMode.values().length];
            case 19 -> {
                int[] durationOptions = {0, 30, 60, 120, 300, 600};
                int current = 0;
                for (int i = 0; i < durationOptions.length; i++) {
                    if (durationOptions[i] == s.duration) { current = i; break; }
                }
                int next = e.isRightClick()
                        ? (current - 1 + durationOptions.length) % durationOptions.length
                        : (current + 1) % durationOptions.length;
                s.duration = durationOptions[next];
            }
            case 21 -> s.irisPreference = !s.irisPreference;
            case 31 -> {
                if (!p.hasPermission("cinematicafk.admin")) return;
                boolean enable = !getConfig().getBoolean("enabled", true);
                getConfig().set("enabled", enable); saveConfig();
                if (!enable) for (UUID id : new ArrayList<>(sessions.keySet())) stopCinematic(Bukkit.getPlayer(id), id, false);
            }
            case 49 -> { showLeaderboard(p); return; }
            default -> { return; }
        }
        saveSettings(p, s);
        openGui(p);
    }

    private void showLeaderboard(Player viewer) {
        List<Map.Entry<UUID,Long>> top = new ArrayList<>(afkTotals.entrySet());
        top.sort((a,b) -> Long.compare(b.getValue(),a.getValue()));
        viewer.sendMessage(Component.text("§6§lCinematicAFK Leaderboard"));
        int rank=1;
        for (Map.Entry<UUID,Long> entry : top.subList(0,Math.min(10,top.size()))) {
            String name = Bukkit.getOfflinePlayer(entry.getKey()).getName();
            viewer.sendMessage(Component.text("§e#" + rank++ + " §f" + (name == null ? entry.getKey().toString() : name) + " §7- §b" + entry.getValue() + "s"));
        }
        viewer.closeInventory();
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("cafk")) return false;
        if (args.length == 0) {
            if (!(sender instanceof Player p)) { sender.sendMessage("Only players can open the GUI."); return true; }
            if (!p.hasPermission("cinematicafk.use")) { p.sendMessage("No permission."); return true; }
            openGui(p); return true;
        }
        if (args[0].equalsIgnoreCase("top")) {
            if (sender instanceof Player p) showLeaderboard(p);
            else sender.sendMessage("AFK leaderboard is available in-game via /cafk top.");
            return true;
        }
        if (!sender.hasPermission("cinematicafk.admin")) { sender.sendMessage("No permission."); return true; }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "enable" -> { getConfig().set("enabled",true); saveConfig(); sender.sendMessage("CinematicAFK enabled."); }
            case "disable" -> {
                getConfig().set("enabled",false); saveConfig();
                for (UUID id : new ArrayList<>(sessions.keySet())) stopCinematic(Bukkit.getPlayer(id),id,false);
                sender.sendMessage("CinematicAFK disabled.");
            }
            case "reload" -> { reloadConfig(); loadPlayers(); sender.sendMessage("CinematicAFK reloaded."); }
            default -> sender.sendMessage("Usage: /cafk [enable|disable|reload|top]");
        }
        return true;
    }

    private static final class CinematicMenuHolder implements org.bukkit.inventory.InventoryHolder {
        private Inventory inventory;
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final class CameraSession {
        final ArmorStand camera; final long startedAt; BukkitTask task;
        CameraSession(ArmorStand camera,long startedAt){this.camera=camera;this.startedAt=startedAt;}
    }
    private static final class PlayerSettings {
        boolean enabled,autoRadius,irisPreference;
        double radius,speed,height; int afkSeconds,duration; CameraMode mode;
        PlayerSettings(boolean enabled,boolean autoRadius,double radius,double speed,int afkSeconds,
                       double height,int duration,CameraMode mode,boolean irisPreference){
            this.enabled=enabled;this.autoRadius=autoRadius;this.radius=radius;this.speed=speed;
            this.afkSeconds=afkSeconds;this.height=height;this.duration=duration;this.mode=mode;
            this.irisPreference=irisPreference;
        }
    }
}
