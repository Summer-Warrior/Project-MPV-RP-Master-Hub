package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Database(
    entities = [
        UserAppEntity::class,
        DiscoveredAppEntity::class,
        PinnedAppEntity::class,
        SuiteAccountEntity::class,
        AdminRoleBindingEntity::class,
        LoginNotificationEntity::class,
        CardPackEntity::class,
        CardEntity::class,
        DeckEntity::class,
        WikiArticleEntity::class,
        RpCharacterEntity::class,
        DiscordResourceEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class NexusDatabase : RoomDatabase() {
    abstract fun nexusDao(): NexusDao

    companion object {
        @Volatile
        private var INSTANCE: NexusDatabase? = null

        fun getInstance(context: Context): NexusDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    NexusDatabase::class.java,
                    "nexus_master_hub.db"
                ).fallbackToDestructiveMigration(false)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

private val Context.nexusDataStore by preferencesDataStore(name = "nexus_local_prefs")

data class NexusConfigPrefs(
    val webhookUrl: String = "",
    val ownerEmail: String = defaultOwnerEmailForMode(buildRequireVerifiedOAuth()),
    val backupOwnerEmail: String = cleanEnvEmail(BuildConfig.OWNER_BACKUP_EMAIL),
    val requireVerifiedOAuth: Boolean = buildRequireVerifiedOAuth(),
    val requireVerifiedOAuthLockedByBuild: Boolean = buildRequireVerifiedOAuth(),
    val discordClientId: String = "",
    val googleDriveClientId: String = "",
    val gatekeeperWorkerUrl: String = "",
    val masterGoogleDocId: String = "",
    val activeSessionJson: String = "",
    val wikiRemoteUrl: String = "",
    val wikiSafTreeUri: String = ""
) {
    companion object {
        /**
         * Local/AI Studio preview-only fallback email when REQUIRE_VERIFIED_OAUTH is false
         * and OWNER_PRIMARY_EMAIL is unset in .env. Never shown in public-launch UI buttons
         * once REQUIRE_VERIFIED_OAUTH is true.
         */
        const val LOCAL_PREVIEW_OWNER_EMAIL = "DimitriWhisenhunt@gmail.com"
        const val DEFAULT_OWNER_EMAIL = LOCAL_PREVIEW_OWNER_EMAIL

        fun cleanEnvEmail(raw: String): String {
            val trimmed = raw.trim()
            return if (trimmed.isBlank() ||
                trimmed.equals("UNSET", ignoreCase = true) ||
                trimmed.equals("NONE", ignoreCase = true)
            ) {
                ""
            } else {
                trimmed
            }
        }

        fun buildRequireVerifiedOAuth(): Boolean {
            return BuildConfig.REQUIRE_VERIFIED_OAUTH.trim().equals("true", ignoreCase = true)
        }

        fun defaultOwnerEmailForMode(verifiedOAuthMode: Boolean): String {
            val fromEnv = cleanEnvEmail(BuildConfig.OWNER_PRIMARY_EMAIL)
            if (fromEnv.isNotBlank()) return fromEnv
            return if (verifiedOAuthMode) "" else LOCAL_PREVIEW_OWNER_EMAIL
        }
    }
}

/**
 * Local-only DataStore preferences for optional Webhook URL, public OAuth2 Client IDs,
 * Owner primary + backup recovery email binding, REQUIRE_VERIFIED_OAUTH mode,
 * Gatekeeper Worker URL, local session persistence, and manual-only Wiki sync source metadata.
 * NEVER stores Discord Bot Tokens, OAuth client secrets, or hardcoded Gemini API keys.
 */
class NexusPreferences(private val context: Context) {
    private val keyWebhookUrl = stringPreferencesKey("discord_webhook_url")
    private val keyOwnerEmail = stringPreferencesKey("owner_email")
    private val keyBackupOwnerEmail = stringPreferencesKey("backup_owner_email")
    private val keyRequireVerifiedOAuth = booleanPreferencesKey("require_verified_oauth")
    private val keyDiscordClientId = stringPreferencesKey("discord_oauth_client_id")
    private val keyGoogleDriveClientId = stringPreferencesKey("google_drive_client_id")
    private val keyGatekeeperWorkerUrl = stringPreferencesKey("gatekeeper_worker_url")
    private val keyMasterGoogleDocId = stringPreferencesKey("master_google_doc_id")
    private val keyActiveSessionJson = stringPreferencesKey("active_session_json")
    private val keyWikiRemoteUrl = stringPreferencesKey("wiki_remote_https_url")
    private val keyWikiSafTreeUri = stringPreferencesKey("wiki_saf_tree_uri")

    val webhookUrl: Flow<String> = context.nexusDataStore.data.map { prefs ->
        prefs[keyWebhookUrl].orEmpty()
    }

    val configPrefs: Flow<NexusConfigPrefs> = context.nexusDataStore.data.map { prefs ->
        val buildLocked = NexusConfigPrefs.buildRequireVerifiedOAuth()
        val effectiveRequireOAuth = buildLocked || (prefs[keyRequireVerifiedOAuth] ?: false)
        val envOwner = NexusConfigPrefs.cleanEnvEmail(BuildConfig.OWNER_PRIMARY_EMAIL)
        val envBackup = NexusConfigPrefs.cleanEnvEmail(BuildConfig.OWNER_BACKUP_EMAIL)
        val resolvedOwner = envOwner
            .ifBlank { prefs[keyOwnerEmail].orEmpty().trim() }
            .ifBlank { NexusConfigPrefs.defaultOwnerEmailForMode(effectiveRequireOAuth) }
        val resolvedBackup = envBackup
            .ifBlank { prefs[keyBackupOwnerEmail].orEmpty().trim() }

        NexusConfigPrefs(
            webhookUrl = prefs[keyWebhookUrl].orEmpty(),
            ownerEmail = resolvedOwner,
            backupOwnerEmail = resolvedBackup,
            requireVerifiedOAuth = effectiveRequireOAuth,
            requireVerifiedOAuthLockedByBuild = buildLocked,
            discordClientId = prefs[keyDiscordClientId].orEmpty(),
            googleDriveClientId = prefs[keyGoogleDriveClientId].orEmpty(),
            gatekeeperWorkerUrl = prefs[keyGatekeeperWorkerUrl].orEmpty(),
            masterGoogleDocId = prefs[keyMasterGoogleDocId].orEmpty(),
            activeSessionJson = prefs[keyActiveSessionJson].orEmpty(),
            wikiRemoteUrl = prefs[keyWikiRemoteUrl].orEmpty(),
            wikiSafTreeUri = prefs[keyWikiSafTreeUri].orEmpty()
        )
    }

    suspend fun saveWebhookUrl(url: String) {
        context.nexusDataStore.edit { it[keyWebhookUrl] = url.trim() }
    }

    suspend fun saveOwnerEmails(primaryEmail: String, backupEmail: String) {
        context.nexusDataStore.edit { prefs ->
            if (primaryEmail.isNotBlank()) prefs[keyOwnerEmail] = primaryEmail.trim()
            prefs[keyBackupOwnerEmail] = backupEmail.trim()
        }
    }

    suspend fun saveBackupOwnerEmail(backupEmail: String) {
        context.nexusDataStore.edit { prefs ->
            prefs[keyBackupOwnerEmail] = backupEmail.trim()
        }
    }

    suspend fun saveRequireVerifiedOAuth(enabled: Boolean) {
        context.nexusDataStore.edit { prefs ->
            prefs[keyRequireVerifiedOAuth] = enabled
        }
    }

    suspend fun saveOAuthAndWorkerConfig(
        discordClientId: String,
        googleDriveClientId: String,
        gatekeeperWorkerUrl: String,
        masterGoogleDocId: String
    ) {
        context.nexusDataStore.edit { prefs ->
            prefs[keyDiscordClientId] = discordClientId.trim()
            prefs[keyGoogleDriveClientId] = googleDriveClientId.trim()
            prefs[keyGatekeeperWorkerUrl] = gatekeeperWorkerUrl.trim()
            prefs[keyMasterGoogleDocId] = masterGoogleDocId.trim()
        }
    }

    suspend fun saveActiveSessionJson(json: String) {
        context.nexusDataStore.edit { it[keyActiveSessionJson] = json }
    }

    suspend fun saveWikiRemoteUrl(url: String) {
        context.nexusDataStore.edit { it[keyWikiRemoteUrl] = url.trim() }
    }

    suspend fun saveWikiSafTreeUri(treeUri: String) {
        context.nexusDataStore.edit { it[keyWikiSafTreeUri] = treeUri.trim() }
    }
}
