package app.luma.profile

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.luma.R

/** One supplied avatar: a stable string id (persisted), its drawable and its label. Never persist the resource int. */
data class AvatarPreset(val id: String, @DrawableRes val drawable: Int, @StringRes val label: Int)

/** The 12 supplied pixel-art avatars, in the supplied order (nana_pfp_01 … nana_pfp_12). */
object Avatars {
    val all: List<AvatarPreset> = listOf(
        AvatarPreset("nana_pfp_01", R.drawable.nana_pfp_01, R.string.avatar_rubber_duck),
        AvatarPreset("nana_pfp_02", R.drawable.nana_pfp_02, R.string.avatar_moon),
        AvatarPreset("nana_pfp_03", R.drawable.nana_pfp_03, R.string.avatar_vinyl),
        AvatarPreset("nana_pfp_04", R.drawable.nana_pfp_04, R.string.avatar_red_collar),
        AvatarPreset("nana_pfp_05", R.drawable.nana_pfp_05, R.string.avatar_space_cat),
        AvatarPreset("nana_pfp_06", R.drawable.nana_pfp_06, R.string.avatar_pink_van),
        AvatarPreset("nana_pfp_07", R.drawable.nana_pfp_07, R.string.avatar_yawning_cat),
        AvatarPreset("nana_pfp_08", R.drawable.nana_pfp_08, R.string.avatar_coffee_bird),
        AvatarPreset("nana_pfp_09", R.drawable.nana_pfp_09, R.string.avatar_black_cat),
        AvatarPreset("nana_pfp_10", R.drawable.nana_pfp_10, R.string.avatar_paws),
        AvatarPreset("nana_pfp_11", R.drawable.nana_pfp_11, R.string.avatar_mystery_box),
        AvatarPreset("nana_pfp_12", R.drawable.nana_pfp_12, R.string.avatar_soda_cat),
    )
    private val byId = all.associateBy { it.id }
    fun find(id: String): AvatarPreset? = byId[id]
}
