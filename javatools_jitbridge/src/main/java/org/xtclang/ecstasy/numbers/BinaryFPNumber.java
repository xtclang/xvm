package org.xtclang.ecstasy.numbers;

/**
 * Native BinaryFPNumber wrapper.
 */
public abstract class BinaryFPNumber extends FPNumber {
    /**
     * @param bits  the raw 32-bit binary floating-point encoding, left-aligned in an int
     *
     * @return zero for either zero, otherwise the sign of the encoding, including NaNs
     */
    public static int $signum(int bits) {
        return (bits & Integer.MAX_VALUE) == 0 ? 0 : bits < 0 ? -1 : 1;
    }
}
