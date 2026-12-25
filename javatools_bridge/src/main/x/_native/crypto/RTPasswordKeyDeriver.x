import libcrypto.Algorithm;
import libcrypto.Algorithm.Category;
import libcrypto.CryptoKey;
import libcrypto.NamedPassword;
import libcrypto.Password;
import libcrypto.PasswordKeyDeriver;

/**
 * The native [PasswordKeyDeriver] [Algorithm] implementation.
 */
service RTPasswordKeyDeriver(String name)
        implements Algorithm, PasswordKeyDeriver {

    construct(String name, Object factory) {
        this.name    = name;
        this.factory = factory;
    }

    /**
     * The native factory.
     */
    private Object factory;

    // ----- Algorithm API -------------------------------------------------------------------------

    @Override
    Category category.get() = KeyDerivation;

    @Override
    Int blockSize.get() = 0;

    @Override
    conditional Int|Int[] keyRequired() = False;

    @Override
    PasswordKeyDeriver allocate(CryptoKey? key) {
        if (key != Null) {
            throw new IllegalArgument("Key is not used");
        }

        return &this.maskAs(PasswordKeyDeriver);
    }

    // ----- PasswordKeyDeriver API ----------------------------------------------------------------

    @Override
    @RO Algorithm algorithm.get() = &this.maskAs(Algorithm);

    @Override
    Byte[] derive(Password password, Byte[] salt, Int iterations, Int length) =
        deriveKey(factory, resolvePassword(password), salt, iterations, length);

    @Override
    Boolean verify(Byte[] expected, Password password, Byte[] salt, Int iterations) =
        verifyKey(factory, resolvePassword(password), salt, iterations, expected);

    private String resolvePassword(Password password) {
        // resolve the password in the service that has access to the keystore's masked passwords
        String text;
        if (password.is(String)) {
            text = password;
        } else if (NamedPassword named := &password.revealAs(NamedPassword)) {
            text = named.password;
        } else if (!(text := password.isVisible())) {
            throw new IllegalArgument("Inaccessible password");
        }

        return text;
    }

    // ----- native methods ------------------------------------------------------------------------

    private Byte[] deriveKey(Object factory, String password, Byte[] salt, Int iterations,
                             Int length) {TODO("Native");}

    private Boolean verifyKey(Object factory, String password, Byte[] salt, Int iterations,
                              Byte[] expected) {TODO("Native");}
}
