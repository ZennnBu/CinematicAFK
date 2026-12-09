package com.aimvortex.cinematicafk;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.events.PacketContainer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import net.kyori.adventure.text.Component;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class CinematicAFKPlugin extends JavaPlugin implements Listener {
    private final Map<UUID, Long> lastActivity = new HashMap<>();
    private final Map<UUID, CameraSession> sessions = new HashMap<>();
    private final Map<UUID, PlayerSettings> playerSettings = new HashMap<>();
    private YamlConfiguration playersData;
    private File playersFile;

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

        for (Player player : Bukkit.getOnlinePlayers()) {
            lastActivity.put(player.getUniqueId(), System.currentTimeMillis());
        }

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!getConfig().getBoolean("enabled", true)) return;
                long now = System.currentTimeMillis();
                for (Player player : Bukkit.getOnlinePlayers()) {
                    PlayerSettings settings = settings(player);
                    if (!settings.enabled || sessions.containsKey(player.getUniqueId())) continue;
                    int afkSeconds = Math.max(
                            getConfig().getInt("afk.minimum-seconds", 3),
                            Math.min(getConfig().getInt("afk.maximum-seconds", 300), settings.afkSeconds)
                    );
                    long last = lastActivity.getOrDefault(player.getUniqueId(), now);
                    if (now - last >= afkSeconds * 1000L) startCinematic(player, settings);
                }
            }
        }.runTaskTimer(this, 20L, 5L);

        getLogger().info("CinematicAFK enabled for Paper 1.21.1.");
    }

    @Override
    public void onDisable() {
        for (UUID uuid : new ArrayList<>(sessions.keySet())) {
            stopCinematic(Bukkit.getPlayer(uuid), uuid, false);
        }
        savePlayers();
    }

    private void loadPlayers() {
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        if (!playersFile.exists()) {
            try {
                playersFile.createNewFile();
            } catch (IOException exception) {
                getLogger().severe("Could not create players.yml: " + exception.getMessage());
            }
        }
        playersData = YamlConfiguration.loadConfiguration(playersFile);
        playerSettings.clear();
    }

    private void savePlayers() {
        if (playersData == null || playersFile == null) return;
        try {
            playersData.save(playersFile);
        } catch (IOException exception) {
            getLogger().severe("Could not save players.yml: " + exception.getMessage());
        }
    }

    private PlayerSettings settings(Player player) {
        return playerSettings.computeIfAbsent(player.getUniqueId(), uuid -> {
            String path = "players." + uuid + ".";
            return new PlayerSettings(
                    playersData.getBoolean(path + "enabled", true),
                    playersData.getBoolean(path + "auto-radius", getConfig().getBoolean("camera.auto-radius", true)),
                    playersData.getDouble(path + "radius", getConfig().getDouble("camera.default-radius", 12.0)),
                    playersData.getDouble(path + "degrees-per-second", getConfig().getDouble("camera.degrees-per-second", 15.0)),
                    playersData.getInt(path + "afk-seconds", getConfig().getInt("afk.default-seconds", 10)),
                    playersData.getBoolean(path + "iris-preference", false)
            );
        });
    }

    private void saveSettings(Player player, PlayerSettings settings) {
        playerSettings.put(player.getUniqueId(), settings);
        String path = "players." + player.getUniqueId() + ".";
        playersData.set(path + "enabled", settings.enabled);
        playersData.set(path + "auto-radius", settings.autoRadius);
        playersData.set(path + "radius", settings.radius);
        playersData.set(path + "degrees-per-second", settings.degreesPerSecond);
        playersData.set(path + "afk-seconds", settings.afkSeconds);
        playersData.set(path + "iris-preference", settings.irisPreference);
        savePlayers();
    }

    private void startCinematic(Player player, PlayerSettings settings) {
        if (!getConfig().getBoolean("enabled", true) || !player.isOnline()) return;
        if (player.getGameMode() == GameMode.SPECTATOR || player.isInsideVehicle()) return;

        World world = player.getWorld();
        ArmorStand camera = world.spawn(player.getLocation(), ArmorStand.class, stand -> {
            stand.setInvisible(true);
            stand.setMarker(true);
            stand.setGravity(false);
            stand.setInvulnerable(true);
            stand.setSilent(true);
            stand.setCollidable(false);
            stand.setBasePlate(false);
            stand.setArms(false);
            stand.setPersistent(false);
        });

        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (!viewer.getUniqueId().equals(player.getUniqueId())) viewer.hideEntity(this, camera);
        }

        CameraSession session = new CameraSession(camera);
        sessions.put(player.getUniqueId(), session);
        try {
            sendCamera(player, camera.getEntityId());
        } catch (Exception exception) {
            getLogger().warning("Could not start camera for " + player.getName() + ": " + exception.getMessage());
            stopCinematic(player, player.getUniqueId(), true);
            return;
        }

        player.sendActionBar(Component.text("Cinematic AFK • Move or look to exit"));
        session.task = new BukkitRunnable() {
            private double angle;

            @Override
            public void run() {
                if (!player.isOnline() || !camera.isValid() || !player.getWorld().equals(world)) {
                    stopCinematic(player, player.getUniqueId(), false);
                    cancel();
                    return;
                }

                double radius = calculateRadius(player, settings);
                double radians = Math.toRadians(angle);
                Location center = player.getLocation().clone().add(0.0, 1.15, 0.0);
                double wave = Math.sin(radians * 2.0) * getConfig().getDouble("camera.vertical-wave", 0.45);
                Vector offset = new Vector(Math.cos(radians) * radius, 1.15 + wave, Math.sin(radians) * radius);
                Vector direction = offset.clone().normalize();

                RayTraceResult hit = world.rayTraceBlocks(
                        center, direction, offset.length(),
                        org.bukkit.FluidCollisionMode.NEVER, true
                );
                if (hit != null && hit.getHitPosition() != null) {
                    double safeDistance = Math.max(2.0, hit.getHitPosition().distance(center.toVector()) - 0.65);
                    offset.multiply(Math.min(1.0, safeDistance / offset.length()));
                }

                Location cameraLocation = center.clone().add(offset);
                Vector look = center.toVector().subtract(cameraLocation.toVector());
                double horizontal = Math.sqrt(look.getX() * look.getX() + look.getZ() * look.getZ());
                cameraLocation.setYaw((float) Math.toDegrees(Math.atan2(-look.getX(), look.getZ())));
                cameraLocation.setPitch((float) -Math.toDegrees(Math.atan2(look.getY(), horizontal)));
                camera.teleport(cameraLocation);
                angle = (angle + settings.degreesPerSecond / 20.0) % 360.0;
            }
        }.runTaskTimer(this, 1L, 1L);
    }

    private double calculateRadius(Player player, PlayerSettings settings) {
        double min = getConfig().getDouble("camera.minimum-radius", 5.0);
        double max = getConfig().getDouble("camera.maximum-radius", 30.0);
        if (!settings.autoRadius) return Math.max(min, Math.min(max, settings.radius));
        double configuredMax = getConfig().getDouble("camera.auto-radius-max", 24.0);
        double configuredMin = getConfig().getDouble("camera.auto-radius-min", 6.0);
        double sentViewLimit = Math.max(configuredMin, player.getViewDistance() * 8.0 - 8.0);
        return Math.max(configuredMin, Math.min(configuredMax, sentViewLimit));
    }

    private void sendCamera(Player player, int entityId) throws Exception {
        PacketContainer packet = ProtocolLibrary.getProtocolManager().createPacket(PacketType.Play.Server.CAMERA);
        packet.getIntegers().write(0, entityId);
        ProtocolLibrary.getProtocolManager().sendServerPacket(player, packet);
    }

    private void stopCinematic(Player player, UUID uuid, boolean showMessage) {
        CameraSession session = sessions.remove(uuid);
        if (session == null) return;
        if (session.task != null) session.task.cancel();
        if (player != null && player.isOnline()) {
            try {
                sendCamera(player, player.getEntityId());
            } catch (Exception exception) {
                getLogger().warning("Could not restore camera for " + player.getName() + ": " + exception.getMessage());
            }
            if (showMessage) player.sendActionBar(Component.text("Cinematic view stopped"));
        }
        if (session.camera != null && session.camera.isValid()) session.camera.remove();
    }

    private void activity(Player player) {
        lastActivity.put(player.getUniqueId(), System.currentTimeMillis());
        stopCinematic(player, player.getUniqueId(), true);
    }

    private boolean movedOrLooked(Location from, Location to) {
        if (to == null) return false;
        return from.getWorld() != to.getWorld()
                || from.distanceSquared(to) > 0.000001
                || Math.abs(from.getYaw() - to.getYaw()) > 0.01f
                || Math.abs(from.getPitch() - to.getPitch()) > 0.01f;
    }

    @EventHandler
    public void onMove(PlayerMoveEvent event) {
        if (movedOrLooked(event.getFrom(), event.getTo())) activity(event.getPlayer());
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        activity(event.getPlayer());
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        activity(event.getPlayer());
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent event) {
        activity(event.getPlayer());
    }

    @EventHandler
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) activity(player);
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        activity(event.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player joining = event.getPlayer();
        lastActivity.put(joining.getUniqueId(), System.currentTimeMillis());
        for (CameraSession session : sessions.values()) {
            if (session.camera != null && session.camera.isValid()) joining.hideEntity(this, session.camera);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        stopCinematic(event.getPlayer(), uuid, false);
        lastActivity.remove(uuid);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!event.getView().getTitle().equals(getConfig().getString("gui.title", "CinematicAFK"))) return;
        event.setCancelled(true);
        if (event.getClickedInventory() == null || event.getClickedInventory() != event.getView().getTopInventory()) return;

        PlayerSettings s = settings(player);
        switch (event.getRawSlot()) {
            case 10 -> s.enabled = !s.enabled;
            case 12 -> s.autoRadius = !s.autoRadius;
            case 13 -> s.radius = s.radius >= 30.0 ? 5.0 : Math.min(30.0, s.radius + 5.0);
            case 14 -> s.degreesPerSecond = s.degreesPerSecond >= 30.0 ? 5.0 : s.degreesPerSecond + 5.0;
            case 16 -> s.afkSeconds = s.afkSeconds >= 30 ? 5 : s.afkSeconds + 5;
            case 22 -> s.irisPreference = !s.irisPreference;
            case 31 -> {
                if (!player.hasPermission("cinematicafk.admin")) return;
                boolean nowEnabled = !getConfig().getBoolean("enabled", true);
                getConfig().set("enabled", nowEnabled);
                saveConfig();
                if (!nowEnabled) {
                    for (UUID uuid : new ArrayList<>(sessions.keySet())) {
                        stopCinematic(Bukkit.getPlayer(uuid), uuid, false);
                    }
                }
            }
            default -> { return; }
        }
        saveSettings(player, s);
        openGui(player);
    }

    private void openGui(Player player) {
        PlayerSettings s = settings(player);
        Inventory gui = Bukkit.createInventory(null, 36, Component.text(getConfig().getString("gui.title", "CinematicAFK")));
        gui.setItem(10, item(s.enabled ? Material.LIME_DYE : Material.GRAY_DYE,
                "Personal Cinematic: " + (s.enabled ? "ENABLED" : "DISABLED"), "Toggle your own cinematic AFK camera."));
        gui.setItem(12, item(Material.COMPASS, "Radius Mode: " + (s.autoRadius ? "AUTO" : "MANUAL"),
                "Click to switch automatic/manual radius."));
        gui.setItem(13, item(Material.SPYGLASS, "Manual Radius: " + String.format("%.0f", s.radius) + " blocks",
                "Click to cycle 5, 10, 15, 20, 25, 30."));
        gui.setItem(14, item(Material.CLOCK, "Orbit Speed: " + String.format("%.0f", s.degreesPerSecond) + "°/sec",
                "Click to cycle camera rotation speed."));
        gui.setItem(16, item(Material.REPEATER, "AFK Delay: " + s.afkSeconds + " seconds",
                "Click to change your AFK delay."));
        gui.setItem(22, item(s.irisPreference ? Material.LIME_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE,
                "Iris Preference: " + (s.irisPreference ? "ON" : "OFF"),
                "Preference only: a server plugin cannot toggle client shaders."));
        if (player.hasPermission("cinematicafk.admin")) {
            boolean enabled = getConfig().getBoolean("enabled", true);
            gui.setItem(31, item(enabled ? Material.EMERALD_BLOCK : Material.REDSTONE_BLOCK,
                    "GLOBAL PLUGIN: " + (enabled ? "ENABLED" : "DISABLED"), "Admin only. Toggle CinematicAFK server-wide."));
        }
        player.openInventory(gui);
    }

    private ItemStack item(Material material, String name, String loreLine) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(Component.text(name));
        meta.lore(List.of(Component.text(loreLine)));
        stack.setItemMeta(meta);
        return stack;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("cafk")) return false;
        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("Only players can open the settings GUI.");
                return true;
            }
            if (!player.hasPermission("cinematicafk.use")) {
                player.sendMessage("You do not have permission to use CinematicAFK.");
                return true;
            }
            openGui(player);
            return true;
        }
        if (!sender.hasPermission("cinematicafk.admin")) {
            sender.sendMessage("You do not have permission to manage CinematicAFK.");
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "enable" -> {
                getConfig().set("enabled", true);
                saveConfig();
                sender.sendMessage("CinematicAFK enabled.");
            }
            case "disable" -> {
                getConfig().set("enabled", false);
                saveConfig();
                for (UUID uuid : new ArrayList<>(sessions.keySet())) stopCinematic(Bukkit.getPlayer(uuid), uuid, false);
                sender.sendMessage("CinematicAFK disabled.");
            }
            case "reload" -> {
                reloadConfig();
                loadPlayers();
                sender.sendMessage("CinematicAFK configuration reloaded.");
            }
            default -> sender.sendMessage("Usage: /cafk [enable|disable|reload]");
        }
        return true;
    }

    private static final class CameraSession {
        private final ArmorStand camera;
        private BukkitTask task;
        private CameraSession(ArmorStand camera) { this.camera = camera; }
    }

    private static final class PlayerSettings {
        private boolean enabled;
        private boolean autoRadius;
        private double radius;
        private double degreesPerSecond;
        private int afkSeconds;
        private boolean irisPreference;

        private PlayerSettings(boolean enabled, boolean autoRadius, double radius,
                               double degreesPerSecond, int afkSeconds, boolean irisPreference) {
            this.enabled = enabled;
            this.autoRadius = autoRadius;
            this.radius = radius;
            this.degreesPerSecond = degreesPerSecond;
            this.afkSeconds = afkSeconds;
            this.irisPreference = irisPreference;
        }
    }
}
