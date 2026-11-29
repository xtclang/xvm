package org.xvm.api;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;

import java.net.URISyntaxException;
import java.net.URL;

import java.nio.charset.StandardCharsets;

import java.nio.file.Files;
import java.nio.file.Path;

import java.time.Duration;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Timer;
import java.util.TimerTask;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicReference;

import java.util.function.Function;

import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.xvm.api.EmbeddingSupport.ConsoleInput;
import org.xvm.api.EmbeddingSupport.Control;
import org.xvm.api.EmbeddingSupport.EntryPoint;

import org.xvm.asm.DirRepository;
import org.xvm.asm.ErrorList;
import org.xvm.asm.ModuleRepository;

import org.xvm.runtime.Container;
import org.xvm.runtime.Fiber;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ServiceContext;
import org.xvm.runtime.SessionDebugger;
import org.xvm.runtime.SessionDebugger.Breakpoint;
import org.xvm.runtime.SessionDebugger.Completion;
import org.xvm.runtime.SessionDebugger.Completions;
import org.xvm.runtime.SessionDebugger.Data;
import org.xvm.runtime.SessionDebugger.ExceptionInfo;
import org.xvm.runtime.SessionDebugger.Filter;
import org.xvm.runtime.SessionDebugger.Line;
import org.xvm.runtime.SessionDebugger.Method;
import org.xvm.runtime.SessionDebugger.ModuleInfo;
import org.xvm.runtime.SessionDebugger.Scope;
import org.xvm.runtime.SessionDebugger.StackFrameInfo;
import org.xvm.runtime.SessionDebugger.StepTarget;
import org.xvm.runtime.SessionDebugger.Step;
import org.xvm.runtime.SessionDebugger.Stop;
import org.xvm.runtime.SessionDebugger.ThreadInfo;
import org.xvm.runtime.SessionDebugger.Variable;
import org.xvm.runtime.SessionDebugger.Watchable;

import org.xvm.runtime.debug.DebugChannel;
import org.xvm.runtime.debug.DebugCommands;
import org.xvm.runtime.debug.DebugProtocol.RunCode;

import org.xvm.runtime.template._native.temporal.xLocalClock;
import org.xvm.testing.Await;
import org.xvm.testing.Watchdog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs modules compiled from source files under a {@link SessionDebugger}: breakpoints by file and
 * line, how they are verified, the stack of a stop, the variables of its frames and paths to
 * values in them, code run on a stopped fiber, conditions, hit counts and logpoints, stepping over,
 * into and out of calls, stops at thrown exceptions, of all classes or some, and what they tell of
 * the exception, pausing and stopping on entry, assert:debug,
 * other fibers waiting while the program is stopped, with their variables, fibers yielding to each
 * other while breakpoints are set and while one steps, steps into and out of another service's
 * calls, handles that last only until the program resumes, reads asked for as it resumes, a
 * reset that drops what the host asked for, closing a stopped run, the host's calls into the
 * runtime's own services, which the debugger leaves alone, and what the worker protocol's
 * {@link DebugCommands} hold of a run once they let go of it. The compiled XDK modules
 * come from the test resources, as for {@link EmbeddingSupportTest}.
 */
public class SessionDebuggerTest {
    /**
     * Why text that is not an expression the debugger evaluates is not evaluated, after the text.
     */
    private static final String NOT_EVALUATED = " is not evaluated: only variables, their fields and array elements,"
            + " literals and operators are, such as point.x + 1 or ints[i] > 0.";

    @TempDir
    static Path outputDir;

    @TempDir
    Path sourceDir;

    /**
     * The source directory of each module that {@link #compile} compiled, by name, which {@link #debugger}
     * names to a session.
     */
    private final Map<String, String> compiled = new HashMap<>();

    private static EmbeddingSupport support;

    /**
     * Prints where the runtime's fibers are once a run's close has not returned for half the
     * watchdog's idle window ({@link #watchCloses}).
     */
    private static Thread closeWatchdog;

    /** How long a run's close waits before {@link #watchCloses} prints the runtime's fibers. */
    private static final Duration STALLED_CLOSE = Watchdog.IDLE.dividedBy(2);

    /**
     * A module whose run() passes an object, an array and a string to a method, which stops on line
     * 21; run() also holds another service.
     */
    private static final String VARS = """
            module Vars {
                const Point(Int x, Int y);

                service Counter {
                    Int count = 5;
                }

                void run() {
                    @Inject Console console;
                    Counter counter = new Counter();
                    Point   point   = new Point(3, 4);
                    Int[]   ints    = [1, 2, 3];
                    String  text    = "hi \\"there\\"";
                    report(point, ints, text);
                    console.print($"done {counter.count}");
                }

                void report(Point point, Int[] ints, String text) {
                    Int sum = point.x + point.y;
                    @Inject Console console;
                    console.print($"{sum} {ints.size} {text}");
                }
            }
            """;

    /**
     * A module whose run() prints "spinning" and then loops on lines 6 and 7 forever.
     */
    private static final String SPINS = """
            module Spins {
                void run() {
                    @Inject Console console;
                    console.print("spinning");
                    Int count = 0;
                    while (True) {
                        ++count;
                    }
                }
            }
            """;

    /**
     * A module whose run() prints "spinning" and then loops on lines 7 to 9 forever, printing "tick N"
     * every 100,000 rounds.
     */
    private static final String TICKS = """
            module Ticks {
                void run() {
                    @Inject Console console;
                    console.print("spinning");
                    Int count = 0;
                    while (True) {
                        if (++count % 100_000 == 0) {
                            console.print($"tick {count / 100_000}");
                        }
                    }
                }
            }
            """;

    /**
     * A module whose run() catches the IllegalState that check() throws on line 14 and prints
     * "caught", then calls check() again, which throws an IllegalArgument on line 16 that nothing
     * catches.
     */
    private static final String THROWS = """
            module Throws {
                Int run() {
                    @Inject Console console;
                    try {
                        check(0);
                    } catch (IllegalState e) {
                        console.print("caught");
                    }
                    return check(1);
                }

                Int check(Int n) {
                    if (n == 0) {
                        throw new IllegalState("caught one");
                    }
                    throw new IllegalArgument("uncaught one");
                }
            }
            """;

    /**
     * A module whose run() calls add() on lines 4 and 5, prints "3 6" on line 6 and returns 6 on
     * line 7; add()'s code is on lines 11 and 12.
     */
    private static final String STEPS = """
            module Steps {
                Int run() {
                    @Inject Console console;
                    Int a = add(1, 2);
                    Int b = add(a, 3);
                    console.print($"{a} {b}");
                    return b;
                }

                Int add(Int x, Int y) {
                    Int sum = x + y;
                    return sum;
                }
            }
            """;

    /**
     * A module whose run() calls a method on line 5; the method's code is on lines 11 and 12.
     */
    private static final String TWICE = """
            module Twice {
                Int run() {
                    @Inject Console console;
                    console.print("before");
                    Int n = twice(21);
                    console.print($"after {n}");
                    return n;
                }

                Int twice(Int n) {
                    Int result = n * 2;
                    return result;
                }
            }
            """;

    /**
     * A module with an interface, whose method has no code, and a const that implements it on line
     * 9; run() calls it through the interface.
     */
    private static final String STRATEGY = """
            module Strategy {
                interface Choice {
                    Int choose(Int n);
                }

                const Twice implements Choice {
                    @Override
                    Int choose(Int n) {
                        return n * 2;
                    }
                }

                Int run() {
                    Choice choice = new Twice();
                    return choice.choose(21);
                }
            }
            """;

    /**
     * A module whose run() makes two calls on line 4, add() and then twice() with its result, and
     * on line 5 a call of twice() that it does not make; add() is on line 11, twice() on line 15.
     */
    private static final String TARGETS = """
            module Targets {
                Int run() {
                    @Inject Console console;
                    Int n = twice(add(1, 2));
                    Int m = n > 100 ? twice(n) : n;
                    console.print($"n={n} m={m}");
                    return m;
                }

                Int add(Int a, Int b) {
                    return a + b;
                }

                Int twice(Int n) {
                    return n * 2;
                }
            }
            """;

    /**
     * A module whose run() makes a Counter on line 4 and adds 2 and then 3 to its count, on line 16
     * of Counter.add(), whose next line is 17; it prints "count=5" and returns 5.
     */
    private static final String WATCHED = """
            module Watched {
                Int run() {
                    @Inject Console console;
                    Counter counter = new Counter();
                    counter.add(2);
                    counter.add(3);
                    console.print($"count={counter.count}");
                    return counter.count;
                }

                class Counter {
                    Int count = 0;
                    Int adds  = 0;

                    void add(Int n) {
                        count += n;
                        ++adds;
                    }
                }
            }
            """;

    /**
     * A module whose run() calls outer(20) on line 4, which prints "outer 20" on line 11 and calls
     * inner() on line 12, whose code is on line 16; run() returns 42.
     */
    private static final String RESTARTS = """
            module Restarts {
                Int run() {
                    @Inject Console console;
                    Int n = outer(20);
                    console.print($"n={n}");
                    return n;
                }

                Int outer(Int n) {
                    @Inject Console console;
                    console.print($"outer {n}");
                    return inner(n + 1);
                }

                Int inner(Int n) {
                    return n * 2;
                }
            }
            """;

    /**
     * A module whose run() calls Collection.forEach, from the ecstasy library, which calls its
     * lambda: line 6 is the lambda's.
     */
    private static final String LIBRARY = """
            module Library {
                void run() {
                    @Inject Console console;
                    Int[] numbers = [1, 2, 3];
                    numbers.forEach(n -> {
                        console.print($"n={n}");
                    });
                }
            }
            """;

    /**
     * A module whose run() loops five times over line 7, with i from 0 to 4 and even true when i
     * is, prints "sum 10" and returns 10.
     */
    private static final String EXPRS = """
            module Exprs {
                enum Color {Red, Green}

                const Point(Int x, Int y);

                const Named(String name) {
                    @Override
                    String toString() = $"<{name}>";
                }

                Int run() {
                    @Inject Console console;
                    Int     i       = 7;
                    Int8    small   = 120;
                    Int8    wrapped = small + 10;
                    UInt8   octet   = 250;
                    Float64 f       = 1.5;
                    Float64 product = f * 3;
                    Dec64   d       = 0.1;
                    Dec64   sum     = d + d + d;
                    Char    c       = 'x';
                    String  s       = "ab";
                    Boolean flag    = True;
                    Color   color   = Color.Green;
                    String? none    = Null;
                    Int[]   ints    = [1, 2, 3];
                    Point   point   = new Point(3, 4);
                    Named   named   = new Named("n");
                    console.print($"{i} {wrapped} {octet} {product} {sum} {c} {s} {flag} {color} {none} {ints} {point} {named}");
                    return i;
                }
            }
            """;
    /**
     * A module whose run() makes a Point on line 7 and adds its y to the sum on line 8, three
     * times, with y from 1 to 3, and returns 6.
     */
    private static final String STALE = """
            module Stale {
                const Point(Int x, Int y);

                Int run() {
                    Int sum = 0;
                    for (Int i : 0 ..< 3) {
                        Point point = new Point(i, i + 1);
                        sum += point.y;
                    }
                    return sum;
                }
            }
            """;

    /**
     * A module whose run() calls a service's add() on lines 13 and 14 and returns 7; add()'s code
     * is on lines 6 and 7.
     */
    private static final String CALLS = """
            module Calls {
                service Counter {
                    Int count;

                    Int add(Int n) {
                        count += n;
                        return count;
                    }
                }

                Int run() {
                    Counter counter = new Counter();
                    Int     first   = counter.add(2);
                    Int     second  = counter.add(3);
                    return first + second;
                }
            }
            """;

    /**
     * A module whose run() starts a service that loops on lines 6 and 7 forever, then prints
     * "spinning" on line 16 and "stepped" on line 17. The loop's count is the spinner's parameter,
     * so its frame has it on every line, however soon the spinner is stopped.
     */
    private static final String HOLDS = """
            module Holds {
                service Spinner {
                    Int spins;

                    void spin(Int count) {
                        while (count++ >= 0) {
                            ++spins;
                        }
                    }
                }

                void run() {
                    Spinner spinner = new Spinner();
                    spinner.spin^(0);
                    @Inject Console console;
                    console.print("spinning");
                    console.print("stepped");
                }
            }
            """;

    /**
     * A module whose run() starts a Reader service that reads a line of console input on line 5,
     * and returns; nothing calls unused(), whose console.print() is on line 16.
     */
    private static final String POLLS = """
            module Polls {
                service Reader {
                    void read() {
                        @Inject Console console;
                        console.readLine();
                    }
                }

                void run() {
                    Reader reader = new Reader();
                    reader.read^();
                }

                void unused() {
                    @Inject Console console;
                    console.print("unused");
                }
            }
            """;

    /**
     * A module whose run() starts a Worker service counting to 3,000,000, one line at a time, on
     * line 7, prints "working" on line 18, then asks the worker for its count on line 19, prints
     * it and returns it.
     */
    private static final String PROGRAM = """
            module Program {
                service Worker {
                    Int done;

                    void work() {
                        for (Int i : 0 ..< 3_000_000) {
                            ++done;
                        }
                    }

                    Int finished() = done;
                }

                Int run() {
                    Worker worker = new Worker();
                    worker.work^();
                    @Inject Console console;
                    console.print("working");
                    Int done = worker.finished();
                    console.print($"done {done}");
                    return done;
                }
            }
            """;

    /**
     * A module whose run() starts a Worker service, which adds to its count on line 7 for as long
     * as its going is True, prints "working" on line 17, then asks the worker for its count, prints
     * it and returns it. The loop is on one line, so the worker reaches that line only where it
     * checks going, before it adds. busy() adds up 0 to 19,999, which is 199,990,000.
     */
    private static final String GOING = """
            module Going {
                service Worker {
                    Int     done;
                    Boolean going = True;

                    void work() {
                        while (going) {++done;}
                    }

                    Int finished() = done;
                }

                Int run() {
                    Worker worker = new Worker();
                    worker.work^();
                    @Inject Console console;
                    console.print("working");
                    Int done = worker.finished();
                    console.print($"done {done}");
                    return done;
                }

                Int busy() {
                    Int sum = 0;
                    for (Int i : 0 ..< 20_000) {
                        sum += i;
                    }
                    return sum;
                }
            }
            """;

    /**
     * A module whose run() has two Counter services count at once, one to 2,000,000 and one to
     * 3,000,000, on line 7, and returns the sum of their counts once both are done, 5,000,000.
     * run() starts the second counter only once it has read a line of input, which the tests type
     * once the first counter has stopped the program, so the second starts in that stop and waits
     * at its first line. run() does all of that, and asks for the counts, on one line, since a stop
     * holds a fiber only where a line starts: it then waits for the counts, never at a line, so
     * only the counters wait at one.
     */
    private static final String ALONE = """
            module Alone {
                service Counter {
                    Int n;

                    void count(Int limit) {
                        for (Int i : 0 ..< limit) {
                            ++n;
                        }
                    }

                    Int counted() = n;
                }

                Int run() {
                    @Inject Console console;
                    Counter first  = new Counter();
                    Counter second = new Counter();
                    first.count^(2_000_000); console.readLine(); second.count^(3_000_000); return first.counted() + second.counted();
                }
            }
            """;

    /**
     * A breakpoint on the line where the first counter counts, at the specified count.
     */
    private static Line firstAt(int count) {
        return new Line(1, 7, "n == " + count + " && limit == 2000000", null, null);
    }

    /**
     * A module whose run() makes a Box and a Counter service and calls show(box, 5), which prints
     * the box's count on line 37 and returns 5; run() returns that plus the box's count. A Box's
     * bump() adds to its count on line 6, its fail() throws an IllegalState, and its toString()
     * shows its count.
     */
    private static final String RUNS = """
            module Runs {
                class Box {
                    Int count;

                    Int bump(Int by) {
                        count += by;
                        return count;
                    }

                    Int fail() {
                        throw new IllegalState("no");
                    }

                    @Override
                    String toString() = $"Box({count})";
                }

                service Counter {
                    Int count;

                    Int add(Int n) {
                        count += n;
                        return count;
                    }
                }

                Int run() {
                    @Inject Console console;
                    Box     box     = new Box();
                    Counter counter = new Counter();
                    Int     total   = show(box, 5);
                    return total + box.count;
                }

                Int show(Box box, Int n) {
                    @Inject Console console;
                    console.print($"box {box.count}");
                    return n;
                }
            }
            """;

    /**
     * A module whose run() prints the sum of a Point and the count of a Box on line 34, and returns
     * the count. Point's sum is computed, and its toString() is its own; of Box's computed
     * properties, twice reads count, bumped adds one to it, spin never ends, and fail throws.
     */
    private static final String VALUES = """
            module Values {
                const Point(Int x, Int y) {
                    Int sum.get() = x + y;

                    @Override
                    String toString() = $"({x}, {y})";
                }

                class Box {
                    Int count;

                    Int twice.get() = count * 2;

                    Int spin.get() {
                        Int i = 0;
                        while (i >= 0) {
                            ++i;
                        }
                        return i;
                    }

                    Int fail.get() {
                        throw new IllegalState("no");
                    }

                    Int bumped.get() = ++count;
                }

                Int run() {
                    @Inject Console console;
                    Point point = new Point(3, 4);
                    Box   box   = new Box();
                    box.count = 5;
                    console.print($"{point.sum} {box.count}");
                    return box.count;
                }
            }
            """;

    /**
     * A module whose run() prints, on line 23, integers of several sizes and signs, two Boxes with
     * the same fields, a const Pair, and an array it adds to.
     */
    private static final String FORMATS = """
            module Formats {
                class Box {
                    Int count;
                    Int twice.get() = count * 2;
                }

                const Pair(Int a, Int b);

                Int run() {
                    Int    big   = 255;
                    Int    minus = -1;
                    Int8   small = -1;
                    UInt8  octet = 200;
                    Int128 wide  = -2;
                    UInt64 top   = UInt64.MaxValue;
                    Box    one   = new Box();
                    Box    two   = new Box();
                    Pair   pair  = new Pair(1, 2);
                    Int[]  list  = new Int[];
                    one.count = 8;
                    list.add(1);
                    @Inject Console console;
                    console.print($"{big} {minus} {small} {octet} {wide} {top} {one.count} {two.count} {pair} {list}");
                    return 0;
                }
            }
            """;

    /**
     * A module whose run() prints, on line 5, the size of an array of the squares of 0 to 249, and
     * returns the last one.
     */
    private static final String PAGES = """
            module Pages {
                Int run() {
                    Int[] squares = new Int[250](i -> i * i);
                    @Inject Console console;
                    console.print(squares.size);
                    return squares[249];
                }
            }
            """;

    /**
     * A module whose run() prints, on line 18, its locals, a Box's count, a mutable array and a
     * const Point's x, and returns n + box.count + list[1].
     */
    private static final String SETS = """
            module Sets {
                class Box {
                    Int count;
                    Int twice.get() = count * 2;
                }

                const Point(Int x, Int y);

                Int run() {
                    Int    n     = 20;
                    Int8   small = 1;
                    String text  = "hi";
                    Box    box   = new Box();
                    Point  point = new Point(1, 2);
                    Int[]  list  = new Int[3](i -> i);
                    Int[]  fixed = [1, 2, 3];
                    @Inject Console console;
                    console.print($"{n} {small} {text} {box.count} {list} {point.x} {fixed}");
                    return n + box.count + list[1];
                }
            }
            """;

    /**
     * A module whose run() bumps a Box, on line 7, and prints, on line 18, its count, the Box's
     * count, the size of an array of the Box and a text, and returns the count; a Box has a field,
     * a private one, a computed property and a method.
     */
    private static final String COMPLETES = """
            module Completes {
                class Box {
                    Int count;
                    private Int hidden = 1;
                    Int twice.get() = count * 2;
                    void bump() {
                        count += hidden;
                    }
                }

                Int run() {
                    Int    count = 3;
                    Box    box   = new Box();
                    Box[]  boxes = [box];
                    String text  = "hi";
                    box.bump();
                    @Inject Console console;
                    console.print($"{count} {box.count} {boxes.size} {text}");
                    return count;
                }
            }
            """;

    /**
     * A module whose run() prints "stopped" on line 5 and returns 3; forever() loops forever, and
     * so does stubborn(), which catches every exception that its loop throws.
     */
    private static final String ENDS = """
            module Ends {
                Int run() {
                    @Inject Console console;
                    Int n = 3;
                    console.print("stopped");
                    return n;
                }

                Int forever(Int n) {
                    Int count = n;
                    for (Int i = 0; i >= 0; ++i) {
                        ++count;
                    }
                    return count;
                }

                Int stubborn(Int n) {
                    Int count = n;
                    for (Int i = 0; i >= 0; ++i) {
                        try {
                            ++count;
                        } catch (Exception e) {
                            ++count;
                        }
                    }
                    return count;
                }
            }
            """;

    private static final String LOOP = """
            module Loop {
                Int run() {
                    @Inject Console console;
                    Int sum = 0;
                    for (Int i : 0 ..< 5) {
                        Boolean even = i % 2 == 0;
                        sum += i;
                    }
                    console.print($"sum {sum}");
                    return sum;
                }
            }
            """;

    /**
     * A module whose run() deals a card of each suit and rank on line 11, Spades last and Queen
     * second, counting them, and then calls pick(), whose local Box on line 18 is named like the
     * enumeration Suit; pick() returns the box's size, 4, on line 19, and run() returns 20.
     */
    private static final String CARDS = """
            module Cards {
                enum Suit {Clubs, Diamonds, Hearts, Spades}
                enum Rank {Jack, Queen, King, Ace}

                class Box(Int size);

                Int run() {
                    Int count = 0;
                    for (Suit suit : Suit.values) {
                        for (Rank rank : Rank.values) {
                            count += 1;
                        }
                    }
                    return count + pick(Suit.Spades);
                }

                Int pick(Suit suit) {
                    Box Suit = new Box(4);
                    return Suit.size;
                }
            }
            """;

    @BeforeAll
    static void configure() throws URISyntaxException {
        support       = new EmbeddingSupport().configure(xdk(), null);
        closeWatchdog = Thread.ofPlatform().daemon().name("close watchdog").start(SessionDebuggerTest::watchCloses);
    }

    /**
     * The tests' interpreter ends with them, so that its runtime is not kept for the rest of the
     * JVM's tests.
     */
    @AfterAll
    static void shutdown() {
        closeWatchdog.interrupt();
        support.shutdownInterpreter();
    }

    /**
     * Print the runtime's containers, their services and the fibers of those with their frames,
     * once a thread has been in a run's close for half the watchdog's idle window, so that a run
     * that does not end shows where it is stuck. That is before the watchdog fails a close in which
     * nothing used CPU for the whole window, whose failure, with every thread's dump, can end the
     * test task at once, as it did in CI, where after a minute this printed nothing. It only prints,
     * once for each stalled close: the close's wait still decides the test's result.
     */
    private static void watchCloses() {
        Map<Thread, Long> closingSince = new HashMap<>();
        try {
            while (true) {
                Thread.sleep(5_000);
                long now = System.nanoTime();
                Map<Thread, StackTraceElement[]> stacks = Thread.getAllStackTraces();
                closingSince.keySet().retainAll(stacks.keySet());
                stacks.forEach((thread, stack) -> {
                    boolean closing = Stream.of(stack).anyMatch(element -> element.getMethodName().equals("close")
                            && element.getClassName().equals(InterpreterControl.class.getName()));
                    if (!closing) {
                        closingSince.remove(thread);
                    } else if (now - closingSince.computeIfAbsent(thread, _ -> now) > STALLED_CLOSE.toNanos()) {
                        System.err.println("A close has not returned for " + STALLED_CLOSE.toSeconds() + " s on "
                                + thread.getName() + ":\n" + fibers());
                        closingSince.put(thread, Long.MAX_VALUE);
                    }
                });
            }
        } catch (InterruptedException e) {
            // the tests have ended
        }
    }

    /**
     * @return the runtime's containers, their services and the fibers of those with their frames
     */
    private static String fibers() {
        StringBuilder text = new StringBuilder();
        try {
            for (Container container : xLocalClock.INSTANCE.f_container.f_runtime.containers()) {
                text.append(container.getModule()).append(": ").append(container.getStatus()).append('\n');
                for (ServiceContext service : container.getServices()) {
                    text.append("  ").append(service).append(": ").append(service.getStatus()).append('\n');
                    for (Fiber fiber : service.getFibers()) {
                        text.append("    fiber ").append(fiber.getId()).append(": ").append(fiber.getStatus()).append('\n');
                        for (Frame frame = fiber.getFrame(); frame != null; frame = frame.f_framePrev) {
                            text.append("      ").append(frame).append('\n');
                        }
                    }
                }
            }
        } catch (RuntimeException e) {
            // the runtime changes while it is read; what was read so far still shows where it is
            text.append(e).append('\n');
        }
        return text.toString();
    }

    @Test
    public void aStepIntoACallOfTheLineStopsInThatCallOrAtTheNextLineIfTheLineDoesNotMakeIt()
            throws Exception {
        Path  source  = compile("Targets", TARGETS);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Targets"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 4)));

        StringWriter output  = new StringWriter();
        Control      control = run("Targets", output, session);
        try (control) {
            Stop stop  = stops.next();
            int  frame = session.stackTrace(stop.threadId()).getFirst().id();

            // the calls in the order the line makes them, the same when asked again
            List<StepTarget> targets = session.stepInTargets(frame);
            assertEquals(List.of("add(Int, Int)", "twice(Int)"), targets.stream().map(StepTarget::label).toList());
            assertEquals(targets, session.stepInTargets(frame));

            // into the second call: add() runs without stopping, and the step ends in twice()
            assertTrue(session.stepInto(stop.threadId(), targets.get(1).id()));
            Stop into = stops.next();
            assertEquals("step", into.reason());
            assertEquals("Targets.twice:15", where(session, into));
            assertEquals(List.of(), session.stepInTargets(session.stackTrace(into.threadId()).get(1).id()));

            // out to line 5, whose twice() the program does not call: the step ends at line 6
            Stop out = step(session, stops, into, Step.OUT);
            assertEquals("Targets.run:5", where(session, out));
            List<StepTarget> line5 = session.stepInTargets(session.stackTrace(out.threadId()).getFirst().id());
            assertEquals(List.of("twice(Int)"), line5.stream().map(StepTarget::label).toList());
            assertTrue(session.stepInto(out.threadId(), line5.getFirst().id()));
            assertEquals("Targets.run:6", where(session, stops.next()));

            // a call that is not of the stopped fiber's line is refused
            assertFalse(session.stepInto(out.threadId(), targets.getFirst().id()));
            session.setBreakpoints(source.toString(), List.of());
            session.resume();
            Await.run(control::join);
            assertEquals(6L, control.result());
        }
    }

    @Test
    public void aDataBreakpointStopsAtTheNextLineOfTheFieldsServiceOnceTheFieldHasChanged() throws Exception {
        Path  source  = compile("Watched", WATCHED);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Watched"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 5)));

        StringWriter output  = new StringWriter();
        Control      control = run("Watched", output, session);
        try (control) {
            Stop     stop    = stops.next();
            int      frame   = session.stackTrace(stop.threadId()).getFirst().id();
            int      locals  = session.scopes(frame).getFirst().variablesReference();
            Variable counter = read(session, locals).stream().filter(v -> v.name().equals("counter")).findFirst().get();

            // a field of an object, the same each time; not a local, nor what is not a field
            Watchable count = session.watchable(counter.variablesReference(), "count");
            assertNotNull(count.dataId());
            assertEquals("Counter.count", count.description());
            assertEquals(count, session.watchable(counter.variablesReference(), "count"));
            assertEquals(new Watchable(null, SessionDebugger.ONLY_FIELDS), session.watchable(locals, "counter"));
            assertNull(session.watchable(counter.variablesReference(), "total").dataId());
            assertEquals(List.of(new Breakpoint(2, 0, true, null),
                                 new Breakpoint(3, 0, false, SessionDebugger.NO_DATA)),
                    session.setDataBreakpoints(List.of(new Data(2, count.dataId()), new Data(3, "nothing"))));

            // each add() stops at the line after the one that changes the count
            session.setBreakpoints(source.toString(), List.of());
            session.resume();
            for (String change : List.of("0 to 2", "2 to 5")) {
                Stop changed = stops.next();
                assertEquals("data breakpoint", changed.reason());
                assertEquals(List.of(2), changed.breakpointIds());
                assertEquals("Counter.count changed from " + change, changed.description());
                assertEquals("Counter.add:17", where(session, changed));
                session.resume();
            }
            Await.run(control::join);
            assertEquals(5L, control.result());
            assertTrue(output.toString().contains("count=5"), output.toString());
            assertEquals(null, stops.poll());
        }
    }

    @Test
    public void aRestartedFrameIsCalledAgainByItsCallerAndStopsAtItsFirstLine() throws Exception {
        Path  source  = compile("Restarts", RESTARTS);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Restarts"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 16)));

        StringWriter output  = new StringWriter();
        Control      control = run("Restarts", output, session);
        try (control) {
            // run() is called by the runtime, which cannot make the call again
            Stop                 stop   = stops.next();
            List<StackFrameInfo> frames = session.stackTrace(stop.threadId());
            assertEquals(List.of("Restarts.inner", "Restarts.outer", "Restarts.run"),
                    frames.stream().map(StackFrameInfo::name).toList());
            assertEquals(List.of(true, true, false), frames.stream().map(StackFrameInfo::restartable).toList());
            assertFalse(session.restartFrame(frames.get(2).id()));

            // outer() again: its frame and inner()'s are left, and run() calls it again
            assertTrue(session.restartFrame(frames.get(1).id()));
            Stop restart = stops.next();
            assertEquals("restart", restart.reason());
            assertEquals("Restarts.outer:10", where(session, restart));
            assertEquals(List.of("Restarts.outer", "Restarts.run"),
                    session.stackTrace(restart.threadId()).stream().map(StackFrameInfo::name).toList());
            assertFalse(session.restartFrame(frames.get(1).id()));

            // it prints again, and reaches the breakpoint again; the frame that waits restarts too
            session.resume();
            Stop again = stops.next();
            assertEquals("Restarts.inner:16", where(session, again));
            session.setBreakpoints(source.toString(), List.of());
            assertTrue(session.restartFrame(session.stackTrace(again.threadId()).getFirst().id()));
            Stop top = stops.next();
            assertEquals("restart", top.reason());
            assertEquals("Restarts.inner:16", where(session, top));

            session.resume();
            Await.run(control::join);
            assertEquals(42L, control.result());
            assertEquals(2, output.toString().split("outer 20", -1).length - 1, output.toString());
            assertEquals(null, stops.poll());
        }
    }

    @Test
    public void aFrameRestartsAfterItsFiberRanCodeInTheStop() throws Exception {
        Path  source  = compile("Restarts", RESTARTS);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Restarts"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 16)));

        StringWriter output  = new StringWriter();
        Control      control = run("Restarts", output, session);
        try (control) {
            // the fiber runs code for the Debug Console, and then waits in the stop again
            Stop                 stop   = stops.next();
            List<StackFrameInfo> frames = session.stackTrace(stop.threadId());
            assertEquals("42", Await.get(session.run(frames.getFirst().id(), "n * 2", Await.LIVELOCK)).value());
            session.setBreakpoints(source.toString(), List.of());

            // outer() again, from run(), as without the code that ran
            assertTrue(session.restartFrame(frames.get(1).id()));
            Stop restart = stops.next();
            assertEquals("restart", restart.reason());
            assertEquals("Restarts.outer:10", where(session, restart));
            assertEquals(List.of("Restarts.outer", "Restarts.run"),
                    session.stackTrace(restart.threadId()).stream().map(StackFrameInfo::name).toList());

            session.resume();
            Await.run(control::join);
            assertEquals(42L, control.result());
            assertEquals(2, output.toString().split("outer 20", -1).length - 1, output.toString());
            assertEquals(null, stops.poll());
        }
    }

    @Test
    public void aStopListsTheFibersThatDoNotWaitAtALineWithWhatTheyDoAndTheStacksOfThoseThatStandStill()
            throws Exception {
        // run() starts the worker on line 19, where it asks for the count: a stop holds a fiber only
        // where a line starts, so once the worker counts, run() goes on to ask, also while the
        // program is stopped, and then waits for the answer
        Path  source  = compile("Waits", PROGRAM.replace("Program", "Waits").replace("worker.work^();", "")
                .replace("Int done = worker.finished();", "worker.work^(); Int done = worker.finished();"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Waits"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 7, "done == 100000", null, null)));

        StringWriter output  = new StringWriter();
        Control      control = run("Waits", output, session);
        try (control) {
            Stop             stop    = stops.next();
            List<ThreadInfo> threads = Await.call(() -> {
                while (true) {
                    List<ThreadInfo> all = session.threads();
                    if (all.stream().anyMatch(thread -> thread.name().equals("Waits (waiting)"))) {
                        return all;
                    }
                    Thread.sleep(10);
                }
            });
            List<String> names = threads.stream().map(ThreadInfo::name).toList();
            // the stopped fiber, run()'s that waits, and the worker's fiber for that call, once it
            // has taken it
            assertEquals(List.of("Worker", "Waits (waiting)"), names.subList(0, 2));
            assertTrue(names.subList(2, names.size()).stream().allMatch("Worker (not started)"::equals), names.toString());
            assertEquals(stop.threadId(), threads.getFirst().id());

            // the waiting fiber's own stack, the same when asked again, whose frames have no variables
            List<StackFrameInfo> waiting = session.stackTrace(threads.get(1).id());
            assertEquals(List.of("Waits.run:19"), waiting.stream().map(frame -> frame.name() + ':' + frame.line()).toList());
            assertEquals(waiting, session.stackTrace(threads.get(1).id()));
            assertTrue(session.scopes(waiting.getFirst().id()).isEmpty());

            session.setBreakpoints(source.toString(), List.of());
            session.resume();
            Await.run(control::join);
            assertEquals(3_000_000L, control.result());
            assertTrue(session.threads().isEmpty());
        }
    }

    @Test
    public void aFiberThatContinuesAloneStopsAgainWhileTheOtherFibersWait() throws Exception {
        Path  source  = compile("Alone", ALONE);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Alone"));
        session.setBreakpoints(source.toString(), List.of(firstAt(1000)));

        StringWriter          output  = new StringWriter();
        BlockingQueue<String> lines   = new LinkedBlockingQueue<>();
        Control               control = run("Alone", output, session, typed(lines));
        try (control) {
            int    alone = stops.next().threadId();
            int    other = counting(session, lines, alone);
            String count = evaluate(session, top(session, other), "n").value();
            assertFalse(session.resume(Integer.MAX_VALUE));

            session.setBreakpoints(source.toString(), List.of(firstAt(1500)));
            assertTrue(session.resume(alone));
            Stop again = stops.next();
            assertEquals(alone, again.threadId());
            assertEquals("breakpoint", again.reason());
            assertEquals(alone, session.threads().getFirst().id());
            assertEquals("1500", evaluate(session, top(session, alone), "n").value());
            // the other counter waited all along, at the same count
            assertEquals(count, evaluate(session, top(session, other), "n").value());

            session.setBreakpoints(source.toString(), List.of());
            session.resume();
            Await.run(control::join);
            assertEquals(5_000_000L, control.result());
        }
    }

    @Test
    public void aFiberThatStepsAloneStopsWhereTheStepEndsWhileTheOtherFibersWait() throws Exception {
        Path  source  = compile("StepsAlone", ALONE.replace("Alone", "StepsAlone"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("StepsAlone"));
        session.setBreakpoints(source.toString(), List.of(firstAt(1000)));

        StringWriter          output  = new StringWriter();
        BlockingQueue<String> lines   = new LinkedBlockingQueue<>();
        Control               control = run("StepsAlone", output, session, typed(lines));
        try (control) {
            int    alone = stops.next().threadId();
            int    other = counting(session, lines, alone);
            String count = evaluate(session, top(session, other), "n").value();

            session.setBreakpoints(source.toString(), List.of());
            assertTrue(session.step(alone, Step.OVER, true));
            Stop stepped = stops.next();
            assertEquals(alone, stepped.threadId());
            assertEquals("step", stepped.reason());
            assertTrue(where(session, stepped).startsWith("Counter.count:"), where(session, stepped));
            assertEquals(count, evaluate(session, top(session, other), "n").value());

            session.resume();
            Await.run(control::join);
            assertEquals(5_000_000L, control.result());
        }
    }

    @Test
    public void aPauseStopsTheFiberThatRunsAloneWhileTheOtherFibersWait() throws Exception {
        Path  source  = compile("PausesAlone", ALONE.replace("Alone", "PausesAlone"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("PausesAlone"));
        session.setBreakpoints(source.toString(), List.of(firstAt(1000)));

        StringWriter          output  = new StringWriter();
        BlockingQueue<String> lines   = new LinkedBlockingQueue<>();
        Control               control = run("PausesAlone", output, session, typed(lines));
        try (control) {
            int    alone = stops.next().threadId();
            int    other = counting(session, lines, alone);
            String count = evaluate(session, top(session, other), "n").value();

            // the first counter goes on alone with the pause already asked for: it leaves its wait
            // only once this thread lets go of the debugger's lock, which it holds meanwhile
            session.setBreakpoints(source.toString(), List.of());
            synchronized (session) {
                assertTrue(session.resume(alone));
                session.pause();
            }
            Stop paused = stops.next();
            assertEquals(alone, paused.threadId());
            assertEquals("pause", paused.reason());
            assertEquals(count, evaluate(session, top(session, other), "n").value());

            session.resume();
            Await.run(control::join);
            assertEquals(5_000_000L, control.result());
        }
    }

    @Test
    public void whenTheFiberThatRunsAloneEndsTheProgramStopsAtAFiberThatWaits() throws Exception {
        Path  source  = compile("EndsAlone", ALONE.replace("Alone", "EndsAlone"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("EndsAlone"));
        session.setBreakpoints(source.toString(), List.of(firstAt(1000)));

        StringWriter          output  = new StringWriter();
        BlockingQueue<String> lines   = new LinkedBlockingQueue<>();
        Control               control = run("EndsAlone", output, session, typed(lines));
        try (control) {
            int    alone = stops.next().threadId();
            int    other = counting(session, lines, alone);
            String count = evaluate(session, top(session, other), "n").value();

            session.setBreakpoints(source.toString(), List.of());
            assertTrue(session.resume(alone));
            Stop ended = stops.next();
            assertEquals("pause", ended.reason());
            assertEquals(other, ended.threadId());
            assertEquals(other, session.threads().getFirst().id());
            assertEquals("Counter ended, while the program's other fibers waited.", ended.description());
            assertEquals(count, evaluate(session, top(session, other), "n").value());

            session.resume();
            Await.run(control::join);
            assertEquals(5_000_000L, control.result());
        }
    }

    @Test
    public void theProgramsModulesAreItsOwnAndTheLibrariesItUsesWithTheSourceFilesOfTheirClasses()
            throws Exception {
        Path  source  = compile("Modules", LIBRARY.replace("Library", "Modules"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Modules"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 6)));
        // before the program starts, the runtime has linked nothing
        assertTrue(session.modules().isEmpty());

        Control control = run("Modules", new StringWriter(), session);
        try (control) {
            stops.next();
            Map<String, ModuleInfo> modules = new HashMap<>();
            session.modules().forEach(module -> modules.put(module.name(), module));

            ModuleInfo program = modules.get("Modules");
            assertTrue(program.own());
            assertEquals(List.of("Modules.x"), program.sources());
            assertEquals(source.getParent().toRealPath(), Path.of(program.sourceDir()).toRealPath());

            ModuleInfo ecstasy = modules.get("ecstasy.xtclang.org");
            assertFalse(ecstasy.own());
            assertTrue(ecstasy.sources().contains("ecstasy/collections/Collection.x"), ecstasy.sources().toString());
            assertNull(ecstasy.sourceDir(), "a library compiled elsewhere has the directory the host names, and it named none");
            assertEquals(session.modules(), session.modules());

            session.setBreakpoints(source.toString(), List.of());
            session.resume();
            Await.run(control::join);
        }
    }

    @Test
    public void aFrameOfALibrarysCodeIsInTheLibrarysOwnSourceDirectoryAndNamesItsModuleAndSource()
            throws Exception {
        Path  source  = compile("Library", LIBRARY);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        String libraries = sourceDir.resolve("xdk") + File.separator;
        session.setSourceDirs(Map.of("ecstasy.xtclang.org", libraries));
        session.addModule(input().loadModule("Library"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 6)));

        Control control = run("Library", new StringWriter(), session);
        try (control) {
            Stop                 stop   = stops.next();
            List<StackFrameInfo> frames = session.stackTrace(stop.threadId());
            assertEquals(List.of("Library.->", "Collection.forEach", "Library.run"),
                    frames.stream().map(StackFrameInfo::name).toList());

            StackFrameInfo lambda = frames.get(0);
            assertEquals("Library", lambda.module());
            assertEquals("Library.x", lambda.source());
            assertEquals(source.toRealPath(), Path.of(lambda.path()).toRealPath());

            // the library's own source directory, which the host named, not the program's
            StackFrameInfo forEach = frames.get(1);
            assertEquals("ecstasy.xtclang.org", forEach.module());
            assertEquals("ecstasy/collections/Collection.x", forEach.source());
            assertEquals(libraries + forEach.source(), forEach.path());

            session.setBreakpoints(source.toString(), List.of());
            session.resume();
            Await.run(control::join);
        }
    }

    @Test
    public void aModulesSourcesAreWhereTheHostSaysRatherThanWhereItWasCompiled()
            throws Exception {
        // a compiled module does not record where it was compiled; its sources are now in another
        // checkout, which the host names
        Path source = compile("Library", LIBRARY);
        Path moved  = Files.copy(source, Files.createDirectories(sourceDir.resolve("checkout")).resolve("Library.x"));
        Stops stops   = new Stops();
        var   session = new SessionDebugger(stops);
        session.addModule(input().loadModule("Library"));
        assertEquals(List.of(new Breakpoint(1, 6, false, SessionDebugger.NOT_IN_PROGRAM)),
                session.setBreakpoints(moved.toString(), List.of(new Line(1, 6))));

        session.setSourceDirs(Map.of("Library", moved.getParent().toString()));
        assertEquals(List.of(new Breakpoint(2, 6, true, null)),
                session.setBreakpoints(moved.toString(), List.of(new Line(2, 6))));

        Control control = run("Library", new StringWriter(), session);
        try (control) {
            Stop           stop  = stops.next();
            StackFrameInfo frame = session.stackTrace(stop.threadId()).get(0);
            assertEquals(moved.toRealPath(), Path.of(frame.path()).toRealPath());
            assertEquals("Library.x", frame.source());

            ModuleInfo library = session.modules().stream()
                    .filter(module -> module.name().equals("Library")).findFirst().orElseThrow();
            assertEquals(moved.getParent().toRealPath(), Path.of(library.sourceDir()).toRealPath());

            session.setBreakpoints(moved.toString(), List.of());
            session.resume();
            Await.run(control::join);
        }
    }

    @Test
    public void aBreakpointStopsAtItsLineWithTheCallerBelowAndTheProgramGoesOnWhenResumed()
            throws Exception {
        Path  source  = compile("Twice", TWICE);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Twice"));
        List<Breakpoint> breakpoints = session.setBreakpoints(source.toString(), List.of(new Line(7, 11)));
        assertEquals(List.of(new Breakpoint(7, 11, true, null)), breakpoints);

        StringWriter output  = new StringWriter();
        Control      control = run("Twice", output, session);
        try (control) {
            Stop stop = stops.next();
            assertEquals("breakpoint", stop.reason());
            assertEquals(List.of(7), stop.breakpointIds());
            assertTrue(session.isStopped());
            assertTrue(output.toString().contains("before"), output.toString());
            assertFalse(output.toString().contains("after"), output.toString());

            List<StackFrameInfo> frames = session.stackTrace(stop.threadId());
            assertEquals("Twice.twice", frames.get(0).name());
            assertEquals(11, frames.get(0).line());
            assertEquals(source.toRealPath(), Path.of(frames.get(0).path()).toRealPath());
            assertEquals("Twice.run", frames.get(1).name());
            assertEquals(5, frames.get(1).line());
            assertEquals(stop.threadId(), session.threads().getFirst().id());

            session.resume();
            Await.run(control::join);
            assertEquals(42L, control.result());
            assertTrue(output.toString().contains("after 42"), output.toString());
            assertTrue(session.threads().isEmpty());
        }
    }

    @Test
    public void aProgramWithAnInterfaceRunsUnderTheDebuggerAndStopsInTheMethodThatImplementsIt()
            throws Exception {
        Path  source  = compile("Strategy", STRATEGY);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        // indexing the module's lines passes over the interface's method, which has no code
        session.addModule(input().loadModule("Strategy"));
        List<Breakpoint> breakpoints = session.setBreakpoints(source.toString(), List.of(new Line(1, 9)));
        assertEquals(List.of(new Breakpoint(1, 9, true, null)), breakpoints);

        StringWriter output  = new StringWriter();
        Control      control = run("Strategy", output, session);
        try (control) {
            Stop stop = stops.next();
            assertEquals("breakpoint", stop.reason());
            assertEquals("Twice.choose", session.stackTrace(stop.threadId()).getFirst().name());

            session.resume();
            Await.run(control::join);
            assertEquals(42L, control.result());
        }
    }

    @Test
    public void aBreakpointWithoutCodeOnItsLineMovesToTheNextLineWithCodeOrIsNotInstalled()
            throws Exception {
        Path source  = compile("Moves", TWICE.replace("Twice", "Moves"));
        var  session = debugger(_ -> {});
        session.addModule(input().loadModule("Moves"));

        // "Int run() {" has no code of its own, the blank line and the closing brace none to follow
        assertEquals(List.of(new Breakpoint(1, 3, true, null),
                             new Breakpoint(2, 9, false, SessionDebugger.NO_CODE),
                             new Breakpoint(3, 13, false, SessionDebugger.NO_CODE)),
                session.setBreakpoints(source.toString(), List.of(new Line(1, 2), new Line(2, 9), new Line(3, 13))));
        assertEquals(List.of(new Breakpoint(4, 1, false, SessionDebugger.NOT_IN_PROGRAM)),
                session.setBreakpoints(sourceDir.resolve("Other.x").toString(), List.of(new Line(4, 1))));
    }

    @Test
    public void aMethodsBreakpointStopsAtTheFirstLineOfTheProgramsMethodsOfItsNameWhereItsConditionHolds()
            throws Exception {
        Path  source  = compile("Entered", TARGETS.replace("Targets", "Entered"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Entered"));

        // by the method's own name or after its module's; the library's forEach is not the
        // program's, and a condition that is not understood is not installed
        String           path      = source.toRealPath().toString();
        List<Breakpoint> installed = session.setMethodBreakpoints(List.of(new Method(1, "twice"),
                new Method(2, "Entered.add", "a > 5", null), new Method(3, "forEach"), new Method(4, "add", "a >", null)));
        assertEquals(List.of(new Breakpoint(1, 15, true, null, path),
                             new Breakpoint(2, 11, true, null, path),
                             new Breakpoint(3, 0, false, SessionDebugger.NO_METHOD, null)),
                installed.subList(0, 3));
        assertFalse(installed.get(3).verified());
        assertTrue(installed.get(3).message().startsWith("The condition"), installed.get(3).message());

        StringWriter output  = new StringWriter();
        Control      control = run("Entered", output, session);
        try (control) {
            // add(1, 2) does not stop, since a is not more than 5; twice(3) does
            Stop stop = stops.next();
            assertEquals("function breakpoint", stop.reason());
            assertEquals(List.of(1), stop.breakpointIds());
            assertEquals("Entered.twice:15", where(session, stop));
            assertEquals("3", evaluate(session, session.stackTrace(stop.threadId()).getFirst().id(), "n").value());

            session.setMethodBreakpoints(List.of());
            session.resume();
            Await.run(control::join);
            assertEquals(6L, control.result());
            assertEquals(null, stops.poll());
        }
    }

    @Test
    public void aStoppedFramesVariablesHaveTheFieldsOfObjectsAndTheElementsOfArrays()
            throws Exception {
        Path  source  = compile("Vars", VARS);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Vars"));
        assertTrue(session.setBreakpoints(source.toString(), List.of(new Line(1, 21))).getFirst().verified());

        Control control = run("Vars", new StringWriter(), session);
        try (control) {
            Stop                 stop   = stops.next();
            List<StackFrameInfo> frames = session.stackTrace(stop.threadId());
            assertEquals("Vars.report", frames.get(0).name());

            List<Scope> scopes = session.scopes(frames.get(0).id());
            assertEquals(1, scopes.size());
            assertEquals(SessionDebugger.LOCALS, scopes.getFirst().name());

            List<Variable> locals = read(session, scopes.getFirst().variablesReference());
            assertEquals(List.of("this", "point", "ints", "text", "sum", "console"), locals.stream().map(Variable::name).toList());
            Map<String, Variable> report = byName(locals);
            assertEquals("7", report.get("sum").value());
            assertEquals("Int", report.get("sum").type());
            assertEquals(0, report.get("sum").variablesReference());
            assertEquals("\"hi \\\"there\\\"\"", report.get("text").value());

            Variable point = report.get("point");
            assertEquals("Vars:Point", point.type());
            assertEquals("Vars:Point", point.value());
            Map<String, Variable> fields = byName(read(session, point.variablesReference()));
            assertEquals("3", fields.get("x").value());
            assertEquals("4", fields.get("y").value());
            assertEquals("Int", fields.get("y").type());

            // the answer comes on another thread: what the host does with it never runs while
            // the debugger, which the host's other requests need, holds its lock
            var held = new CompletableFuture<Boolean>();
            synchronized (session) {
                session.variables(point.variablesReference()).whenComplete((_, _) -> held.complete(Thread.holdsLock(session)));
            }
            assertFalse(Await.get(held));

            Variable ints = report.get("ints");
            assertEquals("Int[3]", ints.value());
            List<Variable> elements = read(session, ints.variablesReference());
            assertEquals(List.of("[0]=1", "[1]=2", "[2]=3"), elements.stream().map(e -> e.name() + '=' + e.value()).toList());

            // the caller's frame has its own locals; another service's state is not expanded
            Map<String, Variable> run = byName(read(session, session.scopes(frames.get(1).id()).getFirst().variablesReference()));
            assertEquals("Vars.run", frames.get(1).name());
            assertEquals(0, run.get("counter").variablesReference());
            assertNotEquals(0, run.get("point").variablesReference());

            session.resume();
            Await.run(control::join);
            // references last until the program resumes
            assertTrue(read(session, point.variablesReference()).isEmpty());
            assertTrue(session.scopes(frames.get(0).id()).isEmpty());
        }
    }

    @Test
    public void pathsToVariablesFieldsAndElementsEvaluateWithoutRunningCode() throws Exception {
        Path  source  = compile("Paths", VARS.replace("Vars", "Paths"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Paths"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 21)));

        Control control = run("Paths", new StringWriter(), session);
        try (control) {
            Stop                 stop   = stops.next();
            List<StackFrameInfo> frames = session.stackTrace(stop.threadId());
            int                  report = frames.get(0).id();

            assertEquals("3", evaluate(session, report, "point.x").value());
            assertEquals("Int", evaluate(session, report, "point.x").type());
            assertEquals("3", evaluate(session, report, " ints[2] ").value());
            assertEquals("7", evaluate(session, report, "sum").value());
            Variable point = evaluate(session, report, "point");
            assertEquals("point", point.name());
            assertNotEquals(0, point.variablesReference());
            assertEquals("4", byName(read(session, point.variablesReference())).get("y").value());

            // what cannot be evaluated says why
            assertFails("There is no variable \"nope\" in this frame.", session, report, "nope");
            assertFails("ints[3]: index 3 is out of bounds for size 3.", session, report, "ints[3]");
            assertFails("\"ints[1]x\"" + NOT_EVALUATED, session, report, "ints[1]x");
            assertFails("point.z: Paths:Point has no field \"z\".", session, report, "point.z");
            assertFails("sum.x: Int has no fields to read.", session, report, "sum.x");
            assertFails("\"report(point, ints, text)\"" + NOT_EVALUATED, session, report, "report(point, ints, text)");

            // the caller's frame: another service's state is not read
            int run = frames.get(1).id();
            assertFails("counter.count: another service's state is read only while it is stopped.", session, run,
                    "counter.count");

            session.resume();
            Await.run(control::join);
            assertFails("The frame is not one of the stopped program's, so nothing can be evaluated in it.", session,
                    report, "sum");
        }
    }

    @Test
    public void operatorsRunTheRuntimesOwnOperationsAndComputeWhatTheProgramDoes() throws Exception {
        Path  source  = compile("Exprs", EXPRS);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Exprs"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 29)));

        StringWriter output  = new StringWriter();
        Control      control = run("Exprs", output, session);
        try (control) {
            Stop stop  = stops.next();
            int  frame = session.stackTrace(stop.threadId()).getFirst().id();

            // what the program computed, and the same operations evaluated
            assertEquals(evaluate(session, frame, "wrapped").value(), evaluate(session, frame, "small + 10").value());
            assertEquals("Int8", evaluate(session, frame, "small + 10").type());
            assertEquals(evaluate(session, frame, "product").value(), evaluate(session, frame, "f * 3").value());
            assertEquals(evaluate(session, frame, "sum").value(), evaluate(session, frame, "d + d + d").value());

            // Ecstasy's precedence, and each operator
            Map<String, String> values = new LinkedHashMap<>();
            values.put("i + 1", "8");
            values.put("i * 2 - 3 % 2", "13");
            values.put("(i + 1) * 2", "16");
            values.put("-i", "-7");
            values.put("~i", "-8");
            values.put("i << 2", "28");
            values.put("i & 3 | 8", "11");
            values.put("i ^ 1", "6");
            values.put("1 + 2", "3");
            values.put("octet > 200", "True");
            values.put("c == 'x' && c < 'y'", "True");
            values.put("s == \"ab\" && s < \"b\"", "True");
            values.put("flag && i > 5", "True");
            values.put("!flag || i < 0", "False");
            values.put("flag & False", "False");
            values.put("color == color && color != Null", "True");
            values.put("none == Null", "True");
            values.put("none ?: s", "\"ab\"");
            values.put("i > 5 ? i : 0", "7");
            values.put("1 < i < 10", "True");
            values.put("ints[i - 6]", "2");
            values.put("ints[1] + ints[2]", "5");
            values.put("point.x * point.y", "12");
            for (Map.Entry<String, String> entry : values.entrySet()) {
                assertEquals(entry.getValue(), evaluate(session, frame, entry.getKey()).value(), entry.getKey());
            }
            assertEquals("IntLiteral", evaluate(session, frame, "1 + 2").type());

            // what is not evaluated says why
            assertFails("i / 0 throws OutOfBounds: numbers.Int64 overflow", session, frame, "i / 0");
            assertFails("small + i: + takes two values of the same type, not Int8 and Int.", session, frame, "small + i");
            assertFails("small + 1000: 1000 is out of range for Int8.", session, frame, "small + 1000");
            assertFails("point + 1: + is not evaluated on Exprs:Point without running the program's code.", session,
                    frame, "point + 1");
            assertFails("point == point: == is not evaluated on Exprs:Point without running the program's code.", session,
                    frame, "point == point");
            assertFails("i is Int, not a Boolean.", session, frame, "!i");
            assertFails("\"1 < i > 0\"" + NOT_EVALUATED, session, frame, "1 < i > 0");
            assertFails("\"i = 3\"" + NOT_EVALUATED, session, frame, "i = 3");

            // code that an operation would run is not run, and leaves no trace: a toString() of the
            // program's own, and those the runtime does not make natively, which a string's + calls
            assertFails("s + named would run Named.toString(), which the debugger does not run here.", session, frame,
                    "s + named");
            assertFails("s + i would run Stringable.toString(), which the debugger does not run here.", session, frame,
                    "s + i");
            assertFails("s + s would run String.toString(), which the debugger does not run here.", session, frame, "s + s");

            session.resume();
            Await.run(control::join);
            assertEquals(7L, control.result());
            assertTrue(output.toString().contains("(x=3, y=4) <n>"), output.toString());
        }
    }

    @Test
    public void aBareNameIsAFieldOfThisWhenNoVariableHasIt() throws Exception {
        Path source = compile("Boxes", """
                module Boxes {
                    class Box(Int size) {
                        Int doubled() {
                            return size * 2;
                        }
                    }
                    Int run() = new Box(21).doubled();
                }
                """);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Boxes"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 4)));

        Control control = run("Boxes", new StringWriter(), session);
        try (control) {
            Stop stop  = stops.next();
            int  frame = session.stackTrace(stop.threadId()).getFirst().id();
            assertEquals("21", evaluate(session, frame, "size").value());
            assertEquals("21", evaluate(session, frame, "this.size").value());

            session.resume();
            Await.run(control::join);
            assertEquals(42L, control.result());
        }
    }

    @Test
    public void theListenerReadsVariablesOnTheStoppedFibersOwnThread() throws Exception {
        Path source  = compile("Reads", TWICE.replace("Twice", "Reads"));
        var  read    = new CompletableFuture<List<Variable>>();
        var  ref     = new AtomicReference<SessionDebugger>();
        var  session = debugger(stop -> {
            SessionDebugger self  = ref.get();
            int             frame = self.stackTrace(stop.threadId()).getFirst().id();
            self.variables(self.scopes(frame).getFirst().variablesReference())
                    .whenComplete((vars, e) -> {
                        if (e == null) {
                            read.complete(vars);
                        } else {
                            read.completeExceptionally(e);
                        }
                    });
        });
        ref.set(session);
        session.addModule(input().loadModule("Reads"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 12)));

        Control control = run("Reads", new StringWriter(), session);
        try (control) {
            Map<String, Variable> vars = byName(Await.get(read));
            assertEquals("21", vars.get("n").value());
            assertEquals("42", vars.get("result").value());
            session.resume();
            Await.run(control::join);
            assertEquals(42L, control.result());
        }
    }

    @Test
    public void stepsGoOverAndIntoCallsLineByLineAndOverAReturnToTheCallersNextLine()
            throws Exception {
        Path  source  = compile("Steps", STEPS);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Steps"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 4)));

        StringWriter output  = new StringWriter();
        Control      control = run("Steps", output, session);
        try (control) {
            Stop stop = stops.next();
            assertEquals("Steps.run:4", where(session, stop));

            // over the call on line 4
            stop = step(session, stops, stop, Step.OVER);
            assertEquals("step", stop.reason());
            assertEquals(List.of(), stop.breakpointIds());
            assertEquals("Steps.run:5", where(session, stop));

            // into the call on line 5, with its caller below
            stop = step(session, stops, stop, Step.IN);
            assertEquals("Steps.add:11", where(session, stop));
            assertEquals("Steps.run", session.stackTrace(stop.threadId()).get(1).name());

            stop = step(session, stops, stop, Step.OVER);
            assertEquals("Steps.add:12", where(session, stop));

            // over the return, to the caller's next line
            stop = step(session, stops, stop, Step.OVER);
            assertEquals("Steps.run:6", where(session, stop));
            assertFalse(output.toString().contains("3 6"), output.toString());

            // a fiber that does not wait cannot be stepped, and the program stays stopped
            assertFalse(session.step(stop.threadId() + 1000, Step.OVER));
            assertTrue(session.isStopped());

            stop = step(session, stops, stop, Step.OVER);
            assertEquals("Steps.run:7", where(session, stop));
            assertTrue(output.toString().contains("3 6"), output.toString());

            session.resume();
            Await.run(control::join);
            assertEquals(6L, control.result());
        }
    }

    @Test
    public void aStepOutStopsAtTheCallersNextLineAndABreakpointOnTheWayEndsAStep() throws Exception {
        Path  source  = compile("StepsOut", STEPS.replace("Steps", "StepsOut"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("StepsOut"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 11)));

        Control control = run("StepsOut", new StringWriter(), session);
        try (control) {
            Stop stop = stops.next();
            assertEquals("StepsOut.add:11", where(session, stop));

            stop = step(session, stops, stop, Step.OUT);
            assertEquals("step", stop.reason());
            assertEquals("StepsOut.run:5", where(session, stop));

            // stepping over line 5 runs its call into add, which stops at the breakpoint there
            stop = step(session, stops, stop, Step.OVER);
            assertEquals("breakpoint", stop.reason());
            assertEquals(List.of(1), stop.breakpointIds());
            assertEquals("StepsOut.add:11", where(session, stop));

            // the step ended there: resuming runs the program to its end
            session.resume();
            Await.run(control::join);
            assertEquals(6L, control.result());
        }
    }

    @Test
    public void anUncaughtExceptionStopsWhereItIsThrownWithTheExceptionAmongTheVariables()
            throws Exception {
        compile("Throws", THROWS);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Throws"));
        session.setExceptionStops(false, true);

        StringWriter output  = new StringWriter();
        Control      control = run("Throws", output, session);
        try (control) {
            // the exception that run() catches does not stop the program
            Stop stop = stops.next();
            assertTrue(output.toString().contains("caught"), output.toString());
            assertEquals("exception", stop.reason());
            assertEquals("Throws.check:16", where(session, stop));
            assertTrue(stop.description().startsWith("IllegalArgument"), stop.description());
            assertTrue(stop.description().endsWith(": uncaught one"), stop.description());

            List<StackFrameInfo> frames = session.stackTrace(stop.threadId());
            List<Variable>       vars   = read(session, session.scopes(frames.getFirst().id()).getFirst().variablesReference());
            assertEquals(SessionDebugger.EXCEPTION, vars.getFirst().name());
            assertTrue(vars.getFirst().type().contains("IllegalArgument"), vars.getFirst().type());
            assertEquals("1", byName(vars).get("n").value());

            // it stops the program once, not again as it leaves run()
            session.resume();
            Await.run(control::join);
            assertEquals(null, control.result());
            assertEquals(null, stops.poll());
        }
    }

    @Test
    public void everyThrownExceptionStopsWhenAskedAlsoOneThatIsCaught() throws Exception {
        compile("ThrowsAll", THROWS.replace("Throws", "ThrowsAll"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("ThrowsAll"));
        session.setExceptionStops(true, false);

        StringWriter output  = new StringWriter();
        Control      control = run("ThrowsAll", output, session);
        try (control) {
            Stop stop = stops.next();
            assertEquals("ThrowsAll.check:14", where(session, stop));
            assertTrue(stop.description().endsWith(": caught one"), stop.description());
            assertFalse(output.toString().contains("caught"), output.toString());

            session.resume();
            stop = stops.next();
            assertEquals("ThrowsAll.check:16", where(session, stop));
            assertTrue(output.toString().contains("caught"), output.toString());

            session.resume();
            Await.run(control::join);
            assertEquals(null, stops.poll());
        }
    }

    @Test
    public void aConditionalBreakpointStopsOnlyWhereItsConditionIsTrueAndItsHitCountIsReached()
            throws Exception {
        Path  source  = compile("Conditions", LOOP.replace("Loop", "Conditions"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Conditions"));
        assertEquals(List.of(new Breakpoint(1, 7, true, null)),
                session.setBreakpoints(source.toString(), List.of(new Line(1, 7, " even ", null, null))));

        StringWriter output  = new StringWriter();
        Control      control = run("Conditions", output, session);
        try (control) {
            // the hits where i is even: 0, 2 and 4
            for (String i : List.of("0", "2", "4")) {
                Stop stop = stops.next();
                assertEquals(List.of(1), stop.breakpointIds());
                assertEquals(i, evaluate(session, session.stackTrace(stop.threadId()).getFirst().id(), "i").value());
                session.resume();
            }
            Await.run(control::join);
            assertEquals(10L, control.result());
            assertEquals(null, stops.poll());
        }

        // the hit count counts the hits whose condition holds: the second even i is 2
        compile("Counts", LOOP.replace("Loop", "Counts"));
        Stops counted = new Stops();
        var   again   = debugger(counted);
        again.addModule(input().loadModule("Counts"));
        again.setBreakpoints(sourceDir.resolve("Counts.x").toString(), List.of(new Line(2, 7, "even", "2", null)));
        try (Control second = run("Counts", new StringWriter(), again)) {
            Stop stop = counted.next();
            assertEquals("2", evaluate(again, again.stackTrace(stop.threadId()).getFirst().id(), "i").value());
            again.resume();
            Await.run(second::join);
            assertEquals(null, counted.poll());
        }
    }

    @Test
    public void aResetResumesTheProgramWhichThenRunsWithoutStopping() throws Exception {
        Path  source  = compile("Resets", LOOP.replace("Loop", "Resets"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Resets"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 7, null, null, null)));
        session.setExceptionStops(true, false);

        try (Control control = run("Resets", new StringWriter(), session)) {
            stops.next();
            session.reset();
            Await.run(control::join);
            assertEquals(10L, control.result());
            assertEquals(null, stops.poll());
            assertFalse(session.isStopped());
        }
    }

    @Test
    public void conditionsAndLogMessagesAreExpressions() throws Exception {
        Path  source  = compile("Operators", LOOP.replace("Loop", "Operators"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Operators"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 7, "i % 2 == 0 && i > 0", null, null),
                new Line(2, 6, null, null, "i={i}, twice={i * 2}, odd={i % 2 != 0}")));

        try (Control control = run("Operators", new StringWriter(), session)) {
            for (String i : List.of("2", "4")) {
                Stop stop = stops.next();
                assertEquals(i, evaluate(session, session.stackTrace(stop.threadId()).getFirst().id(), "i").value());
                session.resume();
            }
            Await.run(control::join);
            assertEquals(10L, control.result());
            assertEquals(null, stops.poll());
            assertEquals(List.of("i=0, twice=0, odd=False", "i=1, twice=2, odd=True", "i=2, twice=4, odd=False",
                                 "i=3, twice=6, odd=True", "i=4, twice=8, odd=False"), stops.logged);
        }
    }

    @Test
    public void aLogpointLogsItsMessageWithTheValuesOfItsPathsAndDoesNotStop() throws Exception {
        Path  source  = compile("Logs", LOOP.replace("Loop", "Logs"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Logs"));
        session.setBreakpoints(source.toString(),
                List.of(new Line(1, 7, null, null, "i={i}, sum={sum} {nope}"), new Line(2, 9, null, null, "sum {sum")));

        StringWriter output  = new StringWriter();
        Control      control = run("Logs", output, session);
        try (control) {
            Await.run(control::join);
            assertEquals(10L, control.result());
            assertEquals(null, stops.poll());

            // a path that names nothing says why, and a brace without its pair is text
            String nope = "<There is no variable \"nope\" in this frame.>";
            assertEquals(List.of("i=0, sum=0 " + nope, "i=1, sum=0 " + nope, "i=2, sum=1 " + nope,
                                 "i=3, sum=3 " + nope, "i=4, sum=6 " + nope, "sum {sum"), stops.logged);
            assertTrue(output.toString().contains("sum 10"), output.toString());
        }
    }

    @Test
    public void aConditionThatCannotBeEvaluatedStopsAndSaysWhy() throws Exception {
        Path  source  = compile("BadCondition", LOOP.replace("Loop", "BadCondition"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("BadCondition"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 7, "sum", null, null)));

        try (Control control = run("BadCondition", new StringWriter(), session)) {
            Stop stop = stops.next();
            assertEquals("breakpoint", stop.reason());
            assertEquals("The condition cannot be evaluated: sum is Int, not a Boolean.", stop.description());
            session.terminate();
            Await.run(control::join);
        }
    }

    @Test
    public void anEnumValueWrittenByItsEnumerationsNameIsComparedWithAValueOfThatEnumeration() throws Exception {
        Path  source  = compile("Cards", CARDS);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Cards"));
        // by the enumeration's name alone, and by a path that ends in it
        session.setBreakpoints(source.toString(),
                List.of(new Line(1, 11, "rank == Rank.Queen && suit == Cards.Suit.Spades", null, null)));

        try (Control control = run("Cards", new StringWriter(), session)) {
            // the condition holds first for the Queen of Spades, the 14th card, and stopped at none before
            Stop stop  = stops.next();
            int  frame = top(session, stop.threadId());
            assertEquals("breakpoint", stop.reason());
            assertEquals("13", evaluate(session, frame, "count").value());
            assertEquals("Queen", evaluate(session, frame, "rank").value());
            assertEquals("Spades", evaluate(session, frame, "suit").value());

            // != and chained comparisons take it too, also on the left, and so does any enumeration
            assertEquals("True", evaluate(session, frame, "rank != Rank.Ace").value());
            assertEquals("True", evaluate(session, frame, "Rank.Queen == rank == Rank.Queen").value());
            assertEquals("True", evaluate(session, frame, "(count > 0) == Boolean.True").value());

            // the name of another enumeration, or of no value of it, says which; so does a value that
            // is not of an enumeration, and the enum value read where nothing compares it
            assertFails("suit == Rank.Queen: suit is a value of Suit, not of Rank.", session, frame, "suit == Rank.Queen");
            assertFails("rank == Rank.Queeen: Rank has no value \"Queeen\"; its values are Jack, Queen, King, Ace.", session,
                    frame, "rank == Rank.Queeen");
            assertFails("count == Rank.Queen: Rank.Queen is compared only with a value of its enumeration, and count is Int.",
                    session, frame, "count == Rank.Queen");
            assertFails("There is no variable \"Rank\" in this frame, and an enum value written by its enumeration's name,"
                    + " such as Rank.Queen, is read only where == or != compares it with a value of that enumeration.",
                    session, frame, "Rank.Queen");

            // a condition with a value the enumeration does not have stops at the next hit and says why
            session.setBreakpoints(source.toString(), List.of(new Line(2, 11, "rank == Rank.Queeen", null, null)));
            session.resume();
            Stop typo = stops.next();
            assertEquals("The condition cannot be evaluated: rank == Rank.Queeen: Rank has no value \"Queeen\"; its values"
                    + " are Jack, Queen, King, Ace.", typo.description());
            assertEquals("14", evaluate(session, top(session, typo.threadId()), "count").value());

            // a variable named like the enumeration is what its name reads
            session.setBreakpoints(source.toString(), List.of(new Line(3, 19)));
            session.resume();
            Stop pick   = stops.next();
            int  picked = top(session, pick.threadId());
            assertEquals("Cards.pick:19", where(session, pick));
            assertEquals("4", evaluate(session, picked, "Suit.size").value());
            assertFails("Suit.Spades: Cards:Box has no field \"Spades\".", session, picked, "suit == Suit.Spades");

            session.setBreakpoints(source.toString(), List.of());
            session.resume();
            Await.run(control::join);
            assertEquals(20L, control.result());
            assertNull(stops.poll());
        }
    }

    @Test
    public void aConditionHitCountOrLogMessageThatIsNotUnderstoodIsNotInstalled() throws Exception {
        Path source  = compile("NotUnderstood", LOOP.replace("Loop", "NotUnderstood"));
        var  session = debugger(_ -> {});
        session.addModule(input().loadModule("NotUnderstood"));

        assertEquals(List.of(new Breakpoint(1, 7, false, "The condition \"i >\"" + NOT_EVALUATED),
                             new Breakpoint(2, 7, false, "The hit count \"often\" is not N, to stop at the Nth hit,"
                                     + " or >= N, > N or % N, for a number N."),
                             new Breakpoint(3, 7, false, "The hit count \"% 0\" is not N, to stop at the Nth hit,"
                                     + " or >= N, > N or % N, for a number N."),
                             new Breakpoint(4, 7, false, "In the log message, \"i +\"" + NOT_EVALUATED),
                             new Breakpoint(5, 7, true, null)),
                session.setBreakpoints(source.toString(), List.of(new Line(1, 7, "i >", null, null),
                        new Line(2, 7, null, "often", null), new Line(3, 7, null, "% 0", null),
                        new Line(4, 7, null, null, "{i +}"), new Line(5, 7, "", " ", ""))));
    }

    @Test
    public void theExceptionThatStoppedTheProgramHasItsTypeTextStackTraceAndWhetherItIsCaught()
            throws Exception {
        compile("ThrowsInfo", THROWS.replace("Throws", "ThrowsInfo"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("ThrowsInfo"));
        session.setExceptionStops(true, false);

        try (Control control = run("ThrowsInfo", new StringWriter(), session)) {
            Stop          stop   = stops.next();
            ExceptionInfo caught = session.exceptionInfo(stop.threadId());
            assertEquals("IllegalState", caught.type());
            assertEquals("caught one", caught.text());
            // the stack where it was thrown, as the call stack shows it, without the runner that
            // hosts the program
            assertEquals("\n\tat check(Int) (ThrowsInfo.x:14)\n\tat run() (ThrowsInfo.x:5)\n\tat ^ThrowsInfo (run())\n",
                    caught.stackTrace());
            assertEquals(List.of("ThrowsInfo.check", "ThrowsInfo.run"),
                    session.stackTrace(stop.threadId()).stream().map(StackFrameInfo::name).toList());
            assertFalse(caught.uncaught());
            assertEquals(null, session.exceptionInfo(stop.threadId() + 1));

            session.resume();
            stop = stops.next();
            ExceptionInfo uncaught = session.exceptionInfo(stop.threadId());
            assertEquals("IllegalArgument", uncaught.type());
            assertEquals("uncaught one", uncaught.text());
            assertTrue(uncaught.uncaught());

            session.resume();
            Await.run(control::join);
            assertEquals(null, session.exceptionInfo(stop.threadId()));
        }
    }

    @Test
    public void exceptionStopsForSomeClassesStopForThemAndTheClassesThatExtendThem() throws Exception {
        // every thrown IllegalArgument: the caught IllegalState does not stop the program
        compile("ThrowsTyped", THROWS.replace("Throws", "ThrowsTyped"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("ThrowsTyped"));
        session.setExceptionStops(true, List.of("IllegalArgument", "OutOfBounds"), false, List.of());

        StringWriter output = new StringWriter();
        try (Control control = run("ThrowsTyped", output, session)) {
            Stop stop = stops.next();
            assertEquals("ThrowsTyped.check:16", where(session, stop));
            assertTrue(output.toString().contains("caught"), output.toString());
            session.resume();
            Await.run(control::join);
            assertEquals(null, stops.poll());
        }

        // an uncaught Exception: IllegalArgument extends it
        compile("ThrowsBase", THROWS.replace("Throws", "ThrowsBase"));
        Stops based = new Stops();
        var   again = debugger(based);
        again.addModule(input().loadModule("ThrowsBase"));
        again.setExceptionStops(false, List.of(), true, List.of("Exception"));
        try (Control control = run("ThrowsBase", new StringWriter(), again)) {
            Stop stop = based.next();
            assertEquals("ThrowsBase.check:16", where(again, stop));
            again.resume();
            Await.run(control::join);
            assertEquals(null, based.poll());
        }
    }

    @Test
    public void pauseStopsARunningProgramAtTheNextLineItReaches() throws Exception {
        compile("Ticks", TICKS);
        Stops        stops   = new Stops();
        var          session = debugger(stops);
        StringWriter output  = new StringWriter();
        Control      control = run("Ticks", output, session);
        try (control) {
            // once it has printed a tick, every line it reaches is in the loop or in the code the
            // loop calls
            Await.run(() -> {
                while (ticks(output) == 0) {
                    Thread.sleep(10);
                }
            });
            session.pause();
            Stop stop = stops.next();
            assertEquals("pause", stop.reason());
            // a pause stops at the next line of any code, also of the library code that the loop
            // calls to print a tick, whose frames are then above the loop's
            StackFrameInfo loop = session.stackTrace(stop.threadId()).getLast();
            assertEquals("Ticks.run", loop.name());
            assertTrue(loop.line() >= 7 && loop.line() <= 9, "stopped in the loop: " + loop.line());

            // a pause while stopped does nothing: the program runs on after it resumes, as a tick
            // it prints after the resume shows, which a pause still pending would have stopped first
            session.pause();
            int ticks = ticks(output);
            session.resume();
            Await.run(() -> {
                while (ticks(output) <= ticks) {
                    Thread.sleep(10);
                }
            });
            assertEquals(null, stops.poll());
            assertFalse(session.isStopped());
        }
        assertFalse(control.running());
    }

    @Test
    public void stopOnEntryStopsAtTheProgramsFirstLine() throws Exception {
        compile("Entry", TWICE.replace("Twice", "Entry"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        // the program's module is known, so the libraries that run before it do not stop it
        session.addModule(input().loadModule("Entry"));
        session.stopOnEntry();

        StringWriter output  = new StringWriter();
        Control      control = run("Entry", output, session);
        try (control) {
            Stop stop = stops.next();
            assertEquals("entry", stop.reason());
            StackFrameInfo top = session.stackTrace(stop.threadId()).getFirst();
            assertEquals("Entry.run", top.name());
            assertTrue(top.line() <= 4, "stopped before the first print: " + top.line());
            assertFalse(output.toString().contains("before"), output.toString());

            session.resume();
            Await.run(control::join);
            assertEquals(42L, control.result());
        }
    }

    @Test
    public void assertDebugStopsTheProgram() throws Exception {
        compile("Pauses", """
                module Pauses {
                    void run() {
                        @Inject Console console;
                        assert:debug;
                        console.print("resumed");
                    }
                }
                """);
        Stops        stops   = new Stops();
        var          session = debugger(stops);
        StringWriter output  = new StringWriter();
        Control      control = run("Pauses", output, session);
        try (control) {
            Stop stop = stops.next();
            assertEquals("assert:debug", stop.description());
            assertEquals(4, session.stackTrace(stop.threadId()).getFirst().line());
            session.resume();
            Await.run(control::join);
            assertTrue(output.toString().contains("resumed"), output.toString());
        }
    }

    @Test
    public void whileStoppedAFiberOfAnotherServiceWaitsAtItsNextLine() throws Exception {
        Path  source  = compile("Holds", HOLDS);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Holds"));
        assertTrue(session.setBreakpoints(source.toString(), List.of(new Line(1, 16))).getFirst().verified());

        Control control = run("Holds", new StringWriter(), session);
        Stop    stop    = stops.next();
        // the spinning fiber, on a thread of its own, reaches a line of its loop and waits there
        int spinner = waitingAtLines(session, 2).get(1);
        assertEquals("Spinner.spin", session.stackTrace(spinner).getFirst().name());
        assertEquals(stop.threadId(), session.threads().getFirst().id());

        session.resume();
        // the spinner never ends on its own; closing the run ends it. Not in a try-with-resources:
        // closing again after a close that timed out would wait without a limit
        Await.run(control::close);
        assertFalse(control.running());
    }

    @Test
    public void anotherServicesWaitingFiberHasItsVariablesAndStandsStillAndAStepEndsInTheSteppedFiber()
            throws Exception {
        Path  source  = compile("Shares", HOLDS.replace("Holds", "Shares"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Shares"));
        assertTrue(session.setBreakpoints(source.toString(), List.of(new Line(1, 16))).getFirst().verified());

        StringWriter output  = new StringWriter();
        Control      control = run("Shares", output, session);
        Stop         stop    = stops.next();
        waitingAtLines(session, 2);

        // the spinner's frame has its variables, which its own thread reads, and its service's
        // state stands still while the program is stopped
        int                   spinner = waitingAtLines(session, 2).get(1);
        int                   frame   = session.stackTrace(spinner).getFirst().id();
        Map<String, Variable> spin    = byName(read(session, session.scopes(frame).getFirst().variablesReference()));
        assertTrue(spin.containsKey("count"), spin.keySet().toString());
        String spins = byName(read(session, spin.get("this").variablesReference())).get("spins").value();
        Thread.sleep(200);
        assertEquals(spins, evaluate(session, frame, "spins").value());

        // the spinner runs on during a step over in run(), which ends at run()'s next line
        Stop stepped = step(session, stops, stop, Step.OVER);
        assertEquals("step", stepped.reason());
        assertEquals("Shares.run:17", where(session, stepped));
        assertTrue(output.toString().contains("spinning"), output.toString());
        assertFalse(output.toString().contains("stepped"), output.toString());

        session.resume();
        // as above, the run is closed outside a try-with-resources
        Await.run(control::close);
        assertFalse(control.running());
    }

    @Test
    public void aStepGoesIntoACallToAnotherServiceAndOutToItsCallerOnTheCallingFiber() throws Exception {
        Path  source  = compile("Calls", CALLS);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Calls"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 13)));

        Control control = run("Calls", new StringWriter(), session);
        try (control) {
            Stop stop = stops.next();
            assertEquals("Calls.run:13", where(session, stop));

            // into the call: the service's own fiber stops, and its stack goes on with its caller's
            Stop into = step(session, stops, stop, Step.IN);
            assertEquals("Counter.add:6", where(session, into));
            assertNotEquals(stop.threadId(), into.threadId());
            List<StackFrameInfo> frames = session.stackTrace(into.threadId());
            assertEquals("Calls.run", frames.get(1).name());
            assertEquals(13, frames.get(1).line());

            // the service's frame has its variables and its service's state; the caller's frame,
            // of another fiber, has none
            int                   add    = frames.get(0).id();
            Map<String, Variable> locals = byName(read(session, session.scopes(add).getFirst().variablesReference()));
            assertEquals("2", locals.get("n").value());
            assertEquals("0", byName(read(session, locals.get("this").variablesReference())).get("count").value());
            assertEquals("0", evaluate(session, add, "count").value());
            assertTrue(session.scopes(frames.get(1).id()).isEmpty());

            // out of it, to the caller's next line, on the calling fiber
            Stop out = step(session, stops, into, Step.OUT);
            assertEquals("Calls.run:14", where(session, out));
            assertEquals(stop.threadId(), out.threadId());
            assertEquals("2", evaluate(session, session.stackTrace(out.threadId()).getFirst().id(), "first").value());

            session.resume();
            Await.run(control::join);
            assertEquals(7L, control.result());
        }
    }

    @Test
    public void aStopsFrameIdsAndReferencesAreNotTheNextStopsAndReadNothingThere() throws Exception {
        Path  source  = compile("Stale", STALE);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Stale"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 8)));

        Control control = run("Stale", new StringWriter(), session);
        try (control) {
            Stop     first  = stops.next();
            int      frame  = session.stackTrace(first.threadId()).getFirst().id();
            int      locals = session.scopes(frame).getFirst().variablesReference();
            Variable point  = byName(read(session, locals)).get("point");
            assertEquals("1", byName(read(session, point.variablesReference())).get("y").value());

            // the next stop, at the same line of the same frame, hands out handles of its own
            session.resume();
            Stop     second     = stops.next();
            int      nextFrame  = session.stackTrace(second.threadId()).getFirst().id();
            int      nextLocals = session.scopes(nextFrame).getFirst().variablesReference();
            Variable nextPoint  = byName(read(session, nextLocals)).get("point");
            assertEquals(first.threadId(), second.threadId());
            assertEquals("2", byName(read(session, nextPoint.variablesReference())).get("y").value());
            assertTrue(Collections.disjoint(List.of(frame, locals, point.variablesReference()),
                    List.of(nextFrame, nextLocals, nextPoint.variablesReference())));

            // the first stop's handles name nothing now, neither its values nor this stop's
            assertTrue(session.scopes(frame).isEmpty());
            assertTrue(read(session, locals).isEmpty());
            assertTrue(read(session, point.variablesReference()).isEmpty());
            assertFails("The frame is not one of the stopped program's, so nothing can be evaluated in it.", session,
                    frame, "point.y");

            // a step resumes the program too, which ends this stop's handles
            step(session, stops, second, Step.OVER);
            assertTrue(session.scopes(nextFrame).isEmpty());
            assertTrue(read(session, nextLocals).isEmpty());

            session.setBreakpoints(source.toString(), List.of());
            session.resume();
            Await.run(control::join);
            assertEquals(6L, control.result());
        }
    }

    @Test
    public void aReadOrEvaluationAskedForAsTheProgramResumesIsAnsweredWithNothingOrWhy() throws Exception {
        Path  source  = compile("Races", TWICE.replace("Twice", "Races"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Races"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 12)));

        Control control = run("Races", new StringWriter(), session);
        try (control) {
            Stop stop   = stops.next();
            int  frame  = session.stackTrace(stop.threadId()).getFirst().id();
            int  locals = session.scopes(frame).getFirst().variablesReference();

            // the stopped fiber makes reads while it holds the debugger's lock, which this thread
            // holds until the program has resumed, so it never makes these
            CompletableFuture<List<Variable>> vars;
            CompletableFuture<Variable>       value;
            synchronized (session) {
                vars  = session.variables(locals);
                value = session.evaluate(frame, "n");
                session.resume();
            }
            assertTrue(Await.get(vars).isEmpty());
            assertFails("The program resumed before the expression was evaluated.", value);

            Await.run(control::join);
            assertEquals(42L, control.result());
        }
    }

    @Test
    public void runningCodeAnswersWithItsValuesToStringAndWhatItChangesStaysChanged() throws Exception {
        Path  source  = compile("Runs", RUNS);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Runs"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 37)));

        StringWriter output  = new StringWriter();
        Control      control = run("Runs", output, session);
        try (control) {
            Stop                 stop   = stops.next();
            List<StackFrameInfo> frames = session.stackTrace(stop.threadId());
            int                  show   = frames.get(0).id();
            int                  caller = frames.get(1).id();

            // a call runs, and what it changes stays changed, also for what is read afterwards
            Variable bumped = runCode(session, show, "box.bump(n)");
            assertEquals("box.bump(n)", bumped.name());
            assertEquals("5", bumped.value());
            assertEquals("Int", bumped.type());
            assertEquals("5", evaluate(session, show, "box.count").value());

            // an object's value is its toString(), and it has its fields as a variable does
            Variable box = runCode(session, show, "box");
            assertEquals("Box(5)", box.value());
            assertEquals("Runs:Box", box.type());
            assertEquals("5", byName(read(session, box.variablesReference())).get("count").value());
            assertEquals("15", runCode(session, show, "box.count * 2 + n").value());

            // an expression without a value runs as a statement
            Variable printed = runCode(session, show, "console.print(\"from the console\")");
            assertEquals(SessionDebugger.NO_VALUE, printed.value());
            assertTrue(output.toString().contains("from the console"), output.toString());

            // in the caller's frame, a call into a service that is idle runs too
            assertEquals("2", runCode(session, caller, "counter.add(2)").value());
            assertEquals("2", runCode(session, caller, "counter.count").value());

            // the program is stopped where it was, and goes on as before
            assertTrue(session.isStopped());
            assertEquals("Runs.show:37", where(session, stop));
            assertFalse(output.toString().contains("box 5"), output.toString());
            session.resume();
            Await.run(control::join);
            assertTrue(output.toString().contains("box 5"), output.toString());
            assertEquals(10L, control.result());
            assertEquals(null, stops.poll());
        }
    }

    @Test
    public void anObjectsComputedPropertiesAndToStringAreLazyVariablesWhoseReadRunsTheirCode() throws Exception {
        Path  source  = compile("Values", VALUES);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Values"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 34)));
        // ordinary getters may take a loaded machine longer than ON_DEMAND; spin, below, checks it
        session.setOnDemandLimit(Await.LIVELOCK);

        StringWriter output  = new StringWriter();
        Control      control = run("Values", output, session);
        try (control) {
            Stop stop   = stops.next();
            int  frame  = session.stackTrace(stop.threadId()).getFirst().id();
            var  locals = byName(read(session, session.scopes(frame).getFirst().variablesReference()));

            // a const's fields come first, then its computed property and its toString(), which are lazy
            List<Variable> point = read(session, locals.get("point").variablesReference());
            assertEquals(List.of("x", "y", "sum", SessionDebugger.TO_STRING), point.stream().map(Variable::name).toList());
            assertFalse(point.get(0).lazy());
            Variable sum = point.get(2);
            assertTrue(sum.lazy());
            assertEquals(SessionDebugger.LAZY, sum.value());
            assertEquals("", sum.type());

            // reading a lazy variable runs its code, the getter or toString(), and answers with its value
            assertEquals(List.of(new Variable("sum", "7", "Int", 0)), read(session, sum.variablesReference()));
            assertEquals(List.of(new Variable(SessionDebugger.TO_STRING, "\"(3, 4)\"", "String", 0)),
                    read(session, point.get(3).variablesReference()));

            // what a getter changes stays changed; one that throws, or does not end in time, says why
            var box = byName(read(session, locals.get("box").variablesReference()));
            assertEquals(List.of("count", "twice", "spin", "fail", "bumped", SessionDebugger.TO_STRING),
                    read(session, locals.get("box").variablesReference()).stream().map(Variable::name).toList());
            assertEquals("10", read(session, box.get("twice").variablesReference()).getFirst().value());
            assertEquals("6", read(session, box.get("bumped").variablesReference()).getFirst().value());
            assertEquals("6", evaluate(session, frame, "box.count").value());
            assertFails("fail threw IllegalState: no.", session.variables(box.get("fail").variablesReference()));
            session.setOnDemandLimit(SessionDebugger.ON_DEMAND);
            assertFails("spin did not finish within 1 second, so it was ended.",
                    session.variables(box.get("spin").variablesReference()));
            session.setOnDemandLimit(Await.LIVELOCK);
            assertEquals("\"Box\"", read(session, box.get(SessionDebugger.TO_STRING).variablesReference()).getFirst().value());

            // the program is stopped where it was, and goes on with what the getters changed
            assertTrue(session.isStopped());
            session.resume();
            assertEquals(List.of(), read(session, sum.variablesReference()));
            Await.run(control::join);
            assertTrue(output.toString().contains("7 6"), output.toString());
            assertEquals(6L, control.result());
            assertEquals(null, stops.poll());
        }
    }

    @Test
    public void integersShowInHexadecimalWhenAskedAndMutableObjectsHaveIdentityCodes() throws Exception {
        Path  source  = compile("Formats", FORMATS);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Formats"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 23)));

        Control control = run("Formats", new StringWriter(), session);
        try (control) {
            Stop stop  = stops.next();
            int  frame = session.stackTrace(stop.threadId()).getFirst().id();
            int  scope = session.scopes(frame).getFirst().variablesReference();
            var  plain = byName(read(session, scope));
            var  hex   = byName(Await.get(session.variables(scope, true)));

            // in decimal by default, and in hexadecimal when asked: a negative value of a type of fixed size in its
            // two's complement
            assertEquals(List.of("255", "-1", "-1", "200", "-2", "18446744073709551615"),
                    Stream.of("big", "minus", "small", "octet", "wide", "top").map(name -> plain.get(name).value()).toList());
            assertEquals(List.of("0xFF", "0xFFFFFFFFFFFFFFFF", "0xFF", "0xC8", "0x" + "F".repeat(31) + "E", "0xFFFFFFFFFFFFFFFF"),
                    Stream.of("big", "minus", "small", "octet", "wide", "top").map(name -> hex.get(name).value()).toList());
            assertEquals("Int8", hex.get("small").type());

            // an evaluation, a run, a field and a lazy variable's value too
            assertEquals("0x100", Await.get(session.evaluate(frame, "big + 1", true)).value());
            assertEquals("0x1FE", Await.get(session.run(frame, "big * 2", Await.LIVELOCK, false, true)).value());
            assertEquals("510", runCode(session, frame, "big * 2").value());
            var one = byName(Await.get(session.variables(plain.get("one").variablesReference(), true)));
            assertEquals("0x8", one.get("count").value());
            assertEquals("0x10", Await.get(session.variables(one.get("twice").variablesReference(), true)).getFirst().value());

            // a mutable object or array has an identity code that tells it from another with the same fields, the
            // same at each read; a const has none
            String first  = plain.get("one").value();
            String second = plain.get("two").value();
            assertTrue(first.matches(".+ #\\d+"), first);
            assertTrue(second.matches(".+ #\\d+"), second);
            assertNotEquals(first, second);
            assertEquals(first, byName(read(session, scope)).get("one").value());
            assertTrue(plain.get("list").value().matches("Int\\[1] #\\d+"), plain.get("list").value());
            assertFalse(plain.get("pair").value().contains("#"), plain.get("pair").value());
            assertFalse(plain.get("big").value().contains("#"), plain.get("big").value());

            session.resume();
            Await.run(control::join);
            assertEquals(0L, control.result());
        }
    }

    @Test
    public void aLargeArrayIsReadAPageAtATimeAndAFilterTakesTheNamedOrIndexedChildren() throws Exception {
        Path  source  = compile("Pages", PAGES);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Pages"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 5)));

        Control control = run("Pages", new StringWriter(), session);
        try (control) {
            Stop     stop    = stops.next();
            int      frame   = session.stackTrace(stop.threadId()).getFirst().id();
            int      scope   = session.scopes(frame).getFirst().variablesReference();
            Variable squares = byName(read(session, scope)).get("squares");
            assertEquals(250, squares.elements());
            assertEquals(0, byName(read(session, scope)).get("console").elements());

            // all of them, as before: the first 100, then how many more
            List<Variable> first = read(session, squares.variablesReference());
            assertEquals(101, first.size());
            assertEquals(new Variable("...", "150 more", "", 0), first.getLast());

            // a page, which may end at the array's end, and the elements are its indexed children only
            List<Variable> page = page(session, squares.variablesReference(), Filter.INDEXED, 200, 50);
            assertEquals(50, page.size());
            assertEquals(List.of("[200]", "40000"), List.of(page.getFirst().name(), page.getFirst().value()));
            assertEquals(List.of("[249]", "62001"), List.of(page.getLast().name(), page.getLast().value()));
            assertEquals(10, page(session, squares.variablesReference(), Filter.ALL, 240, 100).size());
            assertEquals(List.of(), page(session, squares.variablesReference(), Filter.NAMED, 0, 0));

            // a part that starts at the array's end, or past it, is empty, and says no more there, as DAP's
            // 'variables' request specifies for a start past the available variables
            assertEquals(List.of(), page(session, squares.variablesReference(), Filter.INDEXED, 250, 50));
            assertEquals(List.of(), page(session, squares.variablesReference(), Filter.INDEXED, 300, 50));
            assertEquals(List.of(), page(session, squares.variablesReference(), Filter.ALL, 300, 0));

            // a frame's locals are its named children, a part of them at a time too
            assertEquals(List.of(), page(session, scope, Filter.INDEXED, 0, 0));
            assertEquals(read(session, scope).stream().map(Variable::name).toList().subList(1, 2),
                    page(session, scope, Filter.NAMED, 1, 1).stream().map(Variable::name).toList());
            assertEquals(List.of(), page(session, scope, Filter.NAMED, 100, 0));

            session.resume();
            Await.run(control::join);
            assertEquals(62001L, control.result());
        }
    }

    @Test
    public void aLocalAFieldOrAnElementTakesTheValueOfAnExpressionOfItsTypeAndTheProgramGoesOnWithIt() throws Exception {
        Path  source  = compile("Sets", SETS);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Sets"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 18)));

        StringWriter output  = new StringWriter();
        Control      control = run("Sets", output, session);
        try (control) {
            Stop stop   = stops.next();
            int  frame  = session.stackTrace(stop.threadId()).getFirst().id();
            int  scope  = session.scopes(frame).getFirst().variablesReference();
            var  locals = byName(read(session, scope));

            // a local takes the value of an expression, a literal of the local's type, such as an Int8's
            assertEquals(new Variable("n", "41", "Int", 0), set(session, scope, "n", "n * 2 + 1"));
            assertEquals("41", byName(read(session, scope)).get("n").value());
            assertEquals(new Variable("small", "5", "Int8", 0), set(session, scope, "small", "5"));
            assertEquals("\"bye\"", set(session, scope, "text", "\"bye\"").value());
            assertFails("300: 300 is out of range for Int8.", session.setVariable(scope, "small", "300", false));
            assertFails("\"text\" is String, not Int, so n cannot take it.", session.setVariable(scope, "n", "\"text\"", false));
            assertFails("this cannot be changed.", session.setVariable(scope, "this", "n", false));
            assertFails("There is no variable \"nope\" in this frame.", session.setVariable(scope, "nope", "1", false));

            // a mutable object's field, and an element of a mutable array; not a computed property, nor what is immutable
            int box = locals.get("box").variablesReference();
            assertEquals("7", set(session, box, "count", "7").value());
            assertFails("twice is computed by its getter, and has no field to change.", session.setVariable(box, "twice", "1", false));
            assertFails("Sets:Box has no field nope.", session.setVariable(box, "nope", "1", false));
            int list = locals.get("list").variablesReference();
            assertEquals("9", set(session, list, "[1]", "9").value());
            assertFails("[5] is not an element of the array, whose size is 3.", session.setVariable(list, "[5]", "9", false));
            assertFails("x is a field of an immutable Sets:Point, which cannot be changed.",
                    session.setVariable(locals.get("point").variablesReference(), "x", "5", false));
            var refused = assertThrows(ExecutionException.class, () -> Await.get(session.setVariable(locals.get("fixed").variablesReference(),
                    "[0]", "5", false)));
            assertTrue(refused.getCause().getMessage().startsWith("[0] cannot be changed: "), refused.getCause().getMessage());

            // the program goes on with the new values
            session.resume();
            Await.run(control::join);
            assertTrue(output.toString().contains("41 5 bye 7 [0, 9, 2] 1 [1, 2, 3]"), output.toString());
            assertEquals(57L, control.result());
        }
    }

    @Test
    public void aNameTypedInAStoppedFrameCompletesToItsVariablesOrToTheMembersOfTheValueBeforeADot() throws Exception {
        Path  source  = compile("Completes", COMPLETES);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Completes"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 7), new Line(2, 18)));

        StringWriter output  = new StringWriter();
        Control      control = run("Completes", output, session);
        try (control) {
            // in a Box's own method, the members of this are all of its own, the private ones too
            Stop bumps  = stops.next();
            int  inside = session.stackTrace(bumps.threadId()).getFirst().id();
            var  hidden = new Completions(0, 2, List.of(new Completion("hidden", "field")));
            assertEquals(hidden, complete(session, inside, "hi", 2));
            assertEquals(new Completions(5, 2, hidden.items()), complete(session, inside, "this.hi", 7));
            assertEquals(new Completions(0, 2, List.of(new Completion("count", "field"))), complete(session, inside, "co", 2));
            session.resume();

            Stop stop  = stops.next();
            int  frame = session.stackTrace(stop.threadId()).getFirst().id();
            var  box   = new Completion("box", "variable");
            var  boxes = new Completion("boxes", "variable");

            // the frame's variables, innermost first, and the members of this, which is the module
            assertEquals(new Completions(0, 2, List.of(boxes, box)), complete(session, frame, "bo", 2));
            assertEquals(new Completions(0, 2, List.of(new Completion("text", "variable"))), complete(session, frame, "te", 2));
            assertEquals(new Completions(0, 2, List.of(new Completion("run", "method"))), complete(session, frame, "ru", 2));

            // after a dot, the public members of the value before it: fields, properties, then methods,
            // and not the private field
            assertEquals(new Completions(4, 0, List.of(new Completion("count", "field"), new Completion("twice", "property"),
                    new Completion("bump", "method"), new Completion("equals", "method"),
                    new Completion("makeImmutable", "method"), new Completion("toString", "method"))),
                    complete(session, frame, "box.", 4));
            assertEquals(new Completions(17, 2, List.of(new Completion("twice", "property"))),
                    complete(session, frame, "count + boxes[0].tw", 19));
            assertEquals(new Completions(5, 3, List.of(new Completion("toUppercase", "method"))),
                    complete(session, frame, "text.toU", 8));
            assertEquals(new Completions(5, 2, List.of(new Completion("run", "method"))), complete(session, frame, "this.ru", 7));

            // the name ends at the offset, wherever that is in the text, and a path that cannot be
            // evaluated has no members
            assertEquals(new Completions(4, 3, List.of(new Completion("count", "field"))),
                    complete(session, frame, "box.cou + 1", 7));
            assertEquals(new Completions(5, 1, List.of()), complete(session, frame, "nope.x", 6));
            assertFails("The frame is not one of the stopped program's, so nothing can be evaluated in it.",
                    session.completions(frame + 1000, "bo", 2));

            // nothing of the program ran, and once it resumes, its frames are not stopped ones
            session.resume();
            Await.run(control::join);
            assertTrue(output.toString().contains("3 1 1 hi"), output.toString());
            assertEquals(3L, control.result());
            assertFails("The frame is not one of the stopped program's, so nothing can be evaluated in it.",
                    session.completions(frame, "bo", 2));
        }
    }

    @Test
    public void nothingStopsARunsCodeAndWhatItThrowsOrWhyItDoesNotCompileIsItsAnswer() throws Exception {
        Path  source  = compile("Unstopped", RUNS.replace("Runs", "Unstopped"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Unstopped"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 37), new Line(2, 6)));
        session.setExceptionStops(true, true);

        Control control = run("Unstopped", new StringWriter(), session);
        try (control) {
            Stop stop = stops.next();
            int  show = session.stackTrace(stop.threadId()).getFirst().id();

            // neither the breakpoint in bump() nor the exception stops stop the run's code
            assertEquals("1", runCode(session, show, "box.bump(1)").value());
            assertFails("box.fail() threw IllegalState: no.", session.run(show, "box.fail()", Await.LIVELOCK));
            assertEquals(null, stops.poll());

            var failure = assertThrows(ExecutionException.class,
                    () -> Await.get(session.run(show, "nope + 1", Await.LIVELOCK)));
            Throwable cause  = failure.getCause() instanceof CompletionException wrapped ? wrapped.getCause() : failure.getCause();
            String    reason = cause.getMessage();
            assertTrue(reason.startsWith("nope + 1 does not compile: "), reason);
            assertFails("The frame is not one of the stopped program's, so nothing can be evaluated in it.",
                    session.run(show + 1000, "n", Await.LIVELOCK));

            // the run's exception was its own: the program goes on from where it stopped
            session.setBreakpoints(source.toString(), List.of());
            session.setExceptionStops(false, false);
            session.resume();
            Await.run(control::join);
            assertEquals(6L, control.result());
        }
    }

    @Test
    public void codeRunAtAnExceptionStopLeavesTheProgramsOwnExceptionToBeCaughtAsBefore() throws Exception {
        compile("Rethrows", THROWS.replace("Throws", "Rethrows"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Rethrows"));
        session.setExceptionStops(true, false);

        StringWriter output  = new StringWriter();
        Control      control = run("Rethrows", output, session);
        try (control) {
            // stopped at the IllegalState that run() catches
            Stop stop = stops.next();
            assertEquals("Rethrows.check:14", where(session, stop));
            int check = session.stackTrace(stop.threadId()).getFirst().id();

            // the run throws another exception, which is its answer and stops nothing
            assertEquals("1", runCode(session, check, "n + 1").value());
            assertFails("check(1) threw IllegalArgument: uncaught one.", session.run(check, "check(1)", Await.LIVELOCK));
            assertEquals(null, stops.poll());

            // the program's own exception goes on as it did: run() catches it and prints "caught"
            session.setExceptionStops(false, false);
            session.resume();
            Await.run(control::join);
            assertTrue(output.toString().contains("caught"), output.toString());
            assertEquals(null, control.result());
        }
    }

    @Test
    public void readsAndOtherRunsWaitForARunAndTheProgramsResumeEndsOne() throws Exception {
        Path                  source  = compile("Waits", TWICE.replace("Twice", "Waits"));
        Stops                 stops   = new Stops();
        var                   session = debugger(stops);
        BlockingQueue<String> lines   = new LinkedBlockingQueue<>();
        Semaphore             reading = new Semaphore(0);
        session.addModule(input().loadModule("Waits"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 11)));

        Control control = run("Waits", new StringWriter(), session, _ -> {
            reading.release();
            try {
                return Await.poll(lines);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        });
        try (control) {
            Stop                 stop   = stops.next();
            List<StackFrameInfo> frames = session.stackTrace(stop.threadId());
            int                  twice  = frames.get(0).id();
            int                  caller = frames.get(1).id();
            int                  locals = session.scopes(twice).getFirst().variablesReference();

            // the run waits for a line of input; a read of its fiber's frames and another run,
            // asked for meanwhile, wait for it, one at a time
            CompletableFuture<Variable> line = session.run(caller, "console.readLine()", Await.LIVELOCK);
            assertTrue(Await.tryAcquire(reading), () -> "not read: " + answer(line));
            CompletableFuture<List<Variable>> vars   = session.variables(locals);
            CompletableFuture<Variable>       second = session.run(caller, "console.readLine()", Await.LIVELOCK);
            // the run cannot answer before its line is typed, and neither can a read or a run that
            // waits for it; each answer comes on a thread of its own, so the order in which they
            // come is not the order in which they were made
            assertFalse(vars.isDone());
            assertFalse(second.isDone());

            // the read is made once the run ends, and the other run starts after it: the read
            // answers while that run waits for a line of its own, and the run takes the next line
            lines.add("typed");
            assertEquals("typed", Await.get(line).value());
            assertEquals("21", byName(Await.get(vars)).get("n").value());
            assertTrue(Await.tryAcquire(reading), () -> "not read: " + answer(second));
            lines.add("next");
            assertEquals("next", Await.get(second).value());

            // a run that the program's resume finds in progress ends at once; its code, which waits
            // for input, unwinds once it has its line, and the program then goes on
            CompletableFuture<Variable> resumed = session.run(caller, "console.readLine()", Await.LIVELOCK);
            assertTrue(Await.tryAcquire(reading), () -> "not read: " + answer(resumed));
            session.resume();
            assertFails("The program resumed before the expression was evaluated.", resumed);
            lines.add("later");
            Await.run(control::join);
            assertEquals(42L, control.result());
        }
    }

    @Test
    public void aRunEndsAtItsTimeLimitAlsoWhenItsCodeCatchesExceptionsAndTheProgramStaysStopped()
            throws Exception {
        Path  source  = compile("Ends", ENDS);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Ends"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 5)));

        Control control = run("Ends", new StringWriter(), session);
        try (control) {
            Stop     stop  = stops.next();
            int      frame = session.stackTrace(stop.threadId()).getFirst().id();
            Duration limit = Duration.ofMillis(300);

            // the code unwinds, so the next run starts at once
            assertFails("forever(n) did not finish within 300 ms, so it was ended.",
                    session.run(frame, "forever(n)", limit));
            assertEquals("4", runCode(session, frame, "n + 1").value());

            // also when it catches the exception that unwinds it, which is raised again at each line
            assertFails("stubborn(n) did not finish within 300 ms, so it was ended.",
                    session.run(frame, "stubborn(n)", limit));
            assertEquals("4", runCode(session, frame, "n + 1").value());

            // the program is stopped where it was, and goes on from there
            assertTrue(session.isStopped());
            assertEquals("Ends.run:5", where(session, stop));
            session.resume();
            Await.run(control::join);
            assertEquals(3L, control.result());
        }
    }

    @Test
    public void cancellingARunOrResumingTheProgramEndsTheRunsCode() throws Exception {
        Path  source  = compile("Cancels", ENDS.replace("Ends", "Cancels"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Cancels"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 5)));

        // each run's code reads a line before it loops, so its read shows that the run is in
        // progress, not still waiting for the stopped fiber to start it
        Semaphore reading = new Semaphore(0);
        Control   control = run("Cancels", new StringWriter(), session, _ -> {
            reading.release();
            return "";
        });
        try (control) {
            Stop stop  = stops.next();
            int  frame = session.stackTrace(stop.threadId()).getFirst().id();

            // a cancelled run's code unwinds, so the next run starts
            CompletableFuture<Variable> cancelled = session.run(frame, "forever(n + console.readLine().size)", Await.LIVELOCK);
            assertTrue(Await.tryAcquire(reading), () -> "not read: " + answer(cancelled));
            assertTrue(cancelled.cancel(true));
            assertEquals("4", runCode(session, frame, "n + 1").value());

            // the program's resume ends a run in progress, and the program goes on
            CompletableFuture<Variable> resumed = session.run(frame, "forever(n + console.readLine().size)", Await.LIVELOCK);
            assertTrue(Await.tryAcquire(reading), () -> "not read: " + answer(resumed));
            session.resume();
            assertFails("The program resumed before the expression was evaluated.", resumed);
            Await.run(control::join);
            assertEquals(3L, control.result());
        }
    }

    @Test
    public void closingTheProgramEndsARunInProgress() throws Exception {
        Path  source  = compile("Terminates", ENDS.replace("Ends", "Terminates"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Terminates"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 5)));

        // the run's code reads a line before it loops, so its read shows that the run is in progress
        Semaphore reading = new Semaphore(0);
        Control   control = run("Terminates", new StringWriter(), session, _ -> {
            reading.release();
            return "";
        });
        Stop stop  = stops.next();
        int  frame = session.stackTrace(stop.threadId()).getFirst().id();

        CompletableFuture<Variable> running = session.run(frame, "forever(n + console.readLine().size)", Await.LIVELOCK);
        assertTrue(Await.tryAcquire(reading), () -> "not read: " + answer(running));
        // not in a try-with-resources: closing again after a close that timed out would wait without a limit
        Await.run(control::close);
        assertFails("The program was stopped before the expression ran to its end.", running);
        assertFalse(control.running());

        // the stop's clock runs again, although its fiber ended in the run: the next run, whose
        // service is still at work when run() returns, ends, as the runner waits on that clock
        // until its services have nothing left to do
        compile("Afterwards", """
                module Afterwards {
                    service Worker {
                        Int work() {
                            Int sum = 0;
                            for (Int i : 0 ..< 100_000) {
                                sum += i;
                            }
                            return sum;
                        }
                    }

                    void run() {
                        Worker worker = new Worker();
                        worker.work^();
                    }
                }
                """);
        Control after = run("Afterwards", new StringWriter(), null);
        Await.run(after::join);
        // the close is what waits on that clock, so it too has a limit, outside a try-with-resources
        Await.run(after::close);
    }

    @Test
    public void theHostsCallsToTheRuntimesClockGoOnWhileTheProgramIsStoppedForGood() throws Exception {
        Path  source  = compile("Polls", POLLS);
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Polls"));
        // a breakpoint that nothing reaches: the program's lines are checked all along
        assertTrue(session.setBreakpoints(source.toString(), List.of(new Line(1, 16))).getFirst().verified());

        // the runner sets each alarm of its own on the clock's Java timer, and this one counts them
        Timer     timer     = xLocalClock.TIMER;
        Semaphore scheduled = new Semaphore(0);
        Timer     counting  = new Timer("ecstasy:LocalClock", true) {
            @Override
            public void schedule(TimerTask task, long delay) {
                super.schedule(task, delay);
                scheduled.release();
            }
        };
        BlockingQueue<String> lines   = new LinkedBlockingQueue<>();
        Semaphore             reading = new Semaphore(0);
        xLocalClock.TIMER = counting;
        try {
            Control control = run("Polls", new StringWriter(), session, echo -> {
                reading.release();
                return typed(lines).readLine(echo);
            });
            // the reader waits for a line, so the runner polls the program's container, asking the clock
            // for the time, until the container has nothing left to do
            assertTrue(Await.tryAcquire(reading));

            // a close stops the program for good first, and replaces the debugger after that: the polls
            // in between are the host's, and go on, so that the runner ends the run once it is killed
            session.terminate();
            scheduled.drainPermits();
            assertTrue(Await.tryAcquire(scheduled, 2, "two of the runner's polls once the program is stopped for good"));
            Await.run(control::close);
            assertFalse(control.running());
        } finally {
            // the clock's own timer back first, so that no alarm of another runtime meets a canceled one
            xLocalClock.TIMER = timer;
            counting.cancel();
            // the reader's read, which the close left waiting on its own thread
            lines.add("");
        }
    }

    @Test
    public void theWorkersCommandsHoldNothingOfARunTheyLetGoOfAlsoCodeWhoseAnswerIsStillToCome() throws Exception {
        Path  source  = compile("Lets", ENDS.replace("Ends", "Lets"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Lets"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 5)));

        var     sent     = new ByteArrayOutputStream();
        var     commands = new DebugCommands(new DebugChannel(new PrintStream(sent, true, StandardCharsets.UTF_8)));
        Control control  = run("Lets", new StringWriter(), session);
        commands.start(1, session, null);
        Stop stop  = stops.next();
        int  frame = session.stackTrace(stop.threadId()).getFirst().id();

        // forever() runs until the run is closed, so its answer comes after the worker lets go of the run, as the
        // answer of code that a close ends can, which the debugger gives on another thread
        commands.handle(new RunCode(1, 7, frame, "forever(n)", Await.LIVELOCK.toMillis(), false, false));
        assertEquals(2, commands.held());
        assertEquals(session, commands.remove(1));
        assertEquals(0, commands.held());

        // not in a try-with-resources: closing again after a close that timed out would wait without a limit
        Await.run(control::close);
        Await.until(() -> sent.toString(StandardCharsets.UTF_8).contains("\"request\":7"), "the code's answer");
        assertEquals(0, commands.held());
    }

    @Test
    public void aRunThatCallsAServiceWhoseFiberIsStoppedEndsAtItsTimeLimitAndSaysWhy() throws Exception {
        Path  source  = compile("Blocked", HOLDS.replace("Holds", "Blocked"));
        Stops stops   = new Stops();
        var   session = debugger(stops);
        session.addModule(input().loadModule("Blocked"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 16)));

        Control control = run("Blocked", new StringWriter(), session);
        Stop    stop    = stops.next();
        waitingAtLines(session, 2);

        // the spinner's fiber waits at a line in its service, which therefore cannot answer
        int frame = session.stackTrace(stop.threadId()).getFirst().id();
        assertFails("spinner.spins did not finish within 300 ms, so it was ended. It waits, perhaps for a service"
                + " whose fiber is stopped, which does not run until the program resumes.",
                session.run(frame, "spinner.spins", Duration.ofMillis(300)));

        // once the program resumes, the call is answered and the run's code unwinds; the spinner
        // never ends, so closing the run ends it, outside a try-with-resources as above
        session.resume();
        Await.run(control::close);
        assertFalse(control.running());
    }

    @Test
    public void aRunOfTheWholeProgramLetsItsOtherFibersRunPastTheirBreakpointsAndThenWaitAgainFurtherOn()
            throws Exception {
        // the worker counts until it is told to stop, so it still counts whenever the test looks
        Path                  source  = compile("Going", GOING);
        Stops                 stops   = new Stops();
        var                   session = debugger(stops);
        BlockingQueue<String> lines   = new LinkedBlockingQueue<>();
        session.addModule(input().loadModule("Going"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 17)));

        StringWriter output  = new StringWriter();
        Control      control = run("Going", output, session, typed(lines));
        try (control) {
            Stop stop = stops.next();
            // the worker's fiber waits at the line of its loop, where it checks going before it adds
            waitingAtLines(session, 2);
            int main   = session.stackTrace(stop.threadId()).getFirst().id();
            int worker = session.threads().stream().filter(t -> t.id() != stop.threadId()).findFirst().orElseThrow().id();
            int frame  = session.stackTrace(worker).getFirst().id();
            long count = Long.parseLong(evaluate(session, frame, "done").value());

            // while the whole program runs, the worker counts on: the run's code waits for a line
            // of input, which comes once the worker has left its wait, so it adds before it waits
            // again; once the run ends, it waits again, further on, with frames of its own, and
            // its old ones no longer read anything
            CompletableFuture<Variable> busy = session.run(main, "busy() + console.readLine().size", Await.LIVELOCK, true);
            Await.run(() -> {
                while (session.threads().stream().anyMatch(t -> t.id() == worker && !t.name().endsWith(")"))) {
                    Thread.sleep(10);
                }
            });
            lines.add("");
            assertEquals("199990000", Await.get(busy).value());
            waitingAtLines(session, 2);
            int  again = session.stackTrace(worker).getFirst().id();
            long done  = Long.parseLong(evaluate(session, again, "done").value());
            assertNotEquals(frame, again);
            assertTrue(done > count, done + " > " + count);
            assertFails("The frame is not one of the stopped program's, so nothing can be evaluated in it.", session,
                    frame, "done");

            // told to stop, the worker goes on past a breakpoint on its count, which does not stop
            // it, and ends its work without adding, and code that waits on the work gets its answer
            session.setBreakpoints(source.toString(), List.of(new Line(1, 17), new Line(2, 7)));
            int self = byName(read(session, session.scopes(again).getFirst().variablesReference())).get("this")
                    .variablesReference();
            assertEquals("False", set(session, self, "going", "False").value());
            assertEquals(String.valueOf(done), Await.get(session.run(main, "worker.finished()", Await.LIVELOCK, true)).value());
            assertTrue(session.isStopped());

            // the program goes on from its stop, which the worker's breakpoint never added to
            session.resume();
            Await.run(control::join);
            assertEquals(done, control.result());
            assertTrue(output.toString().contains("done " + done), output.toString());
            assertNull(stops.poll());
        }
    }

    @Test
    public void closingAStoppedRunEndsItWhereItIsAndTheNextRunHasNoDebugger() throws Exception {
        Path source  = compile("Closes", TWICE.replace("Twice", "Closes"));
        var  stops   = new Stops();
        var  session = debugger(stops);
        session.addModule(input().loadModule("Closes"));
        session.setBreakpoints(source.toString(), List.of(new Line(1, 11)));

        StringWriter output  = new StringWriter();
        Control      control = run("Closes", output, session);
        stops.next();
        Await.run(control::close);
        assertFalse(control.running());
        assertFalse(session.isStopped());
        // the program ended where it stopped, without running on to its end
        assertEquals(null, control.result());
        assertFalse(output.toString().contains("after"), output.toString());

        // assert:debug continues again: the run's debugger was replaced when the run ended
        compile("After", """
                module After {
                    Int run() {
                        assert:debug;
                        return 3;
                    }
                }
                """);
        Control after = run("After", new StringWriter(), null);
        try (after) {
            Await.run(after::join);
            assertEquals(3L, after.result());
        }
    }

    /**
     * The stops a session reports, in order, and the messages its logpoints log.
     */
    private static class Stops implements SessionDebugger.Listener {
        private final BlockingQueue<Stop> queue  = new LinkedBlockingQueue<>();
        private final List<String>        logged = new CopyOnWriteArrayList<>();

        @Override
        public void stopped(Stop stop) {
            queue.add(stop);
        }

        @Override
        public void logged(String message) {
            logged.add(message);
        }

        /**
         * @return the next stop, if there is one already
         */
        Stop poll() {
            return queue.poll();
        }

        Stop next() throws InterruptedException {
            Stop stop = Await.poll(queue);
            assertNotNull(stop, "the program did not stop");
            return stop;
        }
    }

    /**
     * Step the stopped fiber and wait for the stop where the step ends.
     */
    private static Stop step(SessionDebugger session, Stops stops, Stop stop, Step step)
            throws InterruptedException {
        assertTrue(session.step(stop.threadId(), step));
        return stops.next();
    }

    /**
     * @return the method and line of the stopped fiber's innermost frame, as "Module.method:line"
     */
    private static String where(SessionDebugger session, Stop stop) {
        StackFrameInfo frame = session.stackTrace(stop.threadId()).getFirst();
        return frame.name() + ':' + frame.line();
    }

    private static List<Variable> read(SessionDebugger session, int reference) throws Exception {
        return Await.get(session.variables(reference));
    }

    private static List<Variable> page(SessionDebugger session, int reference, Filter filter, int start, int count)
            throws Exception {
        return Await.get(session.variables(reference, false, filter, start, count));
    }

    private static Variable set(SessionDebugger session, int reference, String name, String expression) throws Exception {
        return Await.get(session.setVariable(reference, name, expression, false));
    }

    /**
     * @return the ID of the first frame of the fiber's stack
     */
    private static int top(SessionDebugger session, int threadId) {
        return session.stackTrace(threadId).getFirst().id();
    }

    /**
     * Type the line that an {@link #ALONE} module's run() reads before it starts the second
     * counter, once the first has stopped the program.
     *
     * @return the ID of a fiber other than the specified one that waits at a line of a Counter's
     *         count, with the variables of its frames, once one does
     */
    private static int counting(SessionDebugger session, BlockingQueue<String> lines, int except)
            throws InterruptedException {
        lines.add("");
        return Await.call("another counter to wait at a line", () -> {
            while (true) {
                for (ThreadInfo thread : session.threads()) {
                    List<StackFrameInfo> stack = thread.id() == except ? List.of() : session.stackTrace(thread.id());
                    if (!stack.isEmpty() && stack.getFirst().name().endsWith("Counter.count")
                            && !session.scopes(stack.getFirst().id()).isEmpty()) {
                        return thread.id();
                    }
                }
                Thread.sleep(10);
            }
        });
    }

    private static Completions complete(SessionDebugger session, int frame, String text, int offset) throws Exception {
        return Await.get(session.completions(frame, text, offset));
    }

    private static Variable evaluate(SessionDebugger session, int frame, String path) throws Exception {
        return Await.get(session.evaluate(frame, path));
    }

    private static Variable runCode(SessionDebugger session, int frame, String expression) throws Exception {
        return Await.get(session.run(frame, expression, Await.LIVELOCK));
    }

    /**
     * @return the value of a run that has ended, or why it failed
     */
    private static String answer(CompletableFuture<Variable> run) {
        return run.handle((value, failure) -> value != null ? value.value() : failure.toString()).join();
    }

    /**
     * Assert that evaluating the path fails with the specified reason.
     */
    private static void assertFails(String reason, SessionDebugger session, int frame, String path) {
        assertFails(reason, session.evaluate(frame, path));
    }

    /**
     * Assert that the evaluation, run or read fails with the specified reason.
     */
    private static void assertFails(String reason, CompletableFuture<?> evaluation) {
        var failure = assertThrows(ExecutionException.class,
                () -> Await.get(evaluation));
        Throwable cause = failure.getCause() instanceof CompletionException wrapped ? wrapped.getCause() : failure.getCause();
        assertEquals(reason, cause.getMessage());
    }

    private static Map<String, Variable> byName(List<Variable> vars) {
        return vars.stream().collect(Collectors.toMap(Variable::name, Function.identity()));
    }

    private Control run(String moduleName, StringWriter output, SessionDebugger session) {
        return run(moduleName, output, session, ConsoleInput.NONE);
    }

    private Control run(String moduleName, StringWriter output, SessionDebugger session, ConsoleInput consoleInput) {
        ErrorList errs    = new ErrorList(25);
        Control   control = support.runMethod(input(), moduleName, null, EntryPoint.RUN,
                new PrintWriter(output, true), consoleInput, sourceDir.toFile(), session, errs);
        assertNotNull(control, () -> moduleName + " did not start: " + errs.getErrors());
        return control;
    }

    /**
     * @return console input whose reads wait for, and take, the lines that the test adds
     */
    private static ConsoleInput typed(BlockingQueue<String> lines) {
        return _ -> {
            try {
                return Await.poll(lines);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        };
    }

    /**
     * Write the module's source to its own file and compile it into the test modules.
     *
     * @return the source file
     */
    private Path compile(String moduleName, String source) throws IOException {
        Path file = sourceDir.resolve(moduleName + ".x");
        Files.writeString(file, source);
        ErrorList errs = new ErrorList(25);
        assertTrue(support.compile(file.toFile(), null, new DirRepository(outputDir.toFile(), false), errs),
                () -> "compile failed: " + errs.getErrors());
        compiled.put(moduleName, sourceDir.toString());
        return file;
    }

    /**
     * @return a session that finds the sources of the modules {@link #compile} compiled where it wrote
     *         them, named as a language server names its workspace's: a compiled module does not record
     *         where it was compiled
     */
    private SessionDebugger debugger(SessionDebugger.Listener listener) {
        var session = new SessionDebugger(listener);
        session.setSourceDirs(compiled);
        return session;
    }

    /**
     * @return how many ticks the Ticks module has printed so far
     */
    private static int ticks(StringWriter output) {
        return output.toString().split("tick ", -1).length - 1;
    }

    /**
     * Wait until the specified number of the stopped program's fibers wait at a line, which
     * {@link SessionDebugger#threads} lists first, named by their services alone.
     *
     * @return the IDs of the fibers that wait at a line, the stopped one first
     */
    private static List<Integer> waitingAtLines(SessionDebugger session, int count) {
        return Await.call(() -> {
            while (true) {
                List<Integer> ids = session.threads().stream()
                        .filter(thread -> !thread.name().endsWith(")"))
                        .map(ThreadInfo::id)
                        .toList();
                if (ids.size() >= count) {
                    return ids;
                }
                Thread.sleep(10);
            }
        });
    }

    private static ModuleRepository input() {
        return new DirRepository(outputDir.toFile(), true);
    }

    /**
     * @return the compiled XDK modules, which the build puts in the test resources
     */
    private static ModuleRepository xdk() throws URISyntaxException {
        URL modules = SessionDebuggerTest.class.getResource("/xdk-modules");
        assertNotNull(modules, "the build puts the compiled XDK modules in the test resources");
        return new DirRepository(new File(modules.toURI()), true);
    }
}
