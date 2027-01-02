package me.plugin.sculk;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.RayTraceResult;

import java.util.*;

/** Зеркало Иллюзора: копирует последнюю легендарку другого игрока. */
public final class Mirror implements Listener {

    private static final long COOLDOWN = 60_000L;

    private final SculkItems plugin;
    final NamespacedKey mirrorKey;
    private final NamespacedKey copyKey; // кому принадлежит копия
    private final Map<UUID, ItemStack> last = new HashMap<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();

    Mirror(SculkItems plugin) {
        this.plugin = plugin;
        mirrorKey = new NamespacedKey(plugin, "illusion_mirror");
        copyKey = new NamespacedKey(plugin, "mirror_copy");
        registerRecipe();
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 10L, 10L);
    }

    private void registerRecipe() {
        ShapedRecipe recipe = new ShapedRecipe(mirrorKey, item());
        recipe.shape("ARA", "BGB", "ARA");
        recipe.setIngredient('A', Material.ENCHANTED_GOLDEN_APPLE);
        recipe.setIngredient('R', Material.BLAZE_ROD);
        recipe.setIngredient('B', new RecipeChoice.MaterialChoice(
                Material.BLUE_WOOL, Material.BLUE_CONCRETE, Material.LAPIS_BLOCK));
        recipe.setIngredient('G', new RecipeChoice.MaterialChoice(
                Material.BLUE_STAINED_GLASS_PANE, Material.LIGHT_BLUE_STAINED_GLASS_PANE));
        Bukkit.addRecipe(recipe);
    }

    ItemStack item() {
        ItemStack item = plugin.createItem(Material.PAPER, mirrorKey, "Зеркало Иллюзора",
                NamedTextColor.AQUA, "");
        ItemMeta meta = item.getItemMeta();
        meta.setMaxStackSize(1);
        meta.setItemModel(null); // обычный вид бумаги
        List<Component> lore = new ArrayList<>();
        for (String line : List.of("ПКМ по игроку: способность «Двойник»",
                "Копирует его последнюю легендарку",
                "Зеркало превращается в неё навсегда,",
                "пока вы его не выбросите",
                "Перезарядка 60 сек")) {
            lore.add(Component.text(line, NamedTextColor.GRAY)
                    .decoration(TextDecoration.ITALIC, false));
        }
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isCopy(ItemStack item) {
        return item != null && item.hasItemMeta() && item.getItemMeta()
                .getPersistentDataContainer().has(copyKey, PersistentDataType.STRING);
    }

    private void say(Player player, String text, NamedTextColor color) {
        player.sendActionBar(Component.text(text, color));
    }

    @EventHandler
    public void onUse(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;
        if (event.getHand() != EquipmentSlot.HAND
                || !plugin.has(event.getItem(), mirrorKey)) return;

        Player player = event.getPlayer();
        long now = System.currentTimeMillis();
        long left = cooldowns.getOrDefault(player.getUniqueId(), 0L) - now;
        if (left > 0) {
            say(player, "Перезарядка: " + (left + 999) / 1000 + " сек.", NamedTextColor.RED);
            return;
        }

        Player target = aimed(player);
        if (target == null) {
            say(player, "Наведитесь на игрока", NamedTextColor.RED);
            return;
        }
        ItemStack original = last.get(target.getUniqueId());
        if (original == null) {
            say(player, "У игрока не было легендарки", NamedTextColor.RED);
            return;
        }

        ItemStack copy = original.clone();
        ItemMeta meta = copy.getItemMeta();
        meta.getPersistentDataContainer().set(copyKey, PersistentDataType.STRING,
                player.getUniqueId().toString());
        copy.setItemMeta(meta);

        player.getInventory().setItemInMainHand(copy); // зеркало превращается в легендарку
        cooldowns.put(player.getUniqueId(), now + COOLDOWN);
        player.playSound(player.getLocation(), Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 1f, 1f);
        for (Player at : List.of(target, player)) {
            at.getWorld().spawnParticle(Particle.WITCH, at.getLocation().add(0, 1, 0), 60,
                    0.5, 0.8, 0.5, 0.05);
        }
    }

    private Player aimed(Player player) {
        Location eye = player.getEyeLocation();
        RayTraceResult hit = player.getWorld().rayTraceEntities(eye, eye.getDirection(), 15, 0.5,
                e -> e instanceof Player && !e.equals(player));
        return hit != null && hit.getHitEntity() instanceof Player target ? target : null;
    }

    private void tick() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            ItemStack hand = player.getInventory().getItemInMainHand();
            if (plugin.isLegendary(hand) && !isCopy(hand)) {
                last.put(player.getUniqueId(), hand.clone());
            }

            // Пока в руке зеркало, показываем, что можно скопировать
            if (plugin.has(hand, mirrorKey)) {
                Player target = aimed(player);
                ItemStack seen = target == null ? null : last.get(target.getUniqueId());
                if (seen != null) {
                    player.sendActionBar(seen.getItemMeta().displayName());
                }
            }

            // Чужая копия превращается обратно в зеркало
            ItemStack[] contents = player.getInventory().getContents();
            for (int i = 0; i < contents.length; i++) {
                if (!isCopy(contents[i])) continue;
                String owner = contents[i].getItemMeta().getPersistentDataContainer()
                        .get(copyKey, PersistentDataType.STRING);
                if (!player.getUniqueId().toString().equals(owner)) {
                    player.getInventory().setItem(i, item());
                }
            }
        }
    }

    // Выбросили или умерли - копия пропадает, остаётся само зеркало
    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (isCopy(event.getItemDrop().getItemStack())) {
            event.getItemDrop().setItemStack(item());
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        event.getDrops().replaceAll(drop -> isCopy(drop) ? item() : drop);
    }

    // Копию нельзя пустить в крафт или положить в рамку
    @EventHandler
    public void onCraft(PrepareItemCraftEvent event) {
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (isCopy(item)) event.getInventory().setResult(null);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFrame(PlayerInteractEntityEvent event) {
        Entity clicked = event.getRightClicked();
        if (clicked instanceof ItemFrame && isCopy(
                event.getPlayer().getInventory().getItem(event.getHand()))) {
            event.setCancelled(true);
        }
    }
}
