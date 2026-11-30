package com.example.data.wiki

/**
 * Pure-Kotlin parser, query helper, and cache serializer for #4 LoreWeaver's canonical
 * `world_bible.json` (plus `.md` fallback and legacy bundled `wikis.json`).
 *
 * Strictly zero android.*, zero org.json.*, and zero java.util.Base64 imports.
 */
object WorldBibleWikiParser {

    private const val DEFAULT_SCHEMA_VERSION = "1.0.0"

    // =========================================================================
    // PUBLIC PARSING API
    // =========================================================================

    fun parseWorldBibleJson(
        rawJson: String,
        sourceLabel: String = "world_bible.json",
        syncedAtMillis: Long = 0L
    ): WorldBibleParseResult {
        val trimmed = rawJson.trim()
        if (trimmed.isBlank()) {
            return WorldBibleParseResult.Failure("Canon JSON file is empty.")
        }

        val parsedRoot = try {
            MinimalJsonParser(trimmed).parseRoot()
        } catch (e: JsonParseException) {
            return WorldBibleParseResult.Failure("Invalid world_bible.json syntax: ${e.message}")
        }

        return when (parsedRoot) {
            is JsonVal.Obj -> parseRootObject(parsedRoot, sourceLabel, syncedAtMillis)
            is JsonVal.Arr -> {
                val entries = parseEntriesList(parsedRoot)
                if (entries.isEmpty()) {
                    WorldBibleParseResult.Failure("JSON array contained zero readable wiki entries.")
                } else {
                    WorldBibleParseResult.Success(
                        ReadOnlyWorldBibleSnapshot(
                            schemaVersion = DEFAULT_SCHEMA_VERSION,
                            worldName = "Project MPV Canon",
                            sourceLabel = sourceLabel,
                            publishedAtMillis = 0L,
                            syncedAtMillis = syncedAtMillis,
                            entries = entries,
                            links = emptyList()
                        )
                    )
                }
            }
            else -> WorldBibleParseResult.Failure("Expected a JSON object or array at the root of world_bible.json.")
        }
    }

    /**
     * Parses a LoreWeaver Markdown fallback (`world_bible.md` or standalone lore `.md`)
     * into a structured read-only snapshot, extracting optional YAML frontmatter,
     * Markdown sections, inline `![caption](path)` media plates, and `[[Target]]` edges.
     */
    fun parseMarkdownFallback(
        rawMarkdown: String,
        fileName: String = "world_bible.md",
        sourceLabel: String = "Markdown Fallback",
        syncedAtMillis: Long = 0L
    ): WorldBibleParseResult {
        val normalized = rawMarkdown.replace("\r\n", "\n").replace("\r", "\n").trim()
        if (normalized.isBlank()) {
            return WorldBibleParseResult.Failure("Markdown file \"$fileName\" is empty.")
        }

        val (frontmatter, bodyText) = extractFrontmatter(normalized)
        val defaultWorldName = frontmatter["world"]
            ?: frontmatter["worldName"]
            ?: frontmatter["world_name"]
            ?: fileName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ')
                .trim().ifBlank { "Project MPV Canon" }
        val defaultCategory = frontmatter["category"] ?: frontmatter["bucket"] ?: "Lore"
        val defaultEra = frontmatter["era"] ?: frontmatter["eraTag"] ?: frontmatter["era_tag"] ?: ""
        val defaultStatus = frontmatter["status"] ?: "Canon"
        val defaultTags = parseInlineList(frontmatter["tags"].orEmpty())

        val sections = splitMarkdownSections(bodyText, frontmatter["title"] ?: defaultWorldName)
        if (sections.isEmpty()) {
            return WorldBibleParseResult.Failure("No readable Markdown sections found in \"$fileName\".")
        }

        val entries = mutableListOf<ReadOnlyWikiEntry>()
        val rawWikiLinks = mutableListOf<Pair<String, String>>()
        val usedIds = mutableSetOf<String>()

        sections.forEachIndexed { index, sec ->
            val baseSlug = slugify(sec.title).ifBlank { "section-${index + 1}" }
            val uniqueId = makeUniqueId("md-$baseSlug", usedIds)
            val category = sec.inlineMeta["category"] ?: sec.inlineMeta["type"] ?: defaultCategory
            val era = sec.inlineMeta["era"] ?: sec.inlineMeta["era_tag"] ?: defaultEra
            val status = sec.inlineMeta["status"] ?: defaultStatus
            val subtitle = sec.inlineMeta["subtitle"] ?: ""
            val tags = (defaultTags + parseInlineList(sec.inlineMeta["tags"].orEmpty())).distinct()
            val traits = parseInlineList(sec.inlineMeta["traits"].orEmpty())
            val visualTraits = parseInlineList(sec.inlineMeta["visual_traits"].orEmpty())
            val plates = extractMarkdownMediaPlates(sec.body)
            val externalLinks = extractHttpsLinks(sec.body)
            val summary = sec.inlineMeta["summary"]
                ?: buildPlainSummary(sec.body)

            extractWikiLinkTargets(sec.body).forEach { targetTitle ->
                rawWikiLinks.add(uniqueId to targetTitle)
            }

            entries.add(
                ReadOnlyWikiEntry(
                    id = uniqueId,
                    title = sec.title,
                    bucket = WikiFilterBucket.fromKeyOrRaw(category),
                    rawCategory = category,
                    subtitle = subtitle,
                    eraTag = era,
                    status = status,
                    summary = summary,
                    content = sec.body.trim(),
                    visualTraits = visualTraits,
                    traits = traits,
                    tags = tags,
                    externalLinks = externalLinks,
                    species = null,
                    media = plates
                )
            )
        }

        val titleToId = entries.associateBy { it.title.lowercase() }.mapValues { it.value.id }
        val idSet = entries.map { it.id }.toSet()
        val edges = rawWikiLinks.mapNotNull { (srcId, targetRaw) ->
            val cleanTarget = targetRaw.trim()
            val targetId = when {
                cleanTarget in idSet -> cleanTarget
                titleToId[cleanTarget.lowercase()] != null -> titleToId[cleanTarget.lowercase()]!!
                else -> entries.firstOrNull { slugify(it.title) == slugify(cleanTarget) }?.id
            } ?: return@mapNotNull null
            if (targetId == srcId) return@mapNotNull null
            WikiRelationshipEdge(
                sourceId = srcId,
                targetId = targetId,
                relationshipType = "REFERENCES",
                label = "References"
            )
        }.distinct()

        return WorldBibleParseResult.Success(
            ReadOnlyWorldBibleSnapshot(
                schemaVersion = DEFAULT_SCHEMA_VERSION,
                worldName = defaultWorldName,
                sourceLabel = sourceLabel,
                publishedAtMillis = 0L,
                syncedAtMillis = syncedAtMillis,
                entries = entries,
                links = edges
            )
        )
    }

    /**
     * Auto-detects JSON vs Markdown content (useful for SAF / remote URL sync).
     */
    fun parseAuto(
        rawText: String,
        fileName: String = "world_bible.json",
        sourceLabel: String = fileName,
        syncedAtMillis: Long = 0L
    ): WorldBibleParseResult {
        val trimmed = rawText.trim()
        if (trimmed.isBlank()) {
            return WorldBibleParseResult.Failure("File \"$fileName\" is empty.")
        }
        val looksLikeJson = trimmed.startsWith("{") || trimmed.startsWith("[") ||
            fileName.endsWith(".json", ignoreCase = true)
        return if (looksLikeJson && (trimmed.startsWith("{") || trimmed.startsWith("["))) {
            parseWorldBibleJson(trimmed, sourceLabel, syncedAtMillis)
        } else {
            parseMarkdownFallback(trimmed, fileName, sourceLabel, syncedAtMillis)
        }
    }

    // =========================================================================
    // CACHE SERIALIZATION (LOSSLESS ROUND-TRIP FOR master_hub_wiki_cache.json)
    // =========================================================================

    fun serializeSnapshotToJson(snapshot: ReadOnlyWorldBibleSnapshot): String {
        val sb = StringBuilder(4096)
        sb.append("{\n")
        sb.append("  \"schemaVersion\": ").append(quoteJson(snapshot.schemaVersion)).append(",\n")
        sb.append("  \"worldName\": ").append(quoteJson(snapshot.worldName)).append(",\n")
        sb.append("  \"sourceLabel\": ").append(quoteJson(snapshot.sourceLabel)).append(",\n")
        sb.append("  \"publishedAtMillis\": ").append(snapshot.publishedAtMillis).append(",\n")
        sb.append("  \"syncedAtMillis\": ").append(snapshot.syncedAtMillis).append(",\n")
        sb.append("  \"entries\": [")
        snapshot.entries.forEachIndexed { idx, entry ->
            if (idx > 0) sb.append(",")
            sb.append("\n    {\n")
            sb.append("      \"id\": ").append(quoteJson(entry.id)).append(",\n")
            sb.append("      \"title\": ").append(quoteJson(entry.title)).append(",\n")
            sb.append("      \"bucket\": ").append(quoteJson(entry.bucket.key)).append(",\n")
            sb.append("      \"rawCategory\": ").append(quoteJson(entry.rawCategory)).append(",\n")
            sb.append("      \"subtitle\": ").append(quoteJson(entry.subtitle)).append(",\n")
            sb.append("      \"eraTag\": ").append(quoteJson(entry.eraTag)).append(",\n")
            sb.append("      \"status\": ").append(quoteJson(entry.status)).append(",\n")
            sb.append("      \"summary\": ").append(quoteJson(entry.summary)).append(",\n")
            sb.append("      \"content\": ").append(quoteJson(entry.content)).append(",\n")
            sb.append("      \"visualTraits\": ").append(serializeStringList(entry.visualTraits)).append(",\n")
            sb.append("      \"traits\": ").append(serializeStringList(entry.traits)).append(",\n")
            sb.append("      \"tags\": ").append(serializeStringList(entry.tags)).append(",\n")
            sb.append("      \"externalLinks\": ").append(serializeStringList(entry.externalLinks)).append(",\n")
            sb.append("      \"species\": ").append(serializeSpeciesBadge(entry.species)).append(",\n")
            sb.append("      \"media\": ").append(serializeMediaList(entry.media)).append("\n")
            sb.append("    }")
        }
        sb.append(if (snapshot.entries.isNotEmpty()) "\n  ],\n" else "],\n")
        sb.append("  \"links\": [")
        snapshot.links.forEachIndexed { idx, edge ->
            if (idx > 0) sb.append(",")
            sb.append("\n    {")
            sb.append("\"sourceId\": ").append(quoteJson(edge.sourceId)).append(", ")
            sb.append("\"targetId\": ").append(quoteJson(edge.targetId)).append(", ")
            sb.append("\"relationshipType\": ").append(quoteJson(edge.relationshipType)).append(", ")
            sb.append("\"label\": ").append(quoteJson(edge.label))
            sb.append("}")
        }
        sb.append(if (snapshot.links.isNotEmpty()) "\n  ]\n" else "]\n")
        sb.append("}")
        return sb.toString()
    }

    fun deserializeSnapshotFromJson(rawJson: String): WorldBibleParseResult {
        return parseWorldBibleJson(rawJson, sourceLabel = "Local Cache", syncedAtMillis = 0L)
    }

    // =========================================================================
    // PURE-KOTLIN SEARCH, BUCKET FILTERING & RELATIONSHIP GRAPH LOOKUP
    // =========================================================================

    fun filterEntries(
        snapshot: ReadOnlyWorldBibleSnapshot,
        bucket: WikiFilterBucket,
        query: String
    ): List<ReadOnlyWikiEntry> {
        val q = query.trim().lowercase()
        return snapshot.entries.filter { entry ->
            val matchesBucket = bucket == WikiFilterBucket.ALL || entry.bucket == bucket
            if (!matchesBucket) return@filter false
            if (q.isBlank()) return@filter true

            entry.title.lowercase().contains(q) ||
                entry.subtitle.lowercase().contains(q) ||
                entry.rawCategory.lowercase().contains(q) ||
                entry.eraTag.lowercase().contains(q) ||
                entry.status.lowercase().contains(q) ||
                entry.summary.lowercase().contains(q) ||
                entry.content.lowercase().contains(q) ||
                entry.tags.any { it.lowercase().contains(q) } ||
                entry.traits.any { it.lowercase().contains(q) } ||
                entry.visualTraits.any { it.lowercase().contains(q) } ||
                entry.species?.let { sp ->
                    sp.tier.lowercase().contains(q) ||
                        sp.code.lowercase().contains(q) ||
                        sp.badge.lowercase().contains(q) ||
                        sp.form?.lowercase()?.contains(q) == true ||
                        sp.fakemonCode?.lowercase()?.contains(q) == true
                } == true
        }
    }

    fun bucketCounts(snapshot: ReadOnlyWorldBibleSnapshot): Map<WikiFilterBucket, Int> {
        val counts = linkedMapOf<WikiFilterBucket, Int>()
        counts[WikiFilterBucket.ALL] = snapshot.entries.size
        WikiFilterBucket.entries.filter { it != WikiFilterBucket.ALL }.forEach { b ->
            counts[b] = snapshot.entries.count { it.bucket == b }
        }
        return counts
    }

    data class ResolvedRelationship(
        val edge: WikiRelationshipEdge,
        val isOutgoing: Boolean,
        val targetEntry: ReadOnlyWikiEntry?
    )

    fun resolveRelationshipsForEntry(
        snapshot: ReadOnlyWorldBibleSnapshot,
        entryId: String
    ): List<ResolvedRelationship> {
        val byId = snapshot.entries.associateBy { it.id }
        val results = mutableListOf<ResolvedRelationship>()
        snapshot.links.forEach { edge ->
            when {
                edge.sourceId == entryId -> {
                    results.add(
                        ResolvedRelationship(
                            edge = edge,
                            isOutgoing = true,
                            targetEntry = byId[edge.targetId]
                        )
                    )
                }
                edge.targetId == entryId -> {
                    results.add(
                        ResolvedRelationship(
                            edge = edge,
                            isOutgoing = false,
                            targetEntry = byId[edge.sourceId]
                        )
                    )
                }
            }
        }
        return results
    }

    // =========================================================================
    // INTERNAL JSON OBJECT MAPPING
    // =========================================================================

    private fun parseRootObject(
        root: JsonVal.Obj,
        fallbackSourceLabel: String,
        fallbackSyncedAtMillis: Long
    ): WorldBibleParseResult {
        val metaObj = root.obj("meta") ?: root.obj("metadata")
        val schemaVersion = root.str("schemaVersion", "schema_version", "version")
            .ifBlank { metaObj?.str("schemaVersion", "schema_version", "version").orEmpty() }
            .ifBlank { DEFAULT_SCHEMA_VERSION }

        val worldName = root.str("worldName", "world_name", "world", "title", "name")
            .ifBlank { metaObj?.str("worldName", "world_name", "title", "name").orEmpty() }
            .ifBlank { "Project MPV World Bible" }

        val sourceLabel = root.str("sourceLabel", "source_label", "source")
            .ifBlank { fallbackSourceLabel }

        val publishedAtMillis = root.longOrNull("publishedAtMillis", "published_at_millis", "publishedAt", "exportedAtMillis")
            ?: metaObj?.longOrNull("publishedAtMillis", "published_at_millis", "exportedAtMillis")
            ?: 0L

        val syncedAtMillis = root.longOrNull("syncedAtMillis", "synced_at_millis")
            ?.takeIf { it > 0L }
            ?: fallbackSyncedAtMillis

        val collectedEntries = mutableListOf<ReadOnlyWikiEntry>()
        val collectedEdges = mutableListOf<WikiRelationshipEdge>()

        // Primary LoreWeaver world_bible.json arrays (`entries`, `entities`, `nodes`, `pages`)
        val primaryArray = root.arr("entries")
            ?: root.arr("entities")
            ?: root.arr("nodes")
            ?: root.arr("pages")
            ?: root.arr("articles")

        if (primaryArray != null) {
            collectedEntries.addAll(parseEntriesList(primaryArray, collectedEdges))
        }

        // Also support bucket-grouped LoreWeaver layouts (e.g., characters[], factions[], locations[], species[], lore[], items[])
        if (primaryArray == null) {
            val groupedArrays = listOf(
                "characters" to WikiFilterBucket.CHARACTERS,
                "factions" to WikiFilterBucket.FACTIONS,
                "locations" to WikiFilterBucket.LOCATIONS,
                "species" to WikiFilterBucket.SPECIES,
                "lore" to WikiFilterBucket.LORE,
                "items" to WikiFilterBucket.ITEMS
            )
            groupedArrays.forEach { (fieldKey, defaultBucket) ->
                root.arr(fieldKey)?.let { arr ->
                    collectedEntries.addAll(parseEntriesList(arr, collectedEdges, defaultBucket))
                }
            }
        }

        // Top-level relationships / links / edges
        val linksArr = root.arr("links") ?: root.arr("relationships") ?: root.arr("edges")
        if (linksArr != null) {
            linksArr.items.forEach { item ->
                if (item is JsonVal.Obj) {
                    parseRelationshipEdge(item)?.let { collectedEdges.add(it) }
                }
            }
        }

        if (collectedEntries.isEmpty()) {
            return WorldBibleParseResult.Failure("No wiki entries found in world_bible.json.")
        }

        val dedupedEntries = collectedEntries.distinctBy { it.id }
        val dedupedLinks = collectedEdges
            .filter { it.sourceId.isNotBlank() && it.targetId.isNotBlank() && it.sourceId != it.targetId }
            .distinctBy { "${it.sourceId}|${it.targetId}|${it.relationshipType}|${it.label}" }

        return WorldBibleParseResult.Success(
            ReadOnlyWorldBibleSnapshot(
                schemaVersion = schemaVersion,
                worldName = worldName,
                sourceLabel = sourceLabel,
                publishedAtMillis = publishedAtMillis,
                syncedAtMillis = syncedAtMillis,
                entries = dedupedEntries,
                links = dedupedLinks
            )
        )
    }

    private fun parseEntriesList(
        arr: JsonVal.Arr,
        edgeSink: MutableList<WikiRelationshipEdge> = mutableListOf(),
        forcedDefaultBucket: WikiFilterBucket? = null
    ): List<ReadOnlyWikiEntry> {
        val usedIds = mutableSetOf<String>()
        val results = mutableListOf<ReadOnlyWikiEntry>()

        arr.items.forEachIndexed { idx, item ->
            val obj = item as? JsonVal.Obj ?: return@forEachIndexed
            val title = obj.str("title", "name", "displayName", "heading").ifBlank { "Untitled Entry #${idx + 1}" }
            val rawId = obj.str("id", "slug", "entryId", "entry_id")
                .ifBlank { slugify(title).ifBlank { "entry-${idx + 1}" } }
            val uniqueId = makeUniqueId(rawId, usedIds)

            val rawCategory = obj.str("rawCategory", "raw_category", "category", "entityType", "entity_type", "type")
                .ifBlank { forcedDefaultBucket?.label ?: "Lore" }
            val bucketHint = obj.str("bucket", "filterBucket", "filter_bucket")
            val resolvedBucket = when {
                bucketHint.isNotBlank() -> WikiFilterBucket.fromKeyOrRaw(bucketHint)
                forcedDefaultBucket != null && obj.str("rawCategory", "category", "type").isBlank() -> forcedDefaultBucket
                else -> WikiFilterBucket.fromKeyOrRaw(rawCategory)
            }

            val subtitle = obj.str("subtitle", "epithet", "role", "tagline")
            val eraTag = obj.str("eraTag", "era_tag", "era", "timeline", "updatedAt")
            val status = obj.str("status", "canonStatus", "canon_status").ifBlank { "Canon" }
            val content = obj.str("content", "markdownContent", "markdown", "body", "description", "bio")
            val summary = obj.str("summary", "excerpt", "shortDescription", "short_description")
                .ifBlank { buildPlainSummary(content) }

            val visualTraits = obj.strList("visualTraits", "visual_traits", "appearance")
            val traits = obj.strList("traits", "abilities", "attributes", "keywords")
            val tags = obj.strList("tags", "labels", "topics")
            val externalLinks = obj.strList("externalLinks", "external_links", "references", "urls")

            val species = obj.obj("species")?.let { parseSpeciesBadge(it) }
                ?: obj.obj("speciesBadge")?.let { parseSpeciesBadge(it) }
                ?: obj.obj("species_badge")?.let { parseSpeciesBadge(it) }

            val media = parseMediaPlates(
                obj.arr("media") ?: obj.arr("plates") ?: obj.arr("mediaPlates") ?: obj.arr("media_plates") ?: obj.arr("images")
            )

            // Per-entry nested relationships
            (obj.arr("relationships") ?: obj.arr("links") ?: obj.arr("edges"))?.items?.forEach { rel ->
                when (rel) {
                    is JsonVal.Obj -> {
                        val target = rel.str("targetId", "target_id", "target", "to", "id")
                        if (target.isNotBlank()) {
                            val type = rel.str("relationshipType", "relationship_type", "type", "kind")
                                .ifBlank { "RELATED" }
                            val label = rel.str("label", "description", "title")
                                .ifBlank { type.replace('_', ' ') }
                            edgeSink.add(
                                WikiRelationshipEdge(
                                    sourceId = rel.str("sourceId", "source_id", "from").ifBlank { uniqueId },
                                    targetId = target,
                                    relationshipType = type,
                                    label = label
                                )
                            )
                        }
                    }
                    is JsonVal.Str -> {
                        if (rel.value.isNotBlank()) {
                            edgeSink.add(
                                WikiRelationshipEdge(
                                    sourceId = uniqueId,
                                    targetId = rel.value.trim(),
                                    relationshipType = "RELATED",
                                    label = "Related"
                                )
                            )
                        }
                    }
                    else -> Unit
                }
            }

            // Legacy wikis.json cross-link fields (`linkedCharacterIds`)
            obj.strList("linkedCharacterIds").forEach { linkedCharId ->
                edgeSink.add(
                    WikiRelationshipEdge(
                        sourceId = uniqueId,
                        targetId = linkedCharId,
                        relationshipType = "LINKED_CHARACTER",
                        label = "Linked Character"
                    )
                )
            }

            results.add(
                ReadOnlyWikiEntry(
                    id = uniqueId,
                    title = title,
                    bucket = if (resolvedBucket == WikiFilterBucket.ALL) WikiFilterBucket.LORE else resolvedBucket,
                    rawCategory = rawCategory,
                    subtitle = subtitle,
                    eraTag = eraTag,
                    status = status,
                    summary = summary,
                    content = content,
                    visualTraits = visualTraits,
                    traits = traits,
                    tags = tags,
                    externalLinks = externalLinks,
                    species = species,
                    media = media
                )
            )
        }

        return results
    }

    private fun parseSpeciesBadge(obj: JsonVal.Obj): WikiSpeciesBadge? {
        val tier = obj.str("tier", "classification", "origin").ifBlank { "Canon" }
        val dex = obj.intOrNull("dex", "dexNumber", "dex_number", "nationalDex", "national_dex")
        val headDex = obj.intOrNull("headDex", "head_dex")
        val bodyDex = obj.intOrNull("bodyDex", "body_dex")
        val form = obj.str("form", "variant", "regionalForm", "regional_form").ifBlank { null }
        val fakemonCode = obj.str("fakemonCode", "fakemon_code").ifBlank { null }
        val code = obj.str("code", "speciesCode", "species_code", "id")
            .ifBlank {
                when {
                    fakemonCode != null -> fakemonCode
                    headDex != null && bodyDex != null -> "FUSION-$headDex-$bodyDex"
                    dex != null -> "DEX-${dex.toString().padStart(3, '0')}"
                    else -> ""
                }
            }
        val badge = obj.str("badge", "label", "displayBadge", "display_badge")
            .ifBlank {
                when {
                    headDex != null && bodyDex != null -> "Fusion #$headDex/#$bodyDex"
                    fakemonCode != null -> "Fakemon $fakemonCode"
                    dex != null && form != null -> "#${dex.toString().padStart(3, '0')} · $form"
                    dex != null -> "#${dex.toString().padStart(3, '0')}"
                    code.isNotBlank() -> "$tier · $code"
                    else -> ""
                }
            }
        if (code.isBlank() && badge.isBlank() && dex == null && headDex == null && bodyDex == null && fakemonCode == null) {
            return null
        }
        return WikiSpeciesBadge(
            tier = tier,
            code = code,
            badge = badge.ifBlank { tier },
            dex = dex,
            form = form,
            headDex = headDex,
            bodyDex = bodyDex,
            fakemonCode = fakemonCode
        )
    }

    private fun parseMediaPlates(arr: JsonVal.Arr?): List<WikiMediaPlate> {
        if (arr == null) return emptyList()
        val plates = mutableListOf<WikiMediaPlate>()
        arr.items.forEachIndexed { idx, item ->
            when (item) {
                is JsonVal.Obj -> {
                    val relativePath = item.str("relativePath", "relative_path", "path", "localPath", "local_path")
                    val filename = item.str("filename", "fileName", "file", "name")
                        .ifBlank { relativePath.substringAfterLast('/') }
                    val sourceUrl = item.str("sourceUrl", "source_url", "url", "remoteUrl", "remote_url")
                    if (filename.isBlank() && relativePath.isBlank() && sourceUrl.isBlank()) return@forEachIndexed
                    plates.add(
                        WikiMediaPlate(
                            slot = item.str("slot", "role", "kind", "plate").ifBlank { "Plate ${idx + 1}" },
                            filename = filename.ifBlank { sourceUrl.substringAfterLast('/').substringBefore('?') },
                            relativePath = relativePath,
                            caption = item.str("caption", "alt", "title", "description"),
                            sourceUrl = sourceUrl
                        )
                    )
                }
                is JsonVal.Str -> {
                    val raw = item.value.trim()
                    if (raw.isNotBlank()) {
                        val isRemote = raw.startsWith("https://", ignoreCase = true)
                        plates.add(
                            WikiMediaPlate(
                                slot = "Plate ${idx + 1}",
                                filename = raw.substringAfterLast('/').substringBefore('?'),
                                relativePath = if (isRemote) "" else raw,
                                caption = "",
                                sourceUrl = if (isRemote) raw else ""
                            )
                        )
                    }
                }
                else -> Unit
            }
        }
        return plates
    }

    private fun parseRelationshipEdge(obj: JsonVal.Obj): WikiRelationshipEdge? {
        val sourceId = obj.str("sourceId", "source_id", "source", "from")
        val targetId = obj.str("targetId", "target_id", "target", "to")
        if (sourceId.isBlank() || targetId.isBlank()) return null
        val type = obj.str("relationshipType", "relationship_type", "type", "kind").ifBlank { "RELATED" }
        val label = obj.str("label", "title", "description").ifBlank { type.replace('_', ' ') }
        return WikiRelationshipEdge(
            sourceId = sourceId,
            targetId = targetId,
            relationshipType = type,
            label = label
        )
    }

    // =========================================================================
    // MARKDOWN FALLBACK HELPERS
    // =========================================================================

    private data class MarkdownSection(
        val title: String,
        val body: String,
        val inlineMeta: Map<String, String>
    )

    private fun extractFrontmatter(text: String): Pair<Map<String, String>, String> {
        if (!text.startsWith("---\n")) return emptyMap<String, String>() to text
        val endIdx = text.indexOf("\n---", startIndex = 4)
        if (endIdx < 0) return emptyMap<String, String>() to text
        val headerBlock = text.substring(4, endIdx)
        val remainder = text.substring(endIdx + 4).trimStart('\n', ' ')
        val map = linkedMapOf<String, String>()
        headerBlock.lines().forEach { line ->
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim()
                val value = line.substring(colon + 1).trim().trim('"', '\'')
                if (key.isNotBlank() && value.isNotBlank()) {
                    map[key] = value
                }
            }
        }
        return map to remainder
    }

    private fun splitMarkdownSections(body: String, fallbackTitle: String): List<MarkdownSection> {
        val lines = body.lines()
        val hasMultiH2 = lines.count { it.startsWith("## ") } >= 2
        val splitPrefix = if (hasMultiH2) "## " else "# "

        val sections = mutableListOf<MarkdownSection>()
        var currentTitle: String? = null
        val buffer = mutableListOf<String>()

        fun flushSection() {
            val title = currentTitle ?: return
            val rawBody = buffer.joinToString("\n").trim()
            val (meta, cleanedBody) = extractInlineKeyValues(rawBody)
            if (title.isNotBlank() && (cleanedBody.isNotBlank() || meta.isNotEmpty())) {
                sections.add(MarkdownSection(title = title, body = cleanedBody.ifBlank { rawBody }, inlineMeta = meta))
            }
            buffer.clear()
        }

        lines.forEach { line ->
            if (line.startsWith(splitPrefix)) {
                flushSection()
                currentTitle = line.removePrefix(splitPrefix).trim()
            } else {
                if (currentTitle == null && line.startsWith("# ")) {
                    currentTitle = line.removePrefix("# ").trim()
                } else {
                    if (currentTitle == null && line.isNotBlank()) {
                        currentTitle = fallbackTitle
                    }
                    buffer.add(line)
                }
            }
        }
        flushSection()

        if (sections.isEmpty() && body.isNotBlank()) {
            val (meta, cleaned) = extractInlineKeyValues(body)
            sections.add(MarkdownSection(title = fallbackTitle, body = cleaned.ifBlank { body }, inlineMeta = meta))
        }
        return sections
    }

    private fun extractInlineKeyValues(sectionBody: String): Pair<Map<String, String>, String> {
        val meta = linkedMapOf<String, String>()
        val keptLines = mutableListOf<String>()
        val metaKeys = setOf("category", "type", "era", "era_tag", "status", "subtitle", "tags", "traits", "visual_traits", "summary")
        sectionBody.lines().forEach { line ->
            val trimmed = line.trim()
            val match = Regex("^(?:\\*\\*)?([A-Za-z_ ]+)(?:\\*\\*)?:\\s*(.+)$").matchEntire(trimmed)
            if (match != null) {
                val rawKey = match.groupValues[1].trim().lowercase().replace(' ', '_')
                if (rawKey in metaKeys) {
                    meta[rawKey] = match.groupValues[2].trim()
                    return@forEach
                }
            }
            keptLines.add(line)
        }
        return meta to keptLines.joinToString("\n").trim()
    }

    private fun extractMarkdownMediaPlates(markdown: String): List<WikiMediaPlate> {
        val regex = Regex("!\\[([^\\]]*)]\\(([^)\\s]+)\\)")
        return regex.findAll(markdown).mapIndexed { idx, m ->
            val caption = m.groupValues[1].trim()
            val target = m.groupValues[2].trim()
            val isRemote = target.startsWith("https://", ignoreCase = true)
            WikiMediaPlate(
                slot = "Plate ${idx + 1}",
                filename = target.substringAfterLast('/').substringBefore('?'),
                relativePath = if (isRemote) "" else target,
                caption = caption,
                sourceUrl = if (isRemote) target else ""
            )
        }.toList()
    }

    private fun extractWikiLinkTargets(markdown: String): List<String> {
        val regex = Regex("\\[\\[([^\\]|]+)(?:\\|[^\\]]+)?]]")
        return regex.findAll(markdown).map { it.groupValues[1].trim() }.filter { it.isNotBlank() }.toList()
    }

    private fun extractHttpsLinks(markdown: String): List<String> {
        val regex = Regex("https://[^\\s)\"'>\\]]+")
        return regex.findAll(markdown).map { it.value.trimEnd('.', ',', ';') }.distinct().toList()
    }

    private fun parseInlineList(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return raw.trim().removePrefix("[").removeSuffix("]")
            .split(',', ';')
            .map { it.trim().trim('"', '\'') }
            .filter { it.isNotBlank() }
    }

    private fun buildPlainSummary(markdown: String): String {
        val firstParagraph = markdown.lines()
            .map { it.trim() }
            .firstOrNull { line ->
                line.isNotBlank() &&
                    !line.startsWith("#") &&
                    !line.startsWith("![") &&
                    !line.startsWith("---")
            }
            .orEmpty()
            .replace("**", "")
            .replace("__", "")
            .replace("`", "")
        return if (firstParagraph.length > 180) firstParagraph.take(177).trimEnd() + "..." else firstParagraph
    }

    private fun slugify(raw: String): String {
        return raw.trim().lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
    }

    private fun makeUniqueId(base: String, used: MutableSet<String>): String {
        if (used.add(base)) return base
        var n = 2
        while (!used.add("$base-$n")) {
            n++
        }
        return "$base-$n"
    }

    // =========================================================================
    // JSON SERIALIZATION HELPERS
    // =========================================================================

    private fun quoteJson(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        value.forEach { ch ->
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u")
                        sb.append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun serializeStringList(items: List<String>): String {
        return items.joinToString(prefix = "[", postfix = "]", separator = ", ") { quoteJson(it) }
    }

    private fun serializeSpeciesBadge(species: WikiSpeciesBadge?): String {
        if (species == null) return "null"
        val fields = mutableListOf<String>()
        fields.add("\"tier\": ${quoteJson(species.tier)}")
        fields.add("\"code\": ${quoteJson(species.code)}")
        fields.add("\"badge\": ${quoteJson(species.badge)}")
        species.dex?.let { fields.add("\"dex\": $it") }
        species.form?.let { fields.add("\"form\": ${quoteJson(it)}") }
        species.headDex?.let { fields.add("\"headDex\": $it") }
        species.bodyDex?.let { fields.add("\"bodyDex\": $it") }
        species.fakemonCode?.let { fields.add("\"fakemonCode\": ${quoteJson(it)}") }
        return fields.joinToString(prefix = "{", postfix = "}", separator = ", ")
    }

    private fun serializeMediaList(plates: List<WikiMediaPlate>): String {
        if (plates.isEmpty()) return "[]"
        return plates.joinToString(prefix = "[", postfix = "]", separator = ", ") { plate ->
            "{" +
                "\"slot\": ${quoteJson(plate.slot)}, " +
                "\"filename\": ${quoteJson(plate.filename)}, " +
                "\"relativePath\": ${quoteJson(plate.relativePath)}, " +
                "\"caption\": ${quoteJson(plate.caption)}, " +
                "\"sourceUrl\": ${quoteJson(plate.sourceUrl)}" +
                "}"
        }
    }

    // =========================================================================
    // ZERO-DEPENDENCY PURE-KOTLIN RFC-8259 JSON PARSER
    // =========================================================================

    private class JsonParseException(message: String) : RuntimeException(message)

    private sealed class JsonVal {
        data class Obj(val fields: Map<String, JsonVal>) : JsonVal() {
            fun str(vararg keys: String): String {
                for (k in keys) {
                    val v = fields[k]
                    when (v) {
                        is Str -> if (v.value.isNotBlank()) return v.value.trim()
                        is Num -> return v.raw
                        else -> Unit
                    }
                }
                return ""
            }

            fun intOrNull(vararg keys: String): Int? {
                for (k in keys) {
                    val v = fields[k]
                    when (v) {
                        is Num -> v.raw.toDoubleOrNull()?.toInt()?.let { return it }
                        is Str -> v.value.trim().toIntOrNull()?.let { return it }
                        else -> Unit
                    }
                }
                return null
            }

            fun longOrNull(vararg keys: String): Long? {
                for (k in keys) {
                    val v = fields[k]
                    when (v) {
                        is Num -> v.raw.toLongOrNull()?.let { return it }
                            ?: v.raw.toDoubleOrNull()?.toLong()?.let { return it }
                        is Str -> v.value.trim().toLongOrNull()?.let { return it }
                        else -> Unit
                    }
                }
                return null
            }

            fun obj(key: String): Obj? = fields[key] as? Obj

            fun arr(key: String): Arr? = fields[key] as? Arr

            fun strList(vararg keys: String): List<String> {
                for (k in keys) {
                    when (val v = fields[k]) {
                        is Arr -> return v.items.mapNotNull {
                            when (it) {
                                is Str -> it.value.trim().takeIf { s -> s.isNotBlank() }
                                is Num -> it.raw
                                else -> null
                            }
                        }
                        is Str -> if (v.value.isNotBlank()) return parseInlineList(v.value)
                        else -> Unit
                    }
                }
                return emptyList()
            }
        }

        data class Arr(val items: List<JsonVal>) : JsonVal()
        data class Str(val value: String) : JsonVal()
        data class Num(val raw: String) : JsonVal()
        data class Bool(val value: Boolean) : JsonVal()
        data object Null : JsonVal()
    }

    private class MinimalJsonParser(private val src: String) {
        private var pos = 0

        fun parseRoot(): JsonVal {
            skipWhitespace()
            val value = parseValue()
            skipWhitespace()
            if (pos < src.length) {
                throw JsonParseException("Unexpected trailing character '${src[pos]}' at index $pos")
            }
            return value
        }

        private fun parseValue(): JsonVal {
            skipWhitespace()
            if (pos >= src.length) throw JsonParseException("Unexpected end of JSON")
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> JsonVal.Str(parseString())
                't' -> parseLiteral("true", JsonVal.Bool(true))
                'f' -> parseLiteral("false", JsonVal.Bool(false))
                'n' -> parseLiteral("null", JsonVal.Null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw JsonParseException("Unexpected character '${src[pos]}' at index $pos")
            }
        }

        private fun parseObject(): JsonVal.Obj {
            pos++ // '{'
            skipWhitespace()
            val map = linkedMapOf<String, JsonVal>()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return JsonVal.Obj(map)
            }
            while (true) {
                skipWhitespace()
                if (pos >= src.length || src[pos] != '"') {
                    throw JsonParseException("Expected object key string at index $pos")
                }
                val key = parseString()
                skipWhitespace()
                if (pos >= src.length || src[pos] != ':') {
                    throw JsonParseException("Expected ':' after key \"$key\" at index $pos")
                }
                pos++ // ':'
                map[key] = parseValue()
                skipWhitespace()
                if (pos >= src.length) throw JsonParseException("Unterminated JSON object")
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return JsonVal.Obj(map)
                    }
                    else -> throw JsonParseException("Expected ',' or '}' in object at index $pos")
                }
            }
        }

        private fun parseArray(): JsonVal.Arr {
            pos++ // '['
            skipWhitespace()
            val list = mutableListOf<JsonVal>()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return JsonVal.Arr(list)
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                if (pos >= src.length) throw JsonParseException("Unterminated JSON array")
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return JsonVal.Arr(list)
                    }
                    else -> throw JsonParseException("Expected ',' or ']' in array at index $pos")
                }
            }
        }

        private fun parseString(): String {
            pos++ // opening '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw JsonParseException("Unterminated escape sequence")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw JsonParseException("Incomplete unicode escape")
                                val hex = src.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw JsonParseException("Invalid unicode escape \\u$hex")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw JsonParseException("Invalid escape '\\$esc'")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw JsonParseException("Unterminated JSON string")
        }

        private fun parseNumber(): JsonVal.Num {
            val start = pos
            if (src[pos] == '-') pos++
            if (pos >= src.length || src[pos] !in '0'..'9') {
                throw JsonParseException("Invalid number at index $start")
            }
            while (pos < src.length && src[pos] in '0'..'9') pos++
            if (pos < src.length && src[pos] == '.') {
                pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    throw JsonParseException("Invalid fraction in number at index $start")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    throw JsonParseException("Invalid exponent in number at index $start")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            return JsonVal.Num(src.substring(start, pos))
        }

        private fun parseLiteral(literal: String, value: JsonVal): JsonVal {
            if (src.startsWith(literal, pos)) {
                pos += literal.length
                return value
            }
            throw JsonParseException("Expected '$literal' at index $pos")
        }

        private fun skipWhitespace() {
            while (pos < src.length) {
                when (src[pos]) {
                    ' ', '\t', '\n', '\r' -> pos++
                    else -> return
                }
            }
        }
    }
}
