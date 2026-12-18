plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "mares.practica.phone_unidades_911"
    compileSdk = 37

    defaultConfig {
        applicationId = "mares.practica.phone_unidades_911"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val origin = providers.gradleProperty("cadOrigin").getOrElse("https://sistema911.13.185.64.52.sslip.io").trimEnd('/')
        require(origin.startsWith("https://")) { "cadOrigin debe usar https://" }
        buildConfigField("String", "CAD_ORIGIN", "\"$origin\"")
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        if (providers.gradleProperty("releaseStoreFile").isPresent) {
            create("release") {
                storeFile = file(providers.gradleProperty("releaseStoreFile").get())
                storePassword = providers.gradleProperty("releaseStorePassword").get()
                keyAlias = providers.gradleProperty("releaseKeyAlias").get()
                keyPassword = providers.gradleProperty("releaseKeyPassword").get()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (providers.gradleProperty("releaseStoreFile").isPresent) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {

    implementation(libs.socket.io)
    implementation(libs.osmdroid)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
