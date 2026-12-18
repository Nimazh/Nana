package app.luma.data

private val TRACK_NUMBER = Regex("^\\d{1,3}\\s*[-._)]\\s*")
private val SPACES = Regex("\\s+")

/** "03 - Late_Train.mp3" -> "Late Train". Used when a file carries no title tag. */
fun titleFromFileName(name: String?): String {
    if (name.isNullOrBlank()) return "Unknown track"
    val base = name.substringAfterLast('/')
    val noExt = if (base.contains('.')) base.substringBeforeLast('.') else base
    val cleaned = noExt.replace('_', ' ').replace(TRACK_NUMBER, "").replace(SPACES, " ").trim()
    return cleaned.ifBlank { noExt.ifBlank { "Unknown track" } }
}

fun cleanArtist(artist: String?): String =
    if (artist.isNullOrBlank() || artist == "<unknown>") "Unknown artist" else artist.trim()

fun cleanAlbum(album: String?): String =
    if (album.isNullOrBlank() || album == "<unknown>") "Unknown album" else album.trim()
