plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

application {
    mainClass.set("io.github.devjardins.sidespeed.lab.MainKt")
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.org.json)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
}
