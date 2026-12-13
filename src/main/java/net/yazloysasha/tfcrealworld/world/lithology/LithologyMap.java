package net.yazloysasha.tfcrealworld.world.lithology;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.awt.image.Raster;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import net.dries007.tfc.world.region.Units;
import net.minecraft.util.Mth;
import net.yazloysasha.tfcrealworld.TFCRealWorld;
import net.yazloysasha.tfcrealworld.config.TFCRealWorldConfig;
import net.yazloysasha.tfcrealworld.util.profile.ProfileManager;
import org.jetbrains.annotations.Nullable;

/**
 * {@code maps/rocks.png} (palette index per pixel, 0 = no data) + {@code rocks.json}
 * (rock name by palette index, null = no rock). The image lies over the same world
 * tile as the profile's other maps, so it uses the profile's projection.
 * <p>
 * Only names live here; which TFC layer chain shows a rock is {@link RockPlanner}'s job.
 */
public final class LithologyMap {

  public static final String MAP_NAME = "rocks";
  public static final String LEGEND_FILE = "rocks.json";

  /** Rock boundaries are shifted by smooth noise so they are not pixel-sized steps. */
  private static final double WARP_AMPLITUDE_BLOCKS = 48.0;
  private static final double WARP_WAVELENGTH_BLOCKS = 160.0;

  private final int width;
  private final int height;
  private final byte[] indices;
  private final String[] names;
  private final double tileRadiusGridX;
  private final double tileRadiusGridZ;
  private final double centerX;
  private final double centerZ;
  private final double scaleX;
  private final double scaleZ;

  private LithologyMap(
    int horizontalScale,
    int verticalScale,
    int width,
    int height,
    byte[] indices,
    String[] names
  ) {
    this.width = width;
    this.height = height;
    this.indices = indices;
    this.names = names;
    this.tileRadiusGridX = horizontalScale / (double) Units.GRID_WIDTH_IN_BLOCK;
    this.tileRadiusGridZ = verticalScale / (double) Units.GRID_WIDTH_IN_BLOCK;
    this.centerX = width / 2.0;
    this.centerZ = height / 2.0;
    this.scaleX = width / (2.0 * tileRadiusGridX);
    this.scaleZ = height / (2.0 * tileRadiusGridZ);
  }

  /** The configured profile's rock map, or {@code null} if the profile has no {@code rocks.json}. */
  @Nullable
  public static LithologyMap tryLoad() {
    final String profileId = TFCRealWorldConfig.MAP_PROFILE.get();
    try {
      final String[] names = readLegend(profileId);
      if (names == null) {
        return null;
      }
      try (InputStream stream = ProfileManager.getMapStream(profileId, MAP_NAME)) {
        if (stream == null) {
          throw new IllegalStateException(
            "Profile " + profileId + " has " + LEGEND_FILE + " but no maps/rocks.png"
          );
        }
        final BufferedImage image = ImageIO.read(stream);
        if (image == null || image.getRaster().getNumBands() != 1) {
          throw new IllegalStateException(
            "maps/rocks.png must be an indexed (palette) or 8-bit grayscale PNG"
          );
        }
        final int w = image.getWidth();
        final int h = image.getHeight();
        final byte[] indices = copyIndices(image, w, h);
        for (byte b : indices) {
          if ((b & 0xFF) >= names.length) {
            throw new IllegalStateException(
              "rocks.png uses palette index " + (b & 0xFF) + " that is not in rocks.json"
            );
          }
        }
        TFCRealWorld.LOGGER.info(
          "Rock map loaded for profile {}: {}x{} px, {} rock names",
          profileId,
          w,
          h,
          names.length - 1
        );
        return new LithologyMap(
          TFCRealWorldConfig.HORIZONTAL_SCALE.get(),
          TFCRealWorldConfig.VERTICAL_SCALE.get(),
          w,
          h,
          indices,
          names
        );
      }
    } catch (IOException e) {
      throw new IllegalStateException("Failed to read the rock map of " + profileId, e);
    }
  }

  @Nullable
  private static String[] readLegend(String profileId) throws IOException {
    try (InputStream s = ProfileManager.getProfileFileStream(profileId, LEGEND_FILE)) {
      if (s == null) {
        return null;
      }
      final JsonArray array = JsonParser.parseReader(
        new InputStreamReader(s, StandardCharsets.UTF_8)
      ).getAsJsonArray();
      final String[] names = new String[array.size()];
      for (int i = 0; i < names.length; i++) {
        final JsonElement e = array.get(i);
        names[i] = e.isJsonNull() ? null : e.getAsString();
      }
      return names;
    }
  }

  /** Reuses the decoded 8-bit raster when possible; large maps are tens of megabytes. */
  private static byte[] copyIndices(BufferedImage image, int w, int h) {
    if (
      image.getType() == BufferedImage.TYPE_BYTE_INDEXED &&
      image.getRaster().getDataBuffer() instanceof DataBufferByte buffer &&
      buffer.getData().length == w * h
    ) {
      return buffer.getData();
    }
    final Raster raster = image.getRaster();
    final byte[] out = new byte[w * h];
    final int[] row = new int[w];
    for (int z = 0; z < h; z++) {
      raster.getSamples(0, z, w, 1, 0, row);
      for (int x = 0; x < w; x++) {
        out[z * w + x] = (byte) row[x];
      }
    }
    return out;
  }

  /** Name of the rock at a block position ({@code null} = no data there). */
  @Nullable
  public String rockNameAtBlock(double blockX, double blockZ) {
    final double f = 1.0 / WARP_WAVELENGTH_BLOCKS;
    final double wx =
      blockX + (noise(blockX * f, blockZ * f, 17) * 2 - 1) * WARP_AMPLITUDE_BLOCKS;
    final double wz =
      blockZ + (noise(blockX * f, blockZ * f, 91) * 2 - 1) * WARP_AMPLITUDE_BLOCKS;
    final double gx = Units.blockToGridExact(wx);
    final double gz = Units.blockToGridExact(wz);

    // Same tiling (mirrored copies of the world tile) as BasePNGNoise.
    final int tileX = (int) Math.floor((gx + tileRadiusGridX) / (2.0 * tileRadiusGridX));
    final int tileZ = (int) Math.floor((gz + tileRadiusGridZ) / (2.0 * tileRadiusGridZ));
    double localX = gx - tileX * 2.0 * tileRadiusGridX;
    double localZ = gz - tileZ * 2.0 * tileRadiusGridZ;
    if (Math.floorMod(tileX + tileZ, 2) != 0) {
      localX = -localX;
    }
    if (Math.floorMod(tileZ, 2) != 0) {
      localZ = -localZ;
    }
    localX = Mth.clamp(localX, -tileRadiusGridX, tileRadiusGridX);
    localZ = Mth.clamp(localZ, -tileRadiusGridZ, tileRadiusGridZ);
    final int px = Mth.clamp((int) Math.round(centerX + localX * scaleX), 0, width - 1);
    final int pz = Mth.clamp((int) Math.round(centerZ + localZ * scaleZ), 0, height - 1);
    return names[indices[pz * width + px] & 0xFF];
  }

  /** Every distinct rock name the legend lists. */
  public List<String> rockNames() {
    final List<String> out = new ArrayList<>();
    for (String n : names) {
      if (n != null && !out.contains(n)) {
        out.add(n);
      }
    }
    return out;
  }

  // --- tiny deterministic value noise for the boundary warp ---

  private static double noise(double x, double z, int salt) {
    final int xi = (int) Math.floor(x);
    final int zi = (int) Math.floor(z);
    double fx = x - xi;
    double fz = z - zi;
    fx = fx * fx * (3 - 2 * fx);
    fz = fz * fz * (3 - 2 * fz);
    final double a = hash(xi, zi, salt);
    final double b = hash(xi + 1, zi, salt);
    final double c = hash(xi, zi + 1, salt);
    final double d = hash(xi + 1, zi + 1, salt);
    return Mth.lerp(fz, Mth.lerp(fx, a, b), Mth.lerp(fx, c, d));
  }

  private static double hash(int x, int z, int salt) {
    int h = x * 374761393 + z * 668265263 + salt * 1274126177;
    h = (h ^ (h >>> 13)) * 1274126177;
    h ^= h >>> 16;
    return (h & 0xFFFFFF) / (double) 0x1000000;
  }
}
