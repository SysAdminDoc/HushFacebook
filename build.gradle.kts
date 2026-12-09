plugins {
    alias(libs.plugins.android.library) apply false
}

// One Bouncy Castle version across every module, because the request arrives in more places
// than any single module can see. The patcher pins 1.77 and the Android build tools (AGP 9.5.3) ask
// for 1.80.2, and both are inside advisories gradle/libs.versions.toml lists; the reviewed release is
// the one it pins, and it says why it is that one. None of this reaches the payload injected
// into Facebook. It is the build and signing classpath, and the repository's rule is that a
// known-affected component does not stay in a reproducible graph.
//
// Per module this was applied twice and still missed three graphs: :extensions:shared's release
// runtime classpath, which has no force of its own, and two configurations the Android plugin
// makes for itself. The settings classpath is forced separately in settings.gradle.kts, which
// resolves before this file exists.
val reviewedBouncyCastle = libs.versions.bouncycastle.get()
// AGP 9.5's unified test platform resolves one graph per module (unified-test-platform-gradle-work-action)
// with no gRPC, Netty or HttpClient in it, so the Netty alignment AGP 9.1's UTP graphs needed is gone.
// Lint's tool graph (androidLintTool) asks for HttpClient and HttpMime 4.5.6, inside CVE-2020-13956;
// scripts/test-tooling-classpaths.ps1 checks both rewrites at release.
allprojects {
    configurations.configureEach {
        val alignLintHttp = name == "androidLintTool"
        resolutionStrategy.eachDependency {
            if (requested.group == "org.bouncycastle") {
                useVersion(reviewedBouncyCastle)
                because("The build classpath must use the reviewed Bouncy Castle release.")
            }
            when ("${requested.group}:${requested.name}") {
                "com.google.guava:guava" -> useVersion("33.8.0-jre")
                "org.apache.commons:commons-lang3" -> useVersion("3.21.0")
                "org.bitbucket.b_c:jose4j" -> useVersion("0.9.6")
            }
            if (alignLintHttp && requested.group == "org.apache.httpcomponents" &&
                requested.name in setOf("httpclient", "httpmime")) {
                useVersion("4.5.14")
                because("Lint's tool graph must not use HttpClient's affected URI authority parser.")
            }
        }
    }
}
