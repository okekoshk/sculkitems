package me.plugin.sculk;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** Коса, трезубец, меч Мидаса, рог, посох, фонарь Вардена и копьё. */
public final class Legends implements Listener {

    private static final class Squad {
        final List<Mob> mobs = new ArrayList<>();
        LivingEntity enemy;
        long until;
    }

    private static final class Form {
        Warden warden;
        long until;
        int sneaks;
        long lastSneak;
        BossBar bar;
        float yaw;
    }

    private static final class Charges {
        int count = 4;
        long since;
    }

    private final SculkItems plugin;
    private final Map<String, NamespacedKey> keys = new LinkedHashMap<>();
    private final NamespacedKey thrownKey;
    private final NamespacedKey struckKey;
    private final NamespacedKey summonKey;
    private final NamespacedKey scaleKey;

    private final Map<String, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Squad> squads = new HashMap<>();
    private final Map<UUID, Form> forms = new HashMap<>();
    private final Map<UUID, Charges> charges = new HashMap<>();
    private final Map<UUID, Long> safeFall = new HashMap<>();
    private final Map<UUID, Long> lastSwing = new HashMap<>();
    private int ticks;

    Legends(SculkItems plugin) {
        this.plugin = plugin;
        for (String id : List.of("reaper_scythe", "poseidon_trident", "midas_sword",
                "ravager_horn", "villager_staff", "warden_lantern", "nautilus_spear", "poison_dagger")) {
            keys.put(id, new NamespacedKey(plugin, id));
        }
        thrownKey = new NamespacedKey(plugin, "thrown_trident");
        struckKey = new NamespacedKey(plugin, "trident_struck");
        summonKey = new NamespacedKey(plugin, "summon_owner");
        scaleKey = new NamespacedKey(plugin, "warden_scale");
        registerRecipes();
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    // ---------- Предметы ----------

    private static String title(String id) {
        return switch (id) {
            case "reaper_scythe" -> "Коса Жнеца";
            case "poseidon_trident" -> "Трезубец Посейдона";
            case "midas_sword" -> "Меч Мидаса";
            case "ravager_horn" -> "Рог Разорителя";
            case "villager_staff" -> "Посох Жителя";
            case "warden_lantern" -> "Фонарь Вардена";
            case "poison_dagger" -> "Отравленный Кинжал";
            default -> "Копьё Наутилуса";
        };
    }

    Map<NamespacedKey, String> names() {
        Map<NamespacedKey, String> names = new HashMap<>();
        keys.forEach((id, key) -> names.put(key, title(id)));
        return names;
    }

    ItemStack byCommand(String arg) {
        return switch (arg) {
            case "scythe" -> item("reaper_scythe");
            case "trident" -> item("poseidon_trident");
            case "midas" -> item("midas_sword");
            case "horn" -> item("ravager_horn");
            case "staff" -> item("villager_staff");
            case "lantern" -> item("warden_lantern");
            case "spear" -> item("nautilus_spear");
            case "dagger" -> item("poison_dagger");
            default -> null;
        };
    }

    private ItemStack item(String id) {
        return switch (id) {
            case "poison_dagger" -> build(id, Material.IRON_SWORD, NamedTextColor.GREEN,
                    "ПКМ: ядовитое облако (радиус 4 блока)", "Отравление II для врагов",
                    "Длительность 15 сек, перезарядка 35 сек",
                    "Токсин: 10% наложить отравление I на 5 сек");
            case "reaper_scythe" -> build(id, Material.NETHERITE_HOE, NamedTextColor.DARK_RED,
                    "ПКМ по цели: забирает 4 сердца и отдаёт вам", "Перезарядка 60 сек");
            case "poseidon_trident" -> {
                ItemStack trident = build(id, Material.TRIDENT, NamedTextColor.AQUA,
                        "Shift + ПКМ: тягун, работает без воды", "Перезарядка 22 сек",
                        "Молния: бросок 50%, удар 25%", "Пассивно: грация дельфина");
                trident.addUnsafeEnchantment(Enchantment.SHARPNESS, 2);
                trident.addUnsafeEnchantment(Enchantment.LOYALTY, 2);
                yield trident;
            }
            case "midas_sword" -> {
                ItemStack sword = build(id, Material.NETHERITE_SWORD, NamedTextColor.YELLOW,
                        "Алчность: убийство игрока даёт +1 остроты (до 10)",
                        "Золотая лихорадка: с врагов выпадает золото");
                sword.addUnsafeEnchantment(Enchantment.SHARPNESS, 5);
                yield sword;
            }
            case "ravager_horn" -> build(id, Material.GOAT_HORN, NamedTextColor.GRAY,
                    "ПКМ: разоритель и два поборника на 60 сек", "ПКМ по разорителю: сесть верхом",
                    "Перезарядка 180 сек");
            case "villager_staff" -> build(id, Material.STONE_SWORD, NamedTextColor.GREEN,
                    "Кара небес: ЛКМ, взрыв с неба (до 40 блоков)", "Перезарядка 55 сек");
            case "warden_lantern" -> build(id, Material.STONE_SWORD, NamedTextColor.DARK_AQUA,
                    "ПКМ: превращение в Мега Вардена", "ЛКМ: мощный взмах руками",
                    "3 раза Shift, глядя вверх: вернуться", "Урон по вам меньше на 90%",
                    "Длительность 60 сек, перезарядка 240 сек");
            default -> build(id, Material.NETHERITE_SPEAR, NamedTextColor.GOLD,
                    "ЛКМ: рывок наутилуса (во второй руке ПКМ)", "Зарядов 4, заряд копится 6 сек",
                    "Грация дельфина, сила источника", "Нет урона от падения");
        };
    }

    private ItemStack build(String id, Material material, NamedTextColor color, String... lines) {
        ItemStack item = plugin.createItem(material, keys.get(id), title(id), color, "");
        ItemMeta meta = item.getItemMeta();
        List<Component> lore = new ArrayList<>();
        for (String line : lines) {
            lore.add(Component.text(line, NamedTextColor.GRAY)
                    .decoration(TextDecoration.ITALIC, false));
        }
        meta.lore(lore);
        if (id.equals("nautilus_spear")) meta.setItemModel(null); // обычный вид копья
        item.setItemMeta(meta);
        return item;
    }

    // ---------- Крафты ----------

    private void recipe(String id, String[] shape, Object... ingredients) {
        ShapedRecipe recipe = new ShapedRecipe(keys.get(id), item(id));
        recipe.shape(shape);
        for (int i = 0; i < ingredients.length; i += 2) {
            char symbol = (Character) ingredients[i];
            if (ingredients[i + 1] instanceof Material material) {
                recipe.setIngredient(symbol, material);
            } else {
                recipe.setIngredient(symbol, (RecipeChoice) ingredients[i + 1]);
            }
        }
        Bukkit.addRecipe(recipe);
    }

    private void registerRecipes() {
        Material apple = Material.ENCHANTED_GOLDEN_APPLE;
        recipe("reaper_scythe", new String[]{"TWA", "IHI", "AWT"},
                'T', Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 'W', Material.SNOW_BLOCK,
                'A', apple, 'I', Material.NETHERITE_INGOT, 'H', Material.NETHERITE_HOE);
        recipe("poseidon_trident", new String[]{"NWN", "ATA", "IDI"},
                'N', Material.NAUTILUS_SHELL, 'W', Material.WATER_BUCKET, 'A', apple,
                'T', Material.TRIDENT, 'I', Material.NETHERITE_INGOT, 'D', Material.DIAMOND_BLOCK);
        recipe("midas_sword", new String[]{"GDG", "ASA", "GBG"},
                'G', Material.GOLDEN_APPLE, 'D', Material.DRAGON_EGG, 'A', apple,
                'S', Material.GOLDEN_SWORD, 'B', Material.GOLD_BLOCK);
        recipe("ravager_horn", new String[]{"OXO", "AHA", "EIE"},
                'O', Material.OMINOUS_BOTTLE, 'X', Material.EXPERIENCE_BOTTLE,
                'A', Material.IRON_AXE, 'H', Material.GOAT_HORN,
                'E', Material.EMERALD_BLOCK, 'I', Material.NETHERITE_INGOT);
        recipe("villager_staff", new String[]{"ABA", "ELE", "GXG"},
                'A', apple, 'B', Material.BELL, 'E', Material.EMERALD_BLOCK,
                'L', new RecipeChoice.MaterialChoice(Material.OXIDIZED_LIGHTNING_ROD,
                        Material.WAXED_OXIDIZED_LIGHTNING_ROD),
                'G', Material.GOLDEN_APPLE, 'X', Material.GOLD_BLOCK);
        recipe("warden_lantern", new String[]{"ATA", "SLS", "DBR"},
                'A', apple,
                'T', new RecipeChoice.MaterialChoice(
                        Material.SILENCE_ARMOR_TRIM_SMITHING_TEMPLATE,
                        Material.WARD_ARMOR_TRIM_SMITHING_TEMPLATE),
                'S', Material.SCULK_SHRIEKER, 'L', Material.SOUL_LANTERN,
                'D', Material.MUSIC_DISC_5, 'B', Material.BEACON,
                'R', Material.RECOVERY_COMPASS);
        recipe("nautilus_spear", new String[]{"APA", "HSH", "IKI"},
                'A', apple, 'P', Material.PRISMARINE_SHARD, 'H', Material.HEART_OF_THE_SEA,
                'S', Material.NETHERITE_SPEAR, 'I', Material.NETHERITE_INGOT,
                'K', Material.KELP);
    }

    // ---------- Общее ----------

    private boolean is(ItemStack item, String id) {
        return plugin.has(item, keys.get(id));
    }

    private boolean holds(Player player, String id) {
        return is(player.getInventory().getItemInMainHand(), id);
    }

    private boolean ready(Player player, String id, int seconds) {
        String key = player.getUniqueId() + id;
        long now = System.currentTimeMillis();
        long left = cooldowns.getOrDefault(key, 0L) - now;
        if (left > 0) {
            player.sendActionBar(Component.text(
                    "Перезарядка: " + (left + 999) / 1000 + " сек.", NamedTextColor.RED));
            return false;
        }
        cooldowns.put(key, now + seconds * 1000L);
        return true;
    }

    /** Урон способности: не считается обычным ударом, поэтому не вызывает пассивки повторно. */
    private void hurt(LivingEntity target, double amount, DamageType type, Player source) {
        DamageSource.Builder builder = DamageSource.builder(type);
        if (source != null) builder.withCausingEntity(source).withDirectEntity(source);
        target.setNoDamageTicks(0);
        target.damage(amount, builder.build());
    }

    private boolean isTarget(Entity entity, Player owner) {
        return entity instanceof LivingEntity && !(entity instanceof ArmorStand)
                && !entity.equals(owner) && !isFriend(entity, owner)
                && !plugin.teams().allies(owner, entity);
    }

    private boolean isFriend(Entity entity, Player owner) {
        if (owner.getUniqueId().toString().equals(
                entity.getPersistentDataContainer().get(summonKey, PersistentDataType.STRING))) {
            return true;
        }
        Form form = forms.get(owner.getUniqueId());
        return form != null && entity.equals(form.warden);
    }

    // ---------- Нажатия ----------

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() == null) return;
        Player player = event.getPlayer();
        ItemStack item = event.getItem();
        Action action = event.getAction();

        if (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) {
            leftClick(player);
            return;
        }
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;

        if (event.getHand() == EquipmentSlot.OFF_HAND) {
            if (is(item, "nautilus_spear")) dash(player);
            return;
        }

        if (is(item, "reaper_scythe")) {
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            reap(player);
        } else if (is(item, "poseidon_trident") && player.isSneaking()) {
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            riptide(player);
        } else if (is(item, "ravager_horn")) {
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            summon(player);
        } else if (is(item, "warden_lantern")) {
            transform(player);
        } else if (is(item, "poison_dagger")) {
            poisonCloud(player);
        }
    }

    private void leftClick(Player player) {
        if (holds(player, "villager_staff")) beam(player);
        if (holds(player, "nautilus_spear")) dash(player);
        if (holds(player, "warden_lantern")) swing(player);
    }

    // У посоха 0 урона, поэтому удар по цели ловим отдельно
    @EventHandler
    public void onAttack(PrePlayerAttackEntityEvent event) {
        if (holds(event.getPlayer(), "villager_staff")) beam(event.getPlayer());
    }

    // Копьё бьёт уколом, поэтому дополнительно ловим взмах руки
    @EventHandler
    public void onSwing(PlayerAnimationEvent event) {
        if (event.getAnimationType() == PlayerAnimationType.ARM_SWING
                && holds(event.getPlayer(), "nautilus_spear")) {
            dash(event.getPlayer());
        }
    }

    // ---------- Коса ----------

    private void reap(Player player) {
        Location eye = player.getEyeLocation();
        RayTraceResult hit = player.getWorld().rayTraceEntities(eye, eye.getDirection(), 8, 0.4,
                e -> isTarget(e, player));
        if (hit == null || !(hit.getHitEntity() instanceof LivingEntity target)) return;
        if (!ready(player, "scythe", 60)) return;

        hurt(target, 8.0, DamageType.SONIC_BOOM, player);
        AttributeInstance max = player.getAttribute(Attribute.MAX_HEALTH);
        double healed = player.getHealth() + 8.0;
        player.setHealth(Math.min(max.getValue(), healed));
        if (healed > max.getValue()) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 600, 1));
        }
        target.getWorld().spawnParticle(Particle.SOUL, target.getLocation().add(0, 1, 0), 30,
                0.4, 0.6, 0.4, 0.05);
        player.playSound(player.getLocation(), Sound.ENTITY_WITHER_SHOOT, 0.7f, 1.4f);
    }

    // ---------- Трезубец ----------

    private void riptide(Player player) {
        if (!ready(player, "riptide", 22)) return;
        player.setVelocity(player.getEyeLocation().getDirection().multiply(2.6));
        safeFall.put(player.getUniqueId(), System.currentTimeMillis() + 6000);
        player.getWorld().playSound(player.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_3, 1f, 1f);
        player.getWorld().spawnParticle(Particle.SPLASH, player.getLocation(), 80, 0.6, 0.6, 0.6);
    }

    @EventHandler(ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent event) {
        if (event.getEntity() instanceof Trident trident
                && trident.getShooter() instanceof Player player
                && (holds(player, "poseidon_trident")
                    || is(player.getInventory().getItemInOffHand(), "poseidon_trident"))) {
            trident.getPersistentDataContainer().set(thrownKey, PersistentDataType.BYTE, (byte) 1);
        }
    }

    @EventHandler
    public void onTridentHit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof Trident trident)) return;
        var data = trident.getPersistentDataContainer();
        if (!data.has(thrownKey, PersistentDataType.BYTE)
                || data.has(struckKey, PersistentDataType.BYTE)) return;
        data.set(struckKey, PersistentDataType.BYTE, (byte) 1);
        if (ThreadLocalRandom.current().nextDouble() >= 0.5) return;

        if (event.getHitEntity() instanceof LivingEntity target) {
            if (trident.getShooter() instanceof Player shooter
                    && plugin.teams().allies(shooter, target)) return;
            lightning(target);
        } else {
            trident.getWorld().strikeLightningEffect(trident.getLocation());
        }
    }

    private void lightning(LivingEntity target) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!target.isValid()) return;
            target.getWorld().strikeLightningEffect(target.getLocation());
            hurt(target, 5.0, DamageType.LIGHTNING_BOLT, null);
        }, 1L);
    }

    // ---------- Удары и урон ----------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        Entity damager = event.getDamager();
        Entity victim = event.getEntity();

        if (damager instanceof Trident trident && trident.getPersistentDataContainer()
                .has(thrownKey, PersistentDataType.BYTE)) {
            event.setDamage(9.0);
        }

        // Призванные не ранят хозяина и друг друга
        String owner = damager.getPersistentDataContainer()
                .get(summonKey, PersistentDataType.STRING);
        if (owner != null && (victim.getUniqueId().toString().equals(owner)
                || owner.equals(victim.getPersistentDataContainer()
                        .get(summonKey, PersistentDataType.STRING)))) {
            event.setCancelled(true);
            return;
        }

        Entity attacker = damager instanceof Projectile projectile
                && projectile.getShooter() instanceof Entity shooter ? shooter : damager;

        if (attacker instanceof Player player) {
            if (isFriend(victim, player)) {
                event.setCancelled(true);
                return;
            }
            Squad squad = squads.get(player.getUniqueId());
            if (squad != null && victim instanceof LivingEntity living) squad.enemy = living;

            if (damager == player
                    && event.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK) {
                if (holds(player, "poseidon_trident") && victim instanceof LivingEntity living
                        && ThreadLocalRandom.current().nextDouble() < 0.25) {
                    lightning(living);
                }
                // Пассивный токсин кинжала
                if (holds(player, "poison_dagger") && victim instanceof LivingEntity living
                        && ThreadLocalRandom.current().nextDouble() < 0.10) {
                    living.addPotionEffect(new PotionEffect(PotionEffectType.POISON, 100, 0));
                }
                // Следующий тик, чтобы способность не наложилась на этот удар
                Bukkit.getScheduler().runTaskLater(plugin, () -> leftClick(player), 1L);
            }
        }

        if (victim instanceof Player player && attacker instanceof LivingEntity living) {
            Squad squad = squads.get(player.getUniqueId());
            if (squad != null && !living.equals(player)) squad.enemy = living;
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        // Удар по модели Вардена переходит хозяину
        if (event.getEntity() instanceof Warden warden) {
            for (Map.Entry<UUID, Form> entry : forms.entrySet()) {
                if (!warden.equals(entry.getValue().warden)) continue;
                event.setCancelled(true);
                Player player = Bukkit.getPlayer(entry.getKey());
                Entity cause = event.getDamageSource().getCausingEntity();
                if (player != null && cause != null && !cause.equals(player)) {
                    player.damage(event.getDamage(), event.getDamageSource());
                }
                return;
            }
        }

        if (!(event.getEntity() instanceof Player player)) return;
        if (event.getCause() == EntityDamageEvent.DamageCause.FALL
                && (holds(player, "nautilus_spear")
                    || is(player.getInventory().getItemInOffHand(), "nautilus_spear")
                    || safeFall.getOrDefault(player.getUniqueId(), 0L)
                        > System.currentTimeMillis())) {
            event.setCancelled(true);
            return;
        }
        if (forms.containsKey(player.getUniqueId())) {
            event.setDamage(event.getDamage() * 0.1); // проходит только 10% урона
        }
    }

    // ---------- Меч Мидаса ----------

    @EventHandler
    public void onDeath(EntityDeathEvent event) {
        LivingEntity dead = event.getEntity();
        if (dead.getPersistentDataContainer().has(summonKey, PersistentDataType.STRING)) {
            event.getDrops().clear();
            event.setDroppedExp(0);
            return;
        }
        if (dead instanceof Player player) {
            revert(player);
            dismiss(player.getUniqueId());
        }

        Player killer = dead.getKiller();
        if (killer == null || killer.equals(dead) || !holds(killer, "midas_sword")) return;

        event.getDrops().add(new ItemStack(Material.GOLD_INGOT,
                ThreadLocalRandom.current().nextInt(2, 6)));
        if (dead instanceof Player) {
            ItemStack sword = killer.getInventory().getItemInMainHand();
            int level = sword.getEnchantmentLevel(Enchantment.SHARPNESS);
            if (level < 10) {
                sword.addUnsafeEnchantment(Enchantment.SHARPNESS, level + 1);
                killer.getInventory().setItemInMainHand(sword);
            }
        }
    }

    // ---------- Посох ----------

    private void beam(Player player) {
        if (!ready(player, "beam", 55)) return;
        Location eye = player.getEyeLocation();
        World world = player.getWorld();
        RayTraceResult hit = world.rayTrace(eye, eye.getDirection(), 40,
                FluidCollisionMode.NEVER, true, 0.5, e -> isTarget(e, player));
        Location point = hit != null ? hit.getHitPosition().toLocation(world)
                : eye.clone().add(eye.getDirection().multiply(40));

        world.playSound(point, Sound.BLOCK_BELL_RESONATE, 3f, 1f);
        Bukkit.getScheduler().runTaskLater(plugin, () -> blast(player, point), 15L);
    }

    /** Луч силой 10 вагонеток с TNT: без отбрасывания, предметы целы. */
    private void blast(Player player, Location point) {
        World world = point.getWorld();
        for (double y = 0; y <= 25; y += 0.5) {
            world.spawnParticle(Particle.END_ROD, point.clone().add(0, y, 0), 6,
                    0.4, 0.1, 0.4, 0.01);
        }
        world.strikeLightningEffect(point);

        // Кого и на сколько ранить, считаем до разрушения блоков
        Map<LivingEntity, Double> damage = new HashMap<>();
        for (LivingEntity target : point.getNearbyLivingEntities(10)) {
            if (!isTarget(target, player)) continue;
            double near = 1 - target.getLocation().distance(point) / 10.0;
            if (near > 0) damage.put(target, (near * near + near) * 56 + 1); // вдвое сильнее 5
        }
        plugin.breakBlocks(point, 4.0f, 10, player);
        damage.forEach((target, amount) -> {
            Vector velocity = target.getVelocity();
            hurt(target, amount, DamageType.PLAYER_EXPLOSION, player);
            target.setVelocity(velocity);
        });
    }

    // ---------- Кинжал ----------

    private void poisonCloud(Player player) {
        if (!ready(player, "cloud", 35)) return;
        Location center = player.getLocation().add(0, 0.5, 0);
        center.getWorld().playSound(center, Sound.ENTITY_SPLASH_POTION_BREAK, 1.5f, 0.6f);

        new org.bukkit.scheduler.BukkitRunnable() {
            private int seconds = 15; // облако пропадает через 15 сек

            @Override
            public void run() {
                if (seconds-- <= 0) {
                    cancel();
                    return;
                }
                center.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, center, 150,
                        2.2, 0.8, 2.2, 0);
                for (LivingEntity target : center.getNearbyLivingEntities(4)) {
                    if (isTarget(target, player)) {
                        target.addPotionEffect(
                                new PotionEffect(PotionEffectType.POISON, 60, 1));
                    }
                }
            }
        }.runTaskTimer(plugin, 0L, 20L);
    }

    // ---------- Копьё ----------

    private void dash(Player player) {
        long now = System.currentTimeMillis();
        if (now - lastSwing.getOrDefault(player.getUniqueId(), 0L) < 400) return;
        lastSwing.put(player.getUniqueId(), now);

        Charges charge = refill(player, now);
        if (charge.count <= 0) {
            player.sendActionBar(Component.text("Нет зарядов", NamedTextColor.RED));
            return;
        }
        if (charge.count == 4) charge.since = now;
        charge.count--;
        player.setVelocity(player.getEyeLocation().getDirection().multiply(1.6));
        player.playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 0.6f, 1.5f);
        player.sendActionBar(Component.text("Заряды: " + charge.count + "/4",
                NamedTextColor.AQUA));
    }

    private Charges refill(Player player, long now) {
        Charges charge = charges.computeIfAbsent(player.getUniqueId(), id -> new Charges());
        while (charge.count < 4 && now - charge.since >= 6000) {
            charge.count++;
            charge.since += 6000;
        }
        return charge;
    }

    // ---------- Рог ----------

    private void summon(Player player) {
        if (squads.containsKey(player.getUniqueId()) || !ready(player, "horn", 180)) return;
        Location loc = player.getLocation();
        World world = player.getWorld();
        Squad squad = new Squad();
        squad.until = System.currentTimeMillis() + 60_000;
        squads.put(player.getUniqueId(), squad);

        squad.mobs.add(world.spawn(loc, Ravager.class));
        for (int i = 0; i < 2; i++) {
            Vindicator vindicator = world.spawn(loc, Vindicator.class);
            vindicator.getEquipment().setItemInMainHand(new ItemStack(Material.IRON_AXE));
            squad.mobs.add(vindicator);
        }
        for (Mob mob : squad.mobs) {
            mob.getPersistentDataContainer().set(summonKey, PersistentDataType.STRING,
                    player.getUniqueId().toString());
            mob.setPersistent(false);
            mob.setRemoveWhenFarAway(false);
            mob.setTarget(null);
            mob.customName(Component.text("Слуга " + player.getName(), NamedTextColor.GRAY));
        }
        world.playSound(loc, Sound.ENTITY_RAVAGER_ROAR, 2f, 1f);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetEvent event) {
        String owner = event.getEntity().getPersistentDataContainer()
                .get(summonKey, PersistentDataType.STRING);
        if (owner == null || event.getTarget() == null) return;
        Squad squad = squads.get(UUID.fromString(owner));
        if (squad == null || !event.getTarget().equals(squad.enemy)) event.setCancelled(true);
    }

    @EventHandler
    public void onMount(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (event.getHand() == EquipmentSlot.HAND
                && event.getRightClicked() instanceof Ravager ravager
                && isFriend(ravager, player)) {
            ravager.addPassenger(player);
        }
    }

    private void dismiss(UUID owner) {
        Squad squad = squads.remove(owner);
        if (squad != null) squad.mobs.forEach(Entity::remove);
    }

    private void steer(Player player, Squad squad) {
        for (Mob mob : squad.mobs) {
            if (!(mob instanceof Ravager) || !mob.getPassengers().contains(player)) continue;
            Input input = player.getCurrentInput();
            mob.getPathfinder().stopPathfinding();
            mob.setRotation(player.getLocation().getYaw(), 0);
            if (!input.isForward()) continue;
            Vector move = player.getLocation().getDirection().setY(0);
            if (move.lengthSquared() < 0.01) continue;
            move.normalize().multiply(0.45);
            move.setY(input.isJump() && mob.isOnGround() ? 0.6 : mob.getVelocity().getY());
            mob.setVelocity(move);
        }
    }

    // ---------- Фонарь Вардена ----------

    private void transform(Player player) {
        if (forms.containsKey(player.getUniqueId()) || !ready(player, "warden", 240)) return;
        Form form = new Form();
        form.until = System.currentTimeMillis() + 60_000;

        Warden warden = player.getWorld().spawn(player.getLocation(), Warden.class);
        warden.setAI(false);
        warden.setGravity(false);
        warden.setSilent(true);
        warden.setCollidable(false);
        warden.setPersistent(false);
        warden.getAttribute(Attribute.SCALE).setBaseValue(1.25);
        form.bar = Bukkit.createBossBar("Мега Варден", BarColor.BLUE, BarStyle.SOLID);
        form.bar.addPlayer(player);
        player.getWorld().spawnParticle(Particle.CLOUD, player.getLocation().add(0, 1.5, 0),
                80, 1.0, 1.5, 1.0, 0.05);
        form.warden = warden;
        form.yaw = player.getLocation().getYaw();
        forms.put(player.getUniqueId(), form);

        player.getAttribute(Attribute.SCALE).addTransientModifier(new AttributeModifier(
                scaleKey, 0.8, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
        player.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 1200, 0,
                false, false));
        player.getWorld().playSound(player.getLocation(), Sound.ENTITY_WARDEN_EMERGE, 2f, 1f);
    }

    private void revert(Player player) {
        Form form = forms.remove(player.getUniqueId());
        if (form == null) return;
        form.warden.remove();
        form.bar.removeAll();
        player.getAttribute(Attribute.SCALE).removeModifier(scaleKey);
        player.removePotionEffect(PotionEffectType.INVISIBILITY);
        player.updateInventory();
        showEquipment(player, false);
    }

    private void showEquipment(Player player, boolean hide) {
        for (Player other : player.getWorld().getPlayers()) {
            if (other.equals(player)) continue;
            for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HAND,
                    EquipmentSlot.OFF_HAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                    EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                ItemStack shown = hide ? new ItemStack(Material.AIR)
                        : player.getInventory().getItem(slot);
                other.sendEquipmentChange(player, slot, shown);
            }
        }
    }

    private void swing(Player player) {
        if (!forms.containsKey(player.getUniqueId()) || !ready(player, "swing", 2)) return;
        Vector look = player.getLocation().getDirection().setY(0).normalize();
        forms.get(player.getUniqueId()).warden.swingMainHand();
        Location front = player.getLocation().add(look.clone().multiply(3));
        Material ground = front.clone().subtract(0, 1, 0).getBlock().getType();
        if (ground.isSolid()) {
            player.getWorld().spawnParticle(Particle.BLOCK, front.clone().add(0, 0.5, 0),
                    120, 2.0, 0.5, 2.0, ground.createBlockData());
        }
        for (LivingEntity target : player.getLocation().getNearbyLivingEntities(6)) {
            if (!isTarget(target, player)) continue;
            Vector to = target.getLocation().toVector()
                    .subtract(player.getLocation().toVector()).setY(0);
            if (to.lengthSquared() > 0.01 && to.normalize().dot(look) < 0.3) continue;
            hurt(target, 10.0, DamageType.INDIRECT_MAGIC, player);
            target.setVelocity(look.clone().multiply(1.2).setY(0.5));
        }
        player.getWorld().playSound(player.getLocation(),
                Sound.ENTITY_WARDEN_ATTACK_IMPACT, 2f, 0.8f);
        player.getWorld().spawnParticle(Particle.SWEEP_ATTACK,
                player.getLocation().add(look.clone().multiply(3)).add(0, 1.5, 0), 12, 1.5, 1, 1.5);
    }

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent event) {
        Player player = event.getPlayer();
        Form form = forms.get(player.getUniqueId());
        // Глядя вверх, 3 раза нажать Shift - снова человек
        if (form == null || !event.isSneaking() || player.getLocation().getPitch() > -30) return;
        long now = System.currentTimeMillis();
        form.sneaks = now - form.lastSneak < 2000 ? form.sneaks + 1 : 1;
        form.lastSneak = now;
        player.sendActionBar(Component.text("Превращение обратно: " + form.sneaks + "/3",
                NamedTextColor.AQUA));
        if (form.sneaks >= 3) revert(player);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        revert(event.getPlayer());
        dismiss(event.getPlayer().getUniqueId());
    }

    void removeAll() {
        for (Player player : Bukkit.getOnlinePlayers()) revert(player);
        new ArrayList<>(squads.keySet()).forEach(this::dismiss);
    }

    // ---------- Тики ----------

    private void tick() {
        ticks++;
        long now = System.currentTimeMillis();

        for (Player player : Bukkit.getOnlinePlayers()) {
            Form form = forms.get(player.getUniqueId());
            if (form != null) {
                if (now >= form.until || !form.warden.isValid()
                        || !form.warden.getWorld().equals(player.getWorld())) {
                    revert(player);
                } else {
                    // Поворачивается только когда нажаты клавиши ходьбы
                    Input input = player.getCurrentInput();
                    if (input.isForward() || input.isBackward()
                            || input.isLeft() || input.isRight()) {
                        form.yaw = player.getLocation().getYaw();
                    }
                    // Чуть позади, чтобы модель не закрывала обзор от первого лица
                    Location body = player.getLocation();
                    body.setYaw(form.yaw);
                    body.setPitch(0);
                    body.add(Math.sin(Math.toRadians(form.yaw)) * 0.9, 0,
                            -Math.cos(Math.toRadians(form.yaw)) * 0.9);
                    Location now0 = form.warden.getLocation();
                    // Стоим на месте - модель не двигается
                    if (now0.distanceSquared(body) > 0.0004
                            || Math.abs(now0.getYaw() - form.yaw) > 1) {
                        form.warden.teleport(body);
                    }
                    long left = form.until - now;
                    form.bar.setProgress(Math.max(0, Math.min(1, left / 60_000.0)));
                    form.bar.setTitle("Мега Варден: " + (left + 999) / 1000 + " сек.");
                    if (ticks % 5 == 0) showEquipment(player, true);
                }
            }

            Squad squad = squads.get(player.getUniqueId());
            if (squad != null) {
                if (now >= squad.until) {
                    dismiss(player.getUniqueId());
                } else {
                    steer(player, squad);
                    if (ticks % 20 == 0) command(player, squad);
                }
            }

            if (ticks % 10 != 0) continue;
            ItemStack off = player.getInventory().getItemInOffHand();
            boolean spear = holds(player, "nautilus_spear") || is(off, "nautilus_spear");
            if (spear || holds(player, "poseidon_trident") || is(off, "poseidon_trident")) {
                player.addPotionEffect(new PotionEffect(PotionEffectType.DOLPHINS_GRACE, 40, 0));
            }
            if (spear) {
                player.addPotionEffect(new PotionEffect(PotionEffectType.CONDUIT_POWER, 40, 0));
            }
        }
    }

    private Player nearestPlayer(Player owner) {
        Player best = null;
        double bestDistance = 400; // 20 блоков
        for (Player other : owner.getWorld().getPlayers()) {
            if (other.equals(owner) || other.isDead() || plugin.teams().allies(owner, other)
                    || other.getGameMode() == GameMode.CREATIVE
                    || other.getGameMode() == GameMode.SPECTATOR) continue;
            double distance = other.getLocation().distanceSquared(owner.getLocation());
            if (distance < bestDistance) {
                best = other;
                bestDistance = distance;
            }
        }
        return best;
    }

    private void command(Player owner, Squad squad) {
        LivingEntity enemy = squad.enemy;
        if (enemy != null && (!enemy.isValid() || enemy.isDead()
                || !enemy.getWorld().equals(owner.getWorld())
                || enemy.getLocation().distanceSquared(owner.getLocation()) > 1024
                || plugin.teams().allies(owner, enemy))) {
            enemy = null;
        }
        if (enemy == null) enemy = nearestPlayer(owner);
        squad.enemy = enemy;
        for (Mob mob : squad.mobs) {
            if (!mob.isValid() || !mob.getWorld().equals(owner.getWorld())) continue;
            if (mob.getPassengers().contains(owner)) {
                // Разоритель кусает врага рядом, пока на нём едут
                if (enemy != null
                        && mob.getLocation().distanceSquared(enemy.getLocation()) < 12) {
                    mob.attack(enemy);
                }
                continue;
            }
            mob.setTarget(enemy);
            if (enemy == null && mob.getLocation().distanceSquared(owner.getLocation()) > 25) {
                mob.getPathfinder().moveTo(owner, 1.1);
            }
        }
    }
}
