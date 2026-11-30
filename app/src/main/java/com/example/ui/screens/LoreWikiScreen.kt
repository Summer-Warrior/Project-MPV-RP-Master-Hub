package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AVATAR_MEMORIAL_FILTERS_19_21
import com.example.data.model.DeckEntry
import com.example.data.model.RpCharacter
import com.example.data.model.SuiteRole
import com.example.data.util.BigIntMath
import com.example.data.util.JsonExportUtil
import com.example.data.wiki.WikiFilterBucket
import com.example.data.wiki.WorldBibleWikiParser
import com.example.ui.DiscordBroadcastDraft
import com.example.ui.NexusViewModel
import com.example.ui.components.JsonExportActionRow
import com.example.ui.components.NexusArtworkImage
import com.example.ui.components.NexusEmptyStateCard
import com.example.ui.components.NexusPillBadge
import com.example.ui.components.NexusSectionHeader
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.NexusBackground
import com.example.ui.theme.NexusBorder
import com.example.ui.theme.NexusCard
import com.example.ui.theme.NexusCyan
import com.example.ui.theme.NexusDanger
import com.example.ui.theme.NexusGold
import com.example.ui.theme.NexusSurface
import com.example.ui.theme.NexusTextMuted
import com.example.ui.theme.NexusTextPrimary
import com.example.ui.theme.NexusTextSecondary
import com.example.ui.theme.NexusViolet
import java.util.UUID

/**
 * Step 9.1 — Audience-Clean Read-Only Player Wiki Viewer + RP Personas Tab.
 *
 * Strictly read-only on Tab 0 (Canon Wiki): zero Create/Edit/Delete wiki controls.
 * Loads & caches #4 LoreWeaver's canonical world_bible.json (and .md fallback) locally first.
 * Tab 1 (RP Personas) stays intact so players can manage their personal RP character sheets.
 */
@Composable
fun LoreWikiScreen(
    viewModel: NexusViewModel,
    modifier: Modifier = Modifier
) {
    val worldBible by viewModel.worldBibleSnapshot.collectAsStateWithLifecycle()
    val wikiSyncState by viewModel.wikiSyncState.collectAsStateWithLifecycle()
    val cachedMediaCount by viewModel.cachedWikiMediaCount.collectAsStateWithLifecycle()
    val configPrefs by viewModel.configPrefs.collectAsStateWithLifecycle()
    val characters by viewModel.rpCharacters.collectAsStateWithLifecycle()
    val decks by viewModel.decks.collectAsStateWithLifecycle()
    val effectiveSuiteRole by viewModel.effectiveSuiteRole.collectAsStateWithLifecycle()
    val highlightedLoreId by viewModel.highlightedLoreId.collectAsStateWithLifecycle()
    val canEditPersonas = effectiveSuiteRole != SuiteRole.VIEWER

    var subTab by remember { mutableIntStateOf(0) } // 0 = Canon Wiki (Read-Only), 1 = RP Personas
    var selectedBucket by remember { mutableStateOf(WikiFilterBucket.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var showSyncSheet by remember { mutableStateOf(false) }
    var showCreateCharacter by remember { mutableStateOf(false) }

    // Reader back-stack of canon entry IDs for smooth linked-relationship navigation
    val readingStack = remember { mutableStateListOf<String>() }
    val activeReadingEntry = remember(worldBible, readingStack.size, readingStack.lastOrNull()) {
        val id = readingStack.lastOrNull() ?: return@remember null
        worldBible?.entries?.firstOrNull { it.id == id }
    }

    // Bump epoch whenever cached media count or synced timestamp changes so BitmapFactory reloads fresh plates
    val mediaCacheEpoch = remember(worldBible?.syncedAtMillis, cachedMediaCount) {
        ((worldBible?.syncedAtMillis ?: 0L).hashCode() * 31) + cachedMediaCount
    }

    val safFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.importWikiSafFolder(treeUri)
        }
    }

    val singleFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { fileUri ->
        if (fileUri != null) {
            viewModel.importWikiSingleFile(fileUri)
        }
    }

    // Hardware Back pops the dossier navigation stack cleanly before returning to Hub
    BackHandler(enabled = readingStack.isNotEmpty()) {
        readingStack.removeAt(readingStack.lastIndex)
    }

    // Cross-link navigation from Card Vault
    LaunchedEffect(highlightedLoreId, worldBible, characters) {
        val target = highlightedLoreId ?: return@LaunchedEffect
        val matchedEntry = worldBible?.entries?.firstOrNull {
            it.id == target || it.title.equals(target, ignoreCase = true)
        }
        if (matchedEntry != null) {
            subTab = 0
            readingStack.clear()
            readingStack.add(matchedEntry.id)
            viewModel.clearHighlightedLore()
            return@LaunchedEffect
        }
        val matchedChar = characters.find { it.id == target }
        if (matchedChar != null) {
            subTab = 1
            searchQuery = matchedChar.name
            viewModel.clearHighlightedLore()
        }
    }

    val bucketCounts = remember(worldBible) {
        worldBible?.let { WorldBibleWikiParser.bucketCounts(it) } ?: emptyMap()
    }

    val filteredWikiEntries = remember(worldBible, selectedBucket, searchQuery) {
        val snap = worldBible ?: return@remember emptyList()
        WorldBibleWikiParser.filterEntries(snap, selectedBucket, searchQuery)
    }

    val relationshipCountsByEntry = remember(worldBible) {
        val snap = worldBible ?: return@remember emptyMap<String, Int>()
        val counts = mutableMapOf<String, Int>()
        snap.links.forEach { edge ->
            counts[edge.sourceId] = (counts[edge.sourceId] ?: 0) + 1
            counts[edge.targetId] = (counts[edge.targetId] ?: 0) + 1
        }
        counts
    }

    val filteredCharacters = remember(characters, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isBlank()) characters else characters.filter {
            it.name.lowercase().contains(q) ||
                it.title.lowercase().contains(q) ||
                it.faction.lowercase().contains(q) ||
                it.summonChant.lowercase().contains(q)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(NexusBackground)
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            NexusSectionHeader(
                title = if (subTab == 0) {
                    worldBible?.worldName?.ifBlank { "Canon World Bible" } ?: "Canon World Bible"
                } else {
                    "RP Character Personas"
                },
                subtitle = if (subTab == 0) {
                    val src = worldBible?.sourceLabel ?: "Local Cache"
                    "Read-only player archive · $src"
                } else {
                    "Personal BigInt LP character sheets, summon chants & Memorial filters"
                },
                trailing = {
                    if (subTab == 0) {
                        // Collapsible Sync Sheet trigger — strictly NO wiki authoring buttons
                        OutlinedButton(
                            onClick = {
                                viewModel.clearWikiSyncState()
                                showSyncSheet = true
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            border = BorderStroke(1.dp, NexusCyan.copy(alpha = 0.7f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = NexusCyan),
                            modifier = Modifier.testTag("wiki_open_sync_sheet_button")
                        ) {
                            Icon(Icons.Default.Sync, contentDescription = "Sync canon wiki", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Sync", style = MaterialTheme.typography.labelMedium)
                        }
                    } else if (canEditPersonas) {
                        Button(
                            onClick = { showCreateCharacter = true },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = NexusViolet, contentColor = NexusBackground),
                            modifier = Modifier.testTag("lore_create_persona_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Persona", style = MaterialTheme.typography.labelMedium)
                        }
                    } else {
                        NexusPillBadge(text = "VIEWER · READ-ONLY", accentColor = NexusGold)
                    }
                }
            )
        }

        TabRow(
            selectedTabIndex = subTab,
            containerColor = NexusSurface,
            contentColor = NexusCyan,
            indicator = { tabPositions ->
                TabRowDefaults.SecondaryIndicator(
                    modifier = Modifier.tabIndicatorOffset(tabPositions[subTab]),
                    color = if (subTab == 0) NexusCyan else NexusViolet
                )
            }
        ) {
            Tab(
                selected = subTab == 0,
                onClick = { subTab = 0 },
                text = {
                    Text(
                        text = "Canon Wiki (${worldBible?.entries?.size ?: 0})",
                        style = MaterialTheme.typography.labelLarge
                    )
                },
                modifier = Modifier.testTag("lore_tab_wiki")
            )
            Tab(
                selected = subTab == 1,
                onClick = { subTab = 1 },
                text = {
                    Text(
                        text = "RP Personas (${characters.size})",
                        style = MaterialTheme.typography.labelLarge
                    )
                },
                modifier = Modifier.testTag("lore_tab_personas")
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            if (subTab == 0) {
                                "Search canon entries, species, traits, eras, or tags..."
                            } else {
                                "Search RP personas, factions, or summon chants..."
                            }
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search lore",
                            tint = if (subTab == 0) NexusCyan else NexusViolet
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear search", tint = NexusTextMuted)
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lore_search_input")
                )
            }

            if (subTab == 0) {
                // Bucket Filter Chips (All, Characters, Factions, Locations, Species, Lore, Items)
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        WikiFilterBucket.entries.forEach { bucket ->
                            val count = bucketCounts[bucket] ?: 0
                            val accent = bucketAccentColor(bucket)
                            val selected = selectedBucket == bucket
                            FilterChip(
                                selected = selected,
                                onClick = { selectedBucket = bucket },
                                label = {
                                    Text(
                                        text = "${bucket.label} ($count)",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = NexusSurface,
                                    labelColor = NexusTextSecondary,
                                    selectedContainerColor = accent.copy(alpha = 0.2f),
                                    selectedLabelColor = accent
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    borderColor = NexusBorder,
                                    selectedBorderColor = accent
                                ),
                                modifier = Modifier.testTag("wiki_bucket_${bucket.key}")
                            )
                        }
                    }
                }

                if (filteredWikiEntries.isEmpty()) {
                    item {
                        NexusEmptyStateCard(
                            title = "No matching canon entries",
                            subtitle = "Adjust your bucket filter or tap Sync in the header to import a LoreWeaver world_bible.json bundle."
                        )
                    }
                } else {
                    items(filteredWikiEntries, key = { it.id }) { entry ->
                        ReadOnlyWikiEntryCard(
                            entry = entry,
                            relationshipCount = relationshipCountsByEntry[entry.id] ?: 0,
                            viewModel = viewModel,
                            mediaCacheEpoch = mediaCacheEpoch,
                            onOpen = {
                                readingStack.clear()
                                readingStack.add(entry.id)
                            }
                        )
                    }
                }
            } else {
                if (filteredCharacters.isEmpty()) {
                    item {
                        NexusEmptyStateCard(
                            title = "No RP personas found",
                            subtitle = "Create an RP Character Persona with summon chant, deck link, and BigInt LP."
                        )
                    }
                } else {
                    items(filteredCharacters, key = { it.id }) { persona ->
                        RpCharacterCard(
                            character = persona,
                            linkedDeck = decks.find { it.id == persona.linkedDeckId },
                            onLoadDeck = { deck -> viewModel.loadDeckIntoTabletop(deck, navigateToBoard = true) },
                            onBroadcastChant = {
                                viewModel.prepareBroadcastAndNavigate(
                                    DiscordBroadcastDraft(
                                        username = persona.name,
                                        avatarUrl = persona.avatarUrl,
                                        title = "${persona.name} — ${persona.title}",
                                        body = "**Summon Chant:**\n> \"${persona.summonChant}\"\n\n*\"${persona.catchphrase}\"*",
                                        footer = "Faction: ${persona.faction} · Nexus Master Hub",
                                        accentHex = 0xB388FF,
                                        fields = listOf(
                                            "Current LP" to BigIntMath.formatWithCommas(persona.currentLp),
                                            "Faction" to persona.faction.ifBlank { "Independent" }
                                        )
                                    )
                                )
                            },
                            onDelete = if (persona.isUserCreated && canEditPersonas) {
                                { viewModel.deleteRpCharacter(persona.id) }
                            } else null,
                            onFeedback = { viewModel.showStatus(it) }
                        )
                    }
                }
            }
        }
    }

    // Audience-Clean Read-Only Dossier Dialog
    val currentSnapshot = worldBible
    if (activeReadingEntry != null && currentSnapshot != null) {
        ReadOnlyWikiDetailDialog(
            entry = activeReadingEntry,
            snapshot = currentSnapshot,
            viewModel = viewModel,
            mediaCacheEpoch = mediaCacheEpoch,
            canNavigateBack = readingStack.size > 1,
            onNavigateBack = {
                if (readingStack.size > 1) {
                    readingStack.removeAt(readingStack.lastIndex)
                }
            },
            onNavigateToEntry = { nextEntry ->
                if (readingStack.lastOrNull() != nextEntry.id) {
                    readingStack.add(nextEntry.id)
                }
            },
            onDismiss = { readingStack.clear() }
        )
    }

    // Collapsible Sync / Source Setup Sheet
    if (showSyncSheet) {
        WikiSyncSourceSheet(
            snapshot = worldBible,
            cachedMediaCount = cachedMediaCount,
            savedRemoteUrl = configPrefs.wikiRemoteUrl,
            hasSavedSafFolder = configPrefs.wikiSafTreeUri.isNotBlank(),
            syncState = wikiSyncState,
            onPickSafFolder = { safFolderLauncher.launch(null) },
            onResyncSafFolder = { viewModel.resyncSavedWikiSafFolder() },
            onPickSingleFile = {
                singleFileLauncher.launch(arrayOf("application/json", "text/markdown", "text/plain", "*/*"))
            },
            onManualHttpsSync = { url, downloadMedia ->
                viewModel.syncWikiFromRemoteHttpsUrl(url, downloadMedia)
            },
            onResetCache = { viewModel.resetWikiCacheToBundled() },
            onDismiss = { showSyncSheet = false }
        )
    }

    // Personal RP Character Sheet Creation (Tab 1 only)
    if (showCreateCharacter && canEditPersonas) {
        CreateCharacterDialog(
            decks = decks,
            onDismiss = { showCreateCharacter = false },
            onSave = { persona ->
                viewModel.saveRpCharacter(persona)
                showCreateCharacter = false
            }
        )
    }
}

@Composable
private fun RpCharacterCard(
    character: RpCharacter,
    linkedDeck: DeckEntry?,
    onLoadDeck: (DeckEntry) -> Unit,
    onBroadcastChant: () -> Unit,
    onDelete: (() -> Unit)?,
    onFeedback: (String) -> Unit
) {
    val json = remember(character) { JsonExportUtil.characterToJson(character) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = NexusSurface,
        border = BorderStroke(1.dp, NexusViolet.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("persona_card_${character.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                NexusArtworkImage(
                    imageUrl = character.avatarUrl,
                    contentDescription = character.name,
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(character.name, style = MaterialTheme.typography.titleLarge, color = NexusTextPrimary)
                    Text(character.title, style = MaterialTheme.typography.labelMedium, color = NexusViolet)
                    if (character.faction.isNotBlank()) {
                        Text(character.faction, style = MaterialTheme.typography.labelSmall, color = NexusTextMuted)
                    }
                }
                if (onDelete != null) {
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete persona", tint = NexusDanger)
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = NexusBackground,
                border = BorderStroke(1.dp, NexusCyan.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("CURRENT LP (BIGINT)", style = MaterialTheme.typography.labelSmall, color = NexusTextMuted)
                    Text(
                        text = BigIntMath.formatWithCommas(character.currentLp),
                        fontFamily = MonoFontFamily,
                        style = MaterialTheme.typography.labelLarge,
                        color = NexusCyan
                    )
                }
            }

            if (character.catchphrase.isNotBlank()) {
                Text(
                    text = "\"${character.catchphrase}\"",
                    style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                    color = NexusGold
                )
            }

            if (character.memorialFilters.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    character.memorialFilters.forEach { f ->
                        NexusPillBadge(text = f, accentColor = NexusGold)
                    }
                }
            }

            if (character.summonChant.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = NexusBackground,
                    border = BorderStroke(1.dp, NexusBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("SUMMON CHANT", style = MaterialTheme.typography.labelSmall, color = NexusViolet)
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(character.summonChant, style = MaterialTheme.typography.bodySmall, color = NexusTextPrimary)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onBroadcastChant,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("persona_broadcast_${character.id}"),
                    colors = ButtonDefaults.buttonColors(containerColor = NexusViolet, contentColor = NexusBackground)
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("RP Broadcast", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                }

                if (linkedDeck != null) {
                    OutlinedButton(
                        onClick = { onLoadDeck(linkedDeck) },
                        modifier = Modifier.weight(1f),
                        border = BorderStroke(1.dp, NexusCyan),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = NexusCyan)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Load Deck", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            JsonExportActionRow(
                jsonPayload = json,
                exportTitle = character.id,
                onFeedback = onFeedback
            )
        }
    }
}

@Composable
private fun CreateCharacterDialog(
    decks: List<DeckEntry>,
    onDismiss: () -> Unit,
    onSave: (RpCharacter) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var faction by remember { mutableStateOf("") }
    var avatarUrl by remember { mutableStateOf("local://img_avatar_duelist") }
    var catchphrase by remember { mutableStateOf("") }
    var summonChant by remember { mutableStateOf("") }
    var currentLp by remember { mutableStateOf("8000") }
    var linkedDeckId by remember { mutableStateOf(decks.firstOrNull()?.id ?: "") }
    val selectedMemorialFilters = remember { mutableStateListOf<String>() }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NexusCard,
        title = { Text("Create RP Character Persona", color = NexusTextPrimary) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Character Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title / Epithet") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = faction,
                    onValueChange = { faction = it },
                    label = { Text("Faction / Guild") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = currentLp,
                    onValueChange = { currentLp = it },
                    label = { Text("Current BigInt LP (e.g. 999999999999999999999)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = catchphrase,
                    onValueChange = { catchphrase = it },
                    label = { Text("Catchphrase") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = summonChant,
                    onValueChange = { summonChant = it },
                    label = { Text("Signature Summon Chant") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = avatarUrl,
                    onValueChange = { avatarUrl = it },
                    label = { Text("Avatar URL (https:// or local://img_avatar_duelist)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "Avatar / Memorial Forge Filters 19-21 (Dossiers Only)",
                    style = MaterialTheme.typography.labelSmall,
                    color = NexusGold
                )
                AVATAR_MEMORIAL_FILTERS_19_21.forEach { filterLabel ->
                    val checked = filterLabel in selectedMemorialFilters
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (checked) selectedMemorialFilters.remove(filterLabel)
                                else selectedMemorialFilters.add(filterLabel)
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { isChecked ->
                                if (isChecked && filterLabel !in selectedMemorialFilters) {
                                    selectedMemorialFilters.add(filterLabel)
                                } else if (!isChecked) {
                                    selectedMemorialFilters.remove(filterLabel)
                                }
                            }
                        )
                        Text(
                            text = filterLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = NexusTextPrimary
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.trim().isBlank()) return@Button
                    val slug = name.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
                    onSave(
                        RpCharacter(
                            id = "char-${slug.ifBlank { "rp" }}-${UUID.randomUUID().toString().take(4)}",
                            name = name.trim(),
                            title = title.trim().ifBlank { "Nexus Duelist" },
                            avatarUrl = avatarUrl.trim(),
                            faction = faction.trim().ifBlank { "Independent" },
                            catchphrase = catchphrase.trim(),
                            summonChant = summonChant.trim(),
                            linkedDeckId = linkedDeckId,
                            currentLp = if (BigIntMath.isValidBigInt(currentLp)) {
                                BigIntMath.parseOrZero(currentLp).toString()
                            } else "8000",
                            bio = "",
                            memorialFilters = selectedMemorialFilters.toList(),
                            isUserCreated = true
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = NexusViolet, contentColor = NexusBackground)
            ) { Text("Save Persona") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = NexusTextSecondary) }
        }
    )
}
