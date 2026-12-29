package me.plugin.sculk;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class SculkItems extends JavaPlugin implements Listener {

    private static final long CROSSBOW_COOLDOWN = 120_000L;
    private static final long SWORD_COOLDOWN = 60_000L;
    private static final int EXPLOSIONS = 10;     // как 10 вагонеток
    private static final float POWER = 4.0f;      // сила одной вагонетки с TNT

    private final Map<UUID, Long> crossbowCd = new HashMap<>();
    private final Map<UUID, Long> swordCd = new HashMap<>();

    private NamespacedKey crossbowKey;
    private NamespacedKey swordKey;
    private NamespacedKey arrowKey;

    @Override
    public void onEnable() {
        crossbowKey = new NamespacedKey(this, "sculk_crossbow");
        swordKey = new NamespacedKey(this, "totem_sword");
        arrowKey = new NamespacedKey(this, "sculk_arrow");
        getServer().getPluginManager().registerEvents(this, this);
    }

    // ---------- Предметы ----------

    private ItemStack createItem(Material material, NamespacedKey key, String name,
                                 NamedTextColor color, String lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text(name, color)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(Component.text(lore, NamedTextColor.GRAY)));
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        meta.setEnchantmentGlintOverride(true);
        meta.setUnbreakable(true);      // не ломается
        meta.setItemModel(key);         // модель из ресурспака
        item.setItemMeta(meta);
        return item;
    }

    private boolean has(ItemStack item, NamespacedKey key) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer()
                       .has(key, PersistentDataType.BYTE);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length < 1) return false;

        Player target = args.length > 1 ? Bukkit.getPlayerExact(args[1])
                : sender instanceof Player p ? p : null;
        if (target == null) {
            sender.sendMessage("Игрок не найден.");
            return true;
        }

        ItemStack item;
        if (args[0].equalsIgnoreCase("crossbow")) {
            item = createItem(Material.CROSSBOW, crossbowKey, "Скалковый арбалет",
                    NamedTextColor.DARK_AQUA, "Взрывные стрелы. Перезарядка 120 сек.");
        } else if (args[0].equalsIgnoreCase("sword")) {
            item = createItem(Material.NETHERITE_SWORD, swordKey, "Меч-тотем",
                    NamedTextColor.GOLD, "ПКМ: эффект тотема. Перезарядка 60 сек.");
        } else {
            return false;
        }

        target.getInventory().addItem(item).values()
                .forEach(left -> target.getWorld().dropItem(target.getLocation(), left));
        return true;
    }

    // ---------- Перезарядка ----------

    private long secondsLeft(Map<UUID, Long> map, Player player) {
        long ms = map.getOrDefault(player.getUniqueId(), 0L) - System.currentTimeMillis();
        return ms > 0 ? (ms + 999) / 1000 : 0;
    }

    private void showCooldown(Player player, long seconds) {
        player.sendActionBar(Component.text(
                "Перезарядка: " + seconds + " сек.", NamedTextColor.RED));
    }

    // ---------- Использование (ПКМ) ----------

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;

        Player player = event.getPlayer();
        ItemStack item = event.getItem();

        // Арбалет на перезарядке нельзя ни зарядить, ни выстрелить
        if (has(item, crossbowKey)) {
            long left = secondsLeft(crossbowCd, player);
            if (left > 0) {
                event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
                showCooldown(player, left);
            }
            return;
        }

        if (event.getHand() != EquipmentSlot.HAND || !has(item, swordKey)) return;

        long left = secondsLeft(swordCd, player);
        if (left > 0) {
            showCooldown(player, left);
            return;
        }
        swordCd.put(player.getUniqueId(), System.currentTimeMillis() + SWORD_COOLDOWN);

        // Эффекты как у тотема бессмертия
        player.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 900, 1));
        player.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 100, 1));
        player.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 800, 0));
        player.playEffect(EntityEffect.PROTECTED_FROM_DEATH); // анимация и звук
    }

    // ---------- Стрела ----------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (!has(event.getBow(), crossbowKey)) return;
        if (!(event.getProjectile() instanceof AbstractArrow arrow)) return;

        // При "Тройном выстреле" взрывной будет только одна стрела
        if (secondsLeft(crossbowCd, player) > 0) return;

        arrow.getPersistentDataContainer().set(arrowKey, PersistentDataType.BYTE, (byte) 1);
        crossbowCd.put(player.getUniqueId(), System.currentTimeMillis() + CROSSBOW_COOLDOWN);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof AbstractArrow arrow)) return;
        if (!arrow.getPersistentDataContainer().has(arrowKey, PersistentDataType.BYTE)) return;

        arrow.getPersistentDataContainer().remove(arrowKey);
        Location loc = arrow.getLocation();
        for (int i = 0; i < EXPLOSIONS; i++) {
            loc.getWorld().createExplosion(loc, POWER, false, true, arrow);
        }
        arrow.remove();
    }
}
