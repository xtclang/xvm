X2a: Give each thread its own spare key for a hasher map's lookups (#811)

What it adds. TransientHasherReference keeps a spare reference per thread, which only that thread
takes and gives back, so one thread's close() can no longer reset the key of another thread's map
operation under it, on which a container's kill could hang. With it come javatools_utils' test
fixtures Await and Watchdog, which find a test's hang by the CPU it stops using instead of by
wall-clock time; the later commits' tests wait through them.

Start reading at TransientHasherReference, then the testFixtures' Watchdog and Await.

Skip or skim: the build files, which give javatools' tests the fixtures.

Changed in review: the watchdog writes jcmd's and ps's output to a file instead of a pipe that it
read only at the end, so a large thread dump no longer blocks jcmd until its limit (WatchdogTest's
new case has a child JVM write 2 MB through it), and every sampler subtracts the CPU of all of them,
so one watchdog's sampling no longer counts as another's work. TransientHasherReferenceTest's agent
runs a step with run(), and its close() no longer throws.

Prerequisites: none; it applies to master, and on master alone it compiles and its tests pass. It is
#811's first two commits as #693 carries them, with the review's watchdog and test changes, which
#811 does not have yet; #811's third commit (up to four spare keys per thread) is not here. When
#811 merges, a rebase keeps master's TransientHasherReference and its test, and this commit's other
changes stay as a commit of their own unless #811 takes them first.

From #693's commits 196 and 194 (#811's fixtures), their files outside lang/.

Validation: javatools' main and test sources compile with no warnings, and spotlessCheck passes;
javatools_utils' WatchdogTest and TransientHasherReferenceTest, read from their JUnit XML: 7 tests,
0 failures, 0 skipped, in the series and on master alone.
