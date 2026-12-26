package io.legado.app.di

import io.legado.app.BuildConfig
import io.legado.app.data.repository.CalibreLibraryRepository
import io.legado.app.data.security.AndroidOneDriveTokenStore
import io.legado.app.data.source.calibre.AndroidCalibreBookImporter
import io.legado.app.data.source.calibre.AndroidCalibreQueryRunner
import io.legado.app.data.source.calibre.CalibreBookImporter
import io.legado.app.data.source.calibre.CalibreBookLauncher
import io.legado.app.data.source.calibre.JdkOneDriveHttpTransport
import io.legado.app.data.source.calibre.OneDriveAuthClient
import io.legado.app.data.source.calibre.OneDriveBlobStore
import io.legado.app.data.source.calibre.OneDriveDefaults
import io.legado.app.data.source.calibre.OneDriveHttpTransport
import io.legado.app.data.source.calibre.OneDriveTokenStore
import io.legado.app.domain.gateway.CalibreLibraryGateway
import io.legado.app.feature.calibre.CalibreViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.viewmodel.dsl.viewModelOf
import org.koin.dsl.module

/** CalibreMD3 挂载点 1：书库 Gateway 及各来源适配器绑定。 */
val calibreModule = module {
    single<OneDriveTokenStore> { AndroidOneDriveTokenStore(androidContext()) }
    single<OneDriveHttpTransport> { JdkOneDriveHttpTransport() }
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
        val accountType = BuildConfig.CALIBRE_ONEDRIVE_ACCOUNT_TYPE
        OneDriveBlobStore(
            transport = get(),
            auth = get(),
            tokenStore = get(),
            clientId = OneDriveDefaults.clientId(BuildConfig.CALIBRE_ONEDRIVE_CLIENT_ID, accountType),
            driveRoot = OneDriveDefaults.driveRoot(BuildConfig.CALIBRE_ONEDRIVE_ACCESS_MODE),
        )
    }
    single<CalibreLibraryGateway> {
        CalibreLibraryRepository(
            blobs = get<OneDriveBlobStore>(),
            cacheDir = androidContext().cacheDir.absolutePath,
            openRunner = { AndroidCalibreQueryRunner(it) },
        )
    }
    single<CalibreBookImporter> { AndroidCalibreBookImporter() }
    single {
        CalibreBookLauncher(
            blobs = get<OneDriveBlobStore>(),
            cacheDir = androidContext().cacheDir.absolutePath,
            importer = get(),
        )
    }
    viewModelOf(::CalibreViewModel)
}
