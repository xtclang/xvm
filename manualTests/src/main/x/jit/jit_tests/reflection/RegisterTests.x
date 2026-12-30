/**
 * Tests for reflection.Register.
 */
class RegisterTests {
    import ecstasy.reflect.Argument;
    import ecstasy.reflect.Register;

    void run() {
        shouldRetainRegisterNumber();
        shouldFormatRegisterArgument();
    }

    void shouldRetainRegisterNumber() {
        Register first = new Register(0);
        Register other = new Register(42);
        assert first.register == 0;
        assert other.register == 42;
    }

    void shouldFormatRegisterArgument() {
        val arg = new Argument<Register>(new Register(7));
        assert arg.value.register == 7;
        assert arg.toString() == "#7";
    }
}
