dependencies {
    compileOnly(project(":project:common"))
    compileOnly(project(":project:module-chat"))
    compileOnly("net.kyori:adventure-platform-bukkit:4.4.1")
    compileOnly("net.kyori:adventure-text-serializer-plain:4.26.1")
    implementation("net.kyori:adventure-text-minimessage:4.26.1")
    // paper native
    compileOnly(fileTree(rootDir.resolve("libs")))
    testImplementation("net.kyori:adventure-api:4.26.1")
    testImplementation("net.kyori:adventure-text-minimessage:4.26.1")
    testImplementation("net.kyori:adventure-text-serializer-legacy:4.26.1")
    testImplementation("net.kyori:adventure-text-serializer-plain:4.26.1")
}

taboolib { subproject = true }

tasks.register<JavaExec>("runChecks") {
    group = "verification"
    description = "Run standalone checks for adventure module"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("me.arasple.mc.trchat.adventure.check.MiniMessageChecksKt")
    dependsOn("runComponentRewriterChecks")
}

tasks.register<JavaExec>("runComponentRewriterChecks") {
    group = "verification"
    description = "Run component tree rewriter checks"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("me.arasple.mc.trchat.adventure.check.ComponentRewriterChecksKt")
}