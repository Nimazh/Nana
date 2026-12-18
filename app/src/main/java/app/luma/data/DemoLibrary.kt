package app.luma.data

import android.content.Context
import app.luma.R

/**
 * Sample music bundled with the app so every screen can be tried before granting access.
 * Audio was synthesized for Luma; artwork was generated for Nana. Ids start with "demo:" and the
 * items are never mixed into the user's own library.
 */
object DemoLibrary {
    const val PREFIX = "demo:"
    private const val DAY = 86_400_000L
    private const val BASE = 1_765_000_000_000L

    fun tracks(context: Context): List<Track> {
        val pkg = context.packageName
        fun audio(id: Int) = "android.resource://$pkg/$id"
        fun art(name: String) = "android.resource://$pkg/drawable/$name"
        return listOf(
            Track("demo:paper-moons", audio(R.raw.demo_paper_moons), "Paper Moons", "Mira Sol", "Paper Moons",
                "demo-album:paper-moons", 65_157, TrackSource.DEMO, BASE + 7 * DAY,
                Art.Res(R.drawable.art_paper_moons), art("art_paper_moons"), 0xFF7E6BB5),
            Track("demo:low-tide-letters", audio(R.raw.demo_low_tide_letters), "Low Tide Letters", "Mira Sol", "Tidelines",
                "demo-album:tidelines", 70_571, TrackSource.DEMO, BASE + 6 * DAY,
                Art.Res(R.drawable.art_tidelines), art("art_tidelines"), 0xFFA9785E,
                lyricsAsset = "lyrics/low_tide_letters.lrc"),
            Track("demo:neon-orchard", audio(R.raw.demo_neon_orchard), "Neon Orchard", "Kavi & The Hours", "Orchard EP",
                "demo-album:orchard", 66_615, TrackSource.DEMO, BASE + 5 * DAY,
                Art.Res(R.drawable.art_orchard), art("art_orchard"), 0xFF5E8A84),
            Track("demo:long-way-home", audio(R.raw.demo_long_way_home),
                "The Long Way Home Through Every Quiet Street (Extended Night Version)",
                "Kavi & The Hours feat. Mira Sol", "Orchard EP",
                "demo-album:orchard", 72_909, TrackSource.DEMO, BASE + 4 * DAY,
                art = null, artworkUri = null, accent = 0xFF4E4C66),
            Track("demo:shab", audio(R.raw.demo_shab), "شب‌های بی‌پایان", "Nava Rahimi", "شب",
                "demo-album:shab", 63_714, TrackSource.DEMO, BASE + 3 * DAY,
                Art.Res(R.drawable.art_shab), art("art_shab"), 0xFF7E2733,
                lyricsAsset = "lyrics/shab.txt"),
            Track("demo:slow-signal", audio(R.raw.demo_slow_signal), "Slow Signal", "Atlas Quiet", "Quiet Systems",
                "demo-album:quiet-systems", 64_608, TrackSource.DEMO, BASE + 2 * DAY,
                Art.Res(R.drawable.art_quiet_systems), art("art_quiet_systems"), 0xFF55602A),
            Track("demo:glasshouse", audio(R.raw.demo_glasshouse), "Glasshouse", "Atlas Quiet", "Quiet Systems",
                "demo-album:quiet-systems", 65_673, TrackSource.DEMO, BASE + 1 * DAY,
                Art.Res(R.drawable.art_glasshouse), art("art_glasshouse"), 0xFFA8654C),
        )
    }
}
