package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.DiscordLockAuthManager
import com.example.data.model.AccessTier
import com.example.data.model.AdminRoleBinding
import com.example.data.model.AppEntry
import com.example.data.model.NEXUS_20_COLOR_PIE
import com.example.data.model.StandardTurnFlowFlag
import com.example.data.model.TabletopState
import com.example.data.model.UserAuthSession
import com.example.data.network.GitHubStoreService
import com.example.data.network.NexusNetworkClient
import com.example.data.router.AppLaunchRouter
import com.example.data.util.BigIntMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app name from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Nexus Master Hub", appName)
    }

    @Test
    fun `bigInt math handles 21+ digit numbers without overflow`() {
        val max21 = "999999999999999999999"
        assertEquals("1000000000000000000000", BigIntMath.add(max21, "1"))
        assertEquals("999,999,999,999,999,999,999", BigIntMath.formatWithCommas(max21))
    }

    @Test
    fun `network client validates discord webhooks and rejects unsafe urls`() {
        val client = NexusNetworkClient()
        assertTrue(client.validateDiscordWebhookUrl("https://discord.com/api/webhooks/123/abc").isSuccess)
        assertTrue(client.validateDiscordWebhookUrl("https://evil.example.com/api/webhooks/123/abc").isFailure)
        assertTrue(client.validateSafeExternalHttpsUrl("http://localhost:8080/pack.json").isFailure)
    }

    @Test
    fun `stealth admin auditor is completely stripped for unauthorized tiers and visible to owner and admins`() {
        val authManager = DiscordLockAuthManager()
        val publicApp = AppEntry(
            id = "mpv-card-maker",
            name = "MPV TCG Card Maker",
            subtitle = "TCG Tool",
            description = "Public tool",
            type = "TCG_TOOL",
            platforms = listOf("Android", "Web"),
            externalUrl = "https://github.com/Summer-Warrior/MPV-TCG-Card-Making-Software-Updated"
        )
        val stealthAuditor = AppEntry(
            id = "mpv-notebook-source-auditor",
            name = "MPV Notebook Source Auditor",
            subtitle = "Admin Auditor",
            description = "Stealth admin auditor",
            type = "ADMIN_AUDITOR",
            platforms = listOf("Android", "Web"),
            deepLinkScheme = "nexus-source-auditor://open",
            externalUrl = "https://github.com/Summer-Warrior/MPV-Notebook-Source-Auditor",
            accessTier = "ADMIN_TIER",
            hiddenFromUnauthorized = true,
            allowedTiers = listOf(
                "OWNER",
                "CANON_ARCHITECT_ADMIN",
                "LORE_REVIEWER_ADMIN",
                "REPO_TECH_ADMIN"
            )
        )
        val apps = listOf(publicApp, stealthAuditor)

        val publicVisible = authManager.filterVisibleApps(apps, AccessTier.PUBLIC)
        assertEquals(listOf("mpv-card-maker"), publicVisible.map { it.id })

        val signedInVisible = authManager.filterVisibleApps(apps, AccessTier.DISCORD_SIGNED_IN)
        assertFalse(signedInVisible.any { it.id == "mpv-notebook-source-auditor" })

        val guildVisible = authManager.filterVisibleApps(apps, AccessTier.GUILD_ROLE)
        assertFalse(guildVisible.any { it.id == "mpv-notebook-source-auditor" })

        for (authorizedTier in listOf(
            AccessTier.OWNER,
            AccessTier.CANON_ARCHITECT_ADMIN,
            AccessTier.LORE_REVIEWER_ADMIN,
            AccessTier.REPO_TECH_ADMIN
        )) {
            val visible = authManager.filterVisibleApps(apps, authorizedTier)
            assertTrue(
                "Expected stealth auditor to be visible for $authorizedTier",
                visible.any { it.id == "mpv-notebook-source-auditor" }
            )
        }
    }

    @Test
    fun `owner email and non-gmail admin email resolve to expected tiers`() {
        val authManager = DiscordLockAuthManager()
        val allowlist = listOf(
            AdminRoleBinding(
                id = "admin-1",
                identifier = "reviewer@nexusguild.org",
                identifierType = "EMAIL",
                assignedTier = AccessTier.LORE_REVIEWER_ADMIN,
                label = "Lore Reviewer"
            )
        )

        val ownerTier = authManager.resolveTierForIdentity(
            discordUserId = "1001",
            email = "dimitriwhisenhunt@gmail.com",
            ownerEmail = "DimitriWhisenhunt@gmail.com",
            bindings = allowlist
        )
        assertEquals(AccessTier.OWNER, ownerTier)

        val nonGmailAdminTier = authManager.resolveTierForIdentity(
            discordUserId = "2002",
            email = "reviewer@nexusguild.org",
            ownerEmail = "DimitriWhisenhunt@gmail.com",
            bindings = allowlist
        )
        assertEquals(AccessTier.LORE_REVIEWER_ADMIN, nonGmailAdminTier)

        val standardUserTier = authManager.resolveTierForIdentity(
            discordUserId = "3003",
            email = "duelist@proton.me",
            ownerEmail = "DimitriWhisenhunt@gmail.com",
            bindings = allowlist
        )
        assertEquals(AccessTier.DISCORD_SIGNED_IN, standardUserTier)
    }

    @Test
    fun `auditor session handoff includes verified discord session and any-email drive notebook flags`() {
        val router = AppLaunchRouter(GitHubStoreService())
        val session = UserAuthSession(
            isSignedIn = true,
            discordUserId = "987654321",
            discordHandle = "CanonArchitect",
            email = "architect@customdomain.org",
            resolvedTier = AccessTier.CANON_ARCHITECT_ADMIN,
            sessionNonce = "state-xyz-123",
            issuedAtEpochMs = 1763850000000L
        )
        val handoffUri = router.appendAuditorSessionHandoff(
            baseUri = "nexus-source-auditor://open",
            session = session
        )
        assertTrue(handoffUri.contains("role_tier=CANON_ARCHITECT_ADMIN"))
        assertTrue(handoffUri.contains("verified_email=architect%40customdomain.org"))
        assertTrue(handoffUri.contains("drive_any_email=true"))
        assertTrue(handoffUri.contains("notebook_access=direct"))
        assertTrue(handoffUri.contains("discord_id=987654321"))
        assertTrue(handoffUri.contains("session_nonce=state-xyz-123"))
    }

    @Test
    fun `tabletop 20-color pie starts with zero defaults and only standard turn-flow flags exist`() {
        val state = TabletopState()
        assertEquals(0, state.selectedPieColors.size)
        assertEquals(20, NEXUS_20_COLOR_PIE.size)
        assertEquals(
            listOf("End Turn", "Extra Turn"),
            StandardTurnFlowFlag.entries.map { it.label }
        )
    }

    @Test
    fun `deep link tab query routes cleanly to hub cards tabletop wiki and rp tabs`() {
        assertEquals(0, com.example.ui.NexusViewModel.resolveDeepLinkTabIndex("apps"))
        assertEquals(1, com.example.ui.NexusViewModel.resolveDeepLinkTabIndex("cards"))
        assertEquals(2, com.example.ui.NexusViewModel.resolveDeepLinkTabIndex("tabletop"))
        assertEquals(3, com.example.ui.NexusViewModel.resolveDeepLinkTabIndex("wiki"))
        assertEquals(4, com.example.ui.NexusViewModel.resolveDeepLinkTabIndex("rp"))
        assertEquals(null, com.example.ui.NexusViewModel.resolveDeepLinkTabIndex(null))
        assertEquals(null, com.example.ui.NexusViewModel.resolveDeepLinkTabIndex("unknown"))
    }

    @Test
    fun `apps registry includes all real MPV ecosystem apps with expected repos and schemes`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rawJson = context.assets.open("registry/apps.json").bufferedReader().use { it.readText() }
        val arr = org.json.JSONArray(rawJson)
        val byName = (0 until arr.length()).associate { idx ->
            val obj = arr.getJSONObject(idx)
            obj.getString("name") to obj
        }

        assertEquals("Test-engine", byName["PokéFusion Studio"]?.getString("repoName"))
        assertEquals("MPV-ROM-Maker", byName["MPV Omni-Cartridge Runtime"]?.getString("repoName"))
        assertEquals("nexus-omni-cartridge://open", byName["MPV Omni-Cartridge Runtime"]?.getString("deepLinkScheme"))
        assertEquals("MPV-Non-RP-store", byName["MPV Omni-Store"]?.getString("repoName"))
        assertEquals("nexus-omni-store://open", byName["MPV Omni-Store"]?.getString("deepLinkScheme"))
        assertEquals("Asset-Holding-Software", byName["PixelForge Asset Vault"]?.getString("repoName"))
        assertEquals("Lore-Keeping-app", byName["LoreWeaver Admin Wiki"]?.getString("repoName"))
        assertEquals("MPV-Animation-Making-Software", byName["ChronoStage AI"]?.getString("repoName"))
    }

    @Test
    fun `email login resolves same account across multiple linked discords and lost-access recovery preserves role`() {
        val auth = DiscordLockAuthManager()
        val initial = auth.resolveOrCreateAccountByEmail(
            email = "duelist@customdomain.org",
            displayName = "Aria",
            existingAccounts = emptyList(),
            ownerEmail = "DimitriWhisenhunt@gmail.com",
            bindings = emptyList(),
            defaultNewRole = com.example.data.model.SuiteRole.PLAYER
        )
        val withMain = auth.linkDiscordToAccount(
            account = initial,
            discordUserId = "111000111",
            discordHandle = "AriaMain#0001",
            label = "Main",
            makePrimary = true
        )
        val withBackup = auth.linkDiscordToAccount(
            account = withMain,
            discordUserId = "222000222",
            discordHandle = "AriaBackup#0002",
            label = "Backup",
            makePrimary = false
        )
        assertEquals(2, withBackup.linkedDiscords.size)

        // Email login (case-insensitive) resolves the exact same accountId and preserves role + both Discords
        val restoredByEmail = auth.resolveOrCreateAccountByEmail(
            email = "DUELIST@CustomDomain.org",
            displayName = "",
            existingAccounts = listOf(withBackup),
            ownerEmail = "DimitriWhisenhunt@gmail.com",
            bindings = emptyList()
        )
        assertEquals(withBackup.accountId, restoredByEmail.accountId)
        assertEquals(com.example.data.model.SuiteRole.PLAYER, restoredByEmail.role)
        assertEquals(2, restoredByEmail.linkedDiscords.size)

        // Mark lost access on Main Discord and link replacement Discord
        val recovered = auth.markLostAccessAndLinkNewDiscord(
            account = restoredByEmail,
            lostDiscordId = "111000111",
            newDiscordId = "333000333",
            newDiscordHandle = "AriaRecovered#0003",
            newLabel = "Recovered Main"
        )
        assertEquals(withBackup.accountId, recovered.accountId)
        assertEquals(com.example.data.model.SuiteRole.PLAYER, recovered.role)
        assertEquals("333000333", recovered.activePrimaryDiscord()?.discordUserId)

        // Old LOST_ACCESS Discord is blocked from login while new replacement Discord restores the account
        val blockedRes = auth.resolveDiscordLogin("111000111", listOf(recovered))
        assertTrue(blockedRes is com.example.data.auth.DiscordLoginResolution.BlockedConnection)

        val matchedRes = auth.resolveDiscordLogin("333000333", listOf(recovered))
        assertTrue(matchedRes is com.example.data.auth.DiscordLoginResolution.MatchedAccount)
        assertEquals(
            recovered.accountId,
            (matchedRes as com.example.data.auth.DiscordLoginResolution.MatchedAccount).account.accountId
        )
    }

    @Test
    fun `viewer player and administrative role guards allow and block the right actions`() {
        val auth = DiscordLockAuthManager()

        // VIEWER: browse only; blocked from mutations, chat, webhooks, admin actions
        assertTrue(auth.isActionAllowed(com.example.data.model.SuiteRole.VIEWER, com.example.data.model.SuitePermissionAction.BROWSE_PUBLIC))
        assertFalse(auth.isActionAllowed(com.example.data.model.SuiteRole.VIEWER, com.example.data.model.SuitePermissionAction.MUTATE_TABLETOP))
        assertFalse(auth.isActionAllowed(com.example.data.model.SuiteRole.VIEWER, com.example.data.model.SuitePermissionAction.EDIT_VAULT_AND_LORE))
        assertFalse(auth.isActionAllowed(com.example.data.model.SuiteRole.VIEWER, com.example.data.model.SuitePermissionAction.POST_CHAT))
        assertFalse(auth.isActionAllowed(com.example.data.model.SuiteRole.VIEWER, com.example.data.model.SuitePermissionAction.SEND_DISCORD_WEBHOOK))
        assertFalse(auth.isActionAllowed(com.example.data.model.SuiteRole.VIEWER, com.example.data.model.SuitePermissionAction.MANAGE_HUB_APPS))
        assertFalse(auth.isActionAllowed(com.example.data.model.SuiteRole.VIEWER, com.example.data.model.SuitePermissionAction.ACCESS_STEALTH_AUDITOR))

        // PLAYER: gameplay, vault/lore editing, chat, webhooks, own Discords; blocked from admin/owner tools
        assertTrue(auth.isActionAllowed(com.example.data.model.SuiteRole.PLAYER, com.example.data.model.SuitePermissionAction.MUTATE_TABLETOP))
        assertTrue(auth.isActionAllowed(com.example.data.model.SuiteRole.PLAYER, com.example.data.model.SuitePermissionAction.EDIT_VAULT_AND_LORE))
        assertTrue(auth.isActionAllowed(com.example.data.model.SuiteRole.PLAYER, com.example.data.model.SuitePermissionAction.POST_CHAT))
        assertTrue(auth.isActionAllowed(com.example.data.model.SuiteRole.PLAYER, com.example.data.model.SuitePermissionAction.SEND_DISCORD_WEBHOOK))
        assertTrue(auth.isActionAllowed(com.example.data.model.SuiteRole.PLAYER, com.example.data.model.SuitePermissionAction.MANAGE_OWN_DISCORDS))
        assertFalse(auth.isActionAllowed(com.example.data.model.SuiteRole.PLAYER, com.example.data.model.SuitePermissionAction.MANAGE_HUB_APPS))
        assertFalse(auth.isActionAllowed(com.example.data.model.SuiteRole.PLAYER, com.example.data.model.SuitePermissionAction.MANAGE_ACCOUNTS_AND_ROLES))
        assertFalse(auth.isActionAllowed(com.example.data.model.SuiteRole.PLAYER, com.example.data.model.SuitePermissionAction.VIEW_AUDIT_LOGS))
        assertFalse(auth.isActionAllowed(com.example.data.model.SuiteRole.PLAYER, com.example.data.model.SuitePermissionAction.ACCESS_STEALTH_AUDITOR))

        // ADMINISTRATIVE: all actions allowed
        for (action in com.example.data.model.SuitePermissionAction.entries) {
            assertTrue("Expected ADMINISTRATIVE to allow $action", auth.isActionAllowed(com.example.data.model.SuiteRole.ADMINISTRATIVE, action))
        }
    }

    @Test
    fun `stealth hiding strips notebook source auditor for viewer and player roles and shows for administrative`() {
        val auth = DiscordLockAuthManager()
        val publicApp = AppEntry(
            id = "mpv-tcg-card-maker",
            name = "MPV TCG Card Maker",
            subtitle = "TCG Tool",
            description = "Public",
            type = "TCG_TOOL",
            platforms = listOf("Android", "Web"),
            externalUrl = "https://github.com/Summer-Warrior/MPV-TCG-Card-Making-Software-Updated"
        )
        val stealthAuditor = AppEntry(
            id = "mpv-notebook-source-auditor",
            name = "MPV Notebook Source Auditor",
            subtitle = "Admin Auditor",
            description = "Stealth",
            type = "ADMIN_AUDITOR",
            platforms = listOf("Android", "Web"),
            externalUrl = "https://github.com/Summer-Warrior/MPV-Notebook-Source-Auditor",
            accessTier = "ADMIN_TIER",
            hiddenFromUnauthorized = true,
            allowedTiers = listOf("OWNER", "CANON_ARCHITECT_ADMIN", "LORE_REVIEWER_ADMIN", "REPO_TECH_ADMIN")
        )
        val all = listOf(publicApp, stealthAuditor)

        assertFalse(auth.filterVisibleApps(all, com.example.data.model.SuiteRole.VIEWER, AccessTier.PUBLIC).any { it.id == "mpv-notebook-source-auditor" })
        assertFalse(auth.filterVisibleApps(all, com.example.data.model.SuiteRole.PLAYER, AccessTier.GUILD_ROLE).any { it.id == "mpv-notebook-source-auditor" })
        assertTrue(auth.filterVisibleApps(all, com.example.data.model.SuiteRole.ADMINISTRATIVE, AccessTier.OWNER).any { it.id == "mpv-notebook-source-auditor" })
        assertTrue(auth.filterVisibleApps(all, com.example.data.model.SuiteRole.ADMINISTRATIVE, AccessTier.CANON_ARCHITECT_ADMIN).any { it.id == "mpv-notebook-source-auditor" })
    }

    @Test
    fun `cross-suite handoff uri includes account_id email suite_role and active plus linked discord identifiers`() {
        val router = AppLaunchRouter(GitHubStoreService())
        val session = UserAuthSession(
            isSignedIn = true,
            accountId = "mpv-1234abcd",
            displayName = "Kael Voss",
            discordUserId = "555000111",
            discordHandle = "KaelMain#0001",
            email = "kael@astralcitadel.org",
            suiteRole = com.example.data.model.SuiteRole.PLAYER,
            resolvedTier = AccessTier.GUILD_ROLE,
            linkedDiscords = listOf(
                com.example.data.model.LinkedDiscordConnection("555000111", "KaelMain#0001", "Main", com.example.data.model.DiscordConnectionStatus.ACTIVE, true),
                com.example.data.model.LinkedDiscordConnection("555000222", "KaelBackup#0002", "Backup", com.example.data.model.DiscordConnectionStatus.ACTIVE, false),
                com.example.data.model.LinkedDiscordConnection("555000999", "KaelOld#0009", "Old", com.example.data.model.DiscordConnectionStatus.LOST_ACCESS, false)
            ),
            sessionNonce = "nonce-suite-42"
        )
        val handoff = router.appendSuiteAccountHandoff(
            baseUri = "nexus-omni-cartridge://open",
            session = session,
            includeAuditorExtras = false
        )
        assertTrue(handoff.contains("handoff_schema=mpv_suite_account_v1"))
        assertTrue(handoff.contains("account_id=mpv-1234abcd"))
        assertTrue(handoff.contains("email=kael%40astralcitadel.org"))
        assertTrue(handoff.contains("suite_role=PLAYER"))
        assertTrue(handoff.contains("active_discord_id=555000111"))
        assertTrue(handoff.contains("active_discord_handle=KaelMain%230001"))
        assertTrue(handoff.contains("linked_discord_ids=555000111%2C555000222"))
        assertFalse(handoff.contains("555000999"))
    }

    @Test
    fun `protected owner account cannot be demoted deleted or revoked by admins or self`() {
        val auth = DiscordLockAuthManager()
        val owner = auth.createSeedOwnerAccount(
            ownerEmail = "owner@astralcitadel.org",
            backupOwnerEmail = "backup-owner@recovery.org"
        )
        assertTrue(owner.isProtectedOwner)
        assertEquals(com.example.data.model.SuiteRole.ADMINISTRATIVE, owner.role)
        assertEquals(AccessTier.OWNER, owner.adminSubTier)

        // Cannot demote Owner to VIEWER or PLAYER (whether by another Admin or self)
        assertTrue(auth.canModifyAccountRole(owner, com.example.data.model.SuiteRole.VIEWER, owner.primaryEmail, owner.backupOwnerEmail).isFailure)
        assertTrue(auth.canModifyAccountRole(owner, com.example.data.model.SuiteRole.PLAYER, owner.primaryEmail, owner.backupOwnerEmail).isFailure)

        // Cannot delete Owner account from inside UI
        assertTrue(auth.canDeleteAccount(owner, owner.primaryEmail, owner.backupOwnerEmail).isFailure)

        // Another Admin cannot revoke the Protected Owner's Discord links
        assertTrue(auth.canRevokeAccountOrDiscord(owner, actorIsProtectedOwner = false, owner.primaryEmail, owner.backupOwnerEmail).isFailure)
    }

    @Test
    fun `backup owner recovery email restores protected owner account with all linked discords intact`() {
        val auth = DiscordLockAuthManager()
        val seededOwner = auth.linkDiscordToAccount(
            account = auth.createSeedOwnerAccount(
                ownerEmail = "primary-owner@astralcitadel.org",
                backupOwnerEmail = "backup-owner@recovery.org"
            ),
            discordUserId = "900111222",
            discordHandle = "Founder#0001",
            label = "Main",
            makePrimary = true
        )

        val restoredViaBackup = auth.resolveOrCreateAccountByEmail(
            email = "BACKUP-OWNER@recovery.org",
            displayName = "",
            existingAccounts = listOf(seededOwner),
            ownerEmail = "primary-owner@astralcitadel.org",
            backupOwnerEmail = "backup-owner@recovery.org",
            bindings = emptyList()
        )
        assertEquals(seededOwner.accountId, restoredViaBackup.accountId)
        assertTrue(restoredViaBackup.isProtectedOwner)
        assertEquals(com.example.data.model.SuiteRole.ADMINISTRATIVE, restoredViaBackup.role)
        assertEquals(AccessTier.OWNER, restoredViaBackup.adminSubTier)
        assertEquals("900111222", restoredViaBackup.activePrimaryDiscord()?.discordUserId)
    }

    @Test
    fun `developer preview switcher tests viewer and player roles without mutating stored owner role`() {
        val auth = DiscordLockAuthManager()
        val owner = auth.createSeedOwnerAccount("owner@astralcitadel.org")
        val session = auth.buildSessionFromAccount(owner)

        assertEquals(com.example.data.model.SuiteRole.VIEWER, auth.effectiveSuiteRole(session, com.example.data.model.SuiteRole.VIEWER))
        assertEquals(com.example.data.model.SuiteRole.PLAYER, auth.effectiveSuiteRole(session, com.example.data.model.SuiteRole.PLAYER))
        assertEquals(com.example.data.model.SuiteRole.ADMINISTRATIVE, auth.effectiveSuiteRole(session, null))

        // Stored Owner session & account remain strictly untouched
        assertTrue(session.isProtectedOwner)
        assertEquals(com.example.data.model.SuiteRole.ADMINISTRATIVE, session.suiteRole)
        assertEquals(com.example.data.model.SuiteRole.ADMINISTRATIVE, owner.role)
    }

    @Test
    fun `require verified oauth blocks unverified manual login and allows verified oauth sessions`() {
        val auth = DiscordLockAuthManager()
        // Local preview mode (REQUIRE_VERIFIED_OAUTH = false) permits local testing
        assertTrue(auth.validateAuthMode(requireVerifiedOAuth = false, isVerifiedOAuth = false).isSuccess)
        // Public launch mode (REQUIRE_VERIFIED_OAUTH = true) blocks unverified manual email typing
        assertTrue(auth.validateAuthMode(requireVerifiedOAuth = true, isVerifiedOAuth = false).isFailure)
        // Verified OAuth / Gatekeeper sessions succeed in public launch mode
        assertTrue(auth.validateAuthMode(requireVerifiedOAuth = true, isVerifiedOAuth = true).isSuccess)
    }
}

