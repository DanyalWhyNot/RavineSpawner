package dev.danyul.ravine;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Paper 1.21.x plugin that carves a large natural-looking ravine,
 * adds a connecting second ravine, fills bottom with lava,
 * places waterfalls, and builds a simple mineshaft bridge.
 *
 * Command:
 *   /spawnravine [--length <blocks>] [--width <blocks>] [--depth <blocks>]
 *                [--seed <number>] [--nolava] [--nowater] [--nomineshaft]
 *
 * Defaults:
 *   length = 160, width = 12, depth = 45, lava = on, water = on, mineshaft = on
 */
public class RavineSpawnerPlugin extends JavaPlugin implements TabExecutor {

    @Override
    public void onEnable() {
        Objects.requireNonNull(getCommand("spawnravine")).setExecutor(this);
        getLogger().info("RavineSpawner enabled.");
    }

    @Override
    public void onDisable() {
        getLogger().info("RavineSpawner disabled.");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage(ChatColor.RED + "Players only.");
            return true;
        }
        if (!p.hasPermission("ravine.spawn")) {
            p.sendMessage(ChatColor.RED + "No permission.");
            return true;
        }

        int length = 160;
        int width = 12;
        int depth = 45;
        boolean lava = true;
        boolean water = true;
        boolean mineshaft = true;
        Long seed = null;

        for (int i = 0; i < args.length; i++) {
            switch (args[i].toLowerCase(Locale.ROOT)) {
                case "--length" -> { if (i + 1 < args.length) length = clampInt(parseInt(args[++i], length), 40, 400); }
                case "--width"  -> { if (i + 1 < args.length) width  = clampInt(parseInt(args[++i], width),  6,  26); }
                case "--depth"  -> { if (i + 1 < args.length) depth  = clampInt(parseInt(args[++i], depth), 20,  80); }
                case "--seed"   -> { if (i + 1 < args.length) seed   = parseLong(args[++i], null); }
                case "--nolava" -> lava = false;
                case "--nowater" -> water = false;
                case "--nomineshaft" -> mineshaft = false;
            }
        }

        Location origin = p.getLocation();
        World world = origin.getWorld();
        if (world == null) {
            p.sendMessage(ChatColor.RED + "World not found.");
            return true;
        }

        p.sendMessage(ChatColor.YELLOW + "Preparing chunks…");
        preloadChunks(world, origin, length, width);

        long usedSeed = (seed != null) ? seed : ThreadLocalRandom.current().nextLong();
        Random rng = new Random(usedSeed);

        p.sendMessage(ChatColor.GREEN + "Spawning ravines… (seed " + usedSeed + ")");
        final Queue<BlockEdit> edits = new ArrayDeque<>();

        carveRavinePair(edits, world, origin, length, width, depth, rng);

        if (lava) addLavaFloor(edits, world, origin, length, width, depth, rng);
        if (water) addWaterfalls(edits, world, origin, length, width, depth, rng);
        if (mineshaft) addMineshaftBridge(edits, world, origin, length, width, depth, rng);

        final int editsPerTick = 40000;
        new BukkitRunnable() {
            @Override public void run() {
                int n = 0;
                while (!edits.isEmpty() && n < editsPerTick) {
                    BlockEdit e = edits.poll();
                    if (e != null) e.apply();
                    n++;
                }
                if (edits.isEmpty()) {
                    cancel();
                    p.sendMessage(ChatColor.AQUA + "Ravines generated!");
                }
            }
        }.runTaskTimer(this, 1L, 1L);

        return true;
    }

    private record BlockEdit(Block block, Material material) {
        void apply() { block.setType(material, false); }
    }

    private static int clampInt(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
    }
    private static Long parseLong(String s, Long def) {
        try { return Long.parseLong(s); } catch (Exception e) { return def; }
    }

    private void preloadChunks(World world, Location origin, int length, int width) {
        int radius = (length / 2) + width + 16;
        int cx0 = (origin.getBlockX() - radius) >> 4;
        int cz0 = (origin.getBlockZ() - radius) >> 4;
        int cx1 = (origin.getBlockX() + radius) >> 4;
        int cz1 = (origin.getBlockZ() + radius) >> 4;
        for (int cx = cx0; cx <= cx1; cx++) {
            for (int cz = cz0; cz <= cz1; cz++) {
                world.getChunkAtAsync(cx, cz);
            }
        }
    }

    private void carveRavinePair(Queue<BlockEdit> edits, World world, Location center, int length, int width, int depth, Random rng) {
        float yaw = center.getYaw();
        double rad = Math.toRadians(-yaw);
        Vector2 dir = new Vector2(Math.cos(rad), Math.sin(rad));

        int steps = length;
        int meanRadius = Math.max(3, width / 2);
        int maxDepth = depth;

        double curveAmp = 8.0;
        double widthJitter = 3.0;

        Vector2 side = new Vector2(-dir.z, dir.x);
        int secondaryOffset = meanRadius + 6 + rng.nextInt(6);

        int startY = Math.max(world.getMinHeight() + maxDepth + 5, center.getBlockY() - 4);

        for (int i = 0; i < steps; i++) {
            double t = i / (double) steps;
            double curve = Math.sin(t * Math.PI * 2.0) * curveAmp;
            Vector2 centerLine = new Vector2(
                    center.getBlockX() + dir.x * i + side.x * curve,
                    center.getBlockZ() + dir.z * i + side.z * curve
            );

            double radius = meanRadius + (rng.nextGaussian() * widthJitter);
            radius = Math.max(3.0, radius);

            carveVerticalEllipticalShaft(edits, world, (int) Math.round(centerLine.x), startY, (int) Math.round(centerLine.z), radius, maxDepth, rng);

            Vector2 c2 = centerLine.add(side.scale(secondaryOffset + (rng.nextGaussian() * 2.0)));
            carveVerticalEllipticalShaft(edits, world, (int) Math.round(c2.x), startY, (int) Math.round(c2.z), radius * 0.85, maxDepth - rng.nextInt(5), rng);

            if (rng.nextDouble() < 0.25) {
                connectEllipses(edits, world, centerLine, c2, startY, maxDepth, rng);
            }
        }
    }

    private void carveVerticalEllipticalShaft(Queue<BlockEdit> edits, World world, int cx, int startY, int cz, double radius, int depth, Random rng) {
        int yMin = Math.max(world.getMinHeight()+3, startY - depth);
        int yMax = Math.min(world.getMaxHeight()-2, startY);

        for (int y = yMin; y <= yMax; y++) {
            double h = (yMax - y) / (double) Math.max(1, (yMax - yMin));
            double rx = radius * (0.9 + 0.2 * Math.sin(h * Math.PI));
            double rz = radius * (0.9 + 0.2 * Math.cos(h * Math.PI));

            int rxI = (int) Math.ceil(rx + 1);
            int rzI = (int) Math.ceil(rz + 1);

            for (int dx = -rxI; dx <= rxI; dx++) {
                for (int dz = -rzI; dz <= rzI; dz++) {
                    double nx = dx / rx;
                    double nz = dz / rz;
                    double d = nx*nx + nz*nz;
                    if (d <= 1.0 + (rng.nextDouble() * 0.15 - 0.05)) {
                        Block b = world.getBlockAt(cx + dx, y, cz + dz);
                        Material type = b.getType();
                        if (type.isSolid() || type == Material.WATER || type == Material.LAVA || type == Material.CAVE_AIR) {
                            edits.add(new BlockEdit(b, Material.AIR));
                        }
                    }
                }
            }
        }
    }

    private void connectEllipses(Queue<BlockEdit> edits, World world, Vector2 c1, Vector2 c2, int startY, int depth, Random rng) {
        int y = Math.max(world.getMinHeight()+6, startY - (depth / 2));
        int x1 = (int)Math.round(c1.x), z1 = (int)Math.round(c1.z);
        int x2 = (int)Math.round(c2.x), z2 = (int)Math.round(c2.z);

        int dx = Math.abs(x2 - x1), dz = Math.abs(z2 - z1);
        int sx = x1 < x2 ? 1 : -1, sz = z1 < z2 ? 1 : -1;
        int err = dx - dz;
        int x = x1, z = z1;

        while (true) {
            carveCircle(edits, world, x, y, z, 2.2, rng);
            if (x == x2 && z == z2) break;
            int e2 = 2 * err;
            if (e2 > -dz) { err -= dz; x += sx; }
            if (e2 <  dx) { err += dx; z += sz; }
        }
    }

    private void carveCircle(Queue<BlockEdit> edits, World world, int cx, int y, int cz, double r, Random rng) {
        int ri = (int)Math.ceil(r + 1);
        for (int dx = -ri; dx <= ri; dx++) {
            for (int dz = -ri; dz <= ri; dz++) {
                if (dx*dx + dz*dz <= r*r + (rng.nextDouble()*0.5)) {
                    Block b = world.getBlockAt(cx + dx, y, cz + dz);
                    if (b.getType().isSolid() || b.getType() == Material.WATER || b.getType() == Material.LAVA) {
                        edits.add(new BlockEdit(b, Material.AIR));
                    }
                }
            }
        }
    }

    private void addLavaFloor(Queue<BlockEdit> edits, World world, Location center, int length, int width, int depth, Random rng) {
        int baseY = Math.max(world.getMinHeight()+2, center.getBlockY() - depth - 1);
        int steps = length;
        float yaw = center.getYaw();
        double rad = Math.toRadians(-yaw);
        Vector2 dir = new Vector2(Math.cos(rad), Math.sin(rad));
        Vector2 side = new Vector2(-dir.z, dir.x);

        for (int i = 0; i < steps; i++) {
            double t = i / (double) steps;
            double curve = Math.sin(t * Math.PI * 2.0) * 6.0;
            Vector2 c = new Vector2(
                    center.getBlockX() + dir.x * i + side.x * curve,
                    center.getBlockZ() + dir.z * i + side.z * curve
            );
            paintFluidDisc(edits, world, (int)c.x, baseY, (int)c.z, (width / 2.0) - 2.0, Material.LAVA);
            if (rng.nextDouble() < 0.2) {
                paintFluidDisc(edits, world, (int)c.x, baseY-1, (int)c.z, (width / 2.0) - 3.0, Material.LAVA);
            }
        }
    }

    private void addWaterfalls(Queue<BlockEdit> edits, World world, Location center, int length, int width, int depth, Random rng) {
        int topY = Math.min(world.getMaxHeight()-5, center.getBlockY()-2);
        int bottomY = Math.max(world.getMinHeight()+2, center.getBlockY()-depth);
        int steps = length;
        float yaw = center.getYaw();
        double rad = Math.toRadians(-yaw);
        Vector2 dir = new Vector2(Math.cos(rad), Math.sin(rad));
        Vector2 side = new Vector2(-dir.z, dir.x);

        for (int i = 0; i < steps; i+= 8) {
            if (rng.nextDouble() < 0.45) {
                double curve = Math.sin((i / (double) steps) * Math.PI * 2.0) * 6.0;
                double offset = (width/2.0) + 2.0 + rng.nextInt(3);
                Vector2 c = new Vector2(
                        center.getBlockX() + dir.x * i + side.x * (curve + (rng.nextBoolean() ? offset : -offset)),
                        center.getBlockZ() + dir.z * i + side.z * (curve + (rng.nextBoolean() ? offset : -offset))
                );

                int x = (int)c.x, z = (int)c.z;
                for (int y = topY; y >= bottomY; y--) {
                    Block b = world.getBlockAt(x, y, z);
                    if (y == topY) {
                        edits.add(new BlockEdit(b, Material.WATER));
                    } else {
                        if (b.getType().isSolid()) edits.add(new BlockEdit(b, Material.AIR));
                    }
                }
            }
        }
    }

    private void paintFluidDisc(Queue<BlockEdit> edits, World world, int cx, int y, int cz, double r, Material fluid) {
        int ri = (int)Math.ceil(r + 1);
        for (int dx = -ri; dx <= ri; dx++) {
            for (int dz = -ri; dz <= ri; dz++) {
                if (dx*dx + dz*dz <= r*r) {
                    Block b = world.getBlockAt(cx + dx, y, cz + dz);
                    edits.add(new BlockEdit(b, fluid));
                    if (fluid == Material.WATER || fluid == Material.LAVA) {
                        if (b.getBlockData() instanceof Levelled lvl) {
                            lvl.setLevel(lvl.getMaximumLevel());
                            b.setBlockData(lvl, false);
                        }
                    }
                }
            }
        }
    }

    private void addMineshaftBridge(Queue<BlockEdit> edits, World world, Location center, int length, int width, int depth, Random rng) {
        int y = Math.max(world.getMinHeight()+8, center.getBlockY() - (depth/2));
        float yaw = center.getYaw();
        double rad = Math.toRadians(-yaw);
        Vector2 dir = new Vector2(Math.cos(rad), Math.sin(rad));
        Vector2 side = new Vector2(-dir.z, dir.x);

        int span = Math.min(28, Math.max(14, width + 8));
        int cx = center.getBlockX();
        int cz = center.getBlockZ();

        for (int dx = -span; dx <= span; dx++) {
            for (int dy = -2; dy <= 3; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    Block b = world.getBlockAt(cx + dx, y + dy, cz + dz);
                    if (b.getType().isSolid()) edits.add(new BlockEdit(b, Material.AIR));
                }
            }
        }

        for (int s = -span; s <= span; s++) {
            int x = (int)Math.round(cx + side.x * s);
            int z = (int)Math.round(cz + side.z * s);

            Block walkway = world.getBlockAt(x, y, z);
            edits.add(new BlockEdit(walkway, Material.OAK_PLANKS));

            if (s % 4 == 0) {
                int sy = y-1;
                int safety = 0;
                while (sy > world.getMinHeight()+2 && safety < 80) {
                    Block below = world.getBlockAt(x, sy, z);
                    if (below.getType().isSolid()) break;
                    edits.add(new BlockEdit(below, Material.OAK_FENCE));
                    sy--; safety++;
                }
            }

            if (s % 2 == 0) {
                Block rail1 = world.getBlockAt(x, y+1, z);
                edits.add(new BlockEdit(rail1, Material.RAIL));
            }

            if (rng.nextDouble() < 0.06) {
                Block web = world.getBlockAt(x, y+1, z + 1);
                edits.add(new BlockEdit(web, Material.COBWEB));
            }
            if (rng.nextDouble() < 0.06) {
                Block web = world.getBlockAt(x, y+1, z - 1);
                edits.add(new BlockEdit(web, Material.COBWEB));
            }

            if (rng.nextDouble() < 0.08) {
                Block lanternSpot = world.getBlockAt(x, y+1, z);
                edits.add(new BlockEdit(lanternSpot, Material.LANTERN));
            }
        }

        Vector2 tunnelDir = dir;
        int tx = (int)Math.round(cx + side.x * (span - 2));
        int tz = (int)Math.round(cz + side.z * (span - 2));
        for (int i = 0; i < 10; i++) {
            int x = (int)Math.round(tx + tunnelDir.x * i);
            int z = (int)Math.round(tz + tunnelDir.z * i);
            for (int dy = 0; dy < 3; dy++) {
                for (int off = -1; off <= 1; off++) {
                    Block b = world.getBlockAt(x + off, y + dy, z);
                    if (b.getType().isSolid()) edits.add(new BlockEdit(b, Material.AIR));
                }
            }
            if (i % 3 == 0) {
                Block f1 = world.getBlockAt(x - 1, y, z);
                Block f2 = world.getBlockAt(x + 1, y, z);
                edits.add(new BlockEdit(f1, Material.STRIPPED_OAK_LOG));
                edits.add(new BlockEdit(f2, Material.STRIPPED_OAK_LOG));
                Block top = world.getBlockAt(x, y+2, z);
                edits.add(new BlockEdit(top, Material.OAK_LOG));
            }
        }
    }

    private static class Vector2 {
        final double x, z;
        Vector2(double x, double z) { this.x = x; this.z = z; }
        Vector2 add(Vector2 o) { return new Vector2(x + o.x, z + o.z); }
        Vector2 scale(double s) { return new Vector2(x * s, z * s); }
    }
}
