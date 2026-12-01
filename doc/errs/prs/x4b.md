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

Changed in review: xFuture posts its six callbacks through callThen(), which reports a dropped call
and then passes the result on, in place of six copies of that code, and reports a dropped call
through Runtime.reportFailure, as the services' other failures are, instead of on System.err.
ServiceShutdownTest sets up its runtime first, finding the XDK's modules through X2b's shared
XdkModules fixture.

Prerequisites: X2a, whose Await its tests wait through, and X2b, whose test fixture XdkModules
ServiceShutdownTest uses; #812's pull request is based on #811's branch. It is #812 as it
stands: its two commits, and the review's changes, which #812 has as a third, with its own copy of
XdkModules. When #812 merges, a rebase drops this commit, and X2b's identical XdkModules then adds
nothing.

Before the review, this commit was #812's diff, not #693's commits 170 and 198, which are #812 as
#693 carries it. Outside lang/ they differ in one line of ServiceShutdownTest, which shuts the
runtime down through X4c's connector; that line comes with X4c.

Validation: javatools' main and test sources compile with no warnings, and spotlessCheck passes;
EmbeddingSupportTest and ServiceShutdownTest, read from their JUnit XML: 34 tests, 0 failures, 0
skipped.
