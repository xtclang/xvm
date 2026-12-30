pluginManagement {
    includeBuild("../build-logic/settings-plugins")
    includeBuild("../build-logic/common-plugins")
    includeBuild("../plugin")
}


plugins {
    id("org.xtclang.build.common")
}

rootProject.name = "xdk"

val xdkProjectPath = rootDir

/**
 * The explicit XDK subprojects that are built for each library included in the XDK.
 */
listOf(
    "lib_ecstasy",
    "lib_aggregate",
    "lib_collections",
    "lib_convert",
    "lib_cli",
    "lib_crypto",
    "lib_net",
    "lib_json",
    "lib_jsondb",
    "lib_metrics",
    "lib_oodb",
    "lib_runner",
    "lib_sec",
    "lib_web",
    "lib_webauth",
    "lib_webcli",
    "lib_xenia",
    "lib_xml",
    "lib_xunit",
    "lib_xunit_db",
    "lib_xunit_engine",
    "javatools_turtle",
    "javatools_bridge"
).forEach { p ->
    fun projectName(name: String): String {
        return name.replace('_', '-')
    }
    val path = File(xdkProjectPath.parentFile, p)
    val projectName = projectName(p)
    if (!path.exists()) {
        throw GradleException("[xdk] Can't find expected XDK project: '$projectName' (at: ${path.absolutePath})")
    }
    logger.info("[xdk] Resolved XDK subproject '$projectName' (at: '${path.absolutePath}')")
    include(":$p")
    project(":$p").projectDir = path
    project(":$p").name = projectName
}

// the whole XDK as one compile, which only -PxdkOneCall=true asks for
if (providers.gradleProperty("xdkOneCall").map(String::toBoolean).getOrElse(false)) {
    include(":one-call")
}
