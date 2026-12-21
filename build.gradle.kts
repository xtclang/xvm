import XdkDistribution.Companion.DISTRIBUTION_TASK_GROUP
import com.diffplug.gradle.spotless.SpotlessCheck
import com.diffplug.spotless.FormatterFunc
import com.diffplug.spotless.LineEnding
import org.gradle.api.publish.plugins.PublishingPlugin.PUBLISH_TASK_GROUP
import java.io.Serializable

/*
 * Main build file for the XVM project, producing the XDK.
 */

plugins {
    alias(libs.plugins.xdk.build.aggregator)
    alias(libs.plugins.xdk.build.properties)
    alias(libs.plugins.spotless)
}

// Repository code standards. Spotless attaches spotlessCheck to check.
// Add future language-specific standards here as they are adopted.
spotless {
    format("javaLayout") {
        // Include new Java sources and optional builds without maintaining a separate file list.
        target(fileTree(layout.projectDirectory) {
            include("**/*.java")
            exclude(
                "**/build/**", "**/out/**", "**/node_modules/**",
                "**/.*/**"
            )
        })
        lineEndings = LineEnding.PRESERVE
        custom("binaryOperatorSpacing", object : FormatterFunc, Serializable {
            override fun apply(input: String): String = JavaBinaryOperatorSpacing.format(input)
        })
        custom("localPaddingAndControlSpacing", object : FormatterFunc, Serializable {
            override fun apply(input: String): String = JavaWhitespace.format(input)
        })
    }
    format("javaAndXtc") {
        // Cover the complete source tree, even when optional composite builds are disabled.
        // New files are checked before staging; generated output and local worktrees are excluded.
        target(fileTree(layout.projectDirectory) {
            include("**/*.java", "**/*.x")
            exclude(
                "**/build/**", "**/out/**", "**/node_modules/**",
                "**/.*/**"
            )
        })
        // Accept LF and CRLF without imposing a repository-wide line-ending convention.
        lineEndings = LineEnding.PRESERVE
        trimTrailingWhitespace()
        leadingTabsToSpaces(4)
        // A remaining tab may be literal data: require an explicit repair rather than alter it.
        forbidRegex("noTabs", "\t", "Literal tabs are forbidden; use spaces or a \\t escape in string literals.")
        replaceRegex("consecutiveBlankLines", "(?m)^(?:\\h*\\n){2,}", "\n")
        endWithNewline()
    }
}

// Both formats cover Java files. Apply layout first so the shared whitespace step
// reads its output instead of racing to overwrite the same source files.
tasks.matching { it.name == "spotlessJavaAndXtc" }.configureEach {
    mustRunAfter("spotlessJavaLayoutApply")
}

// Local check/build repairs formatting first; CI only verifies committed source.
// An explicit spotlessCheck stays read-only in both environments.
if (!providers.environmentVariable("CI").isPresent) {
    val spotlessApply = tasks.named("spotlessApply")
    tasks.named("check") {
        dependsOn(spotlessApply)
    }
    // Order the actual per-format checks, not just their aggregate lifecycle task.
    tasks.withType<SpotlessCheck>().configureEach {
        mustRunAfter(spotlessApply)
    }
}

// Root aggregator: version set automatically by properties plugin
group = xdkProperties.stringValue("xdk.group")
version = xdkProperties.stringValue("xdk.version")

logger.info("[xvm] Root aggregator version: $group:$name:$version")

/**
 * Print version information for the root aggregator and all included builds.
 * The aggregator plugin creates this task and adds dependencies to all included builds.
 * We configure it here to also print the root aggregator's version.
 */
val versions = tasks.named("versions") {
    // Capture values during configuration for configuration cache compatibility
    val projectName = project.name
    val projectGroup = project.group
    val projectVersion = project.version

    doFirst {
        logger.lifecycle("\n📦 Root Aggregator: $projectName")
        logger.lifecycle("   $projectGroup:$projectName:$projectVersion")
        logger.lifecycle("")
    }
}

/**
 * Installation and distribution tasks that aggregate publishable/distributable included
 * build projects. The aggregator proper should be as small as possible, and only contains
 * LifeCycle dependencies, aggregated through the various included builds. This creates as
 * few bootstrapping problems as possible, since by the time we get to the configuration phase
 * of the root build.gradle.kts, we have installed convention plugins, resolved version catalogs
 * and similar things.
 */

val distZip = tasks.register("distZip") {
    group = DISTRIBUTION_TASK_GROUP
    description = "Build the XDK distribution zip in the xdk/build/distributions directory."
    dependsOn(xdk.task(":$name"))
}

val installDist = tasks.register("installDist") {
    group = DISTRIBUTION_TASK_GROUP
    description = "Install the XDK distribution in the xdk/build/distributions and xdk/build/install directories."
    dependsOn(xdk.task(":$name"))
}

private val xdk = gradle.includedBuild("xdk")
private val plugin = gradle.includedBuild("plugin")
private val publishedBuilds = listOf(xdk, plugin)

val publishLocal = tasks.register("publishLocal") {
    group = PUBLISH_TASK_GROUP
    description = "Publish XDK and plugin artifacts to local Maven repository."

    // Publish to local Maven repository for all included builds with publications
    publishedBuilds.forEach { build ->
        dependsOn(build.task(":publishToMavenLocal"))
    }
}

val publishSnapshotBundle = tasks.register("publishSnapshotBundle") {
    group = PUBLISH_TASK_GROUP
    description = "Publish XDK and plugin snapshot artifacts to an isolated file-backed Maven repository."

    val hasDestination = !xdkProperties.string("org.xtclang.publish.snapshotBundleRepo", "")
        .get().isBlank()
    publishedBuilds.forEach { build ->
        dependsOn(build.task(":validateSnapshotBundle"))
        if (hasDestination) {
            dependsOn(build.task(":publishAllPublicationsToSnapshotBundleRepository"))
        }
    }
}

/**
 * Publish XDK and plugin artifacts to both local Maven and remote repositories.
 *
 * Publishes to both local Maven and enabled remote repositories
 * (GitHub Packages, Maven Central, Gradle Plugin Portal). CI's publish-snapshot.yml runs it with the publishing
 * credentials, which only CI has; a build of your own goes to the local Maven repository with publishLocal.
 */
val publish = tasks.register("publish") {
    group = PUBLISH_TASK_GROUP
    description = "Publish XDK and plugin artifacts to both local Maven and remote repositories."

    // Each remote publishing task validates release approval and credentials before its action.
    // Always publish to both local and remote
    dependsOn(publishLocal)

    // Publish to all enabled remote repositories for all included builds with publications
    // The :publish task will publish to all repositories enabled via properties
    publishedBuilds.forEach { build ->
        dependsOn(build.task(":publish"))
    }
}

/**
 * Aggregate validateCredentials task that runs validation in all publishable projects.
 */
val validateCredentials = tasks.register("validateCredentials") {
    group = PUBLISH_TASK_GROUP
    description = "Validate all publishing credentials across all projects without publishing"

    // Run validateCredentials in all projects with publications
    publishedBuilds.forEach { build ->
        dependsOn(build.task(":validateCredentials"))
    }
}

/**
 * Docker aliases forwarded to the included build. Its distribution input carries the producer dependency.
 */

private val dockerSubproject = gradle.includedBuild("docker")
private val dockerTaskAliases = mapOf(
    "dockerBuildAmd64" to "buildAmd64",
    "dockerBuildArm64" to "buildArm64",
    "dockerBuild" to "buildAll",
    "dockerBuildMultiPlatform" to "buildAll",
    "dockerPushAmd64" to "pushAmd64",
    "dockerPushArm64" to "pushArm64",
    "dockerPushAll" to "pushAll",
    "dockerPushMultiPlatform" to "pushAll",
    "dockerBuildAndPush" to "pushAll",
    "dockerBuildAndPushMultiPlatform" to "pushAll",
    // buildx --push publishes the multi-platform manifest with the images.
    "dockerBuildPushAndManifest" to "pushAll"
)

// There is no standalone manifest-creation task in the included build.
dockerTaskAliases.forEach { (alias, target) ->
    tasks.register(alias) {
        group = "docker"
        description = "Forward to docker task: $target"
        dependsOn(dockerSubproject.task(":$target"))
    }
}

/*
 * The compiler playbooks in a Linux container, on a virtual display, so that no IDE window opens on the desktop and
 * nothing typed there reaches the test IDE: lang/intellij-plugin/container/playbook.sh, with the container command
 * that org.xtclang.docker.command names, as the docker build does (docker by default; podman with
 * -Porg.xtclang.docker.command=podman). -PplaybookCases=X303,X337 selects cases, all of them without it. The first
 * run builds the image. Cases that run the XDK's tools or a Gradle project's build, such as X303, X336 and X337, need
 * what containerPlaybookBuild builds, which every run that tests builds first when the slot's XDK is of other sources.
 * -PintellijPlaybookHang=<seconds> reaches IntelliJ's playbook in the container, as it does a native run.
 */
val playbookScript = layout.projectDirectory.file("lang/intellij-plugin/container/playbook.sh").asFile.absolutePath
val containerCommand = xdkProperties.string("org.xtclang.docker.command", "docker")
val playbookCases = providers.gradleProperty("playbookCases").orElse("all")
val intellijPlaybookHang = providers.gradleProperty("intellijPlaybookHang")

fun containerPlaybookTask(name: String, description: String, vararg mode: String) =
    tasks.register<Exec>(name) {
        group = "playbook"
        this.description = description
        commandLine(playbookScript, *mode)
        environment("XTC_CONTAINER_COMMAND", containerCommand.get())
    }

containerPlaybookTask("containerPlaybookImage", "Build the playbook container's image, localhost/xvm-playbook.", "image")
val containerPlaybookBuild = containerPlaybookTask(
    "containerPlaybookBuild",
    "Run xdk:installDist and publishLocal in the playbook container, for the cases that need them.",
    "build"
)
val containerPlaybookIntellij = containerPlaybookTask(
    "containerPlaybookIntellij",
    "Run IntelliJ's features playbook in the container, for -PplaybookCases or all cases.",
    "playbook", playbookCases.get()
)
val containerPlaybookVsCode = containerPlaybookTask(
    "containerPlaybookVsCode",
    "Run VS Code's playbook in the container, for -PplaybookCases or all cases.",
    "vscode", playbookCases.get()
)
containerPlaybookIntellij.configure {
    mustRunAfter(containerPlaybookBuild)
    // playbook.sh passes the Gradle arguments after the cases on to the playbook's Gradle run in the container
    val hang = intellijPlaybookHang
    argumentProviders.add(CommandLineArgumentProvider { listOfNotNull(hang.orNull?.let { "-PintellijPlaybookHang=$it" }) })
}
containerPlaybookVsCode.configure { mustRunAfter(containerPlaybookBuild, containerPlaybookIntellij) }
tasks.register("containerPlaybook") {
    group = "playbook"
    description = "Run both editors' playbooks in the container, IntelliJ's first, for -PplaybookCases or all cases."
    dependsOn(containerPlaybookIntellij, containerPlaybookVsCode)
}
