X2a: Give each thread its own spare key for a hasher map's lookups (#811)

What it adds. TransientHasherReference keeps a spare reference per thread, which only that thread
takes and gives back, so one thread's close() can no longer reset the key of another thread's map
operation under it, on which a container's kill could hang. With it come javatools_utils' test
fixtures Await and Watchdog, which find a test's hang by the CPU it stops using instead of by
wall-clock time; the later commits' tests wait through them.

Start reading at TransientHasherReference, then the testFixtures' Watchdog and Await.

Skip or skim: the build files, which give javatools' tests the fixtures.

Prerequisites: none; it applies to master, and on master alone it compiles and its tests pass. It
is #811 as #693 carries it, #811's first two commits; #811's third (up to four spare keys per
thread) is not in #693. When #811 merges, a rebase drops this commit and keeps master's
TransientHasherReference and its test.

From #693's commits 196 and 194 (#811's fixtures), their files outside lang/.

Validation: javatools' main and test sources compile with no warnings; javatools_utils' WatchdogTest
and TransientHasherReferenceTest, read from their JUnit XML: 6 tests, 0 failures, 0 skipped, in the
series and on master alone.
