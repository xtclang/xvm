/**
 * This module will run all of the JIT tests.
 *
 * xtc run -L build/xtc/main/lib -o build/xtc/main/lib --jit src/main/x/jit/jit_tests.x
 */
module jit_tests.examples.org {

    package net import net.xtclang.org;

    @Inject Console console;

    Int run() {
        console.print(">>>> Running JIT tests >>>>");
        Boolean passed = True;

        passed &= new basic.TestRunner().run();
        passed &= new gp_ops.TestRunner().run();
        passed &= new ip_ops.TestRunner().run();
        passed &= new arrays.TestRunner().run();
        passed &= new numbers.TestRunner().run();
        passed &= new ranges.TestRunner().run();
        passed &= new switches.TestRunner().run();
        passed &= new indexed_ops.TestRunner().run();
        passed &= new temporal.TestRunner().run();
        passed &= new enums.TestRunner().run();
        passed &= new files.TestRunner().run();
        passed &= new reflection.TestRunner().run();
        passed &= new libnet.TestRunner().run();

        console.print("<<<< Finished JIT tests <<<<");
        if (passed) {
            console.print("All JIT tests passed");
        } else {
            console.print("One or more JIT tests failed");
        }
        return passed ? 0 : 1;
    }
}
