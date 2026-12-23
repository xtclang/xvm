/**
 * Formats the project's Java and Ecstasy sources with the repository's code standards, so that building a project
 * formats it: locally check runs spotlessApply, under CI only spotlessCheck. See formatJavaAndXtcSources.
 */

plugins {
    id("com.diffplug.spotless")
}

formatJavaAndXtcSources()
