package net.yazloysasha.tfcrealworld.mixin.world.chunkdata;

import net.dries007.tfc.world.chunkdata.RegionChunkDataGenerator;
import net.dries007.tfc.world.layer.framework.Area;
import net.dries007.tfc.world.settings.RockLayerSettings;
import net.dries007.tfc.world.settings.RockSettings;
import net.yazloysasha.tfcrealworld.world.lithology.RockPlanner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Takes the rock shown at the surface from the profile's rock map. Without a map
 * (or where it has no data) TFC's own rocks are untouched. The target is a record,
 * so this mixin keeps no state of its own: everything lives in {@link RockPlanner}.
 */
@Mixin(value = RegionChunkDataGenerator.class, remap = false)
public class LithologyChunkDataMixin {

  /** Remembers the skewed block position TFC samples its rock layer at. */
  @Redirect(
    method = "generateRock(IIIILnet/dries007/tfc/world/chunkdata/ChunkRockDataCache;Ljava/util/List;)Lnet/dries007/tfc/world/settings/RockSettings;",
    at = @At(value = "INVOKE", target = "Lnet/dries007/tfc/world/layer/framework/Area;get(II)I")
  )
  private int tfcrealworld$rememberPosition(Area area, int x, int z) {
    final int[] position = RockPlanner.POSITION.get();
    position[0] = x;
    position[1] = z;
    return area.get(x, z);
  }

  @Redirect(
    method = "generateRock(IIIILnet/dries007/tfc/world/chunkdata/ChunkRockDataCache;Ljava/util/List;)Lnet/dries007/tfc/world/settings/RockSettings;",
    at = @At(
      value = "INVOKE",
      target = "Lnet/dries007/tfc/world/settings/RockLayerSettings;sampleAtLayer(II)Lnet/dries007/tfc/world/settings/RockSettings;"
    )
  )
  private RockSettings tfcrealworld$rockFromMap(
    RockLayerSettings settings,
    int point,
    int layer
  ) {
    final int[] position = RockPlanner.POSITION.get();
    final RockSettings rock = RockPlanner.of(settings).sample(
      point,
      layer,
      position[0],
      position[1]
    );
    return rock != null ? rock : settings.sampleAtLayer(point, layer);
  }
}
