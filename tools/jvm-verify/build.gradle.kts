plugins {
    kotlin("jvm") version "2.4.21"
    kotlin("plugin.serialization") version "2.4.21"
}

repositories { mavenCentral() }

// 本验证工程位于 <repo>/tools/jvm-verify；可用 -PcalibreRepo=/abs/path 覆盖
val repo: String = providers.gradleProperty("calibreRepo").orNull
    ?.let { rootProject.file(it).absolutePath }
    ?: rootProject.projectDir.resolve("../..").canonicalPath

dependencies {
    implementation("org.jetbrains.kotlin:kotlin-stdlib")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.xerial:sqlite-jdbc:3.49.1.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.0")
}

kotlin {
    jvmToolchain(20)
    sourceSets["main"].kotlin.setSrcDirs(listOf("$repo/app/src/main/java"))
    sourceSets["main"].kotlin.include(
        "io/legado/app/domain/model/CalibreLibraryModels.kt",
        "io/legado/app/domain/model/CalibreSyncModels.kt",
        "io/legado/app/domain/gateway/MetadataProvider.kt",
        "io/legado/app/domain/gateway/BlobStore.kt",
        "io/legado/app/domain/gateway/CalibreLibraryGateway.kt",
        "io/legado/app/data/source/calibre/CalibreQueryRunner.kt",
        "io/legado/app/data/source/calibre/CalibreMetadataReader.kt",
        "io/legado/app/data/source/calibre/HttpTransport.kt",
        "io/legado/app/data/source/calibre/OkHttpTransport.kt",
        "io/legado/app/data/source/calibre/PrefixedBlobStore.kt",
        "io/legado/app/data/source/calibre/WebDavBlobStore.kt",
        "io/legado/app/data/source/calibre/HttpAuth.kt",
        "io/legado/app/data/source/calibre/opds/OpdsFeed.kt",
        "io/legado/app/data/source/calibre/opds/OpdsClient.kt",
        "io/legado/app/data/source/calibre/opds/OpdsLibraryGateway.kt",
        "io/legado/app/data/source/calibre/LibrarySourceStore.kt",
        "io/legado/app/data/source/calibre/OneDriveHttp.kt",
        "io/legado/app/data/source/calibre/OneDriveDefaults.kt",
        "io/legado/app/data/source/calibre/OneDriveAuthClient.kt",
        "io/legado/app/data/source/calibre/OneDriveBlobStore.kt",
        "io/legado/app/data/source/calibre/OneDriveAuthorizer.kt",
        "io/legado/app/data/source/calibre/CalibreBookLauncher.kt",
        "io/legado/app/data/repository/CalibreLibraryRepository.kt",
        "io/legado/app/data/repository/CalibreSourceRuntime.kt",
        "io/legado/app/data/repository/CalibreSourceManager.kt",
        "io/legado/app/data/source/calibre/sync/SyncSqlDb.kt",
        "io/legado/app/data/source/calibre/sync/SyncPlanner.kt",
        "io/legado/app/data/source/calibre/sync/SqlSyncStateStore.kt",
    )
    sourceSets["test"].kotlin.setSrcDirs(listOf("$repo/app/src/test/java"))
    sourceSets["test"].kotlin.include(
        "io/legado/app/data/source/calibre/CalibreTestFixtures.kt",
        "io/legado/app/data/source/calibre/CalibreMetadataReaderTest.kt",
        "io/legado/app/data/source/calibre/CalibreBookLauncherTest.kt",
        "io/legado/app/data/source/calibre/onedrive/OneDriveTestServer.kt",
        "io/legado/app/data/source/calibre/onedrive/OneDriveBlobStoreTest.kt",
        "io/legado/app/data/source/calibre/onedrive/OneDriveDefaultsTest.kt",
        "io/legado/app/data/repository/CalibreLibraryRepositoryTest.kt",
        "io/legado/app/data/source/calibre/webdav/WebDavTestServer.kt",
        "io/legado/app/data/source/calibre/webdav/WebDavBlobStoreTest.kt",
        "io/legado/app/data/repository/CalibreSourceManagerTest.kt",
        "io/legado/app/data/source/calibre/sync/SyncPlannerTest.kt",
        "io/legado/app/data/source/calibre/sync/JdbcSyncSqlDb.kt",
        "io/legado/app/data/source/calibre/sync/SqlSyncStateStoreTest.kt",
        "io/legado/app/data/repository/CalibreSourceRuntimeFactoryTest.kt",
        "io/legado/app/data/source/calibre/opds/OpdsTestServer.kt",
        "io/legado/app/data/source/calibre/opds/OpdsFeedParserTest.kt",
        "io/legado/app/data/source/calibre/opds/OpdsLibraryGatewayTest.kt",
        "io/legado/app/data/source/calibre/onedrive/OneDriveAuthClientTest.kt",
        "io/legado/app/data/source/calibre/LibrarySourceStoreTest.kt",
    )
    sourceSets["test"].resources.setSrcDirs(listOf("$repo/app/src/test/resources"))
}

tasks.test { useJUnit() }
