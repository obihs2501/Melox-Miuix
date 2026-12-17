pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
        repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
        repositories {
            google()
            mavenCentral()
            maven("https://maven.aliyun.com/repository/public") { content { includeGroup("com.github.promeg") } }
            maven { url = uri("https://jitpack.io") }
        }
    }

rootProject.name = "MeloX-Android"
include(":app", ":milu")
include(":hidden-api")
include(":baselineprofile")
include(":innertube")
