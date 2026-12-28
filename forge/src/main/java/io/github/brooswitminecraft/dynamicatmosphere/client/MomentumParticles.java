package io.github.brooswitminecraft.dynamicatmosphere.client;

import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereClientConfig;
import io.github.brooswitminecraft.dynamicatmosphere.DynamicAtmosphereRegistry;
import io.github.brooswitminecraft.dynamicatmosphere.MomentumTracers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.Connection;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;

/** Client-local material wisps using the existing cell amount and momentum streams.
 * White, bright tracers remain an explicit debug style. */
final class MomentumParticles {
    private static final int CADENCE = 6;
    private static final int MAX_MATERIALS_PER_SAMPLE = 64;
    private static final WispWindSamples WIND = new WispWindSamples();
    private static final ArrayList<Alive> ALIVE = new ArrayList<>();
    private record Alive(MaterialWispParticle particle, long expires) {}
    private record Spawn(AtmosphereRenderMaterial material, AtmosphereClientCache.Cell cell) {}
    private record Quality(double rate, int births, int active) {}
    private static ClientLevel owner;
    private static Connection ownerConnection;
    private static long clock;
    private static int materialCursor;
    private MomentumParticles() {}

    static void clear() {
        ALIVE.forEach(p -> p.particle.remove());
        ALIVE.clear();
        WIND.clear();
        owner = null;
        ownerConnection = null;
        clock = 0;
        materialCursor = 0;
    }

    private static void bind(ClientLevel level, Connection connection) {
        if (owner != level || ownerConnection != connection) {
            clear();
            owner = level;
            ownerConnection = connection;
        }
    }

    static boolean activeIn(ClientLevel level) {
        var game = Minecraft.getInstance();
        var listener = game.getConnection();
        return owner == level && game.level == level && listener != null && ownerConnection == listener.getConnection()
            && ownerConnection.isConnected() && DynamicAtmosphereClientConfig.momentumParticles()
            && DynamicAtmosphereClientConfig.momentumParticleStyle() == DynamicAtmosphereClientConfig.MomentumParticleStyle.WISPS
            && game.options.particles().get() != ParticleStatus.MINIMAL;
    }

    static Vec3 currentAt(ClientLevel level, double x, double y, double z) {
        if (owner != level) return Vec3.ZERO;
        return WIND.at(Mth.floor(x) >> 2, Mth.floor(y) >> 2, Mth.floor(z) >> 2, clock);
    }

    static boolean openPoint(ClientLevel level, double x, double y, double z) {
        var block = BlockPos.containing(x, y, z);
        if (level.isOutsideBuildHeight(block.getY()) || !level.hasChunkAt(block)) return false;
        var state = level.getBlockState(block);
        if (state.isAir()) return true;
        var shape = state.getCollisionShape(level, block);
        double lx = x - block.getX(), ly = y - block.getY(), lz = z - block.getZ();
        for (var box : shape.toAabbs()) if (box.contains(lx, ly, lz)) return false;
        return true;
    }

    static void receive(MomentumTracers sample, Connection connection) {
        var game = Minecraft.getInstance();
        var level = game.level;
        var listener = game.getConnection();
        if (listener == null || listener.getConnection() != connection || !connection.isConnected()
            || level == null || game.player == null || !level.dimension().location().equals(sample.dimension())) return;
        bind(level, connection);
        WIND.replace(sample, clock);
        if (DynamicAtmosphereClientConfig.momentumParticles()
            && DynamicAtmosphereClientConfig.momentumParticleStyle() == DynamicAtmosphereClientConfig.MomentumParticleStyle.DEBUG) {
            debug(sample, game, level);
        }
    }

    static void tick(ClientLevel level) {
        var game = Minecraft.getInstance();
        var listener = game.getConnection();
        if (game.level != level || game.player == null || listener == null || !listener.getConnection().isConnected()) {
            clear(); return;
        }
        bind(level, listener.getConnection());
        clock++;
        ALIVE.removeIf(p -> {
            if (p.expires <= clock) p.particle.remove();
            return !p.particle.isAlive();
        });
        if (!activeIn(level)) {
            ALIVE.forEach(p -> p.particle.remove());
            ALIVE.clear();
            return;
        }
        if (clock % CADENCE != 0) return;
        Quality quality = switch (DynamicAtmosphereClientConfig.momentumParticleQuality()) {
            case SIMPLE -> new Quality(.35, 6, 30);
            case NORMAL -> new Quality(.65, 12, 64);
            case FANCY -> new Quality(1.1, 24, 96);
        };
        double rate = quality.rate;
        int births = quality.births, active = quality.active;
        if (game.options.particles().get() == ParticleStatus.DECREASED) {
            rate *= .5;
            births = Math.max(1, births / 2);
            active = Math.max(1, active / 2);
        }
        while (ALIVE.size() > active) ALIVE.removeFirst().particle.remove();
        int budget = Math.min(births, active - ALIVE.size());
        if (budget <= 0) return;

        var materials = AtmosphereClient.wispMaterials();
        if (materials.isEmpty()) return;
        var here = MomentumTracers.cell(game.player.blockPosition());
        List<AtmosphereClientCache.Cell> cells = new ArrayList<>(27);
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
            int x = here.getX()+dx, y = here.getY()+dy, z = here.getZ()+dz;
            var center = new BlockPos(x*4+2, y*4+2, z*4+2);
            if (!level.isOutsideBuildHeight(center.getY()) && level.hasChunkAt(center))
                cells.add(new AtmosphereClientCache.Cell(x,y,z));
        }
        List<WispBudget.Weighted<Spawn>> demands = new ArrayList<>();
        int visits = Math.min(MAX_MATERIALS_PER_SAMPLE, materials.size());
        int first = Math.floorMod(materialCursor, materials.size());
        for (int i = 0; i < visits; i++) {
            var material = materials.get((first + i) % materials.size());
            for (var cell : cells) {
                int amount = AtmosphereClient.liveWispAmount(material, cell);
                if (amount > 0) demands.add(new WispBudget.Weighted<>(new Spawn(material, cell), amount));
            }
        }
        materialCursor = (first + visits) % materials.size();

        // A single config snapshot per emission sample, shared by all material palette lookups.
        var config = DynamicAtmosphereClientConfig.snapshot();
        var random = level.random;
        for (Spawn spawn : WispBudget.select(demands, rate, budget, random::nextDouble)) {
            // No unbounded retries: failed attempts consume this sample's budget.
            double x = spawn.cell.x()*4.0 + random.nextDouble()*4;
            double y = spawn.cell.y()*4.0 + random.nextDouble()*4;
            double z = spawn.cell.z()*4.0 + random.nextDouble()*4;
            if (!openPoint(level, x, y, z)) continue;
            // Very near-camera wisps would look like large translucent squares.
            if (game.gameRenderer.getMainCamera().getPosition().distanceToSqr(x,y,z) < .36) continue;
            float[] fog = spawn.material.usesAmbientFog() ? ambientFog(level, spawn.cell) : new float[]{0,0,0};
            var particle = game.particleEngine.createParticle(DynamicAtmosphereRegistry.MATERIAL_WISP.get(), x, y, z, 0, 0, 0);
            if (particle instanceof MaterialWispParticle wisp) {
                wisp.configure(spawn.material.channel(0, fog, config), spawn.material.channel(1, fog, config),
                    spawn.material.channel(2, fog, config), spawn.material.selfLit());
                ALIVE.add(new Alive(wisp, clock + wisp.getLifetime() + 2));
            }
        }
    }

    /** Same cell biome and brightness/weather tint used by fog, without changing its renderer. */
    private static float[] ambientFog(ClientLevel level, AtmosphereClientCache.Cell cell) {
        int x = cell.x()*4+2, y = Mth.clamp(cell.y()*4+2, level.getMinBuildHeight(), level.getMaxBuildHeight()-1), z = cell.z()*4+2;
        var chunk = level.getChunkSource().getChunk(x >> 4, z >> 4, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false);
        if (chunk == null) return new float[]{0,0,0};
        int rgb = chunk.getNoiseBiome(x>>2,y>>2,z>>2).value().getFogColor();
        float daylight = Mth.clamp(Mth.cos(level.getTimeOfDay(0) * (float)(Math.PI*2))*2+.5f,0,1);
        var color = level.effects().getBrightnessDependentFogColor(Vec3.fromRGB24(rgb),daylight);
        float rain = level.getRainLevel(0), weather = 1-level.getThunderLevel(0)*.5f;
        float rg = (1-rain*.5f)*weather, blue = (1-rain*.4f)*weather;
        return new float[]{(float)color.x*rg,(float)color.y*rg,(float)color.z*blue};
    }

    /** Unchanged old bright vector diagnostic, opt-in only. */
    private static void debug(MomentumTracers sample, Minecraft game, ClientLevel level) {
        var setting = game.options.particles().get();
        if (setting == ParticleStatus.MINIMAL) return;
        var here = MomentumTracers.cell(game.player.blockPosition());
        var random = level.random;
        for (var flow : sample.flows()) {
            var cell = sample.center().offset(flow.dx(), flow.dy(), flow.dz());
            if (Math.abs(cell.getX() - here.getX()) > 1 || Math.abs(cell.getY() - here.getY()) > 1
                    || Math.abs(cell.getZ() - here.getZ()) > 1) continue;
            if (setting == ParticleStatus.DECREASED && random.nextBoolean()) continue;
            double x = 4.0 * cell.getX() + random.nextDouble() * 4;
            double y = 4.0 * cell.getY() + random.nextDouble() * 4;
            double z = 4.0 * cell.getZ() + random.nextDouble() * 4;
            var block = BlockPos.containing(x, y, z);
            if (!level.hasChunkAt(block) || level.getBlockState(block).isCollisionShapeFullBlock(level, block)) continue;
            double magnitude = Math.sqrt(flow.x()*flow.x() + flow.y()*flow.y() + flow.z()*flow.z());
            if (magnitude == 0) continue;
            double scale = 0.24 / Math.sqrt(magnitude);
            var particle = game.particleEngine.createParticle(ParticleTypes.END_ROD, x, y, z, 0, 0, 0);
            if (particle != null) {
                particle.setParticleSpeed(flow.x()*scale, flow.y()*scale, flow.z()*scale);
                particle.setLifetime(14);
                particle.scale(0.55f);
            }
        }
    }
}
