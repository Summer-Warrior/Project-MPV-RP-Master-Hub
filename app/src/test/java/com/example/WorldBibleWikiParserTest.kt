package com.example

import com.example.data.wiki.ReadOnlyWorldBibleSnapshot
import com.example.data.wiki.WikiFilterBucket
import com.example.data.wiki.WorldBibleParseResult
import com.example.data.wiki.WorldBibleWikiParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM JUnit tests (zero android.* / Robolectric) verifying that
 * WorldBibleWikiModels.kt and WorldBibleWikiParser.kt remain 100% portable
 * for Compose Multiplatform Desktop and handle LoreWeaver world_bible.json + .md fallback.
 */
class WorldBibleWikiParserTest {

    @Test
    fun parseCanonicalLoreWeaverWorldBibleJson_parsesAllBucketsSpeciesPlatesAndLinks() {
        val sampleJson = """
            {
              "schemaVersion": "1.2.0",
              "worldName": "Project MPV Prime Canon",
              "publishedAtMillis": 1764400000000,
              "entries": [
                {
                  "id": "char-kael",
                  "title": "Kael Voss",
                  "rawCategory": "Character",
                  "subtitle": "Vanguard Arbiter",
                  "eraTag": "2199 AE",
                  "status": "Canon",
                  "summary": "Lead archivist of the Astral Citadel.",
                  "content": "# Kael Voss\nKeeper of the **21-digit** lattice.",
                  "visualTraits": ["Cyan Visor", "Obsidian Mantle"],
                  "traits": ["Tactician", "Arbiter"],
                  "tags": ["vanguard", "duelist"],
                  "externalLinks": ["https://summer-warrior.github.io/Lore-Keeping-app/"],
                  "media": [
                    {
                      "slot": "Hero Portrait",
                      "filename": "kael_plate_01.png",
                      "relativePath": "media/kael_plate_01.png",
                      "caption": "Kael at Sector Alpha"
                    }
                  ]
                },
                {
                  "id": "sp-astral-drake",
                  "title": "Astral Fusion Drake",
                  "rawCategory": "Species / Fusion",
                  "eraTag": "Convergence Era",
                  "status": "Verified",
                  "summary": "High-orbit draconic fusion.",
                  "content": "Born in the orbital lattice.",
                  "species": {
                    "tier": "Legendary Fusion",
                    "code": "FUS-006-150",
                    "badge": "Fusion #006/#150",
                    "dex": 6,
                    "form": "Astral",
                    "headDex": 6,
                    "bodyDex": 150,
                    "fakemonCode": "MPV-FX-09"
                  }
                },
                {
                  "id": "fac-citadel",
                  "title": "Astral Citadel Vanguard",
                  "rawCategory": "Faction",
                  "summary": "Neutral keepers of the orbital archive."
                },
                {
                  "id": "loc-sector-alpha",
                  "title": "Sector Alpha Vault",
                  "rawCategory": "Location",
                  "summary": "Deep-space crystal vault."
                },
                {
                  "id": "item-chrono-gate",
                  "title": "Chrono-Weave Gate",
                  "rawCategory": "Artifact",
                  "summary": "Stabilizes cross-format arenas."
                },
                {
                  "id": "lore-convergence",
                  "title": "The Convergence Protocol",
                  "rawCategory": "World Lore",
                  "summary": "Foundational treaty of the hub."
                }
              ],
              "links": [
                {
                  "sourceId": "char-kael",
                  "targetId": "fac-citadel",
                  "relationshipType": "MEMBER_OF",
                  "label": "Leads Vanguard"
                },
                {
                  "sourceId": "char-kael",
                  "targetId": "sp-astral-drake",
                  "relationshipType": "PARTNER_SPECIES",
                  "label": "Bonded Partner"
                }
              ]
            }
        """.trimIndent()

        val result = WorldBibleWikiParser.parseWorldBibleJson(
            rawJson = sampleJson,
            sourceLabel = "Local Folder · LoreWeaver",
            syncedAtMillis = 1764400123456L
        )
        assertTrue(result is WorldBibleParseResult.Success)
        val snapshot = (result as WorldBibleParseResult.Success).snapshot

        assertEquals("1.2.0", snapshot.schemaVersion)
        assertEquals("Project MPV Prime Canon", snapshot.worldName)
        assertEquals(6, snapshot.entries.size)
        assertEquals(2, snapshot.links.size)

        val kael = snapshot.entries.first { it.id == "char-kael" }
        assertEquals(WikiFilterBucket.CHARACTERS, kael.bucket)
        assertEquals(listOf("Cyan Visor", "Obsidian Mantle"), kael.visualTraits)
        assertEquals(1, kael.media.size)
        assertEquals("kael_plate_01.png", kael.media.first().filename)

        val drake = snapshot.entries.first { it.id == "sp-astral-drake" }
        assertEquals(WikiFilterBucket.SPECIES, drake.bucket)
        assertNotNull(drake.species)
        assertEquals("Fusion #006/#150", drake.species?.badge)
        assertEquals(6, drake.species?.headDex)
        assertEquals(150, drake.species?.bodyDex)
        assertEquals("MPV-FX-09", drake.species?.fakemonCode)

        val counts = WorldBibleWikiParser.bucketCounts(snapshot)
        assertEquals(6, counts[WikiFilterBucket.ALL])
        assertEquals(1, counts[WikiFilterBucket.CHARACTERS])
        assertEquals(1, counts[WikiFilterBucket.FACTIONS])
        assertEquals(1, counts[WikiFilterBucket.LOCATIONS])
        assertEquals(1, counts[WikiFilterBucket.SPECIES])
        assertEquals(1, counts[WikiFilterBucket.LORE])
        assertEquals(1, counts[WikiFilterBucket.ITEMS])

        // Bidirectional relationship lookup
        val drakeRels = WorldBibleWikiParser.resolveRelationshipsForEntry(snapshot, "sp-astral-drake")
        assertEquals(1, drakeRels.size)
        assertEquals(false, drakeRels.first().isOutgoing)
        assertEquals("Kael Voss", drakeRels.first().targetEntry?.title)
    }

    @Test
    fun parseMarkdownFallback_extractsFrontmatterSectionsPlatesAndWikiLinks() {
        val md = """
            ---
            world: Obsidian Chronicles
            era: Cycle 09
            status: Canon
            tags: [mpv, textbook]
            ---
            # Obsidian Chronicles

            ## Astral Citadel
            Category: Location
            Subtitle: Orbital Sanctuary
            The citadel floats above the void and allies with [[Eclipse Syndicate]].
            ![Citadel Overview](plates/citadel_map.webp)

            ## Eclipse Syndicate
            Category: Faction
            Traits: Stealth, Stack Mastery
            A covert guild of arcanists operating on the outer rim.
        """.trimIndent()

        val result = WorldBibleWikiParser.parseMarkdownFallback(
            rawMarkdown = md,
            fileName = "world_bible.md",
            sourceLabel = "Markdown Import",
            syncedAtMillis = 999L
        )
        assertTrue(result is WorldBibleParseResult.Success)
        val snapshot = (result as WorldBibleParseResult.Success).snapshot

        assertEquals("Obsidian Chronicles", snapshot.worldName)
        assertEquals(2, snapshot.entries.size)

        val citadel = snapshot.entries.first { it.title == "Astral Citadel" }
        assertEquals(WikiFilterBucket.LOCATIONS, citadel.bucket)
        assertEquals("Cycle 09", citadel.eraTag)
        assertEquals(1, citadel.media.size)
        assertEquals("citadel_map.webp", citadel.media.first().filename)
        assertEquals("Citadel Overview", citadel.media.first().caption)

        val syndicate = snapshot.entries.first { it.title == "Eclipse Syndicate" }
        assertEquals(WikiFilterBucket.FACTIONS, syndicate.bucket)
        assertEquals(listOf("Stealth", "Stack Mastery"), syndicate.traits)

        assertEquals(1, snapshot.links.size)
        assertEquals(citadel.id, snapshot.links.first().sourceId)
        assertEquals(syndicate.id, snapshot.links.first().targetId)
    }

    @Test
    fun snapshotCacheSerialization_roundTripsLosslessly() {
        val originalJson = """
            {
              "schemaVersion": "1.0.0",
              "worldName": "Cache Roundtrip World",
              "sourceLabel": "SAF Import",
              "publishedAtMillis": 1700000000000,
              "syncedAtMillis": 1700000005000,
              "entries": [
                {
                  "id": "e1",
                  "title": "Line \"Quoted\" & Backslash \\ Test",
                  "bucket": "species",
                  "rawCategory": "Fakemon",
                  "summary": "Tests JSON escaping\nand multiline content.",
                  "content": "Line 1\nLine 2\tTabbed",
                  "visualTraits": ["Bioluminescent"],
                  "traits": ["Swift"],
                  "tags": ["canon"],
                  "species": {
                    "tier": "Fakemon",
                    "code": "FK-01",
                    "badge": "Fakemon FK-01",
                    "fakemonCode": "FK-01"
                  },
                  "media": [
                    {
                      "slot": "Plate A",
                      "filename": "fk01.png",
                      "relativePath": "media/fk01.png",
                      "caption": "Field sketch",
                      "sourceUrl": ""
                    }
                  ]
                }
              ],
              "links": []
            }
        """.trimIndent()

        val parsed = WorldBibleWikiParser.parseWorldBibleJson(originalJson) as WorldBibleParseResult.Success
        val serialized = WorldBibleWikiParser.serializeSnapshotToJson(parsed.snapshot)
        val roundTripped = WorldBibleWikiParser.deserializeSnapshotFromJson(serialized)

        assertTrue(roundTripped is WorldBibleParseResult.Success)
        val restored: ReadOnlyWorldBibleSnapshot = (roundTripped as WorldBibleParseResult.Success).snapshot
        assertEquals(parsed.snapshot, restored)
    }

    @Test
    fun filterEntries_matchesSpeciesCodeTraitsAndBucket() {
        val raw = """
            {
              "worldName": "Filter Test",
              "entries": [
                {
                  "id": "sp1",
                  "title": "Voltlynx",
                  "rawCategory": "Species",
                  "traits": ["Overclock"],
                  "species": { "tier": "Fakemon", "code": "MPV-042", "badge": "Fakemon MPV-042", "fakemonCode": "MPV-042" }
                },
                {
                  "id": "lore1",
                  "title": "Treaty of Ember",
                  "rawCategory": "Lore",
                  "summary": "Peace pact."
                }
              ]
            }
        """.trimIndent()
        val snap = (WorldBibleWikiParser.parseWorldBibleJson(raw) as WorldBibleParseResult.Success).snapshot

        val byCode = WorldBibleWikiParser.filterEntries(snap, WikiFilterBucket.ALL, "mpv-042")
        assertEquals(1, byCode.size)
        assertEquals("sp1", byCode.first().id)

        val byBucket = WorldBibleWikiParser.filterEntries(snap, WikiFilterBucket.LORE, "")
        assertEquals(1, byBucket.size)
        assertEquals("lore1", byBucket.first().id)
    }

    @Test
    fun malformedJson_returnsFailureWithoutThrowing() {
        val empty = WorldBibleWikiParser.parseWorldBibleJson("   ")
        assertTrue(empty is WorldBibleParseResult.Failure)

        val broken = WorldBibleWikiParser.parseWorldBibleJson("{ \"worldName\": \"Oops\", \"entries\": [")
        assertTrue(broken is WorldBibleParseResult.Failure)
    }
}
