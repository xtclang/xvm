# Releases and Downloads

[![Latest release](https://img.shields.io/github/v/release/xtclang/xvm?label=release)](https://github.com/xtclang/xvm/releases/latest)
[![Maven Central](https://img.shields.io/maven-central/v/org.xtclang/xdk?label=Maven%20Central)](https://central.sonatype.com/artifact/org.xtclang/xdk)
[![Gradle Plugin Portal](https://img.shields.io/gradle-plugin-portal/v/org.xtclang.xtc-plugin?label=Gradle%20Plugin%20Portal)](https://plugins.gradle.org/plugin/org.xtclang.xtc-plugin)
[![JetBrains Marketplace](https://img.shields.io/jetbrains/plugin/v/31202?label=JetBrains%20Marketplace)](https://plugins.jetbrains.com/plugin/31202-ecstasy-language-support)
[![Latest snapshot](https://img.shields.io/maven-metadata/v?metadataUrl=https%3A%2F%2Fcentral.sonatype.com%2Frepository%2Fmaven-snapshots%2Forg%2Fxtclang%2Fxdk%2Fmaven-metadata.xml&label=snapshot)](https://github.com/xtclang/xvm/releases/tag/xdk-snapshots)

Every release is published to all of the places below. Every push to master that passes CI publishes a snapshot of the
XDK, and of the IntelliJ plugin and the VS Code extension when it changes them; the nightly build, dispatched to
publish, publishes both editors' snapshots of master's head. The links always lead to the newest version. Each
release's notes, and each snapshot release's notes, give that build's exact versions and direct download links.

| | Latest release | Latest snapshot, from master |
|---|---|---|
| **XDK** | `xdk-<version>.zip` on the [latest release](https://github.com/xtclang/xvm/releases/latest) | `xdk-<version>.zip` on [XDK Snapshot Builds](https://github.com/xtclang/xvm/releases/tag/xdk-snapshots) |
| **Homebrew** | `brew install xtclang/xvm/xdk` | `brew install xtclang/xvm/xdk-latest` |
| **Docker** | `ghcr.io/xtclang/xvm:<version>` ([all tags](https://github.com/xtclang/xvm/pkgs/container/xvm)) | `ghcr.io/xtclang/xvm:latest` |
| **Maven** | `org.xtclang:xdk:<version>` on [Maven Central](https://central.sonatype.com/artifact/org.xtclang/xdk) | `org.xtclang:xdk:<version>-SNAPSHOT` on Maven Central's [snapshot repository](build.md#maven-artifacts-and-ide-integration) |
| **Gradle plugin** | `id("org.xtclang.xtc-plugin")` on the [Gradle Plugin Portal](https://plugins.gradle.org/plugin/org.xtclang.xtc-plugin) | the same, at `<version>-SNAPSHOT`, on Maven Central's [snapshot repository](build.md#maven-artifacts-and-ide-integration) |
| **IntelliJ plugin** | [Ecstasy Language Support](https://plugins.jetbrains.com/plugin/31202-ecstasy-language-support) on the JetBrains Marketplace, and `intellij-plugin-<version>.zip` on the [latest release](https://github.com/xtclang/xvm/releases/latest) | the Marketplace's [alpha channel](../lang/intellij-plugin/README.md#from-the-jetbrains-marketplace), and `xtc-intellij-plugin-<version>.zip` on [XTC IntelliJ Plugin Snapshots](https://github.com/xtclang/xvm/releases/tag/intellij-plugin-snapshots) |
| **VS Code extension** | [Ecstasy Language Support](https://marketplace.visualstudio.com/items?itemName=xtclang.xtc-language) on the VS Code Marketplace, and `xtc-language-<version>.vsix` on the [latest release](https://github.com/xtclang/xvm/releases/latest) | the Marketplace's [pre-release](../lang/vscode-extension/README.md#pre-releases-the-latest-build-of-master), and `xtc-language-<version>.vsix` on [XTC VS Code Extension Snapshots](https://github.com/xtclang/xvm/releases/tag/vscode-extension-snapshots) |

How to install each is in the README's [Installation Options](../README.md#installation-options), in the [IntelliJ
plugin's](../lang/intellij-plugin/README.md#installation) and the [VS Code
extension's](../lang/vscode-extension/README.md#installation) READMEs, and, for Maven and Gradle, in [Building XTC From
Source](build.md#maven-artifacts-and-ide-integration). When each is published is in [GitHub
Workflows](../.github/github-workflows.md#whats-published-where).
