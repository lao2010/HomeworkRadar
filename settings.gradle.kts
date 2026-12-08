pluginManagement {
    // 顺序重要：CI（海外 runner）走 mavenCentral/google 最稳；阿里云镜像仅作兜底。
    // 阿里云对海外访问不稳定，KSP 这类多段解析的插件曾因此整体解析失败（CI 15 秒即挂）。
    repositories {
        mavenCentral()
        google()
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        maven("https://maven.aliyun.com/repository/gradle-plugin")
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        mavenCentral()
        google()
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
    }
}

rootProject.name = "HomeworkRadar"
include(":app")
