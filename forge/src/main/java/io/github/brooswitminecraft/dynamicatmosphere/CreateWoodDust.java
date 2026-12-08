package io.github.brooswitminecraft.dynamicatmosphere;

import java.util.List;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import io.github.brooswitminecraft.dynamicatmosphere.mixin.CreateStressAccess;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;

/** Loaded only when Create is installed and a rotation rule is present. */
final class CreateWoodDust {
    static void sample(ForgeAtmospherePrototype runtime, ServerLevel level, LevelChunk chunk,
                       List<RecurringBlockSource> rules) {
        for (var entity : chunk.getBlockEntities().values()) {
            if (entity.isRemoved() || !(entity instanceof KineticBlockEntity part)) continue;
            float speed = part.getSpeed();
            if (!Float.isFinite(speed) || speed == 0) continue;
            var state = part.getBlockState();
            var stress = (CreateStressAccess) part;
            for (var rule : rules) if (rule.matches(state)) {
                double amount = rule.kinetics().yield(speed, stress.dynamicatmosphere$currentStress(),
                    stress.dynamicatmosphere$stressCapacity());
                RecurringSourcePass.emit(runtime, level, part.getBlockPos(), state, rule, amount);
            }
        }
    }

    private CreateWoodDust() {}
}
