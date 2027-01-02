import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val carbeamPortalUrl: String = (
    project.findProperty("CARBEAM_PORTAL_URL")?.toString()
        ?: localProps.getProperty("carbeam.portalUrl")
        ?: "https://carbeam.example.com"
).trim().trimEnd('/')

val syncWebClient by tasks.registering(Copy::class) {
    from(rootProject.projectDir.resolve("../web-client"))
    into(layout.buildDirectory.dir("generated/webAssets/web"))
}

android {
    namespace = "dev.carbeam.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.carbeam.app"
        minSdk = 29
        targetSdk = 35
        versionCode = 6
        versionName = "0.4.2"
        buildConfigField("String", "PORTAL_URL", "\"$carbeamPortalUrl\"")
    }

    val keystorePath = System.getenv("CARBEAM_KEYSTORE_PATH")
        ?: localProps.getProperty("carbeam.keystorePath")
    val keystorePass = System.getenv("CARBEAM_KEYSTORE_PASSWORD")
        ?: localProps.getProperty("carbeam.keystorePassword")
    val keyAliasName = System.getenv("CARBEAM_KEY_ALIAS")
        ?: localProps.getProperty("carbeam.keyAlias")
    val keyPass = System.getenv("CARBEAM_KEY_PASSWORD")
        ?: localProps.getProperty("carbeam.keyPassword")
    val hasReleaseSigning = !keystorePath.isNullOrBlank() &&
        file(keystorePath).exists() &&
        !keystorePass.isNullOrBlank() &&
        !keyAliasName.isNullOrBlank() &&
        !keyPass.isNullOrBlank()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(keystorePath!!)
                storePassword = keystorePass
                keyAlias = keyAliasName
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/webAssets"))

    packaging {
        resources {
            excludes += setOf(
                "META-INF/INDEX.LIST",
                "META-INF/io.netty.versions.properties",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*"
            )
        }
    }
}

tasks.named("preBuild") {
    dependsOn(syncWebClient)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // WebRTC P2P local streaming (hardware H.264 + DataChannel)
    implementation("io.getstream:stream-webrtc-android:1.3.10")

    testImplementation("junit:junit:4.13.2")
}
