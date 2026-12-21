/**
 * Test for the return values from the xtc run (etc.) command.
 *
 * To test on non-Windows, create a shell script "xrun.sh" in this directory:
 *
 *     xtc run TestRun.x $1
 *     exit_status=$?
 *     echo "The return value of 'xtc run' was: $exit_status"
 *
 * Save it, then:
 *
 *     chmod +x xrun.sh
 *
 * Alternatively on Windows, create xrun.cmd in this directory:
 *
 *     xtc run TestSimple.x %1
 *     echo "The return value of 'xtc run' was: %ERRORLEVEL%"
 *
 * To run it, from this directory:
 *
 *     ./xrun.sh 0                  -> The return value of 'xtc run' was: 0
 *     ./xrun.sh 1                  -> The return value of 'xtc run' was: 1
 *     ./xrun.sh 17                 -> The return value of 'xtc run' was: 17
 *     ./xrun.sh hello              -> The return value of 'xtc run' was: 1 (because of an exception)
 *
 * On Windows, substitute `.\xrun` or `.\xrun.cmd` for `./xrun.sh` in the commands above.
 */
module TestRun {
    @Inject Console console;

    Int run(String[] args) {
        console.print($"{args=}");
        return args.empty ? 0 : new Int(args[0]);
    }
}
