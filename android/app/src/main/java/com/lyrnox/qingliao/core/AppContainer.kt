package com.lyrnox.qingliao.core

import android.content.Context
import com.lyrnox.qingliao.core.network.AndroidNetworkMonitor
import com.lyrnox.qingliao.core.network.ApiClient
import com.lyrnox.qingliao.core.network.NetworkMonitor
import com.lyrnox.qingliao.core.network.QingliaoApi
import com.lyrnox.qingliao.core.network.SessionCookieStore
import com.lyrnox.qingliao.core.security.AndroidKeystoreCipher
import com.lyrnox.qingliao.core.security.CredentialCipher
import com.lyrnox.qingliao.core.storage.AppDatabase
import com.lyrnox.qingliao.core.storage.AppPreferences
import com.lyrnox.qingliao.core.storage.LegacyMigrationResult
import com.lyrnox.qingliao.core.storage.LegacyPrefsMigrator
import com.lyrnox.qingliao.core.storage.StorageGate
import com.lyrnox.qingliao.core.ui.UserAvatar
import com.lyrnox.qingliao.data.AuthRepository
import com.lyrnox.qingliao.data.ChatRepository
import com.lyrnox.qingliao.data.LocalAccountRepository
import com.lyrnox.qingliao.data.MediaRepository
import com.lyrnox.qingliao.data.SettingsRepository
import com.lyrnox.qingliao.feature.media.MediaViewerDependencies
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * 手工依赖注入容器（DATA-CONTRACT §6.6）。
 * 全进程单例：唯一 OkHttpClient / Room / Repository；由 QingliaoApplication 持有。
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val credentialCipher: CredentialCipher = AndroidKeystoreCipher(appContext)
    val database: AppDatabase = AppDatabase.getInstance(appContext)
    val preferences: AppPreferences = AppPreferences(appContext, credentialCipher)
    val networkMonitor: NetworkMonitor = AndroidNetworkMonitor(appContext)
    val api: QingliaoApi = ApiClient(
        context = appContext,
        cookieStore = SessionCookieStore(appContext, credentialCipher),
    )

    private val legacyPrefs = appContext.getSharedPreferences(
        LegacyPrefsMigrator.LEGACY_PREFS,
        Context.MODE_PRIVATE,
    )
    private val migrator = LegacyPrefsMigrator(database, preferences, legacyPrefs)
    private val storageGate = StorageGate(migrator, appScope)
    val storageReady: Deferred<LegacyMigrationResult> = storageGate.start()

    val mediaRepository: MediaRepository = MediaRepository(appContext, api)
    val accountRepository: LocalAccountRepository = LocalAccountRepository(preferences)
    val authRepository: AuthRepository = AuthRepository(
        api = api,
        prefs = preferences,
        scope = appScope,
        storageGate = storageGate,
        onSessionSaved = { accountRepository.updateSessionCookie(api.exportSessionCookie()) },
    )
    val settingsRepository: SettingsRepository = SettingsRepository(preferences)
    val chatRepository: ChatRepository = ChatRepository(
        api = api,
        db = database,
        prefs = preferences,
        networkMonitor = networkMonitor,
        scope = appScope,
        authState = authRepository.authState,
        storageGate = storageGate,
        onSessionExpired = { authRepository.expireSession() },
    )

    init {
        UserAvatar.update(preferences.avatarPath())
        MediaViewerDependencies.fileLoaderProvider = { mediaRepository.fileLoader }
    }

    fun start() {
        storageGate.start()
    }

    /** 启动迁移失败页的“重试迁移”公开入口（幂等；成功后 storageReady 也会完成）。 */
    suspend fun retryMigration(): LegacyMigrationResult = storageGate.retry()
}
