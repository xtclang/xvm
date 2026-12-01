X2a: Give each thread its own spare key for a hasher map's lookups (#811)

What it adds. TransientHasherReference keeps each thread's spare references on a stack of the
thread's own, which only that thread takes from and gives back to, so one thread's close() can no
longer reset the key of another thread's map operation under it, on which a container's kill could
hang. Nested lookups reuse their spares too, and a reference is dropped after its 1024th use, so a
stack that nesting grew shrinks again. With it come javatools_utils' test
fixtures Await and Watchdog, which find a test's hang by the CPU it stops using instead of by
wall-clock time; the later commits' tests wait through them.

Start reading at TransientHasherReference, then the testFixtures' Watchdog and Await.

Skip or skim: the build files, which give javatools' tests the fixtures.

Changed in review: the watchdog writes jcmd's and ps's output to a file instead of a pipe that it
read only at the end, so a large thread dump no longer blocks jcmd until its limit (WatchdogTest's
new case has a child JVM write 2 MB through it), and every sampler subtracts the CPU of all of them,
so one watchdog's sampling no longer counts as another's work. TransientHasherReferenceTest's agent
runs a step with run(), and its close() no longer throws. A thread's spares are master's linked
stack again, through each reference's next field, with its top in a thread-local, in place of the
Spares class and its limit of four; a reference is dropped after its 1024th use, which review
proposed as a random drop of one close in 1024.

Prerequisites: none; it applies to master, and on master alone it compiles and its tests pass. It is
#811 as it stands: its three commits, and the review's changes, which #811 has as a fourth and a
fifth. When #811 merges, a rebase drops this commit.

From #693's commits 196 and 194 (#811's fixtures), their files outside lang/, with #811's third
and fifth commits (spare keys for nested lookups), which #693 did not carry.

Validation: javatools' main and test sources compile with no warnings, and spotlessCheck passes;
javatools_utils' WatchdogTest and TransientHasherReferenceTest, read from their JUnit XML: 9 tests,
0 failures, 0 skipped, in the series and on master alone.
