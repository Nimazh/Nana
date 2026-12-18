package app.luma.data

/** What the user has hidden in Settings > Library. Applies to device (MediaStore) songs only. */
data class LibraryFilter(
    val excludedFolders: Set<String> = emptySet(),
    val excludedVolumes: Set<String> = emptySet(),
    val minDurationMs: Long = 30_000,
)

private fun folderKey(f: String) = f.trim().trim('/').lowercase()

/** A song in "Music/WhatsApp/Audio/" is hidden by excluding that folder or any parent ("Music/WhatsApp/"). */
fun folderExcluded(folder: String, excluded: Set<String>): Boolean {
    if (excluded.isEmpty()) return false
    val k = folderKey(folder)
    return excluded.any { e -> val ek = folderKey(e); ek.isNotEmpty() && (k == ek || k.startsWith("$ek/")) }
}

fun Track.passes(f: LibraryFilter): Boolean =
    source != TrackSource.DEVICE ||
        (volume !in f.excludedVolumes && !folderExcluded(folder, f.excludedFolders) && (durationMs <= 0 || durationMs >= f.minDurationMs))

/** Separators offered in Settings > Library. "feat." also matches "ft." and "featuring". */
val ArtistSeparatorChoices = listOf(";", "/", "&", ",", "feat.")
val DefaultArtistSeparators = setOf(";", "feat.")

/**
 * Splits a multi-artist credit. "Kavi & The Hours feat. Mira Sol" with {feat.} → [Kavi & The Hours, Mira Sol];
 * with {&, feat.} → [Kavi, The Hours, Mira Sol]. Never returns an empty list.
 */
fun splitArtists(raw: String, separators: Set<String>): List<String> {
    if (separators.isEmpty() || raw.isBlank()) return listOf(raw)
    val parts = mutableListOf<String>()
    val alts = buildList {
        separators.forEach { s ->
            if (s == "feat.") { add("\\(?\\s*\\b(?:feat\\.?|ft\\.|featuring)\\s+"); }
            else add("\\s*" + Regex.escape(s) + "\\s*")
        }
    }
    val re = Regex(alts.joinToString("|"), RegexOption.IGNORE_CASE)
    re.split(raw).forEach { p -> val t = p.trim().trimEnd(')').trim(); if (t.isNotEmpty()) parts += t }
    return parts.distinct().ifEmpty { listOf(raw) }
}
