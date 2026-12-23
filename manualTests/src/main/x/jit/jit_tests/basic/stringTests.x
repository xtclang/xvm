package stringTests {

    void run() {

        shouldGetCharArrayForEmptyString();
        shouldGetCharArrayString();
        createStringFromEmptyArray();
        createStringFromArray();
        shouldConcatenateFromEmptyString();
        shouldConcatenateNumber();
    }

    void shouldGetCharArrayForEmptyString() {
        String s     = "";
        Char[] chars = s.chars;
        assert chars.size == 0;
        assert chars.mutability == Constant;
    }

    void shouldGetCharArrayString() {
        String s     = "abcdef";
        Char[] chars = s.chars;
        assert chars.size == s.size;
        assert chars.mutability == Constant;
        assert chars[0] == 'a';
        assert chars[1] == 'b';
        assert chars[2] == 'c';
        assert chars[3] == 'd';
        assert chars[4] == 'e';
        assert chars[5] == 'f';
    }

    void createStringFromEmptyArray() {
        Char[] chars = new Array();
        String s     = new String(chars);
        assert s.empty;
        assert s.size == 0;
        chars.add('a');
        assert chars.size == 1;
        assert s.empty;
        assert s.size == 0;
        assert s == "";
    }

    void createStringFromArray() {
        Char[] chars = new Array();
        chars.add('a');
        chars.add('b');
        chars.add('c');

        String s = new String(chars);
        assert s.size == 3;

        chars.add('d');
        assert chars.size == 4;
        assert s.size == 3;
        assert s == "abc";
    }

    void shouldConcatenateFromEmptyString() {
        String text = "";
        for (Int i : 0..<3) {
            text += "yo";
        }
        assert text == "yoyoyo";
    }

    void shouldConcatenateNumber() {
        Int     i = 123;
        Float64 f = 1.5;
        assert "i=" + i == "i=123";
        assert "f=" + f == "f=1.5";
    }
}
