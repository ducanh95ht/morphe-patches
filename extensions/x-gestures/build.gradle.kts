extension {
    name = "extensions/x-gestures/x-gestures.mpe"
}

android {
    namespace = "app.morphe.extension.xgestures"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    compileOnly(libs.annotation)
    testImplementation(libs.junit)
}

