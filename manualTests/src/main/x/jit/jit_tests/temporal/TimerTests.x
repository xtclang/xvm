/**
 * Tests for Timer injection and functionality.
 */
class TimerTests {

    void run() {
        testResolution();
        testElapsed();
        testSchedule();
    }

    void testResolution() {
        @Inject Timer timer;
        assert timer.resolution == Duration.Nanosec;
    }

    void testElapsed() {
        @Inject Timer timer;
        assert timer.elapsed == Duration.None;

        timer.start();
        Duration elapsed1 = timer.elapsed;
        assert elapsed1 > Duration.None;

        timer.stop();
        Duration elapsed2 = timer.elapsed;
        assert elapsed2 > elapsed1;
        Duration elapsed3 = timer.elapsed;
        assert elapsed3 == elapsed2;

        timer.start();
        Duration elapsed4 = timer.elapsed;
        assert elapsed4 > elapsed3;

        // the time since the restart is at most that of a timer started before it and read after it; compared with
        // elapsed4 instead, it is shorter only while the restart and the read take less time than the steps before
        @Inject("timer") Timer outer;
        outer.start();
        timer.restart();
        Duration elapsed5 = timer.elapsed;
        Duration bound    = outer.elapsed;
        assert elapsed5 > Duration.None;
        assert elapsed5 <= bound;

        timer.stop();
        timer.reset();
        assert timer.elapsed == Duration.None;
    }

    void testSchedule() {
        @Inject Timer timer;

        Task task = new Task();
        Timer.Cancellable cancel = timer.schedule(Duration.ofMillis(100), () -> task.run());
        cancel();
        // TODO add real tests for timer alarm invocation when the NanosTimer supports it
    }

    class Task {
        Boolean executed = False;

        void run() {
            executed = True;
        }
    }
}
