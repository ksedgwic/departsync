plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The address of the departsync server.  The default reaches a server on the
// build machine through "adb reverse tcp:8650 tcp:8650".
val server = providers.gradleProperty("departsync.server").getOrElse("http://127.0.0.1:8650")

// The token that the server asks for, when it limits who uses it.
val accessToken = providers.gradleProperty("departsync.accessToken").getOrElse("")

// The developer's own targets, in a file that git ignores.  Without the
// file the app has the sample targets of Target.kt.
val localTargets = providers.fileContents(rootProject.layout.projectDirectory.file("local-targets.json")).asText.getOrElse("")

/** [text] as a string literal of Java source. */
fun javaLiteral(text: String) =
    "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "").replace("\n", "\\n") + "\""

android {
    namespace = "com.bonsai.departsync"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.bonsai.departsync"
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        buildConfigField("String", "SERVER", "\"$server\"")
        buildConfigField("String", "ACCESS_TOKEN", javaLiteral(accessToken))
        buildConfigField("String", "LOCAL_TARGETS", javaLiteral(localTargets))
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            // DialPictureTest draws the app's screen with Robolectric.
            isIncludeAndroidResources = true
            all {
                // Makes Roborazzi write its pictures.  Without it the capture calls do nothing.
                it.systemProperty("roborazzi.test.record", "true")
            }
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.core)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.wear.compose.foundation)
    implementation(libs.androidx.wear.ongoing)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.play.services.location)
    constraints {
        implementation(libs.androidx.fragment) {
            because("play-services-location asks for 1.1.0, which is too old for the permission request")
        }
    }

    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
}
