/**
 * This test is invoked by the build. It can also be invoked manually using the following command:
 *
 *     ./gradlew :manualTests:runXtc
 */
module EchoTest {
    void run(String[] args = []) {
        @Inject Console console;

        console.print($"EchoTest invoked with {args.size} arguments{args.empty ? '.' : ':'}");
        loop: for (String arg : args) {
            console.print($"  [{loop.count}]={arg.quoted()}");
        }

        // an injection that the run gives, as xtc run's -I, the build's inject or a task's --inject do
        @Inject("greeting") String? greeting;
        if (greeting != Null) {
            console.print($"  greeting={greeting.quoted()}");
        }
    }
}
