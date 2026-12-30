import org.gradle.api.attributes.Category.CATEGORY_ATTRIBUTE
import org.gradle.api.attributes.Category.LIBRARY
import org.gradle.api.attributes.LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE
import org.gradle.language.base.plugins.LifecycleBasePlugin.VERIFICATION_GROUP
import org.xtclang.plugin.XtcPlugin
import org.xtclang.plugin.launchers.EmbeddedFallback
import org.xtclang.plugin.launchers.ExecutionMode
import org.xtclang.plugin.tasks.XtcCompileTask

/*
 * The whole XDK as one compile: its main source set is every XDK project's, so its compileXtc gives the compiler all
 * the modules in one call, over an empty module path. compareXdkModules compares the module files with those that the
 * projects' own compiles write, one project at a time, each in a process of its own.
 *
 * The build has this project only with -PxdkOneCall=true:
 *
 *     ./gradlew :xdk:one-call:compareXdkModules -PxdkOneCall=true
 */

plugins {
    alias(libs.plugins.xtc)
}

val xdkModules = configurations.register("xdkModules") {
    description = "The module files that the XDK's projects compile, each on its own"
    isCanBeResolved = true
    isCanBeConsumed = false
    attributes {
        attribute(CATEGORY_ATTRIBUTE, objects.named(LIBRARY))
        attribute(LIBRARY_ELEMENTS_ATTRIBUTE, objects.named("xtc"))
    }
}

dependencies {
    xdkJavaTools(libs.javatools)
    xdkModules(libs.bundles.xdk.libraries)
}

rootProject.subprojects.filter { it != project }.forEach { library ->
    library.plugins.withType<XtcPlugin> {
        val main = library.extensions.getByType<SourceSetContainer>().named(SourceSet.MAIN_SOURCE_SET_NAME)
        sourceSets.main {
            xtc.srcDir(main.map { (it.extensions.getByName("xtc") as SourceDirectorySet).sourceDirectories })
            resources.srcDir(main.map { it.resources.sourceDirectories })
        }
        library.tasks.withType<XtcCompileTask>().configureEach {
            executionMode = ExecutionMode.ATTACHED
        }
    }
}

val compileXtc = tasks.named<XtcCompileTask>("compileXtc") {
    executionMode = ExecutionMode.EMBEDDED
    // compiled by the daemon that compares, which says whether it compiles EMBEDDED
    outputs.upToDateWhen { false }
    outputs.cacheIf { false }
}

/**
 * Fails unless the two sets of module files have the same names, and each file the same bytes, and if the daemon can't
 * compile EMBEDDED, as the one call then ran forked too and the comparison proves nothing.
 */
abstract class CompareModules : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val separate: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val together: ConfigurableFileCollection

    @get:Classpath
    abstract val javatools: ConfigurableFileCollection

    @TaskAction
    fun compare() {
        EmbeddedFallback.reason(javatools.singleFile, EmbeddedFallback.Daemon.current(), 0).ifPresent {
            throw GradleException("The one call did not compile EMBEDDED: $it")
        }
        val expected = modules(separate)
        val actual = modules(together)
        if (expected.isEmpty() || expected.keys != actual.keys) {
            throw GradleException("The projects compile ${expected.keys}, and the one call ${actual.keys}")
        }
        val different = expected.filter { (name, file) -> !file.readBytes().contentEquals(actual.getValue(name).readBytes()) }.keys
        if (different.isNotEmpty()) {
            throw GradleException("${different.size} of ${expected.size} module files differ: $different")
        }
        logger.lifecycle("All ${expected.size} module files are byte-identical")
    }

    private fun modules(files: FileCollection) =
        files.asFileTree.filter { it.extension == "xtc" }.associateByTo(sortedMapOf()) { it.name }
}

tasks.register<CompareModules>("compareXdkModules") {
    group = VERIFICATION_GROUP
    description = "Compares the XDK's module files, compiled in one call, with those that its projects compile"
    separate.from(xdkModules)
    together.from(compileXtc)
    javatools.from(configurations.named("xdkJavaTools"))
}
