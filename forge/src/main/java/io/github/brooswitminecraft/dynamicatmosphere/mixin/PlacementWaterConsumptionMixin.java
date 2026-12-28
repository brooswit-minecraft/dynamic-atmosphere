package io.github.brooswitminecraft.dynamicatmosphere.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.brooswitminecraft.dynamicatmosphere.WaterConsumptionHooks;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.context.UseOnContext;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Resolve exact consumed-water receipts at NeoForge's real captured item-placement decision. */
@Mixin(value=CommonHooks.class, remap=false)
abstract class PlacementWaterConsumptionMixin {
    @WrapMethod(method="onPlaceItemIntoWorld")
    private static InteractionResult dynamicAtmosphere$placement(UseOnContext context,Operation<InteractionResult> original) {
        return WaterConsumptionHooks.placement(context.getLevel(),() -> original.call(context));
    }

    @WrapOperation(method="onPlaceItemIntoWorld", at=@At(value="INVOKE",
        target="Lnet/neoforged/neoforge/event/EventHooks;onBlockPlace(Lnet/minecraft/world/entity/Entity;Lnet/neoforged/neoforge/common/util/BlockSnapshot;Lnet/minecraft/core/Direction;)Z"))
    private static boolean dynamicAtmosphere$placeDecision(Entity player,BlockSnapshot snapshot,Direction side,
                                                           Operation<Boolean> original) {
        boolean canceled=original.call(player,snapshot,side);
        WaterConsumptionHooks.placementDecision(canceled);
        return canceled;
    }

    @WrapOperation(method="onPlaceItemIntoWorld", at=@At(value="INVOKE",
        target="Lnet/neoforged/neoforge/event/EventHooks;onMultiBlockPlace(Lnet/minecraft/world/entity/Entity;Ljava/util/List;Lnet/minecraft/core/Direction;)Z"))
    private static boolean dynamicAtmosphere$multiPlaceDecision(Entity player,List<BlockSnapshot> snapshots,Direction side,
                                                                Operation<Boolean> original) {
        boolean canceled=original.call(player,snapshots,side);
        WaterConsumptionHooks.placementDecision(canceled);
        return canceled;
    }
    @WrapOperation(method="onPlaceItemIntoWorld", at=@At(value="INVOKE",
        target="Lnet/neoforged/neoforge/common/util/BlockSnapshot;restore(I)Z"))
    private static boolean dynamicAtmosphere$restoredSnapshot(BlockSnapshot snapshot,int flags,Operation<Boolean> original) {
        return WaterConsumptionHooks.restorePlacementSnapshot(snapshot,() -> original.call(snapshot,flags));
    }
}
