package me.plugin.sculk;

import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.util.Vector;

import java.util.*;

/** Катанка (телепорт) и Небеска (ходьба по воздуху). */
public final class Blades implements Listener {

    private static final double TELEPORT_DISTANCE = 15.0;
    private static final long KATANA_COOLDOWN = 12_000L;
    private static final long SKY_DURATION = 12_000L;
    private static final long SKY_COOLDOWN = 60_000L;
    private static final Material PLATFORM = Material.WHITE_CONCRETE;

    private record Walk(World world, int level, long until) {}

    private final SculkItems plugin;
    final NamespacedKey katanaKey;
    final NamespacedKey skyKey;

    private final Map<UUID, Long> katanaCd = new HashMap<>();
    private final Map<UUID, Long> skyCd = new HashMap<>();
    private final Map<UUID, Walk> walking = new HashMap<>();
    private final Map<Block, Long> platform = new HashMap<>(); // блок -> когда убрать

    Blades(SculkItems plugin) {
        this.plugin = plugin;
        katanaKey = new NamespacedKey(plugin, "katana");
        skyKey = new NamespacedKey(plugin, "sky_sword");
        registerRecipes();
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    ItemStack katana() {
        return plugin.createItem(Material.NETHERITE_SWORD, katanaKey, "Катанка",
                NamedTextColor.LIGHT_PURPLE, "ПКМ: телепорт на 15 блоков. Перезарядка 12 сек.");
    }

    ItemStack skySword() {
        return plugin.createItem(Material.NETHERITE_SWORD, skyKey, "Небеска",
                NamedTextColor.AQUA, "Прыжок: 12 сек. ходьбы по воздуху. Перезарядка 60 сек.");
    }

    private void registerRecipes() {
        ShapedRecipe katana = new ShapedRecipe(katanaKey, katana());
        katana.shape("AEA", "ESE", "ABA");
        katana.setIngredient('A', Material.GOLDEN_APPLE);
        katana.setIngredient('E', Material.ENDER_EYE);
        katana.setIngredient('S', Material.NETHERITE_SWORD);
        katana.setIngredient('B', Material.END_STONE);
        Bukkit.addRecipe(katana);

        ShapedRecipe sky = new ShapedRecipe(skyKey, skySword());
        sky.shape("FAF", "DSD", "CAC");
        sky.setIngredient('F', Material.FEATHER);
        sky.setIngredient('A', Material.GOLDEN_APPLE);
        sky.setIngredient('D', Material.DIAMOND_BLOCK);
        sky.setIngredient('S', Material.NETHERITE_SWORD);
        sky.setIngredient('C', Material.CAKE);
        Bukkit.addRecipe(sky);
    }

    // ---------- Катанка ----------

    @EventHandler
    public void onUse(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;
        if (event.getHand() != EquipmentSlot.HAND || !plugin.has(event.getItem(), katanaKey)) return;

        Player player = event.getPlayer();
        long left = katanaCd.getOrDefault(player.getUniqueId(), 0L) - System.currentTimeMillis();
        if (left > 0) {
            player.sendActionBar(Component.text(
                    "Перезарядка: " + (left + 999) / 1000 + " сек.", NamedTextColor.RED));
            return;
        }

        Location start = player.getLocation();
        Vector step = start.getDirection().normalize().multiply(0.25);
        Location probe = start.clone();
        Location target = start.clone();

        // Идём по взгляду и останавливаемся перед стеной
        for (double d = 0.25; d <= TELEPORT_DISTANCE; d += 0.25) {
            probe.add(step);
            if (!probe.getBlock().isPassable()
                    || !probe.clone().add(0, 1, 0).getBlock().isPassable()
                    || !probe.getWorld().getWorldBorder().isInside(probe)) break;
            target = probe.clone();
        }

        if (target.distanceSquared(start) < 1) return; // впереди стена, кд не тратим

        start.getWorld().spawnParticle(Particle.PORTAL, start.clone().add(0, 1, 0), 40);
        if (!player.teleport(target)) return;
        player.setFallDistance(0);
        player.getWorld().playSound(target, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1.2f);
        player.getWorld().spawnParticle(Particle.PORTAL, target.clone().add(0, 1, 0), 40);
        katanaCd.put(player.getUniqueId(), System.currentTimeMillis() + KATANA_COOLDOWN);
    }

    // ---------- Небеска (пассивная) ----------

    @EventHandler(ignoreCancelled = true)
    public void onJump(PlayerJumpEvent event) {
        Player player = event.getPlayer();
        if (!plugin.has(player.getInventory().getItemInMainHand(), skyKey)) return;

        long now = System.currentTimeMillis();
        if (skyCd.getOrDefault(player.getUniqueId(), 0L) > now) return;

        skyCd.put(player.getUniqueId(), now + SKY_COOLDOWN);
        walking.put(player.getUniqueId(), new Walk(player.getWorld(),
                event.getFrom().getBlockY(), now + SKY_DURATION));
    }

    private void tick() {
        long now = System.currentTimeMillis();

        Iterator<Map.Entry<UUID, Walk>> walkers = walking.entrySet().iterator();
        while (walkers.hasNext()) {
            Map.Entry<UUID, Walk> entry = walkers.next();
            Walk walk = entry.getValue();
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null || now >= walk.until() || !player.getWorld().equals(walk.world())) {
                walkers.remove();
                continue;
            }

            Location loc = player.getLocation();
            if (loc.getY() < walk.level() + 1) continue; // ставим только под ногами

            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    Block block = walk.world().getBlockAt(
                            loc.getBlockX() + x, walk.level(), loc.getBlockZ() + z);
                    if (block.getType().isAir()) {
                        block.setType(PLATFORM, false);
                        platform.put(block, Math.min(now + 1000, walk.until()));
                    } else if (platform.containsKey(block)) {
                        platform.put(block, Math.min(now + 1000, walk.until()));
                    }
                }
            }
            player.sendActionBar(Component.text("Небесный шаг: "
                    + (walk.until() - now + 999) / 1000 + " сек.", NamedTextColor.AQUA));
        }

        Iterator<Map.Entry<Block, Long>> blocks = platform.entrySet().iterator();
        while (blocks.hasNext()) {
            Map.Entry<Block, Long> entry = blocks.next();
            if (now < entry.getValue()) continue;
            clear(entry.getKey());
            blocks.remove();
        }
    }

    private void clear(Block block) {
        if (block.getType() == PLATFORM) block.setType(Material.AIR, false);
    }

    void removeAll() {
        platform.keySet().forEach(this::clear);
        platform.clear();
    }

    // Временные блоки нельзя забрать или сдвинуть

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (platform.containsKey(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(platform::containsKey);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(platform::containsKey);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonPush(BlockPistonExtendEvent event) {
        if (event.getBlocks().stream().anyMatch(platform::containsKey)) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonPull(BlockPistonRetractEvent event) {
        if (event.getBlocks().stream().anyMatch(platform::containsKey)) event.setCancelled(true);
    }
}
