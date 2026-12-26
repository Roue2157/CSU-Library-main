plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
dependencies {
    implementation("androidx.webkit:webkit:1.14.0")
}
android {
    namespace = "cn.seatnote.local"
    compileSdk = 36

    defaultConfig {
        applicationId = "cn.seatnote.local"
        minSdk = 26
        targetSdk = 36
        versionCode = 8
        versionName = "0.8.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("reader"))
}
val copyReader by tasks.registering(Copy::class) {
    from(rootProject.file("../seat_view.js"), rootProject.file("../seat_booking.js"), rootProject.file("../login_check.js"),
        rootProject.file("../reservation_check.js"))
    into(layout.buildDirectory.dir("reader"))
}
tasks.named("preBuild") { dependsOn(copyReader) }
