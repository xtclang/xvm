module TestServices {
    @Inject Console console;

    import ecstasy.SharedContext;

    void run() {
        testSharedContext();
        testProxyCall();
        testAsyncExecution();
    }

    void testSharedContext() {
        TestService     svc         = new TestService();
        Future<Tuple>[] validations = new Future[];
        for (Int i : 1..20) {
            String userId = $"u{i}";
            using (UserId.withValue(userId)) {
                @Future Tuple validation = svc.validateContext(userId);
                validations += &validation;
            }
        }

        for (Future<Tuple> validation : validations) {
            validation.get();
        }

        using (UserId.withValue("u2")) {
            new TestService("u2").validateContext();
        }
        assert !UserId.hasValue();
    }

    void testProxyCall() {
        TestService svc     = new TestService();
        Mutable[]   values  = new Mutable[2](i -> new Mutable(i));
        Rankable[]  proxies = values.map(m -> &m.proxyAs(Rankable)).toArray(Constant);

        assert svc.eval(proxies) == 0+1;

        values[0].value = 1;
        assert svc.eval(proxies) == 1+1;

        values[1].value = 42;
        assert svc.eval(proxies) == 1+42;

        class Mutable(Int value) implements Rankable {
            @Override
            Int rank() = value;
        }
    }

    void testAsyncExecution() {
        console.print("*** service tests ***\n");

        console.print($"{tag()} creating service");
        TestService svc = new TestService();

        TestService[] svcs = new TestService[4](_ -> new TestService());

        console.print($|{tag()} calling service async/wait-style\
                         | {svc.serviceName} {svc.serviceControl.statusIndicator}
                         );
        Int n = svc.simulateSlowIO(Duration.None);
        console.print($"{tag()} async/wait-style result={n}");

        Int n0 = svc.terminateExceptionally^("n0");
        &n0.handle(e -> {
            console.print($"{tag()} 4. expected exception={e.text}");
            return -1;
        });

        try {
            Int n1 = svc.terminateExceptionally("n1");
            assert;
        } catch (Exception e) {
            console.print($"{tag()} 1. expected exception={e.text}");
        }

        Int n2 = svc.terminateExceptionally^("n2");
        try {
            n2++;
            assert;
        } catch (Exception e) {
            console.print($"{tag()} 2. expected exception={e.text}");
        }

        assert &n2.assigned;
        &n2.handle(e -> {
            console.print($"{tag()} 3. expected exception={e.text}");
            return -1;
        });

        Exception[]     unguarded = new Exception[];
        Int[]           sums      = new Int[];
        @Future Boolean summed;
        using (new ecstasy.AsyncSection(unguarded.add)) {
            for (TestService each : svcs) {
                each.spin^(10_000).passTo(n -> {
                    sums.add(n);
                    if (sums.size == svcs.size) {
                        &summed.complete(True);
                    }
                });
            }
        }
        assert unguarded.empty;

        // the section waits for the calls, and this for what the last of them passes its result to
        assert summed;
        assert sums.all(n -> n == 50_005_000);

        // test timeout
        import ecstasy.Timeout;
        try {
            using (Timeout timeout = new Timeout(Duration:0.5S, True)) {
                svc.simulateSlowIO(Duration:30S);
                assert;
            }
        } catch (TimedOut e) {}

        // test multi return
        (@Future Int v1, @Future Int v2) = svc.multiReturn(Duration:0.01S, 42);
        assert !&v1.assigned;
        &v2.whenComplete((r, e) -> {
            assert r == 43;
        });

        Int[] results = new Int[];
        Int   count   = 5;
        for (Int i : 0 ..< count) {
            @Future Int result = svc.simulateSlowIO(Duration.ofSeconds(i));
            assert !&result.assigned;
            &result.whenComplete((n, e) -> {
                results.add(n ?: -1);
                // when the last result comes back - shut down
                if (results.size == count) {
                    svc.&done.set^(True);
                }
            });
        }

        Boolean done = svc.waitForCompletion();
        assert results.sorted() == [0, 1, 2, 3, 4];
        console.print($"{tag()} done={done}; shutting down");

        // without the left side an exception would be reported by the default handler
        Int ignoreException = svc.simulateSlowIO^(Duration:45S);
        svc.serviceControl.shutdown();

        try {
            svc.spin(0);
            assert;
        } catch (Exception e) {
            console.print($"expected: {e}");
        }
    }

    service TestService(String userId = "") {
        void validateContext() = validateContext(userId);

        void validateContext(String expected) {
            assert String user := UserId.hasValue(), user == expected;
        }

        Int simulateSlowIO(Duration delay) {
            @Inject Console console;

            @Inject Timer timer;
            @Future Int   result;
            timer.start();
            timer.schedule(delay, () -> {
                result=delay.seconds;
            });

            console.print($"{tag()} returning result");
            return result;
        }

        Int spin(Int iters) {
            Int sum = 0;
            for (Int i : iters..1) {
                sum += i;
            }

            return sum;
        }

        Int terminateExceptionally(String message) {
            throw new Exception(message);
        }

        @Future Boolean done;

        Boolean waitForCompletion() {
            return done;
        }

        (Int, Int) multiReturn(Duration delay, Int i) {
            @Future Int v1;
            @Future Int v2;

            @Inject Clock clock;
            clock.schedule(delay, () -> {
                v1 = i;
                v2 = i+1;
            });
            return v1, v2;
        }

        Int eval(Rankable[] values) {
            Int total = 0;
            for (Rankable value : values) {
                total += value.rank();
            }
            return total;
        }
    }

    interface Rankable {
        Int rank();
    }

    static String tag() {
        return this:service.serviceName == "TestService" ? "[svc ]" : "[main]";
    }

    static SharedContext<String> UserId = new SharedContext("userId");
}
