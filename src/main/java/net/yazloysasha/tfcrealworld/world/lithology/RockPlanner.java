package net.yazloysasha.tfcrealworld.world.lithology;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import net.dries007.tfc.world.region.ChooseRocks;
import net.dries007.tfc.world.settings.RockLayerSettings;
import net.dries007.tfc.world.settings.RockSettings;
import net.minecraft.core.registries.BuiltInRegistries;
import net.yazloysasha.tfcrealworld.TFCRealWorld;
import org.jetbrains.annotations.Nullable;

/**
 * Turns "show rock R at the surface here" into the two numbers TFC's
 * {@code RockLayerSettings.sampleAtLayer(point, layer)} understands.
 * <p>
 * TFC picks a rock by walking its layer graph from a root list chosen by the point's
 * type, using a random stream seeded by the point's seed. For every rock of the map this
 * class searches once per world for (type, depth shift, seeds) such that walking
 * {@code shift} steps down the graph lands on R. Rocks the graph never shows at the top
 * (phyllite, schist and gneiss in TFC's default graph) get a shift of 1-2: the visible
 * surface is a deeper layer of the same chain.
 * <p>
 * Below the surface the layers keep following TFC's own graph from that rock, so nothing
 * about the subsurface is invented: it is whatever TFC/TFG would put under that rock.
 */
public final class RockPlanner {

  /**
   * {@code true}: the layers below the top one continue the chain of the map's rock
   * (consistent sequences, TFC's own graph decides what lies under it).
   * {@code false}: only the top layer comes from the map, deeper layers stay TFC's own
   * for the column, unrelated to the map.
   */
  public static final boolean CONTINUE_CHAIN_BELOW_SURFACE = true;

  /** Skewed block position of the rock being sampled on this thread, set by the mixin. */
  public static final ThreadLocal<int[]> POSITION = ThreadLocal.withInitial(() -> new int[2]);

  public record Plan(int type, int shift, int[] seeds) {}

  private static final int MAX_SHIFT = 4;
  private static final int SEED_SCAN = 20000;
  private static final int MAX_SEEDS = 64;
  private static final int[] TYPES = {
    ChooseRocks.LAND,
    ChooseRocks.VOLCANIC,
    ChooseRocks.UPLIFT,
  };

  /** One planner per loaded world; rebuilt when TFC hands us another settings object. */
  private static volatile @Nullable RockPlanner last;

  private final RockLayerSettings settings;
  @Nullable
  private final LithologyMap map;
  private final Map<String, Plan> plans = new HashMap<>();

  private RockPlanner(RockLayerSettings settings) {
    this.settings = settings;
    this.map = LithologyMap.tryLoad();
    if (map == null) {
      return;
    }
    for (String name : map.rockNames()) {
      final Plan plan = search(name);
      plans.put(name, plan);
      if (plan == null) {
        TFCRealWorld.LOGGER.warn(
          "Rock map: '{}' cannot be reached in this world's rock layers, TFC's own rock is used there",
          name
        );
      } else {
        TFCRealWorld.LOGGER.info(
          "Rock map: {} -> type {}, depth shift {}, {} seeds",
          name,
          plan.type(),
          plan.shift(),
          plan.seeds().length
        );
      }
    }
  }

  public static RockPlanner of(RockLayerSettings settings) {
    final RockPlanner cached = last;
    if (cached != null && cached.settings == settings) {
      return cached;
    }
    synchronized (RockPlanner.class) {
      final RockPlanner again = last;
      if (again != null && again.settings == settings) {
        return again;
      }
      last = new RockPlanner(settings);
      return last;
    }
  }

  /**
   * The rock to use for this column and layer, or {@code null} to keep TFC's own choice.
   * {@code point} is TFC's own value for the column, only used to vary which seed (and so
   * which rocks lie below the surface) is picked.
   */
  @Nullable
  public RockSettings sample(int point, int layer, int x, int z) {
    if (map == null) {
      return null;
    }
    if (!CONTINUE_CHAIN_BELOW_SURFACE && layer > 0) {
      return null;
    }
    if ((point & ChooseRocks.TYPE_MASK) == ChooseRocks.OCEAN) {
      return null; // sea floor stays TFC's
    }
    final String name = map.rockNameAtBlock(x, z);
    if (name == null) {
      return null;
    }
    final Plan plan = plans.get(name);
    if (plan == null) {
      return null;
    }
    final int pick = Math.floorMod(mix(point >> ChooseRocks.TYPE_BITS), plan.seeds().length);
    final int newPoint = (plan.seeds()[pick] << ChooseRocks.TYPE_BITS) | plan.type();
    return settings.sampleAtLayer(newPoint, layer + plan.shift());
  }

  @Nullable
  private Plan search(String target) {
    for (int shift = 0; shift <= MAX_SHIFT; shift++) {
      Plan best = null;
      for (int type : TYPES) {
        final int[] found = new int[MAX_SEEDS];
        int n = 0;
        for (int seed = 1; seed <= SEED_SCAN && n < MAX_SEEDS; seed++) {
          final int point = (seed << ChooseRocks.TYPE_BITS) | type;
          if (target.equals(nameOf(settings.sampleAtLayer(point, shift)))) {
            found[n++] = seed;
          }
        }
        if (n > 0 && (best == null || n > best.seeds().length)) {
          best = new Plan(type, shift, Arrays.copyOf(found, n));
        }
      }
      if (best != null) {
        return best;
      }
    }
    return null;
  }

  /** "tfc:rock/raw/granite" -> "granite"; "minecraft:tuff" -> "tuff". */
  private static String nameOf(RockSettings rock) {
    final String path = BuiltInRegistries.BLOCK.getKey(rock.raw()).getPath();
    final int slash = path.lastIndexOf('/');
    return slash >= 0 ? path.substring(slash + 1) : path;
  }

  private static int mix(int s) {
    s ^= s >>> 16;
    s *= 0x7feb352d;
    s ^= s >>> 15;
    s *= 0x846ca68b;
    s ^= s >>> 16;
    return s;
  }
}
