package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.BitSet;
import java.util.List;
import java.util.WeakHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;

/** Rain starts at the lower face of a vapor cell that meets its condensation rule's rain threshold. */
public final class VaporRain {
    public record Rule(CondensationChance curve, FormationCurve formation, double dailyVariation, double multiplier, int cost, double costFraction) {
        static final StreamCodec<RegistryFriendlyByteBuf,Rule> CODEC = StreamCodec.of((buf,r) -> {
            var c = r.curve;
            buf.writeDouble(c.baseLogOdds()); buf.writeDouble(c.fullnessWeight()); buf.writeDouble(c.coolingWeight());
            buf.writeDouble(c.altitudeWeight()); buf.writeDouble(c.humidityWeight()); buf.writeDouble(c.rainThreshold());
            buf.writeBoolean(r.formation != null);
            if (r.formation != null) {
                buf.writeDouble(r.formation.halfChance()); buf.writeDouble(r.formation.fullChance()); buf.writeDouble(r.formation.climateWeight());
            }
            buf.writeDouble(r.dailyVariation); buf.writeDouble(r.multiplier); buf.writeVarInt(r.cost); buf.writeDouble(r.costFraction);
        },buf -> new Rule(new CondensationChance(buf.readDouble(),buf.readDouble(),buf.readDouble(),
            buf.readDouble(),buf.readDouble(),buf.readDouble()),buf.readBoolean() ? new FormationCurve(buf.readDouble(),buf.readDouble(),buf.readDouble()) : null,
            buf.readDouble(),buf.readDouble(),buf.readVarInt(),buf.readDouble()));
    }

    public interface Candidates {
        void collect(Level level, int cellX, int cellZ, int minBlockY, int height, BitSet target);
    }

    public interface Source {
        boolean rains(Level level, BlockPos center, List<Rule> rules);
    }

    private static List<Rule> serverRules = List.of();
    private static List<Rule> clientRules = List.of();
    static final int STEP = AtmosphereGridLayout.CELL_SIZE;
    /** Blocks of terrain above a vapor cell's top face that shelter it as cave air: the depth cave rules use. */
    static final int SHELTER_DEPTH = 8;
    private static Candidates clientCandidates = (level, x, z, minY, height, bits) ->
        bits.set(0, (height + STEP - 1) / STEP);
    private static Source clientSource = (level,center,rules) -> false;
    private static final ThreadLocal<WeakHashMap<Level,Columns>> CACHES = ThreadLocal.withInitial(WeakHashMap::new);

    private static final class Columns {
        long tick = Long.MIN_VALUE;
        List<Rule> rules;
        final Long2ObjectOpenHashMap<BitSet> data = new Long2ObjectOpenHashMap<>();
    }

    static void configure(AtmospherePack.Snapshot pack) {
        serverRules = pack.rules().stream()
            .filter(r -> r.family() == AtmospherePack.Family.ATMOSPHERE_TO_BLOCK && r.material().equals("dynamicatmosphere:vapor")
                && r.target().toString().equals("minecraft:water") && r.exchange() != null && r.exchange().condensation() != null)
            .map(r -> new Rule(r.exchange().condensation(),r.exchange().formationCurve(),r.exchange().dailyVariation(),r.chance(),r.cost(),r.capacityCost())).toList();
    }

    static List<Rule> rules() { return serverRules; }
    public static void clientRules(List<Rule> rules) { clientRules = List.copyOf(rules); }
    public static void clientCandidates(Candidates candidates) { clientCandidates = candidates; }
    public static void clientSource(Source source) { clientSource = source; }

    /** Strongest eligible per-check water formation probability for the client-visible cell. */
    public static double formationChance(Level level, BlockPos center, int amount, int capacity) {
        if (amount <= 0 || capacity <= 0 || level.dimensionType().ultraWarm()) return 0;
        double best = 0;
        for (var r : clientRules) {
            if (amount < Math.max(r.cost,Math.round(r.costFraction*capacity))) continue;
            best = Math.max(best,r.multiplier*r.curve.formationAt(level,center,(double)amount/capacity,r.dailyVariation,r.formation));
        }
        return best;
    }

    public static boolean qualifies(Level level, BlockPos center, int amount, int capacity, List<Rule> rules) {
        if (amount <= 0 || capacity <= 0) return false;
        for (var r : rules) {
            if (amount < Math.max(r.cost,Math.round(r.costFraction*capacity))) continue;
            if (!Double.isFinite(r.curve.rainThreshold())) continue;
            double chance = r.multiplier*r.curve.at(level,center,(double)amount/capacity,r.dailyVariation);
            if (chance > 0 && chance >= r.curve.rainThreshold()) return true;
        }
        return false;
    }

    static BitSet layers(Level level, int x, int z) {
        var rules = level.isClientSide ? clientRules : serverRules;
        var cache = CACHES.get().computeIfAbsent(level, ignored -> new Columns());
        if (cache.tick != level.getGameTime() || cache.rules != rules) {
            cache.data.clear();
            cache.tick = level.getGameTime();
            cache.rules = rules;
        }
        int cx = Math.floorDiv(x,STEP), cz = Math.floorDiv(z,STEP);
        long key = ChunkPos.asLong(cx,cz);
        var bits = cache.data.get(key);
        if (bits != null) return bits;
        bits = new BitSet();
        if (!rules.isEmpty() && !level.dimensionType().ultraWarm()) {
            int minY = level.getMinBuildHeight();
            if (level instanceof ServerLevel server) {
                DynamicAtmosphereMod.vaporRainCandidates(server, cx, cz, minY, level.getHeight(), bits);
            } else {
                clientCandidates.collect(level, cx, cz, minY, level.getHeight(), bits);
            }
            var pos = new BlockPos.MutableBlockPos();
            int surface = bits.isEmpty() ? minY : level.getHeight(Heightmap.Types.WORLD_SURFACE, cx*STEP+STEP/2, cz*STEP+STEP/2);
            for (int layer = bits.nextSetBit(0); layer >= 0; layer = bits.nextSetBit(layer + 1)) {
                if (sheltered(minY+(layer+1)*STEP, surface)) {
                    bits.clear(layer);
                    continue;
                }
                pos.set(cx*STEP+STEP/2, minY+layer*STEP+STEP/2, cz*STEP+STEP/2);
                boolean wet = level instanceof ServerLevel server
                    ? DynamicAtmosphereMod.vaporRainAt(server,pos,rules) : clientSource.rains(level,pos,rules);
                if (!wet) bits.clear(layer);
            }
        }
        cache.data.put(key,bits);
        return bits;
    }

    /**
     * Cave vapor stays fog: a cell whose top face sits at least {@link #SHELTER_DEPTH} blocks below the
     * column's surface never starts local rain (or the lightning that follows it).
     */
    static boolean sheltered(int cellTopY, int surfaceY) {
        return cellTopY <= surfaceY - SHELTER_DEPTH;
    }

    private VaporRain() {}
}
