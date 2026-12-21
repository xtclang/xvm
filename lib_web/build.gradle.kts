plugins {
    alias(libs.plugins.xtc)
}

dependencies {
    xdkJavaTools(libs.javatools)
    xtcModule(libs.xdk.ecstasy)
    xtcModule(libs.xdk.aggregate)
    xtcModule(libs.xdk.collections)
    xtcModule(libs.xdk.sec)  // transitively includes convert, crypto, json, net
    // For test execution, we need the native bridge module (provides _native.xtclang.org)
    // and the xunit engine.
    xtcModuleTest(libs.javatools.bridge)
    xtcModuleTest(libs.xdk.xunit.engine)
}

