package krispasi.omGames;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.WorldCreator;
import org.jetbrains.annotations.NotNull;
import org.mockbukkit.mockbukkit.block.BlockMock;
import org.mockbukkit.mockbukkit.world.ChunkCoordinate;
import org.mockbukkit.mockbukkit.world.ChunkMock;
import org.mockbukkit.mockbukkit.world.Coordinate;
import org.mockbukkit.mockbukkit.world.WorldMock;

/**
 * A flat world that can be saved, and whose chunk snapshots are fast enough for whole Halls floors.
 */
public class TestWorld extends WorldMock {
    private static final int GRASS_HEIGHT = 4;

    private final Map<Coordinate, BlockMock> usedBlocks = MockServerTest.readField(this, "blocks");
    private final Map<ChunkCoordinate, TestChunk> chunks = new HashMap<>();
    private int saves;

    public TestWorld(String name) {
        super(name.contains(":") ? WorldCreator.ofKey(NamespacedKey.fromString(name)) : new WorldCreator(name));
    }

    @Override
    public void save() {
        saves++;
    }

    public int saves() {
        return saves;
    }

    @Override
    public @NotNull BlockMock getBlockAt(int x, int y, int z) {
        if (y < getMinHeight() || y >= getMaxHeight()) {
            return new BlockMock(Material.VOID_AIR, new Location(this, x, y, z));
        }
        return super.getBlockAt(x, y, z);
    }

    @Override
    public @NotNull ChunkMock getChunkAt(@NotNull ChunkCoordinate position) {
        super.getChunkAt(position);
        return chunks.computeIfAbsent(position, key -> new TestChunk(this, key.getX(), key.getZ()));
    }

    /**
     * Reading a block through the world would remember every block of air that was looked at.
     */
    public Material typeAt(int x, int y, int z) {
        BlockMock block = usedBlocks.get(new Coordinate(x, y, z));
        if (block == null && y > GRASS_HEIGHT) {
            return y < getMaxHeight() ? Material.AIR : Material.VOID_AIR;
        }
        return block == null ? getBlockAt(x, y, z).getType() : block.getType();
    }

    /**
     * Everything that was built above the ground, as block data.
     */
    public Map<String, String> blocks() {
        Map<String, String> blocks = new TreeMap<>();
        usedBlocks.forEach((position, block) -> {
            if (position.y > GRASS_HEIGHT && !block.getType().isAir()) {
                blocks.put(position.x + " " + position.y + " " + position.z, block.getBlockData().getAsString());
            }
        });
        return blocks;
    }

    private static final class TestChunk extends ChunkMock {
        private final TestWorld world;

        private TestChunk(TestWorld world, int x, int z) {
            super(world, x, z);
            this.world = world;
        }

        @Override
        public @NotNull ChunkSnapshot getChunkSnapshot(boolean highest, boolean biome, boolean temperature) {
            return (ChunkSnapshot) Proxy.newProxyInstance(TestChunk.class.getClassLoader(),
                    new Class<?>[]{ChunkSnapshot.class}, (proxy, method, arguments) -> switch (method.getName()) {
                        case "getX" -> getX();
                        case "getZ" -> getZ();
                        case "getBlockType" -> world.typeAt((getX() << 4) + (int) arguments[0],
                                (int) arguments[1], (getZ() << 4) + (int) arguments[2]);
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }
}
