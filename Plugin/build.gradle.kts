import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    id("java")
    id("com.gradleup.shadow")
}

/*
 * Dependency variant selection.
 *
 * Every library bundled into the final jar must run on Java 17, so the runtime classpaths request
 * Java 17 variants and Gradle rejects any dependency that requires a newer runtime. The remaining
 * classpaths request Java 25 because the compile-only platform APIs (Paper, Velocity) are published
 * for newer Java versions and only have to be readable by the compiler.
 */
configurations.matching { it.isCanBeResolved }.configureEach {
    attributes {
        attribute(
            TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE,
            if (name == "runtimeClasspath" || name == "testRuntimeClasspath") 17 else 25
        )
    }
}

/*
 * Velocity reads the plugin version from the @Plugin annotation of VelocityBootstrap. The source
 * file contains an @version@ placeholder; this task writes a copy with the project version that is
 * compiled instead of the original.
 */
val generateVelocityBootstrap = tasks.register<Copy>("generateVelocityBootstrap") {
    // Resolved during configuration so the filter does not reference the project at execution time.
    val pluginVersion = project.version.toString()
    inputs.property("version", pluginVersion)

    from("src/main/java") {
        include("xyz/kyngs/librelogin/velocity/VelocityBootstrap.java")
    }
    into(layout.buildDirectory.dir("generated/sources/versioned/java"))
    filter { line -> line.replace("@version@", pluginVersion) }
}

sourceSets {
    main {
        java {
            srcDir(generateVelocityBootstrap)
        }
    }
}

tasks.compileJava {
    // Exclude the original VelocityBootstrap source; the generated copy is compiled instead.
    val mainJavaDir = project.file("src/main/java").absolutePath.replace('\\', '/')
    exclude { element ->
        element.file.absolutePath.replace('\\', '/').startsWith(mainJavaDir) &&
            element.relativePath.toString() == "xyz/kyngs/librelogin/velocity/VelocityBootstrap.java"
    }
}

tasks.withType<ShadowJar>().configureEach {
    destinationDirectory = rootProject.layout.projectDirectory.dir("target")
    archiveBaseName = "LibreLoginNext"
    archiveClassifier = ""

    // Provided at runtime by Paper and Velocity.
    dependencies {
        exclude(dependency("org.slf4j:.*:.*"))
        exclude(dependency("org.checkerframework:.*:.*"))
        exclude(dependency("com.google.errorprone:.*:.*"))
        exclude(dependency("com.google.protobuf:.*:.*"))
        exclude(dependency("com.google.guava:.*:.*"))
        exclude(dependency("com.google.code.gson:.*:.*"))
    }

    // Bundled libraries are relocated to avoid conflicts with other plugins and the server.
    relocate("co.aikar.commands", "xyz.kyngs.librelogin.lib.acf")
    relocate("co.aikar.locales", "xyz.kyngs.librelogin.lib.locales")
    relocate("com.github.benmanes.caffeine", "xyz.kyngs.librelogin.lib.caffeine")
    relocate("com.typesafe.config", "xyz.kyngs.librelogin.lib.hocon")
    relocate("com.zaxxer.hikari", "xyz.kyngs.librelogin.lib.hikari")
    relocate("org.mariadb", "xyz.kyngs.librelogin.lib.mariadb")
    relocate("org.postgresql", "xyz.kyngs.librelogin.lib.postgresql")
    relocate("org.intellij", "xyz.kyngs.librelogin.lib.intellij")
    relocate("org.jetbrains", "xyz.kyngs.librelogin.lib.jetbrains")
    relocate("io.leangen.geantyref", "xyz.kyngs.librelogin.lib.reflect")
    relocate("org.spongepowered.configurate", "xyz.kyngs.librelogin.lib.configurate")
    // Configurate's copy of kyori-option; the copy used by Adventure is relocated in :Adventure.
    relocate("net.kyori.option", "xyz.kyngs.librelogin.lib.configurate.option")
    relocate("io.lettuce.core", "xyz.kyngs.librelogin.lib.lettuce")
    relocate("io.lettuce.authx", "xyz.kyngs.librelogin.lib.lettuce.authx")
    relocate("com.password4j", "xyz.kyngs.librelogin.lib.password4j")
    relocate("com.helger.totp", "xyz.kyngs.librelogin.lib.totp")
    relocate("org.apache.commons.codec", "xyz.kyngs.librelogin.lib.codec")
    relocate("com.google.zxing", "xyz.kyngs.librelogin.lib.zxing")
    relocate("jakarta.mail", "xyz.kyngs.librelogin.lib.mail")
    relocate("jakarta.activation", "xyz.kyngs.librelogin.lib.activation")
    relocate("org.eclipse.angus", "xyz.kyngs.librelogin.lib.angus")
    relocate("net.dv8tion.jda", "xyz.kyngs.librelogin.lib.jda")
    relocate("okhttp3", "xyz.kyngs.librelogin.lib.okhttp3")
    relocate("okio.", "xyz.kyngs.librelogin.lib.okio.")
    relocate("kotlin.", "xyz.kyngs.librelogin.lib.kotlin.")
    relocate("com.fasterxml.jackson", "xyz.kyngs.librelogin.lib.jackson")
    relocate("gnu.trove", "xyz.kyngs.librelogin.lib.trove")
    relocate("com.neovisionaries.ws", "xyz.kyngs.librelogin.lib.websocket")
    relocate("org.apache.commons.collections4", "xyz.kyngs.librelogin.lib.collections4")
    /*
     * Jakarta Mail also reads provider and content handler class names from these text files,
     * which relocation does not rewrite. Providers come from the (relocated) service files
     * instead, and messages are written from a DataSource, so no content handler is needed.
     */
    exclude(
        "META-INF/javamail.providers",
        "META-INF/javamail.default.providers",
        "META-INF/jakarta.providers",
        "META-INF/jakarta.default.providers",
        "META-INF/mailcap",
        "META-INF/jakarta.mailcap",
        "META-INF/hk2-locator/**",
        "META-INF/gfprobe-provider.xml",
    )

    /*
     * Service provider files are merged and rewritten to the relocated class names. Duplicates
     * must reach the transformer, so these files use the INCLUDE strategy while every other entry
     * keeps the default EXCLUDE strategy.
     */
    mergeServiceFiles()
    filesMatching(listOf("META-INF/services/**", "META-INF/*.kotlin_module")) {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
    }
}

tasks.withType<Jar>().configureEach {
    // Mozilla Public License 2.0 from the repository root, shipped with every published artifact.
    // Stored as LICENSE.txt: bundled dependencies already contribute a LICENSE entry.
    from(rootProject.layout.projectDirectory.file("LICENSE")) {
        rename { "LICENSE.txt" }
    }
}

dependencies {
    // Public API
    implementation(project(":API"))

    // Velocity (annotation processor generates velocity-plugin.json)
    annotationProcessor("com.velocitypowered:velocity-api:4.3.2-SNAPSHOT")
    compileOnly("com.velocitypowered:velocity-api:4.3.2-SNAPSHOT")

    // Redis client, relocated in :Lettuce together with its own Netty and Reactor
    implementation(project(path = ":Lettuce", configuration = "relocated"))

    // Databases
    implementation("com.zaxxer:HikariCP:7.1.0")
    implementation("org.mariadb.jdbc:mariadb-java-client:4.0.0")
    implementation("org.postgresql:postgresql:42.7.15")
    implementation("org.xerial:sqlite-jdbc:3.55.0.0")

    // Command framework
    implementation("co.aikar:acf-velocity:0.5.1-SNAPSHOT")
    implementation("co.aikar:acf-paper:0.5.1-SNAPSHOT")

    // Utilities and cryptography
    implementation("com.github.ben-manes.caffeine:caffeine:3.3.1")
    implementation("org.spongepowered:configurate-hocon:4.2.0")
    implementation("com.password4j:password4j:1.8.4")
    implementation("com.helger:ph-totp:2.1.2")
    implementation("commons-codec:commons-codec:1.23.0")
    implementation("com.google.zxing:core:3.5.4")
    implementation("com.google.zxing:javase:3.5.4") {
        exclude(group = "org.jcommander", module = "jcommander")
        exclude(group = "com.beust", module = "jcommander")
        exclude(group = "com.github.jai-imageio", module = "jai-imageio-core")
    }
    // Jakarta Mail API and its Eclipse Angus implementation (SMTP)
    implementation("jakarta.mail:jakarta.mail-api:2.1.5")
    implementation("org.eclipse.angus:angus-mail:2.0.5")

    // Discord bot; the audio libraries (encoding and encryption of voice) are not needed
    implementation("net.dv8tion:JDA:6.7.0") {
        exclude(group = "club.minnced", module = "opus-java")
        exclude(group = "com.google.crypto.tink", module = "tink")
    }
    constraints {
        // JDA 6.7.0 declares OkHttp 5.5.0 and Okio 3.18.1: 5.5.1 blocks compromised eMudhra
        // intermediate certificates, 3.18.2 restores base64 padding broken in 3.18.1.
        implementation("com.squareup.okhttp3:okhttp-jvm:5.5.1")
        implementation("com.squareup.okio:okio:3.18.2")
    }

    // Platform and integration APIs, provided at runtime by the server or other plugins
    compileOnly("com.google.guava:guava:32.1.3-jre")
    compileOnly("io.papermc.paper:paper-api:26.4.build.+")
    compileOnly("com.github.retrooper:packetevents-spigot:2.15.0")
    compileOnly("org.geysermc.floodgate:api:2.2.5-SNAPSHOT")
    compileOnly("net.luckperms:api:5.5")
    compileOnly("org.apache.logging.log4j:log4j-core:2.26.1")

    // Tests
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // PacketEvents types used by the 2FA map projector tests
    testImplementation("com.github.retrooper:packetevents-spigot:2.15.0")
    // Platform-provided libraries; Gson 2.8.0 is the oldest version shipped by a supported server
    testRuntimeOnly("com.google.guava:guava:32.1.3-jre")
    testRuntimeOnly("com.google.code.gson:gson:2.8.0")
}

tasks.test {
    useJUnitPlatform()
}

tasks.withType<ProcessResources>().configureEach {
    // Resolved during configuration; declared as an input so a version change re-runs the task.
    val pluginVersion = project.version.toString()
    inputs.property("version", pluginVersion)

    // config.conf and messages.conf are generated at runtime from the configuration keys.
    exclude("config.conf", "messages.conf")

    filesMatching(listOf("plugin.yml", "paper-plugin.yml")) {
        expand(mapOf("version" to pluginVersion))
    }
}
