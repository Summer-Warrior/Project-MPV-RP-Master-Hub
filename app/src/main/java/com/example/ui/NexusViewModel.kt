package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.auth.DiscordLockAuthManager
import com.example.data.auth.DiscordLoginResolution
import com.example.data.local.NexusConfigPrefs
import com.example.data.local.NexusDatabase
import com.example.data.local.NexusPreferences
import com.example.data.model.AccessTier
import com.example.data.model.AdminRoleBinding
import com.example.data.model.AppEntry
import com.example.data.model.BoardCardInstance
import com.example.data.model.BoardLayoutMode
import com.example.data.model.BoardZone
import com.example.data.model.CardEntry
import com.example.data.model.CardOrientation
import com.example.data.model.CardPackEntry
import com.example.data.model.ChainStackItem
import com.example.data.model.ChatChannelType
import com.example.data.model.DeckEntry
import com.example.data.model.DiscordResource
import com.example.data.model.LoginNotificationEntry
import com.example.data.model.RpCharacter
import com.example.data.model.RpChatMessage
import com.example.data.model.SourceAuditReport
import com.example.data.model.StandardTurnFlowFlag
import com.example.data.model.SuiteAccount
import com.example.data.model.SuitePermissionAction
import com.example.data.model.SuiteRole
import com.example.data.model.TabletopLogEntry
import com.example.data.model.TabletopRuleEngineMode
import com.example.data.model.TabletopState
import com.example.data.model.TurnPhase
import com.example.data.model.UserAuthSession
import com.example.data.model.WikiArticle
import com.example.data.network.GitHubStoreService
import com.example.data.network.NexusNetworkClient
import com.example.data.network.SourceAuditorService
import com.example.data.repository.NexusRepository
import com.example.data.router.AppLaunchRouter
import com.example.data.router.AppRouteDecision
import com.example.data.util.BigIntMath
import com.example.data.wiki.LocalWorldBibleStore
import com.example.data.wiki.ReadOnlyWorldBibleSnapshot
import com.example.data.wiki.WikiMediaPlate
import com.example.data.wiki.WikiSyncState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class DiscordBroadcastDraft(
    val username: String = "Nexus Arbiter",
    val avatarUrl: String = "",
    val title: String = "",
    val body: String = "",
    val footer: String = "Sent from Project MPV RP Master Hub",
    val accentHex: Int = 0x00E5FF,
    val fields: List<Pair<String, String>> = emptyList()
)

class NexusViewModel(application: Application) : AndroidViewModel(application) {

    private val database = NexusDatabase.getInstance(application)
    private val preferences = NexusPreferences(application)
    private val networkClient = NexusNetworkClient()
    private val gitHubStoreService = GitHubStoreService()
    private val authManager = DiscordLockAuthManager()
    private val appLaunchRouter = AppLaunchRouter(gitHubStoreService)
    private val sourceAuditorService = SourceAuditorService(networkClient, gitHubStoreService)
    private val worldBibleStore = LocalWorldBibleStore(application, networkClient)

    private val repository = NexusRepository(
        context = application,
        dao = database.nexusDao(),
        preferences = preferences,
        networkClient = networkClient,
        gitHubStoreService = gitHubStoreService
    )

    val configPrefs: StateFlow<NexusConfigPrefs> = repository.configPrefs.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), NexusConfigPrefs()
    )
    val webhookUrl: StateFlow<String> = repository.webhookUrl.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), ""
    )
    val suiteAccounts: StateFlow<List<SuiteAccount>> = repository.suiteAccounts.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val adminRoleBindings: StateFlow<List<AdminRoleBinding>> = repository.adminRoleBindings.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val loginNotifications: StateFlow<List<LoginNotificationEntry>> = repository.loginNotifications.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    private val _authSession = MutableStateFlow(UserAuthSession())
    val authSession: StateFlow<UserAuthSession> = _authSession.asStateFlow()

    val activeAccount: StateFlow<SuiteAccount?> = combine(_authSession, suiteAccounts) { session, accounts ->
        if (!session.isSignedIn) null
        else accounts.firstOrNull {
            it.accountId == session.accountId ||
                authManager.normalizeEmail(it.primaryEmail) == authManager.normalizeEmail(session.email)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // Local-only Developer Role Preview override (usable only when authenticated as ADMINISTRATIVE)
    private val _previewRoleOverride = MutableStateFlow<SuiteRole?>(null)
    val previewRoleOverride: StateFlow<SuiteRole?> = _previewRoleOverride.asStateFlow()

    private val _previewOverrideTier = MutableStateFlow<AccessTier?>(null)
    val previewOverrideTier: StateFlow<AccessTier?> = _previewOverrideTier.asStateFlow()

    val effectiveSuiteRole: StateFlow<SuiteRole> = combine(_authSession, _previewRoleOverride) { session, override ->
        authManager.effectiveSuiteRole(session, override)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SuiteRole.VIEWER)

    val effectiveTier: StateFlow<AccessTier> = combine(_authSession, _previewOverrideTier, _previewRoleOverride) { session, tierOverride, roleOverride ->
        when (roleOverride) {
            SuiteRole.VIEWER -> AccessTier.PUBLIC
            SuiteRole.PLAYER -> AccessTier.GUILD_ROLE
            SuiteRole.ADMINISTRATIVE -> if (session.resolvedTier.isAdminOrOwner) session.resolvedTier else AccessTier.OWNER
            null -> authManager.effectiveTier(session, tierOverride)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AccessTier.PUBLIC)

    private val allRawApps: StateFlow<List<AppEntry>> = repository.apps.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    /**
     * STRICT STEALTH HIDING: strips hiddenFromUnauthorized apps (MPV-Notebook-Source-Auditor)
     * from the reactive stream before it ever reaches the Hub UI, search, filters, or drawers
     * for any VIEWER or PLAYER user (zero "Locked" placeholder).
     */
    val visibleApps: StateFlow<List<AppEntry>> = combine(allRawApps, effectiveSuiteRole, effectiveTier) { appsList, role, tier ->
        authManager.filterVisibleApps(appsList, role, tier)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val cardPacks: StateFlow<List<CardPackEntry>> = repository.cardPacks.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val cards: StateFlow<List<CardEntry>> = repository.cards.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val decks: StateFlow<List<DeckEntry>> = repository.decks.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val wikiArticles: StateFlow<List<WikiArticle>> = repository.wikiArticles.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    private val _worldBibleSnapshot = MutableStateFlow<ReadOnlyWorldBibleSnapshot?>(null)
    val worldBibleSnapshot: StateFlow<ReadOnlyWorldBibleSnapshot?> = _worldBibleSnapshot.asStateFlow()

    private val _wikiSyncState = MutableStateFlow<WikiSyncState>(WikiSyncState.Idle)
    val wikiSyncState: StateFlow<WikiSyncState> = _wikiSyncState.asStateFlow()

    private val _cachedWikiMediaCount = MutableStateFlow(0)
    val cachedWikiMediaCount: StateFlow<Int> = _cachedWikiMediaCount.asStateFlow()

    val rpCharacters: StateFlow<List<RpCharacter>> = repository.rpCharacters.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val discordResources: StateFlow<List<DiscordResource>> = repository.discordResources.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    private val _selectedNavIndex = MutableStateFlow(0)
    val selectedNavIndex: StateFlow<Int> = _selectedNavIndex.asStateFlow()

    private val _highlightedCardId = MutableStateFlow<String?>(null)
    val highlightedCardId: StateFlow<String?> = _highlightedCardId.asStateFlow()

    private val _highlightedLoreId = MutableStateFlow<String?>(null)
    val highlightedLoreId: StateFlow<String?> = _highlightedLoreId.asStateFlow()

    private val _broadcastDraft = MutableStateFlow(DiscordBroadcastDraft())
    val broadcastDraft: StateFlow<DiscordBroadcastDraft> = _broadcastDraft.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    // Case 2 In-App GitHub Release Download Sheet state
    private val _pendingDownloadSheet = MutableStateFlow<AppRouteDecision.ShowGitHubDownloadSheet?>(null)
    val pendingDownloadSheet: StateFlow<AppRouteDecision.ShowGitHubDownloadSheet?> = _pendingDownloadSheet.asStateFlow()

    // Modals controlled from top bar / auth prompts
    private val _showAuthDialog = MutableStateFlow(false)
    val showAuthDialog: StateFlow<Boolean> = _showAuthDialog.asStateFlow()

    private val _showNotificationsDialog = MutableStateFlow(false)
    val showNotificationsDialog: StateFlow<Boolean> = _showNotificationsDialog.asStateFlow()

    private val _showOwnerAuditorSheet = MutableStateFlow(false)
    val showOwnerAuditorSheet: StateFlow<Boolean> = _showOwnerAuditorSheet.asStateFlow()

    // Owner/Admin Source Auditor state
    private val _auditDocText = MutableStateFlow(
        "# Project MPV Master Canon Snapshot\n\n" +
            "Current Canon Standard: Filter 1-84\n" +
            "- Standard Match Turn Flow: End Turn and Extra Turn only.\n" +
            "- Standard Match Turn Flow: End Turn and Extra Turn only.\n" +
            "- Filters 19-21 live strictly on Avatar/Memorial Forge dossiers.\n"
    )
    val auditDocText: StateFlow<String> = _auditDocText.asStateFlow()

    private val _auditReport = MutableStateFlow<SourceAuditReport?>(null)
    val auditReport: StateFlow<SourceAuditReport?> = _auditReport.asStateFlow()

    // Strict IC Chat / OOC Normal / OOC Ruling-Call separated streams
    private val _chatMessages = MutableStateFlow(
        listOf(
            RpChatMessage(
                id = "seed-ic-1",
                channel = ChatChannelType.IC_CHAT,
                senderName = "Kael Voss",
                senderTier = "Vanguard",
                body = "The Astral Lattice is calibrated. Lock your lanes — Duel start!",
                timestampLabel = "IC-01"
            ),
            RpChatMessage(
                id = "seed-ooc-1",
                channel = ChatChannelType.OOC_NORMAL,
                senderName = "Hub Coordinator",
                senderTier = "PUBLIC",
                body = "Welcome to Project MPV RP Master Hub. Use OOC Normal for table talk and OOC Ruling-Call for judge checks.",
                timestampLabel = "OOC-01"
            ),
            RpChatMessage(
                id = "seed-ruling-1",
                channel = ChatChannelType.OOC_RULING_CALL,
                senderName = "Canon Judge",
                senderTier = "CANON_ARCHITECT_ADMIN",
                body = "Reminder: Standard match cards allow ONLY End Turn / Extra Turn flags (zero time-travel flags). Filters 19-21 belong exclusively on Avatar/Memorial Forge dossiers.",
                timestampLabel = "RULE-01"
            )
        )
    )
    val chatMessages: StateFlow<List<RpChatMessage>> = _chatMessages.asStateFlow()

    // ONE SINGLE UNIFIED TABLETOP STATE STORE
    private val _tabletopState = MutableStateFlow(
        TabletopState(
            engineMode = TabletopRuleEngineMode.FLAGSHIP_ULTIMATE_WIP,
            layoutMode = BoardLayoutMode.YUGIOH_5_ZONE,
            selectedPieColors = emptySet(), // 20-Color Pie starts with 0 default colors selected!
            zones = buildZonesForLayout(BoardLayoutMode.YUGIOH_5_ZONE)
        )
    )
    val tabletopState: StateFlow<TabletopState> = _tabletopState.asStateFlow()

    init {
        viewModelScope.launch {
            repository.loadBundledRegistries()
            // Local-files-first read-only canon wiki load (ZERO automatic network calls!)
            loadLocalWorldBibleCacheInternal()
            // Restore persisted session
            val prefs = repository.configPrefs.first()
            if (prefs.activeSessionJson.isNotBlank()) {
                _authSession.value = authManager.deserializeSession(prefs.activeSessionJson)
            }
            // Load starter deck into the single unified tabletop
            val loadedDecks = repository.decks.first { it.isNotEmpty() }
            val loadedCards = repository.cards.first { it.isNotEmpty() }
            loadedDecks.firstOrNull()?.let { starter ->
                loadDeckInternal(starter, loadedCards)
            }
        }
    }

    // --- Navigation & Dialogs ---

    fun canPerform(action: SuitePermissionAction): Boolean {
        return authManager.isActionAllowed(effectiveSuiteRole.value, action)
    }

    private fun requirePermission(action: SuitePermissionAction, actionLabel: String): Boolean {
        if (canPerform(action)) return true
        val needed = when (action) {
            SuitePermissionAction.MANAGE_HUB_APPS,
            SuitePermissionAction.MANAGE_ACCOUNTS_AND_ROLES,
            SuitePermissionAction.VIEW_AUDIT_LOGS,
            SuitePermissionAction.LAUNCH_OWNER_SANDBOXES,
            SuitePermissionAction.ACCESS_STEALTH_AUDITOR,
            SuitePermissionAction.POST_JUDGE_RULING -> "ADMINISTRATIVE"
            else -> "PLAYER or ADMINISTRATIVE"
        }
        showStatus("Role '${effectiveSuiteRole.value.name}' cannot $actionLabel. Requires $needed role.")
        return false
    }

    fun selectTab(index: Int) {
        _selectedNavIndex.value = index.coerceIn(0, 4)
    }

    fun clearStatusMessage() { _statusMessage.value = null }
    fun showStatus(message: String) { _statusMessage.value = message }
    fun openAuthDialog() { _showAuthDialog.value = true }
    fun dismissAuthDialog() { _showAuthDialog.value = false }
    fun openNotificationsDialog() {
        if (!requirePermission(SuitePermissionAction.VIEW_AUDIT_LOGS, "view login audit logs")) return
        _showNotificationsDialog.value = true
        viewModelScope.launch { repository.markAllNotificationsRead() }
    }
    fun dismissNotificationsDialog() { _showNotificationsDialog.value = false }

    fun openOwnerAuditorSheet() {
        if (!requirePermission(SuitePermissionAction.ACCESS_STEALTH_AUDITOR, "open Administrative Console")) return
        _showOwnerAuditorSheet.value = true
    }
    fun dismissOwnerAuditorSheet() { _showOwnerAuditorSheet.value = false }
    fun dismissDownloadSheet() { _pendingDownloadSheet.value = null }

    fun openCardInVault(cardId: String) {
        _highlightedCardId.value = cardId
        _selectedNavIndex.value = 1
    }
    fun clearHighlightedCard() { _highlightedCardId.value = null }

    fun openLoreOrCharacter(targetId: String) {
        _highlightedLoreId.value = targetId
        _selectedNavIndex.value = 3
    }
    fun clearHighlightedLore() { _highlightedLoreId.value = null }

    fun prepareBroadcastAndNavigate(draft: DiscordBroadcastDraft) {
        _broadcastDraft.value = draft
        _selectedNavIndex.value = 4
    }

    fun updateBroadcastDraft(transform: (DiscordBroadcastDraft) -> DiscordBroadcastDraft) {
        _broadcastDraft.update(transform)
    }

    // =========================================================================
    // SATELLITE DISCOVERY & EXACT 3-CASE APP LAUNCH / DOWNLOAD ROUTER
    // =========================================================================

    fun syncSatelliteRepos() {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.syncGitHubSatellites()
            _isBusy.value = false
            res.fold(
                onSuccess = { count ->
                    showStatus("GitHub sync complete ($count nexus-app.json manifests discovered).")
                },
                onFailure = { err ->
                    showStatus(err.message ?: "GitHub sync unavailable right now.")
                }
            )
        }
    }

    fun isAuthorizedToLaunch(app: AppEntry): Boolean {
        return authManager.isAuthorizedToLaunch(app, effectiveTier.value, effectiveSuiteRole.value)
    }

    fun isInstalledOnDevice(context: Context, app: AppEntry): Boolean {
        return appLaunchRouter.isInstalledOnDevice(context, app)
    }

    fun onAppCardTapped(context: Context, app: AppEntry) {
        if (app.launchInApp) {
            selectTab(if (app.id.contains("vault", true)) 1 else 2)
            return
        }
        if (!authManager.isAuthorizedToLaunch(app, effectiveTier.value, effectiveSuiteRole.value)) {
            showStatus("\"${app.name}\" requires ${app.accessTier} access. Sign in with your Suite Account.")
            _showAuthDialog.value = true
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            val decision = appLaunchRouter.resolveRoute(context, app, _authSession.value)
            _isBusy.value = false
            when (decision) {
                is AppRouteDecision.LaunchInstalled -> {
                    appLaunchRouter.executeInstalledLaunch(context, decision.intent).fold(
                        onSuccess = {
                            val handoffNote = if (decision.sessionHandoffIncluded) {
                                " with shared Suite Account handoff (${_authSession.value.suiteRole.name})"
                            } else ""
                            showStatus("Launched installed ${app.name}$handoffNote.")
                        },
                        onFailure = { showStatus(it.message ?: "Launch failed.") }
                    )
                }
                is AppRouteDecision.ShowGitHubDownloadSheet -> {
                    _pendingDownloadSheet.value = decision
                }
                is AppRouteDecision.OpenWebInApp -> {
                    appLaunchRouter.openUrlInCustomTab(context, decision.targetUrl).fold(
                        onSuccess = {
                            val msg = if (decision.sessionHandoffIncluded) {
                                "Opened ${app.name} Web Portal with Suite Account handoff."
                            } else {
                                "Opened ${app.name} in-app browser."
                            }
                            showStatus(msg)
                        },
                        onFailure = { showStatus(it.message ?: "Unable to open web portal.") }
                    )
                }
                is AppRouteDecision.RouteError -> showStatus(decision.message)
            }
        }
    }

    fun openGitHubReleaseAssetDownload(context: Context, downloadUrl: String) {
        appLaunchRouter.openUrlInCustomTab(context, downloadUrl).fold(
            onSuccess = {
                dismissDownloadSheet()
                showStatus("Opened direct GitHub Release download.")
            },
            onFailure = { showStatus(it.message ?: "Unable to open GitHub Release link.") }
        )
    }

    fun openWebFallbackFromDownloadSheet(context: Context, app: AppEntry) {
        val base = app.webUrl.ifBlank { app.externalUrl }
        val isSuite = appLaunchRouter.isSuiteSatelliteApp(app) && _authSession.value.isSignedIn
        val isAuditor = app.id == AppLaunchRouter.AUDITOR_APP_ID && _authSession.value.suiteRole == SuiteRole.ADMINISTRATIVE
        val target = if (isSuite) {
            appLaunchRouter.appendSuiteAccountHandoff(base, _authSession.value, includeAuditorExtras = isAuditor)
        } else base
        dismissDownloadSheet()
        appLaunchRouter.openUrlInCustomTab(context, target).onFailure {
            showStatus(it.message ?: "Unable to open web fallback.")
        }
    }

    fun launchDedicatedSourceAuditor(context: Context) {
        val auditor = allRawApps.value.firstOrNull { it.id == AppLaunchRouter.AUDITOR_APP_ID }
        if (auditor == null || !authManager.isAppVisibleToEffectiveRole(auditor, effectiveSuiteRole.value, effectiveTier.value)) {
            showStatus("Source Auditor requires ADMINISTRATIVE role.")
            return
        }
        dismissOwnerAuditorSheet()
        onAppCardTapped(context, auditor)
    }

    // =========================================================================
    // DISCORD OAUTH2 + PKCE, EMAIL ROLE CHECK & OWNER LOGIN ALERTS
    // =========================================================================

    fun startDiscordOAuthPkce(context: Context) {
        val clientId = configPrefs.value.discordClientId
        authManager.launchDiscordOAuthPkce(context, clientId).fold(
            onSuccess = { showStatus(it) },
            onFailure = { showStatus(it.message ?: "Configure Discord OAuth2 Client ID.") }
        )
    }

    fun startGoogleDriveSignIn(context: Context) {
        val clientId = configPrefs.value.googleDriveClientId
        val hintEmail = _authSession.value.email
        authManager.launchGoogleDriveFileOAuth(context, clientId, hintEmail).fold(
            onSuccess = { showStatus(it) },
            onFailure = { showStatus(it.message ?: "Configure Google Drive OAuth2 Client ID.") }
        )
    }

    fun handleIncomingDeepLink(uri: Uri) {
        when {
            uri.scheme == "nexus-master-hub" && uri.host == "open" -> {
                val tabParam = uri.getQueryParameter("tab")
                val targetIndex = resolveDeepLinkTabIndex(tabParam)
                if (targetIndex != null) {
                    selectTab(targetIndex)
                    val label = when (targetIndex) {
                        0 -> "Hub"
                        1 -> "Card Vault"
                        2 -> "Tabletop"
                        3 -> "Lore & Wiki"
                        else -> "Discord RP"
                    }
                    showStatus("Opened $label via Nexus Master Hub deep link.")
                } else {
                    showStatus("Returned to Project MPV RP Master Hub.")
                }
            }
            uri.scheme == "nexus-master-hub" && uri.host == "oauth" && uri.path == "/discord" -> {
                authManager.consumeDiscordCallback(uri).fold(
                    onSuccess = { (code, verifier) ->
                        val worker = configPrefs.value.gatekeeperWorkerUrl
                        if (worker.isNotBlank()) {
                            signInWithVerifiedOAuthToken("discord", code, verifier)
                        } else {
                            showStatus("Discord OAuth2 PKCE code verified (${code.take(6)}...). Configure Gatekeeper Worker URL to exchange token, or complete sign-in.")
                            _showAuthDialog.value = true
                        }
                    },
                    onFailure = { showStatus(it.message ?: "Discord OAuth2 callback error.") }
                )
            }
            uri.scheme == "nexus-master-hub" && uri.host == "oauth" && uri.path == "/google" -> {
                authManager.consumeGoogleCallback(uri).fold(
                    onSuccess = { (code, verifier) ->
                        val worker = configPrefs.value.gatekeeperWorkerUrl
                        if (worker.isNotBlank() && configPrefs.value.requireVerifiedOAuth && !_authSession.value.isSignedIn) {
                            signInWithVerifiedOAuthToken("google", code, verifier)
                        } else {
                            val updated = _authSession.value.copy(
                                googleDriveConnected = true,
                                googleDriveEmail = _authSession.value.email.ifBlank { configPrefs.value.ownerEmail },
                                googleAccessToken = code
                            )
                            _authSession.value = updated
                            viewModelScope.launch { repository.saveActiveSessionJson(authManager.serializeSession(updated)) }
                            showStatus("Google Drive (drive.file) connected for ${updated.googleDriveEmail}.")
                        }
                    },
                    onFailure = { showStatus(it.message ?: "Google Drive callback error.") }
                )
            }
        }
    }

    /**
     * Public-Launch Verified OAuth / Gatekeeper Worker Sign-In:
     * Exchanges a Google Sign-In / Discord OAuth2 PKCE code or signed Gatekeeper token server-side
     * so strangers can NEVER spoof the Owner email when REQUIRE_VERIFIED_OAUTH is true.
     */
    fun signInWithVerifiedOAuthToken(
        provider: String,
        tokenOrCode: String,
        pkceVerifier: String = ""
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val prefs = configPrefs.value
            val verifiedRes = sourceAuditorService.verifyOAuthTokenWithGatekeeper(
                gatekeeperWorkerUrl = prefs.gatekeeperWorkerUrl,
                provider = provider,
                tokenOrCode = tokenOrCode,
                pkceVerifier = pkceVerifier
            )
            verifiedRes.fold(
                onSuccess = { identity ->
                    var account = authManager.resolveOrCreateAccountByEmail(
                        email = identity.email,
                        displayName = identity.displayName,
                        existingAccounts = suiteAccounts.value,
                        ownerEmail = prefs.ownerEmail,
                        backupOwnerEmail = prefs.backupOwnerEmail,
                        bindings = adminRoleBindings.value,
                        defaultNewRole = identity.serverAssignedRole ?: SuiteRole.PLAYER,
                        serverConfirmedOwner = identity.serverConfirmedOwner
                    )
                    if (identity.discordUserId.isNotBlank() || identity.discordHandle.isNotBlank()) {
                        account = authManager.linkDiscordToAccount(
                            account = account,
                            discordUserId = identity.discordUserId,
                            discordHandle = identity.discordHandle.ifBlank { account.displayName },
                            label = "OAuth Verified",
                            makePrimary = account.activePrimaryDiscord() == null
                        )
                    }
                    commitAccountSessionAndAlert(
                        account = account,
                        eventType = "VERIFIED_OAUTH_${provider.uppercase(Locale.US)}",
                        authVerifiedViaOAuth = true
                    )
                    _isBusy.value = false
                    _showAuthDialog.value = false
                    showStatus("Verified OAuth sign-in complete: ${account.displayName} (${account.role.name}).")
                },
                onFailure = { err ->
                    _isBusy.value = false
                    showStatus(err.message ?: "Verified OAuth sign-in failed.")
                }
            )
        }
    }

    /**
     * Email-Anchored Suite Account Login:
     * Restores the existing SuiteAccount by normalized primary email OR Owner backup recovery email
     * (including ALL linked Discord connections and assigned role even after a lost Discord account).
     * Automatically blocked when REQUIRE_VERIFIED_OAUTH == true unless backed by verified OAuth.
     */
    fun signInWithEmail(
        email: String,
        displayName: String = "",
        optionalDiscordHandle: String = "",
        optionalDiscordId: String = "",
        discordLabel: String = "Main"
    ) {
        val prefs = configPrefs.value
        val modeCheck = authManager.validateAuthMode(
            requireVerifiedOAuth = prefs.requireVerifiedOAuth,
            isVerifiedOAuth = false
        )
        if (modeCheck.isFailure) {
            showStatus(modeCheck.exceptionOrNull()?.message ?: "Verified OAuth is required.")
            return
        }
        val cleanEmail = email.trim()
        if (!authManager.isValidEmail(cleanEmail)) {
            showStatus("Enter a valid email address (any Drive-enabled domain).")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            val existing = suiteAccounts.value
            var account = authManager.resolveOrCreateAccountByEmail(
                email = cleanEmail,
                displayName = displayName,
                existingAccounts = existing,
                ownerEmail = prefs.ownerEmail,
                backupOwnerEmail = prefs.backupOwnerEmail,
                bindings = adminRoleBindings.value,
                defaultNewRole = SuiteRole.PLAYER
            )
            if (optionalDiscordHandle.isNotBlank() || optionalDiscordId.isNotBlank()) {
                account = authManager.linkDiscordToAccount(
                    account = account,
                    discordUserId = optionalDiscordId,
                    discordHandle = optionalDiscordHandle.ifBlank { account.displayName },
                    label = discordLabel,
                    makePrimary = account.activePrimaryDiscord() == null
                )
            }
            val usedBackup = prefs.backupOwnerEmail.isNotBlank() &&
                authManager.normalizeEmail(cleanEmail) == authManager.normalizeEmail(prefs.backupOwnerEmail)
            commitAccountSessionAndAlert(
                account = account,
                eventType = if (usedBackup) "OWNER_BACKUP_EMAIL_RECOVERY" else "EMAIL_LOGIN",
                authVerifiedViaOAuth = false
            )
            _isBusy.value = false
            _showAuthDialog.value = false
            val recoveryNote = if (usedBackup) " via Owner Backup Recovery Email" else ""
            showStatus("Signed in as ${account.displayName}$recoveryNote (${account.role.name} · ${account.linkedDiscords.size} linked Discord(s)).")
        }
    }

    /**
     * Discord Login (Snowflake ID / OAuth2 PKCE):
     * - Blocked for manual unverified input when REQUIRE_VERIFIED_OAUTH == true.
     * - Matches Snowflake ID against ACTIVE linkedDiscords across accounts to restore the linked email account.
     * - Rejects REVOKED or LOST_ACCESS Discord IDs and prompts Email recovery.
     * - If unlinked and a valid email is supplied, anchors to that email account and links the Discord.
     */
    fun connectDiscordAccountWithEmail(
        discordHandle: String,
        discordSnowflakeId: String,
        email: String,
        hasGuildRole: Boolean
    ) {
        val prefs = configPrefs.value
        val modeCheck = authManager.validateAuthMode(
            requireVerifiedOAuth = prefs.requireVerifiedOAuth,
            isVerifiedOAuth = false
        )
        if (modeCheck.isFailure) {
            showStatus(modeCheck.exceptionOrNull()?.message ?: "Verified OAuth is required.")
            return
        }
        val cleanHandle = discordHandle.trim()
        val cleanId = discordSnowflakeId.trim()
        val cleanEmail = email.trim()

        viewModelScope.launch {
            _isBusy.value = true
            if (cleanId.isNotBlank()) {
                when (val resolution = authManager.resolveDiscordLogin(cleanId, suiteAccounts.value)) {
                    is DiscordLoginResolution.BlockedConnection -> {
                        _isBusy.value = false
                        showStatus(resolution.reason)
                        return@launch
                    }
                    is DiscordLoginResolution.MatchedAccount -> {
                        val updated = authManager.linkDiscordToAccount(
                            account = resolution.account,
                            discordUserId = cleanId,
                            discordHandle = cleanHandle.ifBlank { resolution.matchedConnection.discordHandle },
                            label = resolution.matchedConnection.label,
                            makePrimary = resolution.matchedConnection.isPrimary
                        )
                        commitAccountSessionAndAlert(updated, eventType = "DISCORD_LOGIN")
                        _isBusy.value = false
                        _showAuthDialog.value = false
                        showStatus("Restored ${updated.primaryEmail} via active Discord ${updated.activePrimaryDiscord()?.discordHandle} (${updated.role.name}).")
                        return@launch
                    }
                    DiscordLoginResolution.NotLinked -> Unit
                }
            }

            if (cleanHandle.isBlank() || !authManager.isValidEmail(cleanEmail)) {
                _isBusy.value = false
                showStatus("Provide a Discord handle and a valid email address (any Drive-enabled domain).")
                return@launch
            }

            val baseAccount = authManager.resolveOrCreateAccountByEmail(
                email = cleanEmail,
                displayName = cleanHandle,
                existingAccounts = suiteAccounts.value,
                ownerEmail = prefs.ownerEmail,
                backupOwnerEmail = prefs.backupOwnerEmail,
                bindings = adminRoleBindings.value,
                defaultNewRole = if (hasGuildRole) SuiteRole.PLAYER else SuiteRole.PLAYER
            )
            val linked = authManager.linkDiscordToAccount(
                account = baseAccount,
                discordUserId = cleanId,
                discordHandle = cleanHandle,
                label = if (baseAccount.linkedDiscords.isEmpty()) "Main" else "Linked",
                makePrimary = true
            )
            commitAccountSessionAndAlert(linked, eventType = "DISCORD_LINK_LOGIN")
            _isBusy.value = false
            _showAuthDialog.value = false
            showStatus("Signed in as ${linked.displayName} (${linked.role.name}). Owner alert recorded.")
        }
    }

    fun linkAdditionalDiscord(handle: String, snowflakeId: String, label: String, makePrimary: Boolean) {
        if (!requirePermission(SuitePermissionAction.MANAGE_OWN_DISCORDS, "link Discord connections")) return
        val current = activeAccount.value ?: return
        if (handle.trim().isBlank() && snowflakeId.trim().isBlank()) {
            showStatus("Enter a Discord handle or Snowflake ID to link.")
            return
        }
        viewModelScope.launch {
            val updated = authManager.linkDiscordToAccount(
                account = current,
                discordUserId = snowflakeId,
                discordHandle = handle.ifBlank { snowflakeId },
                label = label.ifBlank { "Backup" },
                makePrimary = makePrimary
            )
            commitAccountSessionAndAlert(updated, eventType = "DISCORD_LINKED")
            showStatus("Linked Discord '${handle.ifBlank { snowflakeId }}' to ${updated.primaryEmail}.")
        }
    }

    fun switchActivePrimaryDiscord(discordUserId: String) {
        if (!requirePermission(SuitePermissionAction.MANAGE_OWN_DISCORDS, "switch primary Discord")) return
        val current = activeAccount.value ?: return
        viewModelScope.launch {
            val updated = authManager.switchPrimaryDiscord(current, discordUserId)
            commitAccountSessionAndAlert(updated, eventType = "PRIMARY_DISCORD_SWITCHED")
            showStatus("Switched active primary Discord to ${updated.activePrimaryDiscord()?.discordHandle}.")
        }
    }

    fun markDiscordLostAccessAndLinkNew(
        lostDiscordId: String,
        newHandle: String,
        newSnowflakeId: String,
        newLabel: String = "Recovered Main"
    ) {
        if (!requirePermission(SuitePermissionAction.MANAGE_OWN_DISCORDS, "recover lost Discord")) return
        val current = activeAccount.value ?: return
        if (newHandle.trim().isBlank() && newSnowflakeId.trim().isBlank()) {
            showStatus("Provide your new Discord handle or Snowflake ID to complete recovery.")
            return
        }
        viewModelScope.launch {
            val updated = authManager.markLostAccessAndLinkNewDiscord(
                account = current,
                lostDiscordId = lostDiscordId,
                newDiscordId = newSnowflakeId,
                newDiscordHandle = newHandle.ifBlank { newSnowflakeId },
                newLabel = newLabel
            )
            commitAccountSessionAndAlert(updated, eventType = "DISCORD_LOST_ACCESS_RECOVERY")
            showStatus("Marked old Discord as LOST_ACCESS and activated ${updated.activePrimaryDiscord()?.discordHandle} under ${updated.primaryEmail}.")
        }
    }

    fun adminSetAccountRole(accountId: String, newRole: SuiteRole, adminSubTier: AccessTier = AccessTier.CANON_ARCHITECT_ADMIN) {
        if (!requirePermission(SuitePermissionAction.MANAGE_ACCOUNTS_AND_ROLES, "change account roles")) return
        val target = suiteAccounts.value.firstOrNull { it.accountId == accountId } ?: return
        val prefs = configPrefs.value
        val guard = authManager.canModifyAccountRole(target, newRole, prefs.ownerEmail, prefs.backupOwnerEmail)
        if (guard.isFailure) {
            showStatus(guard.exceptionOrNull()?.message ?: "Protected Owner account cannot be demoted.")
            return
        }
        viewModelScope.launch {
            val effectiveSub = when (newRole) {
                SuiteRole.ADMINISTRATIVE -> if (adminSubTier.isAdminOrOwner) adminSubTier else AccessTier.CANON_ARCHITECT_ADMIN
                SuiteRole.PLAYER -> AccessTier.GUILD_ROLE
                SuiteRole.VIEWER -> AccessTier.PUBLIC
            }
            val updated = target.copy(role = newRole, adminSubTier = effectiveSub)
            repository.saveSuiteAccount(updated)
            if (_authSession.value.accountId == updated.accountId) {
                val refreshed = authManager.buildSessionFromAccount(
                    updated,
                    _authSession.value.googleDriveConnected,
                    _authSession.value.googleDriveEmail,
                    _authSession.value.googleAccessToken,
                    _authSession.value.authVerifiedViaOAuth
                )
                _authSession.value = refreshed
                repository.saveActiveSessionJson(authManager.serializeSession(refreshed))
            }
            sourceAuditorService.syncSuiteAccountWithGatekeeper(
                prefs.gatekeeperWorkerUrl,
                authManager.serializeSuiteAccountJson(updated),
                "ADMIN_ROLE_CHANGED"
            )
            showStatus("Updated ${updated.primaryEmail} role -> ${newRole.name}.")
        }
    }

    fun adminDeleteSuiteAccount(accountId: String) {
        if (!requirePermission(SuitePermissionAction.MANAGE_ACCOUNTS_AND_ROLES, "delete accounts")) return
        val target = suiteAccounts.value.firstOrNull { it.accountId == accountId } ?: return
        val prefs = configPrefs.value
        val guard = authManager.canDeleteAccount(target, prefs.ownerEmail, prefs.backupOwnerEmail)
        if (guard.isFailure) {
            showStatus(guard.exceptionOrNull()?.message ?: "Protected Owner account cannot be deleted.")
            return
        }
        viewModelScope.launch {
            repository.deleteSuiteAccount(accountId)
            showStatus("Deleted account ${target.primaryEmail}.")
        }
    }

    fun adminRevokeDiscordConnection(accountId: String, discordUserId: String) {
        if (!requirePermission(SuitePermissionAction.MANAGE_ACCOUNTS_AND_ROLES, "revoke Discord links")) return
        val target = suiteAccounts.value.firstOrNull { it.accountId == accountId } ?: return
        val prefs = configPrefs.value
        val guard = authManager.canRevokeAccountOrDiscord(
            target = target,
            actorIsProtectedOwner = _authSession.value.isProtectedOwner,
            primaryOwnerEmail = prefs.ownerEmail,
            backupOwnerEmail = prefs.backupOwnerEmail
        )
        if (guard.isFailure) {
            showStatus(guard.exceptionOrNull()?.message ?: "Protected Owner connections cannot be revoked by other Admins.")
            return
        }
        viewModelScope.launch {
            val updated = authManager.revokeDiscordConnection(target, discordUserId)
            repository.saveSuiteAccount(updated)
            if (_authSession.value.accountId == updated.accountId) {
                val refreshed = authManager.buildSessionFromAccount(
                    updated,
                    _authSession.value.googleDriveConnected,
                    _authSession.value.googleDriveEmail,
                    _authSession.value.googleAccessToken,
                    _authSession.value.authVerifiedViaOAuth
                )
                _authSession.value = refreshed
                repository.saveActiveSessionJson(authManager.serializeSession(refreshed))
            }
            sourceAuditorService.syncSuiteAccountWithGatekeeper(
                prefs.gatekeeperWorkerUrl,
                authManager.serializeSuiteAccountJson(updated),
                "DISCORD_REVOKED"
            )
            showStatus("Revoked Discord ID $discordUserId on ${updated.primaryEmail} (email account preserved).")
        }
    }

    fun saveBackupOwnerEmail(backupEmail: String) {
        if (!requirePermission(SuitePermissionAction.MANAGE_ACCOUNTS_AND_ROLES, "configure Owner backup recovery email")) return
        if (!_authSession.value.isProtectedOwner) {
            showStatus("Only the Protected Owner may change the Owner Backup Recovery Email.")
            return
        }
        val clean = backupEmail.trim()
        if (clean.isNotBlank() && !authManager.isValidEmail(clean)) {
            showStatus("Enter a valid backup recovery email address (any Drive-enabled domain).")
            return
        }
        if (clean.isNotBlank() && authManager.normalizeEmail(clean) == authManager.normalizeEmail(configPrefs.value.ownerEmail)) {
            showStatus("Backup Owner Email should be different from your Primary Owner Email.")
            return
        }
        viewModelScope.launch {
            repository.saveBackupOwnerEmail(clean)
            val ownerAcct = suiteAccounts.value.firstOrNull { it.isProtectedOwner }
            if (ownerAcct != null) {
                val updated = ownerAcct.copy(backupOwnerEmail = clean, isProtectedOwner = true)
                repository.saveSuiteAccount(updated)
                if (_authSession.value.accountId == updated.accountId) {
                    val refreshed = authManager.buildSessionFromAccount(
                        updated,
                        _authSession.value.googleDriveConnected,
                        _authSession.value.googleDriveEmail,
                        _authSession.value.googleAccessToken,
                        _authSession.value.authVerifiedViaOAuth
                    )
                    _authSession.value = refreshed
                    repository.saveActiveSessionJson(authManager.serializeSession(refreshed))
                }
                sourceAuditorService.syncSuiteAccountWithGatekeeper(
                    configPrefs.value.gatekeeperWorkerUrl,
                    authManager.serializeSuiteAccountJson(updated),
                    "OWNER_BACKUP_EMAIL_UPDATED"
                )
            }
            showStatus(
                if (clean.isBlank()) "Cleared Backup Owner Recovery Email."
                else "Saved Backup Owner Recovery Email ($clean). Both primary & backup emails restore OWNER."
            )
        }
    }

    fun setRequireVerifiedOAuth(enabled: Boolean) {
        if (!requirePermission(SuitePermissionAction.MANAGE_ACCOUNTS_AND_ROLES, "toggle Public-Launch OAuth mode")) return
        if (configPrefs.value.requireVerifiedOAuthLockedByBuild && !enabled) {
            showStatus("REQUIRE_VERIFIED_OAUTH is locked ON by .env / BuildConfig for public launch.")
            return
        }
        viewModelScope.launch {
            repository.saveRequireVerifiedOAuth(enabled)
            showStatus(
                if (enabled) "Public-Launch Auth Mode ENABLED (REQUIRE_VERIFIED_OAUTH=true): Manual email typing & Owner shortcut disabled."
                else "Local Preview Auth Mode active (REQUIRE_VERIFIED_OAUTH=false)."
            )
        }
    }

    private suspend fun commitAccountSessionAndAlert(
        account: SuiteAccount,
        eventType: String,
        authVerifiedViaOAuth: Boolean = _authSession.value.authVerifiedViaOAuth
    ) {
        val prefs = configPrefs.value
        repository.saveSuiteAccount(account)
        val newSession = authManager.buildSessionFromAccount(
            account = account,
            existingGoogleDriveConnected = _authSession.value.googleDriveConnected,
            existingGoogleDriveEmail = _authSession.value.googleDriveEmail,
            existingGoogleAccessToken = _authSession.value.googleAccessToken,
            authVerifiedViaOAuth = authVerifiedViaOAuth
        )
        _authSession.value = newSession
        _previewRoleOverride.value = null
        _previewOverrideTier.value = null
        repository.saveActiveSessionJson(authManager.serializeSession(newSession))

        sourceAuditorService.syncSuiteAccountWithGatekeeper(
            gatekeeperWorkerUrl = prefs.gatekeeperWorkerUrl,
            accountJson = authManager.serializeSuiteAccountJson(account),
            eventType = eventType
        )

        val (discordAlertStatus, emailAlertStatus) = sourceAuditorService.dispatchOwnerLoginAlerts(
            session = newSession,
            ownerEmail = prefs.ownerEmail.ifBlank { "Configured Owner" },
            discordWebhookUrl = prefs.webhookUrl,
            gatekeeperWorkerUrl = prefs.gatekeeperWorkerUrl,
            eventType = eventType
        )
        val stamp = authManager.nowStamp()
        repository.recordLoginNotification(
            LoginNotificationEntry(
                id = UUID.randomUUID().toString(),
                discordHandle = newSession.discordHandle.ifBlank { newSession.displayName },
                discordUserId = newSession.discordUserId.ifBlank { "email-only" },
                email = newSession.email,
                resolvedTier = "${newSession.suiteRole.name} · ${newSession.resolvedTier.name}",
                eventType = eventType,
                timestampLabel = stamp,
                discordAlertStatus = discordAlertStatus,
                emailAlertStatus = emailAlertStatus,
                isRead = false
            )
        )
    }

    fun signOutDiscord() {
        viewModelScope.launch {
            _authSession.value = UserAuthSession()
            _previewRoleOverride.value = null
            _previewOverrideTier.value = null
            _showOwnerAuditorSheet.value = false
            repository.saveActiveSessionJson("")
            showStatus("Signed out to VIEWER mode. Administrative tools hidden.")
        }
    }

    fun setDeveloperRolePreview(role: SuiteRole?) {
        if (_authSession.value.suiteRole != SuiteRole.ADMINISTRATIVE) return
        _previewRoleOverride.value = role
        _previewOverrideTier.value = null
        showStatus(
            if (role == null) "Developer Role Preview disabled (Live ADMINISTRATIVE mode)."
            else "Developer Role Preview active: viewing as ${role.name}."
        )
    }

    fun setDeveloperPreviewTier(tier: AccessTier?) {
        if (_authSession.value.suiteRole != SuiteRole.ADMINISTRATIVE) return
        _previewOverrideTier.value = tier
        _previewRoleOverride.value = tier?.toSuiteRole()
        showStatus(
            if (tier == null) "Developer Preview disabled (Live ADMINISTRATIVE mode)."
            else "Developer Preview active: viewing as ${tier.name}."
        )
    }

    fun addAdminRoleBinding(identifier: String, identifierType: String, tier: AccessTier, label: String) {
        if (!requirePermission(SuitePermissionAction.MANAGE_ACCOUNTS_AND_ROLES, "edit Admin allowlist")) return
        val clean = identifier.trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            repository.saveAdminRoleBinding(
                AdminRoleBinding(
                    id = UUID.randomUUID().toString(),
                    identifier = clean,
                    identifierType = identifierType,
                    assignedTier = tier,
                    label = label.ifBlank { clean }
                )
            )
            showStatus("Added ${tier.label} binding for $clean.")
        }
    }

    fun deleteAdminRoleBinding(id: String) {
        if (!requirePermission(SuitePermissionAction.MANAGE_ACCOUNTS_AND_ROLES, "remove Admin binding")) return
        viewModelScope.launch {
            repository.deleteAdminRoleBinding(id)
            showStatus("Removed Admin role binding.")
        }
    }

    fun deleteLoginNotification(id: String) {
        if (!requirePermission(SuitePermissionAction.VIEW_AUDIT_LOGS, "manage login alerts")) return
        viewModelScope.launch { repository.deleteLoginNotification(id) }
    }

    fun saveOAuthAndWorkerConfig(
        discordClientId: String,
        googleDriveClientId: String,
        gatekeeperWorkerUrl: String,
        masterGoogleDocId: String
    ) {
        viewModelScope.launch {
            repository.saveOAuthAndWorkerConfig(
                discordClientId = discordClientId,
                googleDriveClientId = googleDriveClientId,
                gatekeeperWorkerUrl = gatekeeperWorkerUrl,
                masterGoogleDocId = masterGoogleDocId
            )
            showStatus("Saved OAuth2 & Gatekeeper configuration locally.")
        }
    }

    // =========================================================================
    // OWNER / ADMIN SOURCE AUDITOR & DIFF FIXER
    // =========================================================================

    fun updateAuditDocText(text: String) {
        if (!requirePermission(SuitePermissionAction.ACCESS_STEALTH_AUDITOR, "edit Auditor snapshot")) return
        _auditDocText.value = text
    }

    fun fetchMasterDocFromDrive(docId: String, accessTokenOverride: String = "") {
        if (!requirePermission(SuitePermissionAction.ACCESS_STEALTH_AUDITOR, "pull Google Drive document")) return
        viewModelScope.launch {
            _isBusy.value = true
            val token = accessTokenOverride.ifBlank { _authSession.value.googleAccessToken }
            val result = sourceAuditorService.fetchGoogleDocContent(docId, token)
            _isBusy.value = false
            result.fold(
                onSuccess = { text ->
                    _auditDocText.value = text
                    showStatus("Loaded Master Google Doc ($docId) via drive.file.")
                },
                onFailure = { showStatus(it.message ?: "Unable to fetch Google Doc.") }
            )
        }
    }

    fun runSourceAudit(docId: String) {
        if (!requirePermission(SuitePermissionAction.ACCESS_STEALTH_AUDITOR, "run Source Audit")) return
        viewModelScope.launch {
            _isBusy.value = true
            val result = sourceAuditorService.runSourceAudit(
                docId = docId.ifBlank { configPrefs.value.masterGoogleDocId.ifBlank { "master-canon-doc" } },
                currentDocText = _auditDocText.value,
                gatekeeperWorkerUrl = configPrefs.value.gatekeeperWorkerUrl
            )
            _isBusy.value = false
            result.fold(
                onSuccess = { report ->
                    _auditReport.value = report
                    showStatus("Audit complete: ${report.findings.size} finding(s) across ${report.reposChecked} GitHub repos.")
                },
                onFailure = { showStatus(it.message ?: "Source audit failed.") }
            )
        }
    }

    fun approveAndWriteAuditToDrive(docId: String, accessTokenOverride: String = "") {
        if (!requirePermission(SuitePermissionAction.ACCESS_STEALTH_AUDITOR, "write to Google Drive")) return
        val report = _auditReport.value ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val token = accessTokenOverride.ifBlank { _authSession.value.googleAccessToken }
            val res = sourceAuditorService.approveAndWriteToGoogleDrive(
                docId = docId.ifBlank { report.docId },
                accessToken = token,
                approvedText = report.proposedDocumentText
            )
            _isBusy.value = false
            res.fold(
                onSuccess = { msg ->
                    _auditDocText.value = report.proposedDocumentText
                    showStatus(msg)
                },
                onFailure = { err ->
                    _auditDocText.value = report.proposedDocumentText
                    showStatus("${err.message} Proposed fix staged in local editor.")
                }
            )
        }
    }

    // =========================================================================
    // STRICTLY SEPARATED IC / OOC NORMAL / OOC RULING-CALL CHAT
    // =========================================================================

    fun postChatMessage(channel: ChatChannelType, body: String) {
        if (!requirePermission(SuitePermissionAction.POST_CHAT, "post chat messages")) return
        val clean = body.trim()
        if (clean.isBlank()) return
        val session = _authSession.value
        val role = effectiveSuiteRole.value
        val sender = session.discordHandle.ifBlank { session.displayName.ifBlank { "Verified Player" } }
        val badge = if (channel == ChatChannelType.OOC_RULING_CALL && role == SuiteRole.ADMINISTRATIVE) {
            "JUDGE · ADMINISTRATIVE"
        } else {
            role.name
        }
        val stamp = SimpleDateFormat("HH:mm", Locale.US).format(Date())
        val msg = RpChatMessage(
            id = UUID.randomUUID().toString(),
            channel = channel,
            senderName = sender,
            senderTier = badge,
            body = clean,
            timestampLabel = stamp
        )
        _chatMessages.update { listOf(msg) + it }
    }

    // --- Hub / Vault / Lore / Discord Standard Mutations ---

    fun togglePinApp(app: AppEntry) {
        if (!requirePermission(SuitePermissionAction.MANAGE_HUB_APPS, "pin or unpin Hub apps")) return
        viewModelScope.launch { repository.togglePinApp(app.id, app.isPinned) }
    }

    fun saveUserApp(app: AppEntry) {
        if (!requirePermission(SuitePermissionAction.MANAGE_HUB_APPS, "register custom Hub apps")) return
        viewModelScope.launch {
            repository.saveUserApp(app)
            showStatus("Saved \"${app.name}\" to local Hub registry.")
        }
    }

    fun deleteUserApp(id: String) {
        if (!requirePermission(SuitePermissionAction.MANAGE_HUB_APPS, "delete custom Hub apps")) return
        viewModelScope.launch {
            repository.deleteUserApp(id)
            showStatus("Removed custom app manifest.")
        }
    }

    fun saveCard(card: CardEntry) {
        if (!requirePermission(SuitePermissionAction.EDIT_VAULT_AND_LORE, "create or edit cards")) return
        viewModelScope.launch {
            repository.saveCard(card)
            showStatus("Saved card \"${card.name}\" (${card.codeString}).")
        }
    }

    fun deleteCard(id: String) {
        if (!requirePermission(SuitePermissionAction.EDIT_VAULT_AND_LORE, "delete cards")) return
        viewModelScope.launch {
            repository.deleteCard(id)
            showStatus("Deleted custom card.")
        }
    }

    fun importFederatedPackUrl(url: String, onDone: (Boolean, String) -> Unit = { _, _ -> }) {
        if (!requirePermission(SuitePermissionAction.EDIT_VAULT_AND_LORE, "import card packs")) {
            onDone(false, "Sign in as Player or Administrative to import card packs.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.importFederatedPackFromUrl(url)
            _isBusy.value = false
            result.fold(
                onSuccess = { imported ->
                    val msg = "Imported \"${imported.pack.name}\" (${imported.cards.size} cards)."
                    showStatus(msg)
                    onDone(true, msg)
                },
                onFailure = { err ->
                    val msg = err.message ?: "Failed to import card pack."
                    showStatus(msg)
                    onDone(false, msg)
                }
            )
        }
    }

    fun importFederatedPackJson(rawJson: String, onDone: (Boolean, String) -> Unit = { _, _ -> }) {
        if (!requirePermission(SuitePermissionAction.EDIT_VAULT_AND_LORE, "import card packs")) {
            onDone(false, "Sign in as Player or Administrative to import card packs.")
            return
        }
        viewModelScope.launch {
            val result = repository.importFederatedPackFromRawJson(rawJson)
            result.fold(
                onSuccess = { imported ->
                    val msg = "Imported \"${imported.pack.name}\" (${imported.cards.size} cards)."
                    showStatus(msg)
                    onDone(true, msg)
                },
                onFailure = { err ->
                    val msg = err.message ?: "Invalid JSON."
                    showStatus(msg)
                    onDone(false, msg)
                }
            )
        }
    }

    fun saveDeck(deck: DeckEntry) {
        if (!requirePermission(SuitePermissionAction.EDIT_VAULT_AND_LORE, "create or edit decks")) return
        viewModelScope.launch {
            repository.saveDeck(deck)
            showStatus("Saved deck \"${deck.name}\" (${deck.cardIds.size} cards).")
        }
    }

    fun deleteDeck(id: String) {
        if (!requirePermission(SuitePermissionAction.EDIT_VAULT_AND_LORE, "delete decks")) return
        viewModelScope.launch {
            repository.deleteDeck(id)
            showStatus("Deleted deck.")
        }
    }

    // =========================================================================
    // AUDIENCE-CLEAN READ-ONLY WORLD BIBLE VIEWER (LOCAL-FILES-FIRST + MANUAL SYNC)
    // =========================================================================

    private suspend fun loadLocalWorldBibleCacheInternal() {
        worldBibleStore.loadLocalSnapshot().fold(
            onSuccess = { snapshot ->
                _worldBibleSnapshot.value = snapshot
                _cachedWikiMediaCount.value = worldBibleStore.countCachedMediaFiles()
            },
            onFailure = { err ->
                Log.w("NexusViewModel", "Local wiki load failed: ${err.message}", err)
                _wikiSyncState.value = WikiSyncState.Error(err.message ?: "Unable to load local canon cache.")
            }
        )
    }

    fun clearWikiSyncState() {
        _wikiSyncState.value = WikiSyncState.Idle
    }

    fun importWikiSingleFile(fileUri: Uri) {
        viewModelScope.launch {
            _wikiSyncState.value = WikiSyncState.Syncing("Importing local canon file...")
            worldBibleStore.importSingleDocumentUri(fileUri).fold(
                onSuccess = { outcome ->
                    _worldBibleSnapshot.value = outcome.snapshot
                    _cachedWikiMediaCount.value = outcome.cachedMediaCount
                    _wikiSyncState.value = WikiSyncState.Success(outcome.summaryMessage)
                    showStatus(outcome.summaryMessage)
                },
                onFailure = { err ->
                    val reason = err.message ?: "Unable to import selected file."
                    _wikiSyncState.value = WikiSyncState.Error(reason)
                    showStatus(reason)
                }
            )
        }
    }

    fun importWikiSafFolder(treeUri: Uri) {
        viewModelScope.launch {
            _wikiSyncState.value = WikiSyncState.Syncing("Scanning LoreWeaver folder & media plates...")
            try {
                getApplication<Application>().contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: SecurityException) {
                Log.w("NexusViewModel", "Persistable SAF read permission not granted; proceeding for current session: ${e.message}")
            }
            preferences.saveWikiSafTreeUri(treeUri.toString())
            worldBibleStore.importSafFolderTree(treeUri).fold(
                onSuccess = { outcome ->
                    _worldBibleSnapshot.value = outcome.snapshot
                    _cachedWikiMediaCount.value = outcome.cachedMediaCount
                    _wikiSyncState.value = WikiSyncState.Success(outcome.summaryMessage)
                    showStatus(outcome.summaryMessage)
                },
                onFailure = { err ->
                    val reason = err.message ?: "Folder import failed."
                    _wikiSyncState.value = WikiSyncState.Error(reason)
                    showStatus(reason)
                }
            )
        }
    }

    fun resyncSavedWikiSafFolder() {
        val savedUriStr = configPrefs.value.wikiSafTreeUri
        if (savedUriStr.isBlank()) {
            _wikiSyncState.value = WikiSyncState.Error("No LoreWeaver folder linked yet. Choose a folder first.")
            return
        }
        importWikiSafFolder(Uri.parse(savedUriStr))
    }

    /**
     * Manual on-demand remote HTTPS sync ONLY — never called automatically on startup or resume.
     */
    fun syncWikiFromRemoteHttpsUrl(rawUrl: String, downloadReferencedMedia: Boolean = true) {
        val cleanUrl = rawUrl.trim()
        if (cleanUrl.isBlank()) {
            _wikiSyncState.value = WikiSyncState.Error("Enter an https:// URL to a world_bible.json or .md file.")
            return
        }
        viewModelScope.launch {
            _wikiSyncState.value = WikiSyncState.Syncing("Fetching canon bundle over HTTPS...")
            preferences.saveWikiRemoteUrl(cleanUrl)
            worldBibleStore.syncFromRemoteHttpsUrl(cleanUrl, downloadReferencedMedia).fold(
                onSuccess = { outcome ->
                    _worldBibleSnapshot.value = outcome.snapshot
                    _cachedWikiMediaCount.value = outcome.cachedMediaCount
                    _wikiSyncState.value = WikiSyncState.Success(outcome.summaryMessage)
                    showStatus(outcome.summaryMessage)
                },
                onFailure = { err ->
                    val reason = err.message ?: "Manual HTTPS sync failed."
                    _wikiSyncState.value = WikiSyncState.Error(reason)
                    showStatus(reason)
                }
            )
        }
    }

    fun resetWikiCacheToBundled() {
        viewModelScope.launch {
            _wikiSyncState.value = WikiSyncState.Syncing("Clearing local wiki cache...")
            worldBibleStore.clearLocalWikiCache().fold(
                onSuccess = { snapshot ->
                    _worldBibleSnapshot.value = snapshot
                    _cachedWikiMediaCount.value = 0
                    val msg = "Cleared local wiki cache and restored bundled local canon."
                    _wikiSyncState.value = WikiSyncState.Success(msg)
                    showStatus(msg)
                },
                onFailure = { err ->
                    val reason = err.message ?: "Unable to reset wiki cache."
                    _wikiSyncState.value = WikiSyncState.Error(reason)
                    showStatus(reason)
                }
            )
        }
    }

    fun resolveWikiMediaFile(plate: WikiMediaPlate): File? {
        return worldBibleStore.resolveLocalMediaFile(plate)
    }

    suspend fun decodeWikiMediaBitmap(plate: WikiMediaPlate, maxDimensionPx: Int = 1024): Bitmap? {
        return worldBibleStore.decodeDownsampledBitmap(plate, maxDimensionPx)
    }

    fun saveRpCharacter(character: RpCharacter) {
        if (!requirePermission(SuitePermissionAction.EDIT_VAULT_AND_LORE, "create or edit RP personas")) return
        viewModelScope.launch {
            repository.saveRpCharacter(character)
            showStatus("Saved Avatar/Memorial dossier \"${character.name}\".")
        }
    }

    fun deleteRpCharacter(id: String) {
        if (!requirePermission(SuitePermissionAction.EDIT_VAULT_AND_LORE, "delete RP personas")) return
        viewModelScope.launch {
            repository.deleteRpCharacter(id)
            showStatus("Deleted RP persona.")
        }
    }

    fun saveDiscordResource(resource: DiscordResource) {
        if (!requirePermission(SuitePermissionAction.SEND_DISCORD_WEBHOOK, "add Discord directory entries")) return
        viewModelScope.launch {
            repository.saveDiscordResource(resource)
            showStatus("Added \"${resource.name}\" to Discord directory.")
        }
    }

    fun deleteDiscordResource(id: String) {
        if (!requirePermission(SuitePermissionAction.SEND_DISCORD_WEBHOOK, "remove Discord directory entries")) return
        viewModelScope.launch {
            repository.deleteDiscordResource(id)
            showStatus("Removed custom Discord entry.")
        }
    }

    fun saveWebhookUrl(url: String) {
        if (!requirePermission(SuitePermissionAction.SEND_DISCORD_WEBHOOK, "configure Discord Webhooks")) return
        viewModelScope.launch {
            repository.saveWebhookUrl(url)
            showStatus(if (url.isBlank()) "Cleared saved webhook URL." else "Saved Discord Webhook locally.")
        }
    }

    fun sendDiscordBroadcast(
        webhookUrlInput: String,
        draft: DiscordBroadcastDraft,
        onComplete: (Boolean, String) -> Unit
    ) {
        if (!requirePermission(SuitePermissionAction.SEND_DISCORD_WEBHOOK, "broadcast to Discord Webhooks")) {
            onComplete(false, "Sign in as Player or Administrative to broadcast to Discord.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.broadcastDiscordRp(
                webhookUrl = webhookUrlInput,
                username = draft.username,
                avatarUrl = draft.avatarUrl,
                title = draft.title,
                description = draft.body,
                footer = draft.footer,
                colorDecimal = draft.accentHex,
                fields = draft.fields
            )
            _isBusy.value = false
            result.fold(
                onSuccess = { msg ->
                    repository.saveWebhookUrl(webhookUrlInput)
                    showStatus(msg)
                    onComplete(true, msg)
                },
                onFailure = { err ->
                    val msg = err.message ?: "Broadcast error."
                    showStatus(msg)
                    onComplete(false, msg)
                }
            )
        }
    }

    // =========================================================================
    // SINGLE UNIFIED TABLETOP ENGINE ACTIONS (ONE STATE STORE)
    // =========================================================================

    fun setTabletopEngineMode(mode: TabletopRuleEngineMode) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "switch Tabletop engine mode")) return
        _tabletopState.update { current ->
            current.copy(
                engineMode = mode,
                eventLog = appendLog(current, "Switched Tabletop track -> ${mode.label}.")
            )
        }
    }

    fun setTurnFlowFlag(flag: StandardTurnFlowFlag) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "change Turn-Flow flag")) return
        _tabletopState.update { current ->
            current.copy(
                activeTurnFlowFlag = flag,
                eventLog = appendLog(current, "Match Turn-Flow Flag set -> ${flag.label} (zero time-travel flags).")
            )
        }
    }

    fun togglePieColor(colorName: String) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "modify 20-Color Pie")) return
        _tabletopState.update { current ->
            val updated = if (colorName in current.selectedPieColors) {
                current.selectedPieColors - colorName
            } else {
                current.selectedPieColors + colorName
            }
            current.copy(selectedPieColors = updated)
        }
    }

    fun clearPieColors() {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "clear 20-Color Pie")) return
        _tabletopState.update { it.copy(selectedPieColors = emptySet()) }
    }

    fun switchBoardLayout(mode: BoardLayoutMode) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "switch board layout")) return
        _tabletopState.update { current ->
            val placedCards = current.zones.mapNotNull { it.cardInstance }
            val newZones = buildZonesForLayout(mode).toMutableList()
            placedCards.forEachIndexed { idx, inst ->
                if (idx < newZones.size) {
                    newZones[idx] = newZones[idx].copy(cardInstance = inst)
                }
            }
            val overflowToHand = if (placedCards.size > newZones.size) {
                placedCards.drop(newZones.size)
            } else emptyList()

            current.copy(
                layoutMode = mode,
                zones = newZones,
                hand = current.hand + overflowToHand,
                inspectingZoneId = null,
                eventLog = appendLog(current, "Switched unified board to ${mode.label}.")
            )
        }
    }

    fun loadDeckIntoTabletop(deck: DeckEntry, navigateToBoard: Boolean = false) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "load decks into Tabletop")) return
        loadDeckInternal(deck, cards.value)
        if (navigateToBoard) _selectedNavIndex.value = 2
        showStatus("Loaded \"${deck.name}\" into Tabletop.")
    }

    fun loadSingleCardIntoHand(card: CardEntry, navigateToBoard: Boolean = true) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "add cards to Tabletop hand")) return
        _tabletopState.update { current ->
            val inst = BoardCardInstance(UUID.randomUUID().toString(), card)
            current.copy(
                hand = current.hand + inst,
                selectedHandInstanceId = inst.instanceId,
                eventLog = appendLog(current, "Added \"${card.name}\" directly to Hand.")
            )
        }
        if (navigateToBoard) _selectedNavIndex.value = 2
    }

    private fun loadDeckInternal(deck: DeckEntry, allCards: List<CardEntry>) {
        val cardMap = allCards.associateBy { it.id }
        val resolved = deck.cardIds.mapNotNull { cardMap[it] }.ifEmpty { allCards.take(8) }
        val shuffled = resolved.shuffled()
        val openingHandCount = minOf(4, shuffled.size)
        val openingHand = shuffled.take(openingHandCount).map {
            BoardCardInstance(UUID.randomUUID().toString(), it)
        }
        val remainingLibrary = shuffled.drop(openingHandCount)
        val defaultLp = if (deck.ruleset.contains("Magic", true)) "20" else "8000"

        _tabletopState.update { current ->
            current.copy(
                activeDeckId = deck.id,
                activeDeckName = deck.name,
                lifePoints = defaultLp,
                resourcePool = "3",
                turnNumber = 1,
                currentPhase = TurnPhase.MAIN,
                activeTurnFlowFlag = StandardTurnFlowFlag.END_TURN,
                library = remainingLibrary,
                hand = openingHand,
                graveyard = emptyList(),
                zones = buildZonesForLayout(current.layoutMode),
                selectedHandInstanceId = null,
                inspectingZoneId = null,
                chainStack = emptyList(),
                eventLog = listOf(
                    TabletopLogEntry(
                        id = UUID.randomUUID().toString(),
                        turn = 1,
                        phase = TurnPhase.MAIN.shortCode,
                        message = "Loaded \"${deck.name}\" (${resolved.size} cards), drew $openingHandCount."
                    )
                )
            )
        }
    }

    fun drawCard() {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "draw cards")) return
        _tabletopState.update { current ->
            if (current.library.isEmpty()) {
                return@update current.copy(eventLog = appendLog(current, "Deck is empty — no cards left to draw."))
            }
            val top = current.library.first()
            val inst = BoardCardInstance(UUID.randomUUID().toString(), top)
            current.copy(
                library = current.library.drop(1),
                hand = current.hand + inst,
                eventLog = appendLog(current, "Drew \"${top.name}\" (${current.library.size - 1} left).")
            )
        }
    }

    fun shuffleLibrary() {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "shuffle deck")) return
        _tabletopState.update { current ->
            current.copy(
                library = current.library.shuffled(),
                eventLog = appendLog(current, "Shuffled deck (${current.library.size} cards).")
            )
        }
    }

    fun selectHandCard(instanceId: String?) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "select hand cards")) return
        _tabletopState.update { current ->
            current.copy(
                selectedHandInstanceId = if (current.selectedHandInstanceId == instanceId) null else instanceId,
                inspectingZoneId = null
            )
        }
    }

    fun onZoneTapped(zoneId: String) {
        if (!canPerform(SuitePermissionAction.MUTATE_TABLETOP)) {
            // VIEWER spectator mode: allow read-only inspection of occupied zones without mutating board state
            _tabletopState.update { current ->
                val zone = current.zones.find { it.zoneId == zoneId }
                current.copy(inspectingZoneId = if (zone?.cardInstance != null) zoneId else null)
            }
            return
        }
        _tabletopState.update { current ->
            val zone = current.zones.find { it.zoneId == zoneId } ?: return@update current
            val selectedId = current.selectedHandInstanceId
            if (selectedId != null && zone.cardInstance == null) {
                val handCard = current.hand.find { it.instanceId == selectedId } ?: return@update current
                current.copy(
                    zones = current.zones.map { if (it.zoneId == zoneId) it.copy(cardInstance = handCard) else it },
                    hand = current.hand.filterNot { it.instanceId == selectedId },
                    selectedHandInstanceId = null,
                    inspectingZoneId = zoneId,
                    eventLog = appendLog(current, "Deployed \"${handCard.card.name}\" to ${zone.label}.")
                )
            } else if (zone.cardInstance != null) {
                if (current.inspectingZoneId == zoneId) {
                    val toggled = if (zone.cardInstance.orientation == CardOrientation.ATTACK_UNTAPPED) {
                        CardOrientation.DEFENSE_TAPPED
                    } else CardOrientation.ATTACK_UNTAPPED
                    current.copy(
                        zones = current.zones.map {
                            if (it.zoneId == zoneId) it.copy(cardInstance = zone.cardInstance.copy(orientation = toggled)) else it
                        },
                        eventLog = appendLog(current, "Rotated \"${zone.cardInstance.card.name}\" -> ${toggled.label}.")
                    )
                } else {
                    current.copy(inspectingZoneId = zoneId, selectedHandInstanceId = null)
                }
            } else {
                current.copy(inspectingZoneId = null)
            }
        }
    }

    fun quickDeploySelectedHandCard() {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "deploy cards")) return
        _tabletopState.update { current ->
            val selectedId = current.selectedHandInstanceId ?: return@update current
            val openZone = current.zones.firstOrNull { it.cardInstance == null }
                ?: return@update current.copy(eventLog = appendLog(current, "No open zones available."))
            val handCard = current.hand.find { it.instanceId == selectedId } ?: return@update current
            current.copy(
                zones = current.zones.map { if (it.zoneId == openZone.zoneId) it.copy(cardInstance = handCard) else it },
                hand = current.hand.filterNot { it.instanceId == selectedId },
                selectedHandInstanceId = null,
                inspectingZoneId = openZone.zoneId,
                eventLog = appendLog(current, "Quick-deployed \"${handCard.card.name}\" to ${openZone.label}.")
            )
        }
    }

    fun toggleZoneCardOrientation(zoneId: String) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "rotate cards")) return
        _tabletopState.update { current ->
            val zone = current.zones.find { it.zoneId == zoneId } ?: return@update current
            val inst = zone.cardInstance ?: return@update current
            val next = if (inst.orientation == CardOrientation.ATTACK_UNTAPPED) {
                CardOrientation.DEFENSE_TAPPED
            } else CardOrientation.ATTACK_UNTAPPED
            current.copy(
                zones = current.zones.map {
                    if (it.zoneId == zoneId) it.copy(cardInstance = inst.copy(orientation = next)) else it
                },
                eventLog = appendLog(current, "Set \"${inst.card.name}\" to ${next.label}.")
            )
        }
    }

    fun adjustZoneCardCounters(zoneId: String, delta: Int) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "adjust counters")) return
        _tabletopState.update { current ->
            val zone = current.zones.find { it.zoneId == zoneId } ?: return@update current
            val inst = zone.cardInstance ?: return@update current
            val updatedCount = (inst.counters + delta).coerceAtLeast(0)
            current.copy(
                zones = current.zones.map {
                    if (it.zoneId == zoneId) it.copy(cardInstance = inst.copy(counters = updatedCount)) else it
                },
                eventLog = appendLog(current, "\"${inst.card.name}\" counters -> $updatedCount.")
            )
        }
    }

    fun returnZoneCardToHand(zoneId: String) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "return cards to hand")) return
        _tabletopState.update { current ->
            val zone = current.zones.find { it.zoneId == zoneId } ?: return@update current
            val inst = zone.cardInstance ?: return@update current
            current.copy(
                zones = current.zones.map { if (it.zoneId == zoneId) it.copy(cardInstance = null) else it },
                hand = current.hand + inst.copy(orientation = CardOrientation.ATTACK_UNTAPPED, counters = 0),
                inspectingZoneId = null,
                eventLog = appendLog(current, "Returned \"${inst.card.name}\" to Hand.")
            )
        }
    }

    fun sendZoneCardToGraveyard(zoneId: String) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "send cards to graveyard")) return
        _tabletopState.update { current ->
            val zone = current.zones.find { it.zoneId == zoneId } ?: return@update current
            val inst = zone.cardInstance ?: return@update current
            current.copy(
                zones = current.zones.map { if (it.zoneId == zoneId) it.copy(cardInstance = null) else it },
                graveyard = listOf(inst.card) + current.graveyard,
                inspectingZoneId = null,
                eventLog = appendLog(current, "Sent \"${inst.card.name}\" to Graveyard/Exile.")
            )
        }
    }

    fun adjustLifePoints(delta: String) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "adjust Life Points")) return
        _tabletopState.update { current ->
            val updated = BigIntMath.add(current.lifePoints, delta)
            current.copy(
                lifePoints = updated,
                eventLog = appendLog(current, "LP adjusted by $delta -> ${BigIntMath.formatWithCommas(updated)}.")
            )
        }
    }

    fun multiplyLifePoints(factor: String) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "multiply Life Points")) return
        _tabletopState.update { current ->
            val updated = BigIntMath.multiply(current.lifePoints, factor)
            current.copy(
                lifePoints = updated,
                eventLog = appendLog(current, "LP multiplied by x$factor -> ${BigIntMath.formatWithCommas(updated)}.")
            )
        }
    }

    fun setLifePointsExact(exactRaw: String) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "set Life Points")) return
        if (!BigIntMath.isValidBigInt(exactRaw)) {
            showStatus("Enter a valid integer (any number of digits).")
            return
        }
        val normalized = BigIntMath.parseOrZero(exactRaw).toString()
        _tabletopState.update { current ->
            current.copy(
                lifePoints = normalized,
                eventLog = appendLog(current, "LP set to ${BigIntMath.formatWithCommas(normalized)}.")
            )
        }
    }

    fun adjustResourcePool(delta: String) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "adjust Resource Pool")) return
        _tabletopState.update { current ->
            val added = BigIntMath.add(current.resourcePool, delta)
            val clamped = if (BigIntMath.parseOrZero(added).signum() < 0) "0" else added
            current.copy(
                resourcePool = clamped,
                eventLog = appendLog(current, "Resource pool -> ${BigIntMath.formatWithCommas(clamped)}.")
            )
        }
    }

    fun setResourcePoolExact(exactRaw: String) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "set Resource Pool")) return
        if (!BigIntMath.isValidBigInt(exactRaw)) return
        val normalized = BigIntMath.parseOrZero(exactRaw).toString()
        _tabletopState.update { current ->
            current.copy(
                resourcePool = normalized,
                eventLog = appendLog(current, "Resource pool set to ${BigIntMath.formatWithCommas(normalized)}.")
            )
        }
    }

    fun selectPhase(phase: TurnPhase) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "change Turn Phase")) return
        _tabletopState.update { current ->
            current.copy(
                currentPhase = phase,
                eventLog = appendLog(current, "Entered ${phase.label} Phase.")
            )
        }
    }

    fun advancePhase() {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "advance Turn Phase")) return
        _tabletopState.update { current ->
            val phases = TurnPhase.entries
            val nextIdx = (phases.indexOf(current.currentPhase) + 1) % phases.size
            val nextTurn = if (nextIdx == 0) current.turnNumber + 1 else current.turnNumber
            val nextPhase = phases[nextIdx]
            current.copy(
                turnNumber = nextTurn,
                currentPhase = nextPhase,
                eventLog = appendLog(
                    current.copy(turnNumber = nextTurn, currentPhase = nextPhase),
                    if (nextIdx == 0) {
                        "Turn $nextTurn started (${current.activeTurnFlowFlag.label}) — Draw Phase."
                    } else "Entered ${nextPhase.label} Phase."
                )
            )
        }
    }

    fun pushChainLink(title: String, detail: String, sourceCardId: String? = null) {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "push Chain/Stack links")) return
        if (title.isBlank()) return
        _tabletopState.update { current ->
            val linkNum = current.chainStack.size + 1
            val item = ChainStackItem(UUID.randomUUID().toString(), linkNum, title.trim(), detail.trim(), sourceCardId)
            current.copy(
                chainStack = current.chainStack + item,
                eventLog = appendLog(current, "Chain/Stack Link $linkNum added: \"${item.title}\".")
            )
        }
    }

    fun resolveTopChainLink() {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "resolve Chain/Stack links")) return
        _tabletopState.update { current ->
            val top = current.chainStack.lastOrNull() ?: return@update current
            current.copy(
                chainStack = current.chainStack.dropLast(1),
                eventLog = appendLog(current, "Resolved Link ${top.linkNumber}: \"${top.title}\" (LIFO).")
            )
        }
    }

    fun clearChainStack() {
        if (!requirePermission(SuitePermissionAction.MUTATE_TABLETOP, "clear Chain/Stack")) return
        _tabletopState.update { current ->
            if (current.chainStack.isEmpty()) return@update current
            current.copy(chainStack = emptyList(), eventLog = appendLog(current, "Cleared Chain/Stack."))
        }
    }

    fun toggleEventLogExpanded() {
        _tabletopState.update { it.copy(isEventLogExpanded = !it.isEventLogExpanded) }
    }

    private fun appendLog(state: TabletopState, message: String): List<TabletopLogEntry> {
        val entry = TabletopLogEntry(UUID.randomUUID().toString(), state.turnNumber, state.currentPhase.shortCode, message)
        return (listOf(entry) + state.eventLog).take(60)
    }

    private fun buildZonesForLayout(mode: BoardLayoutMode): List<BoardZone> {
        return when (mode) {
            BoardLayoutMode.YUGIOH_5_ZONE -> listOf(
                BoardZone("ygo-m1", "M1", "FRONT"),
                BoardZone("ygo-m2", "M2", "FRONT"),
                BoardZone("ygo-m3", "M3", "FRONT"),
                BoardZone("ygo-m4", "M4", "FRONT"),
                BoardZone("ygo-m5", "M5", "FRONT"),
                BoardZone("ygo-s1", "S/T 1", "BACK"),
                BoardZone("ygo-s2", "S/T 2", "BACK"),
                BoardZone("ygo-s3", "S/T 3", "BACK"),
                BoardZone("ygo-s4", "S/T 4", "BACK"),
                BoardZone("ygo-s5", "S/T 5", "BACK"),
                BoardZone("ygo-field", "Field", "SPECIAL"),
                BoardZone("ygo-emz", "Extra", "SPECIAL")
            )
            BoardLayoutMode.SPEED_DUEL_3_ZONE -> listOf(
                BoardZone("spd-m1", "M1", "FRONT"),
                BoardZone("spd-m2", "M2", "FRONT"),
                BoardZone("spd-m3", "M3", "FRONT"),
                BoardZone("spd-s1", "S/T 1", "BACK"),
                BoardZone("spd-s2", "S/T 2", "BACK"),
                BoardZone("spd-s3", "S/T 3", "BACK"),
                BoardZone("spd-skill", "Skill / Field", "SPECIAL")
            )
            BoardLayoutMode.MTG_BATTLEFIELD -> listOf(
                BoardZone("mtg-c1", "Creature 1", "FRONT"),
                BoardZone("mtg-c2", "Creature 2", "FRONT"),
                BoardZone("mtg-c3", "Creature 3", "FRONT"),
                BoardZone("mtg-pw", "Planeswalker", "FRONT"),
                BoardZone("mtg-l1", "Land 1", "BACK"),
                BoardZone("mtg-l2", "Land 2", "BACK"),
                BoardZone("mtg-l3", "Land 3", "BACK"),
                BoardZone("mtg-art", "Artifact/Ench", "BACK"),
                BoardZone("mtg-cmd", "Command", "SPECIAL")
            )
            BoardLayoutMode.HYBRID_6_LANE -> listOf(
                BoardZone("hyb-l1", "Lane 1", "FRONT"),
                BoardZone("hyb-l2", "Lane 2", "FRONT"),
                BoardZone("hyb-l3", "Lane 3", "FRONT"),
                BoardZone("hyb-l4", "Lane 4", "BACK"),
                BoardZone("hyb-l5", "Lane 5", "BACK"),
                BoardZone("hyb-l6", "Lane 6", "BACK"),
                BoardZone("hyb-omni", "Omni-Nexus", "SPECIAL")
            )
        }
    }

    companion object {
        fun resolveDeepLinkTabIndex(tabParam: String?): Int? {
            return when (tabParam?.trim()?.lowercase()) {
                "apps", "hub" -> 0
                "cards", "vault" -> 1
                "tabletop", "board" -> 2
                "wiki", "lore" -> 3
                "rp", "discord" -> 4
                else -> null
            }
        }
    }
}
