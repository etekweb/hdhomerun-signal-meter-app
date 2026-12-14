pluginManagement {
    resolutionStrategy {
        eachPlugin {
            // Resolve Compose directly from Maven Central without the plugin marker.
            if (requested.id.id == "org.jetbrains.kotlin.plugin.compose" && requested.version != null) {
                useModule("org.jetbrains.kotlin:compose-compiler-gradle-plugin:${requested.version}")
            }
        }
    }
    repositories {
        google {
            content { excludeGroupByRegex("org\\.jetbrains\\.kotlin(\\..*)?") }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "HDHomeRun Signal Meter"
include(":app")
