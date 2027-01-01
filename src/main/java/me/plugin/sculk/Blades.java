package me.plugin.sculk;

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
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.attribute.Attribute;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.util.Vector;

import java.util.*;

/** Катанка (телепорт) и Небеска (ходьба по воздуху). */
public final class Blades implements Listener {

    private static final double TELEPORT_DISTANCE = 15.0;
    private static final long KATANA_COOLDOWN = 12_000L;
    private static final long SKY_DURATION = 10_000L;
    private static final long SKY_COOLDOWN = 50_000L;
    private static final Material PLATFORM = Material.SNOW_BLOCK;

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
        ItemStack item = plugin.createItem(Material.DIAMOND_SWORD, skyKey, "Небесный Меч",
                NamedTextColor.WHITE, "");
        ItemMeta meta = item.getItemMeta();
        meta.lore(List.of(
                line("ПКМ: Способность «Облачная походка»", NamedTextColor.GREEN),
                line("Создаёт под ногами снег для ходьбы по воздуху", NamedTextColor.GRAY),
                line("Длительность: 10 сек", NamedTextColor.YELLOW),
                line("Перезарядка: 50 сек", NamedTextColor.YELLOW),
                line("Пассивная способность «Перо»", NamedTextColor.RED),
                line("Нет урона от падения, если меч в основной руке", NamedTextColor.GRAY)));

        // Скорость передвижения +15% (урон 10 задаётся в createItem)
        modifier(meta, Attribute.MOVEMENT_SPEED, "sky_speed", 0.15,
                AttributeModifier.Operation.ADD_SCALAR);
        item.setItemMeta(meta);
        return item;
    }

    private Component line(String text, NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    private void modifier(ItemMeta meta, Attribute attribute, String name, double amount,
                          AttributeModifier.Operation operation) {
        meta.addAttributeModifier(attribute, new AttributeModifier(
                new NamespacedKey(plugin, name), amount, operation, EquipmentSlotGroup.MAINHAND));
    }

    // Пассивная способность «Перо»
    @EventHandler(ignoreCancelled = true)
    public void onFall(EntityDamageEvent event) {
        if (event.getCause() == EntityDamageEvent.DamageCause.FALL
                && event.getEntity() instanceof Player player
                && plugin.has(player.getInventory().getItemInMainHand(), skyKey)) {
            event.setCancelled(true);
        }
    }

    private void registerRecipes() {
        ShapedRecipe katana = new ShapedRecipe(katanaKey, katana());
        katana.shape("ENE", "YSY", "ACA");
        katana.setIngredient('E', Material.END_STONE);
        katana.setIngredient('N', Material.NETHERITE_SCRAP);
        katana.setIngredient('Y', Material.ENDER_EYE);
        katana.setIngredient('S', Material.NETHERITE_SWORD);
        katana.setIngredient('A', Material.ENCHANTED_GOLDEN_APPLE);
        katana.setIngredient('C', new RecipeChoice.MaterialChoice(
                Material.POPPED_CHORUS_FRUIT, Material.CHORUS_FRUIT));
        Bukkit.addRecipe(katana);

        ShapedRecipe sky = new ShapedRecipe(skyKey, skySword());
        sky.shape("FAF", "DSD", "CAC");
        sky.setIngredient('F', Material.FEATHER);
        sky.setIngredient('A', Material.ENCHANTED_GOLDEN_APPLE);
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
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (plugin.has(event.getItem(), skyKey)) {
            activateSky(event.getPlayer());
            return;
        }
        if (!plugin.has(event.getItem(), katanaKey)) return;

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

    private void activateSky(Player player) {
        long now = System.currentTimeMillis();
        long left = skyCd.getOrDefault(player.getUniqueId(), 0L) - now;
        if (left > 0) {
            if (!walking.containsKey(player.getUniqueId())) {
                player.sendActionBar(Component.text(
                        "Перезарядка: " + (left + 999) / 1000 + " сек.", NamedTextColor.RED));
            }
            return;
        }
        skyCd.put(player.getUniqueId(), now + SKY_COOLDOWN);
        walking.put(player.getUniqueId(), new Walk(player.getWorld(),
                player.getLocation().getBlockY() - 1, now + SKY_DURATION));
    }

    private void tick() {
        long now = System.currentTimeMillis();

        Iterator<Map.Entry<UUID, Walk>> walkers = walking.entrySet().iterator();
        while (walkers.hasNext()) {
            Map.Entry<UUID, Walk> entry = walkers.next();
            Walk walk = entry.getValue();
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null || player.isDead() || now >= walk.until()
                    || !player.getWorld().equals(walk.world())) {
                walkers.remove();
                continue;
            }

            player.sendActionBar(Component.text("Небесный шаг: "
                    + (walk.until() - now + 999) / 1000 + " сек.", NamedTextColor.AQUA));

            Location loc = player.getLocation();
            int level = walk.level();
            Block below = loc.clone().subtract(0, 0.1, 0).getBlock();

            if (loc.getY() >= level + 2) {
                level++;                  // прыгнул выше - пол поднимается
            } else if (loc.getY() < level && below.getType().isSolid()
                    && !platform.containsKey(below)) {
                level = loc.getBlockY() - 1;  // спустился на землю - пол ниже
            }
            if (level != walk.level()) {
                entry.setValue(new Walk(walk.world(), level, walk.until()));
            }

            if (loc.getY() < level + 1) continue; // ставим только под ногами

            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    Block block = walk.world().getBlockAt(
                            loc.getBlockX() + x, level, loc.getBlockZ() + z);
                    if (block.getType().isAir()) {
                        block.setType(PLATFORM, false);
                        platform.put(block, walk.until()); // дорожка до конца способности
                    }
                }
            }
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
