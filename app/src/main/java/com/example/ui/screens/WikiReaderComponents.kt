package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.wiki.ReadOnlyWikiEntry
import com.example.data.wiki.ReadOnlyWorldBibleSnapshot
import com.example.data.wiki.WikiFilterBucket
import com.example.data.wiki.WikiMediaPlate
import com.example.data.wiki.WikiSpeciesBadge
import com.example.data.wiki.WikiSyncState
import com.example.data.wiki.WorldBibleWikiParser
import com.example.ui.NexusViewModel
import com.example.ui.components.MarkdownLiteRenderer
import com.example.ui.components.NexusPillBadge
import com.example.ui.components.openSafeExternalUrl
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.NexusBackground
import com.example.ui.theme.NexusBorder
import com.example.ui.theme.NexusCard
import com.example.ui.theme.NexusCyan
import com.example.ui.theme.NexusDanger
import com.example.ui.theme.NexusEmerald
import com.example.ui.theme.NexusGold
import com.example.ui.theme.NexusMagenta
import com.example.ui.theme.NexusSurface
import com.example.ui.theme.NexusTextMuted
import com.example.ui.theme.NexusTextPrimary
import com.example.ui.theme.NexusTextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun bucketAccentColor(bucket: WikiFilterBucket): Color = when (bucket) {
    WikiFilterBucket.ALL -> NexusCyan
    WikiFilterBucket.CHARACTERS -> NexusCyan
    WikiFilterBucket.FACTIONS -> NexusGold
    WikiFilterBucket.LOCATIONS -> NexusEmerald
    WikiFilterBucket.SPECIES -> NexusMagenta
    WikiFilterBucket.LORE -> NexusCyan
    WikiFilterBucket.ITEMS -> NexusGold
}

@Composable
internal fun rememberLocalWikiPlateBitmap(
    viewModel: NexusViewModel,
    plate: WikiMediaPlate,
    maxDimensionPx: Int,
    cacheEpoch: Int
): ImageBitmap? {
    val bitmap by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = plate.filename,
        key2 = plate.relativePath,
        key3 = "$maxDimensionPx:$cacheEpoch"
    ) {
        value = viewModel.decodeWikiMediaBitmap(plate, maxDimensionPx)?.asImageBitmap()
    }
    return bitmap
}

/**
 * Hardware-Foundry Obsidian read-only entry card (#121826 surface, #00E5FF + gold/magenta/emerald badges).
 * Strictly zero edit/delete authoring controls.
 */
@Composable
internal fun ReadOnlyWikiEntryCard(
    entry: ReadOnlyWikiEntry,
    relationshipCount: Int,
    viewModel: NexusViewModel,
    mediaCacheEpoch: Int,
    onOpen: () -> Unit
) {
    val accent = bucketAccentColor(entry.bucket)
    val leadPlate = entry.media.firstOrNull()
    val leadBitmap = leadPlate?.let {
        rememberLocalWikiPlateBitmap(viewModel, it, maxDimensionPx = 320, cacheEpoch = mediaCacheEpoch)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = NexusSurface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onOpen)
            .testTag("wiki_entry_${entry.id}")
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            if (leadBitmap != null) {
                Image(
                    bitmap = leadBitmap,
                    contentDescription = leadPlate.caption.ifBlank { entry.title },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NexusPillBadge(
                        text = entry.rawCategory.ifBlank { entry.bucket.label },
                        accentColor = accent
                    )
                    if (entry.status.isNotBlank()) {
                        NexusPillBadge(
                            text = entry.status,
                            accentColor = NexusEmerald
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    if (entry.eraTag.isNotBlank()) {
                        Text(
                            text = entry.eraTag,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = NexusTextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = NexusTextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (entry.subtitle.isNotBlank()) {
                    Text(
                        text = entry.subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                entry.species?.let { sp ->
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        NexusPillBadge(text = sp.badge, accentColor = NexusMagenta)
                        if (sp.tier.isNotBlank()) {
                            NexusPillBadge(text = sp.tier, accentColor = NexusGold)
                        }
                    }
                }

                if (entry.summary.isNotBlank()) {
                    Text(
                        text = entry.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = NexusTextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (relationshipCount > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Hub,
                                contentDescription = null,
                                tint = NexusCyan,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "$relationshipCount link${if (relationshipCount == 1) "" else "s"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = NexusCyan
                            )
                        }
                    }
                    if (entry.media.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Image,
                                contentDescription = null,
                                tint = NexusGold,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "${entry.media.size} plate${if (entry.media.size == 1) "" else "s"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = NexusGold
                            )
                        }
                    }
                    if (entry.tags.isNotEmpty()) {
                        Text(
                            text = entry.tags.take(3).joinToString(" · ") { "#$it" },
                            style = MaterialTheme.typography.labelSmall,
                            color = NexusTextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * Audience-Clean Read-Only Canon Dossier Reader with:
 * - Bidirectional relationship navigation stack
 * - Local downsampled textbook media plates + tap-to-zoom lightbox
 * - Species badge hardware readout
 * - Strictly ZERO Create / Edit / Delete buttons
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReadOnlyWikiDetailDialog(
    entry: ReadOnlyWikiEntry,
    snapshot: ReadOnlyWorldBibleSnapshot,
    viewModel: NexusViewModel,
    mediaCacheEpoch: Int,
    canNavigateBack: Boolean,
    onNavigateBack: () -> Unit,
    onNavigateToEntry: (ReadOnlyWikiEntry) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val accent = bucketAccentColor(entry.bucket)
    val relationships = remember(snapshot, entry.id) {
        WorldBibleWikiParser.resolveRelationshipsForEntry(snapshot, entry.id)
    }
    var lightboxPlate by remember { mutableStateOf<WikiMediaPlate?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp)
                .testTag("wiki_readonly_reader_dialog"),
            shape = RoundedCornerShape(18.dp),
            color = NexusBackground,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top Dossier Header Bar
                Surface(
                    color = NexusSurface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (canNavigateBack) {
                            IconButton(
                                onClick = onNavigateBack,
                                modifier = Modifier.testTag("wiki_reader_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Previous canon entry",
                                    tint = NexusCyan
                                )
                            }
                        } else {
                            Spacer(modifier = Modifier.width(8.dp))
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                NexusPillBadge(
                                    text = entry.rawCategory.ifBlank { entry.bucket.label },
                                    accentColor = accent
                                )
                                NexusPillBadge(
                                    text = entry.status.ifBlank { "Canon" },
                                    accentColor = NexusEmerald
                                )
                                NexusPillBadge(
                                    text = "READ-ONLY",
                                    accentColor = NexusGold
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = entry.title,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = NexusTextPrimary
                            )
                            if (entry.subtitle.isNotBlank() || entry.eraTag.isNotBlank()) {
                                val metaLine = listOfNotNull(
                                    entry.subtitle.takeIf { it.isNotBlank() },
                                    entry.eraTag.takeIf { it.isNotBlank() }
                                ).joinToString(" · ")
                                Text(
                                    text = metaLine,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = NexusTextSecondary
                                )
                            }
                        }

                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("wiki_reader_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close canon reader",
                                tint = NexusTextSecondary
                            )
                        }
                    }
                }

                HorizontalDivider(color = NexusBorder)

                // Scrollable Dossier Body
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Textbook Media Plates
                    if (entry.media.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "TEXTBOOK MEDIA PLATES (${entry.media.size})",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = MonoFontFamily,
                                color = NexusGold
                            )
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                entry.media.forEach { plate ->
                                    WikiMediaPlateCard(
                                        plate = plate,
                                        viewModel = viewModel,
                                        mediaCacheEpoch = mediaCacheEpoch,
                                        onInspect = { lightboxPlate = plate }
                                    )
                                }
                            }
                        }
                    }

                    // Species Badge Readout
                    entry.species?.let { sp ->
                        SpeciesBadgeSpecCard(species = sp)
                    }

                    // Summary Callout
                    if (entry.summary.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = NexusSurface,
                            border = BorderStroke(1.dp, NexusCyan.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "ARCHIVE SUMMARY",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = MonoFontFamily,
                                    color = NexusCyan
                                )
                                Text(
                                    text = entry.summary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = NexusTextPrimary
                                )
                            }
                        }
                    }

                    // Canonical Markdown Body
                    if (entry.content.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = NexusSurface,
                            border = BorderStroke(1.dp, NexusBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                MarkdownLiteRenderer(markdown = entry.content)
                            }
                        }
                    }

                    // Visual Traits & Traits
                    if (entry.visualTraits.isNotEmpty()) {
                        TraitSectionBlock(
                            label = "VISUAL TRAITS",
                            items = entry.visualTraits,
                            accent = NexusMagenta
                        )
                    }
                    if (entry.traits.isNotEmpty()) {
                        TraitSectionBlock(
                            label = "CANON TRAITS",
                            items = entry.traits,
                            accent = NexusEmerald
                        )
                    }
                    if (entry.tags.isNotEmpty()) {
                        TraitSectionBlock(
                            label = "INDEX TAGS",
                            items = entry.tags.map { "#$it" },
                            accent = NexusCyan
                        )
                    }

                    // Linked Relationship Graph Navigation
                    if (relationships.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "LINKED RELATIONSHIPS (${relationships.size})",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = MonoFontFamily,
                                color = NexusCyan
                            )
                            relationships.forEach { rel ->
                                val linkedTarget = rel.targetEntry
                                val targetAccent = linkedTarget?.let { bucketAccentColor(it.bucket) } ?: NexusTextMuted
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = NexusSurface,
                                    border = BorderStroke(1.dp, targetAccent.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .then(
                                            if (linkedTarget != null) {
                                                Modifier.clickable { onNavigateToEntry(linkedTarget) }
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .testTag("wiki_rel_${rel.edge.sourceId}_${rel.edge.targetId}")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (rel.isOutgoing) {
                                                Icons.AutoMirrored.Filled.ArrowForward
                                            } else {
                                                Icons.AutoMirrored.Filled.ArrowBack
                                            },
                                            contentDescription = null,
                                            tint = targetAccent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = rel.edge.label.ifBlank { rel.edge.relationshipType },
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = MonoFontFamily,
                                                color = NexusGold
                                            )
                                            Text(
                                                text = linkedTarget?.title
                                                    ?: if (rel.isOutgoing) rel.edge.targetId else rel.edge.sourceId,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = NexusTextPrimary
                                            )
                                        }
                                        if (linkedTarget != null) {
                                            NexusPillBadge(
                                                text = linkedTarget.bucket.label,
                                                accentColor = targetAccent
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Safe HTTPS External Links
                    val safeLinks = remember(entry.externalLinks) {
                        entry.externalLinks.filter { it.trim().startsWith("https://", ignoreCase = true) }
                    }
                    if (safeLinks.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "EXTERNAL REFERENCES",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = MonoFontFamily,
                                color = NexusTextMuted
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                safeLinks.forEach { link ->
                                    OutlinedButton(
                                        onClick = {
                                            openSafeExternalUrl(context, link) { err ->
                                                viewModel.showStatus(err)
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        border = BorderStroke(1.dp, NexusCyan.copy(alpha = 0.55f)),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = NexusCyan)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = link.removePrefix("https://").take(36),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Full-Resolution Downsampled Media Plate Lightbox
    lightboxPlate?.let { plate ->
        val fullBitmap = rememberLocalWikiPlateBitmap(
            viewModel = viewModel,
            plate = plate,
            maxDimensionPx = 1600,
            cacheEpoch = mediaCacheEpoch
        )
        AlertDialog(
            onDismissRequest = { lightboxPlate = null },
            containerColor = NexusSurface,
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    NexusPillBadge(text = plate.slot, accentColor = NexusGold)
                    Text(
                        text = plate.caption.ifBlank { plate.filename },
                        style = MaterialTheme.typography.titleMedium,
                        color = NexusTextPrimary
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (fullBitmap != null) {
                        Image(
                            bitmap = fullBitmap,
                            contentDescription = plate.caption.ifBlank { plate.filename },
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 180.dp, max = 380.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(NexusBackground)
                        )
                    } else {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = NexusBackground,
                            border = BorderStroke(1.dp, NexusBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Image,
                                    contentDescription = null,
                                    tint = NexusTextMuted,
                                    modifier = Modifier.size(32.dp)
                                )
                                Text(
                                    text = "Local plate not cached yet",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = NexusTextPrimary
                                )
                                Text(
                                    text = "Import the LoreWeaver folder via Sync to cache ${plate.filename} locally.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NexusTextMuted
                                )
                            }
                        }
                    }
                    if (plate.filename.isNotBlank()) {
                        Text(
                            text = "File: ${plate.relativePath.ifBlank { plate.filename }}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = NexusTextMuted
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { lightboxPlate = null }) {
                    Text("Close", color = NexusCyan)
                }
            }
        )
    }
}

@Composable
private fun WikiMediaPlateCard(
    plate: WikiMediaPlate,
    viewModel: NexusViewModel,
    mediaCacheEpoch: Int,
    onInspect: () -> Unit
) {
    val bmp = rememberLocalWikiPlateBitmap(
        viewModel = viewModel,
        plate = plate,
        maxDimensionPx = 480,
        cacheEpoch = mediaCacheEpoch
    )
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = NexusSurface,
        border = BorderStroke(1.dp, NexusGold.copy(alpha = 0.45f)),
        modifier = Modifier
            .width(176.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onInspect)
    ) {
        Column {
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = plate.caption.ifBlank { plate.filename },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(112.dp)
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(112.dp)
                        .background(NexusCard),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Image,
                            contentDescription = null,
                            tint = NexusGold.copy(alpha = 0.7f),
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = plate.filename.ifBlank { plate.slot },
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = NexusTextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Column(
                modifier = Modifier.padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = plate.slot.uppercase(Locale.US),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = MonoFontFamily,
                    color = NexusGold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = plate.caption.ifBlank { plate.filename },
                    style = MaterialTheme.typography.bodySmall,
                    color = NexusTextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeciesBadgeSpecCard(species: WikiSpeciesBadge) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = NexusSurface,
        border = BorderStroke(1.dp, NexusMagenta.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Verified,
                    contentDescription = null,
                    tint = NexusMagenta,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "SPECIES CLASSIFICATION",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = MonoFontFamily,
                    color = NexusMagenta
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                NexusPillBadge(text = species.badge, accentColor = NexusMagenta)
                if (species.tier.isNotBlank()) {
                    NexusPillBadge(text = "Tier: ${species.tier}", accentColor = NexusGold)
                }
                if (species.code.isNotBlank()) {
                    NexusPillBadge(text = species.code, accentColor = NexusCyan)
                }
                species.dex?.let {
                    NexusPillBadge(text = "Dex #${it.toString().padStart(3, '0')}", accentColor = NexusEmerald)
                }
                species.form?.let {
                    NexusPillBadge(text = "Form: $it", accentColor = NexusCyan)
                }
                if (species.headDex != null && species.bodyDex != null) {
                    NexusPillBadge(
                        text = "Fusion H#${species.headDex} / B#${species.bodyDex}",
                        accentColor = NexusMagenta
                    )
                }
                species.fakemonCode?.let {
                    NexusPillBadge(text = "Fakemon: $it", accentColor = NexusGold)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TraitSectionBlock(
    label: String,
    items: List<String>,
    accent: Color
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = MonoFontFamily,
            color = accent
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items.forEach { item ->
                NexusPillBadge(text = item, accentColor = accent)
            }
        }
    }
}

/**
 * Collapsible Obsidian Hardware-Foundry Sync & Source Setup Sheet.
 * Enforces Local-Files-First handshake: remote HTTPS fetch triggers ONLY on explicit tap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WikiSyncSourceSheet(
    snapshot: ReadOnlyWorldBibleSnapshot?,
    cachedMediaCount: Int,
    savedRemoteUrl: String,
    hasSavedSafFolder: Boolean,
    syncState: WikiSyncState,
    onPickSafFolder: () -> Unit,
    onResyncSafFolder: () -> Unit,
    onPickSingleFile: () -> Unit,
    onManualHttpsSync: (url: String, downloadMedia: Boolean) -> Unit,
    onResetCache: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var remoteUrlInput by remember(savedRemoteUrl) { mutableStateOf(savedRemoteUrl) }
    var downloadRemoteMedia by remember { mutableStateOf(true) }
    val isSyncing = syncState is WikiSyncState.Syncing

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = NexusSurface,
        contentColor = NexusTextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp)
                .testTag("wiki_sync_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Canon Wiki Sync & Sources",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = NexusTextPrimary
                    )
                    Text(
                        text = "Local-files-first cache · Zero background network traffic",
                        style = MaterialTheme.typography.bodySmall,
                        color = NexusCyan
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close sync sheet", tint = NexusTextSecondary)
                }
            }

            // Active Cache Telemetry Card
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = NexusBackground,
                border = BorderStroke(1.dp, NexusBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = snapshot?.worldName ?: "No Canon Loaded",
                        style = MaterialTheme.typography.titleSmall,
                        color = NexusTextPrimary
                    )
                    Text(
                        text = "Source: ${snapshot?.sourceLabel ?: "None"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = NexusGold
                    )
                    val syncedLabel = snapshot?.syncedAtMillis?.takeIf { it > 0L }?.let { millis ->
                        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(millis))
                    } ?: "Bundled offline snapshot"
                    Text(
                        text = "${snapshot?.entries?.size ?: 0} entries · ${snapshot?.links?.size ?: 0} links · $cachedMediaCount local media plates",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = MonoFontFamily,
                        color = NexusCyan
                    )
                    Text(
                        text = "Last synced: $syncedLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = NexusTextMuted
                    )
                }
            }

            // Real Sync State Banner (zero fake progress bars)
            when (syncState) {
                is WikiSyncState.Syncing -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = NexusCyan.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, NexusCyan.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = NexusCyan,
                                strokeWidth = 2.dp
                            )
                            Text(syncState.message, style = MaterialTheme.typography.bodySmall, color = NexusTextPrimary)
                        }
                    }
                }
                is WikiSyncState.Success -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = NexusEmerald.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, NexusEmerald.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = syncState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = NexusEmerald,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                is WikiSyncState.Error -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = NexusDanger.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, NexusDanger.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = syncState.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = NexusDanger,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                WikiSyncState.Idle -> Unit
            }

            // Section 1: Local LoreWeaver Folder & Single File Import (SAF)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "1. LOCAL LOREWEAVER EXPORT (RECOMMENDED)",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = MonoFontFamily,
                    color = NexusEmerald
                )
                Button(
                    onClick = onPickSafFolder,
                    enabled = !isSyncing,
                    colors = ButtonDefaults.buttonColors(containerColor = NexusCyan, contentColor = NexusBackground),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wiki_import_saf_folder_button")
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Import LoreWeaver Folder (JSON/MD + Media)", style = MaterialTheme.typography.labelLarge)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onPickSingleFile,
                        enabled = !isSyncing,
                        border = BorderStroke(1.dp, NexusCyan.copy(alpha = 0.6f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = NexusCyan),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("wiki_import_single_file_button")
                    ) {
                        Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Import .json / .md", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                    if (hasSavedSafFolder) {
                        OutlinedButton(
                            onClick = onResyncSafFolder,
                            enabled = !isSyncing,
                            border = BorderStroke(1.dp, NexusEmerald.copy(alpha = 0.6f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = NexusEmerald),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("wiki_resync_saf_folder_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Re-scan Folder", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    }
                }
            }

            HorizontalDivider(color = NexusBorder)

            // Section 2: Manual On-Demand HTTPS Sync (NEVER auto-fetched!)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "2. MANUAL REMOTE HTTPS SYNC (ON-DEMAND ONLY)",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = MonoFontFamily,
                    color = NexusGold
                )
                OutlinedTextField(
                    value = remoteUrlInput,
                    onValueChange = { remoteUrlInput = it },
                    label = { Text("Canonical world_bible.json or .md HTTPS URL") },
                    placeholder = { Text("https://.../world_bible.json") },
                    singleLine = true,
                    enabled = !isSyncing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wiki_remote_url_input")
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isSyncing) { downloadRemoteMedia = !downloadRemoteMedia },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = downloadRemoteMedia,
                        onCheckedChange = { downloadRemoteMedia = it },
                        enabled = !isSyncing
                    )
                    Text(
                        text = "Cache referenced HTTPS media plates locally",
                        style = MaterialTheme.typography.bodySmall,
                        color = NexusTextSecondary
                    )
                }
                Button(
                    onClick = { onManualHttpsSync(remoteUrlInput, downloadRemoteMedia) },
                    enabled = !isSyncing && remoteUrlInput.trim().startsWith("https://", ignoreCase = true),
                    colors = ButtonDefaults.buttonColors(containerColor = NexusGold, contentColor = NexusBackground),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wiki_manual_https_sync_button")
                ) {
                    Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Sync Now (Manual HTTPS Fetch)", style = MaterialTheme.typography.labelLarge)
                }
            }

            HorizontalDivider(color = NexusBorder)

            OutlinedButton(
                onClick = onResetCache,
                enabled = !isSyncing,
                border = BorderStroke(1.dp, NexusDanger.copy(alpha = 0.55f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = NexusDanger),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wiki_reset_cache_button")
            ) {
                Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Clear Local Wiki Cache & Restore Bundled Canon", style = MaterialTheme.typography.labelMedium)
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
