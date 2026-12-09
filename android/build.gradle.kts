plugins {
    id("com.android.application") version "8.9.2" apply false
    id("org.jetbrains.kotlin.android") version "2.3.10" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.10" apply false
}
// Every project builds under out/, never build/.
allprojects {
    layout.buildDirectory.set(rootProject.layout.projectDirectory.dir("out/${project.name}"))
}
