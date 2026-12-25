package pl.firestar.ustawki;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class Ustawki extends JavaPlugin implements Listener {

    private final Map<UUID, Location> pos1 = new HashMap<>();
    private final Map<UUID, Location> pos2 = new HashMap<>();
    private final Set<UUID> inside = new HashSet<>();
    private NamespacedKey wandKey;
    private BossBar bar;
    private int left;
    private boolean searching;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        wandKey = new NamespacedKey(this, "wand");
        left = duration();
        bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 20L, 20L);
        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new UstawkiExpansion(this).register();
        }
    }

    @Override
    public void onDisable() {
        for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
    }

    int timeLeft() { return left; }
    int playersInside() { return inside.size(); }
    boolean isSearching() { return searching; }
    private int duration() { return Math.max(5, getConfig().getInt("czas", 30)); }

    private static Component color(String s) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(s);
    }

    private Component text(String key) {
        return color(getConfig().getString("teksty." + key, "").replace("%czas%", String.valueOf(left)));
    }

    private boolean inRegion(Player p) {
        ConfigurationSection all = getConfig().getConfigurationSection("regiony");
        if (all == null || p.isDead() || p.getGameMode() == GameMode.SPECTATOR) return false;
        Location l = p.getLocation();
        int extra = getConfig().getInt("wysokosc-dodatkowa", 4);
        for (String name : all.getKeys(false)) {
            ConfigurationSection r = all.getConfigurationSection(name);
            if (r == null || !l.getWorld().getName().equals(r.getString("swiat"))) continue;
            if (l.getBlockX() >= r.getInt("minX") && l.getBlockX() <= r.getInt("maxX")
                    && l.getBlockY() >= r.getInt("minY") && l.getBlockY() <= r.getInt("maxY") + extra
                    && l.getBlockZ() >= r.getInt("minZ") && l.getBlockZ() <= r.getInt("maxZ")) return true;
        }
        return false;
    }

    private List<Player> refresh() {
        List<Player> list = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (inRegion(p)) {
                list.add(p);
                if (inside.add(p.getUniqueId())) {
                    p.showBossBar(bar);
                    for (String line : getConfig().getStringList("teksty.wejscie")) p.sendMessage(color(line));
                }
            } else if (inside.remove(p.getUniqueId())) {
                p.hideBossBar(bar);
                p.clearTitle();
            }
        }
        return list;
    }

    private void tick() {
        List<Player> players = refresh();
        bar.name(text("bossbar"));
        bar.progress(Math.max(0f, Math.min(1f, left / (float) duration())));
        Title.Times times = Title.Times.times(Duration.ZERO, Duration.ofMillis(1500), Duration.ofMillis(200));
        for (Player p : players) {
            p.showTitle(Title.title(text("title"), text("subtitle"), times));
            if (left <= 5) p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1f);
        }
        if (--left > 0) return;
        left = duration();
        start();
    }

    private void start() {
        if (searching) return;
        List<Player> players = refresh();
        if (players.isEmpty()) return;
        if (players.size() < getConfig().getInt("min-graczy", 1)) {
            players.forEach(p -> p.sendMessage(text("za-malo")));
            return;
        }
        World world = Bukkit.getWorld(getConfig().getString("swiat", "world"));
        if (world == null) {
            getLogger().warning("Swiat z config.yml nie istnieje lub nie jest zaladowany!");
            return;
        }
        searching = true;
        search(world, 0);
    }

    /** Losuje jedno miejsce dla calej grupy; chunk laduje sie asynchronicznie. */
    private void search(World world, int attempt) {
        if (attempt >= 30) {
            searching = false;
            refresh().forEach(p -> p.sendMessage(text("brak-miejsca")));
            return;
        }
        int radius = Math.max(1, getConfig().getInt("promien", 2000));
        int x = getConfig().getInt("srodek-x") + ThreadLocalRandom.current().nextInt(-radius, radius + 1);
        int z = getConfig().getInt("srodek-z") + ThreadLocalRandom.current().nextInt(-radius, radius + 1);
        world.getChunkAtAsync(x >> 4, z >> 4).whenComplete((chunk, error) ->
                getServer().getScheduler().runTask(this, () -> {
                    if (error != null) { search(world, attempt + 1); return; }
                    Block ground = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING);
                    Location target = ground.getLocation().add(0.5, 1, 0.5);
                    if (!safe(ground) || !world.getWorldBorder().isInside(target)) {
                        search(world, attempt + 1);
                        return;
                    }
                    List<Player> players = refresh();
                    searching = false;
                    if (players.size() < getConfig().getInt("min-graczy", 1)) return;
                    for (Player p : players) {
                        p.teleportAsync(target).thenAccept(ok -> {
                            if (ok) p.sendMessage(text("teleport"));
                        });
                    }
                }));
    }

    private boolean safe(Block ground) {
        Material m = ground.getType();
        return m.isSolid() && !Tag.LEAVES.isTagged(m)
                && m != Material.MAGMA_BLOCK && m != Material.CACTUS && m != Material.BEDROCK
                && ground.getRelative(0, 1, 0).isPassable() && !ground.getRelative(0, 1, 0).isLiquid()
                && ground.getRelative(0, 2, 0).isPassable();
    }

    private boolean isWand(ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(wandKey, PersistentDataType.BYTE);
    }

    @EventHandler
    public void onSelect(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !isWand(e.getItem())) return;
        Player p = e.getPlayer();
        Block b = e.getClickedBlock();
        if (b == null || !p.hasPermission("ustawki.admin")) return;
        if (e.getAction() == Action.LEFT_CLICK_BLOCK) {
            pos1.put(p.getUniqueId(), b.getLocation());
            p.sendMessage(color("&aPunkt 1: &f" + b.getX() + " " + b.getY() + " " + b.getZ()));
        } else if (e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            pos2.put(p.getUniqueId(), b.getLocation());
            p.sendMessage(color("&aPunkt 2: &f" + b.getX() + " " + b.getY() + " " + b.getZ()));
        }
        e.setCancelled(true);
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        if (isWand(e.getPlayer().getInventory().getItemInMainHand())) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        inside.remove(e.getPlayer().getUniqueId());
        e.getPlayer().hideBossBar(bar);
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String sub = a.length > 0 ? a[0].toLowerCase(Locale.ROOT) : "";
        String arg = a.length > 1 ? a[1] : null;
        switch (sub) {
            case "siekiera" -> {
                if (!(s instanceof Player p)) return msg(s, "&cTylko w grze.");
                ItemStack axe = new ItemStack(Material.GOLDEN_AXE);
                ItemMeta meta = axe.getItemMeta();
                meta.displayName(color("&6&lSiekierka ustawek"));
                meta.lore(List.of(color("&7LPM: punkt 1"), color("&7PPM: punkt 2")));
                meta.getPersistentDataContainer().set(wandKey, PersistentDataType.BYTE, (byte) 1);
                axe.setItemMeta(meta);
                p.getInventory().addItem(axe);
                return msg(s, "&aDostałeś siekierkę.");
            }
            case "stworz" -> {
                if (!(s instanceof Player p)) return msg(s, "&cTylko w grze.");
                if (arg == null || !arg.matches("[A-Za-z0-9_-]+")) return msg(s, "&cPodaj nazwę (litery i cyfry).");
                Location l1 = pos1.get(p.getUniqueId());
                Location l2 = pos2.get(p.getUniqueId());
                if (l1 == null || l2 == null || !l1.getWorld().equals(l2.getWorld()))
                    return msg(s, "&cZaznacz 2 punkty w tym samym świecie.");
                String path = "regiony." + arg + ".";
                getConfig().set(path + "swiat", l1.getWorld().getName());
                getConfig().set(path + "minX", Math.min(l1.getBlockX(), l2.getBlockX()));
                getConfig().set(path + "minY", Math.min(l1.getBlockY(), l2.getBlockY()));
                getConfig().set(path + "minZ", Math.min(l1.getBlockZ(), l2.getBlockZ()));
                getConfig().set(path + "maxX", Math.max(l1.getBlockX(), l2.getBlockX()));
                getConfig().set(path + "maxY", Math.max(l1.getBlockY(), l2.getBlockY()));
                getConfig().set(path + "maxZ", Math.max(l1.getBlockZ(), l2.getBlockZ()));
                saveConfig();
                return msg(s, "&aZapisano region &f" + arg);
            }
            case "usun" -> {
                if (arg == null || !getConfig().isConfigurationSection("regiony." + arg))
                    return msg(s, "&cNie ma takiego regionu.");
                getConfig().set("regiony." + arg, null);
                saveConfig();
                return msg(s, "&aUsunięto.");
            }
            case "lista" -> {
                ConfigurationSection r = getConfig().getConfigurationSection("regiony");
                return msg(s, "&7Regiony: &f" + (r == null ? "brak" : String.join(", ", r.getKeys(false))));
            }
            case "swiat" -> {
                if (arg == null || Bukkit.getWorld(arg) == null) return msg(s, "&cNie ma takiego świata.");
                getConfig().set("swiat", arg);
                saveConfig();
                return msg(s, "&aŚwiat ustawek: &f" + arg);
            }
            case "promien", "czas" -> {
                int v;
                try { v = Integer.parseInt(String.valueOf(arg)); }
                catch (NumberFormatException ex) { return msg(s, "&cPodaj liczbę."); }
                if (v < 5) return msg(s, "&cMinimum to 5.");
                getConfig().set(sub, v);
                saveConfig();
                if (sub.equals("czas")) left = v;
                return msg(s, "&aZapisano.");
            }
            case "start" -> {
                left = 5;
                return msg(s, "&aTeleport za 5 sekund.");
            }
            case "reload" -> {
                reloadConfig();
                left = duration();
                return msg(s, "&aPrzeładowano.");
            }
            default -> {
                return msg(s, "&e/ustawkiadmin siekiera | stworz <nazwa> | usun <nazwa> | lista | swiat <świat> | promien <n> | czas <s> | start | reload");
            }
        }
    }

    private boolean msg(CommandSender s, String text) {
        s.sendMessage(color(text));
        return true;
    }
}
