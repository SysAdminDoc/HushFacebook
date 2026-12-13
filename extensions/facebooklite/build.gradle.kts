extension {
    name = "extensions/facebooklite.mpe"
}

android {
    // Unique per extension to avoid install-time package collisions.
    namespace = "app.morphe.extension.facebooklite"

    defaultConfig {
        // Facebook Lite's armeabi-v7a APK runs on Android 6 (API 23), the lowest floor this code runs at.
        minSdk = 23
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    lint {
        checkOnly += "NewApi"
        error += "NewApi"
        abortOnError = true
    }

    testOptions {
        // android.util.Log answers 0 in a JVM test instead of throwing.
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
