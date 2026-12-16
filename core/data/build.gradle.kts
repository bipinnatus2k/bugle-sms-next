plugins {
    id("messaging.android.library")
    alias(libs.plugins.ksp)
}

android {
    namespace = "dev.bipinnatus.messaging.arch.data"
}

dependencies {
    implementation(project(":core:model"))

    // RoomDatabase is a supertype of the public ValidationDatabase type, so runtime types
    // must be on consumers' compile classpath (api).
    api(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.kotlinx.coroutines)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.junit)
}
