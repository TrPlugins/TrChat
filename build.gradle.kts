import io.izzel.taboolib.gradle.*
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    java
    id("io.izzel.taboolib") version "3.0.7"
    id("org.jetbrains.kotlin.jvm") version "2.4.10"
}

// 3.0.4 不再提供默认 TabooLib 版本，根项目也需显式声明
taboolib {
    version {
        taboolib = "6.5.0-148b34b"
    }
}

subprojects {
    apply<JavaPlugin>()
    apply(plugin = "io.izzel.taboolib")
    apply(plugin = "org.jetbrains.kotlin.jvm")

    taboolib {
        env {
            install("basic-configuration")
            // 6.3 由插件默认引入，3.0.4/6.5 需要显式声明
            install("common-reflex", "common-legacy-api")
            install("incision")
            install(
                BukkitHook,
                BukkitNMSUtil,
                BukkitNMSItemTag,
                BukkitUI
            )
            install(
                "database",
                "database-alkaid-redis",
                "database-player",
//                "database-postgresql"
            )
            install(
                "minecraft-chat",
                "minecraft-command-helper",
                "minecraft-i18n",
                "minecraft-kether",
                "minecraft-metrics"
            )
            install(JavaScript)
            install(Bukkit, BungeeCord, Velocity)
            // 3.0.4 起 modules 为 ListProperty，不能再直接 remove
            modules.set(modules.get().filter { it != "minecraft-chat" })
            disableOnSkippedVersion = false
//            disableOnUnsupportedVersion = false
        }
        version {
            taboolib = "6.5.0-148b34b"
            coroutines = null
        }
    }

    // 全局仓库
    repositories {
        mavenLocal()
        mavenCentral()
        maven("https://jitpack.io")
        maven("https://oss.sonatype.org/content/repositories/snapshots")
        maven("https://repo.papermc.io/repository/maven-public/")
        maven("https://repo.xenondevs.xyz/releases")
        maven("https://repo.extendedclip.com/content/repositories/placeholderapi/")
        maven("https://repo.codemc.io/repository/maven-public/")
    }

    // 全局依赖
    dependencies {
        compileOnly(kotlin("stdlib"))
        compileOnly("com.google.code.gson:gson:2.8.5")
        compileOnly("com.google.guava:guava:21.0")
        compileOnly("net.kyori:adventure-api:4.26.1")
    }

    // 编译配置
    java {
        withSourcesJar()
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    tasks.withType<JavaCompile> {
        options.encoding = "UTF-8"
    }
    tasks.withType<KotlinCompile> {
        compilerOptions {
            jvmTarget = JvmTarget.JVM_1_8
            freeCompilerArgs = listOf("-Xjvm-default=all")
        }
    }
}

// 根项目也会生成一份 Jar, 构建结束后清理根目录 build 产物, 避免与 plugin/build/libs 中的发行包混淆
tasks.register<Delete>("cleanupRootBuild") {
    delete(layout.buildDirectory)
}

tasks.named("build") {
    finalizedBy("cleanupRootBuild")
}

tasks.register("runChecks") {
    group = "verification"
    description = "Run the standalone logic checks for TrChat"
    dependsOn(":project:common:runChecks", ":project:module-adventure:runChecks")
}
