import org.gradle.api.artifacts.repositories.MavenArtifactRepository
import org.gradle.api.artifacts.component.ModuleComponentIdentifier

rootProject.name = "hushfacebook"

pluginManagement {
    val allowLocalPlugins = providers.gradleProperty("allowMavenLocal")
        .map(String::toBoolean)
        .getOrElse(false)
    repositories {
        // Local plugin artifacts are useful while developing the plugin, but they must never
        // silently override the reviewed repositories used for a release build.
        if (allowLocalPlugins) mavenLocal()
        gradlePluginPortal()
        google()
        // baksmali and smali come from a source build, resolved as com.github.MorpheApp.smali
        // rather than from Maven Central. The comment used to name iBotPeaches/smali, which the
        // build stopped using when the patches plugin switched forks at 1.3.2.
        //
        // google/smali 3.0.10 shipped officially on 2026-08-20, so "until official releases come
        // out again" is no longer the reason to keep this. The reason is that the pin has to be
        // whatever the patcher was built against: two copies of dexlib2 on the R8 classpath fail
        // buildAndroid with "Classpath type already present".
        maven { url = uri("https://jitpack.io") }
    }
}

// software.morphe:morphe-patches-gradle-plugin 2.3.1 brings kotlin-gradle-plugin 2.4.21 (2.3.1 only
// adds configuration cache support in its task actions over 2.3.0).
// CVE-2026-53914 (GHSA-r937-wjx7-w2jp), a deserialisation flaw in the Kotlin build cache, covers
// every release before 2.4.20, so Kotlin needs no force here any more;
// gradle/verification-metadata.xml says which version actually resolved. kotlin-stdlib and
// kotlin-reflect on this classpath resolve to 2.4.21, the copies Gradle 9.9.4 ships and pins.
// 2.2.0 moved the Android Gradle plugin from 9.1.0 to 9.5.3, and 2.3.0 changed the plugin ID from
// app.morphe.patches to software.morphe.patches and comes from the Gradle Plugin Portal. It reads
// the patcher from the catalog's morphe-patcher entry, which names Maven Central's
// io.github.morpheapp copy, so nothing here needs a GitHub token.
//
// The same classpath brings Bouncy Castle 1.80.2, the version AGP 9.5.3's apkzlib, builder and
// sdk-common ask for (the plugin itself asks for 1.77), and 1.80.2 is inside three of the
// advisories gradle/libs.versions.toml lists.
// :patches and :extensions:facebook each force their own graphs to
// the reviewed release, but neither reaches this one: a force on a project configuration cannot
// touch the classpath the plugins themselves resolve on, and that classpath is where the
// signing code actually runs. 1.87 is spelled out here rather than read from
// gradle/libs.versions.toml because the version catalog does not exist yet at this point in the
// build; the catalog pins the same value and says why it is that one. Move both together.
buildscript {
    configurations.all {
        resolutionStrategy.eachDependency {
            if (requested.group == "org.bouncycastle") {
                useVersion("1.87")
            }
            when ("${requested.group}:${requested.name}") {
                "com.google.guava:guava" -> useVersion("33.8.0-jre")
                "org.apache.commons:commons-lang3" -> useVersion("3.21.0")
                "org.bitbucket.b_c:jose4j" -> useVersion("0.9.6")
                // Jetifier introduces JDOM only through the settings-plugin classpath.
                "org.jdom:jdom2" -> useVersion("2.0.6.1")
            }
        }
    }
}

val allowMavenLocal = providers.gradleProperty("allowMavenLocal")
    .map(String::toBoolean)
    .getOrElse(false)

plugins {
    id("software.morphe.patches") version "2.3.1"
}

// The plugin is resolved here, before any project's build script. A project buildEnvironment
// report cannot see this graph. Hand its providers to typed task inputs during configuration,
// rather than reconstructing a second classpath or retaining Settings in a task action.
val settingsClasspath = buildscript.configurations.named("classpath")
val settingsLibraries = settingsClasspath.map { configuration ->
    configuration.incoming.artifactView { componentFilter { it is ModuleComponentIdentifier } }.artifacts
}
gradle.rootProject {
    extensions.extraProperties["hushSettingsTooling"] = mapOf(
        "graph" to settingsClasspath.flatMap { it.incoming.resolutionResult.rootComponent },
        "artifacts" to settingsLibraries.flatMap { it.resolvedArtifacts }.map { resolved ->
            resolved.map { artifact ->
                val id = artifact.id.componentIdentifier as ModuleComponentIdentifier
                "${id.group}:${id.module}:${id.version}\t${artifact.file.absolutePath}"
            }.sorted()
        },
        "files" to settingsLibraries.map { it.artifactFiles },
    )
}

gradle.beforeProject {
    buildscript.configurations.configureEach {
        resolutionStrategy.eachDependency {
            when ("${requested.group}:${requested.name}") {
                "com.google.guava:guava" -> useVersion("33.8.0-jre")
                "org.apache.commons:commons-lang3" -> useVersion("3.21.0")
                "org.bitbucket.b_c:jose4j" -> useVersion("0.9.6")
            }
        }
    }
}

settings {
    extensions {
        defaultNamespace = "app.morphe.extension"

        // Must resolve to an absolute path (not relative),
        // otherwise the extensions in subfolders will fail to find the proguard config.
        proguardFiles(rootProject.projectDir.resolve("extensions/proguard-rules.pro").toString())
    }
}

if (!allowMavenLocal) {
    val localMavenUrl = file(System.getProperty("user.home"))
        .resolve(".m2/repository")
        .toURI()
        .toString()
        .removeSuffix("/")
    val localRepositories = dependencyResolutionManagement.repositories.filter { repository ->
        repository is MavenArtifactRepository
                && repository.url.toString().removeSuffix("/") == localMavenUrl
    }
    localRepositories.forEach { repository ->
        dependencyResolutionManagement.repositories.remove(repository)
    }
}

// The settings plugin also adds MorpheApp's GitHub Packages registry, with GITHUB_ACTOR and
// GITHUB_TOKEN as its credentials. Nothing comes from it any more, and without a token it answers
// 401, which fails a resolution there instead of passing it on to the next repository.
val githubPackages = dependencyResolutionManagement.repositories.filter { repository ->
    repository is MavenArtifactRepository
            && repository.url.toString().contains("maven.pkg.github.com/MorpheApp")
}
githubPackages.forEach { repository ->
    dependencyResolutionManagement.repositories.remove(repository)
}

include(":patches:stub")
// Hush Unpacker, the app that unpacks Facebook's Android 9+ build on a phone (#102).
include(":helper")
