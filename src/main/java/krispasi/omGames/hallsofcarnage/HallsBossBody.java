package krispasi.omGames.hallsofcarnage;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Shulker;

/**
 * Makes a boss solid. Displays have no collision, and shulkers are the only creatures that players cannot walk through.
 *
 * <p>So there are invisible, scaled shulkers where the boss is. A shulker on its own snaps to whole blocks. To follow the
 * boss, each one rides an empty display.
 */
final class HallsBossBody {
    // Shulkers do not get larger than this.
    private static final double MAX_SHULKER_SCALE = 3.0;

    private final World world;
    private final String tag;
    private final double width;
    private final int perSide;
    private final List<UUID> carriers = new ArrayList<>();
    private final Set<UUID> shulkers = new HashSet<>();
    private double scale;

    HallsBossBody(World world, Location center, double width, double scale, String tag, int smoothingTicks) {
        this.world = world;
        this.tag = tag;
        this.width = width;
        this.scale = scale;
        this.perSide = (int) Math.ceil(width / MAX_SHULKER_SCALE);
        for (int i = 0; i < perSide * perSide; i++) {
            Location location = place(center, i);
            ItemDisplay carrier = world.spawn(location, ItemDisplay.class, entity -> {
                entity.setPersistent(false);
                entity.setTeleportDuration(smoothingTicks);
                entity.addScoreboardTag(tag);
            });
            Shulker shulker = world.spawn(location, Shulker.class, this::prepare);
            carrier.addPassenger(shulker);
            carriers.add(carrier.getUniqueId());
            shulkers.add(shulker.getUniqueId());
        }
    }

    private void prepare(Shulker shulker) {
        shulker.setAI(false);
        shulker.setSilent(true);
        shulker.setInvisible(true);
        shulker.setInvulnerable(true);
        shulker.setPersistent(false);
        shulker.addScoreboardTag(tag);
        resize(shulker);
    }

    private void resize(Shulker shulker) {
        AttributeInstance attribute = shulker.getAttribute(Attribute.SCALE);
        if (attribute != null) {
            attribute.setBaseValue(width * scale / perSide);
        }
    }

    boolean contains(UUID entityId) {
        return shulkers.contains(entityId);
    }

    void setScale(double scale) {
        if (this.scale == scale) {
            return;
        }
        this.scale = scale;
        for (UUID shulkerId : shulkers) {
            if (Bukkit.getEntity(shulkerId) instanceof Shulker shulker) {
                resize(shulker);
            }
        }
    }

    void moveTo(Location center) {
        for (int i = 0; i < carriers.size(); i++) {
            Entity carrier = Bukkit.getEntity(carriers.get(i));
            Location target = place(center, i);
            if (carrier != null && !carrier.getLocation().equals(target)) {
                List<Entity> riders = carrier.getPassengers();
                if (!carrier.teleport(target)) {
                    // Not every server moves riders along.
                    carrier.eject();
                    carrier.teleport(target);
                    riders.forEach(carrier::addPassenger);
                }
            }
        }
    }

    private Location place(Location center, int index) {
        double size = width * scale / perSide;
        double first = (1 - perSide) * size * 0.5;
        Location location = new Location(world, center.getX(), center.getY(), center.getZ());
        return location.add(first + index % perSide * size, 0.0, first + index / perSide * size);
    }

    void remove() {
        for (UUID entityId : shulkers) {
            removeEntity(entityId);
        }
        carriers.forEach(HallsBossBody::removeEntity);
    }

    private static void removeEntity(UUID entityId) {
        Entity entity = Bukkit.getEntity(entityId);
        if (entity != null) {
            entity.remove();
        }
    }
}
