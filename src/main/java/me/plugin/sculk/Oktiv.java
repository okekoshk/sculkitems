package me.plugin.sculk;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

import java.util.concurrent.ThreadLocalRandom;

/** /oktiv - сундук с Отравленным Кинжалом в случайном месте на поверхности. */
public final class Oktiv implements CommandExecutor {

    private static final int RADIUS = 10_000;

    private final Legends legends;

    Oktiv(Legends legends) {
        this.legends = legends;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        sender.sendMessage(Component.text("Ищу место для сундука...", NamedTextColor.GRAY));
        search(sender, Bukkit.getWorlds().get(0), 20);
        return true;
    }

    private void search(CommandSender sender, World world, int tries) {
        if (tries <= 0) {
            sender.sendMessage(Component.text("Не нашлось суши, попробуйте ещё раз.",
                    NamedTextColor.RED));
            return;
        }
        Location spawn = world.getSpawnLocation();
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int x = spawn.getBlockX() + random.nextInt(-RADIUS, RADIUS + 1);
        int z = spawn.getBlockZ() + random.nextInt(-RADIUS, RADIUS + 1);
        if (!world.getWorldBorder().isInside(new Location(world, x, 64, z))) {
            search(sender, world, tries - 1);
            return;
        }

        // Чанк грузится в фоне, чтобы сервер не зависал
        world.getChunkAtAsync(x >> 4, z >> 4).thenAccept(chunk -> {
            Block ground = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            if (!ground.getType().isSolid()) { // вода или лава
                search(sender, world, tries - 1);
                return;
            }
            Block block = ground.getRelative(0, 1, 0);
            block.setType(Material.CHEST);
            ((Chest) block.getState()).getBlockInventory()
                    .setItem(13, legends.byCommand("dagger"));

            Bukkit.broadcast(Component.text("Появился сундук с Отравленным Кинжалом! ",
                            NamedTextColor.GREEN)
                    .append(Component.text("X: " + x + "  Y: " + block.getY() + "  Z: " + z,
                            NamedTextColor.YELLOW)));
        });
    }
}
