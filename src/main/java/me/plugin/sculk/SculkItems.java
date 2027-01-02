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
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import java.util.Set;
import java.util.HashSet;
import java.util.ArrayList;
import org.bukkit.util.Vector;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Item;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.damage.DamageType;
import org.bukkit.damage.DamageSource;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.attribute.Attribute;
import org.bukkit.inventory.Recipe;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.inventory.ShapedRecipe;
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

    private static final long CROSSBOW_COOLDOWN = 86_000L;
    private static final long SWORD_COOLDOWN = 60_000L;
    private static final float POWER = 8.0f;           // разрушение блоков
    private static final double BLAST_DAMAGE = 20.0;   // 10 сердец
    private static final double BLAST_RADIUS = 6.0;    // радиус урона

    private Entity explodingSource;
    private Teams teams;

    private final Map<UUID, Long> crossbowCd = new HashMap<>();
    private final Map<UUID, Long> swordCd = new HashMap<>();

    private Blades blades;
    private Legends legends;
    private Mirror mirror;
    private final Map<NamespacedKey, String> legendNames = new HashMap<>();
    private NamespacedKey crossbowKey;
    private NamespacedKey swordKey;
    private NamespacedKey arrowKey;

    @Override
    public void onEnable() {
        crossbowKey = new NamespacedKey(this, "sculk_crossbow");
        swordKey = new NamespacedKey(this, "totem_sword");
        arrowKey = new NamespacedKey(this, "sculk_arrow");
        getServer().getPluginManager().registerEvents(this, this);
        registerRecipes();
        teams = new Teams(this);
        getServer().getPluginManager().registerEvents(teams, this);
        getCommand("team").setExecutor(teams);
        getServer().getScheduler().runTaskTimer(this, this::pullLegendaries, 2L, 2L);
        blades = new Blades(this);
        getServer().getPluginManager().registerEvents(blades, this);
        legends = new Legends(this);
        getServer().getPluginManager().registerEvents(legends, this);
        getCommand("oktiv").setExecutor(new Oktiv(legends));
        legendNames.put(crossbowKey, "Скалковый арбалет");
        legendNames.put(swordKey, "Меч-тотем");
        legendNames.put(blades.katanaKey, "Катанка");
        legendNames.put(blades.skyKey, "Небесный Меч");
        legendNames.putAll(legends.names());
        mirror = new Mirror(this);
        getServer().getPluginManager().registerEvents(mirror, this);
        legendNames.put(mirror.mirrorKey, "Зеркало Иллюзора");
    }

    @Override
    public void onDisable() {
        if (blades != null) blades.removeAll();
        if (legends != null) legends.removeAll();
    }

    // ---------- Предметы ----------

    ItemStack createItem(Material material, NamespacedKey key, String name,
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
        // Все легендарки: 9 урона в ведущей руке
        meta.addAttributeModifier(Attribute.ATTACK_DAMAGE, new AttributeModifier(
                new NamespacedKey(this, "legend_damage"),
                // посох, рог и зеркало: 1 - 1 = 0, остальные: 1 + 8 = 9
                List.of("villager_staff", "ravager_horn", "illusion_mirror")
                        .contains(key.getKey()) ? -1.0 : 8.0,
                AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.MAINHAND));
        meta.addAttributeModifier(Attribute.ATTACK_SPEED, new AttributeModifier(
                new NamespacedKey(this, "legend_attack_speed"),
                -2.4,   // скорость атаки 4 - 2.4 = 1.6 у всех легендарок
                AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.MAINHAND));
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack sculkCrossbow() {
        ItemStack item = createItem(Material.CROSSBOW, crossbowKey, "Скалковый арбалет",
                NamedTextColor.AQUA, "");
        ItemMeta meta = item.getItemMeta();
        meta.lore(List.of(
                loreLine(Component.text("ПКМ: Способность ", NamedTextColor.WHITE)
                        .append(Component.text("звуковой удар", NamedTextColor.AQUA))),
                loreLine(Component.text("Стрелы создают мощный звуковой взрыв",
                        NamedTextColor.WHITE)),
                Component.empty(),
                loreLine(Component.text("Перезарядка ", NamedTextColor.WHITE)
                        .append(Component.text("86 сек", NamedTextColor.YELLOW)))));
        item.setItemMeta(meta);
        return item;
    }

    private Component loreLine(Component line) {
        return line.decoration(TextDecoration.ITALIC, false);
    }

    private ItemStack totemSword() {
        return createItem(Material.NETHERITE_SWORD, swordKey, "Меч-тотем",
                NamedTextColor.GOLD, "ПКМ: эффект тотема. Перезарядка 60 сек.");
    }

    // ---------- Крафты ----------

    private void registerRecipes() {
        ShapedRecipe crossbow = new ShapedRecipe(crossbowKey, sculkCrossbow());
        crossbow.shape("ASA", "ECE", "ADA");
        crossbow.setIngredient('A', Material.ENCHANTED_GOLDEN_APPLE);
        crossbow.setIngredient('S', Material.SCULK_SHRIEKER);
        crossbow.setIngredient('E', Material.ECHO_SHARD);
        crossbow.setIngredient('C', Material.CROSSBOW);
        crossbow.setIngredient('D', Material.MUSIC_DISC_5);
        getServer().addRecipe(crossbow);

        ShapedRecipe sword = new ShapedRecipe(swordKey, totemSword());
        sword.shape("BAB", "DSD", "BAB");
        sword.setIngredient('B', Material.DIAMOND_BLOCK);
        sword.setIngredient('A', Material.ENCHANTED_GOLDEN_APPLE);
        sword.setIngredient('D', Material.MUSIC_DISC_13);
        sword.setIngredient('S', Material.NETHERITE_SWORD);
        getServer().addRecipe(sword);
    }

    // ---------- Крафт только 1 раз на сервере ----------

    private NamespacedKey ourRecipe(Recipe recipe) {
        if (!(recipe instanceof Keyed keyed)) return null;
        NamespacedKey key = keyed.getKey();
        return legendNames.containsKey(key) ? key : null;
    }

    private boolean isCrafted(NamespacedKey key) {
        return getConfig().getBoolean("crafted." + key.getKey());
    }

    @EventHandler
    public void onPrepare(PrepareItemCraftEvent event) {
        NamespacedKey key = ourRecipe(event.getRecipe());
        if (key != null && isCrafted(key)) {
            event.getInventory().setResult(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        NamespacedKey key = ourRecipe(event.getRecipe());
        if (key == null) return;

        // Только обычный клик с пустым курсором, чтобы нельзя было сделать несколько
        boolean normalClick = (event.getClick() == ClickType.LEFT
                || event.getClick() == ClickType.RIGHT)
                && event.getCursor().getType().isAir();

        if (isCrafted(key) || !normalClick) {
            event.setCancelled(true);
            if (!isCrafted(key)) {
                event.getWhoClicked().sendMessage("Заберите предмет обычным кликом.");
            }
            return;
        }

        getConfig().set("crafted." + key.getKey(), true);
        saveConfig();

        String name = legendNames.get(key);
        Bukkit.broadcast(Component.text("Игрок ", NamedTextColor.GOLD)
                .append(Component.text(event.getWhoClicked().getName(), NamedTextColor.WHITE))
                .append(Component.text(" скрафтил легендарку: ", NamedTextColor.GOLD))
                .append(Component.text(name, NamedTextColor.AQUA)));
    }

    // Крафтер (блок автокрафта) эти предметы не делает
    @EventHandler(ignoreCancelled = true)
    public void onCrafter(CrafterCraftEvent event) {
        if (ourRecipe(event.getRecipe()) != null) {
            event.setCancelled(true);
        }
    }

    // ---------- Легендарки на земле ----------

    private boolean isAnyLegendary(ItemStack stack) {
        return legendNames.keySet().stream().anyMatch(key -> has(stack, key));
    }

    @EventHandler(ignoreCancelled = true)
    public void onItemSpawn(ItemSpawnEvent event) {
        if (isAnyLegendary(event.getEntity().getItemStack())) {
            event.getEntity().setGlowing(true); // подсветка
        }
    }

    /** Легендарки притягиваются раньше обычных предметов и с расстояния 2 блоков. */
    private void pullLegendaries() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.isDead() || player.getGameMode() == GameMode.SPECTATOR
                    || player.getInventory().firstEmpty() == -1) continue;
            for (Item item : player.getWorld().getNearbyEntitiesByType(
                    Item.class, player.getLocation(), 2.0)) {
                if (item.getTicksLived() < 5 || !isAnyLegendary(item.getItemStack())) continue;
                // Только что выброшенное своими руками сразу не возвращаем
                if (player.getUniqueId().equals(item.getThrower())
                        && item.getTicksLived() < 40) continue;
                item.setPickupDelay(0);
                item.teleport(player.getLocation());
            }
        }
    }

    boolean isLegendary(ItemStack item) {
        // само зеркало копировать нельзя
        return legendNames.keySet().stream()
                .anyMatch(key -> !key.equals(mirror.mirrorKey) && has(item, key));
    }

    boolean has(ItemStack item, NamespacedKey key) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer()
                       .has(key, PersistentDataType.BYTE);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length < 1) return false;

        // /sculkgive reset - снова разрешить крафт
        if (args[0].equalsIgnoreCase("reset")) {
            getConfig().set("crafted", null);
            saveConfig();
            sender.sendMessage("Крафты снова доступны.");
            return true;
        }

        Player target = args.length > 1 ? Bukkit.getPlayerExact(args[1])
                : sender instanceof Player p ? p : null;
        if (target == null) {
            sender.sendMessage("Игрок не найден.");
            return true;
        }

        ItemStack item;
        if (args[0].equalsIgnoreCase("crossbow")) {
            item = sculkCrossbow();
        } else if (args[0].equalsIgnoreCase("sword")) {
            item = totemSword();
        } else if (args[0].equalsIgnoreCase("katana")) {
            item = blades.katana();
        } else if (args[0].equalsIgnoreCase("sky")) {
            item = blades.skySword();
        } else {
            item = args[0].equalsIgnoreCase("mirror") ? mirror.item()
                    : legends.byCommand(args[0].toLowerCase());
            if (item == null) return false;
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
        event.setCancelled(true); // сама стрела не бьёт и не отталкивает

        Location loc = arrow.getLocation();
        World world = loc.getWorld();
        Player shooter = arrow.getShooter() instanceof Player p ? p : null;

        // Цели запоминаем до взрыва
        Set<LivingEntity> targets = new HashSet<>(loc.getNearbyLivingEntities(BLAST_RADIUS));
        if (event.getHitEntity() instanceof LivingEntity hit) targets.add(hit);
        targets.removeIf(t -> t.equals(shooter) || t instanceof ArmorStand
                || (shooter != null && teams.allies(shooter, t)));

        world.spawnParticle(Particle.SONIC_BOOM, loc, 12, 2.0, 2.0, 2.0, 0);
        world.playSound(loc, Sound.ENTITY_WARDEN_SONIC_BOOM, 4f, 1f);

        breakBlocks(loc, POWER, 1, arrow); // только блоки
        arrow.remove();

        // Ровно 10 сердец сквозь броню и без отбрасывания
        DamageSource.Builder source = DamageSource.builder(DamageType.SONIC_BOOM);
        if (shooter != null) source.withCausingEntity(shooter).withDirectEntity(shooter);
        DamageSource damage = source.build();

        for (LivingEntity target : targets) {
            Vector velocity = target.getVelocity();
            target.setNoDamageTicks(0);
            target.damage(BLAST_DAMAGE, damage);
            target.setVelocity(velocity);
        }
    }

    /** Взрывы ломают блоки, но не ранят, не толкают и не уничтожают предметы. */
    void breakBlocks(Location loc, float power, int count, Entity source) {
        World world = loc.getWorld();
        explodingSource = source;
        try {
            for (int i = 0; i < count; i++) {
                List<Item> items = new ArrayList<>();
                for (Item item : world.getNearbyEntitiesByType(Item.class, loc, 24)) {
                    if (!item.isInvulnerable()) {
                        item.setInvulnerable(true);
                        items.add(item);
                    }
                }
                world.createExplosion(loc, power, false, true, source);
                items.forEach(item -> item.setInvulnerable(false));
            }
        } finally {
            explodingSource = null;
        }
    }

    Teams teams() {
        return teams;
    }

    // Сам взрыв никого не ранит и не толкает
    @EventHandler(priority = EventPriority.LOW)
    public void onBlastDamage(EntityDamageEvent event) {
        if (explodingSource != null
                && explodingSource.equals(event.getDamageSource().getDirectEntity())) {
            event.setCancelled(true);
        }
    }
}
