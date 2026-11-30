package com.example.data.router

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.browser.customtabs.CustomTabsIntent
import com.example.data.model.AppEntry
import com.example.data.model.GitHubReleaseAsset
import com.example.data.model.SuiteAccount
import com.example.data.model.SuiteRole
import com.example.data.model.UserAuthSession
import com.example.data.network.GitHubStoreService

sealed class AppRouteDecision {
    data class LaunchInstalled(
        val app: AppEntry,
        val intent: Intent,
        val sessionHandoffIncluded: Boolean
    ) : AppRouteDecision()

    data class ShowGitHubDownloadSheet(
        val app: AppEntry,
        val releaseAsset: GitHubReleaseAsset
    ) : AppRouteDecision()

    data class OpenWebInApp(
        val app: AppEntry,
        val targetUrl: String,
        val sessionHandoffIncluded: Boolean
    ) : AppRouteDecision()

    data class RouteError(val message: String) : AppRouteDecision()
}

/**
 * Exact 3-Case App Detection, Launch & GitHub Release Download Router with
 * Cross-Suite Shared Account Handoff (mpv_suite_account_v1).
 *
 * - Attaches verified suite account handoff parameters (account_id, email, suite_role,
 *   admin_subtier, active_discord_id, active_discord_handle, linked_discord_ids, session_nonce)
 *   whenever launching ANY Summer-Warrior satellite app (native deep-link OR web URL).
 * - Adds drive_any_email=true & notebook_access=direct for MPV-Notebook-Source-Auditor launches.
 * - Never routes public users to Google Play Store.
 */
class AppLaunchRouter(
    private val gitHubStoreService: GitHubStoreService
) {
    companion object {
        private const val TAG = "AppLaunchRouter"
        const val AUDITOR_APP_ID = "mpv-notebook-source-auditor"
        const val SUMMER_WARRIOR_OWNER = "Summer-Warrior"
    }

    fun isInstalledOnDevice(context: Context, app: AppEntry): Boolean {
        val pm = context.packageManager
        if (app.androidPackageName.isNotBlank()) {
            val pkgIntent = pm.getLaunchIntentForPackage(app.androidPackageName)
            if (pkgIntent != null) return true
        }
        if (app.deepLinkScheme.isNotBlank()) {
            val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(app.deepLinkScheme))
            val resolved = pm.resolveActivity(viewIntent, 0)
            if (resolved != null) return true
        }
        return false
    }

    fun isSuiteSatelliteApp(app: AppEntry): Boolean {
        return !app.lockedUpstream && app.repoOwner.equals(SUMMER_WARRIOR_OWNER, ignoreCase = true)
    }

    suspend fun resolveRoute(
        context: Context,
        app: AppEntry,
        session: UserAuthSession
    ): AppRouteDecision {
        // Locked upstream GitHub clients (ProjectIgnis/EDOPro, Card-Forge/forge) open strictly as external GitHub links
        if (app.lockedUpstream) {
            val url = app.externalUrl.ifBlank { app.webUrl }
            return if (url.startsWith("https://")) {
                AppRouteDecision.OpenWebInApp(app, url, sessionHandoffIncluded = false)
            } else {
                AppRouteDecision.RouteError("Invalid upstream GitHub URL for ${app.name}.")
            }
        }

        val isAuditor = app.id == AUDITOR_APP_ID
        val includeSuiteHandoff = session.isSignedIn && isSuiteSatelliteApp(app)
        val includeAuditorExtras = isAuditor &&
            session.isSignedIn &&
            session.suiteRole == SuiteRole.ADMINISTRATIVE

        // CASE 1 — APP DETECTED ON DEVICE
        val installedIntent = buildInstalledLaunchIntent(
            context = context,
            app = app,
            session = session,
            includeSuiteHandoff = includeSuiteHandoff,
            includeAuditorExtras = includeAuditorExtras
        )
        if (installedIntent != null) {
            return AppRouteDecision.LaunchInstalled(
                app = app,
                intent = installedIntent,
                sessionHandoffIncluded = includeSuiteHandoff
            )
        }

        // CASE 2 — APP MISSING ON DEVICE: Check GitHub /releases/latest for Android .apk asset
        if (app.repoOwner.isNotBlank() && app.repoName.isNotBlank()) {
            val releaseResult = gitHubStoreService.fetchLatestReleaseAsset(
                repoOwner = app.repoOwner,
                repoName = app.repoName,
                preferredExtensions = listOf(".apk")
            )
            val apkAsset = releaseResult.getOrNull()
            if (apkAsset != null) {
                return AppRouteDecision.ShowGitHubDownloadSheet(app, apkAsset)
            }
        }

        // CASE 3 — NO NATIVE BINARY AVAILABLE: Open webUrl (docs/index.html) directly in Custom Tabs
        val baseWebUrl = app.webUrl.ifBlank { app.externalUrl }
        if (!baseWebUrl.startsWith("https://")) {
            return AppRouteDecision.RouteError("No installed app, GitHub APK, or HTTPS web portal found for ${app.name}.")
        }
        val finalWebUrl = if (includeSuiteHandoff) {
            appendSuiteAccountHandoff(
                baseUri = baseWebUrl,
                session = session,
                includeAuditorExtras = includeAuditorExtras
            )
        } else {
            baseWebUrl
        }
        return AppRouteDecision.OpenWebInApp(
            app = app,
            targetUrl = finalWebUrl,
            sessionHandoffIncluded = includeSuiteHandoff
        )
    }

    fun executeInstalledLaunch(context: Context, intent: Intent): Result<Unit> {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            Result.success(Unit)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to launch installed satellite app", e)
            Result.failure(IllegalStateException("Could not open installed app: ${e.message}"))
        }
    }

    fun openUrlInCustomTab(context: Context, url: String): Result<Unit> {
        if (!url.startsWith("https://")) {
            return Result.failure(IllegalArgumentException("Blocked non-HTTPS URL."))
        }
        return try {
            val customTabsIntent = CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
            customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            customTabsIntent.launchUrl(context, Uri.parse(url))
            Result.success(Unit)
        } catch (e: Exception) {
            Log.w(TAG, "CustomTabs unavailable, falling back to browser ACTION_VIEW", e)
            try {
                val fallback = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
                Result.success(Unit)
            } catch (ex: Exception) {
                Log.w(TAG, "Browser ACTION_VIEW also failed", ex)
                Result.failure(IllegalStateException("No browser available to open URL."))
            }
        }
    }

    private fun buildInstalledLaunchIntent(
        context: Context,
        app: AppEntry,
        session: UserAuthSession,
        includeSuiteHandoff: Boolean,
        includeAuditorExtras: Boolean
    ): Intent? {
        val pm = context.packageManager

        if (app.deepLinkScheme.isNotBlank()) {
            val targetUri = if (includeSuiteHandoff) {
                Uri.parse(appendSuiteAccountHandoff(app.deepLinkScheme, session, includeAuditorExtras))
            } else {
                Uri.parse(app.deepLinkScheme)
            }
            val deepIntent = Intent(Intent.ACTION_VIEW, targetUri).apply {
                putExtra("return_scheme", "nexus-master-hub://open")
                if (includeSuiteHandoff) {
                    attachSuiteExtras(this, session, includeAuditorExtras)
                }
            }
            if (pm.resolveActivity(deepIntent, 0) != null) {
                return deepIntent
            }
        }

        if (app.androidPackageName.isNotBlank()) {
            val launchIntent = pm.getLaunchIntentForPackage(app.androidPackageName)
            if (launchIntent != null) {
                launchIntent.putExtra("return_scheme", "nexus-master-hub://open")
                if (includeSuiteHandoff) {
                    attachSuiteExtras(launchIntent, session, includeAuditorExtras)
                }
                return launchIntent
            }
        }
        return null
    }

    private fun attachSuiteExtras(
        intent: Intent,
        session: UserAuthSession,
        includeAuditorExtras: Boolean
    ) {
        val linkedIds = session.activeDiscordIds().joinToString(",")
        intent.putExtra("handoff_schema", SuiteAccount.SCHEMA_V1)
        intent.putExtra("schema", SuiteAccount.SCHEMA_V1)
        intent.putExtra("handoff_source", "nexus-master-hub")
        intent.putExtra("account_id", session.accountId)
        intent.putExtra("email", session.email)
        intent.putExtra("verified_email", session.email)
        intent.putExtra("suite_role", session.suiteRole.name)
        intent.putExtra("admin_subtier", session.resolvedTier.name)
        intent.putExtra("role_tier", session.resolvedTier.name)
        intent.putExtra("active_discord_id", session.discordUserId)
        intent.putExtra("discord_id", session.discordUserId)
        intent.putExtra("active_discord_handle", session.discordHandle)
        intent.putExtra("discord_handle", session.discordHandle)
        intent.putExtra("linked_discord_ids", linkedIds)
        intent.putExtra("session_nonce", session.sessionNonce)
        intent.putExtra("issued_at", session.issuedAtEpochMs)
        if (includeAuditorExtras) {
            intent.putExtra("drive_any_email", true)
            intent.putExtra("notebook_access", "direct")
        }
    }

    /**
     * Standardized mpv_suite_account_v1 cross-suite handoff URI builder used for ANY
     * Summer-Warrior satellite app launch (native deep-link OR HTTPS web URL).
     */
    fun appendSuiteAccountHandoff(
        baseUri: String,
        session: UserAuthSession,
        includeAuditorExtras: Boolean = false
    ): String {
        val linkedIds = session.activeDiscordIds().joinToString(",")
        val builder = Uri.parse(baseUri).buildUpon()
            .appendQueryParameter("handoff_schema", SuiteAccount.SCHEMA_V1)
            .appendQueryParameter("schema", SuiteAccount.SCHEMA_V1)
            .appendQueryParameter("handoff_source", "nexus-master-hub")
            .appendQueryParameter("return_uri", "nexus-master-hub://open")
            .appendQueryParameter("account_id", session.accountId)
            .appendQueryParameter("email", session.email)
            .appendQueryParameter("verified_email", session.email)
            .appendQueryParameter("suite_role", session.suiteRole.name)
            .appendQueryParameter("admin_subtier", session.resolvedTier.name)
            .appendQueryParameter("role_tier", session.resolvedTier.name)
            .appendQueryParameter("active_discord_id", session.discordUserId)
            .appendQueryParameter("discord_id", session.discordUserId)
            .appendQueryParameter("active_discord_handle", session.discordHandle)
            .appendQueryParameter("discord_handle", session.discordHandle)
            .appendQueryParameter("linked_discord_ids", linkedIds)
            .appendQueryParameter("session_nonce", session.sessionNonce)
            .appendQueryParameter("issued_at", session.issuedAtEpochMs.toString())

        if (includeAuditorExtras) {
            builder
                .appendQueryParameter("drive_any_email", "true")
                .appendQueryParameter("notebook_access", "direct")
        }
        return builder.build().toString()
    }

    /**
     * Backwards-compatible helper for MPV-Notebook-Source-Auditor launches.
     */
    fun appendAuditorSessionHandoff(baseUri: String, session: UserAuthSession): String {
        return appendSuiteAccountHandoff(
            baseUri = baseUri,
            session = session,
            includeAuditorExtras = true
        )
    }
}
