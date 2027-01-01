package me.plugin.sculk;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataType;

import java.util.*;

/** /team create, invite, accept, leave, info. Своих бить нельзя. */
public final class Teams implements CommandExecutor, Listener {

    private final SculkItems plugin;
    private final NamespacedKey summonKey;
    private final Map<UUID, String> invites = new HashMap<>();

    Teams(SculkItems plugin) {
        this.plugin = plugin;
        summonKey = new NamespacedKey(plugin, "summon_owner");
    }

    private String teamOf(UUID player) {
        ConfigurationSection teams = plugin.getConfig().getConfigurationSection("teams");
        if (teams == null) return null;
        for (String name : teams.getKeys(false)) {
            if (teams.getStringList(name + ".members").contains(player.toString())) return name;
        }
        return null;
    }

    /** Чей это игрок, снаряд или слуга. */
    private UUID ownerOf(Entity entity) {
        if (entity instanceof Projectile p && p.getShooter() instanceof Entity shooter) {
            entity = shooter;
        }
        if (entity instanceof TNTPrimed tnt && tnt.getSource() != null) entity = tnt.getSource();
        if (entity instanceof Player player) return player.getUniqueId();
        String owner = entity.getPersistentDataContainer()
                .get(summonKey, PersistentDataType.STRING);
        return owner == null ? null : UUID.fromString(owner);
    }

    boolean allies(Player player, Entity other) {
        UUID id = ownerOf(other);
        if (id == null || id.equals(player.getUniqueId())) return false;
        String team = teamOf(player.getUniqueId());
        return team != null && team.equals(teamOf(id));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFriendlyFire(EntityDamageByEntityEvent event) {
        UUID attacker = ownerOf(event.getDamager());
        UUID victim = ownerOf(event.getEntity());
        if (attacker == null || victim == null || attacker.equals(victim)) return;
        String team = teamOf(attacker);
        if (team != null && team.equals(teamOf(victim))) event.setCancelled(true);
    }

    /** Показывает команду рядом с ником в табе. */
    private void updateTab() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            String team = teamOf(player.getUniqueId());
            player.playerListName(team == null ? null
                    : Component.text("[" + team + "] ", NamedTextColor.AQUA)
                            .append(Component.text(player.getName(), NamedTextColor.WHITE)));
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        updateTab();
    }

    private void say(CommandSender sender, String text, NamedTextColor color) {
        sender.sendMessage(Component.text(text, color));
    }

    private List<String> members(String team) {
        return new ArrayList<>(plugin.getConfig().getStringList("teams." + team + ".members"));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            say(sender, "Только для игроков.", NamedTextColor.RED);
            return true;
        }
        if (args.length == 0) return false;

        UUID id = player.getUniqueId();
        String team = teamOf(id);
        String sub = args[0].toLowerCase();

        if (sub.equals("create") && args.length == 2) {
            String name = args[1];
            if (team != null) {
                say(player, "Вы уже в команде " + team + ".", NamedTextColor.RED);
            } else if (!name.matches("[A-Za-zА-Яа-яЁё0-9_]{1,16}")) {
                say(player, "Название: до 16 букв и цифр.", NamedTextColor.RED);
            } else if (plugin.getConfig().contains("teams." + name)) {
                say(player, "Такая команда уже есть.", NamedTextColor.RED);
            } else {
                plugin.getConfig().set("teams." + name + ".leader", id.toString());
                plugin.getConfig().set("teams." + name + ".members", List.of(id.toString()));
                plugin.saveConfig();
                say(player, "Команда " + name + " создана.", NamedTextColor.GREEN);
            }
        } else if (sub.equals("invite") && args.length == 2) {
            Player target = Bukkit.getPlayerExact(args[1]);
            if (team == null || !id.toString().equals(
                    plugin.getConfig().getString("teams." + team + ".leader"))) {
                say(player, "Приглашать может только создатель команды.", NamedTextColor.RED);
            } else if (target == null || teamOf(target.getUniqueId()) != null) {
                say(player, "Игрок не в сети или уже в команде.", NamedTextColor.RED);
            } else {
                invites.put(target.getUniqueId(), team);
                say(player, "Приглашение отправлено.", NamedTextColor.GREEN);
                say(target, "Вас приглашают в команду " + team + ". Напишите /team accept",
                        NamedTextColor.GOLD);
            }
        } else if (sub.equals("accept")) {
            String invited = invites.remove(id);
            if (invited == null || team != null
                    || !plugin.getConfig().contains("teams." + invited)) {
                say(player, "Нет приглашения.", NamedTextColor.RED);
            } else {
                List<String> list = members(invited);
                list.add(id.toString());
                plugin.getConfig().set("teams." + invited + ".members", list);
                plugin.saveConfig();
                say(player, "Вы в команде " + invited + ".", NamedTextColor.GREEN);
            }
        } else if (sub.equals("leave") && team != null) {
            if (id.toString().equals(plugin.getConfig().getString("teams." + team + ".leader"))) {
                plugin.getConfig().set("teams." + team, null);
                say(player, "Команда " + team + " распущена.", NamedTextColor.YELLOW);
            } else {
                List<String> list = members(team);
                list.remove(id.toString());
                plugin.getConfig().set("teams." + team + ".members", list);
                say(player, "Вы вышли из команды.", NamedTextColor.YELLOW);
            }
            plugin.saveConfig();
        } else if (sub.equals("info") && team != null) {
            List<String> names = new ArrayList<>();
            for (String member : members(team)) {
                names.add(String.valueOf(
                        Bukkit.getOfflinePlayer(UUID.fromString(member)).getName()));
            }
            say(player, team + ": " + String.join(", ", names), NamedTextColor.AQUA);
        } else {
            return false;
        }
        updateTab();
        return true;
    }
}
