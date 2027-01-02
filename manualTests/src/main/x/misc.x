module TestMisc {
    @Inject Console console;

    void run() {
        console.print("hello world!");

        testBools();
        testEqualityChains();
        testChars();
        testInts();
        testStrings();
        testCast();
        testTernary();
        testSpaceship();
        testElvis();
        testLoop();
        testSwitchStmt();
        testElseExpr();
        testSwitchExpr();
        testSwitchExpr3();
        testSwitchExpr4();
        testSwitchNatural();
        testSwitchNatural2();
        testStmtExpr();
        testAssignOps();

        testAssertTrue();
        testAssertTrueExpr();
        testAssertFalseExpr();
        testAssertDecl();

        testInterval();
        testException();
        testConditional();
        testConditionalAssignment();
        testConditionalFunctionConversion();
        testConditionalTernaryAssignment();
        testBind();
        testNativeTuple();
        testConstants();
        testImport();
        testRecursiveType();
        testChild();
        testSideEffects();

        countdown();

        testEnums();
        testConcurrentEnumInitialization();
        testCircularInitialization();
        testImplicitlyAbstract();
        testPotentiallyAmbiguous();
        testNarrowedReturnWithMixin();
        testConstructionDispatch();
    }

    void testInts() {
        console.print("\n** testInts()");

        Int a0 = -1217;
        Int a = -a0;
        Int b = 3;
        console.print("a=" + a);
        console.print("b=" + b);

        console.print("a + b = "   + (a + b));
        console.print("a - b = "   + (a - b));
        console.print("a * b = "   + (a * b));
        console.print("a / b = "   + (a / b));
        console.print("a % b = "   + (a % b));
        console.print("a & b = "   + (a & b));
        console.print("a | b = "   + (a | b));
        console.print("a ^ b = "   + (a ^ b));
        console.print("a << b = "  + (a << b));
        console.print("a >> b = "  + (a >> b));
        console.print("a >>> b = " + (a.toInt64() >>> b));

        console.print("\n** pre/post inc/dec");
        console.print("a   = " + a);
        console.print("a++ = " + a++);
        console.print("a   = " + a);
        console.print("++a = " + ++a);
        console.print("a   = " + a);
        console.print("a-- = " + a--);
        console.print("a   = " + a);
        console.print("--a = " + --a);
        console.print("a   = " + a);
    }

    void testBools() {
        console.print("\n** testBools()");

        console.print("!True=" + !True);
        console.print("!False=" + !False);

        Boolean a = True;
        Boolean b = False;
        console.print("a=" + a);
        console.print("b=" + b);
        console.print("!a=" + !a);
        console.print("!b=" + !b);
        console.print("~a=" + ~a);
        console.print("~b=" + ~b);
    }

    void testEqualityChains() {
        console.print("\n** testEqualityChains()");

        for (Int left : [0, 3]) {
            for (Int right : [0, 3]) {
                Boolean expected = left == 3 && right == 3;
                Boolean actual = left == 3 == right;
                assert actual == expected;

                if (left == 3 == right) {
                    assert expected;
                } else {
                    assert !expected;
                }
                if (!(left == 3 == right)) {
                    assert !expected;
                } else {
                    assert expected;
                }
            }
        }

        for (Int? left : [Null, 3]) {
            for (Int? right : [Null, 3]) {
                Boolean expected = left == Null && right == Null;
                Boolean actual = left == Null == right;
                assert actual == expected;

                if (left == Null == right) {
                    assert expected;
                } else {
                    assert !expected;
                }
                if (!(left == Null == right)) {
                    assert !expected;
                } else {
                    assert expected;
                }
            }
        }
    }

    void testChars() {
        console.print("\n** testChars()");

        Char[] chars = "1aA!\n$£€".toCharArray();
        for (Char ch : chars) {
            String dec = "";
            if (Int value := ch.decimalValue()) {
                dec = $"\'{value}\'";
            }

            console.print($|char {ch.toSourceString()}, unicode={ch.unicode}, cat={ch.category},\
                             | lower={ch.lowercase.toSourceString()}, upper={ch.uppercase.toSourceString()},\
                             | title={ch.titlecase.toSourceString()}, dec={dec}, num={ch.numericValue}
                             );
        }

        // this also tests the conditional UInt8 to Int conversion
        assert Int n := chars[0].asciiDigit(), n == 1;
        assert !chars[1].asciiDigit();
    }

    void testStrings() {
        console.print("\n** testStrings()");
        assert "abcde"[2] == 'c';

        assert "abcde".substring(0) == "abcde";
        assert "abcde".substring(-5) == "abcde";
        assert "abcde".substring(-99) == "abcde";
        assert "abcde".substring(2) == "cde";
        assert "abcde".substring(-3) == "cde";
        assert "abcde".substring(4) == "e";
        assert "abcde".substring(-1) == "e";
        assert "abcde".substring(5) == "";
        assert "abcde".substring(6) == "";
        assert "abcde".substring(99) == "";

        assert "abcde"[1..2] == "bc";
        assert "abcde"[2..1] == "cb";
        assert "abcde"[1..<2] == "b";
        assert "abcde"[2..<1] == "c";
        assert "abcde"[1>..<2] == "";
        assert "abcde"[2>..<1] == "";
        assert "abcde"[1>..2] == "c";
        assert "abcde"[2>..1] == "b";

        assert "".left(0) == "";
        assert "".left(1) == "";
        assert "".left(-1) == "";
        assert "".right(0) == "";
        assert "".right(1) == "";
        assert "".right(-1) == "";

        assert "hello".left(0) == "";
        assert "hello".left(1) == "h";
        assert "hello".left(7) == "hello";
        assert "hello".left(-1) == "";
        assert "hello".right(0) == "";
        assert "hello".right(1) == "o";
        assert "hello".right(23) == "hello";
        assert "hello".right(-1) == "";

        assert "world".leftJustify(3, '*') == "wor";
        assert "world".leftJustify(4, '*') == "worl";
        assert "world".leftJustify(5, '*') == "world";
        assert "world".leftJustify(6, '*') == "world*";
        assert "world".leftJustify(11, '*') == "world******";
        assert "world".rightJustify(3, '*') == "rld";
        assert "world".rightJustify(4, '*') == "orld";
        assert "world".rightJustify(5, '*') == "world";
        assert "world".rightJustify(6, '*') == "*world";
        assert "world".rightJustify(11, '*') == "******world";
        assert "world".center(3, '*') == "wor";
        assert "world".center(4, '*') == "worl";
        assert "world".center(5, '*') == "world";
        assert "world".center(6, '*') == "world*";
        assert "world".center(11, '*') == "***world***";
    }

    void testCast() {
        console.print("\n** testCast()");

        Int    i = 42;
        Object o = i;
        console.print("o=" + o);
        Int    n = o.as(Int);
        console.print("n=" + n);

        Object o2 = Int:4;
        console.print("o2=" + o2);

        try {
            console.print("i.as(String) should throw " + i.as(String));
        } catch (Exception e) {
            console.print("i.as(String) failed correctly: \"" + e.text + '"');
        }
    }

    void testTernary() {
        console.print("\n** testTernary()");

        Int i = 42;
        console.print("i=" + i);
        console.print("i%2=" + (i % 2));

        console.print("i>40?greater:not -> " + (i > 40 ? "greater" : "not greater"));
        console.print("i%2==0?even:odd  -> " + (i % 2 == 0 ? "even" : "odd"));
    }

    void testSpaceship() {
        console.print("\n** testSpaceship()");

        Int a = 42;
        Int b = 45;
        console.print("a=" + a + ", b=" + b + ", a<=>b=" + (a <=> b));
    }

    void testElvis() {
        console.print("\n** testElvis()");

        Int a = 42;
        Int b = 45;
        // this is an error: console.print("a=" + a + ", b=" + b + ", a?:b=" + (a ?: b));

        Int? c = a > 0 ? a : Null;
        console.print("c=" + c + ", b=" + b + ", c?:b=" + (c ?: b));

        static Int? trustMeItMightNotBeNull() {
            return Null;
        }

        c = trustMeItMightNotBeNull();
        console.print("c=" + c + ", b=" + b + ", c?:b=" + (c ?: b));
    }

    void testElseExpr() {
        console.print("\n** testElseExpr()");

        Int b = 7;
        IntLiteral? a = b > 0 ? Null : 17;
        console.print("a=" + a + ", b=" + b + ", a?.toInt64():b=" + (a?.toInt64():b));
        // [11] VAR #-238, ecstasy:Int64 #2                             // create temp var "#2" to hold the result of the else expression (ok!)
        // [12] VAR #-256, ecstasy:Nullable | ecstasy:IntLiteral #3     // create temp var #3 to hold ... um ... wrong! (wasted)     TODO?
        // [13] MOV #0, #3                                              // ... and here's proof: it's just a one-time-use, read-only copy
        // [14] JMP_NULL #3 :else1                                      // here is the '?' operator (ok!)
        // [15] NVOK_01 #3.to() -> #4                                   // here is the toInt64() (ok!)
        // [16] MOV #4, #2                                              // here's the non-Null result (ok!)
        // [17] JMP :end1                                               // all done; skip the else (ok!)
        // [18] :else1: MOV #1, #2                                      // else: move int to int (ok!)
        // [19] :end1: GP_ADD this:stack, #2, this:stack                // all done; do some string concat (ok!)

        if (b==7) {
            a = 4;
        }
        console.print("a=" + a + ", b=" + b + ", a?.toInt64():b=" + (a?.toInt64():b));
        // [28] VAR #-238, ecstasy:Int64 #5                             // create temp var "#5" to hold the result of the else expression (ok!)
        // [29] VAR #-256, ecstasy:Nullable | ecstasy:IntLiteral #6     // create temp var #6 to hold ... um ... wrong! (wasted)
        // [30] MOV #0, #6                                              // ... and here's proof: it's just a one-time-use, read-only copy
        // [31] JMP_NULL #6 :else2                                      // here is the '?' operator (ok!)
        // [32] NVOK_01 #6.to() -> #7                                   // here is the toInt64() (ok!)
        // [33] MOV #7, #5                                              // here's the non-Null result (ok!)
        // [34] JMP :end2                                               // all done; skip the else (ok!)
        // [35] :else2: MOV #1, #5                                      // else: move int to int (ok!)
        // [36] :end2: GP_ADD this:stack, #5, this:stack                // all done; do some string concat (ok!)
        //
        // Line [33] generates:
        //      Suspicious assignment from: ecstasy:Int64 to: ecstasy:Nullable | ecstasy:IntLiteral
    }

    void testLoop() {
        console.print("\n** testLoop()");

        Int i = 10;
        while (i > 0) {
            console.print(i--);
        }
        console.print("We Have Lift-Off!!!");
    }

    void testSwitchStmt(Int value=4) {
        console.print("\n** testSwitchStmt()");

        switch (value) {
        case 2, 3:
            console.print("2 or 3");
            break;

        case 4..5:
            console.print("4");
            if (value == 4) {
                continue;
            }
            break;

        case 7:
            console.print("7");
            break;

        default:
            console.print("other");
            break;
        }

        Int n = Int64:4294967297;
        switch (n) {
        case 1: assert as "can't be 1";
        case Int64:4294967297: break;
        default: assert as "switch complete miss";
        }

        assert baz(Int64:4294967297) == "many";
        private String baz(Int64 x) {
            console.print($"{x=}");
            switch (x) {
            case 1:  return "1";
            case 2:  return "2";
            default: return "many";
            }
        }

        assert dinero(2) == "1, 2 or 3";
        assert dinero(1000000) == "mucho dinero";
        assert dinero(Int64:4294967297) == "other";
        assert dinero(Int64:4294968296) == "other";
        private String dinero(Int64 x) {
            switch (x) {
            case 1, 2, 3:                 return "1, 2 or 3";
            case 1000, 1000000, 10000000: return "mucho dinero";
            default:                      return "other";
            }
        }
    }

    void testSwitchExpr() {
        console.print("\n** testSwitchExpr()");

        Int i = 0;
        while (i++ < 10) {
            console.print("result for " + i + "=" + switch (i) {
                // default: "other";
                case 2, 3:
                case 4:    "between 2 and 4";
                case 5..6: "between 5 and 6";

                case 7: "sieben";

                default: "other";
            });
        }
    }

    void testSwitchExpr3() {
        console.print("\n** testSwitchExpr3()");

        Int i = 0;
        while (++i < 6) {
            console.print("result for (" + i + "<=>3)=" + switch (i <=> 3) {
                case Lesser:  "less";
                case Equal:   "same";
                case Greater: "more";
            });
        }
    }

    void testSwitchExpr4() {
        console.print("\n** testSwitchExpr4()");

        Int i = 0;
        while (++i < 8) {
            console.print("result for (" + i + "<=>3)=" + switch (i <=> 3, i) {
                case (Lesser, 2):       "less #2";
                case (Lesser, _):       "less";
                case (Equal, 3):        "same #3";
                case (Equal, 4):        "same #4";
                case (Equal, _):        "same";
                case (Greater, 4):      "more #4";
                case (Greater, 2..6):   "more #2..6";
                default:                "default";
            });
        }
    }

    void testSwitchNatural() {
        console.print("\n** testSwitchNatural()");

        assert test(new Point(0, 0)) == "min";
        assert test(new Point(2, 2)) == "between";
        assert test(new Point(4, 4)) == "max";
        assert test(new Point(5, 5)) == "outside";

        static Point MIN = new Point(0, 0);
        static Point MAX = new Point(4, 4);

        static String test(Point p) {
            return switch (p) {
                case MIN: "min";
                case MAX: "max";
                default : MIN < p < MAX ? "between" : "outside";
            };
        }
    }

    static void testSwitchNatural2() {
        static Int classify(Dec value) = switch (value) {
            case 0.0: 0;
            case 1.0: 1;
            default: -1;
        };

        assert classify(0.000) == 0;
        assert classify(1.00) == 1;
        assert classify(0.5) == -1;
    }

    void testStmtExpr() {
        console.print("\n** testStmtExpr()");
        console.print("5+3=" + {return Int:5 + 3;});
    }

    void testAssertTrue() {
        console.print("\n** testAssertTrue()");
        assert True;
        console.print("(done)");
    }

    void testAssertTrueExpr() {
        console.print("\n** testAssertTrueExpr()");
        assert True != False;
        console.print("(done)");
    }

    void testAssertFalseExpr() {
        console.print("\n** testAssertFalseExpr()");
        try {
            assert True == False;
        } catch (IllegalState e) {
            console.print("(done)");
        }
    }

    void testAssertDecl() {
        console.print("\n** testAssertDecl()");
        Int[] array = [1];
        Iterator<Int> iter = array.iterator();
        assert Int i := iter.next();
        console.print("i=" + i);
    }

    void testInterval() {
        console.print("\n** testInterval()");

        Int a = 2;
        Int b = 5;
        Object c = a..b;
        console.print("interval=" + c);

        Interval<Int> r = a+1..b+1;
        console.print("interval=" + r);
    }

    void testException() {
        console.print("\n** testException()");

        Exception e = new Exception("test");
        console.print("e=" + e);

        e = new IllegalArgument("test");
        console.print("e=" + e);
    }

    void testConditional() {
        console.print("\n** testConditional()");
        if (String s := checkPositive(17)) {
            console.print($"should be positive: {s}");
        }

        if (String s := checkPositive(-17)) {
            console.print($"should be negative: {s} (but this cannot happen)");
            assert;
        }

        String s = "negative";
        s := checkPositive(-99);
        console.print($"-99 => {s}");
        s := checkPositive(99);
        console.print($"99 => {s}");

        String? s2 = s.size > 0 ? s : Null;
        if (String s3 ?= s2) {
            console.print($"value is not Null: {s3}");
        } else {
            console.print($"value is Null: {s2}");
            assert;
        }

        static String? foolCompiler(String s) {
            return s;
        }

        s2 = foolCompiler(s2); // reintroduce possibility that s2 is Null

        s ?= s2;
        console.print($"s={s}");

        // this will assert (unless s2 is Null)
        // assert s2?.size>=0, False;

        // this will not assert
        assert s2?.size>=0, True;
    }

    private conditional String checkPositive(Int i) {
        return i < 0 ? False : (True, "positive");
    }

    void testConditionalAssignment() {
        console.print("\n** testConditionalAssignment()");

        new Probe().verify();

        // a tuple supplies a Boolean without generating a conditional jump
        Int i = 0;
        if (i := (False, 1)) {
            assert False;
        }
        assert i == 0;

        // an ordinary method returns both values even on False
        if (i := result(False)) {
            assert False;
        }
        assert i == 0;

        Int[] values = new Int[1](_ -> -1);
        if (values[i++] := (False, i)) {
            assert False;
        }
        assert i == 0 && values[0] == -1;

        // capture the value of i before evaluating the index
        values[i++] := (True, i);
        assert i == 1 && values[0] == 0;

        private (Boolean, Int) result(Boolean ok) {
            return ok, 17;
        }

        // a failed := leaves the final variable available for the next assignment
        assert choose(True,  False) == 17;
        assert choose(False, True)  == 23;
        assert choose(False, False) == -1;

        private Int choose(Boolean first, Boolean second) {
            @Final Int n;
            if (n := result(first)) {
                return n;
            }
            if (n := (second, 23)) {
                return n;
            }
            n = -1;
            return n;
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

    void testConditionalFunctionConversion() {
        console.print("\n** testConditionalFunctionConversion()");

        assert digitOrDefault('x'.asciiDigit) == 42;
        assert digitOrDefault('7'.asciiDigit) == 7;

        static Int digitOrDefault(function conditional UInt8() digit) {
            // on False there is no UInt8 to convert to Int
            Int n = 42;
            n := digit();
            return n;
        }
    }

    void testConditionalTernaryAssignment() {
        console.print("\n** testConditionalTernaryAssignment()");

        assert find(True) == 1;
        assert find(False) == -1;

        static Int find(Boolean first) {
            @Final Int index;
            if (index := first ? "abc".indexOf('b') : "abc".indexOf('x')) {
                return index;
            }

            // on False the final variable is still unassigned
            index = -1;
            return index;
        }
    }

    void testAssignOps() {
        console.print("\n** testAssignOps()");

        Boolean f0 = True;
        Int? n = f0 ? Null : -1;
        n ?:= 4;
        console.print("n=" + n + " (should be 4)");

        private Int? pretendNullable(Int n) { return n; }
        n = pretendNullable(n);

        n ?:= 7;
        console.print("n=" + n + " (should be 4)");

        Boolean f1 = False;
        f1 &&= True;
        console.print("f1=" + f1 + " (should be False)");

        Boolean f2 = False;
        f2 ||= True;
        console.print("f2=" + f2 + " (should be True)");

        Boolean f3 = True;
        f3 &&= False;
        console.print("f3=" + f3 + " (should be False)");

        Boolean f4 = True;
        f4 ||= False;
        console.print("f4=" + f4 + " (should be True)");

        Boolean f5 = True;
        f5 &&= True;
        console.print("f5=" + f5 + " (should be True)");

        Boolean f6 = False;
        f6 ||= False;
        console.print("f6=" + f6 + " (should be False)");
    }

    void testBind() {
        console.print("\n** testBind()");

        foo(y="a", x=3);

        function void (Int) fn1 = &foo(y="a");
        fn1(3);

        function void () fn1b = &fn1(3);
        fn1b();

        function void () fn2 = &foo(y="a", x=3);
        fn2();

        bar(3, z=4, y=2);

        function void (Int, Int) fn3 = &bar(y=2);
        fn3(3, 4);

        function void (Int, Int) fn4 = &bar(3);
        fn4(2, 4);

        // bind all or some of the arguments of a generic function
        String[]              values = ["a", "b"];
        function String ()    first  = &elementAt(values, 0);
        function String (Int) lookup = elementAt(values, _);
        assert first() == "a";
        assert lookup(1) == "b";

        static <T> T elementAt(T[] values, Int index) = values[index];

        // bind native method
        Byte[]                 bytes = #616263;
        function Boolean (Int) find  = bytes.indexOf(#6263, _);
        assert findFrom(find, 1);
        assert !findFrom(find, 2);

        // drops the second return value
        private Boolean findFrom(function Boolean (Int) find, Int startAt) = find(startAt);

        private void foo(Int x = 0, String y = "") {
            console.print($"foo: x={x}, y={y}");
        }

        private void bar(Int x, Int y, Int z = 1) {
            console.print($"bar: x={x}, y={y}, z={z}");
        }
    }

    void testNativeTuple() {
        // exercise tuple packing when the native call returns R_NEXT
        function conditional Int (Int) findChar = "abc".indexOf('b', _);

        Tuple hit  = findChar.invoke((1));
        Tuple miss = findChar.invoke((2));
        assert hit.size == 2 && hit[0] == True && hit[1] == 1;
        assert miss.size == 1 && miss[0] == False;

        // check that the tuple is packed after List.indexOf() returns
        Byte[]                         reversed  = #636261[2..0];
        function conditional Int (Int) findBytes = reversed.indexOf(#6263, _);

        Tuple sliceHit = findBytes.invoke((1));
        assert sliceHit.size == 2 && sliceHit[0] == True && sliceHit[1] == 1;

        // check a non-conditional multi return that looks like conditional
        Float64 value = 1.0;
        function (Boolean, Int, Int) () split = value.split;
        Tuple parts = split.invoke(());
        assert parts.size == 3 && parts[0] == False;
    }

    void testConstants() {
        import ecstasy.collections.Hasher;
        import ecstasy.collections.NaturalHasher;

        console.print("\n** testConstants()");

        IntLiteral lit = 42;
        console.print("lit=" + lit);

        Point point1 = new Point(0, 2);
        console.print($"point1={point1} hypo={point1.hypo}");

        NamedPoint point2 = new NamedPoint("top-left", 1, 0);
        console.print($"point2={point2} hypo={point2.hypo}");

        Hasher<Point>      hasherP = new NaturalHasher<Point>();
        Hasher<NamedPoint> hasherN = new NaturalHasher<NamedPoint>();

        assert Point.hashCode(point1)      == Point.hashCode(point2);
        assert Point.hashCode(point1)      == hasherP.hashOf(point1);
        assert Point.hashCode(point2)      == hasherP.hashOf(point2);
        assert NamedPoint.hashCode(point2) == hasherN.hashOf(point2);

        Point point3 = point2;

        assert point1 == point3;
        assert Point.equals(point1, point3);
        assert point1 <=> point3 == Equal;
        assert Point.compare(point1, point3) == Equal;

        AnyValue foo = new AnyValue(1, "foo");
        AnyValue bar = new AnyValue(1, "bar");
        assert foo == bar;

        Hasher<String> hasherS = new NaturalHasher();
        String         s       = "hello";
        assert hasherS.hashOf(s) == String.hashCode(s);

        Hasher<Double> hasherD = new NaturalHasher();
        Double d = 1.2;
        assert hasherD.hashOf(d) == Double.hashCode(d);
    }

    const Point(Int x, Int y) {
        @Lazy(() -> x*x + y*y) Int hypo;
    }

    const NamedPoint(String name, Int x, Int y)
            extends Point(2*y, x + 1) {
        @Override
        Int estimateStringLength() {
            return super() + name.size;
        }

        @Override
        Appender<Char> appendTo(Appender<Char> buf) {
            name.appendTo(buf.add('('));
            x.appendTo(buf.addAll(": x="));
            y.appendTo(buf.addAll(", y="));
            return buf.add(')');
        }
    }

    const AnyValue(Int key, String value) {
        @Override
        static <CompileType extends AnyValue> Boolean equals(CompileType value1, CompileType value2) {
            return value1.key == value2.key;
        }

        @Override
        static <CompileType extends AnyValue> Ordered compare(CompileType value1, CompileType value2) {
            return value1.key <=> value2.key;
        }
    }

    void testImport() {
        console.print("\n** testImport()");

        import Int as Q;
        Q x = 42;
        console.print("x=" + x);
    }

    void testRecursiveType() {
        console.print("\n** testRecursiveType()");

        typedef (Nullable | Int | List<Manifold>) as Manifold;

        Manifold m1 = 9;
        Manifold m2 = [m1];
        Manifold m3 = [m2];

        console.print(m1);
        console.print(m2);
        console.print(m3);

        console.print(report(m3));

        static String report(Manifold m) {
            if (m == Null) {
                return "Null";
            }
            if (m.is(Int)) {
                return "Integer";
            }
            return $"array of {report(m[0])}";
        }
    }

    void testChild() {
        console.print("\n** testChild()");

        Order order = new Order("Order-17");
        console.print("order=" + order);

        Order.OrderLine line = order.addLine("item-5");
        console.print("line=" + line);

        order = new EnhancedOrder("Order-18");
        line = order.addLine("item-6");
        console.print("line=" + line);
    }

    class Order(String id) {
        Int lineCount;

        @Override
        String toString() {
            return id;
        }

        OrderLine addLine(String descr) {
            return new OrderLine(++lineCount, descr);
        }

        class OrderLine(Int lineNumber, String descr) {
            @Override
            String toString() {
                return this.Order.toString() + ": " + descr;
            }
        }
    }

    class EnhancedOrder(String id)
            extends Order(id) {
        @Override
        class OrderLine(Int lineNumber, String descr) {
            @Override
            String toString() {
                return this.EnhancedOrder.toString() +
                    ": " + lineNumber + ") " + descr;
            }
        }
    }

    void testSideEffects() {
        console.print("** testSideEffects()");

        // tuple
        {
            @Volatile Int x = 3;
            function Int() fn = () -> (x, ++x)[0];
            assert fn() == 3 as "tuple side-effect";
        }

        // invoke
        {
            @Volatile Int x = 3;
            function Int() fn = () -> x.minOf(++x);
            assert fn() == 3 as "invoke side-effect";
        }

        // new
        {
            static const Point(Int x, Int y);

            @Volatile Int x = 3;
            function Int() fn = () -> (new Point(x, ++x)).x;
            assert fn() == 3 as "new side-effect";
        }

        // cmp
        {
            @Volatile Int x = 3;
            function Boolean() fn = () -> (x < ++x);
            assert fn() as "cmp side-effect";
        }

        // cmp2
        {
            @Volatile Int x = 3;
            function Boolean() fn = () -> (++x < ++x);
            assert fn() as "cmp2 side-effect";
        }

        // cmp chain
        {
            @Volatile Int x = 3;
            function Boolean() fn = () -> x <= 3 < ++x;
            assert fn() as "cmpChain side-effect";
        }

        // relOp
        {
            @Volatile Int x = 3;
            function Int() fn = () -> x + ++x;
            assert fn() == 7 as "relOp side-effect";
        }

        // list
        {
            @Volatile Int x = 3;
            function Int() fn = () -> [x, ++x, ++x][0];
            assert fn() == 3 as "list side-effect";
        }

        // map
        {
            @Volatile Int x = 3;
            function Int?() fn = () -> Map<String, Int>:["a"=x, "b"=++x, "c"=++x].getOrNull("a");
            assert fn() == 3 as "map side-effect";
        }

        // unpack
        {
            @Volatile Int x = 3;
            function (Int, Int)() fn = () -> (x, ++x);
            assert fn() == 3 as "unpacked side-effect";
        }

        // return a register
        {
            static (Int, Int) fn(Int x) {
                return x, x++;
            }
            (Int x, Int y) = fn(3);
            assert x == 3 as "return side-effect";
        }

        // return a property
        {
            static class TestP(Int x) {
                (Int, Int) fn() {
                    return x, ++x;
                }
            }
            (Int x, Int y) = new TestP(3).fn();
            assert x == 3 as "return side-effect";
        }

        // return an assignment
        {
            static class TestA(Int x) {
                (Int, Int) fn() {
                    return x, (x <- 7);
                }
            }

            (Int x, Int y) = new TestA(3).fn();
            assert x == 3 as "return side-effect";
        }

        // return a var
        {
            static (Int, Int) fn() {
                function void (Int) log = (Int v) -> {};

                @Watch(log) Int x = 3;
                return x, x++;
            }
            (Int x, Int y) = fn();
            assert x == 3 as "return side-effect";
        }
    }

    void countdown() {
        console.print("Countdown!");
        for (Int i : 10..1) {
            console.print($"{i} ...");
        }
        console.print("We have lift-off!");
    }

    void testEnums() {
        enum Color {Red, Green, Blue}

        Color c1 = Red;
        assert Color c2 := c1.next();
        assert Color c3 := c2.next();
        assert !(Color c4 := c3.next());

        Color color = Red;
        Int   count = 0;
        do {
            ++count;
        } while (color := color.next());
        assert count == 3;

        val e = color.enumeration;
        assert e.count == 3;
        assert e.name == "Color";
        assert e.names.size == 3;
        assert e.names.contains("Red");
        assert e.values.size == 3;
        assert e.values.contains(Green);
        assert e.byName["Blue"] == Blue;
    }

    void testConcurrentEnumInitialization() {
        enum Status(Int code) {OK(200), NotFound(404)}

        service Reader {
            Int read() = Status.values[0].code;
        }

        Reader[]      readers = new Reader[8](_ -> new Reader());
        Future<Int>[] results = new Future[];
        for (Reader reader : readers) {
            @Future Int result = reader.read();
            results.add(&result);
        }

        for (Future<Int> result : results) {
            assert result.get() == 200;
        }
    }

    void testCircularInitialization() {
        try {
            String value = first();
            assert as "Failed to throw circular initialization exception";
        } catch (IllegalState e) {
            assert String text ?= e.text, text.indexOf("Circular initialization");
        }

        static String first() {
            static String value = second();
            return value;
        }

        static String second() {
            static String value = first();
            return value;
        }
    }

    /**
     * A class that does not implement everything its interface declares is implicitly abstract:
     * declaring it is legal, and it is instantiating it that is the error. The compiler reports
     * that at the "new", not at the class:
     *
     *     COMPILER-172: "K" is not an instantiable type because it contains an abstract
     *                   method "void f()".
     *
     * That negative cannot be asserted from a running test - it never compiles - so what is
     * pinned here is the positive half of the same rule: such a class may be declared, used as a
     * type, and completed by a subclass which is then instantiable. @Abstract says the same thing
     * explicitly and is not required.
     */
    void testImplicitlyAbstract() {
        console.print("\n** testImplicitlyAbstract()");

        // Incomplete does not implement f(), so it is abstract without saying so
        Complete complete = new Complete();
        assert complete.f() == "Complete.f";

        // it is still a usable type: the subclass is an Incomplete, also at run time
        Incomplete asBase = complete;
        assert asBase.f() == "Complete.f";
        assert opaque(complete).is(Incomplete);

        // and the explicitly abstract one behaves the same way
        AlsoComplete also = new AlsoComplete();
        assert also.f() == "AlsoComplete.f";
        assert opaque(also).is(AlsoAbstract);
    }

    interface HasF {
        String f();
    }

    /**
     * The value as an Object, so that a test of its type is decided at run time.
     */
    Object opaque(Object value) = value;

    /**
     * Implements HasF without supplying f(), so it is implicitly abstract.
     */
    class Incomplete implements HasF {
    }

    class Complete extends Incomplete {
        @Override
        String f() {
            return "Complete.f";
        }
    }

    /**
     * The same thing said out loud.
     */
    @Abstract class AlsoAbstract implements HasF {
    }

    class AlsoComplete extends AlsoAbstract {
        @Override
        String f() {
            return "AlsoComplete.f";
        }
    }

    void testPotentiallyAmbiguous() {
        NonVoid nonVoid = new NonVoid();
        String  text    = nonVoid.f();
        Int     number  = nonVoid.f();
        assert text == "Hello", number == 42;

        WithVoid withVoid = new WithVoid();
        var value = withVoid.f();
        withVoid.f();
        assert value == "Hello" && withVoid.voidCalled;

        MultipleWithVoid multi = new MultipleWithVoid();
        Int value2 = multi.f();
        multi.f();
        assert value2 == 42 && multi.voidCalled;

        // A fully exact overload wins over alternatives that widen either argument.
        ExactArguments exact = new ExactArguments();
        assert exact.pick("first", "last") == "exact";

        class NonVoid {
            String f() = "Hello";
            Int    f() = 42;
        }

        class WithVoid {
            Boolean voidCalled = False;

            String f() = "Hello";
            void   f() {voidCalled = True;}
        }

        class MultipleWithVoid {
            Boolean voidCalled = False;

            String f() = "Hello";
            Int    f() = 42;
            void   f() {voidCalled = True;}
        }

        class ExactArguments {
            String pick(Object first, String last) = "first widened";
            String pick(String first, Object last) = "last widened";
            String pick(String first, String last) = "exact";
        }
    }

    void testNarrowedReturnWithMixin() {
        Derived obj = new Derived();
        check(obj, obj);

        void check(Iface iface, Mix mix) {
            assert iface.f() == 0;
            assert mix.f() == "hello";
        }

        interface Iface {
            Int|String f();
        }

        class Base implements Iface {
            @Override
            Int f() = 0;
        }

        mixin Mix {
            String f() = "hello";
        }

        class Derived extends Base incorporates Mix {}
    }

    void testConstructionDispatch() {
        Derived value1 = new Derived();
        assert value1.toString() == "Derived[a=a, b=b]";

        DerivedConst value2 = new DerivedConst();
        assert value2.toString() == "DerivedConst[a=a, b=b]";

        class Base {
            String a;
            construct() {a = "a";}
        }

        class Derived extends Base {
            String b;
            construct() {
                construct Base();
                b = "b";
                assert !toString().indexOf("[a=a, b=b]"); // struct.toString() is native
            }

            @Override
            String toString() = $"Derived[{a=}, {b=}]";
        }

        const BaseConst {
            String a;
            construct() {a = "a";}
        }

        const DerivedConst
                extends BaseConst {
            String b;
            construct() {
                construct BaseConst();
                b = "b";
                assert !toString().indexOf("[a=a, b=b]");
            }

            @Override
            String toString() = $"DerivedConst[{a=}, {b=}]";
        }
    }
}
