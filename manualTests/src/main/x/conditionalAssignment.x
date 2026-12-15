/**
 * A conditional assignment computes its left side only when the condition is True: on False,
 * "chars[offset++] := next()" leaves "offset" as it was, and "chars[index()] := next()" doesn't
 * call "index()".
 * Run: ./gradlew :manualTests:runOne -PtestName=TestConditionalAssignment
 */
module TestConditionalAssignment {
    import ecstasy.io.CharArrayReader;
    import ecstasy.io.Reader;

    void run() {
        new Probe().verify();
        verifyReader();
    }

    /**
     * Reader.nextChars() reads with "chars[offset++] := next()", and returns the number of
     * characters it read.
     */
    void verifyReader() {
        Reader reader = new CharArrayReader("abc");
        Char[] chars  = new Char[10](_ -> '-');
        assert reader.nextChars(chars, 0, 10) == 3;
        assert chars[0] == 'a' && chars[2] == 'c' && chars[3] == '-';
        assert reader.nextChars(chars, 0, 10) == 0;
    }

    class Holder {
        Char value = '-';
    }

    class Probe {
        Char[] chars   = new Char[2](_ -> '-');
        Int    offset  = 0;
        Int    indexes = 0;
        Holder held    = new Holder();
        Int    holders = 0;

        conditional Char next(Boolean found) {
            if (found) {
                return True, 'x';
            }
            return False;
        }

        conditional (Char, Int) pair(Boolean found) {
            if (found) {
                return True, 'y', 7;
            }
            return False;
        }

        Int index() {
            ++indexes;
            return 1;
        }

        Holder holder() {
            ++holders;
            return held;
        }

        void verify() {
            // the condition of an "if"
            if (chars[offset++] := next(False)) {
                assert False;
            }
            assert offset == 0;

            if (chars[offset++] := next(True)) {
                assert offset == 1 && chars[0] == 'x';
            } else {
                assert False;
            }

            // a statement of its own
            chars[index()] := next(False);
            assert indexes == 0 && chars[1] == '-';

            chars[index()] := next(True);
            assert indexes == 1 && chars[1] == 'x';

            // a property of a computed target
            holder().value := next(False);
            assert holders == 0 && held.value == '-';

            holder().value := next(True);
            assert holders == 1 && held.value == 'x';

            // several l-values, one of them computed
            Int count = 0;
            if ((chars[offset++], count) := pair(False)) {
                assert False;
            }
            assert offset == 1 && count == 0;

            if ((chars[offset++], count) := pair(True)) {
                assert offset == 2 && chars[1] == 'y' && count == 7;
            } else {
                assert False;
            }
        }
    }
}
