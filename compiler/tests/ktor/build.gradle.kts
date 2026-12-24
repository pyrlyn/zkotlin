plugins { kotlin("multiplatform") version "2.4.21" }

val ktor = "3.6.1"

kotlin {
    macosArm64 { binaries.executable { entryPoint = "main" } }
    sourceSets {
        macosMain.dependencies {
            implementation("io.ktor:ktor-server-cio:$ktor")
            implementation("io.ktor:ktor-client-cio:$ktor")
        }
    }
}
