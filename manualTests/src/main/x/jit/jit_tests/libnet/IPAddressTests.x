import net.IPAddress;

class IPAddressTests {
    void run() {
        shouldParseIPv4Loopback();
    }

    void shouldParseIPv4Loopback() {
        IPAddress address = new IPAddress("127.0.0.1");
        assert address.version == 4;
        assert address.loopback;
    }
}
