package forge.interfaces;

import java.nio.ByteBuffer;

/**
 * Where a decoded image goes. A type of its own and not a BiFunction: the iOS build renames java.util.function in the jars
 * and then compiles the iOS module against them once more.
 */
@FunctionalInterface
public interface PixelBuffer {
    /** The buffer for an image of this size: four bytes for each pixel. */
    ByteBuffer apply(int width, int height);
}
