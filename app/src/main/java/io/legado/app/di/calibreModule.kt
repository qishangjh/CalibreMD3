package io.legado.app.di

import io.legado.app.BuildConfig
import io.legado.app.data.repository.CalibreSourceManager
import io.legado.app.data.repository.CalibreSourceRuntimeFactory
import io.legado.app.data.repository.SourceRuntimeFactory
import io.legado.app.data.security.AndroidLibrarySecretStore
import io.legado.app.data.security.AndroidOneDriveTokenStore
import io.legado.app.data.source.calibre.AndroidCalibreBookImporter
import io.legado.app.data.source.calibre.AndroidCalibreQueryRunner
import io.legado.app.data.source.calibre.CalibreBookImporter
import io.legado.app.data.repository.CalibreBookSearchProviderImpl
import io.legado.app.data.repository.CalibreShelfRepository
import io.legado.app.data.source.calibre.CalibreShelfLinkStore
import io.legado.app.data.source.calibre.DataStoreLibrarySelectionStore
import io.legado.app.data.source.calibre.DataStoreLibrarySourceStore
import io.legado.app.data.source.calibre.HttpTransport
import io.legado.app.data.source.calibre.LibrarySecretStore
import io.legado.app.data.source.calibre.LibrarySelectionStore
import io.legado.app.data.source.calibre.LibrarySourceStore
import io.legado.app.data.source.calibre.OkHttpTransport
import io.legado.app.data.source.calibre.OneDriveAuthClient
import io.legado.app.data.source.calibre.OneDriveAuthorizer
import io.legado.app.data.source.calibre.OneDriveBlobStore
import io.legado.app.data.source.calibre.OneDriveDefaults
import io.legado.app.data.source.calibre.OneDriveTokenStore
import io.legado.app.feature.calibre.CalibreCoverLoader
import io.legado.app.feature.calibre.CalibreViewModel
import io.legado.app.domain.gateway.CalibreBookSearchProvider
import io.legado.app.feature.library.LibraryAddViewModel
import io.legado.app.feature.library.LibraryHomeViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.viewmodel.dsl.viewModelOf
import org.koin.dsl.module

/** CalibreMD3 挂载点 1：书库来源配置、工厂与各协议适配器绑定。 */
val calibreModule = module {
    single<OneDriveTokenStore> {
        val suffix = if (BuildConfig.CALIBRE_ONEDRIVE_ACCESS_MODE == OneDriveDefaults.ACCESS_FULL) "_full" else ""
        AndroidOneDriveTokenStore(androidContext(), suffix)
    }
    single<HttpTransport> { OkHttpTransport() }
    single<LibrarySourceStore> { DataStoreLibrarySourceStore(androidContext()) }
    single<LibrarySelectionStore> { DataStoreLibrarySelectionStore(androidContext()) }
    single { CalibreCoverLoader(java.io.File(androidContext().cacheDir, "calibre-covers")) }
    single { CalibreShelfLinkStore(androidContext()) }
    single { CalibreShelfRepository(get()) }
    single<CalibreBookSearchProvider> { CalibreBookSearchProviderImpl(get()) }
    single<LibrarySecretStore> { AndroidLibrarySecretStore(androidContext()) }

    single {
        val accountType = BuildConfig.CALIBRE_ONEDRIVE_ACCOUNT_TYPE
        OneDriveAuthClient(
            transport = get(),
            authBaseUrl = OneDriveDefaults.authBaseUrl(
                accountType,
                BuildConfig.CALIBRE_ONEDRIVE_TENANT_ID,
            ),
            scopes = OneDriveDefaults.scopes(accountType, BuildConfig.CALIBRE_ONEDRIVE_ACCESS_MODE),
        )
    }
    single {
        OneDriveAuthorizer(
            auth = get(),
            tokenStore = get(),
            clientId = OneDriveDefaults.clientId(
                BuildConfig.CALIBRE_ONEDRIVE_CLIENT_ID,
                BuildConfig.CALIBRE_ONEDRIVE_ACCOUNT_TYPE,
            ),
        )
    }
    single<CalibreBookImporter> { AndroidCalibreBookImporter() }
    single<SourceRuntimeFactory> {
        CalibreSourceRuntimeFactory(
            cacheDir = androidContext().cacheDir.absolutePath,
            secrets = get(),
            openRunner = { AndroidCalibreQueryRunner(it) },
            importer = get(),
            oneDriveBlobs = { config ->
                val accountType = BuildConfig.CALIBRE_ONEDRIVE_ACCOUNT_TYPE
                OneDriveBlobStore(
                    transport = get(),
                    auth = get(),
                    tokenStore = get(),
                    clientId = OneDriveDefaults.clientId(BuildConfig.CALIBRE_ONEDRIVE_CLIENT_ID, accountType),
                    driveRoot = OneDriveDefaults.driveRoot(BuildConfig.CALIBRE_ONEDRIVE_ACCESS_MODE),
                    shareId = config.sharedFolderId,
                )
            },
            webDavTransport = get(),
        )
    }
    single {
        CalibreSourceManager(
            store = get(),
            secrets = get(),
            factory = get(),
            onSourceRemoved = { id ->
                get<CalibreCoverLoader>().clearSource(id)
                get<CalibreShelfRepository>().clearSource(id)
            },
        )
    }
    viewModelOf(::CalibreViewModel)
    viewModelOf(::LibraryHomeViewModel)
    viewModelOf(::LibraryAddViewModel)
}
