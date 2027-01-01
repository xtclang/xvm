package org.xvm.lsp.server

import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** Gives the Gradle build in [directory] the Gradle of this repository, whose daemon is not left behind for hours. */
internal fun useRepositoryGradle(directory: Path) {
    val wrapper = Path.of("gradle/wrapper/gradle-wrapper.properties")
    val repository = generateSequence(Path.of("").toAbsolutePath()) { it.parent }.first { it.resolve(wrapper).exists() }
    directory.resolve(wrapper).also { it.parent.createDirectories() }.writeText(repository.resolve(wrapper).readText())
    directory.resolve("gradle.properties").writeText("org.gradle.daemon.idletimeout=10000\n")
}
