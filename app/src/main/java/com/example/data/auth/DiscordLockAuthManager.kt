package com.example.data.auth

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.browser.customtabs.CustomTabsIntent
import com.example.data.local.NexusConfigPrefs
import com.example.data.model.AccessTier
import com.example.data.model.AdminRoleBinding
import com.example.data.model.AppEntry
import com.example.data.model.DiscordConnectionStatus
import com.example.data.model.LinkedDiscordConnection
import com.example.data.model.SuiteAccount
import com.example.data.model.SuitePermissionAction
import com.example.data.model.SuiteRole
import com.example.data.model.UserAuthSession
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

sealed class DiscordLoginResolution {
    data class MatchedAccount(
        val account: SuiteAccount,
        val matchedConnection: LinkedDiscordConnection
    ) : DiscordLoginResolution()

    data class BlockedConnection(
        val account: SuiteAccount,
        val connection: LinkedDiscordConnection,
        val reason: String
    ) : DiscordLoginResolution()

    data object NotLinked : DiscordLoginResolution()
}

/**
 * Shared Suite-Wide Account (Email-Anchored mpv_suite_account_v1), Multi-Discord Connection,
 * Lost-Access Recovery, Role-Based Permission Guard (VIEWER / PLAYER / ADMINISTRATIVE),
 * and Google Drive (drive.file) Auth Manager.
 *
 * Security boundaries:
 * - NEVER stores a Discord Bot Token or OAuth client_secret in client code.
 * - Uses PKCE (S256) via Chrome Custom Tabs.
 * - Pre-links DimitriWhisenhunt@gmail.com as ADMINISTRATIVE / OWNER while accepting any
 *   Drive-enabled email domain for all users and Admins.
 * - Enforces STRICT stealth hiding of apps with hiddenFromUnauthorized == true.
 */
class DiscordLockAuthManager {

    companion object {
        private const val TAG = "DiscordLockAuthManager"
        const val REDIRECT_URI_DISCORD = "nexus-master-hub://oauth/discord"
        const val REDIRECT_URI_GOOGLE = "nexus-master-hub://oauth/google"
        const val GOOGLE_DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file openid email"
        const val DEFAULT_OWNER_EMAIL = NexusConfigPrefs.DEFAULT_OWNER_EMAIL
    }

    @Volatile
    private var pendingDiscordCodeVerifier: String = ""

    @Volatile
    private var pendingDiscordState: String = ""

    @Volatile
    private var pendingGoogleCodeVerifier: String = ""

    @Volatile
    private var pendingGoogleState: String = ""

    fun nowStamp(): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())

    fun normalizeEmail(raw: String): String = raw.trim().lowercase(Locale.US)

    /**
     * Generates a deterministic, stable UUID anchored to the normalized primary email address
     * so every Project MPV satellite app derives the identical accountId for the same email.
     */
    fun stableAccountIdForEmail(email: String): String {
        val norm = normalizeEmail(email)
        return UUID.nameUUIDFromBytes("${SuiteAccount.SCHEMA_V1}:$norm".toByteArray(Charsets.UTF_8)).toString()
    }

    fun isValidEmail(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.contains("@") && trimmed.substringAfter("@").contains(".") && !trimmed.contains(" ")
    }

    fun generateCodeVerifier(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun generateCodeChallengeS256(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun launchDiscordOAuthPkce(context: Context, clientId: String): Result<String> {
        val trimmed = clientId.trim()
        if (trimmed.isBlank()) {
            return Result.failure(
                IllegalArgumentException("Configure your public Discord OAuth2 Client ID first, or sign in via Email / Discord Snowflake below.")
            )
        }
        val verifier = generateCodeVerifier()
        val challenge = generateCodeChallengeS256(verifier)
        val state = UUID.randomUUID().toString()
        pendingDiscordCodeVerifier = verifier
        pendingDiscordState = state

        val authUri = Uri.Builder()
            .scheme("https")
            .authority("discord.com")
            .appendPath("oauth2")
            .appendPath("authorize")
            .appendQueryParameter("client_id", trimmed)
            .appendQueryParameter("redirect_uri", REDIRECT_URI_DISCORD)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", "identify email guilds")
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .build()

        return try {
            CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, authUri)
            Result.success("Opened Discord OAuth2 + PKCE sign-in.")
        } catch (e: Exception) {
            Log.w(TAG, "Unable to open Custom Tab for Discord OAuth2", e)
            Result.failure(IllegalStateException("Could not open browser for Discord OAuth2: ${e.message}"))
        }
    }

    fun launchGoogleDriveFileOAuth(
        context: Context,
        googleClientId: String,
        loginHintEmail: String = ""
    ): Result<String> {
        val trimmed = googleClientId.trim()
        if (trimmed.isBlank()) {
            return Result.failure(
                IllegalArgumentException("Enter your Google OAuth2 Client ID (Testing mode, drive.file scope) in Auditor Settings.")
            )
        }
        val verifier = generateCodeVerifier()
        val challenge = generateCodeChallengeS256(verifier)
        val state = UUID.randomUUID().toString()
        pendingGoogleCodeVerifier = verifier
        pendingGoogleState = state

        val builder = Uri.Builder()
            .scheme("https")
            .authority("accounts.google.com")
            .appendPath("o")
            .appendPath("oauth2")
            .appendPath("v2")
            .appendPath("auth")
            .appendQueryParameter("client_id", trimmed)
            .appendQueryParameter("redirect_uri", REDIRECT_URI_GOOGLE)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", GOOGLE_DRIVE_FILE_SCOPE)
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("access_type", "online")
            .appendQueryParameter("prompt", "select_account")

        if (loginHintEmail.isNotBlank()) {
            builder.appendQueryParameter("login_hint", loginHintEmail.trim())
        }

        return try {
            CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, builder.build())
            Result.success("Opened Google Drive (drive.file) sign-in.")
        } catch (e: Exception) {
            Log.w(TAG, "Unable to open Custom Tab for Google Drive OAuth2", e)
            Result.failure(IllegalStateException("Could not open browser for Google Drive OAuth2: ${e.message}"))
        }
    }

    fun consumeDiscordCallback(uri: Uri): Result<Pair<String, String>> {
        val state = uri.getQueryParameter("state").orEmpty()
        val code = uri.getQueryParameter("code").orEmpty()
        if (pendingDiscordState.isNotBlank() && state != pendingDiscordState) {
            return Result.failure(SecurityException("Discord OAuth state mismatch."))
        }
        if (code.isBlank()) {
            val err = uri.getQueryParameter("error_description") ?: uri.getQueryParameter("error") ?: "Missing OAuth code"
            return Result.failure(IllegalStateException("Discord OAuth cancelled: $err"))
        }
        val verifier = pendingDiscordCodeVerifier
        pendingDiscordCodeVerifier = ""
        pendingDiscordState = ""
        return Result.success(code to verifier)
    }

    fun consumeGoogleCallback(uri: Uri): Result<Pair<String, String>> {
        val state = uri.getQueryParameter("state").orEmpty()
        val code = uri.getQueryParameter("code").orEmpty()
        if (pendingGoogleState.isNotBlank() && state != pendingGoogleState) {
            return Result.failure(SecurityException("Google Drive OAuth state mismatch."))
        }
        if (code.isBlank()) {
            val err = uri.getQueryParameter("error") ?: "Missing OAuth code"
            return Result.failure(IllegalStateException("Google Drive OAuth cancelled: $err"))
        }
        val verifier = pendingGoogleCodeVerifier
        pendingGoogleCodeVerifier = ""
        pendingGoogleState = ""
        return Result.success(code to verifier)
    }

    // =========================================================================
    // EMAIL-ANCHORED SUITE ACCOUNT, OWNER ANTI-LOCKOUT & MULTI-DISCORD ENGINE
    // =========================================================================

    fun isOwnerEmail(
        email: String,
        primaryOwnerEmail: String,
        backupOwnerEmail: String = ""
    ): Boolean {
        val norm = normalizeEmail(email)
        if (norm.isBlank()) return false
        val normPrimary = normalizeEmail(primaryOwnerEmail)
        val normBackup = normalizeEmail(backupOwnerEmail)
        return (normPrimary.isNotBlank() && norm == normPrimary) ||
            (normBackup.isNotBlank() && norm == normBackup)
    }

    fun isProtectedOwnerAccount(
        account: SuiteAccount,
        primaryOwnerEmail: String = "",
        backupOwnerEmail: String = ""
    ): Boolean {
        if (account.isProtectedOwner || account.adminSubTier == AccessTier.OWNER) return true
        return isOwnerEmail(account.primaryEmail, primaryOwnerEmail, backupOwnerEmail) ||
            (account.backupOwnerEmail.isNotBlank() && isOwnerEmail(account.backupOwnerEmail, primaryOwnerEmail, backupOwnerEmail))
    }

    /**
     * IMMUTABLE OWNER PROTECTION:
     * Neither other ADMINISTRATIVE users nor the Owner themselves may demote the Founder/Owner account.
     * Safe Viewer/Player testing MUST happen strictly through the temporary in-memory Developer Preview Switcher.
     */
    fun canModifyAccountRole(
        target: SuiteAccount,
        newRole: SuiteRole,
        primaryOwnerEmail: String = "",
        backupOwnerEmail: String = ""
    ): Result<Unit> {
        if (isProtectedOwnerAccount(target, primaryOwnerEmail, backupOwnerEmail) && newRole != SuiteRole.ADMINISTRATIVE) {
            return Result.failure(
                SecurityException(
                    "Immutable Owner Protection: Protected Owner account cannot be demoted to ${newRole.name}. Use the in-memory Developer Preview Switcher to test ${newRole.name} mode safely."
                )
            )
        }
        return Result.success(Unit)
    }

    fun canDeleteAccount(
        target: SuiteAccount,
        primaryOwnerEmail: String = "",
        backupOwnerEmail: String = ""
    ): Result<Unit> {
        if (isProtectedOwnerAccount(target, primaryOwnerEmail, backupOwnerEmail)) {
            return Result.failure(
                SecurityException("Immutable Owner Protection: Protected Owner account cannot be deleted from inside the UI.")
            )
        }
        return Result.success(Unit)
    }

    fun canRevokeAccountOrDiscord(
        target: SuiteAccount,
        actorIsProtectedOwner: Boolean,
        primaryOwnerEmail: String = "",
        backupOwnerEmail: String = ""
    ): Result<Unit> {
        if (isProtectedOwnerAccount(target, primaryOwnerEmail, backupOwnerEmail) && !actorIsProtectedOwner) {
            return Result.failure(
                SecurityException("Immutable Owner Protection: Only the Protected Owner may manage or rotate their own linked Discord connections.")
            )
        }
        return Result.success(Unit)
    }

    /**
     * PUBLIC-LAUNCH AUTH MODE GUARD (REQUIRE_VERIFIED_OAUTH):
     * When requireVerifiedOAuth == true, unverified manual email/Discord typing is blocked
     * so strangers cannot spoof the Owner email.
     */
    fun validateAuthMode(requireVerifiedOAuth: Boolean, isVerifiedOAuth: Boolean): Result<Unit> {
        if (requireVerifiedOAuth && !isVerifiedOAuth) {
            return Result.failure(
                SecurityException(
                    "Public-Launch Mode (REQUIRE_VERIFIED_OAUTH=true): Unverified manual sign-in is disabled. Use Verified Google OAuth, Discord OAuth2 PKCE, or a Gatekeeper Worker token."
                )
            )
        }
        return Result.success(Unit)
    }

    fun createSeedOwnerAccount(
        ownerEmail: String = DEFAULT_OWNER_EMAIL,
        backupOwnerEmail: String = ""
    ): SuiteAccount {
        val cleanPrimary = ownerEmail.trim().ifBlank { DEFAULT_OWNER_EMAIL }
        val norm = normalizeEmail(cleanPrimary)
        return SuiteAccount(
            schemaVersion = SuiteAccount.SCHEMA_V1,
            accountId = stableAccountIdForEmail(norm),
            primaryEmail = cleanPrimary,
            backupOwnerEmail = backupOwnerEmail.trim(),
            displayName = "Summer-Warrior (Owner)",
            role = SuiteRole.ADMINISTRATIVE,
            adminSubTier = AccessTier.OWNER,
            isProtectedOwner = true,
            linkedDiscords = emptyList(),
            createdAt = "Pre-Linked Owner",
            lastLoginAt = ""
        )
    }

    /**
     * Looks up an existing SuiteAccount by normalized primary email OR configured Owner backup
     * recovery email (restoring ALL linked Discord connections and assigned role even after a lost
     * Discord account or lost primary email), or initializes a new account.
     */
    fun resolveOrCreateAccountByEmail(
        email: String,
        displayName: String,
        existingAccounts: List<SuiteAccount>,
        ownerEmail: String,
        bindings: List<AdminRoleBinding>,
        defaultNewRole: SuiteRole = SuiteRole.PLAYER,
        backupOwnerEmail: String = "",
        serverConfirmedOwner: Boolean = false
    ): SuiteAccount {
        val norm = normalizeEmail(email)
        val stamp = nowStamp()
        val matchesConfiguredOwner = serverConfirmedOwner || isOwnerEmail(email, ownerEmail, backupOwnerEmail)

        val existing = existingAccounts.firstOrNull { acct ->
            normalizeEmail(acct.primaryEmail) == norm ||
                (acct.backupOwnerEmail.isNotBlank() && normalizeEmail(acct.backupOwnerEmail) == norm) ||
                (matchesConfiguredOwner && isProtectedOwnerAccount(acct, ownerEmail, backupOwnerEmail))
        }

        if (existing != null) {
            val enforcedOwner = matchesConfiguredOwner || isProtectedOwnerAccount(existing, ownerEmail, backupOwnerEmail)
            val updatedRole = if (enforcedOwner) SuiteRole.ADMINISTRATIVE else existing.role
            val updatedSubTier = if (enforcedOwner) AccessTier.OWNER else existing.adminSubTier
            val updatedBackup = if (enforcedOwner) {
                backupOwnerEmail.trim().ifBlank { existing.backupOwnerEmail }
            } else existing.backupOwnerEmail
            return existing.copy(
                displayName = existing.displayName.ifBlank { displayName.trim().ifBlank { email.substringBefore("@") } },
                role = updatedRole,
                adminSubTier = updatedSubTier,
                isProtectedOwner = enforcedOwner,
                backupOwnerEmail = updatedBackup,
                lastLoginAt = stamp
            )
        }

        val resolvedTier = if (matchesConfiguredOwner) {
            AccessTier.OWNER
        } else {
            resolveTierForIdentity(
                discordUserId = "",
                email = email,
                ownerEmail = ownerEmail,
                backupOwnerEmail = backupOwnerEmail,
                bindings = bindings,
                hasGuildRole = defaultNewRole == SuiteRole.PLAYER
            )
        }
        val isOwner = resolvedTier == AccessTier.OWNER || matchesConfiguredOwner
        val resolvedRole = when {
            isOwner || resolvedTier.isAdminOrOwner -> SuiteRole.ADMINISTRATIVE
            else -> defaultNewRole
        }
        val effectiveSubTier = when {
            isOwner -> AccessTier.OWNER
            resolvedTier.isAdminOrOwner -> resolvedTier
            resolvedRole == SuiteRole.PLAYER -> AccessTier.DISCORD_SIGNED_IN
            else -> AccessTier.PUBLIC
        }

        return SuiteAccount(
            schemaVersion = SuiteAccount.SCHEMA_V1,
            accountId = stableAccountIdForEmail(if (isOwner && ownerEmail.isNotBlank()) ownerEmail else email),
            primaryEmail = if (isOwner && ownerEmail.isNotBlank()) ownerEmail.trim() else email.trim(),
            backupOwnerEmail = if (isOwner) backupOwnerEmail.trim() else "",
            displayName = displayName.trim().ifBlank {
                if (isOwner) "Summer-Warrior (Owner)" else email.trim().substringBefore("@")
            },
            role = resolvedRole,
            adminSubTier = effectiveSubTier,
            isProtectedOwner = isOwner,
            linkedDiscords = emptyList(),
            createdAt = stamp,
            lastLoginAt = stamp
        )
    }

    /**
     * Matches a Discord Snowflake ID across all accounts' linkedDiscords:
     * - ACTIVE -> restores the linked Email SuiteAccount automatically.
     * - LOST_ACCESS or REVOKED -> rejects Discord login and prompts Email recovery/re-link.
     */
    fun resolveDiscordLogin(
        discordUserId: String,
        existingAccounts: List<SuiteAccount>
    ): DiscordLoginResolution {
        val cleanId = discordUserId.trim()
        if (cleanId.isBlank()) return DiscordLoginResolution.NotLinked

        for (account in existingAccounts) {
            val conn = account.linkedDiscords.firstOrNull { it.discordUserId.trim() == cleanId }
            if (conn != null) {
                return when (conn.status) {
                    DiscordConnectionStatus.ACTIVE -> DiscordLoginResolution.MatchedAccount(account, conn)
                    DiscordConnectionStatus.LOST_ACCESS -> DiscordLoginResolution.BlockedConnection(
                        account = account,
                        connection = conn,
                        reason = "Discord ID $cleanId is marked LOST_ACCESS. Sign in with your email (${account.primaryEmail}) to recover your account and link a new Discord."
                    )
                    DiscordConnectionStatus.REVOKED -> DiscordLoginResolution.BlockedConnection(
                        account = account,
                        connection = conn,
                        reason = "Discord ID $cleanId was REVOKED by an Administrator. Sign in with your email (${account.primaryEmail}) or contact an Admin."
                    )
                }
            }
        }
        return DiscordLoginResolution.NotLinked
    }

    fun linkDiscordToAccount(
        account: SuiteAccount,
        discordUserId: String,
        discordHandle: String,
        label: String = "Main",
        makePrimary: Boolean = false
    ): SuiteAccount {
        val cleanId = discordUserId.trim().ifBlank { "discord-${UUID.randomUUID().toString().take(8)}" }
        val cleanHandle = discordHandle.trim().ifBlank { cleanId }
        val cleanLabel = label.trim().ifBlank { if (account.linkedDiscords.isEmpty()) "Main" else "Backup" }
        val stamp = nowStamp()

        val hasExistingActivePrimary = account.linkedDiscords.any {
            it.status == DiscordConnectionStatus.ACTIVE && it.isPrimary
        }
        val shouldBePrimary = makePrimary || !hasExistingActivePrimary

        val existingIndex = account.linkedDiscords.indexOfFirst { it.discordUserId == cleanId }
        val updatedList = account.linkedDiscords.map { conn ->
            if (shouldBePrimary && conn.discordUserId != cleanId) conn.copy(isPrimary = false) else conn
        }.toMutableList()

        if (existingIndex >= 0) {
            val prev = updatedList[existingIndex]
            updatedList[existingIndex] = prev.copy(
                discordHandle = cleanHandle,
                label = cleanLabel,
                status = DiscordConnectionStatus.ACTIVE,
                isPrimary = shouldBePrimary || prev.isPrimary,
                lastUsedAt = stamp
            )
        } else {
            updatedList.add(
                LinkedDiscordConnection(
                    discordUserId = cleanId,
                    discordHandle = cleanHandle,
                    label = cleanLabel,
                    status = DiscordConnectionStatus.ACTIVE,
                    isPrimary = shouldBePrimary,
                    linkedAt = stamp,
                    lastUsedAt = stamp
                )
            )
        }
        return account.copy(linkedDiscords = updatedList, lastLoginAt = stamp)
    }

    fun switchPrimaryDiscord(account: SuiteAccount, targetDiscordId: String): SuiteAccount {
        val existsActive = account.linkedDiscords.any {
            it.discordUserId == targetDiscordId && it.status == DiscordConnectionStatus.ACTIVE
        }
        if (!existsActive) return account
        val stamp = nowStamp()
        return account.copy(
            linkedDiscords = account.linkedDiscords.map { conn ->
                if (conn.discordUserId == targetDiscordId) {
                    conn.copy(isPrimary = true, lastUsedAt = stamp)
                } else {
                    conn.copy(isPrimary = false)
                }
            }
        )
    }

    /**
     * Keeps the old Discord ID in connection history marked LOST_ACCESS for audit tracking
     * while seamlessly linking and activating a new primary Discord under the same email & role.
     */
    fun markLostAccessAndLinkNewDiscord(
        account: SuiteAccount,
        lostDiscordId: String,
        newDiscordId: String,
        newDiscordHandle: String,
        newLabel: String = "Recovered Main"
    ): SuiteAccount {
        val marked = account.copy(
            linkedDiscords = account.linkedDiscords.map { conn ->
                if (conn.discordUserId == lostDiscordId) {
                    conn.copy(
                        status = DiscordConnectionStatus.LOST_ACCESS,
                        isPrimary = false,
                        label = if (conn.label.contains("Lost", ignoreCase = true)) conn.label else "${conn.label} (Old)"
                    )
                } else {
                    conn
                }
            }
        )
        return linkDiscordToAccount(
            account = marked,
            discordUserId = newDiscordId,
            discordHandle = newDiscordHandle,
            label = newLabel,
            makePrimary = true
        )
    }

    fun revokeDiscordConnection(account: SuiteAccount, discordUserId: String): SuiteAccount {
        val updated = account.linkedDiscords.map { conn ->
            if (conn.discordUserId == discordUserId) {
                conn.copy(status = DiscordConnectionStatus.REVOKED, isPrimary = false)
            } else conn
        }
        val hasActivePrimary = updated.any { it.status == DiscordConnectionStatus.ACTIVE && it.isPrimary }
        val normalized = if (!hasActivePrimary) {
            var promoted = false
            updated.map { conn ->
                if (!promoted && conn.status == DiscordConnectionStatus.ACTIVE) {
                    promoted = true
                    conn.copy(isPrimary = true)
                } else conn
            }
        } else updated
        return account.copy(linkedDiscords = normalized)
    }

    fun buildSessionFromAccount(
        account: SuiteAccount,
        existingGoogleDriveConnected: Boolean = false,
        existingGoogleDriveEmail: String = "",
        existingGoogleAccessToken: String = "",
        authVerifiedViaOAuth: Boolean = false
    ): UserAuthSession {
        val primaryDiscord = account.activePrimaryDiscord()
        val effectiveRole = if (account.isProtectedOwner) SuiteRole.ADMINISTRATIVE else account.role
        val resolvedTier = when {
            account.isProtectedOwner -> AccessTier.OWNER
            effectiveRole == SuiteRole.ADMINISTRATIVE -> if (account.adminSubTier.isAdminOrOwner) account.adminSubTier else AccessTier.CANON_ARCHITECT_ADMIN
            effectiveRole == SuiteRole.PLAYER -> AccessTier.GUILD_ROLE
            else -> AccessTier.PUBLIC
        }
        return UserAuthSession(
            isSignedIn = true,
            accountId = account.accountId,
            displayName = account.displayName,
            suiteRole = effectiveRole,
            isProtectedOwner = account.isProtectedOwner || resolvedTier == AccessTier.OWNER,
            authVerifiedViaOAuth = authVerifiedViaOAuth,
            discordUserId = primaryDiscord?.discordUserId.orEmpty(),
            discordHandle = primaryDiscord?.discordHandle ?: account.displayName,
            email = account.primaryEmail,
            backupOwnerEmail = account.backupOwnerEmail,
            resolvedTier = resolvedTier,
            linkedDiscords = account.linkedDiscords,
            googleDriveConnected = existingGoogleDriveConnected,
            googleDriveEmail = existingGoogleDriveEmail.ifBlank { account.primaryEmail },
            googleAccessToken = existingGoogleAccessToken,
            sessionNonce = UUID.randomUUID().toString(),
            issuedAtEpochMs = System.currentTimeMillis()
        )
    }

    // =========================================================================
    // ROLE-BASED PERMISSION GUARDS (VIEWER / PLAYER / ADMINISTRATIVE)
    // =========================================================================

    fun isActionAllowed(role: SuiteRole, action: SuitePermissionAction): Boolean {
        return when (action) {
            SuitePermissionAction.BROWSE_PUBLIC -> true
            SuitePermissionAction.MUTATE_TABLETOP,
            SuitePermissionAction.EDIT_VAULT_AND_LORE,
            SuitePermissionAction.POST_CHAT,
            SuitePermissionAction.SEND_DISCORD_WEBHOOK,
            SuitePermissionAction.MANAGE_OWN_DISCORDS -> role == SuiteRole.PLAYER || role == SuiteRole.ADMINISTRATIVE
            SuitePermissionAction.MANAGE_HUB_APPS,
            SuitePermissionAction.MANAGE_ACCOUNTS_AND_ROLES,
            SuitePermissionAction.VIEW_AUDIT_LOGS,
            SuitePermissionAction.LAUNCH_OWNER_SANDBOXES,
            SuitePermissionAction.ACCESS_STEALTH_AUDITOR,
            SuitePermissionAction.POST_JUDGE_RULING -> role == SuiteRole.ADMINISTRATIVE
        }
    }

    fun effectiveSuiteRole(session: UserAuthSession, previewRoleOverride: SuiteRole?): SuiteRole {
        if (session.isSignedIn && session.suiteRole == SuiteRole.ADMINISTRATIVE && previewRoleOverride != null) {
            return previewRoleOverride
        }
        return if (session.isSignedIn) session.suiteRole else SuiteRole.VIEWER
    }

    fun effectiveTier(session: UserAuthSession, previewOverride: AccessTier?): AccessTier {
        if (session.resolvedTier.isAdminOrOwner && previewOverride != null) {
            return previewOverride
        }
        return if (session.isSignedIn) session.resolvedTier else AccessTier.PUBLIC
    }

    fun resolveTierForIdentity(
        discordUserId: String,
        email: String,
        ownerEmail: String,
        bindings: List<AdminRoleBinding>,
        hasGuildRole: Boolean = false,
        backupOwnerEmail: String = ""
    ): AccessTier {
        val normalizedEmail = normalizeEmail(email)
        val normalizedId = discordUserId.trim()

        if (isOwnerEmail(normalizedEmail, ownerEmail, backupOwnerEmail)) {
            return AccessTier.OWNER
        }

        val emailMatch = bindings.firstOrNull {
            it.identifierType == "EMAIL" && normalizeEmail(it.identifier) == normalizedEmail && normalizedEmail.isNotBlank()
        }
        if (emailMatch != null) return emailMatch.assignedTier

        val idMatch = bindings.firstOrNull {
            it.identifierType == "DISCORD_ID" && it.identifier.trim() == normalizedId && normalizedId.isNotBlank()
        }
        if (idMatch != null) return idMatch.assignedTier

        return if (hasGuildRole) AccessTier.GUILD_ROLE else AccessTier.DISCORD_SIGNED_IN
    }

    /**
     * STRICT STEALTH HIDING RULE:
     * Apps marked hiddenFromUnauthorized == true (MPV-Notebook-Source-Auditor) are 100% stripped
     * from lists, search, filters, and drawers for VIEWER and PLAYER users (zero placeholder tile).
     */
    fun isAppVisibleToEffectiveRole(
        app: AppEntry,
        effectiveRole: SuiteRole,
        effectiveTier: AccessTier
    ): Boolean {
        if (!app.hiddenFromUnauthorized) return true
        if (effectiveRole != SuiteRole.ADMINISTRATIVE) return false
        if (effectiveTier == AccessTier.OWNER) return true
        return effectiveTier.isAdminOrOwner ||
            app.allowedTiers.any { it.equals(effectiveTier.name, ignoreCase = true) }
    }

    fun isAppVisibleToEffectiveTier(app: AppEntry, effectiveTier: AccessTier): Boolean {
        return isAppVisibleToEffectiveRole(app, effectiveTier.toSuiteRole(), effectiveTier)
    }

    fun filterVisibleApps(apps: List<AppEntry>, effectiveTier: AccessTier): List<AppEntry> {
        return apps.filter { isAppVisibleToEffectiveTier(it, effectiveTier) }
    }

    fun filterVisibleApps(
        apps: List<AppEntry>,
        effectiveRole: SuiteRole,
        effectiveTier: AccessTier
    ): List<AppEntry> {
        return apps.filter { isAppVisibleToEffectiveRole(it, effectiveRole, effectiveTier) }
    }

    fun isAuthorizedToLaunch(
        app: AppEntry,
        effectiveTier: AccessTier,
        effectiveRole: SuiteRole = effectiveTier.toSuiteRole()
    ): Boolean {
        if (app.hiddenFromUnauthorized && !isAppVisibleToEffectiveRole(app, effectiveRole, effectiveTier)) {
            return false
        }
        return when (app.accessTier.uppercase(Locale.US)) {
            "PUBLIC" -> true
            "DISCORD_SIGNED_IN" -> effectiveRole != SuiteRole.VIEWER
            "GUILD_ROLE" -> effectiveRole != SuiteRole.VIEWER
            "OWNER_ONLY" -> effectiveRole == SuiteRole.ADMINISTRATIVE
            "ADMIN_TIER" -> effectiveRole == SuiteRole.ADMINISTRATIVE
            else -> true
        }
    }

    // =========================================================================
    // PORTABLE JSON SERIALIZATION (mpv_suite_account_v1)
    // =========================================================================

    fun serializeLinkedDiscords(connections: List<LinkedDiscordConnection>): String {
        val arr = JSONArray()
        connections.forEach { c ->
            arr.put(
                JSONObject().apply {
                    put("discordUserId", c.discordUserId)
                    put("discordHandle", c.discordHandle)
                    put("label", c.label)
                    put("status", c.status.name)
                    put("isPrimary", c.isPrimary)
                    put("linkedAt", c.linkedAt)
                    put("lastUsedAt", c.lastUsedAt)
                }
            )
        }
        return arr.toString()
    }

    fun deserializeLinkedDiscords(raw: String): List<LinkedDiscordConnection> {
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { idx ->
                val o = arr.getJSONObject(idx)
                LinkedDiscordConnection(
                    discordUserId = o.optString("discordUserId"),
                    discordHandle = o.optString("discordHandle"),
                    label = o.optString("label", "Main"),
                    status = DiscordConnectionStatus.fromRaw(o.optString("status", "ACTIVE")),
                    isPrimary = o.optBoolean("isPrimary", false),
                    linkedAt = o.optString("linkedAt"),
                    lastUsedAt = o.optString("lastUsedAt")
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse linkedDiscords JSON", e)
            emptyList()
        }
    }

    fun serializeSuiteAccountJson(account: SuiteAccount): String = JSONObject().apply {
        put("schemaVersion", account.schemaVersion)
        put("accountId", account.accountId)
        put("primaryEmail", account.primaryEmail)
        put("backupOwnerEmail", account.backupOwnerEmail)
        put("displayName", account.displayName)
        put("role", account.role.name)
        put("adminSubTier", account.adminSubTier.name)
        put("isProtectedOwner", account.isProtectedOwner)
        put("linkedDiscords", JSONArray(serializeLinkedDiscords(account.linkedDiscords)))
        put("createdAt", account.createdAt)
        put("lastLoginAt", account.lastLoginAt)
    }.toString()

    fun serializeSession(session: UserAuthSession): String = JSONObject().apply {
        put("isSignedIn", session.isSignedIn)
        put("accountId", session.accountId)
        put("displayName", session.displayName)
        put("suiteRole", session.suiteRole.name)
        put("isProtectedOwner", session.isProtectedOwner)
        put("authVerifiedViaOAuth", session.authVerifiedViaOAuth)
        put("discordUserId", session.discordUserId)
        put("discordHandle", session.discordHandle)
        put("email", session.email)
        put("backupOwnerEmail", session.backupOwnerEmail)
        put("avatarUrl", session.avatarUrl)
        put("resolvedTier", session.resolvedTier.name)
        put("linkedDiscords", JSONArray(serializeLinkedDiscords(session.linkedDiscords)))
        put("googleDriveConnected", session.googleDriveConnected)
        put("googleDriveEmail", session.googleDriveEmail)
        put("sessionNonce", session.sessionNonce)
        put("issuedAtEpochMs", session.issuedAtEpochMs)
    }.toString()

    fun deserializeSession(raw: String): UserAuthSession {
        if (raw.isBlank()) return UserAuthSession()
        return try {
            val obj = JSONObject(raw)
            val tier = AccessTier.fromRaw(obj.optString("resolvedTier", "PUBLIC"))
            val roleRaw = obj.optString("suiteRole", "")
            val role = if (roleRaw.isNotBlank()) SuiteRole.fromRaw(roleRaw) else tier.toSuiteRole()
            val discordsArr = obj.optJSONArray("linkedDiscords")?.toString().orEmpty()
            UserAuthSession(
                isSignedIn = obj.optBoolean("isSignedIn", false),
                accountId = obj.optString("accountId"),
                displayName = obj.optString("displayName"),
                suiteRole = role,
                isProtectedOwner = obj.optBoolean("isProtectedOwner", tier == AccessTier.OWNER),
                authVerifiedViaOAuth = obj.optBoolean("authVerifiedViaOAuth", false),
                discordUserId = obj.optString("discordUserId"),
                discordHandle = obj.optString("discordHandle"),
                email = obj.optString("email"),
                backupOwnerEmail = obj.optString("backupOwnerEmail"),
                avatarUrl = obj.optString("avatarUrl"),
                resolvedTier = tier,
                linkedDiscords = deserializeLinkedDiscords(discordsArr),
                googleDriveConnected = obj.optBoolean("googleDriveConnected", false),
                googleDriveEmail = obj.optString("googleDriveEmail"),
                sessionNonce = obj.optString("sessionNonce"),
                issuedAtEpochMs = obj.optLong("issuedAtEpochMs", 0L)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to restore saved session", e)
            UserAuthSession()
        }
    }
}
