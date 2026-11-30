package com.example.data.wiki

/**
 * Pure-Kotlin models for the Read-Only Player Wiki Viewer (#9 Nexus Master Hub).
 *
 * Strictly free of android.* and org.json.* imports (and zero java.util.Base64)
 * so this layer runs in plain JUnit JVM tests and stays portable for Compose Multiplatform.
 */
enum class WikiFilterBucket(val key: String, val label: String) {
    ALL("all", "All"),
    CHARACTERS("characters", "Characters"),
    FACTIONS("factions", "Factions"),
    LOCATIONS("locations", "Locations"),
    SPECIES("species", "Species"),
    LORE("lore", "Lore"),
    ITEMS("items", "Items");

    companion object {
        fun fromKeyOrRaw(raw: String): WikiFilterBucket {
            val normalized = raw.trim().lowercase()
            entries.firstOrNull {
                it.key == normalized || it.name.equals(normalized, ignoreCase = true) || it.label.equals(normalized, ignoreCase = true)
            }?.let { return it }

            return when {
                normalized.contains("char") ||
                    normalized.contains("npc") ||
                    normalized.contains("hero") ||
                    normalized.contains("duelist") ||
                    normalized.contains("persona") ||
                    normalized.contains("protagonist") ||
                    normalized.contains("villain") -> CHARACTERS

                normalized.contains("faction") ||
                    normalized.contains("guild") ||
                    normalized.contains("clan") ||
                    normalized.contains("order") ||
                    normalized.contains("syndicate") ||
                    normalized.contains("empire") ||
                    normalized.contains("org") -> FACTIONS

                normalized.contains("loc") ||
                    normalized.contains("place") ||
                    normalized.contains("city") ||
                    normalized.contains("region") ||
                    normalized.contains("realm") ||
                    normalized.contains("world") && !normalized.contains("lore") ||
                    normalized.contains("citadel") ||
                    normalized.contains("biome") ||
                    normalized.contains("zone") -> LOCATIONS

                normalized.contains("specie") ||
                    normalized.contains("creature") ||
                    normalized.contains("monster") ||
                    normalized.contains("beast") ||
                    normalized.contains("bestiary") ||
                    normalized.contains("pokemon") ||
                    normalized.contains("fakemon") ||
                    normalized.contains("fusion") -> SPECIES

                normalized.contains("item") ||
                    normalized.contains("artifact") ||
                    normalized.contains("relic") ||
                    normalized.contains("weapon") ||
                    normalized.contains("gear") ||
                    normalized.contains("tool") ||
                    normalized.contains("equip") ||
                    normalized.contains("card") -> ITEMS

                else -> LORE
            }
        }
    }
}

data class WikiSpeciesBadge(
    val tier: String,
    val code: String,
    val badge: String,
    val dex: Int? = null,
    val form: String? = null,
    val headDex: Int? = null,
    val bodyDex: Int? = null,
    val fakemonCode: String? = null
)

data class WikiMediaPlate(
    val slot: String,
    val filename: String,
    val relativePath: String = "",
    val caption: String = "",
    val sourceUrl: String = ""
)

data class WikiRelationshipEdge(
    val sourceId: String,
    val targetId: String,
    val relationshipType: String,
    val label: String
)

data class ReadOnlyWikiEntry(
    val id: String,
    val title: String,
    val bucket: WikiFilterBucket,
    val rawCategory: String,
    val subtitle: String = "",
    val eraTag: String = "",
    val status: String = "Canon",
    val summary: String = "",
    val content: String = "",
    val visualTraits: List<String> = emptyList(),
    val traits: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val externalLinks: List<String> = emptyList(),
    val species: WikiSpeciesBadge? = null,
    val media: List<WikiMediaPlate> = emptyList()
)

data class ReadOnlyWorldBibleSnapshot(
    val schemaVersion: String = "1.0.0",
    val worldName: String,
    val sourceLabel: String,
    val publishedAtMillis: Long = 0L,
    val syncedAtMillis: Long = 0L,
    val entries: List<ReadOnlyWikiEntry>,
    val links: List<WikiRelationshipEdge> = emptyList()
)

sealed class WorldBibleParseResult {
    data class Success(val snapshot: ReadOnlyWorldBibleSnapshot) : WorldBibleParseResult()
    data class Failure(val reason: String) : WorldBibleParseResult()
}

sealed class WikiSyncState {
    data object Idle : WikiSyncState()
    data class Syncing(val message: String) : WikiSyncState()
    data class Success(val message: String) : WikiSyncState()
    data class Error(val reason: String) : WikiSyncState()
}
