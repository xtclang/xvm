/**
 * Represents the ability to cryptographically derive key material from a password and a salt.
 */
interface PasswordKeyDeriver {
    /**
     * The key derivation algorithm.
     */
    @RO Algorithm algorithm;

    /**
     * Derive a key from a password.
     *
     * @param password    the password, encoded as UTF-8 without normalization
     * @param salt        the non-empty salt
     * @param iterations  the iteration count, in the range 1 ..< Int32.MaxValue
     * @param length      the desired key length in bytes, from 1 to Int32.MaxValue / 8
     *
     * @return the derived key bytes
     *
     * @see [RFC 8018 §5.2: PBKDF2](https://www.rfc-editor.org/rfc/rfc8018.html#section-5.2)
     */
    Byte[] derive(Password password, Byte[] salt, Int iterations, Int length);

    /**
     * Verify a password against a previously derived key. The time taken to compare the keys
     * must be independent of their contents.
     *
     * @param expected    the previously derived key, whose size determines how many bytes to derive
     * @param password    the password, encoded as UTF-8 without normalization
     * @param salt        the non-empty salt
     * @param iterations  the iteration count, in the range 1 ..< Int32.MaxValue
     *
     * @return True iff the derived key matches the expected key
     *
     * @throws IllegalArgument  if the key is empty or the arguments are invalid for [derive]
     *
     * @see [Algorithms.passwordKeyDeriverFor]
     */
    Boolean verify(Byte[] expected, Password password, Byte[] salt, Int iterations);
}
