package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Launch
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AccessTier
import com.example.data.model.DiscordConnectionStatus
import com.example.data.model.SuiteRole
import com.example.data.router.AppRouteDecision
import com.example.ui.NexusViewModel
import com.example.ui.components.NexusPillBadge
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.NexusBackground
import com.example.ui.theme.NexusBorder
import com.example.ui.theme.NexusCard
import com.example.ui.theme.NexusCyan
import com.example.ui.theme.NexusDanger
import com.example.ui.theme.NexusGold
import com.example.ui.theme.NexusSuccess
import com.example.ui.theme.NexusSurface
import com.example.ui.theme.NexusTextMuted
import com.example.ui.theme.NexusTextPrimary
import com.example.ui.theme.NexusTextSecondary
import com.example.ui.theme.NexusViolet

/**
 * UNIFIED SUITE ACCOUNT & MULTI-DISCORD CONNECTION MANAGER
 * Supports:
 * 1. Email-Anchored Suite Account Login (restores role & all linked Discords even after losing a Discord)
 * 2. Discord Login / OAuth2 + PKCE (matches ACTIVE Snowflake links; blocks LOST_ACCESS / REVOKED IDs)
 * 3. Multi-Discord Connection Manager (Link Backup, Switch Primary, Mark Lost Access & Link New Discord)
 */
@Composable
fun DiscordAuthDialog(
    viewModel: NexusViewModel,
    onDismiss: () -> Unit
) {
    val session by viewModel.authSession.collectAsStateWithLifecycle()
    val activeAccount by viewModel.activeAccount.collectAsStateWithLifecycle()
    val effectiveRole by viewModel.effectiveSuiteRole.collectAsStateWithLifecycle()
    val config by viewModel.configPrefs.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var authTab by remember(session.isSignedIn) { mutableIntStateOf(if (session.isSignedIn) 2 else 0) }

    // Email Login inputs
    var emailLoginInput by remember(session.email) { mutableStateOf(session.email) }
    var displayNameInput by remember(session.displayName) { mutableStateOf(session.displayName) }
    var emailOptDiscordHandle by remember { mutableStateOf("") }
    var emailOptDiscordId by remember { mutableStateOf("") }

    // Discord Login inputs
    var handle by remember(session.discordHandle) { mutableStateOf(session.discordHandle) }
    var snowflakeId by remember(session.discordUserId) { mutableStateOf(session.discordUserId) }
    var discordAnchorEmail by remember(session.email) { mutableStateOf(session.email) }
    var discordClientId by remember(config.discordClientId) { mutableStateOf(config.discordClientId) }
    var hasGuildRole by remember { mutableStateOf(true) }

    // Linked Discords Manager inputs
    var addDiscordHandle by remember { mutableStateOf("") }
    var addDiscordId by remember { mutableStateOf("") }
    var addDiscordLabel by remember { mutableStateOf("Backup") }
    var addDiscordPrimary by remember { mutableStateOf(false) }

    // Public-Launch Verified OAuth Token input
    var verifiedTokenInput by remember { mutableStateOf("") }

    // Lost Access Recovery state
    var recoveringLostId by remember { mutableStateOf<String?>(null) }
    var recoveryNewHandle by remember { mutableStateOf("") }
    var recoveryNewId by remember { mutableStateOf("") }

    val requireVerifiedOAuth = config.requireVerifiedOAuth

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NexusCard,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Security, contentDescription = null, tint = NexusCyan)
                Column {
                    Text("Suite Account & Discords", style = MaterialTheme.typography.titleLarge, color = NexusTextPrimary)
                    Text(
                        text = if (session.isSignedIn) {
                            "${session.email} · ${effectiveRole.name}"
                        } else {
                            "Browsing as VIEWER (Read-Only)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (session.isSignedIn) NexusCyan else NexusTextMuted
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TabRow(selectedTabIndex = authTab, containerColor = NexusSurface, contentColor = NexusCyan) {
                    Tab(
                        selected = authTab == 0,
                        onClick = { authTab = 0 },
                        text = { Text("Email", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("auth_tab_email")
                    )
                    Tab(
                        selected = authTab == 1,
                        onClick = { authTab = 1 },
                        text = { Text("Discord", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("auth_tab_discord")
                    )
                    Tab(
                        selected = authTab == 2,
                        onClick = { authTab = 2 },
                        text = { Text("Discords (${activeAccount?.linkedDiscords?.size ?: 0})", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("auth_tab_linked")
                    )
                }

                NexusPillBadge(
                    text = if (requireVerifiedOAuth) {
                        "PUBLIC LAUNCH · VERIFIED OAUTH REQUIRED"
                    } else {
                        "LOCAL PREVIEW MODE · UNVERIFIED TEST LOGIN"
                    },
                    accentColor = if (requireVerifiedOAuth) NexusSuccess else NexusGold
                )

                when (authTab) {
                    0 -> {
                        if (requireVerifiedOAuth) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = NexusSuccess.copy(alpha = 0.08f),
                                border = BorderStroke(1.dp, NexusSuccess.copy(alpha = 0.6f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Public-Launch Security Active (REQUIRE_VERIFIED_OAUTH=true): Unverified manual email typing and Owner shortcut buttons are disabled so strangers cannot spoof Owner or Admin emails. Sign in via Verified Google OAuth, Discord OAuth2 PKCE, or a Gatekeeper Worker token.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NexusTextPrimary,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }

                            Button(
                                onClick = { viewModel.startGoogleDriveSignIn(context) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("verified_google_oauth_button"),
                                colors = ButtonDefaults.buttonColors(containerColor = NexusCyan, contentColor = NexusBackground)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Launch, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Sign In with Verified Google OAuth")
                            }

                            OutlinedButton(
                                onClick = { viewModel.startDiscordOAuthPkce(context) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("verified_discord_oauth_button"),
                                border = BorderStroke(1.dp, NexusViolet),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = NexusViolet)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Launch, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Sign In with Discord OAuth2 + PKCE")
                            }

                            OutlinedTextField(
                                value = verifiedTokenInput,
                                onValueChange = { verifiedTokenInput = it },
                                label = { Text("Gatekeeper Verified Session Token") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("gatekeeper_verified_token_input")
                            )
                        } else {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = NexusSurface,
                                border = BorderStroke(1.dp, NexusCyan.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Email-Anchored Suite Account (mpv_suite_account_v1): Sign in with any Drive-enabled email (or Owner Backup Recovery Email) to restore your role and linked Discords across every Project MPV app.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NexusTextSecondary,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }

                            OutlinedTextField(
                                value = emailLoginInput,
                                onValueChange = { emailLoginInput = it },
                                label = { Text("Primary or Backup Recovery Email") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("auth_email_input")
                            )

                            OutlinedTextField(
                                value = displayNameInput,
                                onValueChange = { displayNameInput = it },
                                label = { Text("Display Name (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            OutlinedTextField(
                                value = emailOptDiscordHandle,
                                onValueChange = { emailOptDiscordHandle = it },
                                label = { Text("Link Discord Handle Now (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            OutlinedTextField(
                                value = emailOptDiscordId,
                                onValueChange = { emailOptDiscordId = it },
                                label = { Text("Link Discord Snowflake ID (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            if (config.ownerEmail.isNotBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        emailLoginInput = config.ownerEmail
                                        displayNameInput = "Summer-Warrior (Owner)"
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("fill_owner_email_button"),
                                    border = BorderStroke(1.dp, NexusGold.copy(alpha = 0.7f)),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = NexusGold)
                                ) {
                                    Text("Local Preview Owner Shortcut (Hidden in Public Launch)", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }

                    1 -> {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = NexusSurface,
                            border = BorderStroke(1.dp, NexusViolet.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (requireVerifiedOAuth) {
                                    "Public-Launch Mode: Use Discord OAuth2 + PKCE below to authenticate with a verified Discord session."
                                } else {
                                    "Discord Login matches an ACTIVE Snowflake ID to restore your Suite Account. LOST_ACCESS or REVOKED Discord IDs are blocked — sign in via Email to recover."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = NexusTextSecondary,
                                modifier = Modifier.padding(10.dp)
                            )
                        }

                        if (!requireVerifiedOAuth) {
                            OutlinedTextField(
                                value = handle,
                                onValueChange = { handle = it },
                                label = { Text("Discord Handle") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("auth_discord_handle")
                            )

                            OutlinedTextField(
                                value = snowflakeId,
                                onValueChange = { snowflakeId = it },
                                label = { Text("Discord User Snowflake ID") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("auth_discord_id")
                            )

                            OutlinedTextField(
                                value = discordAnchorEmail,
                                onValueChange = { discordAnchorEmail = it },
                                label = { Text("Anchor Email (required if linking new Discord)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = hasGuildRole, onCheckedChange = { hasGuildRole = it })
                                Text("Verified RP Guild Member Role", style = MaterialTheme.typography.bodySmall, color = NexusTextSecondary)
                            }
                        }

                        OutlinedTextField(
                            value = discordClientId,
                            onValueChange = { discordClientId = it },
                            label = { Text("Public Discord OAuth2 Client ID (PKCE)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedButton(
                            onClick = {
                                viewModel.saveOAuthAndWorkerConfig(
                                    discordClientId = discordClientId,
                                    googleDriveClientId = config.googleDriveClientId,
                                    gatekeeperWorkerUrl = config.gatekeeperWorkerUrl,
                                    masterGoogleDocId = config.masterGoogleDocId
                                )
                                viewModel.startDiscordOAuthPkce(context)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(1.dp, NexusViolet),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = NexusViolet)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Launch, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Launch Discord OAuth2 + PKCE")
                        }
                    }

                    else -> {
                        val acct = activeAccount
                        if (!session.isSignedIn || acct == null) {
                            Text(
                                text = "Sign in with Email or Discord first to manage multiple linked Discord accounts or run Lost-Access recovery.",
                                style = MaterialTheme.typography.bodySmall,
                                color = NexusTextMuted,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        } else {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = NexusSurface,
                                border = BorderStroke(1.dp, if (acct.isProtectedOwner) NexusGold else NexusBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        NexusPillBadge(
                                            text = if (acct.isProtectedOwner) "PROTECTED OWNER" else acct.role.name,
                                            accentColor = if (acct.isProtectedOwner) NexusGold else NexusCyan
                                        )
                                        NexusPillBadge(text = acct.accountId.take(12), accentColor = NexusViolet)
                                    }
                                    Text(acct.primaryEmail, style = MaterialTheme.typography.labelMedium, color = NexusTextPrimary)
                                    if (acct.backupOwnerEmail.isNotBlank()) {
                                        Text(
                                            text = "Backup Recovery Email: ${acct.backupOwnerEmail}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = NexusGold
                                        )
                                    }
                                }
                            }

                            if (acct.linkedDiscords.isEmpty()) {
                                Text("No Discord accounts linked yet. Add one below.", style = MaterialTheme.typography.bodySmall, color = NexusTextMuted)
                            } else {
                                acct.linkedDiscords.forEach { conn ->
                                    val statusAccent = when (conn.status) {
                                        DiscordConnectionStatus.ACTIVE -> NexusSuccess
                                        DiscordConnectionStatus.LOST_ACCESS -> NexusGold
                                        DiscordConnectionStatus.REVOKED -> NexusDanger
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = NexusSurface,
                                        border = BorderStroke(1.dp, if (conn.isPrimary) NexusCyan.copy(alpha = 0.7f) else NexusBorder),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(conn.discordHandle, style = MaterialTheme.typography.labelLarge, color = NexusTextPrimary)
                                                    Text(
                                                        text = "ID: ${conn.discordUserId} · ${conn.label}",
                                                        fontFamily = MonoFontFamily,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = NexusTextMuted
                                                    )
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    if (conn.isPrimary) NexusPillBadge(text = "PRIMARY", accentColor = NexusCyan)
                                                    NexusPillBadge(text = conn.status.name, accentColor = statusAccent)
                                                }
                                            }
                                            if (conn.status == DiscordConnectionStatus.ACTIVE) {
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    if (!conn.isPrimary) {
                                                        OutlinedButton(
                                                            onClick = { viewModel.switchActivePrimaryDiscord(conn.discordUserId) },
                                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                                            border = BorderStroke(1.dp, NexusCyan)
                                                        ) {
                                                            Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(14.dp), tint = NexusCyan)
                                                            Spacer(modifier = Modifier.width(4.dp))
                                                            Text("Make Primary", style = MaterialTheme.typography.labelSmall, color = NexusCyan)
                                                        }
                                                    }
                                                    OutlinedButton(
                                                        onClick = {
                                                            recoveringLostId = conn.discordUserId
                                                            recoveryNewHandle = ""
                                                            recoveryNewId = ""
                                                        },
                                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                                        border = BorderStroke(1.dp, NexusGold)
                                                    ) {
                                                        Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.size(14.dp), tint = NexusGold)
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text("Lost Access?", style = MaterialTheme.typography.labelSmall, color = NexusGold)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Inline Lost-Access Recovery Card
                            recoveringLostId?.let { lostId ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = NexusGold.copy(alpha = 0.08f),
                                    border = BorderStroke(1.dp, NexusGold),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = "MARK LOST ACCESS & LINK NEW DISCORD ($lostId)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = NexusGold
                                        )
                                        OutlinedTextField(
                                            value = recoveryNewHandle,
                                            onValueChange = { recoveryNewHandle = it },
                                            label = { Text("New Replacement Discord Handle") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        OutlinedTextField(
                                            value = recoveryNewId,
                                            onValueChange = { recoveryNewId = it },
                                            label = { Text("New Replacement Snowflake ID") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Button(
                                                onClick = {
                                                    viewModel.markDiscordLostAccessAndLinkNew(
                                                        lostDiscordId = lostId,
                                                        newHandle = recoveryNewHandle,
                                                        newSnowflakeId = recoveryNewId
                                                    )
                                                    recoveringLostId = null
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = NexusGold, contentColor = NexusBackground)
                                            ) { Text("Recover Account", style = MaterialTheme.typography.labelSmall) }
                                            TextButton(onClick = { recoveringLostId = null }) {
                                                Text("Cancel", color = NexusTextSecondary)
                                            }
                                        }
                                    }
                                }
                            }

                            // Link Additional / Backup Discord Form
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = NexusBackground,
                                border = BorderStroke(1.dp, NexusBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("LINK ADDITIONAL / BACKUP DISCORD", style = MaterialTheme.typography.labelSmall, color = NexusViolet)
                                    OutlinedTextField(
                                        value = addDiscordHandle,
                                        onValueChange = { addDiscordHandle = it },
                                        label = { Text("Discord Handle") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = addDiscordId,
                                        onValueChange = { addDiscordId = it },
                                        label = { Text("Discord Snowflake ID") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        listOf("Main", "Backup", "Alt").forEach { lbl ->
                                            FilterChip(
                                                selected = addDiscordLabel == lbl,
                                                onClick = { addDiscordLabel = lbl },
                                                label = { Text(lbl, style = MaterialTheme.typography.labelSmall) }
                                            )
                                        }
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = addDiscordPrimary, onCheckedChange = { addDiscordPrimary = it })
                                        Text("Set as Primary Discord", style = MaterialTheme.typography.bodySmall, color = NexusTextSecondary)
                                    }
                                    Button(
                                        onClick = {
                                            viewModel.linkAdditionalDiscord(addDiscordHandle, addDiscordId, addDiscordLabel, addDiscordPrimary)
                                            addDiscordHandle = ""
                                            addDiscordId = ""
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("link_additional_discord_button"),
                                        colors = ButtonDefaults.buttonColors(containerColor = NexusViolet, contentColor = NexusBackground)
                                    ) {
                                        Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Link Discord to Email Account")
                                    }
                                }
                            }
                        }
                    }
                }

                if (isBusy) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = NexusCyan, strokeWidth = 2.dp)
                        Text("Syncing Suite Account & alerts...", style = MaterialTheme.typography.bodySmall, color = NexusCyan)
                    }
                }
            }
        },
        confirmButton = {
            when (authTab) {
                0 -> if (requireVerifiedOAuth) {
                    Button(
                        enabled = !isBusy && verifiedTokenInput.isNotBlank(),
                        onClick = {
                            viewModel.signInWithVerifiedOAuthToken("gatekeeper", verifiedTokenInput)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = NexusSuccess, contentColor = NexusBackground),
                        modifier = Modifier.testTag("auth_verified_token_confirm")
                    ) { Text("Verify Token") }
                } else {
                    Button(
                        enabled = !isBusy,
                        onClick = {
                            viewModel.signInWithEmail(
                                email = emailLoginInput,
                                displayName = displayNameInput,
                                optionalDiscordHandle = emailOptDiscordHandle,
                                optionalDiscordId = emailOptDiscordId
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = NexusCyan, contentColor = NexusBackground),
                        modifier = Modifier.testTag("auth_email_confirm")
                    ) { Text("Sign In with Email") }
                }

                1 -> if (requireVerifiedOAuth) {
                    Button(
                        enabled = !isBusy,
                        onClick = { viewModel.startDiscordOAuthPkce(context) },
                        colors = ButtonDefaults.buttonColors(containerColor = NexusViolet, contentColor = NexusBackground),
                        modifier = Modifier.testTag("auth_discord_pkce_confirm")
                    ) { Text("Discord PKCE") }
                } else {
                    Button(
                        enabled = !isBusy,
                        onClick = {
                            viewModel.connectDiscordAccountWithEmail(
                                discordHandle = handle,
                                discordSnowflakeId = snowflakeId,
                                email = discordAnchorEmail,
                                hasGuildRole = hasGuildRole
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = NexusCyan, contentColor = NexusBackground),
                        modifier = Modifier.testTag("auth_connect_confirm")
                    ) { Text("Connect & Verify") }
                }

                else -> TextButton(onClick = onDismiss) { Text("Done", color = NexusCyan) }
            }
        },
        dismissButton = {
            Row {
                if (session.isSignedIn) {
                    TextButton(onClick = {
                        viewModel.signOutDiscord()
                        onDismiss()
                    }) { Text("Sign Out", color = NexusDanger) }
                }
                TextButton(onClick = onDismiss) { Text("Close", color = NexusTextSecondary) }
            }
        }
    )
}

/**
 * CASE 2 — IN-APP GITHUB RELEASE DOWNLOAD SHEET
 * Displays version, APK filename, file size, and routes directly to GitHub Releases
 * via zero-permission browser download (NEVER Google Play Store).
 */
@Composable
fun GitHubDownloadSheetDialog(
    decision: AppRouteDecision.ShowGitHubDownloadSheet,
    onDownloadFromGitHub: (String) -> Unit,
    onOpenWebFallback: () -> Unit,
    onDismiss: () -> Unit
) {
    val release = decision.releaseAsset
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NexusCard,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                NexusPillBadge(text = "GITHUB RELEASES · DIRECT APK", accentColor = NexusCyan)
                Text(decision.app.name, style = MaterialTheme.typography.titleLarge, color = NexusTextPrimary)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "This satellite app is not installed on your device yet. Download the latest verified Android build directly from GitHub Releases (never routed to Google Play Store).",
                    style = MaterialTheme.typography.bodySmall,
                    color = NexusTextSecondary
                )
                Surface(
                    color = NexusSurface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, NexusBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Release: ${release.tagName}", style = MaterialTheme.typography.labelLarge, color = NexusGold)
                        Text(
                            text = release.assetFileName,
                            fontFamily = MonoFontFamily,
                            style = MaterialTheme.typography.bodySmall,
                            color = NexusCyan
                        )
                        Text(
                            text = "File Size: ${release.formattedSize()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = NexusTextMuted
                        )
                    }
                }
                Button(
                    onClick = { onDownloadFromGitHub(release.downloadUrl) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("download_github_apk_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = NexusCyan, contentColor = NexusBackground)
                ) {
                    Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Download from GitHub Releases")
                }
                OutlinedButton(
                    onClick = onOpenWebFallback,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, NexusViolet),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = NexusViolet)
                ) {
                    Text("Launch Web Version Instead")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = NexusTextSecondary) }
        }
    )
}

@Composable
fun LoginNotificationsDialog(
    viewModel: NexusViewModel,
    onDismiss: () -> Unit
) {
    val notifications by viewModel.loginNotifications.collectAsStateWithLifecycle()
    val config by viewModel.configPrefs.collectAsStateWithLifecycle()
    val context = LocalContext.current

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NexusCard,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Notifications, contentDescription = null, tint = NexusGold)
                Text("Login & Recovery Audit (${notifications.size})", style = MaterialTheme.typography.titleLarge, color = NexusTextPrimary)
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Tracks every Email login, Discord link, and Lost-Access recovery across Project MPV. Alerts Owner (${config.ownerEmail}) here, via Discord Webhook, and via Email.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NexusTextSecondary
                )
                if (notifications.isEmpty()) {
                    Text(
                        text = "No login events recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NexusTextMuted,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    notifications.forEach { entry ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = NexusSurface,
                            border = BorderStroke(1.dp, NexusBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        NexusPillBadge(text = entry.eventType, accentColor = NexusViolet)
                                        NexusPillBadge(text = entry.resolvedTier, accentColor = NexusCyan)
                                    }
                                    IconButton(
                                        onClick = { viewModel.deleteLoginNotification(entry.id) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Dismiss alert", tint = NexusDanger, modifier = Modifier.size(16.dp))
                                    }
                                }
                                Text("${entry.discordHandle} (${entry.email})", style = MaterialTheme.typography.labelLarge, color = NexusTextPrimary)
                                Text("Discord ID: ${entry.discordUserId} · ${entry.timestampLabel}", style = MaterialTheme.typography.labelSmall, color = NexusTextMuted)
                                Text("Discord Alert: ${entry.discordAlertStatus}", style = MaterialTheme.typography.labelSmall, color = NexusViolet)
                                Text("Email Alert: ${entry.emailAlertStatus}", style = MaterialTheme.typography.labelSmall, color = NexusGold)

                                OutlinedButton(
                                    onClick = {
                                        val subject = Uri.encode("Nexus Master Hub ${entry.eventType}: ${entry.discordHandle}")
                                        val body = Uri.encode(
                                            "Suite Account event on Project MPV RP Master Hub:\n" +
                                                "Event: ${entry.eventType}\n" +
                                                "Handle: ${entry.discordHandle}\n" +
                                                "Discord ID: ${entry.discordUserId}\n" +
                                                "Email: ${entry.email}\n" +
                                                "Role: ${entry.resolvedTier}\n" +
                                                "Time: ${entry.timestampLabel}"
                                        )
                                        val mailIntent = Intent(
                                            Intent.ACTION_SENDTO,
                                            Uri.parse("mailto:${config.ownerEmail}?subject=$subject&body=$body")
                                        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                                        try {
                                            context.startActivity(mailIntent)
                                        } catch (e: Exception) {
                                            viewModel.showStatus("No email app installed: ${e.message}")
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    border = BorderStroke(1.dp, NexusGold.copy(alpha = 0.6f))
                                ) {
                                    Icon(Icons.Default.Email, contentDescription = null, tint = NexusGold, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Email Owner", style = MaterialTheme.typography.labelSmall, color = NexusGold)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = NexusCyan) }
        }
    )
}

/**
 * ADMINISTRATIVE CONSOLE — 100% INVISIBLE TO VIEWER & PLAYER ROLES.
 * Tabs:
 * 0. Accounts & Roles (Search by Email/Discord, promote/demote VIEWER/PLAYER/ADMINISTRATIVE, revoke compromised Discords)
 * 1. Drive Auditor (Launch MPV-Notebook-Source-Auditor with Suite Account handoff + drive.file Diff Viewer)
 * 2. Preview & Allowlist (Local-only Developer Role Preview + Admin allowlist bindings)
 */
@Composable
fun OwnerAdminAuditorDialog(
    viewModel: NexusViewModel,
    onDismiss: () -> Unit
) {
    val session by viewModel.authSession.collectAsStateWithLifecycle()
    val suiteAccounts by viewModel.suiteAccounts.collectAsStateWithLifecycle()
    val config by viewModel.configPrefs.collectAsStateWithLifecycle()
    val bindings by viewModel.adminRoleBindings.collectAsStateWithLifecycle()
    val previewRoleOverride by viewModel.previewRoleOverride.collectAsStateWithLifecycle()
    val auditDocText by viewModel.auditDocText.collectAsStateWithLifecycle()
    val auditReport by viewModel.auditReport.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var tabIndex by remember { mutableIntStateOf(0) }
    var accountSearch by remember { mutableStateOf("") }
    var docIdInput by remember(config.masterGoogleDocId) { mutableStateOf(config.masterGoogleDocId) }
    var workerUrlInput by remember(config.gatekeeperWorkerUrl) { mutableStateOf(config.gatekeeperWorkerUrl) }
    var googleClientIdInput by remember(config.googleDriveClientId) { mutableStateOf(config.googleDriveClientId) }
    var backupOwnerEmailInput by remember(config.backupOwnerEmail) { mutableStateOf(config.backupOwnerEmail) }

    var newBindingValue by remember { mutableStateOf("") }
    var newBindingType by remember { mutableStateOf("EMAIL") }
    var newBindingTier by remember { mutableStateOf(AccessTier.CANON_ARCHITECT_ADMIN) }

    val filteredAccounts = remember(suiteAccounts, accountSearch) {
        val q = accountSearch.trim().lowercase()
        if (q.isBlank()) suiteAccounts else suiteAccounts.filter { acct ->
            acct.primaryEmail.lowercase().contains(q) ||
                acct.displayName.lowercase().contains(q) ||
                acct.accountId.lowercase().contains(q) ||
                acct.linkedDiscords.any {
                    it.discordHandle.lowercase().contains(q) || it.discordUserId.lowercase().contains(q)
                }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NexusCard,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = NexusGold)
                Column {
                    Text("Administrative Console", style = MaterialTheme.typography.titleLarge, color = NexusTextPrimary)
                    Text("Stealth Authorized (${session.suiteRole.name} · ${session.resolvedTier.label})", style = MaterialTheme.typography.labelSmall, color = NexusGold)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TabRow(selectedTabIndex = tabIndex, containerColor = NexusSurface, contentColor = NexusGold) {
                    Tab(selected = tabIndex == 0, onClick = { tabIndex = 0 }, text = { Text("Accounts", style = MaterialTheme.typography.labelSmall) })
                    Tab(selected = tabIndex == 1, onClick = { tabIndex = 1 }, text = { Text("Auditor", style = MaterialTheme.typography.labelSmall) })
                    Tab(selected = tabIndex == 2, onClick = { tabIndex = 2 }, text = { Text("Preview", style = MaterialTheme.typography.labelSmall) })
                }

                when (tabIndex) {
                    0 -> {
                        OutlinedTextField(
                            value = accountSearch,
                            onValueChange = { accountSearch = it },
                            placeholder = { Text("Search email, Discord handle, or Snowflake...") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = NexusGold) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_account_search")
                        )

                        filteredAccounts.forEach { acct ->
                            val isOwnerRow = acct.isProtectedOwner
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = NexusSurface,
                                border = BorderStroke(
                                    1.dp,
                                    if (isOwnerRow) NexusGold else if (acct.role == SuiteRole.ADMINISTRATIVE) NexusGold.copy(alpha = 0.5f) else NexusBorder
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(acct.displayName, style = MaterialTheme.typography.labelLarge, color = NexusTextPrimary)
                                            Text(acct.primaryEmail, fontFamily = MonoFontFamily, style = MaterialTheme.typography.labelSmall, color = NexusCyan)
                                            if (acct.backupOwnerEmail.isNotBlank()) {
                                                Text(
                                                    text = "Backup: ${acct.backupOwnerEmail}",
                                                    fontFamily = MonoFontFamily,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = NexusGold
                                                )
                                            }
                                        }
                                        NexusPillBadge(
                                            text = if (isOwnerRow) "PROTECTED OWNER" else acct.role.name,
                                            accentColor = when {
                                                isOwnerRow || acct.role == SuiteRole.ADMINISTRATIVE -> NexusGold
                                                acct.role == SuiteRole.PLAYER -> NexusCyan
                                                else -> NexusTextMuted
                                            }
                                        )
                                    }

                                    if (isOwnerRow) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = NexusGold.copy(alpha = 0.1f),
                                            border = BorderStroke(1.dp, NexusGold.copy(alpha = 0.45f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "Immutable Owner Protection: Cannot be demoted, revoked, or deleted from the UI. Use Developer Preview to test Viewer/Player roles safely.",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = NexusGold,
                                                modifier = Modifier.padding(8.dp)
                                            )
                                        }
                                    } else {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                SuiteRole.entries.forEach { targetRole ->
                                                    FilterChip(
                                                        selected = acct.role == targetRole,
                                                        onClick = { viewModel.adminSetAccountRole(acct.accountId, targetRole) },
                                                        label = { Text(targetRole.name, style = MaterialTheme.typography.labelSmall) }
                                                    )
                                                }
                                            }
                                            IconButton(
                                                onClick = { viewModel.adminDeleteSuiteAccount(acct.accountId) },
                                                modifier = Modifier.size(30.dp)
                                            ) {
                                                Icon(
                                                    Icons.Default.DeleteOutline,
                                                    contentDescription = "Delete non-owner account",
                                                    tint = NexusDanger,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    }

                                    if (acct.linkedDiscords.isNotEmpty()) {
                                        Text("LINKED DISCORDS (${acct.linkedDiscords.size})", style = MaterialTheme.typography.labelSmall, color = NexusTextMuted)
                                        acct.linkedDiscords.forEach { conn ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .background(NexusBackground, RoundedCornerShape(6.dp))
                                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text("${conn.discordHandle} (${conn.label})", style = MaterialTheme.typography.labelSmall, color = NexusTextPrimary)
                                                    Text("${conn.discordUserId} · ${conn.status.name}", fontFamily = MonoFontFamily, style = MaterialTheme.typography.labelSmall, color = NexusTextMuted)
                                                }
                                                if (conn.status != DiscordConnectionStatus.REVOKED && !isOwnerRow) {
                                                    TextButton(
                                                        onClick = { viewModel.adminRevokeDiscordConnection(acct.accountId, conn.discordUserId) },
                                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                                    ) {
                                                        Text("Revoke", style = MaterialTheme.typography.labelSmall, color = NexusDanger)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    1 -> {
                        Button(
                            onClick = { viewModel.launchDedicatedSourceAuditor(context) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("launch_dedicated_auditor_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = NexusViolet, contentColor = NexusBackground)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Launch, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Launch Dedicated Notebook Source Auditor")
                        }

                        Text(
                            text = "Passes verified Suite Account (${session.accountId}) + Discord + Drive-enabled email (${session.email}) for seamless sign-in & direct Notebook access.",
                            style = MaterialTheme.typography.labelSmall,
                            color = NexusTextMuted
                        )

                        OutlinedTextField(
                            value = googleClientIdInput,
                            onValueChange = { googleClientIdInput = it },
                            label = { Text("Google OAuth Client ID (drive.file)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = docIdInput,
                            onValueChange = { docIdInput = it },
                            label = { Text("Master Google Doc ID") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = workerUrlInput,
                            onValueChange = { workerUrlInput = it },
                            label = { Text("Serverless Gatekeeper Worker URL (/account/sync + Gemini)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.saveOAuthAndWorkerConfig(
                                        discordClientId = config.discordClientId,
                                        googleDriveClientId = googleClientIdInput,
                                        gatekeeperWorkerUrl = workerUrlInput,
                                        masterGoogleDocId = docIdInput
                                    )
                                    viewModel.startGoogleDriveSignIn(context)
                                },
                                modifier = Modifier.weight(1f),
                                border = BorderStroke(1.dp, NexusCyan),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = NexusCyan)
                            ) {
                                Text("Google Drive Sign-In", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(
                                onClick = { viewModel.fetchMasterDocFromDrive(docIdInput) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Pull Doc", style = MaterialTheme.typography.labelSmall)
                            }
                        }

                        OutlinedTextField(
                            value = auditDocText,
                            onValueChange = { viewModel.updateAuditDocText(it) },
                            label = { Text("Master Google Doc Content (Editable Snapshot)") },
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Button(
                            enabled = !isBusy,
                            onClick = {
                                viewModel.saveOAuthAndWorkerConfig(
                                    discordClientId = config.discordClientId,
                                    googleDriveClientId = googleClientIdInput,
                                    gatekeeperWorkerUrl = workerUrlInput,
                                    masterGoogleDocId = docIdInput
                                )
                                viewModel.runSourceAudit(docIdInput)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("run_source_audit_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = NexusCyan, contentColor = NexusBackground)
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = NexusBackground, strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Auditing 8 Repos + Doc...")
                            } else {
                                Icon(Icons.Default.FactCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Audit Doc + 8 GitHub Repos")
                            }
                        }

                        auditReport?.let { report ->
                            Surface(
                                color = NexusBackground,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, NexusGold.copy(alpha = 0.55f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "DIFF REPORT · ${report.reposChecked} REPOS · ${report.engineLabel}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NexusGold
                                    )
                                    report.findings.forEach { finding ->
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(NexusSurface, RoundedCornerShape(8.dp))
                                                .padding(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text("${finding.category} · ${finding.sourceLabel}", style = MaterialTheme.typography.labelSmall, color = NexusCyan)
                                            Text(finding.summary, style = MaterialTheme.typography.bodySmall, color = NexusTextPrimary)
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                                Surface(
                                                    color = NexusDanger.copy(alpha = 0.14f),
                                                    shape = RoundedCornerShape(6.dp),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Column(modifier = Modifier.padding(6.dp)) {
                                                        Text("CURRENT", style = MaterialTheme.typography.labelSmall, color = NexusDanger)
                                                        Text(finding.currentText, fontFamily = MonoFontFamily, style = MaterialTheme.typography.labelSmall, color = NexusTextPrimary)
                                                    }
                                                }
                                                Surface(
                                                    color = NexusSuccess.copy(alpha = 0.14f),
                                                    shape = RoundedCornerShape(6.dp),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Column(modifier = Modifier.padding(6.dp)) {
                                                        Text("PROPOSED FIX", style = MaterialTheme.typography.labelSmall, color = NexusSuccess)
                                                        Text(finding.proposedFix, fontFamily = MonoFontFamily, style = MaterialTheme.typography.labelSmall, color = NexusTextPrimary)
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    Button(
                                        enabled = !isBusy,
                                        onClick = { viewModel.approveAndWriteAuditToDrive(docIdInput) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("approve_drive_write_button"),
                                        colors = ButtonDefaults.buttonColors(containerColor = NexusSuccess, contentColor = NexusBackground)
                                    ) {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Approve & Write to Google Drive", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        Surface(
                            color = NexusSurface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, NexusGold.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("OWNER ANTI-LOCKOUT & BACKUP RECOVERY", style = MaterialTheme.typography.labelSmall, color = NexusGold)
                                Text(
                                    text = "Primary Owner: ${config.ownerEmail.ifBlank { "Configured via .env / Gatekeeper Worker" }}",
                                    fontFamily = MonoFontFamily,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NexusTextPrimary
                                )
                                Text(
                                    text = "Configure a secondary backup recovery email so losing access to Discord OR your primary email can never lock you out:",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NexusTextSecondary
                                )
                                OutlinedTextField(
                                    value = backupOwnerEmailInput,
                                    onValueChange = { backupOwnerEmailInput = it },
                                    label = { Text("Backup Owner Recovery Email") },
                                    singleLine = true,
                                    enabled = session.isProtectedOwner,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("owner_backup_email_input")
                                )
                                Button(
                                    enabled = session.isProtectedOwner,
                                    onClick = { viewModel.saveBackupOwnerEmail(backupOwnerEmailInput) },
                                    colors = ButtonDefaults.buttonColors(containerColor = NexusGold, contentColor = NexusBackground),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("save_backup_owner_email_button")
                                ) {
                                    Text("Save Backup Recovery Email", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }

                        Surface(
                            color = NexusSurface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (config.requireVerifiedOAuth) NexusSuccess else NexusBorder
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "PUBLIC-LAUNCH MODE (REQUIRE_VERIFIED_OAUTH)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (config.requireVerifiedOAuth) NexusSuccess else NexusCyan
                                        )
                                        Text(
                                            text = if (config.requireVerifiedOAuth) {
                                                "ON: Manual email entry & Owner shortcut disabled. Requires verified OAuth / Gatekeeper token."
                                            } else {
                                                "OFF (Local/AI Studio Preview): Flip ON before public launch (or set REQUIRE_VERIFIED_OAUTH=true in .env)."
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = NexusTextSecondary
                                        )
                                    }
                                    Switch(
                                        checked = config.requireVerifiedOAuth,
                                        enabled = !config.requireVerifiedOAuthLockedByBuild,
                                        onCheckedChange = { viewModel.setRequireVerifiedOAuth(it) },
                                        modifier = Modifier.testTag("toggle_require_verified_oauth")
                                    )
                                }
                            }
                        }

                        Text("DEVELOPER ROLE PREVIEW SWITCHER (IN-MEMORY ONLY)", style = MaterialTheme.typography.labelSmall, color = NexusCyan)
                        Text(
                            text = "Safely test VIEWER & PLAYER views without ever mutating your stored Protected Owner role:",
                            style = MaterialTheme.typography.bodySmall,
                            color = NexusTextSecondary
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf<SuiteRole?>(null, SuiteRole.VIEWER, SuiteRole.PLAYER, SuiteRole.ADMINISTRATIVE).forEach { roleOpt ->
                                FilterChip(
                                    selected = previewRoleOverride == roleOpt,
                                    onClick = { viewModel.setDeveloperRolePreview(roleOpt) },
                                    label = { Text(roleOpt?.name ?: "LIVE OWNER", style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.testTag("preview_role_${roleOpt?.name?.lowercase() ?: "live"}")
                                )
                            }
                        }

                        Text("ADMIN ALLOWLIST (EMAIL OR DISCORD SNOWFLAKE)", style = MaterialTheme.typography.labelSmall, color = NexusViolet)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = newBindingType == "EMAIL", onClick = { newBindingType = "EMAIL" }, label = { Text("Email (Any Domain)") })
                            FilterChip(selected = newBindingType == "DISCORD_ID", onClick = { newBindingType = "DISCORD_ID" }, label = { Text("Discord ID") })
                        }
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                AccessTier.CANON_ARCHITECT_ADMIN,
                                AccessTier.LORE_REVIEWER_ADMIN,
                                AccessTier.REPO_TECH_ADMIN
                            ).forEach { tier ->
                                FilterChip(
                                    selected = newBindingTier == tier,
                                    onClick = { newBindingTier = tier },
                                    label = { Text(tier.name, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = newBindingValue,
                                onValueChange = { newBindingValue = it },
                                label = { Text(if (newBindingType == "EMAIL") "Admin Email Address" else "Discord Snowflake ID") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    if (newBindingValue.isNotBlank()) {
                                        viewModel.addAdminRoleBinding(newBindingValue, newBindingType, newBindingTier, newBindingValue)
                                        newBindingValue = ""
                                    }
                                }
                            ) {
                                Icon(Icons.Default.PersonAdd, contentDescription = "Add Admin Binding", tint = NexusCyan)
                            }
                        }

                        bindings.forEach { binding ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(NexusSurface, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(binding.identifier, style = MaterialTheme.typography.bodySmall, color = NexusTextPrimary)
                                    Text("${binding.identifierType} · ${binding.assignedTier.name}", style = MaterialTheme.typography.labelSmall, color = NexusViolet)
                                }
                                IconButton(onClick = { viewModel.deleteAdminRoleBinding(binding.id) }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Remove admin", tint = NexusDanger, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = NexusCyan) }
        }
    )
}
