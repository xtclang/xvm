X4b: Report a Future callback that throws or that a service drops, and finish shutdowns (#812)

What it adds. A Future's callback that throws is reported as its service's unhandled exception,
and a callback that a terminated service drops is reported instead of lost (xFuture, through
ServiceContext's callUnhandledExceptionHandler). A service's shutdown completes however it goes,
and a failed shutdown is reported (ServiceContext, Container, Runtime). Why: a host that runs
programs, as X4c's does, must hear of these failures instead of losing a callback's exception or
waiting on a shutdown that never completes.

Start reading at xFuture, then ServiceContext's shutdown and callUnhandledExceptionHandler, then
Runtime and Container.

Skip or skim: the tests, ServiceShutdownTest and EmbeddingSupportTest's callback cases.

Prerequisites: X2a, whose Await its tests wait through; #812's pull request is based on #811's
branch. With X2a alone on master it compiles and its tests pass. It is #812's own diff, its two
commits, which applies to master and to X4a unchanged; when #812 merges, a rebase drops it.

This commit is #812's diff, not #693's commits 170 and 198, which are #812 as #693 carries it.
Outside lang/ they differ in one line of ServiceShutdownTest, which shuts the runtime down through
X4c's connector; that line comes with X4c.

Validation: javatools' main and test sources compile with no warnings; EmbeddingSupportTest and
ServiceShutdownTest, read from their JUnit XML: 34 tests, 0 failures, 0 skipped. On master with X2a
alone: 33 tests, 0 failures, 0 skipped.
