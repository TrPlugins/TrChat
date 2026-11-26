dependencies {
    compileOnly(project(":project:module-chat"))
    compileOnly("com.eatthepath:fast-uuid:0.2.0")
    testImplementation("com.google.code.gson:gson:2.8.5")
    testImplementation("com.google.guava:guava:21.0")
    testImplementation("com.eatthepath:fast-uuid:0.2.0")
}

taboolib { subproject = true }

tasks.register<JavaExec>("runChecks") {
    group = "verification"
    description = "Run standalone checks for common module"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("me.arasple.mc.trchat.check.CommonChecksKt")
}