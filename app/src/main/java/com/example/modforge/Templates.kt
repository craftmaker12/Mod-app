package com.example.modforge

/** Starter files as (path, content). Workflows come last so the first run sees every file. */
object Templates {

    fun fabric(repo: String): List<Pair<String, String>> {
        val id = "mod_" + repo.lowercase().replace(Regex("[^a-z0-9_]"), "_").take(60)
        return listOf(
            "settings.gradle" to """
                pluginManagement {
                    repositories {
                        maven { url = 'https://maven.fabricmc.net/' }
                        mavenCentral()
                        gradlePluginPortal()
                    }
                }
                rootProject.name = '$id'
            """,
            "gradle.properties" to """
                org.gradle.jvmargs=-Xmx2G
                minecraft_version=1.20.1
                yarn_mappings=1.20.1+build.10
                loader_version=0.16.10
            """,
            "build.gradle" to """
                plugins {
                    id 'fabric-loom' version '1.7.4'
                }

                version = '1.0.0'
                group = 'com.example'
                base { archivesName = '$id' }

                dependencies {
                    minecraft "com.mojang:minecraft:1.20.1"
                    mappings "net.fabricmc:yarn:1.20.1+build.10:v2"
                    modImplementation "net.fabricmc:fabric-loader:0.16.10"
                }

                java {
                    sourceCompatibility = JavaVersion.VERSION_17
                    targetCompatibility = JavaVersion.VERSION_17
                }

                tasks.withType(JavaCompile).configureEach { options.release = 17 }
            """,
            "src/main/resources/fabric.mod.json" to """
                {
                  "schemaVersion": 1,
                  "id": "$id",
                  "version": "1.0.0",
                  "name": "$repo",
                  "environment": "*",
                  "entrypoints": { "main": ["com.example.mod.ExampleMod"] },
                  "depends": { "fabricloader": ">=0.15.0", "minecraft": "1.20.1", "java": ">=17" }
                }
            """,
            "src/main/java/com/example/mod/ExampleMod.java" to """
                package com.example.mod;

                import net.fabricmc.api.ModInitializer;

                public class ExampleMod implements ModInitializer {
                    @Override
                    public void onInitialize() {
                        System.out.println("$id loaded");
                    }
                }
            """,
            ".github/workflows/build.yml" to """
                name: Build Mod
                on:
                  push:
                  workflow_dispatch:
                jobs:
                  build:
                    runs-on: ubuntu-latest
                    steps:
                      - uses: actions/checkout@v4
                      - uses: actions/setup-java@v4
                        with:
                          distribution: temurin
                          java-version: 17
                      - uses: gradle/actions/setup-gradle@v4
                        with:
                          gradle-version: '8.10.2'
                      - run: gradle build
                      - uses: actions/upload-artifact@v4
                        with:
                          name: mod-jar
                          path: build/libs/*.jar
            """
        ).map { it.first to it.second.trimIndent() + "\n" }
    }

    /** [uuids]: four unique UUIDs (two headers, two modules). */
    fun bedrock(repo: String, uuids: List<String>): List<Pair<String, String>> {
        fun manifest(kind: String, type: String, header: String, module: String) = """
            {
              "format_version": 2,
              "header": {
                "name": "$repo $kind",
                "description": "$repo",
                "uuid": "$header",
                "version": [1, 0, 0],
                "min_engine_version": [1, 20, 0]
              },
              "modules": [
                { "type": "$type", "uuid": "$module", "version": [1, 0, 0] }
              ]
            }
        """
        return listOf(
            "behavior_pack/manifest.json" to manifest("BP", "data", uuids[0], uuids[1]),
            "resource_pack/manifest.json" to manifest("RP", "resources", uuids[2], uuids[3]),
            ".github/workflows/build.yml" to """
                name: Build Add-on
                on:
                  push:
                  workflow_dispatch:
                jobs:
                  build:
                    runs-on: ubuntu-latest
                    steps:
                      - uses: actions/checkout@v4
                      - run: zip -r addon.mcaddon behavior_pack resource_pack
                      - uses: actions/upload-artifact@v4
                        with:
                          name: mcaddon
                          path: addon.mcaddon
            """
        ).map { it.first to it.second.trimIndent() + "\n" }
    }
}
